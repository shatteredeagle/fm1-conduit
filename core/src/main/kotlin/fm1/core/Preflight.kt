package fm1.core

enum class Severity { BLOCK, WARN, INFO }
data class Problem(val severity: Severity, val code: String, val message: String)

const val POWER_ADVICE = "Make sure the FM-1 itself is charged, or plug it into its own USB power: it can be on a charger and connected to the phone at the same time. " +
    "Don't unplug anything during the write (about a minute); a cut can leave the FM-1 dark."

/** The phone is the other thing that must not die mid-write. */
object PhonePower {
    fun check(levelPercent: Int, plugged: Boolean): List<Problem> = when {
        levelPercent < 10 && !plugged -> listOf(Problem(Severity.BLOCK, "phone-battery",
            "The phone battery is at $levelPercent% and not charging. Charge it before flashing: a phone that dies mid-write can leave the FM-1 unresponsive."))
        levelPercent < 20 -> listOf(Problem(Severity.WARN, "phone-battery-low",
            "The phone battery is at $levelPercent%${if (plugged) " (charging)" else " and not charging"}. Charge it above 20% first if you can: a phone that dies mid-write can leave the FM-1 unresponsive."))
        else -> emptyList()
    }
}

object Preflight {
    private val STOCK = Regex("""FM-1_01[0-6]""")
    fun isStockProduct(product: String) = STOCK.matches(product)

    /**
     * Safety checks before writing anything. [current] is the identity the unit reports now (null = not read);
     * [jedecId] is the flash chip ID if the running firmware reported it (null = unknown); [chipClass] is the
     * catalog's chip compatibility tag for the package ("old", "new" or "any").
     */
    fun check(current: Identity?, pkg: FirmwarePackage, chipClass: String = "any", jedecId: Int? = null, mboot: MbootInfo? = null): List<Problem> {
        val out = ArrayList<Problem>()
        if (current == null) {
            out += Problem(Severity.BLOCK, "no-device", "No FM-1 found. Connect it over USB and turn it on.")
            return out
        }
        if (current.isLoader && mboot != null) {
            out += Problem(Severity.INFO, "mboot-mode", "m-bootloader ${mboot.version} is waiting for firmware. This installs the package and keeps m-bootloader: unlike an official update it does not replace the boot area.")
            out += Problem(Severity.WARN, "power", POWER_ADVICE)
            return out
        }
        if (current.isLoader) {
            out += Problem(Severity.INFO, "resume", "FM-1 is in update mode (an interrupted install). This will finish it with the chosen package.")
            if (!isStockProduct(pkg.product))
                out += Problem(Severity.WARN, "loader-pairing", "Use the same firmware that was interrupted. Only stock V15 is known to work with any update loader.")
            out += Problem(Severity.WARN, "power", POWER_ADVICE)
            return out
        }
        if (current.model != pkg.model) {
            out += Problem(Severity.BLOCK, "wrong-model", "This package is for ${pkg.model}, but the connected unit reports ${current.text}.")
        }
        if (current.text.startsWith("FM-1_8")) {
            out += Problem(Severity.BLOCK, "fm1-open", "The unit runs M-VAVE's FM1 Open, which only accepts its own updater. Use the FM1 Open workbench to return to stock V15 first.")
        } else if (!current.isStock && !isStockProduct(pkg.product)) {
            out += Problem(Severity.BLOCK, "custom-over-custom", "Installing one custom firmware straight over another has bricked units. Install stock V15 first, then this firmware.")
        }
        if (current.text == pkg.product) {
            out += Problem(Severity.WARN, "same-version", "The unit already reports ${pkg.product}. The firmware or loader may refuse a repeat install.")
        }
        if (jedecId == 0xB36014 && chipClass == "old") {
            out += Problem(Severity.BLOCK, "chip", "This firmware only knows the first FM-1s' flash chip (0x856014); on your unit's newer chip (0xB36014) it would not write the flash, so saves and later updates would fail.")
        } else if (jedecId == null && chipClass == "old") {
            out += Problem(Severity.WARN, "chip-unknown", "This firmware only knows the first FM-1s' flash chip, and your unit's chip could not be read. On newer FM-1s (chip 0xB36014) it does not write the flash: saves vanish and updates fail. You can recover with OCT− held at power-on, then install another firmware or V15.")
        }
        out += Problem(Severity.WARN, "power", POWER_ADVICE)
        return out
    }
    /**
     * m-bootloader's package holds no firmware, only its own installer, which M-VAVE's updater stores and the bootloader then runs.
     * So the unit must run firmware M-VAVE's updater can update: stock V15 here. Felucca-family firmware stores only its own updaters.
     */
    fun checkBootloader(current: Identity?, pkg: FirmwarePackage, mboot: MbootInfo? = null): List<Problem> {
        val out = ArrayList<Problem>()
        if (current == null) return listOf(Problem(Severity.BLOCK, "no-device", "No FM-1 found. Connect it over USB and turn it on."))
        if (current.isLoader && mboot != null) return listOf(Problem(Severity.BLOCK, "mboot-running",
            "m-bootloader ${mboot.version} is already running (its MIDI mode). Switch the FM-1 off and on, then install stock V15 first if you want a different version."))
        if (current.isLoader) return listOf(Problem(Severity.BLOCK, "in-update-mode",
            "The FM-1 is in update mode. Finish or cancel that first: power it off and on once, then try again."))
        if (current.model != pkg.model) out += Problem(Severity.BLOCK, "wrong-model", "This package is for ${pkg.model}, but the connected unit reports ${current.text}.")
        if (!current.isStock) out += Problem(Severity.BLOCK, "needs-stock",
            "The unit runs ${current.text}. The bootloader installs through M-VAVE's own updater, which other firmware does not use. Install stock V15 first, then the bootloader.")
        out += Problem(Severity.WARN, "boot-area", "This writes the unit's boot area, which no other Conduit action does. If it ever fails, the unit can only be recovered from a computer (M-Flasher) or with a USB_KEY dongle.")
        out += Problem(Severity.WARN, "no-flash-backup", "Conduit cannot take a full flash backup. Make one with M-Flasher on a computer first if you can.")
        out += Problem(Severity.INFO, "after", Bootloader.AFTER_NOTE)
        out += Problem(Severity.WARN, "power", POWER_ADVICE)
        return out
    }
    fun blocked(p: List<Problem>) = p.any { it.severity == Severity.BLOCK }
}
