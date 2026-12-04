package fm1.conduit

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

object Notifications {
    const val CH_INSTALL = "install"
    private const val CH_RESULT = "install-result"
    private const val CH_UPDATES = "updates"

    fun ensureChannels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_INSTALL, "Firmware install", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_RESULT, "Install results", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_UPDATES, "Update alerts", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun open(c: Context) = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun post(c: Context, channel: String, id: Int, title: String, text: String) {
        ensureChannels(c)
        runCatching {
            c.getSystemService(NotificationManager::class.java).notify(id, android.app.Notification.Builder(c, channel)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done).setContentTitle(title).setContentText(text)
                .setStyle(android.app.Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(open(c)).build())
        }
    }

    /** Shown when an install ends while the app may be in the background. */
    fun installResult(c: Context, title: String, text: String) = post(c, CH_RESULT, 8, title, text)
    fun updateAlert(c: Context, id: Int, title: String, text: String) = post(c, CH_UPDATES, id, title, text)
}
