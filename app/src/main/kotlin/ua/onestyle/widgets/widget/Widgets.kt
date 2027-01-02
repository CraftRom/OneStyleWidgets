package ua.onestyle.widgets.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.Toast
import ua.onestyle.widgets.R
import ua.onestyle.widgets.data.Kind
import ua.onestyle.widgets.data.WidgetConfigStore
import ua.onestyle.widgets.weather.Condition
import ua.onestyle.widgets.weather.Weather
import ua.onestyle.widgets.weather.WeatherScheduler
import ua.onestyle.widgets.weather.WeatherStore

/** Спільна поведінка трьох віджетів; різниться лише [kind]. */
abstract class BaseWidget(private val kind: Kind) : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        WidgetUpdater.update(context, kind, ids)
        if (kind != Kind.CLOCK) {
            WeatherScheduler.schedule(context)
            WeatherScheduler.catchUp(context)
        }
    }

    /** Розтягнули, стиснули, повернули екран або змінили сітку лаунчера: перемальовуємо під новий розмір. */
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        WidgetUpdater.update(context, kind, intArrayOf(id))
        if (kind != Kind.CLOCK) WeatherScheduler.catchUp(context)
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        WidgetConfigStore(context).run { ids.forEach(::delete) }
    }

    override fun onRestored(context: Context, oldIds: IntArray, newIds: IntArray) {
        WidgetConfigStore(context).remap(oldIds, newIds)
        // AppWidgetProvider одразу після onRestored викликає onUpdate з новими id.
    }

    /** Останній віджет цього типу прибрано: без погодних віджетів ні мережа, ні будильник не потрібні. */
    override fun onDisabled(context: Context) {
        if (!WidgetUpdater.hasWeather(context)) WeatherScheduler.cancel(context)
    }
}

class ClockWidget : BaseWidget(Kind.CLOCK)
class WeatherWidget : BaseWidget(Kind.WEATHER)
class WeatherClockWidget : BaseWidget(Kind.WEATHER_CLOCK)

object WidgetUpdater {
    private val providers = mapOf(
        Kind.CLOCK to ClockWidget::class.java, Kind.WEATHER to WeatherWidget::class.java, Kind.WEATHER_CLOCK to WeatherClockWidget::class.java,
    )

    fun component(context: Context, kind: Kind) = ComponentName(context, providers.getValue(kind))
    fun ids(context: Context, kind: Kind): IntArray = AppWidgetManager.getInstance(context).getAppWidgetIds(component(context, kind))
    fun hasWeather(context: Context) = listOf(Kind.WEATHER, Kind.WEATHER_CLOCK).any { ids(context, it).isNotEmpty() }

    fun kindOf(context: Context, id: Int): Kind? {
        val cls = AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider?.className ?: return null
        return providers.entries.firstOrNull { it.value.name == cls }?.key
    }

    /** У прев'ю без погоди показуємо зразок: видно, як виглядатиме віджет, а не порожнє місце. */
    fun renderer(context: Context, isPreview: Boolean = false) = WeatherStore(context).let {
        val weather = it.weather ?: if (isPreview) Weather(18.0, Condition.PARTLY, isDay = true, time = System.currentTimeMillis()) else null
        WidgetRenderer(context, WeatherView(weather, it.units, it.place?.name), isPreview = isPreview)
    }

    /**
     * Розміри віджета в dp для всіх орієнтацій (і складаних екранів). Не кожна оболонка заповнює
     * OPTION_APPWIDGET_SIZES; тоді портрет — це мінімальна ширина й максимальна висота, альбом — навпаки.
     */
    fun sizes(options: Bundle): List<SizeF> {
        val list: List<*>? = if (Build.VERSION.SDK_INT >= 33) options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
            else @Suppress("DEPRECATION") options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
        // Деякі лаунчери передають нульові розміри, доки сітка ще не готова.
        fun usable(size: SizeF) = size.width >= 20 && size.height >= 20
        val exact = list.orEmpty().filterIsInstance<SizeF>().filter(::usable).distinct()
        if (exact.isNotEmpty()) return exact
        return listOf(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH to AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,
            AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH to AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
            .map { (w, h) -> SizeF(options.getInt(w).toFloat(), options.getInt(h).toFloat()) }
            .filter(::usable).distinct()
    }

    fun updateAll(context: Context, force: Boolean = true) = Kind.entries.forEach { update(context, it, ids(context, it), force) }

    /**
     * Без [force] (фонова подія) перемальовуємо лише ті віджети, на яких справді щось зміниться: набір варіантів
     * під усі розміри важить десятки кілобайтів, і щогодини збирати та розпаковувати його в лаунчері дарма не варто.
     */
    fun update(context: Context, kind: Kind, ids: IntArray, force: Boolean = true) {
        if (ids.isEmpty()) return
        val manager = AppWidgetManager.getInstance(context)
        val configs = WidgetConfigStore(context)
        val renderer = renderer(context)
        for (id in ids) {
            val config = Wallpaper.resolve(context, configs.load(id))
            val sizes = sizes(manager.getAppWidgetOptions(id))
            val state = renderer.state(kind, id, config, sizes)
            if (!force && configs.drawn(id) == state) continue
            manager.updateAppWidget(id, renderer.render(kind, id, config, sizes))
            configs.setDrawn(id, state)
        }
        Wallpaper.watch(context)
        if (renderer.fixedMonth) MonthName.arm(context, tomorrow = renderer.weekly)
    }
}

/** Дія «Оновити погоду» і порожня дія «Нічого». */
class RefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == NOTHING) return
        val message = when {
            WeatherStore(context).place == null -> R.string.err_no_place
            !WeatherScheduler.isOnline(context) -> R.string.no_network      // робота дочекається мережі в черзі
            else -> R.string.refreshing
        }
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        WeatherScheduler.refreshNow(context)
    }

    companion object { const val NOTHING = "ua.onestyle.widgets.NOTHING" }
}

/**
 * Перезавантаження, оновлення APK, зміна мови / часу / часового поясу, видалення застосунків, а також наші будильники.
 * Час телефони звіряють з мережею самі, видаляють будь-що, тож перемальовуємо, лише коли це щось змінює на віджеті.
 */
class SystemEventsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return                    // явний Intent без дії системі не належить
        WidgetUpdater.updateAll(context, force = false)
        when (action) {
            // Після оновлення APK робота в черзі ще має правила попередньої версії
            Intent.ACTION_MY_PACKAGE_REPLACED -> WeatherScheduler.schedule(context, replace = true)
            Intent.ACTION_BOOT_COMPLETED -> WeatherScheduler.schedule(context)
            WeatherScheduler.WATCHDOG -> { WeatherScheduler.schedule(context); WeatherScheduler.catchUp(context) }
        }
    }
}
