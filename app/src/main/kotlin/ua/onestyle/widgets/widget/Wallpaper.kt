package ua.onestyle.widgets.widget

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import ua.onestyle.widgets.data.Kind
import ua.onestyle.widgets.data.Theme
import ua.onestyle.widgets.data.WidgetConfig
import ua.onestyle.widgets.data.WidgetConfigStore
import java.util.concurrent.TimeUnit

/**
 * Темний текст на світлих шпалерах і світлий на темних. Android повідомляє переважні кольори шпалер без жодного дозволу;
 * самої картинки застосунок не бачить, тож рішення одне на весь екран, а не на місце під віджетом.
 */
object Wallpaper {
    /** Підміняють лише тести. */
    internal var colors: (Context) -> WallpaperColors? = { runCatching { WallpaperManager.getInstance(it).getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull() }

    /** Світлий текст із тінню читається й на середніх тонах, тому темний вмикаємо лише на справді світлих шпалерах. */
    internal fun isLight(c: WallpaperColors): Boolean {
        if (c.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0) return true
        // Переважний колір важить більше за другорядні
        val parts = listOfNotNull(c.primaryColor to 3f, c.secondaryColor?.to(1f))
        return parts.sumOf { (color, weight) -> (Color.luminance(color.toArgb()) * weight).toDouble() } / parts.sumOf { it.second.toDouble() } > LIGHT
    }

    /** Налаштування з уже вибраним кольором. Невідомі шпалери — лишається те, що вибрала людина. */
    fun resolve(context: Context, c: WidgetConfig): WidgetConfig {
        if (!c.autoColor || !c.theme.transparent || c.style.ownColors) return c
        return c.copy(theme = if (isLight(colors(context) ?: return c)) Theme.WALLPAPER_DARK else Theme.WALLPAPER)
    }

    fun onProcessStart(context: Context) { if (isUsed(context)) WidgetUpdater.updateAll(context, force = false) }

    private var isListening = false

    /** Стежить за зміною шпалер, якщо автоколір комусь потрібен. */
    fun watch(context: Context) {
        val app = context.applicationContext
        if (!isUsed(app)) return
        if (!isListening) runCatching {                  // поки живий наш процес, дізнаємося одразу
            WallpaperManager.getInstance(app).addOnColorsChangedListener({ _, _ -> WidgetUpdater.updateAll(app, force = false) }, Handler(Looper.getMainLooper()))
            isListening = true
        }
        enqueue(app, ExistingWorkPolicy.KEEP)
    }

    internal fun isUsed(context: Context): Boolean {
        val configs = WidgetConfigStore(context)
        return Kind.entries.any { k -> WidgetUpdater.ids(context, k).any { configs.load(it).autoColor } }
    }

    /** Разом зі шпалерами Android 12+ переписує налаштування палітри: на цей запис система й будить роботу. Розкладу немає. */
    internal fun enqueue(context: Context, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<WallpaperWorker>().setConstraints(Constraints.Builder()
            .addContentUriTrigger(Settings.Secure.getUriFor("theme_customization_overlay_packages"), false)
            .setTriggerContentUpdateDelay(1, TimeUnit.SECONDS).setTriggerContentMaxDelay(10, TimeUnit.SECONDS).build()).build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request)
    }

    const val WORK = "wallpaper"
    private const val LIGHT = .4
}

class WallpaperWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        WidgetUpdater.updateAll(applicationContext, force = false)
        if (Wallpaper.isUsed(applicationContext)) Wallpaper.enqueue(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }
}
