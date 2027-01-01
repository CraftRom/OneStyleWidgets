package ua.onestyle.widgets.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.bundleOf
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.R as M
import ua.onestyle.widgets.R
import ua.onestyle.widgets.update.UpdateProblem
import ua.onestyle.widgets.update.UpdateState
import ua.onestyle.widgets.update.UpdateStep
import ua.onestyle.widgets.update.Updater

/**
 * Картка оновлень: стан, одна головна кнопка й хід завантаження. Однакова на головному екрані та в розділі оновлень,
 * тож оновитися можна одразу звідти, де побачили нову версію. Екран передає сюди свої onResume і onPause.
 */
class UpdatePanel(private val activity: AppCompatActivity, private val form: Form, private val onDetails: (() -> Unit)? = null) {
    val updater = Updater.get(activity)
    val view = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    private var progress: LinearProgressIndicator? = null
    private var amount: TextView? = null
    private var shown: UpdateState? = null
    private var isActive = false

    /** Пішли в налаштування дозволяти встановлення. Дозвіл може завершити наш процес, тому прапорець переживає і це. */
    private var isAllowing = activity.savedStateRegistry.consumeRestoredStateForKey(KEY)?.getBoolean(KEY) == true

    /** Оновлення знайшла людина кнопкою в цій картці: тоді картка лишається там, де на неї дивляться. */
    var isAsked = false
        private set

    init { activity.savedStateRegistry.registerSavedStateProvider(KEY) { bundleOf(KEY to isAllowing) } }

    fun onResume() { isActive = true; updater.setVisible(true); continueInstall() }
    fun onPause() { isActive = false; updater.setVisible(false) }

    /** Є що показати нагорі екрана. */
    fun isUrgent(s: UpdateState = updater.state.value) = updater.newer(s).isNotEmpty() || s.step == UpdateStep.DOWNLOADING || s.step == UpdateStep.INSTALLING

    /** Хід завантаження міняємо на місці: якби кнопка «Скасувати» щоразу створювалася наново, на неї не вдалося б натиснути. */
    fun render(s: UpdateState) {
        val key = s.copy(progress = 0f)
        if (key != shown) { shown = key; build(s) }
        progress?.takeIf { s.step == UpdateStep.DOWNLOADING }?.setProgressCompat((s.progress * 100).toInt(), false)
        updater.newer(s).firstOrNull()?.let { amount?.text = activity.getString(R.string.update_progress, size((it.size * s.progress).toLong()), size(it.size)) }
        continueInstall()
    }

    private fun size(bytes: Long) = Formatter.formatShortFileSize(activity, bytes)
    private fun date(time: Long, more: Int = 0) = DateUtils.formatDateTime(activity, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL or more)

    private fun build(s: UpdateState) {
        // Фокус TalkBack губився б щоразу, коли картка перебудовується
        val isFocused = view.findFocus() != null
        view.removeAllViews()
        progress = null; amount = null
        form.into(view) { form.card(if (isUrgent(s)) M.attr.colorPrimaryContainer else M.attr.colorSurfaceContainerHigh) { fill(s) } }
        if (isFocused) view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
    }

    private fun fill(s: UpdateState) {
        val latest = updater.newer(s).firstOrNull()
        val version = activity.getString(R.string.update_version, updater.version)
        val checked = if (s.checkedAt > 0) activity.getString(R.string.update_checked, date(s.checkedAt, DateUtils.FORMAT_SHOW_TIME)) else null
        when {
            latest != null -> header(R.drawable.ic_update, activity.getString(R.string.update_available, latest.version), listOfNotNull(
                activity.getString(R.string.update_now, updater.version), latest.publishedAt.takeIf { it > 0 }?.let(::date), size(latest.size)))
            s.problem != null -> header(R.drawable.ic_problem, activity.getString(R.string.update_failed), listOf(version))
            s.checkedAt > 0 -> header(R.drawable.ic_done, activity.getString(R.string.update_none), listOfNotNull(version, checked))
            else -> header(R.drawable.ic_update, version, listOf(activity.getString(R.string.update_never)))
        }
        s.problem?.let { p ->
            form.text(activity.getString(p.text), color = androidx.appcompat.R.attr.colorError)
            if (p == UpdateProblem.INSTALL) s.details?.let { form.text(it, color = M.attr.colorOnSurfaceVariant) }
        }
        when (s.step) {
            UpdateStep.CHECKING -> bar(activity.getString(R.string.update_checking), isEndless = true)
            UpdateStep.DOWNLOADING -> { amount = bar("", isEndless = false); form.textButton(R.string.cancel, updater::cancel) }
            UpdateStep.INSTALLING -> { bar(activity.getString(R.string.update_installing), isEndless = true); form.textButton(R.string.cancel, updater::cancel) }
            UpdateStep.NONE -> {
                // Інший підпис Android не встановить, скільки не пробуй: потрібна сторінка випуску
                if (latest != null && s.problem == UpdateProblem.OTHER_KEY) form.mainButton(activity.getString(R.string.update_page)) { activity.openLink(latest.page) }
                else if (latest != null) form.mainButton(activity.getString(if (s.problem == null) R.string.update_install else R.string.update_again)) { install() }
                else form.button(if (s.problem == null) R.string.update_check else R.string.update_again) { isAsked = true; updater.check() }
                onDetails?.let { form.textButton(if (latest != null) R.string.update_open else R.string.update_details, it) }
            }
        }
    }

    private fun header(icon: Int, title: String, details: List<String>) {
        val row = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(8)) }
        row.addView(ImageView(activity).apply {
            setImageResource(icon); setColorFilter(activity.themeColor(M.attr.colorOnPrimary))
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(activity.themeColor(androidx.appcompat.R.attr.colorPrimary)) }
            setPadding(dp(8), dp(8), dp(8), dp(8)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(16) })
        val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        form.add(row)
        form.into(texts) {
            form.text(title, M.attr.textAppearanceTitleMedium).run { setPadding(0, 0, 0, 0); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
            form.text(details.joinToString(" · "), color = M.attr.colorOnSurfaceVariant).setPadding(0, 0, 0, 0)
        }
    }

    private fun bar(text: String, isEndless: Boolean): TextView {
        progress = LinearProgressIndicator(activity).apply {
            isIndeterminate = isEndless
            trackColor = activity.themeColor(M.attr.colorSurface)             // типова доріжка зливається з карткою
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(8), 0, dp(8)) }
        }.also(form::add)
        return form.text(text)
    }

    private fun dp(v: Int) = activity.dp(v)

    private fun install() {
        if (updater.canInstall()) return start()
        isAllowing = true
        try {
            activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", activity.packageName, null)))
            Toast.makeText(activity, R.string.update_allow, Toast.LENGTH_LONG).show()
        } catch (_: ActivityNotFoundException) {
            start()                                      // дозвіл попросить саме вікно встановлення
        }
    }

    /** Повернулися з налаштувань із дозволом: продовжуємо самі. Після перезапуску процесу список випусків з'являється не одразу. */
    private fun continueInstall() {
        if (isAllowing && isActive) { if (updater.canInstall()) start() else isAllowing = false }
    }

    private fun start() {
        val release = updater.newer().firstOrNull() ?: return
        isAllowing = false
        updater.downloadAndInstall(release)
    }

    private companion object { const val KEY = "update" }
}
