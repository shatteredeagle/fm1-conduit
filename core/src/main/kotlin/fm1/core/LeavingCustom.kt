package fm1.core

import fm1.core.backup.GrimmBackup

/** The warning shown before an install replaces a running custom firmware. Pure, so it can be tested. */
object LeavingCustom {
    const val CODE = "leaving-custom"

    /** True when installing anything over [current] throws away a custom firmware's own saved data. */
    fun applies(current: Identity?): Boolean =
        current != null && !current.isLoader && !Preflight.isStockProduct(current.text) && !current.text.startsWith("FM-1_8")

    /** Conduit can read GR!MM's data back off the unit; for the other firmwares the maker's editor is the only backup. */
    fun hasConduitBackup(current: Identity?): Boolean = current?.text == GrimmBackup.IDENTITY

    /** The name of the firmware the unit runs: the catalog entry whose product matches, else the raw identity. */
    fun firmwareName(identity: String, entries: List<CatalogEntry>): String =
        entries.firstOrNull { it.product == identity }?.name ?: identity

    fun problem(current: Identity?, entries: List<CatalogEntry>): Problem? {
        if (current == null || !applies(current)) return null
        val name = firmwareName(current.text, entries)
        val backup = if (hasConduitBackup(current)) "Use Back up first below to save a copy before you go."
            else "Use the Backup tab in the maker's own editor (Open the editor, on Home) to save your work first."
        return Problem(Severity.WARN, CODE,
            "The unit is running $name. The next firmware cannot read the sounds, songs and settings $name saved, so they may be lost or look scrambled. " +
            "Stock V15 may then show garbled preset names; Restore factory voices on Home fixes that. $backup")
    }
}
