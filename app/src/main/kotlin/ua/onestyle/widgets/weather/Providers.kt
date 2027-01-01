package ua.onestyle.widgets.weather

import org.json.JSONException
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

class HttpException(val code: Int) : IOException("HTTP $code")

object Http {
    /** MET Norway вимагає впізнаваний User-Agent з адресою, за якою можна зв'язатися з розробником. */
    private const val USER_AGENT = "OneStyleWidgets/1.0 https://github.com/CraftRom/OneStyleWidgets"

    /** Підміняють лише тести. */
    internal var transport: (String) -> String = ::download
    fun get(url: String) = transport(url)

    fun open(url: String) = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 15_000
        setRequestProperty("User-Agent", USER_AGENT)
    }

    private fun download(url: String): String {
        val c = open(url)
        try {
            if (c.responseCode !in 200..299) throw HttpException(c.responseCode)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}

/** Провайдер погоди. Щоб додати свій, досить нового елемента тут. */
enum class Provider(val title: String, val needsKey: Boolean = false) {
    /**
     * Google Maps Platform Weather API, потрібен власний ключ. Умови Google: підпис [GOOGLE_CREDIT] поруч із даними,
     * поточна погода в кеші до години; погодним застосункам у магазинах цей API використовувати не можна.
     */
    GOOGLE("Google Weather", needsKey = true) {
        private fun api(path: String, p: Place, key: String) = "https://weather.googleapis.com/v1/$path:lookup?location.latitude=${p.lat}" +
            "&location.longitude=${p.lon}&unitsSystem=METRIC&key=${URLEncoder.encode(key, "UTF-8")}"

        override fun url(p: Place, key: String) = api("currentConditions", p, key)
        override fun extraUrl(p: Place, key: String) = api("forecast/days", p, key) + "&days=5&pageSize=5"
        override fun rejectsKey(code: Int) = code == 400 || super.rejectsKey(code)     // хибний ключ — «400 API key not valid»

        // Google може не передавати поля з нульовим значенням, тож 0° — це об'єкт без degrees
        private fun JSONObject.degrees(name: String) = optJSONObject(name)?.optDouble("degrees", 0.0)
        private fun JSONObject.type() = optJSONObject("weatherCondition")?.optString("type").orEmpty()

        override fun parse(bodies: List<String>, zone: ZoneId): Weather {
            val o = JSONObject(bodies[0])
            val days = forecastRows(bodies, "forecastDays")
            return Weather(
                temperature = o.degrees("temperature") ?: throw IOException("Немає температури"),
                condition = google(o.type()),
                isDay = o.optBoolean("isDaytime"),
                feelsLike = o.degrees("feelsLikeTemperature"),
                humidity = o.number("relativeHumidity")?.toInt(),
                wind = o.optJSONObject("wind")?.optJSONObject("speed")?.let { it.optDouble("value", 0.0) / 3.6 },     // км/год → м/с
                days = days.mapNotNull { d ->
                    val date = d.optJSONObject("displayDate") ?: return@mapNotNull null
                    // Увечері денної частини сьогоднішнього дня може вже не бути
                    val type = listOf("daytimeForecast", "nighttimeForecast").firstNotNullOfOrNull { d.optJSONObject(it)?.type()?.ifEmpty { null } }
                    val day = optionalRow { LocalDate.of(date.getInt("year"), date.getInt("month"), date.getInt("day")) } ?: return@mapNotNull null
                    DayForecast(day, google(type.orEmpty()),
                        d.degrees("minTemperature") ?: return@mapNotNull null, d.degrees("maxTemperature") ?: return@mapNotNull null)
                },
            )
        }
    },

    /** Без ключа; безкоштовний доступ — для некомерційного використання. */
    OPEN_METEO("Open-Meteo") {
        override fun url(p: Place, key: String) = "https://api.open-meteo.com/v1/forecast?latitude=${p.lat}&longitude=${p.lon}" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,is_day" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min&wind_speed_unit=ms&timezone=auto&forecast_days=5"

        override fun parse(bodies: List<String>, zone: ZoneId): Weather {
            val o = JSONObject(bodies[0])
            val c = o.getJSONObject("current")
            val d = o.optJSONObject("daily")
            val dates = d?.optJSONArray("time") ?: JSONArray()
            return Weather(
                temperature = c.getDouble("temperature_2m"),
                condition = wmo(c.getInt("weather_code")),
                isDay = c.optInt("is_day", 1) == 1,
                feelsLike = c.number("apparent_temperature"),
                humidity = c.number("relative_humidity_2m")?.toInt(),
                wind = c.number("wind_speed_10m"),
                days = if (d == null) emptyList() else (0 until dates.length()).mapNotNull { i ->
                    optionalRow {
                        DayForecast(LocalDate.parse(dates.getString(i)), wmo(d.getJSONArray("weather_code").getInt(i)),
                            d.getJSONArray("temperature_2m_min").getDouble(i), d.getJSONArray("temperature_2m_max").getDouble(i))
                    }
                },
            )
        }
    },

    /** Норвезький метеоінститут, без ключа, ліцензія CC BY 4.0. */
    MET_NORWAY("MET Norway") {
        override fun url(p: Place, key: String) =
            // Не більше 4 знаків після коми: інакше сервер відповідає 403
            String.format(Locale.ROOT, "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.4f&lon=%.4f", p.lat, p.lon)

        override fun parse(bodies: List<String>, zone: ZoneId): Weather {
            val series = JSONObject(bodies[0]).getJSONObject("properties").getJSONArray("timeseries").objects()
            fun JSONObject.details() = getJSONObject("data").getJSONObject("instant").getJSONObject("details")
            fun JSONObject.symbol(): String? = getJSONObject("data").let { d ->
                listOf("next_1_hours", "next_6_hours", "next_12_hours").firstNotNullOfOrNull { d.optJSONObject(it)?.optJSONObject("summary")?.optString("symbol_code") }
            }
            // Відповідь може починатися з минулої години: беремо останній запис, що вже настав
            val now = Instant.now()
            val valid = series.mapNotNull { row ->
                optionalRow { row to Sample(Instant.parse(row.getString("time")), row.details().getDouble("air_temperature"), metNo(row.symbol().orEmpty())) }
            }.sortedBy { it.second.time }
            val first = (valid.lastOrNull { it.second.time <= now } ?: valid.firstOrNull())?.first ?: throw IOException("Немає температури")
            val symbol = first.symbol().orEmpty()
            val d = first.details()
            return Weather(
                temperature = d.getDouble("air_temperature"),
                condition = metNo(symbol),
                isDay = if (symbol.contains('_')) !symbol.endsWith("_night") else now.atZone(zone).hour in 6..20,
                humidity = d.number("relative_humidity")?.toInt(),
                wind = d.number("wind_speed"),
                days = daily(valid.map { it.second }, zone),
            )
        }
    },

    /** Потрібен власний ключ з openweathermap.org. */
    OPEN_WEATHER("OpenWeather", needsKey = true) {
        private fun api(path: String, p: Place, key: String) =
            "https://api.openweathermap.org/data/2.5/$path?lat=${p.lat}&lon=${p.lon}&units=metric&appid=${URLEncoder.encode(key, "UTF-8")}"

        override fun url(p: Place, key: String) = api("weather", p, key)
        override fun extraUrl(p: Place, key: String) = api("forecast", p, key)

        override fun parse(bodies: List<String>, zone: ZoneId): Weather {
            val o = JSONObject(bodies[0])
            val main = o.getJSONObject("main")
            val w = o.getJSONArray("weather").getJSONObject(0)
            val offset = ZoneOffset.ofTotalSeconds(o.optInt("timezone", 0))
            val forecast = forecastRows(bodies, "list")
            return Weather(
                temperature = main.getDouble("temp"),
                condition = openWeather(w.getInt("id")),
                isDay = !w.optString("icon").endsWith("n"),
                feelsLike = main.number("feels_like"),
                humidity = main.number("humidity")?.toInt(),
                wind = o.optJSONObject("wind")?.number("speed"),
                days = daily(forecast.mapNotNull { row ->
                    optionalRow {
                        Sample(Instant.ofEpochSecond(row.getLong("dt")), row.getJSONObject("main").getDouble("temp"),
                            openWeather(row.getJSONArray("weather").getJSONObject(0).getInt("id")))
                    }
                }, offset),
            )
        }
    };

    /** Відповідь означає, що ключ хибний або API для нього не ввімкнено. */
    open fun rejectsKey(code: Int) = needsKey && (code == 401 || code == 403)

    protected abstract fun url(p: Place, key: String): String
    protected open fun extraUrl(p: Place, key: String): String? = null
    abstract fun parse(bodies: List<String>, zone: ZoneId): Weather

    fun fetch(p: Place, key: String): Weather {
        val current = Http.get(url(p, key))
        // Поточні умови залишаються придатними навіть за окремого ліміту на прогноз.
        val forecast = extraUrl(p, key)?.let { try { Http.get(it) } catch (_: IOException) { null } }
        val weather = parse(listOfNotNull(current, forecast), ZoneId.systemDefault())
        if (!weather.temperature.isFinite()) throw IOException("Некоректна температура")
        return weather.copy(
            time = System.currentTimeMillis(),
            feelsLike = weather.feelsLike?.takeIf { it.isFinite() },
            wind = weather.wind?.takeIf { it.isFinite() },
            days = weather.days.filter { it.min.isFinite() && it.max.isFinite() && it.min <= it.max },
        )
    }
}

/** Підпис, якого вимагають умови Google. */
const val GOOGLE_CREDIT = "Source: Includes weather data from Google"

private class Sample(val time: Instant, val temp: Double, val condition: Condition)

/** Погодинні дані -> прогноз за днями; стан дня беремо з години, найближчої до полудня. */
private fun daily(samples: List<Sample>, zone: ZoneId): List<DayForecast> =
    samples.groupBy { it.time.atZone(zone).toLocalDate() }.map { (date, s) ->
        val noon = s.minBy { kotlin.math.abs(it.time.atZone(zone).hour - 13) }
        DayForecast(date, noon.condition, s.minOf { it.temp }, s.maxOf { it.temp })
    }.sortedBy { it.date }.take(5)

private fun JSONObject.number(key: String): Double? = optDouble(key).takeIf { it.isFinite() }
internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)

