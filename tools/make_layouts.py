#!/usr/bin/env python3
"""Генерує layout'и віджетів і прев'ю. Тут лише структура, шрифти й тіні: кеглі та відступи під
справжній розмір віджета рахує код (widget/Look.kt), тож змінюйте їх там.

  wall  — прозорий фон поверх шпалер, темна тінь під світлим текстом
  halo  — те саме для темного тексту: світлий ореол
  plain — прозорий фон без тіні
  card  — заокруглена підкладка для інших тем: текст і так читається

Шрифти лише системні: RemoteViews відкриває layout у контексті CONTEXT_RESTRICTED, де TextView
не завантажує @font/… (у тестах і прев'ю всередині застосунку вони працюють, у лаунчері — ні).
"""
import os
RES = os.path.join(os.path.dirname(os.path.abspath(__file__)), '../app/src/main/res/layout')
for f in os.listdir(RES):
    if f.startswith(('w_', 'preview_', 'date_months_', 'outline_time', 'weekday')): os.remove(os.path.join(RES, f))

WRAP = 'android:layout_width="wrap_content" android:layout_height="wrap_content"'
FONTS = {'light': 'sans-serif-light', 'regular': 'sans-serif'}
OUTLINE = 1.4                                # dp, дублюється в Look.kt

class Ctx:
    def __init__(self, shadow=None, caps=False, tight=True): self.shadow, self.caps, self.tight, self.classic = shadow, caps, tight, not tight; self.small = 'light' if tight else 'regular'

def view(c, tag, id, size, font, extra='', display=False):
    """display — великий текст: у фірмового шрифту OnePlus літери стоять щільніше, ніж у системних."""
    a = f'android:id="@+id/{id}" '
    if c.shadow: a += f'style="@style/Shadow.{c.shadow}" '
    a += f'{WRAP} android:maxLines="1" android:textSize="{size}dp" android:textColor="#FFFFFFFF" android:fontFamily="{FONTS[font]}" '
    if display and c.tight: a += 'android:letterSpacing="-0.03" '
    return f'<{tag} {a}{extra}/>'

def clockview(c, id, size, font, f12, f24=None, extra='', display=False):
    return view(c, 'TextClock', id, size, font, f'android:format12Hour="{f12}" android:format24Hour="{f24 or f12}" ' + extra, display)

def group(id, kids, orient, extra=''):
    return f'<LinearLayout android:id="@+id/{id}" {WRAP} android:orientation="{orient}" {extra}>\n' + '\n'.join(kids) + '\n</LinearLayout>'

def icon():
    """Іконка, а під нею її тінь: картинка, яку малює WidgetRenderer, бо ImageView тіні не має."""
    fill = 'android:layout_width="match_parent" android:layout_height="match_parent" android:importantForAccessibility="no"'
    return ('<FrameLayout android:id="@+id/icon_box" android:layout_width="24dp" android:layout_height="24dp" android:layout_gravity="center_vertical" android:visibility="gone">'
            f'<ImageView android:id="@+id/icon_shadow" {fill} android:visibility="gone"/><ImageView android:id="@+id/weather_icon" {fill} android:src="@drawable/wx_clear_day"/></FrameLayout>')

def outlined(html, id, box=''):
    """Контур: чотири жовті копії, зсунуті по діагоналях, а зверху літери кольору підкладки."""
    o = OUTLINE
    copies = [html.replace(f'"@+id/{id}"', f'"@+id/{id}_o{i}"').replace('"#FFFFFFFF"', '"@color/w_outline_main"')
              .replace(WRAP, f'{WRAP} android:layout_marginLeft="{x}dp" android:layout_marginTop="{y}dp" android:importantForAccessibility="no"')
              for i, (x, y) in enumerate([(0, 0), (o, 0), (0, o), (o, o)], 1)]
    top = html.replace(WRAP, f'{WRAP} android:layout_marginLeft="{o / 2}dp" android:layout_marginTop="{o / 2}dp"').replace('"#FFFFFFFF"', '"@color/w_outline_fill"')
    return f'<FrameLayout {box}{WRAP}>' + '\n'.join(copies + [top]) + '</FrameLayout>'

