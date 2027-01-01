package ua.onestyle.widgets

import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.work.Configuration
import androidx.work.ListenableWorker.Result
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import ua.onestyle.widgets.data.Kind
import ua.onestyle.widgets.data.WidgetConfig
import ua.onestyle.widgets.weather.*
import ua.onestyle.widgets.widget.SystemEventsReceiver
import ua.onestyle.widgets.widget.WidgetRenderer
import ua.onestyle.widgets.widget.WidgetUpdater
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** Відповіді провайдерів — зразки за їхньою документацією, мережа не потрібна. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = EN)
class WeatherTest {
    private lateinit var store: WeatherStore
    private val kyiv = Place("Київ", 50.45, 30.52)

    @Before fun setUp() {
        setTime(LocalDateTime.of(2026, 12, 30, 15, 42))
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        store = WeatherStore(app)
    }

    @Test fun openMeteo() {
        val w = Provider.OPEN_METEO.parse(listOf("""{"current":{"time":"2026-12-30T15:30","interval":900,"temperature_2m":-1.4,"apparent_temperature":-5.2,"relative_humidity_2m":87,"weather_code":71,"wind_speed_10m":3.4,"is_day":0},
            "daily":{"time":["2026-12-30","2026-12-31"],"weather_code":[71,3],"temperature_2m_max":[0.3,1.0],"temperature_2m_min":[-3.1,-2.0]}}"""), ZoneOffset.UTC)
        assertEquals(-1, Units.METRIC.temperature(w.temperature)); assertEquals(29, Units.IMPERIAL.temperature(w.temperature))
        assertEquals(Condition.SNOW, w.condition); assertFalse(w.isDay); assertEquals(87, w.humidity)
        assertEquals(DayForecast(LocalDate.of(2026, 12, 31), Condition.CLOUDY, -2.0, 1.0), w.days[1])
        assertEquals(w, Weather.fromJson(w.toJson()))
    }

    @Test fun metNorway() {
        val hour = Instant.now().truncatedTo(ChronoUnit.HOURS)
        fun entry(t: Instant, temp: Double, sym: String, block: String = "next_1_hours") =
            """{"time":"$t","data":{"instant":{"details":{"air_temperature":$temp,"relative_humidity":80.4,"wind_speed":2.5}},"$block":{"summary":{"symbol_code":"$sym"}}}}"""
        val w = Provider.MET_NORWAY.parse(listOf("""{"properties":{"timeseries":[${entry(hour.minusSeconds(3600), 1.0, "fog")},${entry(hour, 4.6, "lightrainshowers_night")},
            ${entry(hour.plusSeconds(3600), 9.0, "cloudy")},${entry(hour.plusSeconds(86400), 7.0, "partlycloudy_day", "next_6_hours")}]}}"""), ZoneOffset.UTC)
        assertEquals(4.6, w.temperature, .001); assertEquals(Condition.SHOWERS, w.condition); assertFalse(w.isDay); assertEquals(80, w.humidity)
        assertEquals(Condition.PARTLY, w.days.last().condition); assertNull(w.feelsLike)
        assertEquals(w, Weather.fromJson(w.toJson()))
    }

    @Test fun openWeather() {
        val w = Provider.OPEN_WEATHER.parse(listOf(
            """{"weather":[{"id":802,"main":"Clouds","icon":"03d"}],"main":{"temp":18.2,"feels_like":17.9,"humidity":60},"wind":{"speed":4.1},"dt":1798645320,"timezone":7200}""",
            """{"list":[{"dt":1798632000,"main":{"temp":5},"weather":[{"id":500}]},{"dt":1798642800,"main":{"temp":9},"weather":[{"id":600}]}]}"""), ZoneOffset.UTC)
        assertEquals(Condition.PARTLY, w.condition); assertTrue(w.isDay); assertEquals(4.1, w.wind!!, .001)
        assertEquals(5.0, w.days[0].min, .001); assertEquals(9.0, w.days[0].max, .001)
    }

