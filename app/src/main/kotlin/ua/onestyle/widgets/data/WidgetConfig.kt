package ua.onestyle.widgets.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import ua.onestyle.widgets.R

/** Три віджети оригіналу. [key] — перша частина ключа в Layouts.table. */
enum class Kind(val key: String, val title: Int, val description: Int) {
    CLOCK("clock", R.string.w_clock, R.string.desc_clock),
    WEATHER("weather", R.string.w_weather, R.string.desc_weather),
    WEATHER_CLOCK("wclock", R.string.w_wclock, R.string.desc_wclock);

    val styles: List<Style>
        get() = if (this == CLOCK) listOf(Style.V3, Style.V2, Style.OUTLINE, Style.YELLOW) else listOf(Style.V3, Style.V2, Style.CLASSIC)

    val zones: List<Zone>
        get() = when (this) {
            CLOCK -> listOf(Zone.CLOCK, Zone.DATE, Zone.OTHER)
            WEATHER -> listOf(Zone.WEATHER, Zone.DATE, Zone.OTHER)
            WEATHER_CLOCK -> listOf(Zone.CLOCK, Zone.WEATHER, Zone.DATE, Zone.OTHER)
        }
}

enum class Style(val title: Int) {
    V3(R.string.style_v3), V2(R.string.style_v2), CLASSIC(R.string.style_classic),
    OUTLINE(R.string.style_outline), YELLOW(R.string.style_yellow);

    /** Спецстилі мають власні кольори й ніколи не фарбують «1» у червоний. */
    val ownColors get() = this == OUTLINE || this == YELLOW
}

enum class Theme(val title: Int) {
    WALLPAPER(R.string.theme_wallpaper), WALLPAPER_DARK(R.string.theme_wallpaper_dark),
    SYSTEM(R.string.theme_system), LIGHT(R.string.theme_light), DARK(R.string.theme_dark), DYNAMIC(R.string.theme_dynamic);

    val transparent get() = this == WALLPAPER || this == WALLPAPER_DARK
}

/** Кегль: рівно як в оригіналі (у малому віджеті менший) або розтягнутий на весь віджет. */
enum class Scale(val title: Int) { ORIGINAL(R.string.scale_original), FILL(R.string.scale_fill) }

enum class Hours(val title: Int) { SYSTEM(R.string.hours_system), H12(R.string.hours_12), H24(R.string.hours_24) }

/** Зони натискання та їхня дія за замовчуванням. */
enum class Zone(val title: Int, val default: String) {
    CLOCK(R.string.zone_clock, Action.CLOCK),
    DATE(R.string.zone_date, Action.CALENDAR),
    WEATHER(R.string.zone_weather, Action.WEATHER),
    OTHER(R.string.zone_other, Action.CONFIG),
}

/** Дія зберігається рядком; для довільного застосунку — "app:<package>". */
object Action {
    const val CLOCK = "clock"
    const val CALENDAR = "calendar"
    const val WEATHER = "weather"
    const val DETAILS = "details"
    const val REFRESH = "refresh"
    const val CONFIG = "config"
    const val NONE = "none"
    const val APP = "app:"

    val titles = linkedMapOf(
        CLOCK to R.string.a_clock, CALENDAR to R.string.a_calendar, WEATHER to R.string.a_weather,
        DETAILS to R.string.a_details, REFRESH to R.string.a_refresh, CONFIG to R.string.a_config, NONE to R.string.a_none,
    )
}

/** Налаштування одного екземпляра віджета. */
data class WidgetConfig(
    val style: Style = Style.V3,
    val theme: Theme = Theme.WALLPAPER,
    val scale: Scale = Scale.ORIGINAL,
    val redOne: Boolean = true,
    val hours: Hours = Hours.SYSTEM,
    val showIcon: Boolean = false,
    val showPlace: Boolean = false,
    val showUpdated: Boolean = false,
    /** Легка тінь під текстом та іконкою; потрібна лише без підкладки. */
    val shadow: Boolean = true,
    /** Колір тексту за шпалерами; діє лише без підкладки. */
    val autoColor: Boolean = false,
    /** Режим сумісності: лише прості написи без накладок — для лаунчерів, які складніше малюють із помилками. */
    val simple: Boolean = false,
    val actions: Map<Zone, String> = emptyMap(),
) {
    fun action(zone: Zone) = actions[zone] ?: zone.default
}

/** Зберігає WidgetConfig за appWidgetId. */
class WidgetConfigStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    fun load(id: Int): WidgetConfig {
        val d = WidgetConfig()
        return WidgetConfig(
            style = enum(id, "style", d.style),
            theme = enum(id, "theme", d.theme),
            scale = enum(id, "scale", d.scale),
            redOne = prefs.getBoolean("$id.red", d.redOne),
            hours = enum(id, "hours", d.hours),
            showIcon = prefs.getBoolean("$id.icon", d.showIcon),
            showPlace = prefs.getBoolean("$id.place", d.showPlace),
            showUpdated = prefs.getBoolean("$id.updated", d.showUpdated),
            shadow = prefs.getBoolean("$id.shadow", d.shadow),
            autoColor = prefs.getBoolean("$id.autoColor", d.autoColor),
            simple = prefs.getBoolean("$id.simple", d.simple),
            actions = Zone.entries.mapNotNull { z -> prefs.getString("$id.tap.$z", null)?.let { z to it } }.toMap(),
        )
    }

    fun save(id: Int, c: WidgetConfig) = prefs.edit { write(id, c) }

    private fun SharedPreferences.Editor.write(id: Int, c: WidgetConfig) {
        putString("$id.style", c.style.name)
        putString("$id.theme", c.theme.name)
        putString("$id.scale", c.scale.name)
        putBoolean("$id.red", c.redOne)
        putString("$id.hours", c.hours.name)
        putBoolean("$id.icon", c.showIcon)
        putBoolean("$id.place", c.showPlace)
        putBoolean("$id.updated", c.showUpdated)
        putBoolean("$id.shadow", c.shadow)
        putBoolean("$id.autoColor", c.autoColor)
        putBoolean("$id.simple", c.simple)
        Zone.entries.forEach { z -> putString("$id.tap.$z", c.actions[z]) }
    }

    /** Що саме намальовано на віджеті, див. WidgetRenderer.state. */
    fun drawn(id: Int): String? = prefs.getString("$id.drawn", null)
    fun setDrawn(id: Int, state: String) = prefs.edit { putString("$id.drawn", state) }

    fun delete(id: Int) = prefs.edit { prefs.all.keys.filter { it.startsWith("$id.") }.forEach(::remove) }

    /** Після відновлення з резервної копії лаунчер видає віджетам нові id. */
    fun remap(oldIds: IntArray, newIds: IntArray) {
        if (oldIds.size != newIds.size) return
        val saved = oldIds.map(::load)
        val affected = (oldIds + newIds).toSet()
        prefs.edit {
            prefs.all.keys.filter { it.substringBefore('.').toIntOrNull() in affected }.forEach(::remove)
            newIds.forEachIndexed { i, id -> write(id, saved[i]) }
        }
    }

    private inline fun <reified T : Enum<T>> enum(id: Int, key: String, default: T): T =
        prefs.getString("$id.$key", null)?.let { n -> enumValues<T>().firstOrNull { it.name == n } } ?: default
}
