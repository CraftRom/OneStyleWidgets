package ua.onestyle.widgets.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import ua.onestyle.widgets.data.Action
import ua.onestyle.widgets.data.Zone
import ua.onestyle.widgets.ui.ConfigActivity
import ua.onestyle.widgets.ui.WeatherActivity

/**
 * Дії при натисканні. Екран відкривається прямо через PendingIntent.getActivity, без проміжного
 * BroadcastReceiver, як було в оригіналі: запуск вікна з фону Android 12+ обмежує, а HyperOS
 * і ColorOS блокують.
 */
object TapActions {
    /**
     * Штатні застосунки погоди. Перелік складено за відомими назвами пакетів; якщо жодного немає,
     * пробуємо CATEGORY_APP_WEATHER, далі — власний екран деталей.
     */
    private val WEATHER_APPS = listOf(
        "com.miui.weather2",                                    // Xiaomi / Redmi / POCO
        "com.sec.android.daemonapp",                            // Samsung
        "com.google.android.apps.weather",                      // Pixel
        "com.nothing.weather",                                  // Nothing
        "net.oneplus.weather", "com.coloros.weather2",          // OnePlus / OPPO / realme
        "com.huawei.android.totemweather",                      // Huawei
        "com.vivo.weather",                                     // vivo / iQOO
        "com.rlk.weathers",                                     // Tecno / Infinix / itel
        "com.asus.weathertime",                                 // ASUS
        "com.meizu.flyme.weather",                              // Meizu
    )

    fun pendingIntent(context: Context, widgetId: Int, zone: Zone, action: String): PendingIntent {
        // Унікальний код на пару «віджет + зона»: інакше зони перезаписували б одна одну
        val code = widgetId * Zone.entries.size + zone.ordinal
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return when (action) {
            Action.REFRESH -> PendingIntent.getBroadcast(context, code, Intent(context, RefreshReceiver::class.java), flags)
            // Порожній broadcast, а не null: інакше дотик дістався б батьківському елементу
            Action.NONE -> PendingIntent.getBroadcast(context, code, Intent(context, RefreshReceiver::class.java).setAction(RefreshReceiver.NOTHING), flags)
            else -> PendingIntent.getActivity(context, code, activity(context, widgetId, action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
        }
    }

    fun activity(context: Context, widgetId: Int, action: String): Intent {
        val pm = context.packageManager
        val config = Intent(context, ConfigActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return when {
            action.startsWith(Action.APP) -> pm.getLaunchIntentForPackage(action.removePrefix(Action.APP))
            action == Action.CLOCK -> pm.pick(Intent(AlarmClock.ACTION_SHOW_ALARMS))
            action == Action.CALENDAR -> pm.pick(category(Intent.CATEGORY_APP_CALENDAR))
                ?: pm.pick(Intent(Intent.ACTION_VIEW, Uri.parse("content://com.android.calendar/time")))
            action == Action.WEATHER -> WEATHER_APPS.firstNotNullOfOrNull(pm::getLaunchIntentForPackage)
                ?: (if (Build.VERSION.SDK_INT >= 33) pm.pick(category(Intent.CATEGORY_APP_WEATHER)) else null)
                ?: Intent(context, WeatherActivity::class.java)
            action == Action.DETAILS -> Intent(context, WeatherActivity::class.java)
            else -> null
        } ?: config
    }

    private fun category(name: String) = Intent(Intent.ACTION_MAIN).addCategory(name)

    /**
     * Явний Intent на конкретний застосунок. Коли їх кілька і типовий не вибрано, беремо системний:
     * інакше на кожен дотик з'являлося б вікно вибору.
     */
    private fun PackageManager.pick(intent: Intent): Intent? {
        val all = queryIntentActivities(intent, 0).filter { it.activityInfo.exported }
        if (all.isEmpty()) return null
        val default = resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
        val best = all.firstOrNull { it.activityInfo.packageName == default?.packageName && it.activityInfo.name == default?.name }
            ?: all.firstOrNull { it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
            ?: all.first()
        return Intent(intent).setClassName(best.activityInfo.packageName, best.activityInfo.name)
    }
}
