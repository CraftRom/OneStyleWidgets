package ua.onestyle.widgets.widget

import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.widget.RemoteViews
import ua.onestyle.widgets.R
import ua.onestyle.widgets.data.Hours

/**
 * Червона цифра в годинах: перша, а якщо вона «0», то друга (15 → «1», 20 → «2», 09 → «9»).
 *
 * В оригіналі її малює View з прошивки OnePlus, а TextClock фарбує весь текст одним кольором.
 * Тому самі години невидимі (лишаються їхні ширина й тінь), а поверх стоять окремі цифри. Показує
 * та ховає їх лаунчер, без нашого процесу: формат "H" дає одну цифру до 10-ї години і дві після,
 * а віконця завширшки з цифру обрізають зайве.
 *
 * Жодних пікселів звідси не передаємо. Лаунчер HyperOS має іншу щільність екрана, ніж застосунки:
 * обчислені тут ширини не збігалися з його текстом, і цифри обрізало. Тепер кегль — у dp, як і в самих
 * годин, а ширини задають невидимі «0» і «00», які лаунчер міряє сам.
 * Кольорові цифри мають той самий інтервал, що й решта годин. У 1.4.0 сусідню цифру відсував великий інтервал,
 * а його краї лаунчер HyperOS рахує інакше, ніж наш процес, — і цифри зникали.
 * І жодної розмітки (spans) у форматах: TextClock у HyperOS показує голий текст, тож колір — лише на цілий напис.
 */
class RedDigit(private val context: Context, private val type: Type) {
    /**
     * [hours] — вибраний формат; [classic] — чи є нуль спереду у 12-годинному; [main] — колір решти цифр.
     * Для «Як у системі» обидва формати віддаємо одразу, як і в самих годин: перемикає їх система, а не ми.
     * Повертає false, якщо пофарбувати не можна: тоді години лишаються звичайними.
     */
    fun apply(v: RemoteViews, clockDp: Float, spacing: Float, hours: Hours, classic: Boolean, main: Int): Boolean {
        val family = type.clockFamily ?: return false
        val o = RemoteViews(context.packageName, R.layout.hour_digits)
        for (id in CLOCKS + R.id.zero + ONE + TWO + PUSH) {
            o.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, clockDp)
            o.setFloat(id, "setLetterSpacing", spacing)
        }
        val h12 = if (hours == Hours.H24) "H" else "h"; val h24 = if (hours == Hours.H12) "h" else "H"
        for (id in CLOCKS) clockFormat(o, id, h12, h24, family)
        // Пробіл, а не порожній рядок: порожній формат TextClock може замінити своїм
        clockFormat(o, R.id.zero, if (hours == Hours.H24 || classic) "0" else " ", if (hours == Hours.H12 && !classic) " " else "0", family)
        if (family != Type.LIGHT) {
            for (id in ONE) o.setTextViewText(id, styled("0", family))
            for (id in TWO) o.setTextViewText(id, styled("00", family))
            for (id in PUSH) o.setTextViewText(id, styled("000:", family))
        }
        if (classic) {
            o.setColor(R.id.first, "setTextColor", R.color.w_red_classic)
            o.setColor(R.id.single, "setTextColor", R.color.w_red_classic)
        }
        for (id in listOf(R.id.zero, R.id.second)) o.setColor(id, "setTextColor", main)
        v.addView(R.id.hour_digits, o)
        return true
    }

    companion object {
        private val CLOCKS = listOf(R.id.first, R.id.second, R.id.single, R.id.zero_push1, R.id.zero_push2, R.id.single_push1, R.id.single_push2,
            R.id.second_push1, R.id.second_push2)
        private val ONE = listOf(R.id.size_first, R.id.size_second, R.id.size_digit2)
        private val TWO = listOf(R.id.size_box1)
        private val PUSH = listOf(R.id.size_zero, R.id.size_single, R.id.size_box2)

        /** Інший шрифт, ніж у layout'і, RemoteViews може задати лише через span. На HyperOS він губиться, див. [Type]. */
        fun styled(text: String, family: String?): CharSequence = if (family == null || family == Type.LIGHT) text else
            SpannableString(text).apply { setSpan(TypefaceSpan(family), 0, text.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE) }

        fun clockFormat(v: RemoteViews, id: Int, pattern: String, family: String?) = clockFormat(v, id, pattern, pattern, family)
        fun clockFormat(v: RemoteViews, id: Int, h12: String, h24: String, family: String?) {
            v.setCharSequence(id, "setFormat12Hour", styled(h12, family))
            v.setCharSequence(id, "setFormat24Hour", styled(h24, family))
        }
    }
}