    @Test fun everyCodeMaps() {
        (0..99).forEach(::wmo); (200..810).forEach(::openWeather)
        assertEquals(Condition.STORM, metNo("heavyrainshowersandthunder_day")); assertEquals(Condition.FREEZING, metNo("sleet"))
        assertEquals(Condition.CLEAR, metNo("fair_night")); assertEquals(Condition.CLOUDY, metNo(""))
    }

    /** Поля — за схемою weather.googleapis.com/$discovery; нульові значення Google пропускає. */
    @Test fun google() {
        val now = """{"currentTime":"2026-12-30T13:42:00Z","timeZone":{"id":"Europe/Kyiv"},"isDaytime":true,"weatherCondition":{"type":"LIGHT_SNOW"},
            "temperature":{"degrees":-1.4,"unit":"CELSIUS"},"feelsLikeTemperature":{"unit":"CELSIUS"},"relativeHumidity":87,"wind":{"speed":{"value":18,"unit":"KILOMETERS_PER_HOUR"}}}"""
        fun day(d: Int, part: String) = """{"displayDate":{"year":2026,"month":12,"day":$d},$part,"maxTemperature":{"degrees":2.5},"minTemperature":{"degrees":-3}}"""
        val w = Provider.GOOGLE.parse(listOf(now, """{"forecastDays":[${day(30, """"nighttimeForecast":{"weatherCondition":{"type":"CLOUDY"}}""")},
            ${day(31, """"daytimeForecast":{"weatherCondition":{"type":"RAIN_SHOWERS"}},"nighttimeForecast":{"weatherCondition":{"type":"SNOW"}}""")}]}"""), ZoneOffset.UTC)
        assertEquals(-1.4, w.temperature, .001); assertEquals(Condition.SNOW, w.condition); assertTrue(w.isDay)
        assertEquals(0.0, w.feelsLike!!, .001); assertEquals(5.0, w.wind!!, .001); assertEquals(87, w.humidity)
        assertEquals(listOf(DayForecast(LocalDate.of(2026, 12, 30), Condition.CLOUDY, -3.0, 2.5), DayForecast(LocalDate.of(2026, 12, 31), Condition.SHOWERS, -3.0, 2.5)), w.days)
        for ((type, c) in mapOf("CLEAR" to Condition.CLEAR, "MOSTLY_CLEAR" to Condition.CLEAR, "PARTLY_CLOUDY" to Condition.PARTLY, "MOSTLY_CLOUDY" to Condition.CLOUDY,
            "CLOUDY_PERIODICALLY_CLEAR" to Condition.PARTLY, "FOG" to Condition.FOG, "CLEAR_AFTER_FOG_IN_THE_MORNING" to Condition.CLEAR, "WIND_AND_RAIN" to Condition.RAIN,
            "RAIN_AND_SNOW" to Condition.FREEZING, "CLEAR_WITH_BRIEF_RAIN" to Condition.SHOWERS, "SNOW_ACCOMPANIED_BY_LIGHTNING" to Condition.STORM,
            "CLEAR_WITH_SNOW_ALONG_THE_MOUNTAINS" to Condition.SNOW, "HAIL" to Condition.FREEZING, "TYPE_UNSPECIFIED" to Condition.CLOUDY)) assertEquals(type, c, google(type))
    }

    @Test fun partialForecastKeepsCurrentAndValidDays() {
        val w = Provider.OPEN_METEO.parse(listOf("""{"current":{"temperature_2m":7,"weather_code":3},
            "daily":{"time":["bad","2026-12-30","2026-12-31"],"weather_code":[3,0,1],
            "temperature_2m_min":[null,-2],"temperature_2m_max":[1,4,5]}}"""), ZoneOffset.UTC)
        assertEquals(7.0, w.temperature, .001)
        assertEquals(listOf(DayForecast(LocalDate.of(2026, 12, 30), Condition.CLEAR, -2.0, 4.0)), w.days)
        val current = """{"main":{"temp":3.5},"weather":[{"id":800}]}"""
        assertTrue(Provider.OPEN_WEATHER.parse(listOf(current, "<html>"), ZoneOffset.UTC).days.isEmpty())
        val real = Http.transport
        try {
            Http.transport = { if ("forecast" in it) throw HttpException(429) else current }
            val actual = Provider.OPEN_WEATHER.fetch(kyiv, "test")
            assertEquals(3.5, actual.temperature, .001)
            assertTrue(actual.days.isEmpty())
        } finally { Http.transport = real }
    }

