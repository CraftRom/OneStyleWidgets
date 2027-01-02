package ua.onestyle.widgets.ui

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.R as M
import ua.onestyle.widgets.R
import ua.onestyle.widgets.weather.DayForecast
import ua.onestyle.widgets.weather.GOOGLE_CREDIT
import ua.onestyle.widgets.weather.Provider
import ua.onestyle.widgets.weather.WeatherScheduler
import ua.onestyle.widgets.weather.WeatherStore
import java.time.format.DateTimeFormatter

/** Деталі погоди: відкривається з віджета, якщо на телефоні немає свого застосунку погоди. */
class WeatherActivity : AppCompatActivity() {
    private lateinit var form: Form
    private lateinit var store: WeatherStore
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> build() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = WeatherStore(this)
        form = Form(this)
        form.show()
    }

    override fun onStart() { super.onStart(); store.cache.registerOnSharedPreferenceChangeListener(listener); build(); WeatherScheduler.catchUp(this) }
    override fun onStop() { store.cache.unregisterOnSharedPreferenceChangeListener(listener); super.onStop() }

    private fun build() {
        form.clear()
        val w = store.weather
        val units = store.units
        form.title(store.place?.name ?: getString(R.string.place_none))
        store.place?.region?.takeIf { it.isNotEmpty() }?.let { form.text(it, color = M.attr.colorOnSurfaceVariant) }
        if (w != null) {
            form.add(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label("${units.temperature(w.temperature)}°", M.attr.textAppearanceDisplayLarge))
                addView(icon(w.condition.icon(w.isDay)), LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginStart = dp(16) })
            })
            form.text(getString(w.condition.text(w.isDay)), M.attr.textAppearanceTitleLarge)
            form.text(listOfNotNull(
                w.feelsLike?.let { getString(R.string.feels, "${units.temperature(it)}°") },
                w.humidity?.let { getString(R.string.humidity, it) },
                w.wind?.let { getString(R.string.wind, getString(units.windFormat, units.wind(it))) },
            ).joinToString(" · "))
            form.add(LinearLayout(this).apply { minimumHeight = dp(16) })
            if (w.days.isNotEmpty()) form.card(M.attr.colorSurfaceContainerLow) { w.days.forEach { form.add(day(it)) } }
        }
        form.text(WeatherSettings.status(this, store), color = M.attr.colorOnSurfaceVariant).apply { setPadding(0, dp(16), 0, dp(4)) }
        form.button(R.string.refresh) { WeatherSettings.refresh(this) }
        form.button(R.string.sec_weather, tonal = false) { startActivity(Intent(this, MainActivity::class.java).addFlags(MainActivity.ONE_COPY)) }
        form.text(if (store.source == Provider.GOOGLE.title) GOOGLE_CREDIT else getString(R.string.source, store.source), color = M.attr.colorOnSurfaceVariant)
    }

    private fun day(d: DayForecast) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        val locale = resources.configuration.locales[0]
        val name = d.date.format(DateTimeFormatter.ofPattern("EEEE", locale)).replaceFirstChar { it.titlecase(locale) }
        addView(label(name, M.attr.textAppearanceBodyLarge), LinearLayout.LayoutParams(0, -2, 1f))
        addView(icon(d.condition.icon(true)).apply { contentDescription = getString(d.condition.text(true)) }, LinearLayout.LayoutParams(dp(24), dp(24)))
        val range = "${store.units.temperature(d.min)}° / ${store.units.temperature(d.max)}°"
        addView(label(range, M.attr.textAppearanceBodyLarge).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(104), -2))
    }

    private fun label(text: String, appearance: Int) = TextView(this).apply {
        setTextAppearance(resolve(appearance)); setTextColor(themeColor(M.attr.colorOnSurface)); this.text = text
    }

    private fun icon(res: Int) = ImageView(this).apply { setImageResource(res); setColorFilter(themeColor(M.attr.colorOnSurface)) }
}
