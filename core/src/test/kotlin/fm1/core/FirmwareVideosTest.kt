package fm1.core

import java.io.File
import kotlin.test.*

class FirmwareVideosTest {
    private val asset = File("../app/src/main/assets/firmware_videos.json")

    @Test fun shippedListParsesAndMatchesGhoulbox() {
        val sets = FirmwareVideos.parse(asset.readText())
        val s = assertNotNull(FirmwareVideos.forFirmware(sets, "GhoulBox"))
        assertEquals(15, s.lessons.size)
        assertTrue(s.lessons.all { FirmwareVideos.embedUrl(it.id) != null })
        assertEquals(s.lessons.size, s.lessons.map { it.id }.toSet().size)
        assertNull(FirmwareVideos.forFirmware(sets, "felucca"))
        assertEquals(2, FirmwareVideos.forFirmwareAll(sets, "grimm").size)
        assertEquals("Getting started with the FM-1", assertNotNull(FirmwareVideos.forFirmware(sets, "general")).title)
        assertTrue(FirmwareVideos.forFirmwareAll(sets, "melodee").single().lessons.all { it.by != null })
        assertEquals(listOf(2, 1, 3, 22), listOf("jiant", "grimm", "mutable", "skiff").map { assertNotNull(FirmwareVideos.forFirmware(sets, it)).lessons.size })
        assertEquals(sets.flatMap { it.lessons }.size, sets.flatMap { it.lessons }.map { it.id }.toSet().size)
    }

    @Test fun badEntriesAreDroppedNotTheFile() {
        val sets = FirmwareVideos.parse("""{"sets":[
          {"firmware":["a"],"title":"t","lessons":[{"id":"BbtTWN4nW50","title":"ok"},{"id":"bad id","title":"x"},{"id":"BbtTWN4nW51"}]},
          {"firmware":[],"lessons":[{"id":"BbtTWN4nW50","title":"no firmware"}]},
          {"firmware":["b"],"lessons":[]}]}""")
        assertEquals(1, sets.size)
        assertEquals(listOf("BbtTWN4nW50"), sets[0].lessons.map { it.id })
        assertTrue(FirmwareVideos.parse("not json").isEmpty())
    }

    @Test fun youtubeLinksYieldAnIdAndNothingElse() {
        val id = "BbtTWN4nW50"
        for (u in listOf("https://www.youtube.com/watch?v=$id", "https://www.youtube.com/watch?v=$id&list=PLx&pp=8AUB", "https://youtu.be/$id", "https://m.youtube.com/watch?feature=x&v=$id", "https://www.youtube.com/embed/$id"))
            assertEquals(id, FirmwareVideos.youtubeId(u), u)
        for (u in listOf(null, "", "http://www.youtube.com/watch?v=$id", "https://evil.example/watch?v=$id", "https://www.youtube.com.evil.example/watch?v=$id",
            "https://www.youtube.com/playlist?list=PLx", "https://www.youtube.com/watch?v=short"))
            assertNull(FirmwareVideos.youtubeId(u), u)
    }

    @Test fun embedUrlRefusesAnythingButAnId() {
        assertNotNull(FirmwareVideos.embedUrl("BbtTWN4nW50"))
        assertNull(FirmwareVideos.embedUrl("x\"><script>"))
        assertNull(FirmwareVideos.embedUrl("BbtTWN4nW50/../x"))
    }
}
