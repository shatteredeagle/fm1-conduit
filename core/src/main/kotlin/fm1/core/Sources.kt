package fm1.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** A firmware package published as a GitHub release asset. */
data class ReleaseAsset(val name: String, val url: String, val size: Long?, val sha256: String?, val tag: String)

object GithubRelease {
    /** Accepts "owner/repo" or a github.com URL; returns "owner/repo" or null. */
    fun repoOf(input: String): String? {
        val t = input.trim().removeSuffix("/").removeSuffix(".git")
        Regex("""^(?:https?://github\.com/)?([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)(?:/.*)?$""").matchEntire(t)?.let { return "${it.groupValues[1]}/${it.groupValues[2]}" }
        return null
    }
    fun latestUrl(ownerRepo: String) = "https://api.github.com/repos/$ownerRepo/releases/latest"

    /** `.fwsc` assets of a release; the API's "digest" ("sha256:...") is used when present. */
    fun parse(text: String): List<ReleaseAsset> {
        val root = Json.parseToJsonElement(text).jsonObject
        val tag = (root["tag_name"] as? JsonPrimitive)?.contentOrNull ?: ""
        return (root["assets"] as? JsonArray).orEmpty().mapNotNull { a ->
            val o = a as? JsonObject ?: return@mapNotNull null
            val name = (o["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            if (!name.endsWith(".fwsc", ignoreCase = true)) return@mapNotNull null
            val url = (o["browser_download_url"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val digest = (o["digest"] as? JsonPrimitive)?.contentOrNull?.removePrefix("sha256:")?.takeIf { Regex("[0-9a-f]{64}").matches(it) }
            ReleaseAsset(name, url, (o["size"] as? JsonPrimitive)?.longOrNull, digest, tag)
        }
    }
}

@Serializable
data class AppFeed(val version: String, val versionCode: Int, val url: String, val sha256: String, val size: Long? = null, val notes: String = "")

/** Conduit's own updates: a small JSON feed {version, versionCode, url, sha256, size?, notes?}. */
object SelfUpdate {
    private val json = Json { ignoreUnknownKeys = true }
    fun parse(text: String): AppFeed = json.decodeFromString(text)
    fun isNewer(currentVersionCode: Int, feed: AppFeed) = feed.versionCode > currentVersionCode
    fun validFeedUrl(url: String) = UrlPolicy.allowed(url)

    /** Resolve a possibly relative APK url against the feed url. */
    fun apkUrl(feedUrl: String, feed: AppFeed): String = java.net.URI(feedUrl).resolve(feed.url).toString()
}
