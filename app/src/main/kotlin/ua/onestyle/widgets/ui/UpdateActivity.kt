package ua.onestyle.widgets.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import android.text.format.Formatter
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.google.android.material.R as M
import ua.onestyle.widgets.R
import ua.onestyle.widgets.update.UpdateProblem
import ua.onestyle.widgets.update.UpdateState
import ua.onestyle.widgets.update.UpdateStep
import ua.onestyle.widgets.update.Updater
import ua.onestyle.widgets.update.parseNotes

/** Перевірити, завантажити й установити нову версію застосунку. */
class UpdateActivity : AppCompatActivity() {
    private lateinit var form: Form
    private lateinit var updater: Updater
    private var progress: LinearProgressIndicator? = null
    private var shown: UpdateState? = null
    private var watch: Job? = null

    /** Пішли в налаштування дозволяти встановлення. Дозвіл може завершити наш процес, тому прапорець переживає і це. */
    private var isAllowing = false
    private var isActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isAllowing = savedInstanceState?.getBoolean(ALLOWING) == true
        updater = Updater.get(this)
        form = Form(this)
        form.show()
    }

    override fun onStart() { super.onStart(); watch = lifecycleScope.launch { updater.state.collect(::render) } }
    override fun onStop() { watch?.cancel(); super.onStop() }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putBoolean(ALLOWING, isAllowing) }
    override fun onResume() { super.onResume(); isActive = true; updater.setVisible(true); continueInstall() }
    override fun onPause() { isActive = false; updater.setVisible(false); super.onPause() }

    /** Відсоток міняємо на місці: якби кнопка «Скасувати» щоразу створювалася наново, на неї не вдалося б натиснути. */
    private fun render(s: UpdateState) {
        val key = s.copy(progress = 0f)
        if (key != shown) { shown = key; build(s) }
        progress?.setProgressCompat((s.progress * 100).toInt(), false)
        continueInstall()
    }

    private fun build(s: UpdateState) {
        val newer = updater.newer(s)
        form.clear()
        progress = null
        form.title(getString(R.string.updates))
        form.text(getString(R.string.update_version, updater.version), color = M.attr.colorOnSurfaceVariant)
        val latest = newer.firstOrNull()
        val headline = when {
            latest != null -> getString(R.string.update_available, latest.version)
            s.checkedAt > 0 && s.problem == null -> getString(R.string.update_none)
            else -> null
        }
        headline?.let { form.text(it, M.attr.textAppearanceTitleLarge).apply { setPadding(0, dp(16), 0, dp(8)) } }
        s.problem?.let { p ->
            form.text(getString(p.text), color = androidx.appcompat.R.attr.colorError)
            if (p == UpdateProblem.INSTALL) s.details?.let { form.text(it, color = M.attr.colorOnSurfaceVariant) }
        }

        when (s.step) {
            UpdateStep.CHECKING -> form.text(getString(R.string.update_checking))
            UpdateStep.DOWNLOADING -> {
                form.text(getString(R.string.update_downloading))
                progress = LinearProgressIndicator(this).apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(8), 0, dp(12)) } }.also(form::add)
                form.button(R.string.cancel, tonal = false, onClick = updater::cancel)
            }
            UpdateStep.INSTALLING -> {
                form.text(getString(R.string.update_installing))
                form.button(R.string.cancel, tonal = false, onClick = updater::cancel)
            }
            UpdateStep.NONE -> {
                if (latest != null) {
                    form.button(getString(R.string.update_install, Formatter.formatShortFileSize(this, latest.size))) { install() }
                    form.button(R.string.update_page, tonal = false) { openLink(latest.page) }
                }
                form.button(R.string.update_check, tonal = latest == null) { updater.check() }
            }
        }

        if (s.checkedAt > 0) form.text(getString(R.string.update_checked,
            DateUtils.formatDateTime(this, s.checkedAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL)), color = M.attr.colorOnSurfaceVariant)
        form.switch(R.string.update_auto, { updater.isAutomatic }) { updater.isAutomatic = it }

        for (r in newer) {
            form.section(getString(R.string.update_changes, r.version))
            for (n in parseNotes(r.notes)) form.text(n.text, if (n.isHeading) M.attr.textAppearanceTitleSmall else M.attr.textAppearanceBodyMedium)
        }
    }

    private fun install() {
        if (updater.canInstall()) return start()
        isAllowing = true
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null)))
            Toast.makeText(this, R.string.update_allow, Toast.LENGTH_LONG).show()
        } catch (_: ActivityNotFoundException) {
            start()                                      // дозвіл попросить саме вікно встановлення
        }
    }

    /** Повернулися з налаштувань із дозволом: продовжуємо самі. Після перезапуску процесу список випусків з'являється не одразу. */
    private fun continueInstall() {
        if (isAllowing && isActive) {
            if (!updater.canInstall()) isAllowing = false else start()
        }
    }

    private fun start() {
        val release = updater.newer().firstOrNull() ?: return
        isAllowing = false
        updater.downloadAndInstall(release)
    }

    private companion object { const val ALLOWING = "allowing" }
}
