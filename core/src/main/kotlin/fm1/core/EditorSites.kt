package fm1.core

import java.net.URI

/**
 * Which web pages may run as a firmware editor with access to the unit's MIDI port. The editor address in the firmware list is
 * third-party data, so it is never trusted on its own: only a built-in list of vetted pages opens straight away; any other
 * https site opens only after the user has confirmed that exact host once.
 */
object EditorSites {
    /** host + path prefix of editors that were checked by hand (GR!MM, SLOOP, JIANT FM). */
    private val VETTED = listOf("grimmbient.github.io/grimm/", "isod89.github.io/sloop-fm1/", "juanjiant-bit.github.io/JIANT/")

    /** A well-formed https address with no user info, a default port and a real host name; null for anything else. */
    fun parse(url: String?): URI? {
        if (url.isNullOrBlank() || url.length > 300) return null
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val host = u.host?.lowercase() ?: return null
        if (u.scheme != "https" || u.userInfo != null || (u.port != -1 && u.port != 443)) return null
        if (!host.contains('.') || host.endsWith(".") || host.any { !(it.isLetterOrDigit() || it == '.' || it == '-') }) return null
        if (host.split('.').all { p -> p.isNotEmpty() && p.all { it.isDigit() } }) return null      // IPv4 literal
        return u
    }

    fun host(url: String?): String? = parse(url)?.host?.lowercase()

    fun isVetted(url: String?): Boolean {
        val u = parse(url) ?: return false
        val key = u.host.lowercase() + (u.rawPath ?: "")
        return VETTED.any { key.startsWith(it, ignoreCase = true) }
    }
}
