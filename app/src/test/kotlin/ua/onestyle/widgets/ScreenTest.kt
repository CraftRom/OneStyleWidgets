package ua.onestyle.widgets

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import ua.onestyle.widgets.data.*
import ua.onestyle.widgets.ui.ConfigActivity
import ua.onestyle.widgets.ui.MainActivity
import ua.onestyle.widgets.ui.WeatherActivity
import ua.onestyle.widgets.weather.*
import ua.onestyle.widgets.widget.WidgetUpdater
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31, 36], qualifiers = "uk-rUA-w411dp-h891dp-420dpi")
class ScreenTest {
    @Before fun setUp() {
        noUpdates()
        setTime(LocalDateTime.of(2026, 12, 30, 15, 42))
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        WeatherStore(app).run {
            place = Place("Київ", 50.45, 30.52, "Україна")
            save(sample.copy(days = List(5) { DayForecast(LocalDate.of(2026, 12, 30).plusDays(it.toLong()), Condition.entries[it * 2], -3.0 - it, 2.0 + it) }))
        }
    }


    private fun View.all(): Sequence<View> = sequence { yield(this@all); if (this@all is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).all()) }
    private fun Activity.find(text: Int) = window.decorView.all().filterIsInstance<TextView>().first { it.text.toString() == getString(text) }
    private fun Activity.shot(name: String) {
        idle()
        val v = window.decorView
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }.save("screen/$name-${android.os.Build.VERSION.SDK_INT}")
    }

    @Test fun main() {
        addWidget(Kind.CLOCK, 3)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.find(R.string.sec_widgets); a.shot("main")
    }

    @Test fun details() { Robolectric.buildActivity(WeatherActivity::class.java).setup().get().run { assertTrue(window.decorView.all().any { (it as? TextView)?.text?.toString() == "Середа" }); shot("details") } }

    @Test fun config() {
        for ((i, kind) in Kind.entries.withIndex()) {
            addWidget(kind, 10 + i)
            val a = Robolectric.buildActivity(ConfigActivity::class.java, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 10 + i)).setup().get()
            assertEquals(Activity.RESULT_CANCELED, shadowOf(a).resultCode)
            a.find(R.string.red_one).performClick()
            assertEquals(false, WidgetConfigStore(app).load(10 + i).redOne)
            a.shot("config_${kind.key}")
            a.find(R.string.done).performClick()
            assertEquals(Activity.RESULT_OK, shadowOf(a).resultCode)
            assertEquals(10 + i, shadowOf(a).resultIntent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))
        }
    }

    /** Вибір стилю й теми: прев'ю кожного варіанта, дотик вибирає і закриває. */
    @Test fun choosingWithPreviews() {
        addWidget(Kind.WEATHER_CLOCK, 20)
        val a = Robolectric.buildActivity(ConfigActivity::class.java, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 20)).setup().get()
        fun pick(row: Int, option: Int, name: String) {
            (a.find(row).parent as View).performClick(); idle()
            val root = dialog().window!!.decorView
            root.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2200, View.MeasureSpec.AT_MOST)); root.layout(0, 0, 1000, root.measuredHeight)
            dialogShot(name)
            val cell = root.all().filterIsInstance<TextView>().first { it.text.toString() == a.getString(option) }.parent as ViewGroup
            assertTrue((cell.getChildAt(0) as ViewGroup).childCount == 1)
            cell.performClick(); idle(); assertTrue(!dialog().isShowing)
        }
        pick(R.string.style, R.string.style_classic, "pick_style"); pick(R.string.theme, R.string.theme_dark, "pick_theme")
        WidgetConfigStore(app).load(20).let { assertEquals(Style.CLASSIC to Theme.DARK, it.style to it.theme) }
        val shadow = a.find(R.string.shadow); assertTrue(!shadow.isEnabled)                  // на підкладці тінь не потрібна
    }

    @Test fun configWithoutWidgetCloses() = assertTrue(Robolectric.buildActivity(ConfigActivity::class.java).setup().get().isFinishing)

    @Test fun resetActionsAndRestoreOverExistingWidget() {
        val store = WidgetConfigStore(app)
        val custom = WidgetConfig(actions = mapOf(Zone.DATE to Action.NONE))
        store.save(1, custom)
        store.save(1, WidgetConfig())
        assertEquals(Zone.DATE.default, store.load(1).action(Zone.DATE))
        store.save(2, custom)
        store.setDrawn(2, "old")
        store.remap(intArrayOf(2), intArrayOf(3, 4))
        assertEquals(custom, store.load(2))
        store.remap(intArrayOf(1), intArrayOf(2))
        assertEquals(WidgetConfig(), store.load(2))
        assertEquals(null, store.drawn(2))
    }

    @Test fun storeRoundTripAndRemap() {
        val s = WidgetConfigStore(app)
        val c = WidgetConfig(Style.OUTLINE, Theme.DYNAMIC, ua.onestyle.widgets.data.Scale.FILL, false, Hours.H12, true, true, true, false, true, true, mapOf(Zone.DATE to Action.APP + "x.y"))
        s.save(1, c); s.save(11, WidgetConfig())
        assertEquals(c, s.load(1))
        s.remap(intArrayOf(1, 2), intArrayOf(2, 3))                         // нові id перетинаються зі старими
        assertEquals(c, s.load(2)); assertEquals(WidgetConfig(), s.load(3)); assertEquals(WidgetConfig(), s.load(1))
    }

    /** Кожен бренд отримує свої підказки; оболонкам на основі AOSP (Pixel, Nothing, Motorola, Sony, LineageOS) нічого зайвого. */
    @Test fun brands() {
        val seen = "Xiaomi POCO samsung OnePlus realme vivo iQOO HONOR TECNO Infinix asus meizu google Nothing motorola Sony HMD Fairphone".split(" ").associateWith {
            org.robolectric.shadows.ShadowBuild.setBrand(it); org.robolectric.shadows.ShadowBuild.setManufacturer(it); ua.onestyle.widgets.ui.Oem.current.name
        }
        assertEquals("XIAOMI XIAOMI SAMSUNG OPPO OPPO VIVO VIVO HUAWEI TRANSSION TRANSSION ASUS MEIZU OTHER OTHER OTHER OTHER OTHER OTHER", seen.values.joinToString(" "))
    }

    /** Лаунчер каже «гаразд», але вікна не показує: пояснюємо, що робити. Якщо вікно з'явилося або віджет додано — мовчимо. */
    @Test fun silentPinRefusal() {
        val m = shadowOf(AppWidgetManager.getInstance(app)).apply { setRequestPinAppWidgetSupported(true) }
        val real = MainActivity.requestPin; MainActivity.requestPin = { _, _ -> true }
        fun ask(brand: String, added: Boolean = false): AlertDialog? {
            org.robolectric.shadows.ShadowBuild.setBrand(brand); org.robolectric.shadows.ShadowBuild.setManufacturer(brand); ShadowDialog.reset()
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().windowFocusChanged(true).get()
            (a.window.decorView.all().filterIsInstance<TextView>().first { it.text.toString() == "+ " + a.getString(R.string.w_clock) }.parent as View).performClick()
            if (added) addWidget(Kind.CLOCK, 77)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
            return ShadowDialog.getLatestDialog() as AlertDialog?
        }
        for ((brand, action) in listOf("vivo" to null, "Xiaomi" to "miui.intent.action.APP_PERM_EDITOR")) {
            val d = ask(brand)!!
            assertTrue(d.findViewById<TextView>(android.R.id.message)!!.text.contains("Ярлики на головному екрані"))
            d.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); idle()
            val opened = shadowOf(app as android.app.Application).nextStartedActivity
            if (action != null) { assertEquals(action, opened.action); assertEquals(app.packageName, opened.getStringExtra("extra_pkgname")) }
            else assertEquals("com.vivo.permissionmanager", opened.component!!.packageName)
        }
        assertTrue(!ask("google")!!.findViewById<TextView>(android.R.id.message)!!.text.contains("Ярлики"))
        m.setRequestPinAppWidgetSupported(false); assertTrue(ask("google") != null); m.setRequestPinAppWidgetSupported(true)
        assertEquals(null, ask("google", added = true))
        MainActivity.requestPin = real
    }

    /** Пошук → список однойменних → перевірка → вибір. */
    @Test fun choosingPlace() {
        val real = Http.transport
        val requests = java.util.concurrent.atomic.AtomicInteger()
        Http.transport = { url ->
            requests.incrementAndGet()
            if ("nominatim" in url) """[
                {"lat":"46.9758","lon":"31.9939","addresstype":"city","name":"Миколаїв","address":{"municipality":"Миколаївська міська громада","district":"Миколаївський район","state":"Миколаївська область","country":"Україна"},"extratags":{"population":"470011"}},
                {"lat":"49.5237","lon":"23.9853","addresstype":"town","name":"Миколаїв","address":{"municipality":"Миколаївська міська громада","district":"Стрийський район","state":"Львівська область","country":"Україна"},"extratags":{"population":"14498"}},
                {"lat":"49.5831","lon":"26.8409","addresstype":"village","name":"Миколаїв","address":{"municipality":"Чорноострівська селищна громада","district":"Хмельницький район","state":"Хмельницька область","country":"Україна"}}]"""
            else throw HttpException(503)
        }
        try {
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            a.click(R.string.place)
            dialog().window!!.decorView.all().filterIsInstance<EditText>().first().setText("Миколаїв")
            dialogShot("place_search")
            val first = dialog()
            first.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            first.window!!.decorView.all().filterIsInstance<EditText>().first().onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
            Thread.sleep(500); idle()
            assertTrue(dialog() === first)                                  // Geocoder у Robolectric «зависає» — чекаємо лише до межі
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(7))
            assertEquals(1, requests.get())
            dialogShot("place_list")
            dialog().listView.run { performItemClick(null, 1, 1L) }; idle()
            dialogShot("place_confirm")
            dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); idle()
            assertEquals(Place("Миколаїв", 49.5237, 23.9853, "Львівська область, Стрийський район"), WeatherStore(app).place)
        } finally { Http.transport = real }
    }

    /** Іконка поверх уже відкритого застосунку не створює другої копії екрана. */
    @Test fun oneCopyOfMainScreen() {
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        fun open(intent: Intent, root: Boolean) = Robolectric.buildActivity(MainActivity::class.java, intent).also { shadowOf(it.get()).setIsTaskRoot(root) }.create().get().isFinishing
        assertTrue(open(launch, root = false)); assertTrue(!open(launch, root = true)); assertTrue(!open(Intent(), root = false))
    }

    /** «Скасувати» під час пошуку: результат, що прийшов пізніше, нічого не відкриває й нічого не міняє. */
    @Test fun cancelledSearch() {
        val real = Http.transport
        Http.transport = { """[{"lat":"46.9758","lon":"31.9939","addresstype":"city","name":"Миколаїв","address":{"state":"Миколаївська область","country":"Україна"}}]""" }
        try {
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            a.click(R.string.place)
            val search = dialog()
            search.window!!.decorView.all().filterIsInstance<EditText>().first().setText("Миколаїв")
            search.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            search.getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); idle()
            Thread.sleep(500); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(7))
            assertTrue(dialog() === search && !search.isShowing); assertEquals("Київ", WeatherStore(app).place!!.name)
        } finally { Http.transport = real }
    }

    /** Google без ключа не вмикається; з ключем стає провайдером одразу, стертий ключ повертає Open-Meteo. */
    @Test fun googleKey() {
        val store = WeatherStore(app)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.click(R.string.provider); dialogShot("provider")
        dialog().listView.run { performItemClick(null, 0, 0L) }; idle()
        assertEquals(Provider.OPEN_METEO, store.provider); dialogShot("google_key")
        fun enter(key: String) {
            dialog().window!!.decorView.all().filterIsInstance<EditText>().first().setText(key)
            dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); idle()
        }
        enter("abc-1234"); assertEquals(Provider.GOOGLE, store.provider); a.shot("main_google")
        a.window.decorView.all().filterIsInstance<TextView>().first { it.text.toString() == app.getString(R.string.provider_key, "Google Weather") }.let { (it.parent as View).performClick() }; idle()
        enter(""); assertEquals(Provider.OPEN_METEO, store.provider)
    }

    private fun Activity.click(text: Int) { (find(text).parent as View).performClick(); idle() }
    private fun dialog() = ShadowDialog.getLatestDialog() as AlertDialog
    private fun dialogShot(name: String) {
        idle()
        val v = dialog().window!!.decorView
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }.save("screen/$name-${android.os.Build.VERSION.SDK_INT}")
    }
}
