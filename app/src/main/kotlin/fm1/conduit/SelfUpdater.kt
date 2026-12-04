package fm1.conduit

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import java.io.File

/** Installs a downloaded, hash-verified Conduit APK through Android's PackageInstaller (the user confirms). */
object SelfUpdater {
    fun currentVersionCode(c: Context): Int =
        runCatching { c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode.toInt() }.getOrDefault(0)

    fun versionName(c: Context): String = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() ?: "?"

    /** Returns an error message, or null if the system confirmation screen was started. */
    fun install(c: Context, apk: File): String? {
        if (!c.packageManager.canRequestPackageInstalls()) {
            c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return "Allow FM-1 Conduit to install apps in the settings screen that just opened, then try again."
        }
        return runCatching {
            val pi = c.packageManager.packageInstaller
            val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
            try { pi.openSession(id).use { s ->
                apk.inputStream().use { ins -> s.openWrite("conduit.apk", 0, apk.length()).use { out -> ins.copyTo(out); s.fsync(out) } }
                val i = Intent(c, AppInstallReceiver::class.java).setPackage(c.packageName)
                s.commit(PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT).intentSender)
            } } catch (e: Exception) { runCatching { pi.abandonSession(id) }; throw e }
            null
        }.getOrElse { "Could not start the update: ${it.message}" }
    }
}

class AppInstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { c.startActivity(it) }
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}   // done, or the user said no
            else -> Notifications.installResult(c, "Conduit update failed", i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "The system installer refused the update.")
        }
    }
}