    @Test fun invalidLocationsDoNotHideValidMatches() {
        val osm = PlaceSearch.parseOsm("""[null,{"addresstype":"town","name":"bad","lat":"NaN","lon":"0"},
            {"addresstype":"city","name":"Kyiv","lat":"50.45","lon":"30.52"}]""")
        val geo = PlaceSearch.parseOpenMeteo("""{"results":[{"name":"bad","longitude":20},
            {"name":"bad","latitude":10,"longitude":181},{"name":"Kyiv","latitude":50.45,"longitude":30.52}]}""")
        assertEquals(Place("Kyiv", 50.45, 30.52), osm.single().place)
        assertEquals(osm.single().place, geo.single().place)
    }

    @Test fun placeQueries() {
        assertEquals(listOf("mykolaiv", "mykolayiv"), PlaceSearch.latin("Миколаїв")); assertEquals("zhurivka", PlaceSearch.latin("Журівка").first())
        assertEquals(listOf("bila tserkva"), PlaceSearch.latin("Біла Церква")); assertTrue(PlaceSearch.latin("Lviv").isEmpty())
        assertEquals(49.52 to 23.98, PlaceSearch.coordinates(" 49.52, 23.98")); assertNull(PlaceSearch.coordinates("Львів")); assertNull(PlaceSearch.coordinates("95 10"))
    }

    /** Чотири однойменні пункти: усі видно, усі різні, дублікати з різних баз злито. */
    @Test fun sameNames() {
        val osm = PlaceSearch.parseOsm("""[
            {"lat":"46.9758","lon":"31.9939","addresstype":"city","name":"Миколаїв","address":{"city":"Миколаїв","district":"Миколаївський район","state":"Миколаївська область","country":"Україна"},"extratags":{"population":"470011"}},
            {"lat":"49.5237","lon":"23.9853","addresstype":"town","name":"Миколаїв","address":{"town":"Миколаїв","municipality":"Миколаївська міська громада","district":"Стрийський район","state":"Львівська область","country":"Україна"}},
            {"lat":"50.3413","lon":"24.9773","addresstype":"village","name":"Миколаїв","address":{"village":"Миколаїв","district":"Шептицький район","state":"Львівська область","country":"Україна"},"extratags":{"population":"250"}},
            {"lat":"49.5","lon":"24","addresstype":"road","name":"Миколаїв","address":{}}]""")
        assertEquals(3, osm.size)
        Http.transport.let { real ->
            try {
                Http.transport = { url -> when {
                    "name=mykolayiv" in url -> """{"results":[{"name":"Mykolayiv","latitude":49.5255,"longitude":23.9779,"feature_code":"PPLA3","admin1":"Львівська Область","population":14498},{"name":"Mykolayivka","latitude":1,"longitude":1}]}"""
                    "name=mykolaiv" in url -> "{}"
                    else -> """{"results":[{"name":"Миколаївка","latitude":47.5,"longitude":30.7,"feature_code":"PPL","admin1":"Одеська Область","population":3629},{"name":"Миколаїв","latitude":46.97,"longitude":31.99,"feature_code":"AIRP"},
                        {"name":"Миколаїв","latitude":49.58312,"longitude":26.84092,"feature_code":"PPL","admin1":"Хмельницька область","country":"Україна"}]}"""
                } }
                val meteo = PlaceSearch.openMeteo("Миколаїв", "uk")
                val all = PlaceSearch.merge("Миколаїв", listOf(osm, meteo))
                assertEquals(listOf(470011L, 14498L, 250L, 0L, 3629L), all.map { it.population })
                assertEquals(3, PlaceSearch.combine("Миколаїв", osm, null, meteo).size); assertEquals(meteo.size, PlaceSearch.combine("Миколаїв", null, null, meteo).size)
                assertEquals("Миколаїв, Львівська область, Стрийський район", all[1].place.label)
                assertEquals(all.size, all.map { it.place.label }.toSet().size)
                assertEquals(listOf("Стрийський район", "Шептицький район"), PlaceSearch.merge("Миколаїв, львівська", listOf(osm, meteo)).map { it.parts[1] })
            } finally { Http.transport = real }
        }
        assertEquals("X", PlaceSearch.parseOpenMeteo("""{"results":[{"name":"X","latitude":1,"longitude":2}]}""")[0].place.label)
        assertTrue(PlaceSearch.parseOpenMeteo("{}").isEmpty())
    }