def clock(c, size, h12='h', hollow=False):
    # tnum: цифри однакової ширини, інакше фарбована цифра годин (RedDigit) не стала б на місце.
    # У контурі фарбованої немає, тож там «1» вузька (pnum), як у фірмового шрифту
    num = f'android:fontFeatureSettings="{"pnum" if hollow else "tnum"}" '
    hour = clockview(c, 'clock_hour', size, 'light', h12, 'HH', num, True)
    # В 1.x двокрапка — дві квадратні крапки
    colon = group('clock_colon', [f'<ImageView android:id="@+id/{d}" android:layout_width="4dp" android:layout_height="4dp" android:src="@drawable/colon_dot" android:importantForAccessibility="no"/>'
                                  for d in ('dot1', 'dot2')], 'vertical') if c.classic else view(c, 'TextView', 'clock_colon', size, 'light', 'android:text=":" ', True)
    minute = clockview(c, 'clock_minute', size, 'light', 'mm', None, num, True)
    if hollow: kids = [outlined(hour, 'clock_hour'), outlined(colon, 'clock_colon', 'android:id="@+id/colon_box" '), outlined(minute, 'clock_minute')]
    else:
        # Накладка прив'язана до країв годин, тож сама їх не розширює
        kids = [f'<RelativeLayout {WRAP}>{hour}<FrameLayout android:id="@+id/hour_digits" {WRAP} android:layout_alignLeft="@id/clock_hour" '
                'android:layout_alignTop="@id/clock_hour" android:layout_alignRight="@id/clock_hour" android:layout_alignBottom="@id/clock_hour" '
                'android:importantForAccessibility="noHideDescendants"/></RelativeLayout>', colon, minute]
    return group('clock_group', kids, 'horizontal', 'android:baselineAligned="false" android:layoutDirection="ltr" ')

