package ua.onestyle.widgets

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.provider.AlarmClock
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import ua.onestyle.widgets.data.Action
import ua.onestyle.widgets.data.Kind
import ua.onestyle.widgets.data.WidgetConfig
import ua.onestyle.widgets.data.Zone
import ua.onestyle.widgets.ui.ConfigActivity
import ua.onestyle.widgets.ui.WeatherActivity
import ua.onestyle.widgets.widget.RefreshReceiver
import ua.onestyle.widgets.widget.WidgetRenderer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 34, 36], qualifiers = EN)
class TapTest {
    private lateinit var host: Host
    private val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    private val calendar = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR)

    @Before fun setUp() { host = Host() }

    private fun install(pkg: String, vararg intents: Intent) {
        val pm = shadowOf(app.packageManager)
        val name = ComponentName(pkg, "$pkg.Main")
        pm.addActivityIfNotPresent(name).exported = true
        for (i in intents) pm.addIntentFilterForActivity(name, IntentFilter(i.action).apply {
            addCategory(Intent.CATEGORY_DEFAULT); i.categories?.forEach(::addCategory)
        })
    }

    private fun tap(kind: Kind, viewId: Int, c: WidgetConfig = WidgetConfig()): Intent? {
        val a = shadowOf(app as Application)
        while (a.nextStartedActivity != null) Unit
        host.inflate(WidgetRenderer(app, view()).render(kind, 7, c, android.util.SizeF(380f, 260f))).findViewById<View>(viewId).performClick()
        idle()
        return a.nextStartedActivity
    }

    @Test fun defaults() {
        install("com.android.deskclock", launcher, Intent(AlarmClock.ACTION_SHOW_ALARMS))
        install("com.xiaomi.calendar", launcher, calendar)
        install("com.miui.weather2", launcher)
        tap(Kind.CLOCK, R.id.clock_group)!!.let { assertEquals(AlarmClock.ACTION_SHOW_ALARMS, it.action); assertEquals("com.android.deskclock", it.component!!.packageName) }
        for ((k, id) in listOf(Kind.CLOCK to R.id.day_text, Kind.CLOCK to R.id.date_text, Kind.WEATHER to R.id.date_text, Kind.WEATHER_CLOCK to R.id.date_text))
            assertEquals("com.xiaomi.calendar", tap(k, id)!!.component!!.packageName)
        for (k in listOf(Kind.WEATHER, Kind.WEATHER_CLOCK)) assertEquals("com.miui.weather2", tap(k, R.id.weather)!!.component!!.packageName)
        assertEquals("com.android.deskclock", tap(Kind.WEATHER_CLOCK, R.id.clock_group)!!.component!!.packageName)
        for (k in Kind.entries) tap(k, R.id.widget_layout)!!.let {
            assertEquals(ConfigActivity::class.java.name, it.component!!.className); assertEquals(7, it.getIntExtra("appWidgetId", 0))
        }
    }

    @Test fun fallbacksWhenNothingInstalled() {
        assertEquals(WeatherActivity::class.java.name, tap(Kind.WEATHER, R.id.weather)!!.component!!.className)
        assertEquals(ConfigActivity::class.java.name, tap(Kind.CLOCK, R.id.clock_group)!!.component!!.className)
        assertEquals(ConfigActivity::class.java.name, tap(Kind.CLOCK, R.id.date_text)!!.component!!.className)
    }

    @Test fun customActions() {
        install("org.foo", launcher)
        fun c(a: String) = WidgetConfig(actions = mapOf(Zone.WEATHER to a))
        assertEquals("org.foo", tap(Kind.WEATHER, R.id.weather, c(Action.APP + "org.foo"))!!.component!!.packageName)
        assertEquals(ConfigActivity::class.java.name, tap(Kind.WEATHER, R.id.weather, c(Action.APP + "org.removed"))!!.component!!.className)
        shadowOf(app as Application).clearBroadcastIntents()
        assertNull(tap(Kind.WEATHER, R.id.weather, c(Action.REFRESH)))
        assertEquals(RefreshReceiver::class.java.name, shadowOf(app as Application).broadcastIntents.last().component!!.className)
        assertNull(tap(Kind.WEATHER, R.id.weather, c(Action.NONE)))
        assertEquals(RefreshReceiver.NOTHING, shadowOf(app as Application).broadcastIntents.last().action)
    }
}
