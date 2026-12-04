package fm1.conduit

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Keeps the process alive and shows progress while a firmware write is running, so Android does not kill the app
 * (and cut the write) if the user switches away or the screen turns off.
 */
class InstallService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel(this)
        val n = build(this, "Installing firmware", "Keep the FM-1 connected", null)
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ID, n)
        return START_NOT_STICKY
    }

    companion object {
        private const val ID = 7
        private const val CHANNEL = Notifications.CH_INSTALL

        private fun ensureChannel(c: Context) = Notifications.ensureChannels(c)

        private fun build(c: Context, title: String, text: String, frac: Float?): Notification {
            val open = android.app.PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
            return Notification.Builder(c, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_upload).setContentTitle(title).setContentText(text)
                .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
                .apply { if (frac != null) setProgress(1000, (frac * 1000).toInt(), false) else setProgress(0, 0, true) }.build()
        }

        fun start(c: Context) { runCatching { c.startForegroundService(Intent(c, InstallService::class.java)) } }
        fun stop(c: Context) { runCatching { c.stopService(Intent(c, InstallService::class.java)) } }
        fun update(c: Context, text: String, frac: Float?) {
            runCatching { c.getSystemService(NotificationManager::class.java).notify(ID, build(c, "Installing firmware", text, frac)) }
        }
    }
}
