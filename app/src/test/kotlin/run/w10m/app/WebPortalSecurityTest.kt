package run.w10m.app

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPortalSecurityTest {
    @Test
    fun deniesApiRequestsWithoutValidTokenWhenLanEnabled() {
        val token = WebPortal.generateToken()
        assertTrue(token.length == 48)

        // Missing or wrong token on /api/* must be rejected (401)
        assertFalse(WebPortal.checkRequestAccess(true, "/api/info", token, emptyMap(), emptyMap()))
        assertFalse(WebPortal.checkRequestAccess(true, "/api/files", token, emptyMap(), mapOf("dir" to "Downloads")))
        assertFalse(WebPortal.checkRequestAccess(true, "/api/upload", token, mapOf("x-windroid-token" to "wrong"), emptyMap()))
        assertFalse(WebPortal.checkRequestAccess(true, "/api/download", token, emptyMap(), mapOf("token" to "")))

        // Bootstrap HTML shell (/ and /index.html) loads so JS can read ?token= from window.location.search
        assertTrue(WebPortal.checkRequestAccess(true, "/", token, emptyMap(), emptyMap()))
        assertTrue(WebPortal.checkRequestAccess(true, "/index.html", token, emptyMap(), emptyMap()))

        // Valid token via X-WinDroid-Token, Authorization: Bearer, or ?token= is accepted
        assertTrue(WebPortal.checkRequestAccess(true, "/api/info", token, mapOf("x-windroid-token" to token), emptyMap()))
        assertTrue(WebPortal.checkRequestAccess(true, "/api/files", token, mapOf("authorization" to "Bearer $token"), emptyMap()))
        assertTrue(WebPortal.checkRequestAccess(true, "/api/download", token, emptyMap(), mapOf("token" to token)))

        // Localhost-only mode (LAN disabled) does not require a LAN token
        assertTrue(WebPortal.checkRequestAccess(false, "/api/info", "", emptyMap(), emptyMap()))
    }

    @Test
    fun formatsPortalUrlWithTokenOnlyWhenLanEnabled() {
        assertEquals("http://127.0.0.1:8080", WebPortal.formatPortalUrl("127.0.0.1", 8080, false, ""))
        assertEquals(
            "http://192.168.1.42:8080/?token=abc123",
            WebPortal.formatPortalUrl("192.168.1.42", 8080, true, "abc123"),
        )
    }

    @Test
    fun blocksPathTraversalOnFilesystemAndRelativeStrings() {
        val tempRoot = Files.createTempDirectory("windroid_portal_test").toFile()
        try {
            File(tempRoot, "Downloads").mkdirs()

            assertNull(WebPortal.resolveSafeChild(tempRoot, "../etc/passwd"))
            assertNull(WebPortal.resolveSafeChild(tempRoot, "Downloads/../../secret"))
            assertNull(WebPortal.resolveSafeChild(tempRoot, "..\\Windows\\System32"))
            assertNull(WebPortal.resolveSafeChild(tempRoot, "/etc/passwd"))
            assertNull(WebPortal.resolveSafeChild(tempRoot, "C:/Windows/System32"))
            assertNull(WebPortal.resolveSafeChild(tempRoot, "Downloads/file.txt\u0000.jpg"))

            assertEquals(tempRoot.canonicalFile, WebPortal.resolveSafeChild(tempRoot, "")?.canonicalFile)
            val validNested = WebPortal.resolveSafeChild(tempRoot, "Downloads/docs/file.txt")
            assertNotNull(validNested)
            assertTrue(validNested!!.canonicalPath.startsWith(tempRoot.canonicalPath))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun sanitizesFileNamesRejectingOnlyExactDotAndDotDot() {
        assertNull(WebPortal.sanitizeFileName(""))
        assertNull(WebPortal.sanitizeFileName("   "))
        assertNull(WebPortal.sanitizeFileName("."))
        assertNull(WebPortal.sanitizeFileName(".."))
        assertNull(WebPortal.sanitizeFileName("dir/.."))
        assertNull(WebPortal.sanitizeFileName("dir\\."))
        assertNull(WebPortal.sanitizeFileName("file\u0000.appx"))

        // Multi-dot filenames must be allowed
        assertEquals("app..v2.zip", WebPortal.sanitizeFileName("app..v2.zip"))
        assertEquals("release...1.0.appxbundle", WebPortal.sanitizeFileName("release...1.0.appxbundle"))
        assertEquals("photo.jpg", WebPortal.sanitizeFileName("../../photo.jpg"))
        assertEquals("app.appx", WebPortal.sanitizeFileName("C:\\temp\\app.appx"))
    }

    @Test
    fun embeddedHtmlReadsQueryTokenAndSendsHeaderOnEveryFetch() {
        val html = WebPortal.HTML_PAGE
        assertTrue(html.contains("URLSearchParams(window.location.search).get('token')"))
        assertTrue(html.contains("h['X-WinDroid-Token']=portalToken"))
        assertFalse(html.contains("await fetch("))
    }
}
