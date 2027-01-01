package ua.onestyle.widgets.ui

import android.Manifest
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import ua.onestyle.widgets.R
import ua.onestyle.widgets.weather.Match
import ua.onestyle.widgets.weather.Place
import ua.onestyle.widgets.weather.PlaceSearch
import ua.onestyle.widgets.weather.Settlement
import java.text.NumberFormat
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** Вибір міста: пошук за назвою або одноразове визначення місця. Створювати до onStart (реєструє запит дозволу). */
class PlaceDialog(private val activity: AppCompatActivity, private val onPick: (Place) -> Unit) {
    private val locale get() = activity.resources.configuration.locales[0]
    private val permission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) locate() else toast(R.string.location_failed)
    }

    fun show() {
        val input = EditText(activity).apply {
            setHint(R.string.place_hint); setSingleLine(); imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val frame = FrameLayout(activity).apply { setPadding(activity.dp(20), activity.dp(8), activity.dp(20), 0); addView(input) }
        val dialog = MaterialAlertDialogBuilder(activity).setTitle(R.string.place).setView(frame)
            .setMessage(R.string.place_help)
            .setPositiveButton(R.string.search, null)
            .setNeutralButton(R.string.place_mine) { _, _ -> requestLocation() }
            .setNegativeButton(R.string.cancel, null).show()
        // Діалог закриваємо лише після вдалого пошуку, щоб не вводити назву знову
        var pending: Job? = null
        dialog.setOnDismissListener { pending?.cancel() }
        input.doAfterTextChanged {
            if (pending?.isActive == true) {
                pending?.cancel()
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply { isEnabled = true; setText(R.string.search) }
            }
        }
        fun go() {
            if (pending?.isActive == true) return
            input.text.toString().trim().takeIf { it.length >= 2 }?.let { pending = search(it, dialog, input) }
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { go() }
        input.setOnEditorActionListener { _, id, _ -> (id == EditorInfo.IME_ACTION_SEARCH).also { if (it) go() } }
        input.requestFocus()
    }

    private fun search(query: String, dialog: AlertDialog, input: EditText): Job? {
        PlaceSearch.coordinates(query)?.let { (lat, lon) ->
            dialog.dismiss()
            activity.lifecycleScope.launch { confirm(named(lat, lon), ::show) }
            return null
        }
        val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply { isEnabled = false; setText(R.string.searching) }
        return activity.lifecycleScope.launch {
            val language = locale.language
            val system = async { attempt(GEOCODER_TIMEOUT) { systemSearch(query) } }
            val osm = attempt(8_000) { PlaceSearch.openStreetMap(query, language) }
            // GeoNames використовується лише за відсутності результатів OSM.
            val geo = if (osm.isNullOrEmpty()) attempt(12_000) { PlaceSearch.openMeteo(query, language) } else null
            val local = system.await()
            if (!dialog.isShowing) return@launch                         // поки шукали, натиснули «Скасувати»
            button.isEnabled = true
            button.setText(R.string.search)
            if (input.text.toString().trim() != query) return@launch
            val matches = PlaceSearch.combine(query, osm, local, geo)
            when {
                osm == null && geo == null && local.isNullOrEmpty() -> toast(R.string.net_error)
                matches.isEmpty() -> toast(R.string.nothing_found)
                else -> { dialog.dismiss(); list(matches) }
            }
        }
    }

    /** Окремий scope: системний Geocoder може зависнути й не реагувати на скасування, а пошук чекати на нього не має. */
    private suspend fun attempt(timeout: Long, source: suspend () -> List<Match>): List<Match>? {
        val job = CoroutineScope(Dispatchers.IO).async { runCatching { source() }.getOrNull() }
        return try { withTimeoutOrNull(timeout) { job.await() } } finally { job.cancel() }
    }

    /** Назва й під нею область, район, країна, населення: однойменні пункти мають відрізнятися з першого погляду. */
    private fun list(matches: List<Match>) {
        val adapter = object : ArrayAdapter<Match>(activity, android.R.layout.simple_list_item_2, android.R.id.text1, matches) {
            override fun getView(i: Int, old: View?, parent: ViewGroup) = super.getView(i, old, parent).apply {
                val m = matches[i]
                setPadding(activity.dp(24), activity.dp(10), activity.dp(24), activity.dp(10))
                findViewById<TextView>(android.R.id.text1).text = m.name
                findViewById<TextView>(android.R.id.text2).text = details(m)
            }
        }
        MaterialAlertDialogBuilder(activity).setTitle(R.string.place_which)
            .setAdapter(adapter) { _, i -> confirm(matches[i].place) { list(matches) } }
            .setNegativeButton(R.string.cancel, null).show()
    }

    fun details(m: Match): String {
        val kind = when (m.kind) {
            Settlement.TOWN -> R.string.kind_town
            Settlement.VILLAGE -> R.string.kind_village
            Settlement.HAMLET -> R.string.kind_hamlet
            null -> null
        }?.let(activity::getString)
        val people = m.population.takeIf { it > 0 }?.let { activity.getString(R.string.population, NumberFormat.getIntegerInstance(locale).format(it)) }
        return listOf((m.parts + m.country).filter { it.isNotEmpty() }.joinToString(", "), listOfNotNull(kind, people).joinToString(" · "))
            .filter { it.isNotEmpty() }.joinToString("\n")
    }

    /** Останній крок перед вибором: область, координати й карта, щоб переконатися, що це той самий пункт. */
    private fun confirm(place: Place, back: () -> Unit) {
        val point = String.format(Locale.ROOT, "%.4f, %.4f", place.lat, place.lon)
        MaterialAlertDialogBuilder(activity).setTitle(place.name)
            .setMessage(listOf(place.region, point).filter { it.isNotEmpty() }.joinToString("\n"))
            .setPositiveButton(R.string.place_use) { _, _ -> onPick(place) }
            .setNegativeButton(R.string.back) { _, _ -> back() }
            .setNeutralButton(R.string.place_map, null).show()
            .getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {              // карта діалог не закриває
                activity.openLink("https://www.openstreetmap.org/?mlat=${place.lat}&mlon=${place.lon}#map=11/${place.lat}/${place.lon}")
            }
    }

    /** Геокодер телефона (на пристроях із сервісами Google — дані Google). Є не всюди. */
    @Suppress("DEPRECATION")
    private fun systemSearch(query: String): List<Match> {
        if (!Geocoder.isPresent()) return emptyList()
        return Geocoder(activity, locale).getFromLocationName(query, 10).orEmpty().filter { it.locality != null && it.thoroughfare == null && it.hasLatitude() && it.hasLongitude() }.map {
            Match(it.locality, it.latitude, it.longitude, listOfNotNull(it.adminArea, it.subAdminArea).distinct(), it.countryName.orEmpty())
        }
    }

    /** Точка з карти чи від телефона → назва й область, якщо системний Geocoder їх знає. */
    private suspend fun named(lat: Double, lon: Double): Place {
        @Suppress("DEPRECATION")
        val a = attempt(GEOCODER_TIMEOUT) { listOfNotNull(Geocoder(activity, locale).getFromLocation(lat, lon, 1)?.firstOrNull()).map {
            Match(it.locality ?: it.subAdminArea ?: it.adminArea ?: "", lat, lon, listOfNotNull(it.adminArea, it.subAdminArea).distinct())
        } }?.firstOrNull()?.takeIf { it.name.isNotEmpty() }
        return a?.place ?: Place(activity.getString(R.string.place_point), lat, lon)
    }

    private fun requestLocation() {
        val p = Manifest.permission.ACCESS_COARSE_LOCATION
        if (activity.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) locate() else permission.launch(p)
    }

    /** Координати беруться один раз; назву дає системний Geocoder, якщо він є на пристрої. */
    private fun locate() = activity.lifecycleScope.launch {
        val l = withTimeoutOrNull(20_000) { currentLocation() } ?: return@launch toast(R.string.location_failed)
        confirm(named(round(l.latitude), round(l.longitude)), ::show)
    }

    /** Два знаки після коми (~1 км): для погоди досить, а точніше місце провайдеру не потрібне. */
    private fun round(v: Double) = (v * 100).roundToInt() / 100.0

    private suspend fun currentLocation(): Location? = suspendCancellableCoroutine { cont ->
        val manager = activity.getSystemService(LocationManager::class.java)
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull { manager.hasProvider(it) && manager.isProviderEnabled(it) }
        if (provider == null) { cont.resume(null); return@suspendCancellableCoroutine }
        val signal = CancellationSignal()
        cont.invokeOnCancellation { signal.cancel() }
        try {
            manager.getCurrentLocation(provider, signal, activity.mainExecutor) { if (cont.isActive) cont.resume(it) }
        } catch (_: SecurityException) {
            if (cont.isActive) cont.resume(null)
        }
    }

    private fun toast(text: Int) { Toast.makeText(activity, text, Toast.LENGTH_LONG).show() }

    private companion object { const val GEOCODER_TIMEOUT = 6_000L }
}
