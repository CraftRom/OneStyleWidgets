package ua.onestyle.widgets.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.icu.text.DateFormatSymbols
import android.text.format.DateFormat
import android.widget.TextClock
import ua.onestyle.widgets.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Calendar
import java.util.Locale

/**
 * «31 грудня», а не «31 грудень». Android сам ставить місяць у родовий відмінок, але TextClock у HyperOS — ні.
 * Там у формат дати вписуємо готові назви: 1–9 числа видно один напис, 10–31 — інший (layout/date_months_*.xml),
 * тож опівночі 31 грудня лаунчер сам покаже «1 січня». Далі віджет має раз перемалюватися між 1 і 9 числом і раз
 * між 10 і 31: на це є [arm], погода й добовий таймер системи.
 * Перевірити це із застосунку не можна: HyperOS підмінює годинник лише в лаунчері, тому на Xiaomi так робимо завжди.
 * На решті телефонів формат лишається звичайним і від нашого процесу не залежить.
 */
object MonthName {
    /** Підміняють лише тести. */
    internal var now: () -> Long = System::currentTimeMillis

    /** Що насправді показує TextClock цієї оболонки. Підміняють лише тести. */
    internal var shown: (Context, String) -> String = { context, pattern ->
        runCatching { TextClock(context).apply { format12Hour = pattern; format24Hour = pattern }.text.toString() }.getOrNull()?.ifEmpty { null }
            ?: DateFormat.format(pattern, Calendar.getInstance()).toString()
    }

    internal fun today(): LocalDate = Instant.ofEpochMilli(now()).atZone(ZoneId.systemDefault()).toLocalDate()

    /** Друга половина правила «1–9 / 10–31»: змінилася — вписані назви треба оновити. */
    fun phase(): String = today().run { "$monthValue${if (dayOfMonth < 10) "a" else "b"}" }

    /** Формати для 1–9 і для 10–31 числа; якщо система впорається сама, обидва збігаються з [pattern]. */
    fun formats(context: Context, pattern: String, locale: Locale): Pair<String, String> {
        val month = today().monthValue - 1
        val two = fix(context, pattern, locale, month, month)
        return (if (today().dayOfMonth < 10) two else fix(context, pattern, locale, month, (month + 1) % 12)) to two
    }

    /** Формат для певної дати найближчого тижня. */
    fun format(context: Context, pattern: String, locale: Locale, date: LocalDate) = fix(context, pattern, locale, today().monthValue - 1, date.monthValue - 1)

    /** Вписує назву місяця [month], якщо оболонка пише поточний місяць [current] у називному відмінку. */
    private fun fix(context: Context, pattern: String, locale: Locale, current: Int, month: Int): String {
        val symbols = DateFormatSymbols.getInstance(locale)
        val own = context.resources.getStringArray(R.array.months)
        // Парні частини — поза лапками, непарні — готовий текст на кшталт «d 'de' MMMM»
        return pattern.split("'").mapIndexed { i, part ->
            if (i % 2 == 1) part else MONTH.replace(part) { m ->
                val width = if (m.value.length == 3) DateFormatSymbols.ABBREVIATED else DateFormatSymbols.WIDE
                fun alone(n: Int) = symbols.getMonths(DateFormatSymbols.STANDALONE, width)[n]
                fun right(n: Int) = if (width == DateFormatSymbols.WIDE && own.size == 12) own[n] else symbols.getMonths(DateFormatSymbols.FORMAT, width)[n]
                val broken = right(month) != alone(month) && (Type.isXiaomi || shown(context, "d ${m.value}").let { right(current) !in it && alone(current) in it })
                // Лапки потрібні лише латиниці: кирилицю формат і так пропускає без змін
                if (!broken) m.value else right(month).let { name -> if (name.any { it in 'a'..'z' || it in 'A'..'Z' }) "'$name'" else name }
            }
        }.joinToString("'")
    }

    /** Перемалювати 1-го або 10-го числа, що ближче, або [tomorrow]. Телефон не будить: спрацює, щойно ввімкнуть екран. */
    fun arm(context: Context, tomorrow: Boolean = false) {
        val day = today()
        val next = (if (tomorrow) day.plusDays(1) else if (day.dayOfMonth < 10) day.withDayOfMonth(10) else day.withDayOfMonth(1).plusMonths(1)).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val intent = PendingIntent.getBroadcast(context, 0, Intent(context, SystemEventsReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, next, intent)
    }

    private const val ACTION = "ua.onestyle.widgets.NEW_MONTH"
    private val MONTH = Regex("[ML]{3,4}")
}
