package fm1.core

import kotlin.test.*

class EditorSitesTest {
    @Test fun vettedEditorsAreRecognised() {
        assertTrue(EditorSites.isVetted("https://grimmbient.github.io/grimm/editor.html"))
        assertTrue(EditorSites.isVetted("https://isod89.github.io/sloop-fm1/webapp/editor/"))
        assertTrue(EditorSites.isVetted("https://juanjiant-bit.github.io/JIANT/webapp/editor/"))
    }

    @Test fun lookAlikesAndOtherPathsAreNotVetted() {
        assertFalse(EditorSites.isVetted("https://grimmbient.github.io.evil.com/grimm/editor.html"))
        assertFalse(EditorSites.isVetted("https://evil.com/grimmbient.github.io/grimm/"))
        assertFalse(EditorSites.isVetted("https://grimmbient.github.io/other/"))            // another site of the same GitHub user
        assertFalse(EditorSites.isVetted("https://isod89.github.io/sloop-fm1evil/"))
    }

    @Test fun onlyPlainHttpsHostsParse() {
        assertNotNull(EditorSites.parse("https://example.github.io/x/editor/"))
        listOf("http://example.com/", "https://user@example.com/", "https://user:pw@example.com/", "https://example.com:8443/",
            "https://127.0.0.1/", "https://10.0.0.5/x", "https://localhost/", "javascript:alert(1)", "https://[::1]/", "", "https://exa mple.com/",
            "https://example.com./", "file:///sdcard/x.html", null).forEach { assertNull(EditorSites.parse(it), "$it") }
        assertEquals("example.github.io", EditorSites.host("https://Example.GitHub.io/x"))
    }
}
