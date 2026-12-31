package ua.onestyle.widgets

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.SizeF
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.onestyle.widgets.data.Kind
import ua.onestyle.widgets.data.Style
import ua.onestyle.widgets.data.Theme
import ua.onestyle.widgets.data.WidgetConfig
import ua.onestyle.widgets.data.WidgetConfigStore
import ua.onestyle.widgets.ui.ConfigActivity
import ua.onestyle.widgets.ui.MainActivity
import ua.onestyle.widgets.ui.WeatherActivity
import ua.onestyle.widgets.weather.Condition
import ua.onestyle.widgets.weather.DayForecast
import ua.onestyle.widgets.weather.Place
import ua.onestyle.widgets.weather.WeatherStore
import ua.onestyle.widgets.widget.WidgetRenderer
import java.time.LocalDate
import java.time.LocalDateTime

/** Знімки для README: build/shots/readme. У docs/images їх складає tools/make_readme_images.py. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = EN)
class ReadmeTest {
    @Before fun setUp() = setTime(LocalDateTime.of(2026, 12, 30, 15, 42))

    @Test fun widgets() {
        fun shot(name: String, kind: Kind, c: WidgetConfig) =
            Host().draw(WidgetRenderer(app, view(place = "Kyiv")).render(kind, 1, c, SizeF(W, H)), (W * DENSITY).toInt(), (H * DENSITY).toInt()).save("readme/$name")
        for (kind in Kind.entries) shot(kind.key, kind, WidgetConfig())
        shot("v2", Kind.CLOCK, WidgetConfig(Style.V2))
        shot("classic", Kind.WEATHER_CLOCK, WidgetConfig(Style.CLASSIC))
        shot("outline", Kind.CLOCK, WidgetConfig(Style.OUTLINE))
        shot("yellow", Kind.CLOCK, WidgetConfig(Style.YELLOW))
        shot("dynamic", Kind.WEATHER_CLOCK, WidgetConfig(theme = Theme.DYNAMIC, showIcon = true, showPlace = true))
        shot("dark", Kind.WEATHER, WidgetConfig(theme = Theme.DARK, showIcon = true, showPlace = true))
    }

    @Test fun screens() {
        noUpdates()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        WeatherStore(app).run {
            place = Place("Kyiv", 50.45, 30.52, "Ukraine")
            save(sample.copy(days = listOf(Condition.CLEAR, Condition.PARTLY, Condition.CLOUDY, Condition.RAIN, Condition.SNOW).mapIndexed { i, c -> DayForecast(LocalDate.of(2026, 12, 30).plusDays(i.toLong()), c, 9.0 - 2 * i, 18.0 - 3 * i) }))
        }
        addWidget(Kind.WEATHER_CLOCK, 1); WidgetConfigStore(app).save(1, WidgetConfig(showIcon = true))
        Robolectric.buildActivity(MainActivity::class.java).setup().get().shot("main")
        Robolectric.buildActivity(WeatherActivity::class.java).setup().get().shot("details")
        WeatherStore(app).save(sample.copy(time = System.currentTimeMillis()))          // свіжі дані: без позначки часу у прев'ю
        Robolectric.buildActivity(ConfigActivity::class.java, android.content.Intent().putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, 1)).setup().get().shot("config")
    }

    private fun Activity.shot(name: String) {
        idle()
        val v = window.decorView
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }.save("readme/$name")
    }

    private companion object { const val W = 340f; const val H = 200f }
}
