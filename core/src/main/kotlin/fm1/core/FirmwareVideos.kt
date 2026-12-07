package fm1.core

import kotlinx.serialization.json.*

/** One short lesson video. Only the YouTube id is stored; the video itself always streams from YouTube. */
data class VideoLesson(val id: String, val title: String, val length: String?, val by: String? = null)

/** A maker's lessons for one firmware. [firmwareIds] are catalog ids. */
data class VideoSet(val firmwareIds: List<String>, val maker: String, val title: String, val playlist: String?, val lessons: List<VideoLesson>)

object FirmwareVideos {
    private val ID = Regex("^[A-Za-z0-9_-]{11}$")

    /** Hand-picked list (assets/firmware_videos.json). A bad entry is dropped, never the whole file. */
    fun parse(text: String): List<VideoSet> = runCatching {
        Json.parseToJsonElement(text).jsonObject["sets"]!!.jsonArray.mapNotNull { s ->
            val o = s.jsonObject
            val ids = o["firmware"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.lowercase() } ?: return@mapNotNull null
            val lessons = o["lessons"]?.jsonArray?.mapNotNull { l ->
                val lo = l.jsonObject
                val id = lo["id"]?.jsonPrimitive?.contentOrNull?.takeIf { ID.matches(it) } ?: return@mapNotNull null
                VideoLesson(id, lo["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null, lo["length"]?.jsonPrimitive?.contentOrNull, lo["by"]?.jsonPrimitive?.contentOrNull)
            }.orEmpty()
            if (ids.isEmpty() || lessons.isEmpty()) return@mapNotNull null
            VideoSet(ids, o["maker"]?.jsonPrimitive?.contentOrNull ?: "", o["title"]?.jsonPrimitive?.contentOrNull ?: "Video lessons",
                o["playlist"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("https://www.youtube.com/") }, lessons)
        }
    }.getOrDefault(emptyList())

    fun forFirmware(sets: List<VideoSet>, catalogId: String): VideoSet? = forFirmwareAll(sets, catalogId).firstOrNull()

    /** Every set for a firmware, in file order: the maker's own first, then community ones. */
    fun forFirmwareAll(sets: List<VideoSet>, catalogId: String): List<VideoSet> = sets.filter { catalogId.lowercase() in it.firmwareIds }

    /** The 11-character id from a watch, share or embed link; null for anything that is not a YouTube video link. */
    fun youtubeId(url: String?): String? {
        val u = url?.trim() ?: return null
        val m = Regex("^https://(?:www\\.|m\\.)?(?:youtube\\.com/(?:watch\\?(?:[^#]*&)?v=|embed/|shorts/)|youtu\\.be/)([A-Za-z0-9_-]{11})(?:[?&#/].*)?$").find(u)
        return m?.groupValues?.get(1)
    }

    /** The player page: YouTube's own iframe, nothing else. The id is validated, so it is safe to place in the page. */
    fun embedUrl(id: String): String? =
        if (ID.matches(id)) "https://www.youtube-nocookie.com/embed/$id?rel=0&playsinline=1&modestbranding=1" else null
}
