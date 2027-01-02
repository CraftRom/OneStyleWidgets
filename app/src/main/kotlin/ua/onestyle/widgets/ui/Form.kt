package ua.onestyle.widgets.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.R as M
import ua.onestyle.widgets.R

/** Маленький конструктор екранів налаштувань: рядки «назва — значення», перемикачі, кнопки. */
class Form(private val activity: AppCompatActivity) {
    init { activity.enableEdgeToEdge() }                 // однаковий вигляд на Android 12–14 і 15+

    private val refreshers = mutableListOf<() -> Unit>()
    private val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    /** Куди додаються рядки: увесь екран або картка, яку зараз наповнює [card]. */
    private var box = root

    /** [header] лишається на місці під час прокручування, [footer] — внизу екрана. */
    fun show(header: View? = null, footer: View? = null) {
        val screen = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        header?.let { screen.addView(it) }
        val scroll = ScrollView(activity).apply { addView(root); clipToPadding = false }
        root.setPadding(dp(20), dp(8), dp(20), dp(24))
        screen.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        footer?.let { screen.addView(it, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(20), dp(8), dp(20), dp(8)) }) }
        activity.setContentView(screen)
        // Android 15+: вміст малюється під системними панелями
        ViewCompat.setOnApplyWindowInsetsListener(screen) { v, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.updatePadding(i.left, i.top, i.right, i.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    /** Перечитує значення всіх рядків. */
    fun refresh() = refreshers.forEach { it() }

    fun clear() { root.removeAllViews(); refreshers.clear() }

    /** Картка на тонованому тлі; наповнюється тими самими рядками, що й екран. */
    fun card(color: Int = M.attr.colorSurfaceContainerHigh, content: () -> Unit): LinearLayout {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(activity.themeColor(color)) }
        }
        box.addView(card, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(8), 0, dp(8)) })
        into(card, content)
        return card
    }

    /** Розділ: заголовок і під ним картка з рядками. */
    fun group(title: Int, content: () -> Unit) { section(title); card(M.attr.colorSurfaceContainerLow, content).setPadding(dp(16), dp(8), dp(16), dp(8)) }

    /** Клітинки по дві в ряд; остання непарна не розтягується. */
    fun grid(cells: List<View>) {
        for (pair in cells.chunked(2)) {
            val row = LinearLayout(activity)
            for (i in 0..1) row.addView(pair.getOrNull(i) ?: View(activity), LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(if (i == 0) 0 else dp(6), dp(4), if (i == 0) dp(6) else 0, dp(4)) })
            box.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }

    /** Картинка з підписом; вибрану обведено. */
    internal fun cell(picture: View, title: String, hint: String?, isSelected: Boolean, onClick: () -> Unit): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(8), dp(8), dp(10))
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(activity.themeColor(if (isSelected) M.attr.colorSecondaryContainer else M.attr.colorSurfaceContainerHigh))
            if (isSelected) setStroke(dp(2), activity.themeColor(androidx.appcompat.R.attr.colorPrimary))
        }
        foreground = androidx.core.content.ContextCompat.getDrawable(activity, resolve(android.R.attr.selectableItemBackground))
        this.isSelected = isSelected
        addView(picture, LinearLayout.LayoutParams(-1, -2))
        into(this) {
            text(title, M.attr.textAppearanceTitleSmall).setPadding(dp(6), dp(8), dp(6), 0)
            hint?.let { text(it, M.attr.textAppearanceBodySmall, M.attr.colorOnSurfaceVariant).setPadding(dp(6), 0, dp(6), 0) }
        }
        setOnClickListener { onClick() }
    }

    /** Вибір із прев'ю кожного варіанта: одразу видно, що зміниться. */
    fun <T> previewChoice(title: Int, options: List<T>, label: (T) -> String, preview: (T) -> WidgetPreview, get: () -> T, set: (T) -> Unit) =
        row(title, { label(get()) }) {
            val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
            val dialog = MaterialAlertDialogBuilder(activity).setTitle(title).setView(ScrollView(activity).apply { addView(list) }).setNegativeButton(R_CANCEL, null).create()
            into(list) { grid(options.map { o -> cell(preview(o), label(o), null, o == get()) { dialog.dismiss(); set(o); refresh() } }) }
            dialog.show()
        }

    /** Наповнює [target] замість екрана. */
    fun into(target: LinearLayout, content: () -> Unit) {
        val outer = box
        box = target
        try { content() } finally { box = outer }
    }

    fun title(text: String) = text(text, M.attr.textAppearanceHeadlineSmall).apply { setPadding(0, dp(12), 0, dp(4)) }

    fun section(title: Int) = section(activity.getString(title))

    fun section(title: String) = text(title, M.attr.textAppearanceTitleSmall, androidx.appcompat.R.attr.colorPrimary)
        .apply { setPadding(0, dp(24), 0, dp(4)); ViewCompat.setAccessibilityHeading(this, true) }

    fun text(text: String, appearance: Int = M.attr.textAppearanceBodyMedium, color: Int = M.attr.colorOnSurface): TextView =
        TextView(activity).apply { style(appearance, color); this.text = text; setPadding(0, dp(4), 0, dp(4)) }.also(box::addView)

    /** Текст, що оновлюється разом із формою; null — рядок сховано. */
    fun liveText(value: () -> String?) {
        val t = text("", color = M.attr.colorOnSurfaceVariant)
        live { t.text = value(); t.visibility = if (t.text.isNullOrEmpty()) View.GONE else View.VISIBLE }
    }

    fun row(title: Int, value: () -> String, onClick: () -> Unit) = row(activity.getString(title), value, onClick)

    fun row(title: String, value: () -> String, onClick: () -> Unit) {
        val name = TextView(activity).apply { style(M.attr.textAppearanceBodyLarge, M.attr.colorOnSurface); text = title }
        val hint = TextView(activity).apply { style(M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant) }
        box.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            setPadding(0, dp(8), 0, dp(8))
            setBackgroundResource(resolve(android.R.attr.selectableItemBackground))
            addView(name); addView(hint)
            setOnClickListener { onClick() }
        })
        live { hint.text = value() }
    }

    /** Рядок із вибором одного варіанта зі списку. */
    fun <T> choice(title: Int, options: List<T>, label: (T) -> String, get: () -> T, set: (T) -> Unit) =
        row(title, { label(get()) }) {
            MaterialAlertDialogBuilder(activity).setTitle(title)
                .setSingleChoiceItems(options.map(label).toTypedArray(), options.indexOf(get())) { d, i -> d.dismiss(); set(options[i]); refresh() }
                .setNegativeButton(R_CANCEL, null).show()
        }

    fun switch(title: Int, get: () -> Boolean, set: (Boolean) -> Unit): MaterialSwitch {
        val s = MaterialSwitch(activity).apply {
            setText(title); minHeight = dp(56); isChecked = get()
            setOnCheckedChangeListener { _, on -> if (on != get()) { set(on); refresh() } }
        }
        box.addView(s, LinearLayout.LayoutParams(-1, -2))
        live { s.isChecked = get() }
        return s
    }

    fun button(title: Int, tonal: Boolean = true, onClick: () -> Unit) = button(activity.getString(title), tonal, onClick)

    fun button(title: String, tonal: Boolean = true, onClick: () -> Unit) = button(title, if (tonal) M.attr.materialButtonTonalStyle else M.attr.materialButtonOutlinedStyle, onClick)

    /** Головна дія екрана. */
    fun mainButton(title: String, onClick: () -> Unit) = button(title, M.attr.materialButtonStyle, onClick)

    /** Другорядна дія, схожа на посилання. */
    fun textButton(title: Int, onClick: () -> Unit) = button(activity.getString(title), androidx.appcompat.R.attr.borderlessButtonStyle, onClick)

    private fun button(title: String, style: Int, onClick: () -> Unit) {
        box.addView(MaterialButton(activity, null, style).apply { text = title; setOnClickListener { onClick() } },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
    }

    fun add(v: View) = box.addView(v)
    fun live(update: () -> Unit) { refreshers += update; update() }
    fun dp(v: Int) = activity.dp(v)
    fun resolve(attr: Int) = activity.resolve(attr)

    private fun TextView.style(appearance: Int, color: Int) { setTextAppearance(resolve(appearance)); setTextColor(activity.themeColor(color)) }

    private companion object { val R_CANCEL = ua.onestyle.widgets.R.string.cancel }
}

fun Context.openLink(url: String) = try {
    startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
} catch (_: ActivityNotFoundException) {
    Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show()
}
fun Context.dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
fun Context.resolve(attr: Int) = TypedValue().also { theme.resolveAttribute(attr, it, true) }.resourceId
fun Context.themeColor(attr: Int) = com.google.android.material.color.MaterialColors.getColor(this, attr, android.graphics.Color.GRAY)
