package ua.onestyle.widgets.weather

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import ua.onestyle.widgets.R

enum class WeatherError(val text: Int) {
    NO_PLACE(R.string.err_no_place), BAD_KEY(R.string.err_bad_key), LIMIT(R.string.err_limit), NETWORK(R.string.err_network)
}

/** Спільні для всіх віджетів налаштування погоди та кеш останньої відповіді. */
class WeatherStore(context: Context) {
    private val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val secrets = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)
    val cache: SharedPreferences = context.getSharedPreferences("weather", Context.MODE_PRIVATE)

    var place: Place?
        get() = settings.getString("place", null)?.let { Place(it, coordinate("lat"), coordinate("lon"), settings.getString("region", "").orEmpty()) }
        set(p) {
            if (p == place) return
            settings.edit {
                if (p == null) remove("place") else putString("place", p.name).putString("lat", p.lat.toString()).putString("lon", p.lon.toString()).putString("region", p.region)
            }
            cache.edit { clear() }                       // погода іншого міста не повинна лишатися на екрані
        }

    var provider: Provider
        get() = settings.getString("provider", null)?.let { n -> Provider.entries.firstOrNull { it.name == n } } ?: Provider.OPEN_METEO
        set(v) = settings.edit { putString("provider", v.name) }

    /** Чиї дані на екрані: з запасним провайдером це може бути не той, що вибраний. */
    val source: String get() = weather?.source ?: provider.title

    var units: Units
        get() = settings.getString("units", null)?.let { n -> Units.entries.firstOrNull { it.name == n } } ?: Units.METRIC
        set(v) = settings.edit { putString("units", v.name) }

    var intervalMinutes: Int
        get() = settings.getInt("interval", 60)
        set(v) = settings.edit { putInt("interval", v) }

    /** Окремий файл, виключений із резервної копії (xml/backup_rules.xml). */
    fun apiKey(p: Provider) = secrets.getString(slot(p), "").orEmpty()
    fun setApiKey(p: Provider, key: String) = secrets.edit { putString(slot(p), key.trim()) }
    private fun slot(p: Provider) = if (p == Provider.OPEN_WEATHER) "key" else "key_${p.name}"      // "key" — ще з версії 1.0

    val weather: Weather?
        get() = cache.getString("data", null)?.let { runCatching { Weather.fromJson(it) }.getOrNull() }

    var error: WeatherError?
        get() = cache.getString("error", null)?.let { n -> WeatherError.entries.firstOrNull { it.name == n } }
        set(v) = cache.edit { putString("error", v?.name) }

    fun save(w: Weather) = cache.edit { putString("data", w.toJson()).remove("error") }

    /** Дані старші за інтервал. Годинник могли перевести назад, тому «майбутній» час теж вважаємо застарілим. */
    fun isStale(slack: Long = 0): Boolean {
        val age = System.currentTimeMillis() - (weather?.time ?: return true)
        return age < 0 || age >= intervalMinutes * 60_000L + slack
    }

    var lastCatchUp: Long
        get() = cache.getLong("catchUp", 0)
        set(v) = cache.edit { putLong("catchUp", v) }

    private fun coordinate(key: String) = settings.getString(key, null)?.toDoubleOrNull() ?: 0.0
}
