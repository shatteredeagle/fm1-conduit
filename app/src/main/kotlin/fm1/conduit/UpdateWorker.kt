package fm1.conduit

import android.content.Context
import androidx.work.*
import fm1.core.*
import java.io.File
import java.util.concurrent.TimeUnit

/** Daily check: newer build of the firmware you installed, and (if a feed is configured) a newer Conduit. */
class UpdateWorker(private val ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val prefs = ctx.getSharedPreferences("conduit", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("alerts", true)) return Result.success()
        // The catalog repository fetches at most once a day, so this respects the catalog's terms.
        val catalog = runCatching { CatalogRepository(File(ctx.filesDir, "catalog.json")).load() }.getOrNull()
        if (catalog != null) {
            val ups = UpdateCheck.available(InstallHistory(File(ctx.filesDir, "history.json")).all(), catalog)
            if (ups.isNotEmpty()) {
                val key = ups.joinToString { (it.latest?.sha256 ?: "removed") + it.record.sha256 }
                if (prefs.getString("notified_fw", "") != key) {
                    Notifications.updateAlert(ctx, 20, "Firmware update", ups.joinToString("\n") { it.text })
                    prefs.edit().putString("notified_fw", key).apply()
                }
            }
        }
        val feedUrl = prefs.getString("feed_url", "").orEmpty()
        if (feedUrl.isNotBlank() && SelfUpdate.validFeedUrl(feedUrl)) runCatching {
            val feed = SelfUpdate.parse(Http.getText(feedUrl))
            if (SelfUpdate.isNewer(SelfUpdater.currentVersionCode(ctx), feed) && prefs.getInt("notified_app", 0) != feed.versionCode) {
                Notifications.updateAlert(ctx, 21, "FM-1 Conduit ${feed.version} is available", feed.notes.ifBlank { "Open the app to update." })
                prefs.edit().putInt("notified_app", feed.versionCode).apply()
            }
        }
        return Result.success()
    }

    companion object {
        fun schedule(c: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(c)
            if (!enabled) { wm.cancelUniqueWork("update-check"); return }
            wm.enqueueUniquePeriodicWork("update-check", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<UpdateWorker>(24, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        }
    }
}
