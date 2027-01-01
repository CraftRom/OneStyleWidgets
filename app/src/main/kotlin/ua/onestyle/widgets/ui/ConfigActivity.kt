package ua.onestyle.widgets.ui

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import ua.onestyle.widgets.R
import ua.onestyle.widgets.data.Action
import ua.onestyle.widgets.data.Hours
import ua.onestyle.widgets.data.Kind
import ua.onestyle.widgets.data.Scale
import ua.onestyle.widgets.data.Style
import ua.onestyle.widgets.data.Theme
import ua.onestyle.widgets.data.WidgetConfig
import ua.onestyle.widgets.data.WidgetConfigStore
import ua.onestyle.widgets.data.Zone
import ua.onestyle.widgets.widget.WidgetUpdater

/** Конфігурація одного віджета. Відкривається під час додавання, з меню віджета в лаунчері та дотиком. */
class ConfigActivity : AppCompatActivity() {
    private var id = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var kind: Kind
    private lateinit var configs: WidgetConfigStore
    private lateinit var config: WidgetConfig
    private lateinit var preview: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        // Вихід без «Готово» під час додавання: лаунчер не залишає віджет
        setResult(RESULT_CANCELED, resultIntent())
        kind = WidgetUpdater.kindOf(this, id) ?: return finish()
        configs = WidgetConfigStore(this)
        config = configs.load(id)

        val form = Form(this)
        val weather = if (kind != Kind.CLOCK) WeatherSettings(this, form, ::drawPreview) else null
        preview = previewFrame()
        look(form)
        weather?.build()
        taps(form)
        compatibility(form)
        val done = MaterialButton(this).apply { setText(R.string.done); setOnClickListener { finishConfig() } }
        form.show(header = preview, footer = done)
        drawPreview()
    }

    private fun look(form: Form) {
        form.section(R.string.sec_look)
        form.choice(R.string.style, kind.styles, { getString(it.title) }, { config.style }) { change(config.copy(style = it)) }
        form.choice(R.string.theme, Theme.entries, { getString(it.title) }, { config.theme }) { change(config.copy(theme = it)) }
        form.choice(R.string.scale, Scale.entries, { getString(it.title) }, { config.scale }) { change(config.copy(scale = it)) }
        val red = form.switch(R.string.red_one, { config.redOne }) { change(config.copy(redOne = it)) }
        form.live { red.isEnabled = !config.style.ownColors }
        if (kind != Kind.WEATHER) form.choice(R.string.hours, Hours.entries, { getString(it.title) }, { config.hours }) { change(config.copy(hours = it)) }
        if (kind != Kind.CLOCK) {
            form.switch(R.string.show_icon, { config.showIcon }) { change(config.copy(showIcon = it)) }
            form.switch(R.string.show_place, { config.showPlace }) { change(config.copy(showPlace = it)) }
            form.switch(R.string.show_updated, { config.showUpdated }) { change(config.copy(showUpdated = it)) }
        }
    }

    /** Внизу екрана: потрібно рідко, але тоді без цього ніяк. */
    private fun compatibility(form: Form) {
        form.section(R.string.sec_compat)
        form.switch(R.string.simple, { config.simple }) { change(config.copy(simple = it)) }
        form.text(getString(R.string.simple_hint), color = com.google.android.material.R.attr.colorOnSurfaceVariant)
    }

    private fun taps(form: Form) {
        form.section(R.string.sec_taps)
        for (zone in kind.zones) form.row(zone.title, { actionName(config.action(zone)) }) { pickAction(form, zone) }
    }

    private fun pickAction(form: Form, zone: Zone) {
        val keys = Action.titles.keys.toList()
        val names = Action.titles.values.map(::getString) + getString(R.string.a_app)
        val current = config.action(zone)
        MaterialAlertDialogBuilder(this).setTitle(zone.title)
            .setSingleChoiceItems(names.toTypedArray(), if (current.startsWith(Action.APP)) keys.size else keys.indexOf(current)) { d, i ->
                d.dismiss()
                if (i < keys.size) setAction(form, zone, keys[i]) else pickApp(form, zone)
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun pickApp(form: Form, zone: Zone) {
        val apps = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .distinctBy { it.first }.sortedBy { it.second.lowercase() }
        MaterialAlertDialogBuilder(this).setTitle(R.string.a_app)
            .setItems(apps.map { it.second }.toTypedArray()) { _, i -> setAction(form, zone, Action.APP + apps[i].first) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun setAction(form: Form, zone: Zone, action: String) {
        change(config.copy(actions = config.actions + (zone to action)))
        form.refresh()
    }

    private fun actionName(action: String): String {
        Action.titles[action]?.let { return getString(it) }
        val pkg = action.removePrefix(Action.APP)
        return runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }
            .getOrElse { getString(R.string.app_missing, pkg) }
    }

    /** Кожна зміна зберігається й одразу видна і в прев'ю, і на головному екрані. */
    private fun change(new: WidgetConfig) {
        config = new
        configs.save(id, new)
        WidgetUpdater.update(this, kind, intArrayOf(id))
        drawPreview()
    }

    private fun finishConfig() {
        configs.save(id, config)
        // Після конфігурації перше малювання — обов'язок застосунку: система onUpdate не надсилає
        WidgetUpdater.component(this, kind).let { sendBroadcast(Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).setComponent(it).putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(id))) }
        setResult(RESULT_OK, resultIntent())
        finish()
    }

    private fun resultIntent() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)

    // --- Прев'ю: справжні RemoteViews поверх умовних шпалер -------------------------------------

    private fun previewFrame() = object : FrameLayout(this) {
        override fun dispatchTouchEvent(ev: android.view.MotionEvent) = true      // дотики в прев'ю нічого не відкривають
    }.apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setPadding(dp(16), dp(16), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(PREVIEW_HEIGHT + 32))
            .apply { setMargins(dp(16), dp(12), dp(16), dp(4)) }
    }

    private fun drawPreview() {
        val colors = if (config.theme == Theme.WALLPAPER_DARK) intArrayOf(0xFFF3E9DC.toInt(), 0xFFD5DDEA.toInt()) else intArrayOf(0xFF2C4163.toInt(), 0xFF5B6E92.toInt())
        preview.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply { cornerRadius = dp(28).toFloat() }
        val width = resources.configuration.screenWidthDp - 64
        preview.removeAllViews()
        preview.addView(WidgetUpdater.renderer(this, isPreview = true).render(kind, id, config, SizeF(width.toFloat(), PREVIEW_HEIGHT.toFloat())).apply(applicationContext, preview))
    }

    private companion object { const val PREVIEW_HEIGHT = 200 }
}