def outline_time(c, size):
    """Рядок часу в контурі. Стоїть окремо, бо у віджеті їх два — див. time_rows."""
    row = clock(c, size, hollow=True).replace('<LinearLayout ', '<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android" ', 1)
    open(os.path.join(RES, 'outline_time.xml'), 'w', encoding='utf-8').write(f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Згенеровано tools/make_layouts.py (outline_time) — не редагувати вручну -->
{row}
''')

def time_rows():
    """Місце для двох рядків часу: 24-годинного й 12-годинного. Який видно, вирішує time_switch.

    Контур — це п'ять накладених копій годин. Якби кожна сама перемикалася між 12 і 24, досить було б одній
    пропустити сигнал системи, і цифри накладалися б («8» поверх «20»). Тому копії формату не змінюють, а
    перемикається один TextClock: у 24-годинному режимі він завширшки з віджет, у 12-годинному — нульовий.
    """
    def row(id, edges):
        return (f'<FrameLayout {WRAP} {edges}><FrameLayout android:id="@+id/{id}" android:layout_width="2000dp" '
                'android:layout_height="wrap_content" android:layout_gravity="left"/></FrameLayout>')
    return f'''<RelativeLayout android:id="@+id/time_row" android:layout_width="match_parent" android:layout_height="wrap_content" android:layoutDirection="ltr">
<TextClock android:id="@+id/time_switch" android:layout_width="wrap_content" android:layout_height="1px" android:singleLine="true" android:textSize="60dp" android:textColor="@android:color/transparent" android:fontFamily="sans-serif" android:importantForAccessibility="no" android:format12Hour="{SHUT}" android:format24Hour="{OPEN}"/>
{row('time_24', 'android:layout_alignLeft="@id/time_switch" android:layout_alignRight="@id/time_switch"')}
{row('time_12', 'android:layout_toRightOf="@id/time_switch" android:layout_alignParentRight="true"')}
</RelativeLayout>'''

def date_text(c, pattern, extra=''):
    """Дата; поверх неї MonthName за потреби додає date_months_*: там місяці вписано готовими словами."""
    return (f'<RelativeLayout android:id="@+id/date_row" android:layout_width="match_parent" android:layout_height="wrap_content">' + clockview(c, 'date_text', 14, c.small, pattern, extra=extra) +
            '<FrameLayout android:id="@+id/date_months" android:layout_width="match_parent" android:layout_height="wrap_content" android:visibility="gone" '
            'android:layout_alignTop="@id/date_text" android:layout_alignBottom="@id/date_text"/></RelativeLayout>')

# Формати time_switch, дублюються у WidgetRenderer.kt: символ нульової ширини і риски, ширші за будь-який віджет
SHUT, OPEN = '&#x200B;', '—' * 40
DAYS = 20                                    # стільки цифр кеглем 80dp ширші за будь-який віджет

def date_months(c, name, extra=''):
    """Два написи дати на одному місці: month_one видно 1–9 числа, month_two — 10–31. Перемикає їх сам лаунчер.

    Прозоре число, повторене DAYS разів («1.1.1…» або «31.31.31…»), порівнюється з ним же у вигляді «01» / «31».
    У двозначні дні ширини однакові, в однозначні різняться на DAYS нулів — і зайвий напис виїжджає за край.
    Обидві ширини міряє той самий TextClock, тому шрифт і щільність екрана ні на що не впливають.
    INVISIBLE тут не годиться: невидимий TextClock зупиняється.
    """
    def day(id, pattern, tag='TextClock'):
        text = f'android:text="{pattern}"' if tag == 'TextView' else f'android:format12Hour="{pattern}" android:format24Hour="{pattern}"'
        return f'<{tag} {id}{WRAP} android:singleLine="true" android:textSize="80dp" android:textColor="@android:color/transparent" android:fontFamily="sans-serif" android:fontFeatureSettings="tnum" android:importantForAccessibility="no" {text}/>'
    def date(id, more=''): return clockview(c, id, 14, c.small, 'd MMMM', extra=extra + more)
    def row(id, pad):
        size = date(id + '_size', 'android:importantForAccessibility="no" ').replace('#FFFFFFFF', '@android:color/transparent')
        if c.shadow: size = size.replace(f'style="@style/Shadow.{c.shadow}" ', '')
        return f'''  <LinearLayout android:layout_width="4000dp" android:layout_height="wrap_content" android:layout_gravity="left" android:gravity="left">
    <RelativeLayout {WRAP}>
      <LinearLayout android:id="@+id/{id}_box" {WRAP} android:orientation="horizontal" android:baselineAligned="false">
        {size}
        {day('', '.'.join(['dd'] * DAYS))}
      </LinearLayout>
      <FrameLayout {WRAP} android:layout_alignLeft="@id/{id}_box" android:layout_alignRight="@id/{id}_box">
        <LinearLayout android:layout_width="4000dp" android:layout_height="wrap_content" android:layout_gravity="right" android:gravity="right" android:orientation="horizontal" android:baselineAligned="false">
          {date(id)}
          {(day('', '0' * DAYS, 'TextView') + chr(10) + ' ' * 10) if pad else ''}{day('', '.'.join(['d'] * DAYS))}
        </LinearLayout>
      </FrameLayout>
    </RelativeLayout>
  </LinearLayout>'''
    open(os.path.join(RES, name + '.xml'), 'w', encoding='utf-8').write(f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Згенеровано tools/make_layouts.py (date_months) — не редагувати вручну -->
<FrameLayout xmlns:android="http://schemas.android.com/apk/res/android" android:layout_width="match_parent" android:layout_height="wrap_content" android:layoutDirection="ltr">
{row('month_one', True)}
{row('month_two', False)}
</FrameLayout>
''')

def day_row(c, hollow):
    """День тижня; поверх нього Weekday за потреби додає назви з великої літери — weekday.xml."""
    day = clockview(c, 'day_text', 32, 'light', 'EEEE', display=True)
    return (f'<RelativeLayout android:id="@+id/day_row" android:layout_width="match_parent" android:layout_height="wrap_content">'
            + (outlined(day, 'day_text', 'android:id="@+id/day_box" ') if hollow else day) +
            '<FrameLayout android:id="@+id/day_names" android:layout_width="match_parent" android:layout_height="wrap_content" android:visibility="gone" '
            f'android:layout_alignTop="@id/{"day_box" if hollow else "day_text"}" android:layout_alignBottom="@id/{"day_box" if hollow else "day_text"}"/></RelativeLayout>')

WEEK, EDGE = 400000, 2000                    # dp: стрічка, довша за всі назви разом; місце праворуч, ширше за віджет
MARK = ('android:layout_width="wrap_content" android:layout_height="1px" android:singleLine="true" android:textSize="4000dp" '
        'android:textColor="@android:color/transparent" android:fontFamily="sans-serif" android:importantForAccessibility="no" ')     # кегль дублюється у Weekday.kt