private fun forecastRows(bodies: List<String>, key: String) =
    bodies.getOrNull(1)?.let { optionalRow { JSONObject(it).getJSONArray(key).objects() } }.orEmpty()

/** Один пошкоджений запис не повинен приховувати решту прогнозу. */
private inline fun <T> optionalRow(read: () -> T): T? = try {
    read()
} catch (_: JSONException) {
    null
} catch (_: DateTimeException) {
    null
}

/** Коди WMO 4677. */
internal fun wmo(code: Int): Condition = when (code) {
    0, 1 -> Condition.CLEAR
    2 -> Condition.PARTLY
    45, 48 -> Condition.FOG
    51, 53, 55 -> Condition.DRIZZLE
    56, 57, 66, 67 -> Condition.FREEZING
    61, 63, 65 -> Condition.RAIN
    in 71..77, 85, 86 -> Condition.SNOW
    80, 81, 82 -> Condition.SHOWERS
    in 95..99 -> Condition.STORM
    else -> Condition.CLOUDY
}

internal fun metNo(symbol: String): Condition = when {
    "thunder" in symbol -> Condition.STORM
    "sleet" in symbol -> Condition.FREEZING
    "snow" in symbol -> Condition.SNOW
    "rainshowers" in symbol -> Condition.SHOWERS
    symbol.startsWith("lightrain") -> Condition.DRIZZLE
    "rain" in symbol -> Condition.RAIN
    "fog" in symbol -> Condition.FOG
    symbol.startsWith("clearsky") || symbol.startsWith("fair") -> Condition.CLEAR
    symbol.startsWith("partlycloudy") -> Condition.PARTLY
    else -> Condition.CLOUDY
}

