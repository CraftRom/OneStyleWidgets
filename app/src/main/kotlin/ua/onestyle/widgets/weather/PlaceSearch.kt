package ua.onestyle.widgets.weather

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs

enum class Settlement { TOWN, VILLAGE, HAMLET }

/** Знайдений населений пункт. [parts] — від більшого до меншого: область, район, громада. */
data class Match(
    val name: String, val lat: Double, val lon: Double, val parts: List<String>, val country: String = "",
    val kind: Settlement? = null, val population: Long = 0,
) {
    val place get() = Place(name, lat, lon, parts.take(2).ifEmpty { listOf(country) }.filter { it.isNotEmpty() }.joinToString(", "))

    /** Той самий пункт з іншого джерела: центри в базах різняться на кілька кілометрів. */
    fun same(o: Match) = name.equals(o.name, true) && abs(lat - o.lat) < .06 && abs(lon - o.lon) < .09
}

/**
 * Пошук населеного пункту. Жодна база не повна: GeoNames, наприклад, не знаходить кирилицею Миколаїв
 * на Львівщині. Тому результати кількох джерел зливаються, а однойменні пункти розрізняє область і район.
 */
object PlaceSearch {
    private fun JSONObject.placeName() = (opt("name") as? String)?.trim()?.takeIf { it.isNotEmpty() }

    private val COORDINATES = Regex("""\s*(-?\d{1,2}(?:\.\d+)?)\s*[,;\s]\s*(-?\d{1,3}(?:\.\d+)?)\s*""")

    /** «49.52, 23.98» — координати, скопійовані з карти. */
    fun coordinates(query: String): Pair<Double, Double>? = COORDINATES.matchEntire(query)?.destructured
        ?.let { (lat, lon) -> lat.toDouble() to lon.toDouble() }?.takeIf { (lat, lon) -> abs(lat) <= 90 && abs(lon) <= 180 }

    /** Запит «Миколаїв, Львівська»: перша частина — назва, друга уточнює область чи район. */
    fun merge(query: String, sources: List<List<Match>>): List<Match> {
        val name = name(query)
        val hint = query.substringAfter(',', "").trim()
        val all = mutableListOf<Match>()
        for (m in sources.flatten()) {
            val i = all.indexOfFirst { it.same(m) }
            if (i < 0) all += m
            else all[i] = all[i].run { copy(population = maxOf(population, m.population), kind = kind ?: m.kind, parts = parts.ifEmpty { m.parts }) }
        }
        val near = all.filter { m -> (m.parts + m.country).any { it.contains(hint, true) } }
        return near.ifEmpty { all }.sortedWith(compareByDescending<Match> { it.name.equals(name, true) }.thenByDescending { it.population })
    }

    /** GeoNames має помилкові назви й старі райони, тому потрібен, лише коли OpenStreetMap недоступний або нічого не знайшов. */
    fun combine(query: String, osm: List<Match>?, system: List<Match>?, geoNames: List<Match>?) =
        merge(query, listOf(osm.orEmpty(), system.orEmpty(), if (osm.isNullOrEmpty()) geoNames.orEmpty() else emptyList()))

    fun name(query: String) = query.substringBefore(',').trim()

    // --- OpenStreetMap Nominatim: усі села з областю, районом і громадою. Лише за кнопкою «Знайти», не під час набору ---

    fun openStreetMap(query: String, language: String): List<Match> = parseOsm(Http.get(
        "https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&extratags=1&featureType=settlement&limit=40&accept-language=$language&q=${encode(query)}"))

    fun parseOsm(body: String): List<Match> = JSONArray(body).objects().mapNotNull { o ->
        val kind = when (o.optString("addresstype")) {
            "city", "town" -> Settlement.TOWN
            "village" -> Settlement.VILLAGE
            "hamlet", "isolated_dwelling" -> Settlement.HAMLET
            else -> return@mapNotNull null
        }
        val a = o.optJSONObject("address") ?: JSONObject()
        val name = o.placeName() ?: return@mapNotNull null
        val lat = o.optDouble("lat").takeIf { it in -90.0..90.0 } ?: return@mapNotNull null
        val lon = o.optDouble("lon").takeIf { it in -180.0..180.0 } ?: return@mapNotNull null
        Match(name, lat, lon,
            listOf("state", "district", "municipality").map(a::optString).filter { it.isNotEmpty() }.distinct(), a.optString("country"), kind,
            o.optJSONObject("extratags")?.optString("population")?.filter(Char::isDigit)?.toLongOrNull() ?: 0)
    }

    // --- Open-Meteo (GeoNames) ---

    /** Частина пунктів у GeoNames записана тільки латиницею, тому шукаємо й обидва варіанти транслітерації. */
    fun openMeteo(query: String, language: String): List<Match> {
        val name = name(query)
        val found = parseOpenMeteo(Http.get(url(name, language)))
        val latin = latin(name).flatMap { l ->
            runCatching { parseOpenMeteo(Http.get(url(l, language))) }.getOrDefault(emptyList())
                .filter { it.name.replace("’", "").replace("'", "").equals(l, true) }.map { it.copy(name = name) }
        }
        return found + latin
    }

    private fun url(name: String, language: String) =
        "https://geocoding-api.open-meteo.com/v1/search?count=100&language=$language&name=${encode(name)}"

    fun parseOpenMeteo(body: String): List<Match> = JSONObject(body).optJSONArray("results")?.objects().orEmpty()
        .filter { it.optString("feature_code", "PPL").startsWith("PPL") }                    // без аеропортів, гір тощо
        .mapNotNull { o ->
            val name = o.placeName() ?: return@mapNotNull null
            val lat = o.optDouble("latitude").takeIf { it in -90.0..90.0 } ?: return@mapNotNull null
            val lon = o.optDouble("longitude").takeIf { it in -180.0..180.0 } ?: return@mapNotNull null
            Match(name, lat, lon,
                listOf("admin1", "admin2", "admin3").map(o::optString).filter { it.isNotEmpty() }.distinct(), o.optString("country"), population = o.optLong("population"))
        }

    /** Українська латиницею: чинний стандарт (Mykolaiv) і BGN/PCGN (Mykolayiv). Не кирилиця — порожньо. */
    fun latin(name: String): List<String> {
        val s = name.lowercase(Locale.ROOT)
        if (s.none { it in 'а'..'я' || it in "іїєґ" }) return emptyList()
        fun convert(soft: Map<Char, String>) = buildString {
            s.forEachIndexed { i, c ->
                val start = i == 0 || !s[i - 1].isLetter() && s[i - 1] !in "'’ʼ"
                append((if (start) null else soft[c]) ?: LATIN[c] ?: c)
            }
        }.replace("zgh", "zh").replace(Regex("['’ʼ]"), "")
        return listOf(convert(STANDARD), convert(emptyMap())).distinct()
    }

    private val STANDARD = mapOf('є' to "ie", 'ї' to "i", 'й' to "i", 'ю' to "iu", 'я' to "ia")
    private val LATIN = "а a б b в v г h ґ g д d е e є ye ж zh з z и y і i ї yi й y к k л l м m н n о o п p р r с s т t у u ф f х kh ц ts ч ch ш sh щ shch ю yu я ya"
        .split(' ').chunked(2).associate { (c, l) -> c[0] to l } + ('ь' to "")

    private fun encode(s: String) = URLEncoder.encode(s, "UTF-8")
}
