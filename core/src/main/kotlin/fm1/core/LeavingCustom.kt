package fm1.core

import fm1.core.backup.Backups

/** The warning shown before an install replaces a running custom firmware. Pure, so it can be tested. */
object LeavingCustom {
    const val CODE = "leaving-custom"

    /** True when installing anything over [current] throws away a custom firmware's own saved data. */
    fun applies(current: Identity?): Boolean =
        current != null && !current.isLoader && !Preflight.isStockProduct(current.text) && !current.text.startsWith("FM-1_8")

    /** Conduit can read GR!MM, JIANT and SLOOP data off the unit; for the other firmwares the maker's editor is the only backup. */
    fun hasConduitBackup(current: Identity?): Boolean = Backups.supports(current?.text)

    /**
     * The name of the firmware the unit runs. Several firmwares can share one base identity (SLOOP, Hortator, FMDj all report FM-1_900),
     * so a name is only used when it is unambiguous: exactly one catalog entry has this product, or the one Conduit installed last does.
     */
    fun firmwareName(identity: String, entries: List<CatalogEntry>, installedEntryId: String? = null): String {
        val matches = entries.filter { it.product == identity }
        matches.singleOrNull()?.let { return it.name }
        matches.firstOrNull { it.id == installedEntryId }?.let { return it.name }
        return if (matches.size > 1) "a custom firmware ($identity)" else identity
    }

    fun problem(current: Identity?, entries: List<CatalogEntry>, installedEntryId: String? = null): Problem? {
        if (current == null || !applies(current)) return null
        val name = firmwareName(current.text, entries, installedEntryId)
        val backup = if (hasConduitBackup(current)) "Use Back up first below to save a copy before you go."
            else "Use the Backup tab in the maker's own editor (Open the editor, on Home) to save your work first."
        return Problem(Severity.WARN, CODE,
            "The unit is running $name. The next firmware cannot read the sounds, songs and settings $name saved, so they may be lost or look scrambled. " +
            "Stock V15 may then show garbled preset names; Restore factory voices on Home fixes that. $backup")
    }
}