/** Близько 130 типів Google: найважливіше явище впізнаємо за словами в назві. */
internal fun google(type: String): Condition {
    fun has(vararg words: String) = words.any { it in type }
    val rain = has("RAIN")
    return when {
        has("THUNDER", "LIGHTNING") -> Condition.STORM
        has("SLEET", "HAIL") || rain && has("SNOW") -> Condition.FREEZING
        has("SNOW") -> Condition.SNOW
        has("SHOWER") || rain && has("BRIEF", "PERIODIC") -> Condition.SHOWERS
        rain -> Condition.RAIN
        type == "FOG" -> Condition.FOG
        type == "MOSTLY_CLOUDY" -> Condition.CLOUDY
        has("CLOUD") && has("CLEAR", "PARTLY") || type == "WINDY" -> Condition.PARTLY
        has("CLEAR", "HOT") -> Condition.CLEAR
        else -> Condition.CLOUDY
    }
}

internal fun openWeather(id: Int): Condition = when (id) {
    in 200..299 -> Condition.STORM
    in 300..399 -> Condition.DRIZZLE
    511, in 611..616 -> Condition.FREEZING
    in 520..531 -> Condition.SHOWERS
    in 500..510 -> Condition.RAIN
    in 600..622 -> Condition.SNOW
    in 700..799 -> Condition.FOG
    800 -> Condition.CLEAR
    801, 802 -> Condition.PARTLY
    else -> Condition.CLOUDY
}
