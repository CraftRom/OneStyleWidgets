package ua.onestyle.widgets.widget

import android.app.LocaleManager
import android.app.PendingIntent
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.LocaleList
import android.provider.Settings
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import ua.onestyle.widgets.R
import ua.onestyle.widgets.data.Hours
import ua.onestyle.widgets.data.Kind
import ua.onestyle.widgets.data.Style
import ua.onestyle.widgets.data.Theme
import ua.onestyle.widgets.data.WidgetConfig
import ua.onestyle.widgets.data.Zone
import ua.onestyle.widgets.weather.Units
import ua.onestyle.widgets.weather.Weather
import java.time.ZoneId
import java.util.Date
import kotlin.math.min
import kotlin.math.roundToInt

/** Усе, що потрібно для малювання, крім самого віджета. */
class WeatherView(val weather: Weather?, val units: Units, val placeName: String?, val now: Long = System.currentTimeMillis())

/** Мови телефона, якщо для застосунку вибрано іншу (Android 13+); інакше null. Підміняють лише тести. */
internal var phoneLanguages: (Context) -> LocaleList? = { context ->
    if (Build.VERSION.SDK_INT < 33) null
    else context.getSystemService(LocaleManager::class.java)?.let { m -> m.systemLocales.takeIf { !m.applicationLocales.isEmpty && !it.isEmpty } }
}

private fun Context.inSystemLanguage(): Context {
    val languages = phoneLanguages(this) ?: return this
    return createConfigurationContext(Configuration(resources.configuration).apply { setLocales(languages) })
}

/** На чому стоїть текст і яка під ним тінь; кожному варіанту відповідає свій набір layout'ів. */
private enum class Surface(val shadow: Int) { WALL(R.color.w_shadow_dark), HALO(R.color.w_shadow_light), PLAIN(0), CARD(0) }

/** Збирає RemoteViews. Використовує лише те, що є в кожному лаунчері: TextView, TextClock, ImageView, LinearLayout. */
class WidgetRenderer(private val context: Context, private val data: WeatherView, clockFamilies: List<String>? = null, private val isPreview: Boolean = false) {
    /**
     * Дату й день пише лаунчер, а він говорить мовою телефона. Застосунку ж у налаштуваннях Android можна вибрати іншу,
     * і тоді наші назви днів не збіглися б з його. У прев'ю всередині застосунку мова, навпаки, його власна.
     */
    private val launcher = if (isPreview) context else context.inSystemLanguage()
    private val type = (if (clockFamilies == null) Type(launcher) else Type(launcher, clockFamilies))
    private val fitter = Fitter(launcher, type)
    private val redDigit = RedDigit(context, type)
    private val locale = launcher.resources.configuration.locales[0]
    private val patterns = HashMap<String, Pair<String, String>>()

    /** Назву місяця вписано готовим текстом: після зміни місяця віджет треба перемалювати. */
    val fixedMonth get() = weekly || patterns.any { (plain, shown) -> shown.toList().any { it != plain } }

    /** Назви місяців вписано на тиждень уперед, по одній на день тижня: перемальовуємо щодня. */
    var weekly = false
        private set

