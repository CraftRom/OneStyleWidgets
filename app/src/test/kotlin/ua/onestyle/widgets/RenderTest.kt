package ua.onestyle.widgets

import android.graphics.Bitmap
import android.graphics.Color
import android.provider.Settings
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.onestyle.widgets.data.Hours
import ua.onestyle.widgets.data.Kind
import ua.onestyle.widgets.data.Style
import ua.onestyle.widgets.data.Theme
import ua.onestyle.widgets.data.WidgetConfig
import ua.onestyle.widgets.weather.Units
import ua.onestyle.widgets.widget.WeatherView
import ua.onestyle.widgets.widget.WidgetRenderer
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31, 34, 36], qualifiers = EN)
class RenderTest {
    private lateinit var host: Host

    @Before fun setUp() { setTime(LocalDateTime.of(2026, 12, 30, 15, 42)); host = Host() }

    private fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
    private fun Bitmap.has(test: (r: Int, g: Int, b: Int) -> Boolean) =
        pixels().any { Color.alpha(it) > 200 && test(Color.red(it), Color.green(it), Color.blue(it)) }

    /** Кожен стиль × тема × розмір малюється, а червона цифра є саме там, де ввімкнена. */
    @Test fun everyVariantDraws() {
        for (kind in Kind.entries) for (style in kind.styles) for (theme in Theme.entries) for (red in listOf(true, false)) {
            val c = WidgetConfig(style = style, theme = theme, redOne = red)
            for (size in listOf(SizeF(110f, 40f), SizeF(180f, 110f), SizeF(380f, 200f))) {
                val b = host.draw(WidgetRenderer(app, view()).render(kind, 1, c, size), (size.width * DENSITY).toInt(), (size.height * DENSITY).toInt())
                val name = "$kind $style $size $theme red=$red"
                assertTrue("порожньо: $name", b.pixels().any { Color.alpha(it) > 200 })
                assertEquals("червона цифра: $name", red && !style.ownColors, b.has { r, g, bl -> r > 150 && g < 60 && bl < 90 })
            }
        }
    }

    /** Уся доба у трьох форматах: червона рівно одна цифра — перша, а після «0» друга, — і час читається правильно. */
    @Test fun redOneFollowsTheHour() {
        // Тестовий годинник не йде назад, тому для кожного формату беремо пізніший день
        for ((day, format) in listOf(Triple(Style.V3, Hours.H24, "HH"), Triple(Style.V3, Hours.H12, "h"), Triple(Style.CLASSIC, Hours.SYSTEM, "hh")).withIndex()) {
            val (style, hours, pattern) = format
            android.provider.Settings.System.putString(app.contentResolver, "time_12_24", if (hours == Hours.SYSTEM) "12" else "24")
            for (hour in 0..23) {
                setTimeOnly(LocalDateTime.of(2027, 1, day + 1, hour, 59))
                val c = WidgetConfig(style = style, hours = hours)
                val plain = host.draw(WidgetRenderer(app, view()).render(Kind.WEATHER_CLOCK, 1, c.copy(redOne = false), SizeF(343f, 266f)), 900, 700)
                val b = host.draw(WidgetRenderer(app, view()).render(Kind.WEATHER_CLOCK, 1, c, SizeF(343f, 266f)), 900, 700)
                val text = java.time.LocalTime.of(hour, 0).format(java.time.format.DateTimeFormatter.ofPattern(pattern, java.util.Locale.ROOT))
                val hourView = host.activity.findViewById<View>(R.id.clock_hour)
                val left = generateSequence(hourView) { it.parent as? View }.takeWhile { it.id != R.id.widget_layout }.sumOf { it.left }
                val first = if (text.length == 1) hourView.width else hourView.split()
                val red = text.indices.filter { i ->
                    val digit = if (i == 0) first else hourView.width - first
                    val p = IntArray(digit * b.height).also { b.getPixels(it, 0, digit, left + i * first, 0, digit, b.height) }
                    p.count { Color.alpha(it) > 200 && Color.red(it) > 150 && Color.green(it) < 60 && Color.blue(it) < 90 } > 20
                }
                assertEquals("$pattern $hour:59 → $text", listOf(if (text.length == 2 && text[0] == '0') 1 else 0), red)
                // Форма й місце цифр ті самі, що без фарбування: різниця лише в кольорі
                // (один піксель убік допускаємо: система заокруглює положення кожного напису окремо)
                val p = plain.pixels()
                val moved = b.pixels().withIndex().count { (i, x) -> (-1..1).all { d -> kotlin.math.abs(Color.alpha(x) - Color.alpha(p[(i + d).coerceIn(p.indices)])) > 90 } }
                assertTrue("$pattern $hour: зсунуто $moved пікселів", moved < 60)
            }
        }
    }

    /**
     * Лаунчер з іншою щільністю екрана (HyperOS) та інші шрифти: цифри годин мають той самий кегль, що й
     * хвилини, і не обрізані. Зразок — той самий віджет без фарбування, його малює сам TextClock.
     */
    @Test fun otherDensityAndFonts() {
        val bad = mutableListOf<String>()
        for ((day, hour) in listOf(0, 4, 9, 10, 15, 20, 23).withIndex()) {
            setTimeOnly(LocalDateTime.of(2027, 2, day + 1, hour, 8))
            for (density in listOf(.8f, .94f, 1f, 1.1f)) for (family in listOf(null, "serif", "monospace", "sans-serif-black", "sans-serif-condensed")) for (hours in listOf(Hours.H24, Hours.H12)) {
                host.density = density
                fun draw(red: Boolean) = host.draw(WidgetRenderer(app, view(), family?.let(::listOf)).render(Kind.WEATHER_CLOCK, 1, WidgetConfig(redOne = red, hours = hours), SizeF(343f, 200f)), 1000, 640)
                val p = draw(false).pixels(); val b = draw(true)
                if (hour == 10 && hours == Hours.H24) b.save("font/$family-$density")
                if (!b.has { r, g, bl -> r > 150 && g < 60 && bl < 90 }) bad += "$family: немає червоної"
                val moved = b.pixels().withIndex().count { (i, x) -> (-1..1).all { d -> kotlin.math.abs(Color.alpha(x) - Color.alpha(p[(i + d).coerceIn(p.indices)])) > 90 } }
                if (moved >= 60) bad += "$hour год, $hours, $family, щільність $density: зсунуто $moved"
            }
        }
        host.density = 1f
        assertTrue(bad.size.toString() + "\n" + bad.distinct().take(12).joinToString("\n"), bad.isEmpty())
    }

