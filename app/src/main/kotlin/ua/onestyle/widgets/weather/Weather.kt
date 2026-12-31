package ua.onestyle.widgets.weather

import org.json.JSONArray
import org.json.JSONObject
import ua.onestyle.widgets.R
import java.time.LocalDate
import kotlin.math.roundToInt

/** Стан погоди, спільний для всіх провайдерів. */
enum class Condition(private val dayText: Int, private val nightText: Int, private val dayIcon: Int, private val nightIcon: Int) {
    CLEAR(R.string.wx_sunny, R.string.wx_clear, R.drawable.wx_clear_day, R.drawable.wx_clear_night),
    PARTLY(R.string.wx_partly, R.string.wx_partly, R.drawable.wx_partly_day, R.drawable.wx_partly_night),
    CLOUDY(R.string.wx_cloudy, R.drawable.wx_cloudy),
    FOG(R.string.wx_fog, R.drawable.wx_fog),
    DRIZZLE(R.string.wx_drizzle, R.drawable.wx_drizzle),
    RAIN(R.string.wx_rain, R.drawable.wx_rain),
    SHOWERS(R.string.wx_showers, R.drawable.wx_rain),
    FREEZING(R.string.wx_freezing, R.drawable.wx_freezing),
    SNOW(R.string.wx_snow, R.drawable.wx_snow),
    STORM(R.string.wx_storm, R.drawable.wx_storm);

    constructor(text: Int, icon: Int) : this(text, text, icon, icon)

    fun text(day: Boolean) = if (day) dayText else nightText
    fun icon(day: Boolean) = if (day) dayIcon else nightIcon
}

/** [region] — «Львівська область, Стрийський район»: однойменних пунктів в Україні багато. */
data class Place(val name: String, val lat: Double, val lon: Double, val region: String = "") {
    val label get() = if (region.isEmpty()) name else "$name, $region"
}

data class DayForecast(val date: LocalDate, val condition: Condition, val min: Double, val max: Double)

/** Погода в метричних одиницях (°C, м/с); у вибрані одиниці переводимо лише під час показу. */
data class Weather(
    val temperature: Double,
    val condition: Condition,
    val isDay: Boolean,
    val feelsLike: Double? = null,
    val humidity: Int? = null,
    val wind: Double? = null,
    val days: List<DayForecast> = emptyList(),
    val time: Long = 0,
    val source: String? = null,                                 // хто справді відповів: міг спрацювати запасний провайдер
) {
    fun toJson(): String = JSONObject()
        .put("t", temperature).put("c", condition.name).put("d", isDay)
        .putOpt("f", feelsLike).putOpt("h", humidity).putOpt("w", wind).put("time", time).putOpt("s", source)
        .put("days", JSONArray(days.map { JSONArray(listOf(it.date.toString(), it.condition.name, it.min, it.max)) }))
        .toString()

    companion object {
        fun fromJson(s: String): Weather = JSONObject(s).run {
            val a = getJSONArray("days")
            Weather(
                getDouble("t"), Condition.valueOf(getString("c")), getBoolean("d"),
                if (has("f")) getDouble("f") else null, if (has("h")) getInt("h") else null, if (has("w")) getDouble("w") else null,
                List(a.length()) { i -> a.getJSONArray(i).run { DayForecast(LocalDate.parse(getString(0)), Condition.valueOf(getString(1)), getDouble(2), getDouble(3)) } },
                getLong("time"), if (has("s")) getString("s") else null,
            )
        }
    }
}

enum class Units(val title: Int) {
    METRIC(R.string.units_c), IMPERIAL(R.string.units_f);

    fun temperature(celsius: Double): Int = (if (this == METRIC) celsius else celsius * 9 / 5 + 32).roundToInt()
    fun wind(ms: Double): Int = (if (this == METRIC) ms else ms * 2.23694).roundToInt()
    val windFormat get() = if (this == METRIC) R.string.wind_ms else R.string.wind_mph
}
