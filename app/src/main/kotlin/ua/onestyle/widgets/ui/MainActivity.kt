package ua.onestyle.widgets.ui

import android.app.ActivityManager
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ua.onestyle.widgets.R
import ua.onestyle.widgets.data.Kind
import ua.onestyle.widgets.data.WidgetConfig
import ua.onestyle.widgets.data.WidgetConfigStore
import ua.onestyle.widgets.weather.WeatherScheduler
import ua.onestyle.widgets.weather.WeatherStore
import ua.onestyle.widgets.widget.WidgetRenderer
import ua.onestyle.widgets.widget.WidgetUpdater

/** Головний екран: додати віджет, налаштувати наявні, погода, підказки для оболонки. */
class MainActivity : AppCompatActivity() {
    private lateinit var form: Form
    private lateinit var weather: WeatherSettings
    private lateinit var panel: UpdatePanel
    private var isOnTop = false
    private var renderer: WidgetRenderer? = null
    private var watch: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Відкритий уперше з вікна встановлення, застосунок дістав би від іконки другу копію екрана поверх першої
        if (!isTaskRoot && intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) return finish()
        form = Form(this)
        weather = WeatherSettings(this, form) {}
        form.show()
        panel = UpdatePanel(this, form, ::openUpdates)
    }

    /** Перелік віджетів міг змінитися, поки екран був у фоні. */
    override fun onStart() {
        super.onStart()
        window.decorView.post { WidgetUpdater.updateAll(this) }           // спершу екран, потім робота
        // Оболонка могла скасувати фонову роботу: відкритий застосунок — гарантована нагода все відновити
        if (WidgetUpdater.hasWeather(this)) { WeatherScheduler.schedule(this); WeatherScheduler.catchUp(this) }
        panel.updater.checkIfDue()
        build()
        // Перевірка може закінчитися вже на відкритому екрані: тоді картка переїжджає нагору
        watch = lifecycleScope.launch { panel.updater.state.collect { if (panel.isUrgent(it) != isOnTop && !panel.isAsked) build(); panel.render(it) } }
    }

    override fun onResume() { super.onResume(); panel.onResume() }
    override fun onPause() { panel.onPause(); super.onPause() }

    override fun onStop() { watch?.cancel(); super.onStop() }

    private fun build() {
        form.clear()
        form.live { renderer = null }                                     // дані змінилися — прев'ю візьмуть нові
        form.title(getString(R.string.app_name))
        isOnTop = panel.isUrgent()
        if (isOnTop) form.add(panel.view)

        val widgets = Kind.entries.flatMap { k -> WidgetUpdater.ids(this, k).map { k to it } }
        if (widgets.isNotEmpty()) {
            form.section(R.string.sec_widgets)
            val configs = WidgetConfigStore(this)
            form.grid(widgets.map { (kind, id) ->
                val config = configs.load(id)
                form.cell(preview(kind, config), getString(kind.title), getString(config.style.title) + " · " + getString(config.theme.title), false) {
                    startActivity(Intent(this, ConfigActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                }
            })
        }
        form.section(R.string.sec_add)
        form.grid(Kind.entries.map { k -> form.cell(preview(k, WidgetConfig(showIcon = true)), "+ " + getString(k.title), getString(k.description), false) { pin(k) } })

        form.group(R.string.sec_weather) {
            weather.build()
            form.button(R.string.a_details, tonal = false) { startActivity(Intent(this, WeatherActivity::class.java).addFlags(ONE_COPY)) }
            form.liveText { getString(R.string.source, WeatherStore(this).source) }
        }

        val oem = Oem.current
        form.group(R.string.sec_background) {
            form.liveText { if (getSystemService(ActivityManager::class.java).isBackgroundRestricted) getString(R.string.bg_blocked) else null }
            form.text(getString(oem.hint))
            if (oem.screens.isNotEmpty()) form.button(R.string.oem_button) { openFirst(oem.screens.map { Intent().setComponent(it) }) }
            form.button(R.string.oem_details, tonal = oem.screens.isEmpty()) { openFirst(emptyList()) }
        }
        if (!isOnTop) { form.section(R.string.updates); form.add(panel.view) }
    }

    /** Нова погода чи одиниці одразу видно й у прев'ю. */
    private fun preview(kind: Kind, config: WidgetConfig) = WidgetPreview(this, kind).also { p ->
        // Перше малювання — після появи екрана: він відкривається одразу, а прев'ю підтягуються
        var isReady = false
        fun draw() = p.show(config, renderer = renderer ?: WidgetUpdater.renderer(this, isPreview = true).also { renderer = it })
        form.live { if (isReady) draw() }
        p.post { isReady = true; draw() }
    }

    private fun openUpdates() = startActivity(Intent(this, UpdateActivity::class.java))

    private fun pin(kind: Kind) {
        val m = AppWidgetManager.getInstance(this)
        val before = WidgetUpdater.ids(this, kind).size
        if (!m.isRequestPinAppWidgetSupported || !requestPin(m, WidgetUpdater.component(this, kind))) return pinHelp()
        // Лаунчери Xiaomi, vivo, OPPO, Huawei й Honor відповідають «гаразд», але без свого дозволу вікна не показують.
        // Вікно забрало б фокус, а доданий без запиту віджет — з'явився б у переліку
        window.decorView.postDelayed({ if (hasWindowFocus() && WidgetUpdater.ids(this, kind).size == before) pinHelp() }, PIN_WAIT)
    }

    /** Що робити, якщо лаунчер не запропонував додати віджет. */
    private fun pinHelp() {
        if (isFinishing) return
        MaterialAlertDialogBuilder(this).setTitle(R.string.pin_title)
            .setMessage(getString(if (Oem.current.pinNeedsPermission) R.string.pin_permission else R.string.pin_manual))
            .apply { if (Oem.current.pinNeedsPermission) setPositiveButton(R.string.pin_open) { _, _ -> openFirst(Oem.permissions(packageName)) } }
            .setNegativeButton(if (Oem.current.pinNeedsPermission) R.string.cancel else R.string.done, null).show()
    }

    internal companion object {
        /** Повернутися до вже відкритого екрана, а не класти поверх ще один такий самий. */
        const val ONE_COPY = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP

        /** Скільки чекати на вікно лаунчера, мс. */
        private const val PIN_WAIT = 2_000L

        /** Підміняють лише тести: Robolectric додає віджет одразу. */
        var requestPin: (AppWidgetManager, ComponentName) -> Boolean = { m, widget -> m.requestPinAppWidget(widget, null, null) }
    }

    /** Закриті екрани оболонок між версіями зникають, тому завжди є запасний — «Відомості про застосунок». */
    private fun openFirst(intents: List<Intent>) {
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        for (i in intents + details) try {
            return startActivity(i)
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
}

/**
 * Де в оболонці вмикають автозапуск і знімають обмеження батареї. Ці екрани ніде не описані й між версіями зникають або
 * закриваються для інших застосунків, тому пробуємо по черзі, а наприкінці завжди є «Відомості про застосунок».
 * Pixel, Nothing, Motorola, Sony, LineageOS та інші оболонки на основі AOSP власних обмежень не мають: вони в [OTHER].
 */
enum class Oem(private val brands: List<String>, val hint: Int, vararg screens: Pair<String, String>) {
    XIAOMI(listOf("xiaomi", "redmi", "poco"), R.string.oem_xiaomi,
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity"),
    SAMSUNG(listOf("samsung"), R.string.oem_samsung,
        "com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity",
        "com.samsung.android.lool" to "com.samsung.android.sm.ui.battery.BatteryActivity"),
    OPPO(listOf("oppo", "oneplus", "realme"), R.string.oem_oppo,
        "com.oplus.safecenter" to "com.oplus.safecenter.startupapp.view.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
    VIVO(listOf("vivo", "iqoo"), R.string.oem_vivo,
        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
    HUAWEI(listOf("huawei", "honor"), R.string.oem_huawei,
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
    TRANSSION(listOf("tecno", "infinix", "itel"), R.string.oem_transsion,
        "com.transsion.phonemaster" to "com.cyin.himgr.autostart.AutoStartActivity"),
    ASUS(listOf("asus"), R.string.oem_asus,
        "com.asus.mobilemanager" to "com.asus.mobilemanager.autostart.AutoStartActivity",
        "com.asus.mobilemanager" to "com.asus.mobilemanager.powersaver.PowerSaverSettings"),
    MEIZU(listOf("meizu"), R.string.oem_meizu),
    OTHER(emptyList(), R.string.oem_other);

    val screens = screens.map { (pkg, cls) -> ComponentName(pkg, cls) }

    /** Додавати віджети із застосунку ці оболонки дозволяють окремо: «Ярлики на головному екрані». */
    val pinNeedsPermission get() = this in listOf(XIAOMI, OPPO, VIVO, HUAWEI)

    companion object {
        /** Сторінки дозволів застосунку; якщо жодної немає, відкриється «Відомості про застосунок». */
        fun permissions(pkg: String) = listOf(
            Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", pkg),
            Intent().setClassName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.SoftPermissionDetailActivity").putExtra("packagename", pkg),
        ).filterIndexed { i, _ -> i == listOf(XIAOMI, VIVO).indexOf(current) }

        val current: Oem get() = entries.firstOrNull { o -> o.brands.any { it == Build.BRAND.lowercase() || it == Build.MANUFACTURER.lowercase() } } ?: OTHER
    }
}
