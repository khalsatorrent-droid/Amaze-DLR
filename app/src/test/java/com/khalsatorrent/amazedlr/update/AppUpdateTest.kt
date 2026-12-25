package com.khalsatorrent.amazedlr.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateTest {
    private val release = """
        {"tag_name":"v1.10.0","draft":false,"body":"**New: a browser.** Tap a download.\r\n\r\n- **Logins work.** See [the guide](https://a.example).\r\n- Tabs\r\n\r\n---\r\nSHA-256: `ab`",
         "assets":[{"name":"notes.txt","browser_download_url":"https://a.example/notes.txt"},
                   {"name":"AmazeDLR-1.10.0.apk","browser_download_url":"https://a.example/a.apk","size":123,"digest":"sha256:ABCDEF"}]}
    """.trimIndent()

    @Test
    fun readsTheNewVersion() {
        val update = AppUpdate.parse(release, "1.9.3")!!
        assertEquals("1.10.0", update.version)
        assertEquals("https://a.example/a.apk", update.url)
        assertEquals(123L, update.bytes)
        assertEquals("abcdef", update.sha256)
        assertEquals("New: a browser. Tap a download.\n\n• Logins work. See the guide.\n• Tabs", update.notes)
    }

    @Test
    fun ignoresTheInstalledVersionAndReleasesWithoutAnApp() {
        assertNull(AppUpdate.parse(release, "1.10.0"))
        assertNull(AppUpdate.parse("""{"tag_name":"v2.0.0","assets":[]}""", "1.10.0"))
    }

    @Test
    fun comparesNumbersNotText() {
        assertTrue(AppUpdate.isNewer("1.10.0", "1.9.9"))
        assertTrue(AppUpdate.isNewer("2.0", "1.9.9"))
        assertFalse(AppUpdate.isNewer("1.4", "1.4.0"))
        assertFalse(AppUpdate.isNewer("1.3.9", "1.4.0"))
        assertFalse(AppUpdate.isNewer("nightly", "1.4.0"))
    }
}