    @Test fun regionAndKeysAreStored() {
        val p = Place("Миколаїв", 49.52, 23.98, "Львівська область"); store.place = p
        assertEquals(p, WeatherStore(app).place)
        store.setApiKey(Provider.GOOGLE, " g "); store.setApiKey(Provider.OPEN_WEATHER, "o")
        assertEquals("g", store.apiKey(Provider.GOOGLE)); assertEquals("o", store.apiKey(Provider.OPEN_WEATHER))
    }

    @Test fun staleness() {
        assertTrue(store.isStale())
        store.save(sample.copy(time = System.currentTimeMillis())); assertFalse(store.isStale()); assertFalse(store.isStale(900_000))
        store.save(sample.copy(time = System.currentTimeMillis() - 61 * 60_000)); assertTrue(store.isStale()); assertFalse(store.isStale(900_000))
        store.save(sample.copy(time = System.currentTimeMillis() + 60_000)); assertTrue(store.isStale())
    }

    @Test fun changingPlaceDropsCache() {
        store.place = kyiv; store.save(sample); store.place = kyiv
        assertEquals(sample, store.weather)
        store.place = kyiv.copy(name = "Інше", lat = 1.0)
        assertNull(store.weather)
    }

    @Test fun obsoleteWeatherDoesNotReplaceDataOrErrors() {
        val real = Http.transport
        try {
            store.place = kyiv
            store.save(sample)
            Http.transport = {
                store.provider = Provider.MET_NORWAY
                """{"current":{"temperature_2m":7.0,"weather_code":3}}"""
            }
            assertEquals(Result.success(), worker(WeatherWorker.FORCE))
            assertEquals(sample, store.weather)

            store.provider = Provider.OPEN_WEATHER
            store.setApiKey(Provider.OPEN_WEATHER, "old")
            Http.transport = {
                store.setApiKey(Provider.OPEN_WEATHER, "new")
                throw HttpException(401)
            }
            assertEquals(Result.success(), worker(WeatherWorker.FORCE))
            assertNull(store.error)
            assertEquals(sample, store.weather)

            Http.transport = {
                store.place = Place("Львів", 49.84, 24.03)
                throw HttpException(503)
            }
            assertEquals(Result.success(), worker(WeatherWorker.FORCE))
            assertNull(store.error)
            assertNull(store.weather)
        } finally { Http.transport = real }
    }

    @Test fun workerErrorsKeepCache() {
        fun run() = runBlocking { TestListenableWorkerBuilder<WeatherWorker>(app).build().doWork() }
        assertEquals(Result.failure(), run()); assertEquals(WeatherError.NO_PLACE, store.error)
        val real = Http.transport
        Http.transport = { throw HttpException(503) }
        store.place = kyiv; store.provider = Provider.OPEN_WEATHER; store.save(sample)
        assertEquals(Result.failure(), run()); assertEquals(WeatherError.BAD_KEY, store.error); assertEquals(sample, store.weather)
        Http.transport = real
    }