    /** Уся доба на HyperOS, де TextClock губить розмітку: рівно те саме, що малює звичайний TextClock. */
    @Test fun hyperOsClock() {
        host.hyperOs = true
        val bad = mutableListOf<String>()
        for (hour in 0..23) {
            setTimeOnly(LocalDateTime.of(2027, 4, 1, hour, 5))
            for (density in listOf(.94f, 1f)) for (hours in listOf(Hours.H24, Hours.H12)) {
                host.density = density
                fun draw(red: Boolean) = host.draw(WidgetRenderer(app, view()).render(Kind.CLOCK, 1, WidgetConfig(redOne = red, hours = hours), SizeF(343f, 200f)), 1000, 640)
                val p = draw(false).pixels(); val b = draw(true)
                if (hours == Hours.H24) b.save("hyper/$hour-$density")
                val moved = b.pixels().withIndex().count { (i, x) -> (-1..1).all { d -> kotlin.math.abs(Color.alpha(x) - Color.alpha(p[(i + d).coerceIn(p.indices)])) > 90 } }
                // На місці червоної цифри не сміє бути навіть цятки білого, і навпаки
                val view = host.activity.findViewById<View>(R.id.clock_hour)
                val left = generateSequence(view) { it.parent as? View }.takeWhile { it.id != R.id.widget_layout }.sumOf { it.left }
                val top = generateSequence(view) { it.parent as? View }.takeWhile { it.id != R.id.widget_layout }.sumOf { it.top }
                val padded = hours == Hours.H24 && hour < 10
                val one = hours == Hours.H12 && view.width < view.height * .6f
                val white = (0 until b.height).sumOf { y -> (0 until view.width).count { x ->
                    val c = b.getPixel(left + x, y); val inRed = one || (x < view.split()) != padded
                    y in top until top + view.height && Color.alpha(c) > 200 && (Color.green(c) > 200) == inRed
                } }
                if (white > 0) bad += "$hour год, $hours, $density: чужий колір $white"
                if (moved >= 60 || !b.has { r, g, bl -> r > 150 && g < 60 && bl < 90 }) bad += "$hour год, $hours, $density: $moved"
            }
        }
        assertTrue(bad.size.toString() + "\n" + bad.take(12).joinToString("\n"), bad.isEmpty())
    }

    /** Усі дванадцять місяців у родовому відмінку там, де лаунчер сам їх не відмінює (Xiaomi). */
    @Test @Config(qualifiers = UK) fun everyMonth() {
        host.hyperOs = true
        org.robolectric.shadows.ShadowBuild.setManufacturer("Xiaomi")
        val names = "січня лютого березня квітня травня червня липня серпня вересня жовтня листопада грудня".split(" ")
        for ((i, name) in names.withIndex()) {
            setTimeOnly(LocalDateTime.of(2028, i + 1, 21, 12, 5))
            fun text(kind: Kind) = shownDate(kind)
            assertEquals("21 $name", text(Kind.CLOCK))
            for (kind in listOf(Kind.WEATHER_CLOCK, Kind.WEATHER)) assertTrue(text(kind), text(kind).endsWith(", 21 $name"))
        }
        host.draw(WidgetRenderer(app, view()).render(Kind.CLOCK, 1, WidgetConfig(), SizeF(343f, 200f)), 1000, 640).save("hyper/uk")
    }

    /** Де в годинах закінчується перша цифра: «1» вужча за інші. */
    private fun View.split() = (this as android.widget.TextView).let { it.layout.getPrimaryHorizontal(1).toInt() }

    private fun shownDate(kind: Kind) = host.run {
        val v = inflate(WidgetRenderer(app, view()).render(kind, 1, WidgetConfig(), BIG), 1000, 700); redraw(v, 1000, 700); v.date()
    }