    /**
     * Усе, від чого залежить вигляд віджета, одним рядком: однаковий рядок — перемальовувати нема чого.
     * Номер завантаження потрібен, бо після перезапуску телефона система вміст віджетів забуває.
     */
    fun state(kind: Kind, id: Int, config: WidgetConfig, sizes: List<SizeF>): String {
        val c = context.resources.configuration
        val w = data.weather.takeIf { kind != Kind.CLOCK }
        return listOf(
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0),
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime,
            config, sizes, c.locales.toLanguageTags(), locale, c.densityDpi, type.signature,
            ZoneId.systemDefault(), MonthName.phase(), if (weekly(config)) MonthName.today() else null,
            w?.let { listOf(it.condition, it.isDay, describe(it, config, data.units.temperature(it.temperature))) },
            kind.zones.map { TapActions.activity(context, id, config.action(it)).component?.flattenToShortString() },
        ).joinToString("|")
    }

    /**
     * Набір варіантів за розміром; на Android 12+ лаунчер сам бере найбільший, що вміщується.
     * [exact] — розміри, які він повідомив: під них малюємо точно. Сітка [GRID] — на випадок, якщо
     * оболонка розміру не повідомляє або віджет щойно розтягнули, а ми ще не перемалювали.
     */
    fun render(kind: Kind, id: Int, config: WidgetConfig, exact: List<SizeF> = emptyList()): RemoteViews {
        val actions = actions(kind, id, config)
        if (config.simple) return variant(kind, config, simpleSize(exact.ifEmpty { listOf(GRID.first()) }), actions)
        val sizes = (exact.take(MAX_VARIANTS - GRID.size) + GRID).distinct()
        return RemoteViews(sizes.associateWith { variant(kind, config, it, actions) })
    }

    // Пошук застосунків і створення PendingIntent виконуються один раз на зону для всіх розмірів.
    private fun actions(kind: Kind, id: Int, config: WidgetConfig) =
        kind.zones.associateWith { TapActions.pendingIntent(context, id, it, config.action(it)) }

    /** У режимі сумісності варіант один — під теперішню орієнтацію екрана. */
    private fun simpleSize(sizes: List<SizeF>) = if (context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) sizes.maxBy { it.width } else sizes.minBy { it.width }

    /** Віджет під один конкретний розмір, dp. */
    fun render(kind: Kind, id: Int, settings: WidgetConfig, size: SizeF): RemoteViews =
        variant(kind, settings, size, actions(kind, id, settings))

    private fun variant(kind: Kind, settings: WidgetConfig, size: SizeF, actions: Map<Zone, PendingIntent>): RemoteViews {
        // Контур увесь складається з накладок, тож у режимі сумісності замість нього — найближчий за кольором стиль
        val config = if (settings.simple) settings.copy(redOne = settings.redOne && kind == Kind.WEATHER, style = if (settings.style == Style.OUTLINE) Style.YELLOW else settings.style) else settings
        val fit = fitter.fit(kind, config, size)
        val v = RemoteViews(context.packageName, layout(kind, config))
        sizes(v, kind, config, fit)
        align(v, kind, config, fit.look)
        val main = colors(v, kind, config)
        dates(v, kind, config, fit, size, actions.getValue(Zone.DATE))
        if (outlined(kind, config)) outlineTime(v, config, fit.look, actions.getValue(Zone.CLOCK))
        else if (kind != Kind.WEATHER) hours(v, config, fit.look, main)
        if (kind != Kind.CLOCK) weather(v, kind, config, fit)
        taps(v, kind, config, actions)
        return v
    }

    // --- Розміри -------------------------------------------------------------------------------

    private fun sizes(v: RemoteViews, kind: Kind, config: WidgetConfig, fit: Fit) {
        val l = fit.look
        fun text(size: Float, vararg ids: Int) = ids.forEach { v.setTextViewTextSize(it, TypedValue.COMPLEX_UNIT_DIP, size) }
        fun pad(id: Int, left: Float = 0f, top: Float = 0f, right: Float = 0f, bottom: Float = 0f) = v.setViewPadding(id, px(left), px(top), px(right), px(bottom))
        fun spacing(em: Float, vararg ids: Int) = ids.forEach { v.setFloat(it, "setLetterSpacing", em) }
        fun icon(size: Float, start: Float, end: Float) {
            v.setViewLayoutWidth(R.id.icon_box, size, TypedValue.COMPLEX_UNIT_DIP); v.setViewLayoutHeight(R.id.icon_box, size, TypedValue.COMPLEX_UNIT_DIP)
            v.setViewLayoutMargin(R.id.icon_box, RemoteViews.MARGIN_START, start, TypedValue.COMPLEX_UNIT_DIP)
            v.setViewLayoutMargin(R.id.icon_box, RemoteViews.MARGIN_END, end, TypedValue.COMPLEX_UNIT_DIP)
        }
        pad(R.id.widget_layout, fit.padX, fit.padY, fit.padX, fit.padY)
        v.setViewLayoutHeight(R.id.head, fit.extraTop, TypedValue.COMPLEX_UNIT_DIP)
        text(l.date, R.id.date_text)
        pad(R.id.date_text, top = l.dateTop)
        if (kind != Kind.WEATHER && !outlined(kind, config)) {
            val classic = config.style == Style.CLASSIC
            val ids = CLOCK_IDS.filter { !classic || it != R.id.clock_colon }.toIntArray()
            text(l.main, *ids); spacing(l.spacing, *ids)
            pad(R.id.clock_group, top = l.top)
            if (classic) colonDots(v, l) else
                v.setViewLayoutMargin(R.id.clock_colon, RemoteViews.MARGIN_TOP, -type.colonLift * l.main, TypedValue.COMPLEX_UNIT_DIP)
        }
        when (kind) {
            Kind.CLOCK -> {
                val ids = if (config.style == Style.OUTLINE) OUTLINE_DAY + R.id.day_text else intArrayOf(R.id.day_text)
                text(l.day, *ids); spacing(fitter.daySpacing, *ids)
                ids.forEach { v.setViewVisibility(it, if (fit.form.oneRow) View.GONE else View.VISIBLE) }
            }
            Kind.WEATHER -> {
                text(l.main, R.id.temp); text(l.degree, R.id.degree); text(l.des, R.id.weather_des); text(l.slogan, R.id.slogan1, R.id.slogan2)
                pad(R.id.temperature, top = l.top); pad(R.id.weather_des, top = l.desTop); pad(R.id.slogan, bottom = Fitter.SLOGAN * fit.scale)
                icon(l.main * Fitter.ICON, l.main * Fitter.ICON_GAP, 0f)
            }
            Kind.WEATHER_CLOCK -> {
                text(l.des, R.id.weather_des)
                pad(R.id.weather, top = l.desTop)
                icon(l.des * 1.05f, l.des * (Fitter.LEAD - ICON_EDGE * 1.05f), l.des * .25f)
            }
        }
    }

    /** Дві крапки 1.x — картинки: стають по центру цифр незалежно від шрифту. */
    private fun colonDots(v: RemoteViews, l: Look) {
        val side = (Fitter.COLON - Fitter.DOT) / 2 * l.main
        for ((id, y) in listOf(R.id.dot1 to type.digitCenter - (Fitter.DOT_STEP + Fitter.DOT) / 2, R.id.dot2 to Fitter.DOT_STEP - Fitter.DOT)) {
            v.setViewLayoutWidth(id, Fitter.DOT * l.main, TypedValue.COMPLEX_UNIT_DIP); v.setViewLayoutHeight(id, Fitter.DOT * l.main, TypedValue.COMPLEX_UNIT_DIP)
            v.setViewLayoutMargin(id, RemoteViews.MARGIN_TOP, y * l.main, TypedValue.COMPLEX_UNIT_DIP)
            for (edge in listOf(RemoteViews.MARGIN_LEFT, RemoteViews.MARGIN_RIGHT)) v.setViewLayoutMargin(id, edge, side, TypedValue.COMPLEX_UNIT_DIP)
        }
    }

    private fun px(dp: Float) = (dp * context.resources.displayMetrics.density).roundToInt()

    /**
     * Відступи оригіналу розраховано на його шрифт, а в системних і тематичних шрифтів інша висота рядка й ширші поля
     * перед знаками. Тому кожному рядку даємо висоту оригінального, а перші знаки ставимо на спільну ліву лінію.
     */
    private fun align(v: RemoteViews, kind: Kind, config: WidgetConfig, l: Look) {
        fun margin(id: Int, edge: Int, dp: Float) = v.setViewLayoutMargin(id, edge, dp, TypedValue.COMPLEX_UNIT_DIP)
        fun row(id: Int, size: Float, family: String) {
            val (top, bottom) = type.rowBox(family)
            margin(id, RemoteViews.MARGIN_TOP, (Fitter.ROW_TOP - top) * size); margin(id, RemoteViews.MARGIN_BOTTOM, (Fitter.ROW_BOTTOM - bottom) * size)
        }
        // Справа наліво рядки починаються з іншого краю, там лишаємо як є
        val isLtr = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_LTR
        fun start(id: Int, size: Float, lead: Float) = margin(id, RemoteViews.MARGIN_START, if (isLtr) (Fitter.LEAD - lead) * size else 0f)

        val small = if (config.style == Style.CLASSIC) Type.REGULAR else Type.LIGHT
        val clock = type.clockFamily ?: Type.LIGHT
        row(R.id.date_row, l.date, small)
        if (kind != Kind.WEATHER) {
            val id = if (outlined(kind, config)) R.id.time_row else R.id.clock_group
            row(id, l.main, clock)
            // Першою буває 0, 1 або 2. Найчастіше поле завелике саме перед «1»; решта заходить за лінію хіба на волосину
            val digits = if (outlined(kind, config)) Type.PROPORTIONAL else Type.TABULAR
            start(id, l.main, min(type.lead("1", clock, digits), min(type.lead("0", clock, digits), type.lead("2", clock, digits)) + Fitter.LEAD + .012f))
        }
        if (kind == Kind.CLOCK) row(R.id.day_row, l.day, Type.LIGHT)
        val w = data.weather
        if (kind != Kind.CLOCK) {
            row(if (kind == Kind.WEATHER) R.id.weather_des else R.id.weather, l.des, small)
            val text = w?.let { describe(it, config, data.units.temperature(it.temperature)) }?.toString()
            if (kind == Kind.WEATHER || !config.showIcon || w == null) start(R.id.weather_des, l.des, lead(text, small))
            else start(R.id.weather_des, l.des, Fitter.LEAD)
        }
        if (kind == Kind.WEATHER) {
            row(R.id.temperature, l.main, Type.LIGHT)
            start(R.id.temperature, l.main, lead(w?.let { data.units.temperature(it.temperature).toString() }, Type.LIGHT, if (config.style == Style.CLASSIC) null else Type.PROPORTIONAL))
        }
    }

    private fun lead(text: String?, family: String, digits: String? = null) = if (text.isNullOrEmpty()) Fitter.LEAD else type.lead(text.take(1), family, digits)

    // --- Кольори -------------------------------------------------------------------------------

    /** Повертає основний колір тексту. */
    private fun colors(v: RemoteViews, kind: Kind, config: WidgetConfig): Int {
        val own = config.style.ownColors
        val background = when {
            // Контур видно лише на суцільній підкладці кольору літер
            config.style == Style.OUTLINE -> R.drawable.widget_bg_outline
            config.theme.transparent -> 0
            // Жовтий і блакитний на світлому не читаються, тож спецстилі завжди на темній підкладці
            else -> if (own) R.drawable.widget_bg_dark else when (config.theme) {
                Theme.LIGHT -> R.drawable.widget_bg_light
                Theme.DARK -> R.drawable.widget_bg_dark
                Theme.DYNAMIC -> R.drawable.widget_bg_dyn
                else -> R.drawable.widget_bg_auto
            }
        }
        if (background != 0) v.setInt(R.id.widget_layout, "setBackgroundResource", background)

        val main = mainColor(config)
        // setColor(…, @ColorRes) замість готового числа: лаунчер сам бере колір під поточну тему
        // та шпалери, тож перемикання день/ніч працює без нашого процесу
        val dots = config.style == Style.CLASSIC && kind == Kind.WEATHER_CLOCK
        // Кольори часу в контурі задано в outline_time.xml
        MAIN_TEXT.getValue(kind).filter { !outlined(kind, config) || it == R.id.day_text }.forEach { if (!dots || it != R.id.clock_colon) v.setColor(it, "setTextColor", main) }
        if (dots) for (id in listOf(R.id.dot1, R.id.dot2)) v.setColor(id, "setColorFilter", main)
        v.setColor(R.id.date_text, "setTextColor", secondColor(config))
        if (kind != Kind.CLOCK) v.setColor(R.id.weather_icon, "setColorFilter", main)
        return main
    }

    private fun mainColor(config: WidgetConfig) = when {
        config.style == Style.OUTLINE -> R.color.w_outline_fill
        config.style == Style.YELLOW -> R.color.w_yellow
        else -> when (config.theme) {
            Theme.WALLPAPER, Theme.DARK -> R.color.w_white
            Theme.WALLPAPER_DARK, Theme.LIGHT -> R.color.w_black
            Theme.SYSTEM -> R.color.w_text_auto
            Theme.DYNAMIC -> R.color.w_text_dyn
        }
    }

    private fun secondColor(config: WidgetConfig) = if (config.style == Style.OUTLINE) R.color.w_outline_second else mainColor(config)

    // --- Час і дата: TextClock живе в лаунчері й не потребує ані будильників, ані служби --------

    private fun dates(v: RemoteViews, kind: Kind, config: WidgetConfig, fit: Fit, size: SizeF, tap: PendingIntent) {
        // Прев'ю живе недовго, тож досить сьогоднішньої назви: сім готових на вибір лише сповільнили б екран
        fun named(format: String) = if (isPreview && !config.simple && config.style != Style.CLASSIC && fitter.weekday.isNeeded) fitter.weekday.literal(format, MonthName.today().dayOfWeek) else format
        val marks = if (isPreview || config.style == Style.CLASSIC || config.simple) null else fitter.weekday.marks(size.width, context.resources.displayMetrics.density)
        val pattern = fitter.datePattern(kind, config.style, fit.form)
        val (one, two) = patterns.getOrPut(pattern) { MonthName.formats(launcher, pattern, locale) }
        RedDigit.clockFormat(v, R.id.date_text, named(two), null)
        fun align(view: Int, format: String, size: Float) {
            val first = named(format).trimStart('\'').take(1)
            if (isPreview && first.isNotEmpty() && first[0].isUpperCase() && named(format) != format) v.setViewLayoutMargin(view, RemoteViews.MARGIN_LEFT, (Fitter.LEAD - type.lead(first, Type.LIGHT)) * size, TypedValue.COMPLEX_UNIT_DIP)
        }
        align(R.id.date_text, two, fit.look.date)
        val hidden = kind != Kind.CLOCK && fit.form.oneRow
        val switch = !hidden && !isPreview && !config.simple && (one != pattern || two != pattern)
        val hasDay = !hidden && marks != null && Weekday.isIn(pattern)
        v.setViewVisibility(R.id.date_text, if (hidden) View.GONE else if (switch || hasDay) View.INVISIBLE else View.VISIBLE)
        v.setViewVisibility(R.id.date_months, if (switch || hasDay) View.VISIBLE else View.GONE)
        v.removeAllViews(R.id.date_months)
        if (hasDay) v.addView(R.id.date_months, week(config, marks, pattern, false, fit, tap))
        else if (switch) v.addView(R.id.date_months, months(config, fit, one, two, tap))
        if (kind != Kind.CLOCK) return
        val day = if (config.style == Style.OUTLINE) OUTLINE_DAY + R.id.day_text else intArrayOf(R.id.day_text)
        day.forEach { RedDigit.clockFormat(v, it, named("EEEE"), null) }
        if (config.style != Style.OUTLINE) align(R.id.day_text, "EEEE", fit.look.day)
        v.removeAllViews(R.id.day_names)
        val over = marks != null && !fit.form.oneRow
        v.setViewVisibility(R.id.day_names, if (over) View.VISIBLE else View.GONE)
        if (!over) return
        day.forEach { v.setViewVisibility(it, View.INVISIBLE) }
        v.addView(R.id.day_names, week(config, marks, "EEEE", true, fit, tap))
    }

    private fun weekly(config: WidgetConfig) = !config.simple && fitter.weekday.isNeeded && config.style != Style.CLASSIC && locale.let { MonthName.formats(launcher, "d MMMM", it).toList().any { f -> f != "d MMMM" } || Type.isXiaomi }

    /** Сім готових написів — по одному на кожен із найближчих днів; видно той, чия мітка збіглася з сьогоднішньою. Див. Weekday. */
    private fun week(config: WidgetConfig, marks: Pair<String, List<String>>, pattern: String, isDay: Boolean, fit: Fit, tap: PendingIntent): RemoteViews {
        val layout = if (isDay && config.style == Style.OUTLINE) R.layout.weekday_day_outline else when (surface(config)) {
            Surface.WALL -> if (isDay) R.layout.weekday_day_wall else R.layout.weekday_date_wall
            Surface.HALO -> if (isDay) R.layout.weekday_day_halo else R.layout.weekday_date_halo
            else -> if (isDay) R.layout.weekday_day_card else R.layout.weekday_date_card
        }
        val texts = if (layout == R.layout.weekday_day_outline) WEEKDAY_OUTLINE + R.id.weekday_text else intArrayOf(R.id.weekday_text)
        val o = RemoteViews(context.packageName, R.layout.weekday)
        RedDigit.clockFormat(o, R.id.weekday_now, marks.first, null)
        for (i in 0L..6L) {
            val date = MonthName.today().plusDays(i)
            val plain = MonthName.format(launcher, pattern, locale, date)
            if (plain != pattern) weekly = true
            val row = RemoteViews(context.packageName, layout)
            RedDigit.clockFormat(row, R.id.weekday_mark, marks.second[date.dayOfWeek.value - 1], null)
            for (id in texts) {
                RedDigit.clockFormat(row, id, fitter.weekday.literal(plain, date.dayOfWeek), null)
                row.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, if (isDay) fit.look.day else fit.look.date)
                if (isDay) row.setFloat(id, "setLetterSpacing", fitter.daySpacing) else row.setViewPadding(id, 0, px(fit.look.dateTop), 0, 0)
            }
            // Перша літера готового напису відома наперед, тож стає на ліву лінію точно
            val first = fitter.weekday.literal(plain, date.dayOfWeek).trimStart('\'').take(1)
            if (first.isNotEmpty() && first[0].isUpperCase()) row.setViewLayoutMargin(if (layout == R.layout.weekday_day_outline) R.id.weekday_group else R.id.weekday_text, RemoteViews.MARGIN_LEFT,
                (Fitter.LEAD - type.lead(first, Type.LIGHT)) * (if (isDay) fit.look.day else fit.look.date), TypedValue.COMPLEX_UNIT_DIP)
            row.setColor(R.id.weekday_text, "setTextColor", if (isDay) mainColor(config) else secondColor(config))
            row.setOnClickPendingIntent(R.id.weekday_text, tap)
            o.addView(R.id.weekday_names, row)
        }
        return o
    }

    /** Дата з готовими назвами місяців: [one] лаунчер показує 1–9 числа, [two] — 10–31. Див. MonthName. */
    private fun months(config: WidgetConfig, fit: Fit, one: String, two: String, tap: PendingIntent): RemoteViews {
        val classic = config.style == Style.CLASSIC
        val o = RemoteViews(context.packageName, when (surface(config)) {
            Surface.WALL -> if (classic) R.layout.date_months_classic_wall else R.layout.date_months_wall
            Surface.HALO -> if (classic) R.layout.date_months_classic_halo else R.layout.date_months_halo
            else -> if (classic) R.layout.date_months_classic_card else R.layout.date_months_card
        })
        for ((id, format) in listOf(R.id.month_one to one, R.id.month_one_size to one, R.id.month_two to two, R.id.month_two_size to two)) {
            o.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, fit.look.date)
            o.setViewPadding(id, 0, px(fit.look.dateTop), 0, 0)
            RedDigit.clockFormat(o, id, format, null)
        }
        for (id in listOf(R.id.month_one, R.id.month_two)) {
            o.setColor(id, "setTextColor", secondColor(config))
            o.setOnClickPendingIntent(id, tap)
        }
        return o
    }

    private fun hours(v: RemoteViews, config: WidgetConfig, look: Look, main: Int) {
        val classic = config.style == Style.CLASSIC
        val twelve = if (classic) "hh" else "h"
        val family = type.clockFamily
        // «Як у системі»: обидва формати в самому TextClock, тож перемикання 12/24 не чекає на нас
        RedDigit.clockFormat(v, R.id.clock_hour, if (config.hours == Hours.H24) "HH" else twelve, if (config.hours == Hours.H12) twelve else "HH", family)
        RedDigit.clockFormat(v, R.id.clock_minute, "mm", family)
        if (!classic) v.setTextViewText(R.id.clock_colon, RedDigit.styled(":", family))
        // Лаунчер накладає оновлення на вже намальований віджет, тож попередню накладку прибираємо завжди
        v.removeAllViews(R.id.hour_digits)
        val painted = config.redOne && !config.style.ownColors &&
            redDigit.apply(v, look.main, look.spacing, config.hours, classic, main)
        if (painted) v.setColor(R.id.clock_hour, "setTextColor", R.color.w_shadow_only)
    }

    private fun outlined(kind: Kind, config: WidgetConfig) = kind == Kind.CLOCK && config.style == Style.OUTLINE

    /**
     * Час у контурі: два готові рядки, 24- і 12-годинний, а показує потрібний один TextClock time_switch.
     * Кожна з п'яти накладених копій годин має сталий формат. Якби вони перемикалися кожна сама, одна могла б
     * пропустити сигнал системи — і цифри накладалися б. Розкладка — time_rows у tools/make_layouts.py.
     */
    private fun outlineTime(v: RemoteViews, config: WidgetConfig, look: Look, tap: PendingIntent) {
        RedDigit.clockFormat(v, R.id.time_switch, if (config.hours == Hours.H24) SWITCH_24 else SWITCH_12, if (config.hours == Hours.H12) SWITCH_12 else SWITCH_24, null)
        for ((box, format, unused) in listOf(Triple(R.id.time_24, "HH", Hours.H12), Triple(R.id.time_12, "h", Hours.H24))) {
            v.removeAllViews(box)
            if (config.hours == unused) continue
            val o = RemoteViews(context.packageName, R.layout.outline_time)
            for (id in OUTLINE_CLOCK) {
                o.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, look.main)
                o.setFloat(id, "setLetterSpacing", look.spacing)
            }
            o.setViewPadding(R.id.clock_group, 0, px(look.top), 0, 0)
            o.setViewLayoutMargin(R.id.colon_box, RemoteViews.MARGIN_TOP, -type.colonLift * look.main, TypedValue.COMPLEX_UNIT_DIP)
            OUTLINE_HOUR.forEach { RedDigit.clockFormat(o, it, format, type.clockFamily) }
            OUTLINE_MINUTE.forEach { RedDigit.clockFormat(o, it, "mm", type.clockFamily) }
            OUTLINE_COLON.forEach { o.setTextViewText(it, RedDigit.styled(":", type.clockFamily)) }
            o.setOnClickPendingIntent(R.id.clock_group, tap)
            v.addView(box, o)
        }
    }

    private val shadows = HashMap<Pair<Int, Surface>, Bitmap>()

    /** Розмитий силует іконки. Один на всі розміри віджета, тож у пакеті для лаунчера він теж один. */
    private fun iconShadow(icon: Int, surface: Surface) = shadows.getOrPut(icon to surface) {
        val silhouette = Bitmap.createBitmap(SHADOW_SIZE, SHADOW_SIZE, Bitmap.Config.ARGB_8888)
        // mutate: власний кеш вектора, інакше наш великий силует потрапив би в кеш самої іконки
        context.getDrawable(icon)?.mutate()?.run { setBounds(0, 0, SHADOW_SIZE, SHADOW_SIZE); draw(Canvas(silhouette)) }
        val offset = IntArray(2)
        val blurred = silhouette.extractAlpha(Paint().apply { maskFilter = BlurMaskFilter(SHADOW_SIZE * .07f, BlurMaskFilter.Blur.NORMAL) }, offset)
        Bitmap.createBitmap(SHADOW_SIZE, SHADOW_SIZE, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawBitmap(blurred, offset[0].toFloat(), offset[1] + (if (surface == Surface.WALL) SHADOW_SIZE * .03f else 0f), Paint().apply { color = context.getColor(surface.shadow) })
        }
    }

    // --- Погода --------------------------------------------------------------------------------

    private fun weather(v: RemoteViews, kind: Kind, config: WidgetConfig, fit: Fit) {
        val w = data.weather
        val slogan1 = context.getString(R.string.slogan1)
        val slogan2 = context.getString(R.string.slogan2)
        v.setViewVisibility(R.id.icon_box, if (w != null && config.showIcon) View.VISIBLE else View.GONE)
        if (w != null) v.setImageViewResource(R.id.weather_icon, w.condition.icon(w.isDay))
        val surface = surface(config)
        val shadow = if (w != null && config.showIcon && surface.shadow != 0) iconShadow(w.condition.icon(w.isDay), surface) else null
        v.setViewVisibility(R.id.icon_shadow, if (shadow != null) View.VISIBLE else View.GONE)
        if (shadow != null) v.setImageViewBitmap(R.id.icon_shadow, shadow)

        if (kind == Kind.WEATHER) {
            // Немає даних — показуємо напис замість температури, як в оригіналі
            v.setViewVisibility(R.id.weather, if (w == null) View.GONE else View.VISIBLE)
            v.setViewVisibility(R.id.slogan, if (w == null) View.VISIBLE else View.GONE)
            v.setTextViewText(R.id.slogan1, slogan1)
            v.setTextViewText(R.id.slogan2, slogan2)
            if (w == null) return
            val t = data.units.temperature(w.temperature).toString()
            v.setTextViewText(R.id.temp, if (config.redOne) redFirst(t, context.getColor(if (config.style == Style.CLASSIC) R.color.w_red_classic else R.color.w_red_one)) else t)
            v.setTextViewText(R.id.weather_des, fitText(describe(w, config, null), config, fit, iconInRow = false))
            v.setContentDescription(R.id.weather, "$t°, ${describe(w, config, null)}")
        } else {
            v.setTextViewText(R.id.weather_des, if (w == null) "$slogan1 $slogan2" else fitText(describe(w, config, data.units.temperature(w.temperature)), config, fit, iconInRow = config.showIcon))
        }
    }

    /** Опис, задовгий для рядка, трохи зменшуємо. */
    private fun fitText(text: CharSequence, config: WidgetConfig, fit: Fit, iconInRow: Boolean): CharSequence {
        val size = fit.look.des
        val family = if (config.style != Style.CLASSIC) Type.LIGHT else Type.REGULAR
        val paint = TextPaint(type.paint(family))
        val shown = if (config.style == Style.CLASSIC) text.toString().uppercase(context.resources.configuration.locales[0]) else text
        val room = fit.innerWidth - (if (iconInRow) size * 1.3f else 0f)
        val scale = room * .97f / (Layout.getDesiredWidth(shown, paint) / Type.UNIT * size)
        return SpannableString(text).apply {
            if (scale < 1) setSpan(RelativeSizeSpan(scale.coerceAtLeast(0.55f)), 0, length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        }
    }

    /** «Сонячно 18° · Київ · 14:05»: місто й час — якщо ввімкнено; час застарілих даних показуємо завжди, щоб не видавати їх за свіжі. */
    private fun describe(w: Weather, config: WidgetConfig, temperature: Int?): CharSequence {
        val text = context.getString(w.condition.text(w.isDay))
        val head = if (temperature == null) text else text + (if (config.style == Style.CLASSIC) ", " else " ") + temperature + "°"
        val tail = listOfNotNull(
            data.placeName.takeIf { config.showPlace },
            updated(w).takeIf { config.showUpdated || age(w) > OLD },
        ).joinToString("") { " · $it" }
        // Поруч із великим описом хвіст дрібніший, інакше не вміщується в рядок
        return SpannableString(head + tail).apply {
            if (temperature != null && tail.isNotEmpty()) setSpan(RelativeSizeSpan(0.65f), head.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun age(w: Weather) = data.now - w.time

    /** «14:05», а для даних старших за добу — «30.12». */
    private fun updated(w: Weather): String =
        if (age(w) < 24 * 3_600_000L) DateFormat.getTimeFormat(context).format(Date(w.time))
        else DateUtils.formatDateTime(context, w.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NUMERIC_DATE or DateUtils.FORMAT_NO_YEAR)

    // --- Натискання ----------------------------------------------------------------------------

    private fun taps(v: RemoteViews, kind: Kind, config: WidgetConfig, actions: Map<Zone, PendingIntent>) {
        for ((zone, intent) in actions) {
            val views = when (zone) {
                Zone.CLOCK -> if (outlined(kind, config)) emptyList() else listOf(R.id.clock_group)
                Zone.DATE -> if (kind == Kind.CLOCK) listOf(R.id.day_text, R.id.date_text) else listOf(R.id.date_text)
                Zone.WEATHER -> if (kind == Kind.WEATHER) listOf(R.id.weather, R.id.slogan) else listOf(R.id.weather)
                Zone.OTHER -> listOf(R.id.widget_layout)
            }
            views.forEach { v.setOnClickPendingIntent(it, intent) }
        }
    }

    companion object {
        private val CLOCK_IDS = listOf(R.id.clock_hour, R.id.clock_colon, R.id.clock_minute)
        private val OUTLINE_HOUR = intArrayOf(R.id.clock_hour, R.id.clock_hour_o1, R.id.clock_hour_o2, R.id.clock_hour_o3, R.id.clock_hour_o4)
        private val OUTLINE_MINUTE = intArrayOf(R.id.clock_minute, R.id.clock_minute_o1, R.id.clock_minute_o2, R.id.clock_minute_o3, R.id.clock_minute_o4)
        private val OUTLINE_COLON = intArrayOf(R.id.clock_colon, R.id.clock_colon_o1, R.id.clock_colon_o2, R.id.clock_colon_o3, R.id.clock_colon_o4)
        private val OUTLINE_CLOCK = OUTLINE_HOUR + OUTLINE_MINUTE + OUTLINE_COLON
        /** Формати time_switch: символ нульової ширини і риски, ширші за будь-який віджет. */
        private const val SWITCH_12 = "\u200B"
        private val SWITCH_24 = "—".repeat(40)
        private val OUTLINE_DAY = intArrayOf(R.id.day_text_o1, R.id.day_text_o2, R.id.day_text_o3, R.id.day_text_o4)
        private val WEEKDAY_OUTLINE = intArrayOf(R.id.weekday_text_o1, R.id.weekday_text_o2, R.id.weekday_text_o3, R.id.weekday_text_o4)
        private val MAIN_TEXT = mapOf(
            Kind.CLOCK to CLOCK_IDS + R.id.day_text,
            Kind.WEATHER to listOf(R.id.temp, R.id.degree, R.id.weather_des, R.id.slogan1, R.id.slogan2),
            Kind.WEATHER_CLOCK to CLOCK_IDS + R.id.weather_des,
        )

        private const val SHADOW_SIZE = 96                      // px
        private const val ICON_EDGE = 1.9f / 24                 // порожнє поле всередині іконки погоди
        private const val OLD = 6 * 3_600_000L
        private const val MAX_VARIANTS = 16                     // більше RemoteViews не приймає
        internal val GRID = listOf(110f, 180f, 260f, 340f).flatMap { w -> listOf(40f, 100f, 170f).map { SizeF(w, it) } }

        internal fun layout(kind: Kind, config: WidgetConfig): Int {
            val classic = config.style == Style.CLASSIC
            val surface = surface(config)
            return if (kind == Kind.CLOCK && config.style == Style.OUTLINE) R.layout.w_clock_outline else when (kind) {
                Kind.CLOCK -> when (surface) {
                    Surface.WALL -> R.layout.w_clock_wall
                    Surface.HALO -> R.layout.w_clock_halo
                    Surface.PLAIN -> R.layout.w_clock_plain
                    Surface.CARD -> R.layout.w_clock_card
                }
                Kind.WEATHER -> when (surface) {
                    Surface.WALL -> if (classic) R.layout.w_weather_classic_wall else R.layout.w_weather_wall
                    Surface.HALO -> if (classic) R.layout.w_weather_classic_halo else R.layout.w_weather_halo
                    Surface.PLAIN -> if (classic) R.layout.w_weather_classic_plain else R.layout.w_weather_plain
                    Surface.CARD -> if (classic) R.layout.w_weather_classic_card else R.layout.w_weather_card
                }
                Kind.WEATHER_CLOCK -> when (surface) {
                    Surface.WALL -> if (classic) R.layout.w_wclock_classic_wall else R.layout.w_wclock_wall
                    Surface.HALO -> if (classic) R.layout.w_wclock_classic_halo else R.layout.w_wclock_halo
                    Surface.PLAIN -> if (classic) R.layout.w_wclock_classic_plain else R.layout.w_wclock_plain
                    Surface.CARD -> if (classic) R.layout.w_wclock_classic_card else R.layout.w_wclock_card
                }
            }
        }

        /** Темному тексту потрібен світлий ореол: темна тінь його лише розмила б. На підкладці текст читається й так. */
        private fun surface(config: WidgetConfig) = when {
            !config.theme.transparent || config.style == Style.OUTLINE -> Surface.CARD
            !config.shadow -> Surface.PLAIN
            config.theme == Theme.WALLPAPER_DARK && !config.style.ownColors -> Surface.HALO
            else -> Surface.WALL
        }

        /** Те саме правило, що й для годин: червона перша цифра. Відтінок — як у коді оригіналу. */
        fun redFirst(s: String, color: Int): CharSequence = SpannableString(s).apply {
            val i = s.indexOfFirst { it.isDigit() }
            if (i >= 0) setSpan(ForegroundColorSpan(color), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