    /** Ліміт Open-Meteo (429) → дані з MET Norway; обидва недоступні → старі дані й причина. */
    @Test fun spareProvider() {
        fun run() = worker(WeatherWorker.FORCE)
        val real = Http.transport
        try {
            store.place = kyiv
            Http.transport = { url ->
                if ("open-meteo" in url) throw HttpException(429)
                """{"properties":{"timeseries":[{"time":"${Instant.now()}","data":{"instant":{"details":{"air_temperature":4.6}},"next_1_hours":{"summary":{"symbol_code":"rain"}}}}]}}"""
            }
            assertEquals(Result.success(), run()); assertEquals("MET Norway", store.source); assertEquals(4.6, store.weather!!.temperature, .001); assertNull(store.error)
            Http.transport = { throw HttpException(429) }
            assertEquals(Result.failure(), run()); assertEquals(WeatherError.LIMIT, store.error); assertEquals(4.6, store.weather!!.temperature, .001)
            store.provider = Provider.OPEN_WEATHER; store.setApiKey(Provider.OPEN_WEATHER, "x")
            Http.transport = { throw HttpException(401) }
            assertEquals(Result.failure(), run()); assertEquals(WeatherError.BAD_KEY, store.error)
            // Google з хибним ключем відповідає 400: погода є із запасного сервісу, а помилку видно
            store.provider = Provider.GOOGLE; store.setApiKey(Provider.GOOGLE, "bad")
            Http.transport = { url ->
                if ("googleapis" in url) throw HttpException(400)
                """{"current":{"temperature_2m":7.0,"weather_code":3}}"""
            }
            assertEquals(Result.success(), run()); assertEquals("Open-Meteo", store.source); assertEquals(7.0, store.weather!!.temperature, .001); assertEquals(WeatherError.BAD_KEY, store.error)
        } finally { Http.transport = real }
    }

    @Test fun scheduling() {
        fun states(n: String) = WorkManager.getInstance(app).getWorkInfosForUniqueWork(n).get().map { it.state }
        WeatherScheduler.schedule(app); WeatherScheduler.refreshNow(app)
        assertTrue(states(WeatherScheduler.PERIODIC).isEmpty() && states(WeatherScheduler.ONCE).isEmpty())
        store.place = kyiv
        WeatherScheduler.schedule(app); assertTrue(states(WeatherScheduler.PERIODIC).isEmpty())      // самому годиннику погода не потрібна
        addWidget(Kind.WEATHER, 1)
        repeat(3) { WeatherScheduler.schedule(app) }                         // повторні onUpdate не плодять роботу
        assertEquals(listOf(WorkInfo.State.ENQUEUED), states(WeatherScheduler.PERIODIC))
        WeatherScheduler.catchUp(app); assertEquals(1, states(WeatherScheduler.ONCE).size)
        WeatherScheduler.cancel(app); assertEquals(listOf(WorkInfo.State.CANCELLED), states(WeatherScheduler.PERIODIC))
    }

    private fun worker(vararg flags: String) = runBlocking {
        TestListenableWorkerBuilder<WeatherWorker>(app).setInputData(workDataOf(*flags.map { it to true }.toTypedArray())).build().doWork()
    }

    /** Свіжі дані вдруге не завантажуємо; кнопка «Оновити» завантажує завжди; без погодних віджетів розклад гасне. */
    @Test fun noNeedlessRequests() {
        val real = Http.transport; var requests = 0
        Http.transport = { requests++; """{"current":{"temperature_2m":7.0,"weather_code":3}}""" }
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        try {
            store.place = kyiv
            worker(WeatherWorker.PLANNED); assertEquals(0, requests)
            addWidget(Kind.WEATHER, 1)
            worker(WeatherWorker.PLANNED); worker(); worker(WeatherWorker.PLANNED); assertEquals(1, requests)
            worker(WeatherWorker.FORCE); assertEquals(2, requests)
            fun age(minutes: Int) = store.save(store.weather!!.copy(time = System.currentTimeMillis() - minutes * 60_000L))
            age(25); worker(WeatherWorker.PLANNED); assertEquals(2, requests)
            age(58); worker(WeatherWorker.PLANNED); assertEquals(3, requests)
            power.setIsPowerSaveMode(true)
            age(120); worker(WeatherWorker.PLANNED); assertEquals(3, requests)
            age(178); worker(WeatherWorker.PLANNED); assertEquals(4, requests)
        } finally { Http.transport = real; power.setIsPowerSaveMode(false) }
    }

