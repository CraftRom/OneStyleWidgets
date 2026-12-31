package ua.onestyle.widgets.ui

import android.content.SharedPreferences
import android.text.InputType
import android.text.format.DateUtils
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import ua.onestyle.widgets.R
import ua.onestyle.widgets.weather.Provider
import ua.onestyle.widgets.weather.Units
import ua.onestyle.widgets.weather.WeatherScheduler
import ua.onestyle.widgets.weather.WeatherStore
import ua.onestyle.widgets.widget.WidgetUpdater

/** Блок «Погода»: однаковий у головному екрані й у конфігурації віджета. */
class WeatherSettings(private val activity: AppCompatActivity, private val form: Form, private val onChange: () -> Unit) {
    private val store = WeatherStore(activity)
    private val places = PlaceDialog(activity) { place ->
        store.place = place
        changed()
        WeatherScheduler.schedule(activity)
        WeatherScheduler.refreshNow(activity, force = false)        // кеш іншого міста вже стерто, тож запит точно буде, і лише один
    }

    init {
        // Воркер записав нові дані чи помилку — оновлюємо екран
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> form.refresh(); onChange() }
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { store.cache.registerOnSharedPreferenceChangeListener(listener) }
            override fun onStop(owner: LifecycleOwner) { store.cache.unregisterOnSharedPreferenceChangeListener(listener) }
        })
    }

    fun build() {
        form.section(R.string.sec_weather)
        form.row(R.string.place, { store.place?.label ?: activity.getString(R.string.place_none) }) { places.show() }
        form.choice(R.string.units, Units.entries, { activity.getString(it.title) }, { store.units }) { store.units = it; changed() }
        form.choice(R.string.provider, Provider.entries, ::providerLabel, { store.provider }) {
            // Без ключа провайдера не перемикаємо: доки його не введено, працює попередній
            if (it.needsKey && store.apiKey(it).isEmpty()) askKey(it) else use(it)
        }
        for (p in Provider.entries.filter { it.needsKey })
            form.row(activity.getString(R.string.provider_key, p.title), { store.apiKey(p).let { k -> if (k.isEmpty()) activity.getString(R.string.key_none) else "••••" + k.takeLast(4) } }) { askKey(p) }
        form.choice(R.string.interval, listOf(30, 60, 180), { activity.getString(INTERVALS.getValue(it)) }, { store.intervalMinutes }) {
            store.intervalMinutes = it
            WeatherScheduler.schedule(activity, replace = true)
        }
        form.liveText { status(activity, store) }
        form.button(R.string.refresh) { refresh() }
    }

    private fun providerLabel(p: Provider) =
        if (p.needsKey && store.apiKey(p).isEmpty()) activity.getString(R.string.needs_key, p.title) else p.title

    private fun use(p: Provider) {
        store.provider = p
        store.error = null
        changed()
        refresh()
    }

    /** Збережений ключ одразу вмикає свого провайдера, стертий — повертає сервіс без ключа. */
    private fun saveKey(p: Provider, key: String) {
        store.setApiKey(p, key)
        when {
            key.isNotBlank() -> use(p)
            store.provider == p -> use(Provider.OPEN_METEO)
            else -> form.refresh()
        }
    }

    private fun askKey(p: Provider) {
        val input = EditText(activity).apply { setText(store.apiKey(p)); setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        val frame = FrameLayout(activity).apply { setPadding(activity.dp(20), activity.dp(8), activity.dp(20), 0); addView(input) }
        MaterialAlertDialogBuilder(activity).setTitle(activity.getString(R.string.provider_key, p.title)).setView(frame)
            .setMessage(if (p == Provider.GOOGLE) R.string.key_google else R.string.key_openweather)
            .setPositiveButton(R.string.save) { _, _ -> saveKey(p, input.text.toString()) }
            .setNeutralButton(R.string.key_get) { _, _ -> activity.openLink(if (p == Provider.GOOGLE) KEY_GOOGLE else KEY_OPENWEATHER) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun refresh() = refresh(activity)

    private fun changed() { form.refresh(); onChange(); WidgetUpdater.updateAll(activity) }

    companion object {
        private const val KEY_GOOGLE = "https://mapsplatform.google.com/maps-demo-key/"
        private const val KEY_OPENWEATHER = "https://home.openweathermap.org/api_keys"
        private val INTERVALS = mapOf(30 to R.string.interval_30, 60 to R.string.interval_60, 180 to R.string.interval_180)

        fun refresh(activity: AppCompatActivity) {
            val message = when {
                WeatherStore(activity).place == null -> R.string.err_no_place
                !WeatherScheduler.isOnline(activity) -> R.string.no_network
                else -> R.string.refreshing
            }
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
            WeatherScheduler.refreshNow(activity)
        }

        /** «Оновлено 14:05» плюс остання помилка, якщо була. */
        fun status(activity: AppCompatActivity, store: WeatherStore): String {
            val time = store.weather?.time
            val updated = if (time == null) activity.getString(R.string.never_updated)
            else activity.getString(R.string.updated, DateUtils.formatDateTime(activity, time, DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH))
            return listOfNotNull(updated, store.error?.let { activity.getString(it.text) }).joinToString("\n")
        }
    }
}
