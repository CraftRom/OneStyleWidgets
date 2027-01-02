package ua.onestyle.widgets

import android.app.Application
import android.os.Handler
import android.os.Looper
import ua.onestyle.widgets.widget.Wallpaper

/**
 * Процес могла розбудити саме зміна шпалер. Якщо до того його вбили, WorkManager під час старту скасовує роботу й планує
 * її знову, і сигнал губиться. Тому після кожного старту звіряємо колір самі: без автокольору це одне читання налаштувань.
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Handler(Looper.getMainLooper()).post { Wallpaper.onProcessStart(this) }
    }
}