    /** Пропускає час: годинники в лаунчері цокають самі, застосунок не бере участі. */
    private fun tick(minutes: Long) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(minutes)) }

    /**
     * Один раз намальований віджет живе в лаунчері добу. Щохвилини години, хвилини й дата правильні, а на межах
     * годин картинка така сама, як у щойно намальованого без фарбування: червона цифра перестрибує сама.
     */
    @Test fun runsByItselfAllDay() {
        val bad = mutableListOf<String>()
        for ((n, c) in listOf(WidgetConfig(hours = Hours.SYSTEM), WidgetConfig(hours = Hours.H12), WidgetConfig(style = Style.CLASSIC, hours = Hours.H12)).withIndex()) for (hyper in listOf(false, true)) {
            host.hyperOs = hyper; host.density = if (hyper) .94f else 1f
            var time = LocalDateTime.of(2027, 5, 3 + n * 4 + (if (hyper) 2 else 0), 23, 58); setTimeOnly(time)
            fun draw(red: Boolean) = WidgetRenderer(app, view()).render(Kind.WEATHER_CLOCK, 1, c.copy(redOne = red), SizeF(343f, 200f))
            val widget = host.inflate(draw(true), 1000, 640); val plain = host.inflate(draw(false), 1000, 640)
            (plain.parent as android.view.ViewGroup).run { (widget.parent as? android.view.ViewGroup)?.removeView(widget); host.activity.addContentView(widget, android.view.ViewGroup.LayoutParams(1000, 640)) }
            val format = when { c.style == Style.CLASSIC -> "hh"; c.hours == Hours.H12 -> "h"; else -> "HH" }
            repeat(24 * 60 + 3) {
                fun text(id: Int) = widget.findViewById<android.widget.TextView>(id).text.toString()
                val hm = java.time.format.DateTimeFormatter.ofPattern("$format:mm", java.util.Locale.ROOT).format(time)
                if (text(R.id.clock_hour) + ":" + text(R.id.clock_minute) != hm) bad += "$time: ${text(R.id.clock_hour)}:${text(R.id.clock_minute)}"
                if (time.minute == 59 || time.minute == 0) {
                    val b = host.redraw(widget, 1000, 640); val p = host.redraw(plain, 1000, 640).pixels()
                    val moved = b.pixels().withIndex().count { (i, x) -> (-1..1).all { d -> kotlin.math.abs(Color.alpha(x) - Color.alpha(p[(i + d).coerceIn(p.indices)])) > 90 } }
                    if (moved >= 60 || !b.has { r, g, bl -> r > 150 && g < 60 && bl < 90 }) bad += "$time $format hyper=$hyper: $moved"
                    if (!widget.date().endsWith(" ${time.dayOfMonth}")) bad += "$time: ${widget.date()}"
                }
                tick(1); time = time.plusMinutes(1)
            }
        }
        host.density = 1f
        assertTrue(bad.size.toString() + "\n" + bad.take(12).joinToString("\n"), bad.isEmpty())
    }

    /** Перемикання 12/24 у системі та зміна часового поясу діють одразу, без застосунку. */
    @Test fun systemSettings() {
        for (hour in listOf(9, 15, 22)) {
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
            setTimeOnly(LocalDateTime.of(2027, 6, hour, hour, 7))
            fun draw(red: Boolean) = host.draw(WidgetRenderer(app, view()).render(Kind.CLOCK, 1, WidgetConfig(redOne = red), SizeF(343f, 200f)), 1000, 640)
            draw(true); val widget = (host.activity.findViewById<View>(android.R.id.content) as android.view.ViewGroup).let { (it.getChildAt(0) as android.view.ViewGroup).getChildAt(0) }
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
            app.contentResolver.notifyChange(Settings.System.getUriFor(Settings.System.TIME_12_24), null); idle()
            widget.clocks().forEach { it.refreshTime() }
            val b = host.redraw(widget, 1000, 640); b.save("system/12h-$hour")
            assertEquals("${(hour + 11) % 12 + 1}", widget.findViewById<android.widget.TextClock>(R.id.clock_hour).text.toString())
            val p = draw(false).pixels()
            val moved = b.pixels().withIndex().count { (i, x) -> (-1..1).all { d -> kotlin.math.abs(Color.alpha(x) - Color.alpha(p[(i + d).coerceIn(p.indices)])) > 90 } }
            assertTrue("$hour год: $moved", moved < 60 && b.has { r, g, bl -> r > 150 && g < 60 && bl < 90 })
        }
    }
    /**
     * Лаунчер HyperOS по-своєму рахує міжлітерний інтервал на краях рядка, і текст стоїть на пів інтервалу
     * лівіше або правіше, ніж у нашому процесі. У 1.4.0 через це кольорові цифри годин виїжджали з віконець і зникали.
     */
    @Test fun otherLetterSpacingEdges() {
        fun shift(v: View, side: Int) { if (v is android.view.ViewGroup) (0 until v.childCount).forEach { shift(v.getChildAt(it), side) } else if (v is android.widget.TextView) v.translationX = side * v.letterSpacing / 2 * v.textSize }
        for (kind in listOf(Kind.CLOCK, Kind.WEATHER_CLOCK)) for (style in listOf(Style.V3, Style.CLASSIC).filter { it in kind.styles }) for (hour in listOf(0, 9, 11, 15, 20)) for (side in listOf(-1, 1)) {
            setTime(LocalDateTime.of(2026, 12, 30, hour, 42))
            fun draw(red: Boolean): Bitmap { val v = host.inflate(WidgetRenderer(app, view()).render(kind, 1, WidgetConfig(style, redOne = red), SizeF(343f, 200f)), 1000, 640); shift(v, side); return host.redraw(v, 1000, 640) }
            val b = draw(true); val p = draw(false).pixels()
            val lost = b.pixels().withIndex().count { (i, x) -> (-3..3).all { d -> kotlin.math.abs(Color.alpha(x) - Color.alpha(p[(i + d).coerceIn(p.indices)])) > 90 } }
            assertTrue("$kind $style $hour год, $side: зникло $lost пікселів", lost < 60 && b.has { r, g, bl -> r > 150 && g < 60 && bl < 90 })
        }
    }

    /**
     * Перемикання 12/24 кожен TextClock слухає окремо, і на перевантаженому телефоні один може його пропустити.
     * Хай який годинник відстане, контур показує або весь новий час, або весь старий — не два поверх одного.
     */
    @Test fun missedFormatSwitch() {
        for ((hour, hours) in listOf(20 to Hours.SYSTEM, 0 to Hours.SYSTEM, 9 to Hours.SYSTEM, 20 to Hours.H12, 20 to Hours.H24)) {
            setTime(LocalDateTime.of(2026, 12, 30, hour, 42))
            val c = WidgetConfig(Style.OUTLINE, hours = hours)
            fun set(value: String) { android.provider.Settings.System.putString(app.contentResolver, android.provider.Settings.System.TIME_12_24, value) }
            fun picture(c: WidgetConfig) = host.draw(WidgetRenderer(app, view()).render(Kind.CLOCK, 1, c, SizeF(343f, 200f)), 900, 525).pixels()
            val twelve = picture(c.copy(hours = Hours.H12)); val full = picture(c.copy(hours = Hours.H24))
            assertTrue(!twelve.contentEquals(full))
            for (now in listOf("24", "12")) {
                set(now)
                val right = if (hours == Hours.H24 || hours == Hours.SYSTEM && now == "24") full else twelve
                val v = host.inflate(WidgetRenderer(app, view()).render(Kind.CLOCK, 1, c, SizeF(343f, 200f)), 900, 525)
                assertTrue("$hour $hours $now", host.redraw(v, 900, 525).pixels().contentEquals(right))
                v.clocks().forEachIndexed { i, clock ->
                    val text = clock.text
                    clock.text = android.text.format.DateFormat.format(if (now == "24") clock.format12Hour else clock.format24Hour, org.robolectric.shadows.ShadowSystem.currentTimeMillis())
                    val seen = host.redraw(v, 900, 525).pixels()
                    assertTrue("$hour $hours $now: відстав годинник $i «${clock.text}»", seen.contentEquals(twelve) || seen.contentEquals(full))
                    clock.text = text
                }
            }
        }
    }

    private fun View.clocks(): List<android.widget.TextClock> = if (this is android.view.ViewGroup) (0 until childCount).flatMap { getChildAt(it).clocks() } else listOfNotNull(this as? android.widget.TextClock)

    /** Опівночі 31 грудня без участі застосунку: «31 грудня» → «1 січня»; так само в усіх місяцях, з 9-го на 10-те теж. */
    @Test @Config(qualifiers = UK) fun monthTurnsByItself() {
        org.robolectric.shadows.ShadowBuild.setManufacturer("Xiaomi")
        val names = "січня лютого березня квітня травня червня липня серпня вересня жовтня листопада грудня".split(" ")
        var year = 2026                                              // тестовий годинник не йде назад
        for (hyper in listOf(.94f, 1f)) for (month in 1..12) for (day in listOf(9, 31)) {
            host.hyperOs = true; host.density = hyper
            for ((kind, w) in listOf(Kind.CLOCK to 1000, Kind.WEATHER_CLOCK to 1000, Kind.WEATHER to 2300)) {
                if (kind != Kind.CLOCK && month !in listOf(2, 12)) continue
                val from = java.time.LocalDate.of(++year, month, 1).run { withDayOfMonth(minOf(day, lengthOfMonth())) }; val to = from.plusDays(1)
                setTimeOnly(from.atTime(23, 59, 30))
                val v = host.inflate(WidgetRenderer(app, view()).render(kind, 1, WidgetConfig(), SizeF(w / DENSITY, 200f)), w, 640)
                val a = host.redraw(v, w, 640)
                assertTrue("$from $kind: ${v.date()}", v.date().endsWith("${from.dayOfMonth} ${names[from.monthValue - 1]}") && " + " !in v.date())
                tick(1)
                val b = host.redraw(v, w, 640)
                assertTrue("$to $kind: ${v.date()}", v.date().endsWith("${to.dayOfMonth} ${names[to.monthValue - 1]}") && " + " !in v.date())
                if (month == 12 && day == 31 && hyper < 1) { a.save("month/$kind-31"); b.save("month/$kind-1") }
            }
        }
        host.density = 1f
    }

    /** День тижня з великої літери в усіх мовах; опівночі назву міняє сам лаунчер, хай який у нього шрифт і щільність. */
    @Test @Config(sdk = [36]) fun weekdayCapital() {
        var day = java.time.LocalDate.of(2027, 1, 1)                 // тестовий годинник не йде назад
        for (tag in "uk-UA ru-RU be-BY bg-BG pl-PL cs-CZ sk-SK hr-HR sr-RS fr-FR es-ES pt-BR it-IT ca-ES ro-RO hu-HU lt-LT lv-LV et-EE fi-FI sv-SE da-DK nb-NO nl-NL kk-KZ sl-SI el-GR en-US de-DE tr-TR".split(" ")) {
            val locale = java.util.Locale.forLanguageTag(tag)
            org.robolectric.RuntimeEnvironment.setQualifiers("+" + tag.replace("-", "-r")); java.util.Locale.setDefault(locale)
            val host = Host(); host.hyperOs = tag.startsWith("u") || tag.startsWith("f"); host.density = if (host.hyperOs) .94f else 1f
            // У фінській назва в даті коротша, ніж сама по собі: «Lauantai» і «Lauantaina»
            val names = android.icu.text.DateFormatSymbols.getInstance(locale).run { listOf(0, 1).map { getWeekdays(it, 1) } }
            for ((kind, style) in listOf(Kind.CLOCK to Style.V3, Kind.CLOCK to Style.OUTLINE, Kind.WEATHER to Style.V2, Kind.WEATHER_CLOCK to Style.V3)) {
                setTimeOnly(day.atTime(23, 59, 30))
                val v = host.inflate(WidgetRenderer(app, view()).render(kind, 1, WidgetConfig(style), SizeF(343f, 200f)), 900, 525)
                for (i in 0..7) {
                    host.redraw(v, 900, 525)
                    val right = names.map { n -> n[day.dayOfWeek.value % 7 + 1].replaceFirstChar { it.titlecase(locale) } }
                    val seen = v.seen(900).filter { t -> names.any { n -> n.any { it.isNotEmpty() && it.lowercase(locale) in t.lowercase(locale) } } }
                    assertTrue("$tag $kind $style $day: $seen, має бути $right", seen.size == (if (style == Style.OUTLINE) 5 else 1) && seen.all { t -> right.any { it in t } })
                    if (kind != Kind.CLOCK) assertTrue("$tag $day: $seen", seen.single().contains(Regex("\\b${day.dayOfMonth}\\b")))
                    day = day.plusDays(1); setTimeOnly(day.atTime(23, 59, 30)); v.clocks().forEach { it.format24Hour = it.format24Hour }
                }
            }
        }
    }

    /** Для застосунку в налаштуваннях Android вибрано іншу мову: день і дата на віджеті — мовою телефона, як їх пише лаунчер. */
    @Test @Config(sdk = [34]) fun appLanguageDiffers() {
        val real = ua.onestyle.widgets.widget.phoneLanguages
        for ((phone, own) in listOf("uk-UA" to "en-US", "en-US" to "uk-UA")) {
            // Процес лаунчера: його мова — мова телефона. Наш контекст — мовою застосунку
            org.robolectric.RuntimeEnvironment.setQualifiers("+" + phone.replace("-", "-r")); java.util.Locale.setDefault(java.util.Locale.forLanguageTag(phone))
            ua.onestyle.widgets.widget.phoneLanguages = { android.os.LocaleList.forLanguageTags(phone) }
            val ours = app.createConfigurationContext(android.content.res.Configuration(app.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(own)) })
            for (kind in Kind.entries) {
                val v = Host().run { inflate(WidgetRenderer(ours, view()).render(kind, 1, WidgetConfig(), SizeF(343f, 200f)), 900, 525).also { redraw(it, 900, 525) } }
                val right = if (phone == "uk-UA") "Середа" else "Wednesday"
                assertTrue("$phone/$own $kind: ${v.seen()}", v.seen().any { right in it })
            }
        }
        ua.onestyle.widgets.widget.phoneLanguages = real
    }

    /** Сім назв у кожному з 16 розмірів не повинні впертися в ліміт Binder (1 МБ на весь процес). */
    @Test @Config(sdk = [36], qualifiers = UK) fun weekdayPackageSize() {
        for (kind in Kind.entries) for (style in kind.styles) {
            val p = android.os.Parcel.obtain()
            WidgetRenderer(app, view()).render(kind, 1, WidgetConfig(style, showIcon = true), listOf(SizeF(343f, 200f), SizeF(700f, 300f), SizeF(200f, 340f), SizeF(410f, 260f))).writeToParcel(p, 0)
            println("пакет $kind $style: ${p.dataSize()} байтів")
            assertTrue("$kind $style ${p.dataSize()}", p.dataSize() < 300_000); p.recycle()
        }
    }

    /** Лаунчер накладає нові RemoteViews на вже намальований віджет: від попередніх налаштувань не повинно лишитися нічого. */
    @Test @Config(sdk = [36], qualifiers = UK) fun settingsReplaceEachOther() {
        for (kind in Kind.entries) {
            val configs = kind.styles.flatMap { s -> listOf(WidgetConfig(s), WidgetConfig(s, redOne = false), WidgetConfig(s, simple = true), WidgetConfig(s, hours = Hours.H12, showIcon = true), WidgetConfig(s, theme = Theme.DARK), WidgetConfig(s, theme = Theme.LIGHT, simple = true)) }
            fun render(c: WidgetConfig, size: SizeF) = WidgetRenderer(app, view()).render(kind, 1, c, size)
            val big = SizeF(343f, 200f); val low = SizeF(343f, 60f)
            for ((from, to) in configs.flatMap { a -> configs.map { a to it } }.filter { (a, b) -> a != b && render(a, big).layoutId == render(b, big).layoutId }) for ((s1, s2) in listOf(big to big, low to big, big to low)) {
                val fresh = host.draw(render(to, s2), 900, 525).pixels()
                val v = host.inflate(render(from, s1), 900, 525); host.redraw(v, 900, 525)
                render(to, s2).reapply(host.activity, v); idle()
                assertTrue("$kind: $from → $to, $s1 → $s2", host.redraw(v, 900, 525).pixels().contentEquals(fresh))
            }
        }
    }

    /** Тінь: лише в прозорих темах, темна під світлим текстом і світла під темним; іконка має свою. Вимкнули — немає ніде. */
    @Test @Config(sdk = [31, 36], qualifiers = UK) fun shadows() {
        fun View.texts(): List<android.widget.TextView> = if (this is android.view.ViewGroup) (0 until childCount).flatMap { getChildAt(it).texts() } else listOfNotNull(this as? android.widget.TextView)
        for (kind in Kind.entries) for (style in kind.styles) for (theme in Theme.entries) for (on in listOf(true, false)) {
            val root = host.inflate(WidgetRenderer(app, view()).render(kind, 1, WidgetConfig(style, theme, shadow = on, showIcon = true), SizeF(343f, 200f)), 900, 525)
            val name = "$kind $style $theme $on"; val wanted = on && theme.transparent && style != Style.OUTLINE
            val colors = root.texts().filter { it.shadowRadius > 0 }.map { it.shadowColor }.distinct()
            assertEquals(name, wanted, colors.isNotEmpty())
            if (wanted) assertEquals(name, theme == Theme.WALLPAPER_DARK && !style.ownColors, Color.red(colors.single()) > 128)
            if (kind != Kind.CLOCK) assertEquals(name, wanted, root.findViewById<View>(R.id.icon_shadow).isShown)
        }
        val p = android.os.Parcel.obtain()
        WidgetRenderer(app, view()).render(Kind.WEATHER_CLOCK, 1, WidgetConfig(showIcon = true)).writeToParcel(p, 0)
        assertTrue("${p.dataSize()}", p.dataSize() < 300_000)
        for (t in listOf(Theme.WALLPAPER, Theme.WALLPAPER_DARK)) for (on in listOf(true, false)) shot("shadow_${t}_$on", Kind.WEATHER_CLOCK, WidgetConfig(theme = t, shadow = on, showIcon = true))
    }

    /** Режим сумісності: жодної вкладеної розкладки й жодного набору розмірів — лише прості написи, і всі видимі. */
    @Test @Config(sdk = [31, 36], qualifiers = UK) fun simpleMode() {
        org.robolectric.shadows.ShadowBuild.setManufacturer("Xiaomi")
        val sizes = listOf(SizeF(343f, 200f), SizeF(700f, 160f))
        for (kind in Kind.entries) for (style in kind.styles) {
            val v = WidgetRenderer(app, view()).render(kind, 1, WidgetConfig(style, simple = true), sizes)
            val picked = RemoteViews::class.java.getDeclaredMethod("getRemoteViewsToApply", android.content.Context::class.java, SizeF::class.java).apply { isAccessible = true }.invoke(v, app, SizeF(110f, 40f))
            assertTrue("$kind $style: набір розмірів", picked === v)
            val root = host.inflate(v, 900, 525); host.redraw(root, 900, 525)
            for (id in listOf(R.id.hour_digits, R.id.date_months, R.id.day_names)) assertEquals("$kind $style", 0, root.findViewById<android.view.ViewGroup>(id)?.childCount ?: 0)
            val seen = root.seen().map { it.lowercase() }
            if (kind != Kind.WEATHER) assertTrue("$kind $style $seen", seen.containsAll(listOf("15", "42")))
            assertTrue("$kind $style $seen", seen.any { "середа" in it || "ср" in it } && seen.any { "30" in it })
        }
    }

    /** Зміна місяця на HyperOS разом із назвами днів: «Четвер, 31 грудня» → «Пʼятниця, 1 січня» без нашого процесу. */
    @Test @Config(qualifiers = UK) fun weekdayAndMonthOnHyperOs() {
        org.robolectric.shadows.ShadowBuild.setManufacturer("Xiaomi"); host.hyperOs = true; host.density = .94f
        setTimeOnly(LocalDateTime.of(2027, 12, 28, 12, 0))
        val v = host.inflate(WidgetRenderer(app, view()).render(Kind.WEATHER_CLOCK, 1, WidgetConfig(), SizeF(343f, 200f)), 1000, 640)
        val seen = (28..34).map { d -> setTimeOnly(java.time.LocalDate.of(2027, 12, 1).plusDays(d - 1L).atTime(12, 0)); host.redraw(v, 1000, 640); v.seen(1000).first { "," in it } }
        assertEquals(listOf("Вівторок, 28 грудня", "Середа, 29 грудня", "Четвер, 30 грудня", "Пʼятниця, 31 грудня", "Субота, 1 січня", "Неділя, 2 січня", "Понеділок, 3 січня"), seen)
    }

    /** HyperOS показує «31 грудень»: тоді місяць вписуємо самі; на звичайному Android формат не чіпаємо. */
    @Test @Config(qualifiers = UK) fun monthCase() {
        val real = ua.onestyle.widgets.widget.MonthName.shown
        fun format(kind: Kind) = host.inflate(WidgetRenderer(app, view()).render(kind, 1, WidgetConfig(), BIG)).findViewById<android.widget.TextClock>(R.id.date_text).format24Hour
        try {
            assertEquals("Середа, 30 грудня", shownDate(Kind.WEATHER_CLOCK)); assertTrue("MMMM" in format(Kind.WEATHER_CLOCK))
            ua.onestyle.widgets.widget.MonthName.shown = { _, p -> android.text.format.DateFormat.format(p.replace('M', 'L'), ua.onestyle.widgets.widget.MonthName.now()).toString() }
            assertEquals("Середа, 30 грудня", shownDate(Kind.WEATHER_CLOCK)); assertEquals("30 грудня", shownDate(Kind.CLOCK))
            assertTrue("MMMM" !in format(Kind.WEATHER_CLOCK))
            // На Xiaomi застосунок бачить правильний місяць, а лаунчер ні: вписуємо завжди
            ua.onestyle.widgets.widget.MonthName.shown = real; host.hyperOs = true
            org.robolectric.shadows.ShadowBuild.setManufacturer("Xiaomi")
            assertEquals("Середа, 30 грудня", shownDate(Kind.WEATHER_CLOCK)); assertEquals("30 грудня", shownDate(Kind.CLOCK))
            assertTrue("'" !in format(Kind.CLOCK))
        } finally { ua.onestyle.widgets.widget.MonthName.shown = real }
    }

    /** «Як в оригіналі»: кеглі 3.0.25 у віджеті 4×2, більший віджет їх не роздуває, а двокрапка стоїть по центру цифр. */
    @Test fun originalSizes() {
        fun size(kind: Kind, id: Int, c: WidgetConfig, s: SizeF) = host.inflate(WidgetRenderer(app, view()).render(kind, 1, c, s)).findViewById<android.widget.TextView>(id).textSize
        for (s in listOf(SizeF(380f, 220f), SizeF(400f, 420f))) {        // кегль часу округлено вниз до цілих пікселів на цифру
            assertEquals(137f, size(Kind.CLOCK, R.id.clock_hour, WidgetConfig(), s), 1f); assertEquals(138f, size(Kind.CLOCK, R.id.day_text, WidgetConfig(), s), 1f)
            assertEquals(48f, size(Kind.CLOCK, R.id.date_text, WidgetConfig(), s), 1f); assertEquals(230f, size(Kind.WEATHER, R.id.temp, WidgetConfig(), s), 1f)
            assertEquals(165 * 1.05f - 1, size(Kind.WEATHER_CLOCK, R.id.clock_hour, WidgetConfig(), s), 1f)
        }
        val fill = WidgetConfig(scale = ua.onestyle.widgets.data.Scale.FILL)
        assertTrue(size(Kind.CLOCK, R.id.clock_hour, fill, SizeF(400f, 300f)) > 150f)
        val b = host.draw(WidgetRenderer(app, view()).render(Kind.CLOCK, 1, WidgetConfig(redOne = false), SizeF(380f, 220f)), 998, 578)
        fun rows(id: Int): IntRange {
            val v = host.activity.findViewById<View>(id); val up = generateSequence(v) { it.parent as? View }.takeWhile { it.id != R.id.widget_layout }.toList()
            val x = up.sumOf { it.left }; val y = up.sumOf { it.top }
            val on = (y until y + v.height).filter { r -> (x until x + v.width).any { Color.alpha(b.getPixel(it, r)) > 200 } }
            return on.first()..on.last()
        }
        val digits = rows(R.id.clock_minute); val colon = rows(R.id.clock_colon)
        assertEquals((digits.first + digits.last) / 2f, (colon.first + colon.last) / 2f, 3f)
    }

    /** Кирилиця без щільного інтервалу (в оригіналі вона системним шрифтом), латиниця — з ним. */
    @Test fun daySpacing() = assertEquals(-.03f, host.inflate(WidgetRenderer(app, view()).render(Kind.CLOCK, 1, WidgetConfig(), BIG)).findViewById<android.widget.TextView>(R.id.day_text).letterSpacing)
    @Test @Config(qualifiers = UK) fun daySpacingCyrillic() = assertEquals(0f, host.inflate(WidgetRenderer(app, view()).render(Kind.CLOCK, 1, WidgetConfig(), BIG)).findViewById<android.widget.TextView>(R.id.day_text).letterSpacing)

    /** Лаунчер бере точний розмір, а без нього — найбільший із сітки, що вміщується. */
    @Test fun resizing() {
        fun main(w: Float, h: Float, exact: List<SizeF>): Float {
            val v = WidgetRenderer(app, view()).render(Kind.CLOCK, 1, WidgetConfig(scale = ua.onestyle.widgets.data.Scale.FILL), exact)
            val picked = RemoteViews::class.java.getDeclaredMethod("getRemoteViewsToApply", android.content.Context::class.java, SizeF::class.java)
                .apply { isAccessible = true }.invoke(v, app, SizeF(w, h)) as RemoteViews
            return host.inflate(picked, (w * DENSITY).toInt(), (h * DENSITY).toInt()).findViewById<android.widget.TextView>(R.id.clock_hour).textSize / DENSITY
        }
        val steps = listOf(110f to 50f, 180f to 110f, 250f to 150f, 320f to 200f, 400f to 260f)
        for (known in listOf(true, false)) {
            val sizes = steps.map { (w, h) -> main(w, h, if (known) listOf(SizeF(w, h)) else emptyList()) }
            println("кегль часу, розмір ${if (known) "відомий" else "невідомий"}: $sizes")
            assertTrue("$sizes", sizes.zipWithNext().all { (a, b) -> b > a || (!known && b == a) } && sizes.last() > sizes.first() * 2)
        }
        val parcel = android.os.Parcel.obtain()
        WidgetRenderer(app, view()).render(Kind.WEATHER_CLOCK, 1, WidgetConfig(showIcon = true), steps.map { (w, h) -> SizeF(w, h) }).writeToParcel(parcel, 0)
        println("пакет RemoteViews: ${parcel.dataSize()} байтів")
        assertTrue(parcel.dataSize() < 300_000)                                 // ліміт Binder — 1 МБ на весь процес
    }

    /** Кожен стиль і тема на 13 реальних розмірах: нічого не вилазить за край і не обрізається. */
    @Test @Config(sdk = [34]) fun fitsEnglish() = fits()
    @Test @Config(sdk = [34], qualifiers = UK) fun fitsUkrainian() = fits()
    @Test @Config(sdk = [34], qualifiers = "de-rDE-w411dp-h891dp-420dpi") fun fitsGerman() = fits()

    @Test @Config(sdk = [34], qualifiers = UK) fun fitsOtherDensity() { for (d in listOf(.85f, .94f, 1.15f)) { host.density = d; fits(d) } }

    /** Звичайні шрифти придатні, а рукописний, де цифри різні, поступається наступному. */
    @Test fun clockFonts() {
        fun family(vararg f: String) = ua.onestyle.widgets.widget.Type(app, f.toList()).clockFamily
        for (f in listOf("sans-serif-light", "serif", "monospace", "sans-serif-black", "sans-serif-condensed")) assertEquals(f, family(f))
        assertEquals("sans-serif-light", ua.onestyle.widgets.widget.Type(app).clockFamily)
        println("cursive: ${family("cursive")}, casual: ${family("casual")}")
    }

    private fun fits(d: Float = 1f) {
        val sizes = listOf(110 to 40, 146 to 58, 160 to 90, 170 to 180, 180 to 110, 220 to 70, 260 to 150, 300 to 110, 340 to 90, 344 to 214, 380 to 160, 402 to 300, 640 to 120)
        val dates = (20..26).flatMap { listOf(java.time.LocalDate.of(2026, 9, it), java.time.LocalDate.of(2026, 11, it)) }
            .map { java.util.Date.from(it.atTime(20, 48).toInstant(java.time.ZoneOffset.UTC)) }
        val cold = sample.copy(temperature = -20.0, condition = ua.onestyle.widgets.weather.Condition.SHOWERS)
        val bad = mutableListOf<String>()
        for (kind in Kind.entries) for (style in kind.styles) for (theme in listOf(Theme.WALLPAPER, Theme.DARK)) for ((w, h) in sizes) {
            val c = WidgetConfig(style = style, theme = theme, showIcon = true)
            val root = host.inflate(WidgetRenderer(app, view(cold)).render(kind, 1, c, SizeF(w.toFloat(), h.toFloat()))) as android.widget.LinearLayout
            val clocks = listOf(R.id.day_text, R.id.date_text).mapNotNull { root.findViewById<android.widget.TextClock>(it) }.filter { it.visibility != View.GONE }
            listOf(R.id.day_names, R.id.date_months).forEach { root.findViewById<View>(it)?.visibility = View.GONE }
            for (date in dates) {
                clocks.forEach { it.text = android.text.format.DateFormat.format(it.format24Hour, date) }
                root.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                if (root.measuredWidth > w * DENSITY * d || root.measuredHeight > h * DENSITY * d)
                    bad += "$d $kind $style $theme ${w}x$h: ${(root.measuredWidth / DENSITY).toInt()}x${(root.measuredHeight / DENSITY).toInt()}"
            }
        }
        assertTrue(bad.distinct().joinToString("\n"), bad.isEmpty())
    }

    @Test fun simpleModeWithoutLauncherSizes() {
        val v = WidgetRenderer(app, view()).render(Kind.CLOCK, 1, WidgetConfig(simple = true))
        val pick = RemoteViews::class.java.getDeclaredMethod("getRemoteViewsToApply", android.content.Context::class.java, SizeF::class.java)
        pick.isAccessible = true
        assertTrue(pick.invoke(v, app, SizeF(340f, 170f)) === v)
    }

    @Test fun reportedSizes() {
        val b = android.os.Bundle().apply { putInt("appWidgetMinWidth", 180); putInt("appWidgetMaxWidth", 400); putInt("appWidgetMinHeight", 60); putInt("appWidgetMaxHeight", 150) }
        assertEquals(listOf(SizeF(180f, 150f), SizeF(400f, 60f)), ua.onestyle.widgets.widget.WidgetUpdater.sizes(b))
        b.putParcelableArrayList("appWidgetSizes", arrayListOf(SizeF(0f, 0f)))
        assertEquals(listOf(SizeF(180f, 150f), SizeF(400f, 60f)), ua.onestyle.widgets.widget.WidgetUpdater.sizes(b))
        b.putParcelableArrayList("appWidgetSizes", arrayListOf(SizeF(0f, 0f), SizeF(200f, 100f), SizeF(200f, 100f)))
        assertEquals(listOf(SizeF(200f, 100f)), ua.onestyle.widgets.widget.WidgetUpdater.sizes(b))
        assertTrue(ua.onestyle.widgets.widget.WidgetUpdater.sizes(android.os.Bundle()).isEmpty())
    }

    /**
     * Як про розмір віджета повідомляють лаунчери: усі розміри (Launcher3 — Pixel, Nothing, Motorola, Sony, LineageOS),
     * комірки 70n−30 і розтягування без меж (One UI), лише межі, лише мінімум або взагалі нічого (старіші та спрощені),
     * а під час розтягування — ще попередній розмір. Хай там як, увесь вміст має бути на віджеті й у його межах.
     */
    @Test @Config(sdk = [34], qualifiers = UK) fun launcherSizes() {
        class Launcher(val name: String, val w: Int, val h: Int, val sizes: List<SizeF> = emptyList(), val min: SizeF? = null, val max: SizeF? = null)
        fun s(w: Int, h: Int) = SizeF(w.toFloat(), h.toFloat())
        val all = listOf(
            Launcher("Launcher3 4x2", 348, 184, listOf(s(348, 184), s(640, 120)), s(348, 120), s(640, 184)),
            Launcher("Launcher3 5x1", 372, 82, listOf(s(372, 82), s(690, 64)), s(372, 64), s(690, 82)),
            Launcher("Launcher3 2x2", 162, 184, listOf(s(162, 184), s(300, 120)), s(162, 120), s(300, 184)),
            Launcher("One UI 3x1", 264, 92, listOf(s(264, 92)), s(180, 40), s(264, 92)),
            Launcher("One UI 4x3, планшет", 470, 310, listOf(s(470, 310)), s(450, 290), s(480, 330)),
            Launcher("One UI, на весь планшет", 900, 560, listOf(s(900, 560)), s(600, 440), s(900, 560)),
            Launcher("лише межі", 344, 168, min = s(344, 96), max = s(620, 168)),
            Launcher("лише мінімум", 352, 190, min = s(340, 180)),
            Launcher("нічого не повідомляє", 360, 200),
            Launcher("нічого, вузький", 150, 150),
            Launcher("ще старий розмір", 180, 100, listOf(s(348, 184)), s(348, 184), s(348, 184)),
            Launcher("розкладений", 410, 260, listOf(s(360, 200), s(410, 260), s(700, 180), s(820, 200)), s(360, 180), s(820, 260)),
        )
        val bad = mutableListOf<String>()
        for (l in all) {
            val b = android.os.Bundle()
            if (l.sizes.isNotEmpty()) b.putParcelableArrayList("appWidgetSizes", ArrayList(l.sizes))
            l.min?.let { b.putInt("appWidgetMinWidth", it.width.toInt()); b.putInt("appWidgetMinHeight", it.height.toInt()) }
            l.max?.let { b.putInt("appWidgetMaxWidth", it.width.toInt()); b.putInt("appWidgetMaxHeight", it.height.toInt()) }
            val sizes = ua.onestyle.widgets.widget.WidgetUpdater.sizes(b); val w = (l.w * DENSITY).toInt(); val h = (l.h * DENSITY).toInt()
            for (kind in Kind.entries) for (style in kind.styles) for (scale in ua.onestyle.widgets.data.Scale.entries) {
                val views = WidgetRenderer(app, view()).render(kind, 1, WidgetConfig(style, scale = scale, showIcon = true), sizes)
                val picked = RemoteViews::class.java.getDeclaredMethod("getRemoteViewsToApply", android.content.Context::class.java, SizeF::class.java)
                    .apply { isAccessible = true }.invoke(views, app, s(l.w, l.h)) as RemoteViews
                val root = host.inflate(picked, w, h); host.redraw(root, w, h)
                val name = "${l.name} $kind $style $scale"
                val seen = root.seen().map { it.lowercase() }
                if (kind != Kind.WEATHER && !seen.containsAll(listOf("15", "42"))) bad += "$name: немає часу, $seen"
                if (kind != Kind.CLOCK && seen.none { "18" in it }) bad += "$name: немає температури, $seen"
                fun walk(v: View, x: Int, y: Int, from: Int, to: Int) {
                    val a = maxOf(from, x + v.left); val b = minOf(to, x + v.left + v.width)
                    if (v.visibility != View.VISIBLE || a >= b) return                     // сховане або відсунуте за край навмисно
                    if (v is android.view.ViewGroup) (0 until v.childCount).forEach { walk(v.getChildAt(it), x + v.left, y + v.top, a, b) }
                    else if (v is android.widget.TextView && Color.alpha(v.currentTextColor) > 0 && v.text.isNotBlank()) {
                        // Завеликий текст не вилазить, а стискається разом зі своїм view: звіряємо з місцем, якого він потребує
                        val needW = v.layout.getLineWidth(0) + v.compoundPaddingLeft + v.compoundPaddingRight; val needH = v.layout.height + v.compoundPaddingTop + v.compoundPaddingBottom
                        if (x + v.left < 0 || x + v.left + needW > w + 1 || y + v.top < 0 || y + v.top + needH > h + 2 || v.layout.getEllipsisCount(0) > 0)
                            bad += "$name: «${v.text}» не вмістився: ${x + v.left}+${needW.toInt()} із $w, ${y + v.top}+$needH із $h"
                    }
                }
                walk(root, 0, 0, 0, w)
            }
        }
        assertTrue(bad.size.toString() + "\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun referenceAccentColors() {
        for (style in listOf(Style.CLASSIC, Style.V2, Style.V3)) {
            val expected = if (style == Style.CLASSIC) 0xFFEB0028.toInt() else 0xFFC41442.toInt()
            for (kind in listOf(Kind.WEATHER, Kind.WEATHER_CLOCK)) {
                val views = WidgetRenderer(app, view()).render(kind, 1, WidgetConfig(style, hours = Hours.H24), SizeF(380f, 220f))
                assertTrue("$style $kind", expected in host.draw(views, 998, 578).pixels())
            }
        }
    }

    @Test fun pickerPreviews() {
        for (layout in listOf(R.layout.preview_clock, R.layout.preview_weather, R.layout.preview_wclock)) {
            val root = host.inflate(RemoteViews(app.packageName, layout))
            root.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            assertTrue("preview $layout", root.measuredWidth <= 180 * DENSITY && root.measuredHeight <= 110 * DENSITY)
            assertEquals(app.getColor(R.color.w_red_one), root.findViewById<android.widget.TextView>(R.id.preview_first).currentTextColor)
            if (layout == R.layout.preview_wclock)
                assertTrue(root.findViewById<android.widget.TextView>(R.id.weather_des).text.endsWith("18°"))
        }
    }

    @Test fun originalRowSpacing() {
        fun widget(kind: Kind, style: Style, height: Float) =
            host.inflate(WidgetRenderer(app, view()).render(kind, 1, WidgetConfig(style), SizeF(400f, height)))
        val tall = widget(Kind.WEATHER, Style.V3, 420f)
        assertEquals(12, tall.findViewById<View>(R.id.weather_des).paddingTop)
        assertEquals(12, tall.findViewById<View>(R.id.date_text).paddingTop)
        assertEquals(5, widget(Kind.WEATHER, Style.V3, 220f).findViewById<View>(R.id.weather_des).paddingTop)
        assertEquals(8, widget(Kind.WEATHER_CLOCK, Style.CLASSIC, 300f).findViewById<View>(R.id.weather).paddingTop)
    }

    /**
     * Шрифт теми з іншою висотою рядка й іншими полями перед знаками не міняє відступів: базові лінії рядків стоять там само,
     * що й зі стандартним, а перші знаки — на спільній лівій лінії.
     */
    @Test @Config(sdk = [31, 36], qualifiers = UK) fun marginsDoNotDependOnFont() {
        @Suppress("UNCHECKED_CAST")
        val map = android.graphics.Typeface::class.java.getDeclaredField("sSystemFontMap").apply { isAccessible = true }.get(null) as MutableMap<String, android.graphics.Typeface>
        val real = map.toMap()
        val own = System.getProperty("user.font")?.let { android.graphics.Typeface.createFromFile(it) }
        class Row(val text: String, val baseline: Int, val left: Int)
        fun rows(kind: Kind, style: Style, icon: Boolean): List<Row> {
            val h = Host(); val root = h.inflate(WidgetRenderer(app, view()).render(kind, 1, WidgetConfig(style, showIcon = icon), SizeF(380f, 220f)), 998, 578); h.redraw(root, 998, 578)
            if (own != null) h.redraw(root, 998, 578).save("font/margins_${kind}_${style}_$icon")
            val out = mutableListOf<Row>()
            fun walk(v: View, x: Int, y: Int, from: Int, to: Int) {
                val a = maxOf(from, x + v.left); val b = minOf(to, x + v.left + v.width)
                if (v.visibility != View.VISIBLE || a >= b) return
                if (v is android.view.ViewGroup) (0 until v.childCount).forEach { walk(v.getChildAt(it), x + v.left, y + v.top, a, b) }
                else if (v is android.widget.TextView && Color.alpha(v.currentTextColor) > 9 && v.text.isNotBlank() && v.text != ":" && v.text != "°" && v.height > 9) {
                    val ink = android.graphics.Rect().also { v.paint.getTextBounds(v.text.toString(), 0, 1, it) }
                    out += Row(v.text.toString(), y + v.top + v.baseline, x + v.left + ink.left)
                }
            }
            walk(root, 0, 0, 0, 998); return out.sortedBy { it.baseline }
        }
        try {
            for ((kind, style) in listOf(Kind.WEATHER_CLOCK to Style.V3, Kind.WEATHER_CLOCK to Style.V2, Kind.CLOCK to Style.V3, Kind.WEATHER to Style.V3)) {
                map.putAll(real); val plain = rows(kind, style, false)
                for (name in listOf("sans-serif", "sans-serif-light")) map[name] = own ?: real.getValue("serif")
                val other = rows(kind, style, false)
                if (own != null) { rows(kind, style, true); println("$kind $style: " + other.joinToString { "${it.text} ${it.left} ${it.baseline}" }) }
                fun gaps(r: List<Row>) = r.map { it.baseline }.distinctBy { it / 12 }.zipWithNext { a, b -> b - a }
                val a = gaps(plain); val b = gaps(other)
                assertTrue("$kind $style: $a, з іншим шрифтом $b", a.size == b.size && a.zip(b).all { (x, y) -> kotlin.math.abs(x - y) <= 5 })
                val left = other.groupBy { it.baseline / 12 }.values.map { r -> r.minOf { it.left } }
                assertTrue("$kind $style, ліві краї: $left", left.max() - left.min() <= 9)
            }
        } finally { map.putAll(real) }
    }

    @Test fun redFirst() {
        fun red(s: String) = (WidgetRenderer.redFirst(s, app.getColor(R.color.w_red_one)) as android.text.Spanned).let { t -> t.getSpans(0, s.length, Any::class.java).map { t.getSpanStart(it) } }
        assertEquals(listOf(0), red("21")); assertEquals(listOf(1), red("-12")); assertEquals(listOf(0), red("5"))
    }

    /** Інший шрифт часу задається span'ом у форматі; TextClock не повинен його губити. */
    @Test fun fontSpanSurvivesTextClock() {
        val t = android.widget.TextClock(host.activity).apply { format24Hour = ua.onestyle.widgets.widget.RedDigit.styled("HH", "monospace") }
        val s = t.text as android.text.Spanned
        assertEquals("15", s.toString())
        val span = s.getSpans(0, 2, android.text.style.TypefaceSpan::class.java).single()
        assertEquals(0 to 2, s.getSpanStart(span) to s.getSpanEnd(span))
    }

    @Test fun responsiveMapPicksBySize() {
        val v = WidgetRenderer(app, view()).render(Kind.CLOCK, 1, WidgetConfig())
        assertTrue(host.inflate(v, 900, 600).findViewById<View>(R.id.clock_group) != null)
    }

    @Test fun hoursFormat() {
        for ((h, expected) in mapOf(Hours.H12 to "3", Hours.H24 to "15", Hours.SYSTEM to "15")) {
            val c = WidgetConfig(hours = h)
            val v = host.inflate(WidgetRenderer(app, view()).render(Kind.CLOCK, 1, c, BIG))
            assertEquals(expected, v.findViewById<android.widget.TextView>(R.id.clock_hour).text.toString())
        }
    }

    @Test fun textAndPlaceholders() {
        fun text(kind: Kind, c: WidgetConfig, data: WeatherView, id: Int) =
            host.inflate(WidgetRenderer(app, data).render(kind, 1, c, BIG)).findViewById<android.widget.TextView>(id).text.toString()
        assertEquals("Sunny 18°", text(Kind.WEATHER_CLOCK, WidgetConfig(), view(), R.id.weather_des))
        assertEquals("Sunny 65° · Київ", text(Kind.WEATHER_CLOCK, WidgetConfig(showPlace = true), WeatherView(sample, Units.IMPERIAL, "Київ", sample.time), R.id.weather_des))
        assertEquals("Never Settle", text(Kind.WEATHER_CLOCK, WidgetConfig(), view(null), R.id.weather_des))
        val c = WidgetConfig()
        val v = host.inflate(WidgetRenderer(app, view(null)).render(Kind.WEATHER, 1, c, BIG))
        assertEquals(View.GONE, v.findViewById<View>(R.id.weather).visibility)
        assertEquals(View.VISIBLE, v.findViewById<View>(R.id.slogan).visibility)
    }

    /** Знімки для очної перевірки: build/shots/sheet_*. */
    @Test @Config(sdk = [34]) fun shots() {
        for (kind in Kind.entries) {
            for (style in kind.styles) shot("style_${kind.key}_$style", kind, WidgetConfig(style = style))
            for (theme in Theme.entries) shot("theme_${kind.key}_$theme", kind, WidgetConfig(theme = theme, showIcon = true, showPlace = true))
        }
        shot("style_weather_nodata", Kind.WEATHER, WidgetConfig(), null)
        // Картинки для лаунчерів без previewLayout: res/drawable-nodpi/preview_*.png
        for (kind in Kind.entries) host.draw(WidgetRenderer(app, view()).render(kind, 1, WidgetConfig(), SizeF(300f, 180f)), (300 * DENSITY).toInt(), (180 * DENSITY).toInt()).save("preview/${kind.key}")
    }

    @Test @Config(sdk = [34], qualifiers = "uk-rUA-w411dp-h891dp-night-420dpi") fun nightShots() {
        for (kind in Kind.entries) for (theme in listOf(Theme.SYSTEM, Theme.DYNAMIC))
            shot("night_${kind.key}_$theme", kind, WidgetConfig(theme = theme, showIcon = true, showPlace = true, showUpdated = true))
    }

    private fun shot(name: String, kind: Kind, c: WidgetConfig, w: ua.onestyle.widgets.weather.Weather? = sample) {
        host.draw(WidgetRenderer(app, view(w)).render(kind, 1, c, SizeF(320f, 200f)), (320 * DENSITY).toInt(), (200 * DENSITY).toInt()).save("sheet/$name")
    }

    /** Той самий віджет у різних розмірах — перевірити адаптивність на око. */
    @Test @Config(sdk = [34]) fun sizeShots() {
        for (kind in Kind.entries) for ((w, h) in listOf(110 to 50, 160 to 160, 250 to 110, 340 to 70, 340 to 200, 400 to 300))
            host.draw(WidgetRenderer(app, view()).render(kind, 1, WidgetConfig(theme = Theme.DARK), SizeF(w.toFloat(), h.toFloat())), (w * DENSITY).toInt(), (h * DENSITY).toInt()).save("size/${kind.key}_${w}x$h")
    }

    private companion object { val BIG = SizeF(380f, 260f) }
}
