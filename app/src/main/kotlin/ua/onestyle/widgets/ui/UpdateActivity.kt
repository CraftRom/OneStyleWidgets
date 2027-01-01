package ua.onestyle.widgets.ui

import android.os.Bundle
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.R as M
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ua.onestyle.widgets.R
import ua.onestyle.widgets.update.Release
import ua.onestyle.widgets.update.parseNotes

/** Розділ оновлень: картка зі станом, автоматична перевірка і що змінилося. */
class UpdateActivity : AppCompatActivity() {
    private lateinit var form: Form
    private lateinit var panel: UpdatePanel
    private lateinit var changes: LinearLayout
    private var watch: Job? = null
    private var listed: List<Release>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        form = Form(this)
        panel = UpdatePanel(this, form)
        changes = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        form.title(getString(R.string.updates))
        form.add(panel.view)
        form.switch(R.string.update_auto, { panel.updater.isAutomatic }) { panel.updater.isAutomatic = it }
        form.add(changes)
        form.show()
    }

    override fun onStart() {
        super.onStart()
        watch = lifecycleScope.launch { panel.updater.state.collect { s ->
            panel.render(s)
            // Новіших немає — показуємо, що змінилося у встановленій
            val releases = panel.updater.newer(s).ifEmpty { listOfNotNull(panel.updater.current(s)) }
            if (releases != listed) { listed = releases; list(releases) }
        } }
    }

    override fun onStop() { watch?.cancel(); super.onStop() }
    override fun onResume() { super.onResume(); panel.onResume() }
    override fun onPause() { panel.onPause(); super.onPause() }

    private fun list(releases: List<Release>) {
        changes.removeAllViews()
        form.into(changes) {
            for (r in releases) {
                form.section(getString(R.string.update_changes, r.version))
                form.card { parseNotes(r.notes).forEach { form.text(it.text, if (it.isHeading) M.attr.textAppearanceTitleSmall else M.attr.textAppearanceBodyMedium) } }
                form.textButton(R.string.update_page) { openLink(r.page) }
            }
        }
    }
}
