package ua.onestyle.widgets

import android.app.WallpaperColors
import android.graphics.Color
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.onestyle.widgets.data.Kind
import ua.onestyle.widgets.data.Style
import ua.onestyle.widgets.data.Theme
import ua.onestyle.widgets.data.WidgetConfig
import ua.onestyle.widgets.data.WidgetConfigStore
import ua.onestyle.widgets.widget.Wallpaper
import ua.onestyle.widgets.widget.WallpaperWorker
import ua.onestyle.widgets.widget.WidgetUpdater

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31, 36], qualifiers = UK)
class WallpaperTest {
    private val real = Wallpaper.colors
    @Before fun setUp() = WorkManagerTestInitHelper.initializeTestWorkManager(app)
    @After fun tearDown() { Wallpaper.colors = real }

    private fun paper(primary: String, secondary: String? = null) { val c = WallpaperColors(Color.valueOf(Color.parseColor(primary)), secondary?.let { Color.valueOf(Color.parseColor(it)) }, null, 0); Wallpaper.colors = { c } }
    private fun theme(c: WidgetConfig) = Wallpaper.resolve(app, c).theme
    private val auto = WidgetConfig(autoColor = true)

    @Test fun colorFollowsWallpaper() {
        for ((color, light) in listOf("#FFFFFF" to true, "#F2E9DC" to true, "#CFE3F5" to true, "#000000" to false, "#4A6A8C" to false, "#5E7F9E" to false, "#808080" to false, "#B22222" to false)) {
            paper(color); assertEquals(color, if (light) Theme.WALLPAPER_DARK else Theme.WALLPAPER, theme(auto))
            assertEquals(color, if (light) Theme.WALLPAPER_DARK else Theme.WALLPAPER, theme(auto.copy(theme = Theme.WALLPAPER_DARK)))
        }
        paper("#FFFFFF", "#101010"); assertEquals(Theme.WALLPAPER_DARK, theme(auto)); paper("#202020", "#FFFFFF"); assertEquals(Theme.WALLPAPER, theme(auto))
    }

    @Test fun onlyWhereItMakesSense() {
        paper("#FFFFFF")
        assertEquals(Theme.WALLPAPER, theme(WidgetConfig())); assertEquals(Theme.DARK, theme(auto.copy(theme = Theme.DARK))); assertEquals(Theme.WALLPAPER, theme(auto.copy(style = Style.YELLOW)))
        Wallpaper.colors = { null }; assertEquals(Theme.WALLPAPER_DARK, theme(auto.copy(theme = Theme.WALLPAPER_DARK)))      // живі шпалери мовчать
    }

    /** Роботу скасовано разом із процесом: колір звіряється під час наступного старту. */
    @Test fun lostSignalIsCaughtOnStart() {
        addWidget(Kind.CLOCK, 6); val store = WidgetConfigStore(app); store.save(6, auto)
        paper("#000000"); WidgetUpdater.updateAll(app); assertTrue("WALLPAPER," in store.drawn(6)!!)
        paper("#FFFFFF"); Wallpaper.onProcessStart(app); assertTrue("WALLPAPER_DARK" in store.drawn(6)!!)
    }

    /** Змінили шпалери: робота перемальовує віджет і чекає на наступну зміну. Без автокольору її немає зовсім. */
    @Test fun widgetIsRedrawnWhenWallpaperChanges() {
        fun waiting() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(Wallpaper.WORK).get().count { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
        addWidget(Kind.CLOCK, 5); val store = WidgetConfigStore(app)
        paper("#000000"); WidgetUpdater.updateAll(app); assertEquals(0, waiting())
        store.save(5, auto); WidgetUpdater.updateAll(app); assertEquals(1, waiting())
        WidgetUpdater.updateAll(app); assertEquals(1, waiting())
        assertTrue("WALLPAPER," in store.drawn(5)!!)
        paper("#FFFFFF"); TestListenableWorkerBuilder<WallpaperWorker>(app).build().startWork().get()
        assertTrue(store.drawn(5)!!, "WALLPAPER_DARK" in store.drawn(5)!!)
        assertTrue(waiting() >= 1); assertEquals(Theme.WALLPAPER, store.load(5).theme)                                        // вибір людини не перезаписано
    }
}
