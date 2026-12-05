package fm1.core.backup

import fm1.core.Transport

/** Picks the read-only backup driver for the firmware on the unit. The driver itself still verifies the firmware before reading anything. */
object Backups {
    const val JIANT_IDENTITY = "FM-1_909"
    /** SLOOP shares this base identity with other firmwares (Hortator, FMDj): SloopBackup tells them apart with its own INFO and refuses the rest. */
    const val SLOOP_IDENTITY = "FM-1_900"

    fun supports(identity: String?): Boolean = family(identity) != null
    fun family(identity: String?): String? = when (identity) {
        GrimmBackup.IDENTITY -> "grimm"; JIANT_IDENTITY -> "jiant"; SLOOP_IDENTITY -> "sloop"; else -> null
    }
    fun label(family: String) = when (family) { "grimm" -> "GR!MM"; "jiant" -> "JIANT"; "sloop" -> "SLOOP"; else -> family }

    suspend fun take(transport: Transport, identity: String?, onProgress: (Float, String) -> Unit = { _, _ -> }): BackupResult = when (family(identity)) {
        "grimm" -> GrimmBackup.take(transport, onProgress = onProgress)
        "jiant" -> JiantBackup.take(transport, onProgress = onProgress)
        "sloop" -> SloopBackup.take(transport, onProgress = onProgress)
        else -> BackupResult.Refused("Conduit cannot back up this firmware yet.")
    }
}
