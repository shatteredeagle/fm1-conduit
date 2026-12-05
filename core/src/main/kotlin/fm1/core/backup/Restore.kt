package fm1.core.backup

import fm1.core.Transport

sealed interface RestoreResult {
    /** Everything written and read back equal. [summary] is a plain-words line for the user. */
    data class Done(val summary: String, val written: Int, val skipped: Int) : RestoreResult
    /** Nothing was written. */
    data class Refused(val message: String) : RestoreResult
    /** Writing started. [partial] says some objects were already replaced; the safety backup can bring the old state back. */
    data class Failed(val message: String, val partial: Boolean) : RestoreResult
}

/**
 * Writes a Conduit backup back to a unit. HARD RULES (see vault specs/backup-restore-protocol-spec.md): same firmware family only;
 * the caller must supply a safety backup of what is on the unit now (taken moments before) and nothing is written without it;
 * each object is read back and compared after it is written; any failure aborts the open write and stops.
 */
object GrimmRestore {
    /** CONTRACT STUB: the restore agent replaces this body. [safety] is the fresh backup of the unit as it is now. */
    suspend fun restore(
        transport: Transport, file: BackupFile, safety: BackupFile,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): RestoreResult = RestoreResult.Refused("Restore is not built yet.")
}
