package ua.onestyle.widgets

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import android.widget.RemoteViews
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import ua.onestyle.widgets.data.Kind
import ua.onestyle.widgets.weather.Condition
import ua.onestyle.widgets.weather.Units
import ua.onestyle.widgets.weather.Weather
import ua.onestyle.widgets.widget.WeatherView
import ua.onestyle.widgets.widget.WidgetUpdater
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import java.util.TimeZone

const val EN = "en-rUS-w411dp-h891dp-420dpi"
const val UK = "uk-rUA-w411dp-h891dp-420dpi"
const val DENSITY = 2.625f

val app: Context get() = RuntimeEnvironment.getApplication()
fun idle() = shadowOf(Looper.getMainLooper()).idle()

fun setTime(t: LocalDateTime) {
    TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    Locale.setDefault(app.resources.configuration.locales[0])
    Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    setTimeOnly(t)
}

private val now get() = org.robolectric.shadows.ShadowSystem.currentTimeMillis()
fun setTimeOnly(t: LocalDateTime) { ua.onestyle.widgets.widget.MonthName.now = { now }; android.os.SystemClock.setCurrentTimeMillis(t.toInstant(ZoneOffset.UTC).toEpochMilli()) }

val sample = Weather(18.2, Condition.CLEAR, true, 17.0, 45, 3.0, time = LocalDate.of(2026, 12, 30).atTime(14, 5).toInstant(ZoneOffset.UTC).toEpochMilli())
fun view(w: Weather? = sample, place: String? = "Київ") = WeatherView(w, Units.METRIC, place, now = sample.time)

fun addWidget(kind: Kind, id: Int) = shadowOf(AppWidgetManager.getInstance(app))
    .addBoundWidget(id, AppWidgetProviderInfo().apply { provider = WidgetUpdater.component(app, kind); initialLayout = R.layout.w_clock_wall })

/** Головний екран раз на добу питає GitHub про оновлення; тестам це не потрібно. */
fun noUpdates() { ua.onestyle.widgets.update.Updater.instance = ua.onestyle.widgets.update.Updater(app).apply { isAutomatic = false } }

/** Малює RemoteViews так, як це робить лаунчер: apply() у чужому контейнері. */
class Host {
    val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    /** Лаунчер HyperOS малює зі своєю щільністю екрана, відмінною від щільності застосунків. */
    var density = 1f
    private val context: Context get() = if (density == 1f) activity else activity.createConfigurationContext(
        android.content.res.Configuration(activity.resources.configuration).apply { densityDpi = (densityDpi * density).toInt() })

    /** TextClock у HyperOS показує голий текст: розмітка (spans) з формату губиться, місяць — у називному відмінку. */
    var hyperOs = false
    private fun strip(v: View) {
        if (v is android.widget.TextClock) v.text = android.text.format.DateFormat.format((if (v.is24HourModeEnabled) v.format24Hour else v.format12Hour).toString().replace("MMMM", "LLLL"), now).toString()
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) strip(v.getChildAt(i))
    }

    fun inflate(v: RemoteViews, w: Int = -2, h: Int = -2): View {
        val box = FrameLayout(activity)
        activity.setContentView(box)
        val view = v.apply(context, box)
        box.addView(view, FrameLayout.LayoutParams(w, h))
        idle()
        if (hyperOs) strip(view)
        return view
    }

    fun draw(v: RemoteViews, w: Int, h: Int): Bitmap {
        return redraw(inflate(v, w, h), w, h)
    }

    /** Той самий віджет без жодної участі застосунку: як він виглядає в лаунчері зараз. */
    fun redraw(view: View, w: Int, h: Int): Bitmap {
        idle()
        if (hyperOs) strip(view)
        view.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }
}

/** Написи, які справді видно: у межах віджета й не прозорі. */
fun View.seen(w: Int = width): List<String> {
    val out = mutableListOf<String>()
    fun walk(v: View, x: Int, from: Int, to: Int) {
        if (v.visibility != View.VISIBLE) return
        val left = x + v.left; val a = maxOf(from, left); val b = minOf(to, left + v.width)
        if (a >= b) return
        if (v is android.view.ViewGroup) (0 until v.childCount).forEach { walk(v.getChildAt(it), left, a, b) }
        else if (v is android.widget.TextView && android.graphics.Color.alpha(v.currentTextColor) > 0 && v.text.isNotEmpty()) out += v.text.toString()
    }
    walk(this, 0, 0, w); return out
}

/** Дата, яку видно на віджеті (після draw або redraw). */
fun View.date(): String = seen().filter { t -> t.any { it.isDigit() } && t.any { it.isLetter() } && "°" !in t }.joinToString(" + ")

fun Bitmap.save(name: String) {
    val f = File(System.getProperty("shots")!!, "$name.png").apply { parentFile!!.mkdirs() }
    f.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
}
