package ua.onestyle.widgets.widget

import android.content.Context
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import android.os.Build
import android.icu.text.SimpleDateFormat
import android.text.format.DateFormat
import android.util.SizeF
import ua.onestyle.widgets.data.Kind
import ua.onestyle.widgets.data.Scale
import ua.onestyle.widgets.data.Style
import ua.onestyle.widgets.data.WidgetConfig
import java.util.Calendar
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Пропорції одного з розмірів оригіналу, dp. [main] — час або температура; [day] — день тижня;
 * [top] — відступ над великим рядком (погода 1.x, час у «Погода + годинник»); [head] — порожнє поле згори;
 * [spacing] — міжлітерний інтервал великого рядка, em; [minHeight] — з якої висоти віджета оригінал брав цей розмір.
 */
data class Look(
    val main: Float, val date: Float, val day: Float = 0f, val des: Float = 0f, val degree: Float = main, val slogan: Float = 0f,
    val dateTop: Float = 0f, val desTop: Float = 0f, val top: Float = 0f, val head: Float = 0f,
    val spacing: Float = Fitter.SPACING, val minHeight: Float = 0f,
) {
    fun scaled(s: Float) = Look(main * s, date * s, day * s, des * s, degree * s, slogan * s, dateTop * s, desTop * s, top * s, head * s, spacing, minHeight)
}

/** Що показувати: чим менше місця, тим коротша дата, а у віджеті заввишки в одну клітинку — лише головне. */
enum class Form(val oneRow: Boolean = false) { FULL, SHORT, COMPACT(true), MINI(true) }

/** Готове рішення для одного розміру віджета. Відступи — dp. */
class Fit(val look: Look, val form: Form, val padX: Float, val padY: Float, val extraTop: Float, val innerWidth: Float, val scale: Float)

/** Ширина й висота тексту системним шрифтом саме цього телефона: Roboto, MiSans, One UI Sans… */
class Type(context: Context, families: List<String> = if (isXiaomi) listOf(LIGHT) else CLOCK_FAMILIES) {
    private val bolder = context.resources.configuration.fontWeightAdjustment.takeIf { it in 1..1000 } ?: 0   // «Жирний текст» у доступності

    fun paint(family: String, spacing: Float = 0f, digits: String? = null) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = UNIT
        letterSpacing = spacing
        val base = Typeface.create(family, Typeface.NORMAL)
        typeface = if (bolder == 0) base else Typeface.create(base, (base.weight + bolder).coerceIn(1, 1000), false)
        if (digits != null) fontFeatureSettings = digits
    }

    /** Шрифт часу, у якому кожна цифра тримається свого місця; null — такого немає, тоді цифру не фарбуємо. */
    val clockFamily: String? = if (String.format(context.resources.configuration.locales[0], "%d", 1) != "1") null else
        families.firstOrNull { paint(it, digits = TABULAR).tidyDigits() }

    /** Цифри однакової ширини й не виступають за неї (буває в рукописних і похилих темах): інакше віконце їх обріже. */
    private fun Paint.tidyDigits(): Boolean {
        val width = measureText("0"); val box = Rect()
        return ('0'..'9').all { d ->
            getTextBounds(d.toString(), 0, 1, box)
            abs(measureText(d.toString()) - width) < .5f && box.left >= -1 && (d > '2' || box.right <= width + SPACE)      // першою буває лише 0, 1 або 2
        }
    }

    /** Крок цифри в часі. Саме різниця: з Android 15 міжлітерний інтервал на краях рядка відкидається. */
    fun digit(spacing: Float) = paint(clockFamily ?: LIGHT, spacing, TABULAR).run { widthOf("00") - widthOf("0") }

    /** Наскільки підняти двокрапку, щоб стала по центру цифр, em: в оригіналі це символ «∶», а в системних шрифтах «:» стоїть на рядку. */
    val colonLift: Float by lazy {
        val p = paint(clockFamily ?: LIGHT); val box = Rect()
        fun center(s: String) = p.getTextBounds(s, 0, 1, box).let { box.exactCenterY() / UNIT }
        (center(":") - center("0")).coerceIn(0f, .2f)
    }

    /** Відстань від верху рядка до середини цифр, em. */
    val digitCenter: Float by lazy {
        val p = paint(clockFamily ?: LIGHT); val box = Rect()
        p.getTextBounds("0", 0, 1, box); (box.exactCenterY() - p.fontMetrics.top) / UNIT
    }

    /** Скільки em рядок TextView займає над базовою лінією і під нею. Питаємо сам рушій: з Android 13 правило інше. */
    fun rowBox(family: String): Pair<Float, Float> = boxes.getOrPut(family) {
        val l = StaticLayout.Builder.obtain("15", 0, 2, TextPaint(paint(family)), 10_000).setIncludePad(true).build()
        l.getLineBaseline(0) / UNIT to (l.height - l.getLineBaseline(0)) / UNIT
    }
    private val boxes = HashMap<String, Pair<Float, Float>>()

    /** Порожнє поле ліворуч від знака, em. */
    fun lead(s: String, family: String, digits: String? = null): Float = Rect().let { paint(family, digits = digits).getTextBounds(s, 0, s.length, it); it.left / UNIT }

    /** Змінюється разом зі шрифтом телефона. */
    val signature: String get() = "$clockFamily $bolder " + listOf(LIGHT, REGULAR).joinToString(" ") { paint(it).measureText("0123 Wagф").toString() }

    companion object {
        /** TextClock у HyperOS/MIUI має власну реалізацію: губить розмітку формату й не відмінює місяці. */
        val isXiaomi get() = Build.MANUFACTURER.equals("Xiaomi", true) || listOf("xiaomi", "redmi", "poco").any { it.equals(Build.BRAND, true) }
        const val UNIT = 200f
        private const val SPACE = Fitter.SPACING * UNIT
        const val TABULAR = "tnum"
        const val PROPORTIONAL = "pnum"
        const val LIGHT = "sans-serif-light"
        const val REGULAR = "sans-serif"
        /** Якщо шрифт оболонки має цифри різної ширини, для часу беремо Roboto, який лежить у системі поруч. */
        val CLOCK_FAMILIES = listOf(LIGHT, "roboto", "sans-serif-condensed-light")
        fun Paint.widthOf(s: CharSequence) = measureText(s, 0, s.length) / UNIT
        /** Висота рядка TextView (includeFontPadding). */
        val Paint.line get() = fontMetrics.let { it.bottom - it.top } / UNIT
    }
}

