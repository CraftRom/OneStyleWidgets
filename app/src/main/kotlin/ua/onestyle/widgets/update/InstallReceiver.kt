package ua.onestyle.widgets.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat

/** Хід встановлення від системи. Після успіху процес завершується, тож про нього зазвичай уже нікому почути. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Updater.get(context).onSessionResult(
        intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0),
        intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE),
        intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java),
    )
}