def weekday():
    """Сім готових написів, по одному на день тижня. Потрібний вибирає сам лаунчер, без нашого процесу.

    weekday_now — TextClock із сьогоднішньою назвою величезним прозорим кеглем. Перед кожним готовим написом стоїть
    така сама мітка зі своєю назвою. Стрічку зсунуто ліворуч рівно на ширину weekday_now, тож біля краю віджета
    опиняється лише напис, чия мітка такої самої ширини, а решта — далеко за межами. Усе міряє лаунчер одним
    і тим самим шрифтом, тому ні шрифт теми, ні щільність екрана ні на що не впливають.
    """
    head = '<?xml version="1.0" encoding="utf-8"?>\n<!-- Згенеровано tools/make_layouts.py (weekday) — не редагувати вручну -->\n'
    ns = 'xmlns:android="http://schemas.android.com/apk/res/android" '
    open(os.path.join(RES, 'weekday.xml'), 'w', encoding='utf-8').write(f'''{head}<FrameLayout {ns}android:layout_width="match_parent" android:layout_height="wrap_content" android:layoutDirection="ltr">
  <FrameLayout android:layout_width="{WEEK}dp" android:layout_height="wrap_content" android:layout_marginLeft="{EDGE - WEEK}dp" android:layout_gravity="left">
    <RelativeLayout {WRAP} android:layout_gravity="right">
      <LinearLayout android:id="@+id/weekday_box" {WRAP} android:orientation="horizontal" android:baselineAligned="false">
        <TextClock android:id="@+id/weekday_now" {MARK}/>
        <FrameLayout android:layout_width="{EDGE}dp" android:layout_height="1px"/>
      </LinearLayout>
      <FrameLayout {WRAP} android:layout_alignLeft="@id/weekday_box" android:layout_alignRight="@id/weekday_box">
        <FrameLayout android:id="@+id/weekday_names" android:layout_width="{WEEK}dp" android:layout_height="wrap_content" android:layout_gravity="left"/>
      </FrameLayout>
    </RelativeLayout>
  </FrameLayout>
</FrameLayout>
''')
    def row(name, text):
        open(os.path.join(RES, f'weekday_{name}.xml'), 'w', encoding='utf-8').write(
            f'''{head}<LinearLayout {ns}{WRAP} android:orientation="horizontal" android:baselineAligned="false">
  <TextClock android:id="@+id/weekday_mark" {MARK}/>
  {text}
</LinearLayout>
''')
    for surface, shadow in (('wall', 'Modern'), ('halo', 'Halo'), ('card', None)):
        row(f'day_{surface}', clockview(Ctx(shadow), 'weekday_text', 32, 'light', 'EEEE', display=True))
        row(f'date_{surface}', clockview(Ctx(shadow), 'weekday_text', 14, 'light', 'EEEE, d MMMM'))
    row('day_outline', outlined(clockview(Ctx(), 'weekday_text', 32, 'light', 'EEEE', display=True), 'weekday_text', 'android:id="@+id/weekday_group" '))

