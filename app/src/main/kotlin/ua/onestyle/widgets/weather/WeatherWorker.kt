package ua.onestyle.widgets.weather

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ua.onestyle.widgets.widget.SystemEventsReceiver
import ua.onestyle.widgets.widget.WidgetUpdater
import java.util.concurrent.TimeUnit

/** Завантажує погоду, кладе в кеш і перемальовує віджети. Старі дані за помилки лишаються на екрані. */
class WeatherWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val forced = inputData.getBoolean(FORCE, false)

    /** Планова робота й сторож можуть збігтися: другий чекає на першого й бачить, що дані вже свіжі. Людина не чекає. */
    override suspend fun doWork(): Result = if (forced) load() else lock.withLock { load() }

    private suspend fun load(): Result {
        val store = WeatherStore(applicationContext)
        if (inputData.getBoolean(PLANNED, false) && !WidgetUpdater.hasWeather(applicationContext)) {
            WeatherScheduler.cancel(applicationContext)         // показувати погоду вже ніде
            return Result.success()
        }
        if (!forced && WeatherScheduler.isFresh(applicationContext)) return finish(store, null, Result.success())
        val place = store.place ?: return finish(store, WeatherError.NO_PLACE, Result.failure())
        val provider = store.provider
        val key = store.apiKey(provider)
        fun obsolete() = store.place != place || store.provider != provider || store.apiKey(provider) != key

        // Помилки відображення не є мережевими й не мають запускати повторне завантаження.
        val (weather, error) = try {
            withContext(Dispatchers.IO) { fetch(provider, place, key) }
        } catch (e: HttpException) {
            if (obsolete()) return Result.success()
            return when {
                provider.rejectsKey(e.code) -> finish(store, WeatherError.BAD_KEY, Result.failure())
                e.code == 429 -> finish(store, WeatherError.LIMIT, Result.failure())     // повторимо за розкладом, а не одразу
                e.code == 401 || e.code == 403 -> finish(store, WeatherError.NETWORK, Result.failure())
                else -> retry(store, e)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {                         // мережа, TLS або несподіваний формат відповіді
            return if (obsolete()) Result.success() else retry(store, e)
        }
        if (obsolete()) return Result.success()
        store.save(weather)
        return finish(store, error, Result.success())
    }

    /**
     * Ліміт, збій, блокування сервісу чи хибний ключ не повинні лишати віджет без погоди: пробуємо сервіси без ключа.
     * Про відхилений ключ користувач має дізнатися, тому повертаємо й помилку.
     */
    private fun fetch(provider: Provider, place: Place, key: String): Pair<Weather, WeatherError?> = try {
        if (provider.needsKey && key.isEmpty()) throw HttpException(401)
        provider.fetch(place, key).copy(source = provider.title) to null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("WeatherWorker", "${provider.title}: ${(e as? HttpException)?.message ?: e.javaClass.simpleName}; пробуємо запасні")
        val w = listOf(Provider.OPEN_METEO, Provider.MET_NORWAY).filter { it != provider }
            .firstNotNullOfOrNull { spare ->
                try {
                    spare.fetch(place, "").copy(source = spare.title)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            } ?: throw e
        w to WeatherError.BAD_KEY.takeIf { e is HttpException && provider.rejectsKey(e.code) }
    }

    private fun retry(store: WeatherStore, e: Exception): Result {
        Log.w("WeatherWorker", "Погоду не отримано (спроба ${runAttemptCount + 1}): ${e.javaClass.simpleName}")
        // Планову роботу довго не повторюємо: далі її підхопить наступний період або [WeatherScheduler.WATCHDOG]
        val attempts = if (forced) 4 else 2
        return finish(store, WeatherError.NETWORK, if (runAttemptCount < attempts) Result.retry() else Result.failure())
    }

    private fun finish(store: WeatherStore, error: WeatherError?, result: Result): Result {
        if (error != null) store.error = error
        WidgetUpdater.updateAll(applicationContext, force = false)
        WeatherScheduler.arm(applicationContext)
        return result
    }

    companion object {
        /** Натиснули «Оновити» або змінили сервіс: завантажуємо, навіть якщо дані свіжі. */
        const val FORCE = "force"
        const val PLANNED = "planned"
        private val lock = Mutex()
    }
}

object WeatherScheduler {
    const val PERIODIC = "weather-periodic"
    const val ONCE = "weather-once"
    const val WATCHDOG = "ua.onestyle.widgets.WATCHDOG"
    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /**
     * Періодичне оновлення. Викликається з кожного onUpdate, тому за замовчуванням KEEP: наявний
     * розклад не скидається. [replace] — коли змінилися інтервал чи правила: час останнього запуску зберігається.
     * За розрядженої батареї планова робота чекає; погоду тоді оновлює [catchUp], коли телефоном користуються.
     */
    fun schedule(context: Context, replace: Boolean = false) {
        val store = WeatherStore(context)
        if (store.place == null || !WidgetUpdater.hasWeather(context)) return
        val request = PeriodicWorkRequestBuilder<WeatherWorker>(store.intervalMinutes.toLong(), TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
            .setInputData(workDataOf(WeatherWorker.PLANNED to true))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC, if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP, request,
        )
        arm(context)
    }

    /**
     * Негайне оновлення. Не викликайте його безумовно з onUpdate: коли черга WorkManager порожніє,
     * він вимикає свій receiver, система шле APPWIDGET_UPDATE — і вийде нескінченний цикл.
     */
    fun refreshNow(context: Context, force: Boolean = true) {
        if (WeatherStore(context).place == null) return
        val request = OneTimeWorkRequestBuilder<WeatherWorker>()
            .setInputData(workDataOf(WeatherWorker.FORCE to force))
            .setConstraints(online)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(ONCE, ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * Сторож на випадок, якщо оболонка не дала спрацювати WorkManager. Кожне вдале оновлення відсуває його далі, тож
     * за справного розкладу він не спрацьовує взагалі. Телефон не будить: прострочений приходить, щойно ввімкнуть екран.
     */
    fun arm(context: Context) {
        val store = WeatherStore(context)
        if (store.place == null || !WidgetUpdater.hasWeather(context)) return
        val age = store.weather?.let { System.currentTimeMillis() - it.time }?.takeIf { it >= 0 } ?: Long.MAX_VALUE
        // Дані вже застаріли (немає мережі, ліміт): перевіряємо знову не раніше ніж за пів години
        val delay = (period(context, store) + CATCH_UP_SLACK - age).coerceAtLeast(30 * 60_000L)
        context.getSystemService(AlarmManager::class.java)
            .setWindow(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + delay, CATCH_UP_SLACK, watchdog(context))
    }

    private fun watchdog(context: Context) = PendingIntent.getBroadcast(context, 0, Intent(context, SystemEventsReceiver::class.java).setAction(WATCHDOG),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** Вибраний інтервал, а в режимі енергозбереження — щонайменше три години. */
    private fun period(context: Context, store: WeatherStore): Long {
        val saver = context.getSystemService(PowerManager::class.java).isPowerSaveMode
        return (if (saver) maxOf(store.intervalMinutes, 180) else store.intervalMinutes) * 60_000L
    }

    /** До наступного оновлення ще понад пів інтервалу: повторний запит нічого не дасть. */
    fun isFresh(context: Context) = WeatherStore(context).run {
        val interval = intervalMinutes * 60_000L
        !isStale(period(context, this) - interval - interval / 2)
    }

    /** Наздоганяє пропущене оновлення: зі сторожа, onUpdate або відкритого застосунку. */
    fun catchUp(context: Context) {
        val store = WeatherStore(context)
        if (store.place == null || !store.isStale(period(context, store) - store.intervalMinutes * 60_000L + CATCH_UP_SLACK)) return
        val now = System.currentTimeMillis()
        val pause = if (store.error in listOf(WeatherError.LIMIT, WeatherError.BAD_KEY)) 60 * 60_000L else CATCH_UP_SLACK      // ліміт частіші запити не повернуть
        if (now - store.lastCatchUp in 0 until pause) return
        store.lastCatchUp = now
        refreshNow(context, force = false)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).run { cancelUniqueWork(PERIODIC); cancelUniqueWork(ONCE) }
        context.getSystemService(AlarmManager::class.java).cancel(watchdog(context))
    }

    fun isOnline(context: Context) = context.getSystemService(ConnectivityManager::class.java).activeNetwork != null

    private const val CATCH_UP_SLACK = 15 * 60_000L
}
