package ua.onestyle.widgets.widget

import android.icu.text.DateFormatSymbols
import java.time.DayOfWeek
import java.util.Locale
import kotlin.math.ceil

/**
 * «Середа», а не «середа». Українська, французька, польська й багато інших мов пишуть дні з малої літери, і TextClock
 * теж. Великої він не вміє, а вписати назву готовим текстом не можна: після півночі на віджеті лишився б учорашній день.
 * Тому лаунчер отримує всі сім назв і щодня сам вибирає потрібну; як саме — у weekday() в tools/make_layouts.py.
 * Мовам, де дні й так із великої, це не потрібно: там лишається звичайний TextClock.
 */
class Weekday(private val locale: Locale, type: Type) {
    private val symbols = DateFormatSymbols.getInstance(locale)
    private val paint = type.paint(Type.REGULAR)

    private fun name(day: DayOfWeek, width: Int = DateFormatSymbols.WIDE, context: Int = DateFormatSymbols.FORMAT) =
        symbols.getWeekdays(context, width)[day.value % 7 + 1]

    private fun capital(day: DayOfWeek, width: Int = DateFormatSymbols.WIDE, context: Int = DateFormatSymbols.FORMAT) =
        name(day, width, context).replaceFirstChar { it.titlecase(locale) }

    /** Мітка складається з назв трьох видів: повних, скорочених і однолітерних. Чим більша різниця ширин [gap], тим надійніше. */
    private inner class Mark(vararg val counts: Int) {
        private fun unit(part: (Int) -> String) = counts.withIndex().joinToString(".") { (i, n) -> List(n) { part(i) }.joinToString(".") }.trim('.').replace("..", ".")
        /** Крок повтору, а не ширина самої назви: літери на стику теж зсуваються одна до одної (кернінг). */
        private val widths = DayOfWeek.entries.map { d -> unit { name(d, WIDTHS[it]) }.let { paint.measureText("$it.$it.$it") - paint.measureText("$it.$it") } / Type.UNIT }.sorted()
        val gap = widths.zipWithNext { a, b -> b - a }.min()
        val width = widths.last()
        fun pattern(times: Int) = List(times) { unit { PATTERNS[it] } }.joinToString(".")
        fun text(day: DayOfWeek, times: Int) = List(times) { unit { quote(name(day, WIDTHS[it])) } }.joinToString(".")
    }

    /** Здебільшого досить самої назви; у шведській «onsdag» і «söndag» однаково широкі, там допомагають скорочення. */
    private val mark by lazy {
        Mark(1, 0, 0).takeIf { it.gap >= GAP } ?: (0..2).flatMap { a -> (0..3).flatMap { b -> (0..3).map { c -> Triple(a, b, c) } } }
            .filter { (a, b, c) -> a + b + c > 0 }.map { (a, b, c) -> Mark(a, b, c) }.maxBy { it.gap / it.width }
    }

    /** Написи мають великі літери там, де система поставила б малі. */
    val isNeeded: Boolean by lazy { DayOfWeek.entries.any { name(it) != capital(it) } && mark.gap > 0 }

    /** Формат для weekday_now і мітки днів для віджета завширшки [widget] dp; null — шрифт не розрізняє назв (усі літери однакові). */
    fun marks(widget: Float, density: Float): Pair<String, List<String>>? {
        if (!isNeeded) return null
        val times = ceil((widget * 1.4f + 80) / (mark.gap * MARK_SIZE)).toInt()
        if (times * mark.width * MARK_SIZE > minOf(MAX_LINE / density, MAX_WIDTH)) return null
        return mark.pattern(times) to DayOfWeek.entries.map { mark.text(it, times) }
    }

    /** Той самий формат дати, у якому день тижня — готове слово з великої літери. */
    fun literal(pattern: String, day: DayOfWeek): String = pattern.split("'").mapIndexed { i, part ->
        if (i % 2 == 1) part else DAY.replace(part) { m ->
            quote(capital(day, if (m.value.length == 4) DateFormatSymbols.WIDE else DateFormatSymbols.ABBREVIATED,
                if (m.value[0] == 'c') DateFormatSymbols.STANDALONE else DateFormatSymbols.FORMAT))
        }
    }.joinToString("'")

    companion object {
        /** Є в цьому форматі день тижня? */
        fun isIn(pattern: String) = pattern.split("'").filterIndexed { i, _ -> i % 2 == 0 }.any { DAY.containsMatchIn(it) }

        /** Лапки потрібні лише латиниці: решту літер формат пропускає без змін. */
        internal fun quote(s: String) = s.replace("'", "’").let { if (it.any { c -> c in 'a'..'z' || c in 'A'..'Z' }) "'$it'" else it }

        private val WIDTHS = listOf(DateFormatSymbols.WIDE, DateFormatSymbols.ABBREVIATED, DateFormatSymbols.NARROW)
        private val PATTERNS = listOf("EEEE", "EEE", "EEEEE")
        private val DAY = Regex("[Ec]{1,4}")
        private const val GAP = .012f
        private const val MARK_SIZE = 4000f                     // кегль міток, дублюється в tools/make_layouts.py
        private const val MAX_LINE = 900_000f                   // px: довшого рядка TextView не міряє
        private const val MAX_WIDTH = 390_000f                  // dp: довжина стрічки у weekday.xml
    }
}