    /** Сторож не будить телефон, відсувається після кожного оновлення і зникає разом з останнім погодним віджетом. */
    @Test fun watchdog() {
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        fun minutes() = alarms.scheduledAlarms.single().run { assertEquals(AlarmManager.ELAPSED_REALTIME, type); (triggerAtMs - SystemClock.elapsedRealtime()) / 60_000.0 }
        store.place = kyiv; WeatherScheduler.arm(app); assertTrue(alarms.scheduledAlarms.isEmpty())
        addWidget(Kind.WEATHER_CLOCK, 1)
        WeatherScheduler.arm(app); assertEquals(30.0, minutes(), 1.0)                  // даних ще немає
        store.save(sample.copy(time = System.currentTimeMillis())); WeatherScheduler.schedule(app); assertEquals(75.0, minutes(), 1.0)
        WeatherScheduler.cancel(app); assertTrue(alarms.scheduledAlarms.isEmpty())
        // Спрацював на застарілих даних: ставить роботу в чергу й заводить себе знову
        store.save(sample.copy(time = System.currentTimeMillis() - 5 * 3_600_000L))
        SystemEventsReceiver().onReceive(app, Intent(WeatherScheduler.WATCHDOG))
        assertEquals(listOf(WorkInfo.State.ENQUEUED), WorkManager.getInstance(app).getWorkInfosForUniqueWork(WeatherScheduler.ONCE).get().map { it.state })
        assertEquals(30.0, minutes(), 1.0)
    }

    /** Фонова подія перемальовує віджет, лише коли на ньому щось зміниться. */
    @Test fun redrawOnlyOnChange() {
        val manager = shadowOf(AppWidgetManager.getInstance(app)); manager.setAlwaysRecreateViewsDuringUpdate(true)
        addWidget(Kind.WEATHER, 1); addWidget(Kind.CLOCK, 2)
        val fresh = sample.copy(time = System.currentTimeMillis())
        store.place = kyiv; store.save(fresh); WidgetUpdater.updateAll(app)
        var last = listOf(1, 2).map(manager::getViewFor)
        /** Які віджети перемальовано. */
        fun drawn(event: () -> Unit): List<Int> { event(); val now = listOf(1, 2).map(manager::getViewFor); return listOf(1, 2).filterIndexed { i, _ -> now[i] !== last[i] }.also { last = now } }
        fun event(action: String) = SystemEventsReceiver().onReceive(app, Intent(action))
        assertEquals(emptyList<Int>(), drawn { WidgetUpdater.updateAll(app, force = false) })
        assertEquals(emptyList<Int>(), drawn { store.save(fresh.copy(temperature = 18.3, humidity = 50, time = fresh.time + 1)); WidgetUpdater.updateAll(app, force = false) })
        assertEquals(listOf(1), drawn { store.save(fresh.copy(temperature = 19.0)); WidgetUpdater.updateAll(app, force = false) })
        assertEquals(emptyList<Int>(), drawn { event(Intent.ACTION_TIME_CHANGED); event(Intent.ACTION_PACKAGE_FULLY_REMOVED) })
        // 12/24 перемикає сам лаунчер
        assertEquals(emptyList<Int>(), drawn { Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12"); event(Intent.ACTION_TIME_CHANGED) })
        assertEquals(listOf(1, 2), drawn { Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 5); event(Intent.ACTION_BOOT_COMPLETED) })
        assertEquals(listOf(1, 2), drawn { WidgetUpdater.updateAll(app) })
    }

    /** Застарілі дані не видаємо за свіжі: через 6 годин з'являється час, через добу — дата. */
    @Test fun oldDataIsMarked() {
        fun text(hours: Int) = WidgetRenderer(app, view(sample.copy(time = sample.time - hours * 3_600_000L))).state(Kind.WEATHER, 1, WidgetConfig(), emptyList()).substringAfter("Sunny").substringBefore("]")
        assertEquals(" 18°", text(5)); assertTrue(text(7), Regex(" 18° · \\d+:\\d\\d").matches(text(7))); assertTrue(text(30), Regex(" 18° · \\d+/\\d+").matches(text(30)))
    }
}