def save(name, kids, surface):
    open(os.path.join(RES, name + '.xml'), 'w', encoding='utf-8').write(f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Згенеровано tools/make_layouts.py — не редагувати вручну -->
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
  android:id="@+id/widget_layout" android:layout_width="match_parent" android:layout_height="match_parent"
  android:orientation="vertical" android:clipToPadding="false" {'android:gravity="center_vertical" ' if surface == 'card' else ''}android:padding="5dp">
<!-- Порожнє поле згори. Окремий елемент, бо поля RemoteViews задає лише в px, а висоту — в dp -->
<FrameLayout android:id="@+id/head" android:layout_width="1dp" android:layout_height="1px"/>
''' + '\n'.join(kids) + '\n</LinearLayout>\n')

def clock_widget(c, name, surface, hollow=False):
    save(name, [day_row(c, hollow), time_rows() if hollow else clock(c, 32), date_text(c, 'd MMMM')], surface)

def weather_widget(c, name, surface, classic=False):
    caps = 'android:textAllCaps="true" ' if classic else ''
    # У класичному стилі «°» менший і стоїть угорі, у нових — такий самий, як цифри
    temp = group('temperature', [view(c, 'TextView', 'temp', 48, 'light', '' if classic else 'android:fontFeatureSettings="pnum" ', True),
                                 view(c, 'TextView', 'degree', 48, 'light', 'android:text="°" ', True), icon()],
                 'horizontal', f'android:baselineAligned="{"false" if classic else "true"}" android:layoutDirection="ltr" ')
    des = view(c, 'TextView', 'weather_des', 14, c.small, caps + 'android:ellipsize="end" ')
    date = date_text(c, 'EEE, d MMM' if classic else 'EEEE, d MMMM', caps)
    slogan = group('slogan', [view(c, 'TextView', 'slogan1', 24, 'light', display=True), view(c, 'TextView', 'slogan2', 24, 'light', display=True)], 'vertical', 'android:visibility="gone"')
    save(name, [date, group('weather', [des, temp], 'vertical'), slogan] if classic else [group('weather', [temp, des], 'vertical'), slogan, date], surface)

def wclock_widget(c, name, surface, classic=False):
    caps = 'android:textAllCaps="true" ' if classic else ''
    save(name, [date_text(c, 'EEE, d MMM' if classic else 'EEEE, d MMMM', caps),
                group('weather', [icon(), view(c, 'TextView', 'weather_des', 16, c.small, caps + 'android:ellipsize="end" ')], 'horizontal', 'android:gravity="center_vertical" '),
                clock(c, 40, 'hh' if classic else 'h')], surface)

for surface in ('wall', 'halo', 'plain', 'card'):
    modern = Ctx({'wall': 'Modern', 'halo': 'Halo'}.get(surface)); classic = Ctx({'wall': 'Classic', 'halo': 'Halo'}.get(surface), tight=False)
    clock_widget(modern, f'w_clock_{surface}', surface)
    weather_widget(modern, f'w_weather_{surface}', surface)
    wclock_widget(modern, f'w_wclock_{surface}', surface)
    weather_widget(classic, f'w_weather_classic_{surface}', surface, True)
    wclock_widget(classic, f'w_wclock_classic_{surface}', surface, True)
    if surface == 'plain': continue                              # накладки без тіні однакові з card
    date_months(modern, f'date_months_{surface}')
    date_months(classic, f'date_months_classic_{surface}', 'android:textAllCaps="true" ')
outline_time(Ctx(), 32)
weekday()
clock_widget(Ctx(), 'w_clock_outline', 'card', hollow=True)       # контур потребує суцільного фону

# Прев’ю у списку віджетів. Фіксований час узгоджено з датою і PNG для старих лаунчерів.
# Звичайні TextView зберігають колір навіть там, де TextClock втрачає форматування.
def preview_text(name, size, text, accent=False, display=False):
    label = view(Ctx('Modern'), 'TextView', name, size, 'light', f'android:text="{text}" ', display)
    return label.replace('#FFFFFFFF', '@color/w_red_one') if accent else label

def preview_number(size, rest):
    return group('preview_number', [
        preview_text('preview_first', size, '1', accent=True, display=True),
        preview_text('preview_rest', size, rest, display=True),
    ], 'horizontal', 'android:layoutDirection="ltr" ')

def preview(kind, rows):
    name = os.path.join(RES, f'preview_{kind}.xml')
    with open(name, 'w', encoding='utf-8') as out:
        out.write('''<?xml version="1.0" encoding="utf-8"?>
<!-- Згенеровано tools/make_layouts.py — не редагувати вручну -->
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
  android:layout_width="match_parent" android:layout_height="match_parent"
  android:background="@drawable/widget_bg_preview" android:orientation="vertical"
  android:gravity="center_vertical" android:paddingHorizontal="10dp" android:paddingVertical="4dp">
''' + '\n'.join(rows) + '\n</LinearLayout>\n')

preview('clock', [
    preview_text('day_text', 27, '@string/preview_day', display=True),
    preview_number(27, '5:42'),
    preview_text('date_text', 11, '@string/preview_day_month'),
])
preview('weather', [
    preview_number(39, '8°'),
    preview_text('weather_des', 16, '@string/preview_weather'),
    preview_text('date_text', 10, '@string/preview_date'),
])
preview('wclock', [
    preview_text('date_text', 11, '@string/preview_date'),
    preview_text('weather_des', 16, '@string/preview_weather_temp'),
    preview_number(38, '5:42'),
])
print(sum(f.startswith('w_') for f in os.listdir(RES)), 'layouts')