/**
 * Підбирає пропорції та масштаб під розмір віджета. Усі рядки масштабуються разом, тож вигляд
 * лишається як в оригіналі, а місце використовується повністю — на будь-якій сітці лаунчера.
 */
class Fitter(context: Context, private val type: Type) {
    private val density = context.resources.displayMetrics.density
    private val locale: Locale = context.resources.configuration.locales[0]
    val weekday = Weekday(locale, type)
    private val days by lazy { longest(listOf("EEEE")) }
    private val dates = HashMap<String, String>()

    /** Щільні літери — ознака фірмового шрифту, а кирилиці в ньому немає: її й оригінал малював системним. */
    val daySpacing: Float by lazy { if (days.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN }) SPACING else 0f }

    fun datePattern(kind: Kind, style: Style, form: Form): String = DateFormat.getBestDateTimePattern(locale, when {
        kind == Kind.CLOCK && !form.oneRow -> "MMMMd"            // в один рядок день тижня переїжджає до дати
        style == Style.CLASSIC || form == Form.SHORT || form == Form.MINI -> "EEEMMMd"
        else -> "EEEEMMMMd"
    })

    fun fit(kind: Kind, config: WidgetConfig, size: SizeF): Fit {
        val style = config.style.takeIf { it in kind.styles } ?: Style.V3
        val card = !config.theme.transparent || style == Style.OUTLINE
        val padX = if (card) min(20f, size.width * .08f) else min(5f, size.width * .03f)
        val padY = if (card) min(14f, size.height * .1f) else min(5f, size.height * .06f)
        val edge = if (style == Style.OUTLINE) OUTLINE else 0f
        val inW = max(20f, size.width - 2 * padX * PADDING - 3 * edge); val inH = max(16f, size.height - 2 * padY * PADDING - 2 * edge - ROUNDING / density)
        val fill = config.scale == Scale.FILL
        val looks = LOOKS.getValue(kind to table(style)).filter { fill || it.minHeight <= size.height }
        val limit = looks[0].main * MAX

        var best: Triple<Look, Form, Float>? = null
        for (form in Form.entries) {
            for (l in if (form.oneRow) listOf(if (kind == Kind.CLOCK) ONE_ROW_CLOCK else ONE_ROW_WEATHER) else looks) {
                val (w, h) = box(kind, style, l, form)
                val s = min(min(inW / w, inH / h) * SAFE, if (fill) limit / l.main else 1f)
                // Дрібніше за 11 dp не читається: краще коротша дата, ніж мікроскопічний текст
                if (form != Form.MINI && min(l.date, if (l.des > 0) l.des else l.date) * s < MIN_TEXT) continue
                if (best == null || l.main * s > best.first.main * best.third + .5f) best = Triple(l, form, s)
            }
            if (best != null) break
        }
        val (l, form, s) = best!!
        // Порожнє поле згори — як в оригіналі, доки є запас висоти. На підкладці вміст стоїть посередині
        val spare = (inH - box(kind, style, l, form).second * s).coerceAtLeast(0f)
        val head = if (size.height >= TALL && l.head > 0) max(HEAD, l.head) else l.head
        // Ціла кількість пікселів на цифру: чіткіші краї, а пофарбована цифра стає точно на своє місце
        val digit = type.digit(l.spacing) * density
        val main = if (kind == Kind.WEATHER || style == Style.OUTLINE) l.main * s else max(1f, floor(l.main * s * digit)) / digit
        return Fit(l.scaled(s).copy(main = main), form, padX, padY, if (card) 0f else if (fill) min(HEAD, spare / 2) else min(head * s, spare), inW, s)
    }

    /** Розмір вмісту в масштабі 1 з найдовшими днем і датою цієї мови: кегль не стрибає щодня. */
    private fun box(kind: Kind, style: Style, l: Look, form: Form): Pair<Float, Float> = with(Type) {
        fun Paint.row() = max(line, ROW_TOP + ROW_BOTTOM)          // висоту рядка вирівняно під оригінал, див. WidgetRenderer.align
        val classic = style == Style.CLASSIC
        val light = type.paint(Type.LIGHT, l.spacing); val small = type.paint(if (classic) Type.REGULAR else Type.LIGHT)
        val clock = type.paint(type.clockFamily ?: Type.LIGHT, l.spacing, if (style == Style.OUTLINE) Type.PROPORTIONAL else Type.TABULAR)
        val pattern = datePattern(kind, style, form)
        val dateText = dates.getOrPut(pattern) { longest(listOf(pattern)) }.let { if (style == Style.CLASSIC) it.uppercase(locale) else it }
        val date = small.widthOf(dateText) * l.date to small.row() * l.date + l.dateTop
        val time = (if (classic) clock.widthOf("0000") + COLON else clock.widthOf("00:00")) * l.main to clock.row() * l.main + l.top
        val des = small.row() * l.des + l.desTop
        val rows = when (kind) {
            Kind.CLOCK -> listOfNotNull(if (form.oneRow) null else type.paint(Type.LIGHT, daySpacing).widthOf(days) * l.day to light.row() * l.day, time, date)
            Kind.WEATHER_CLOCK -> listOfNotNull(if (form.oneRow) null else date, 0f to des, time)
            Kind.WEATHER -> listOfNotNull(
                light.widthOf("-28") * l.main + light.widthOf("°") * l.degree + l.main * (ICON + ICON_GAP) to max(light.row() * l.main + l.top + des, light.row() * l.slogan * 2 + SLOGAN),
                if (form.oneRow) null else date,
            )
        }
        rows.maxOf { it.first } to rows.sumOf { it.second.toDouble() }.toFloat()
    }

    /** DateFormat пише мовою застосунку, а дата потрібна мовою лаунчера: вони можуть різнитися. */
    private fun text(pattern: String, day: Calendar) = if (locale == Locale.getDefault()) DateFormat.format(pattern, day) else SimpleDateFormat(pattern, locale).format(day.time)

    private fun longest(patterns: List<String>): String {
        val paint = type.paint(Type.REGULAR)
        val day = Calendar.getInstance().apply { set(2026, Calendar.JANUARY, 20, 12, 0) }
        // По тижню з кожного місяця: усі пари «день тижня + місяць» із двозначним числом
        return (0 until 12).flatMap { m -> (20..26).map { d -> day.set(2026, m, d); patterns.joinToString("") { text(if (weekday.isNeeded) weekday.literal(it, LocalDate.of(2026, m + 1, d).dayOfWeek) else it, day) } } }.maxBy { paint.measureText(it) }
    }

    companion object {
        /** Рядок фірмового шрифту оригіналу: над базовою лінією, під нею, поле перед першим знаком (em). */
        const val ROW_TOP = 1.064f
        const val ROW_BOTTOM = .296f
        const val LEAD = .032f
        const val SPACING = -0.03f                              // той самий, що в tools/make_layouts.py
        const val OUTLINE = 1.4f
        const val ICON = .62f                                   // іконка відносно температури
        const val ICON_GAP = .12f
        const val SLOGAN = 7f                                   // під «Never Settle»
        /** Двокрапка 1.x: сторона крапки, відстань між крапками, ширина разом із полями (em). */
        const val DOT = .069f
        const val DOT_STEP = .266f
        const val COLON = .344f
        private const val HEAD = 110 / 2.625f                   // поле згори у високому віджеті
        private const val TALL = 290f                           // 760 px оригіналу
        private const val MAX = 1.35f                           // більше за оригінал — лише на широких екранах
        private const val MIN_TEXT = 11f
        private const val ROUNDING = 8f                         // px: TextView округлює висоту кожного рядка вгору
        private const val PADDING = 1.15f                       // поля RemoteViews задає лише в px, а щільність лаунчера буває іншою
        private const val SAFE = .97f                           // заокруглення та інший рушій тексту в лаунчері

        private fun px(v: Int) = v / 2.625f                     // px оригіналу: екран 1080p, 420 dpi
        private fun clock(day: Int, time: Int, date: Int, dateTop: Int, head: Int = 0, minHeight: Float = 0f) =
            Look(px(time), px(date), day = px(day), dateTop = px(dateTop), head = px(head), minHeight = minHeight)
        private fun weather(temp: Int, des: Int, date: Int, slogan: Int, desTop: Int, dateTop: Int, head: Int = 0, minHeight: Float = 0f) =
            Look(px(temp), px(date), des = px(des), slogan = px(slogan), desTop = px(desTop), dateTop = px(dateTop), head = px(head), minHeight = minHeight)
        private fun wclock(date: Int, des: Int, time: Int, head: Int = 0, minHeight: Float = 0f) =
            Look(px(time), px(date), des = px(des), top = 3f, head = px(head), minHeight = minHeight)
        /** Час у ширшому накресленні «text» фірмового шрифту: цифри на 5 % вищі й стоять вільніше. */
        private fun Look.wide() = copy(main = main * 1.05f, spacing = 0f)

        private val ONE_ROW_CLOCK = Look(26f, 12f)
        private val ONE_ROW_WEATHER = Look(26f, 12f, des = 12f, slogan = 18f)

        private fun table(style: Style) = when (style) { Style.V2 -> "v2"; Style.CLASSIC -> "classic"; else -> "v3" }

        /**
         * Розміри зі схем оригіналу, від великого до малого. Поле згори (head) у двох випадках менше, ніж у схемі:
         * у годиннику 3.0.25 — на 17 px, бо рядок системного шрифту вищий; у 1.x — на 5 dp, бо там не було полів.
         */
        private val LOOKS = mapOf(
            (Kind.CLOCK to "v2") to listOf(clock(144, 144, 48, 12, 110, TALL), clock(144, 144, 36, 8), clock(96, 96, 36, 8), clock(63, 63, 27, 9)),
            (Kind.CLOCK to "v3") to listOf(clock(138, 138, 48, 12, 63), clock(76, 76, 36, 8), clock(35, 35, 23, 4)),
            (Kind.WEATHER to "v2") to listOf(weather(230, 54, 36, 144, 12, 12, 110, TALL), weather(165, 36, 36, 96, 12, 0), weather(144, 48, 36, 63, 12, 0), weather(84, 27, 27, 48, 7, 0)),
            (Kind.WEATHER to "v3") to listOf(weather(230, 54, 36, 144, 12, 12, 110, TALL), weather(230, 54, 36, 144, 5, 5, 40), weather(118, 36, 36, 56, 12, 0), weather(44, 18, 16, 30, 3, 0)),
            (Kind.WEATHER to "classic") to listOf(Look(72f, 18f, des = 16f, degree = 45f, slogan = 30f, top = 6f, head = 35f, spacing = 0f), Look(43f, 14f, des = 12f, degree = 23f, slogan = 23f, spacing = 0f)),
            (Kind.WEATHER_CLOCK to "v2") to listOf(wclock(36, 63, 165, 110, TALL), wclock(36, 54, 136).wide(), wclock(36, 54, 116).wide(), wclock(36, 48, 63).wide(), wclock(27, 36, 63).wide()),
            (Kind.WEATHER_CLOCK to "v3") to listOf(wclock(42, 63, 165, 90).wide(), wclock(36, 56, 116).wide(), wclock(36, 48, 63).wide(), wclock(22, 26, 43).wide()),
            (Kind.WEATHER_CLOCK to "classic") to listOf(Look(64f, 18f, des = 18f, desTop = 3f, top = 3f, head = 35f, spacing = 0f), Look(43f, 15f, des = 15f, spacing = 0f)),
        )
    }
}
