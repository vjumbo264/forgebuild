package com.forgebuild.everbrowse.core

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoundFourTest {
    @Test fun crashLoggerStripsSecretsQueriesEmailsAndProfiles() {
        val raw = """
            java.lang.RuntimeException: redirect failed at https://accounts.google.com/o/oauth2/v2/auth?code=4/secret123&state=xyz#access_token=abc
            Custom return: myapp://callback?id_token=eyJhbGciOi&token=tok999
            Cookie: SAPISID=supersecret; SID=anothersecret
            Authorization: Bearer eyJsecret.jwt.token
            User: victor.test@example.com in profile p_0123456789abcdef0123456789abcdef
        """.trimIndent()

        val clean = CrashLogger.sanitize(raw)
        assertFalse(clean.contains("secret123"))
        assertFalse(clean.contains("eyJhbGciOi"))
        assertFalse(clean.contains("tok999"))
        assertFalse(clean.contains("supersecret"))
        assertFalse(clean.contains("eyJsecret"))
        assertFalse(clean.contains("victor.test@example.com"))
        assertFalse(clean.contains("0123456789abcdef0123456789abcdef"))
        assertTrue(clean.contains("?<redacted>"))
        assertTrue(clean.contains("<email>"))
        assertTrue(clean.contains("p_<id>"))
    }

    @Test fun crashLoggerPersistsAndClearsReport() {
        val dir = Files.createTempDirectory("eb-crash").toFile()
        try {
            CrashLogger.install(dir) { "App: 21" }
            CrashLogger.clear()
            assertNull(CrashLogger.lastReport())
            CrashLogger.recordThrowable("FATAL", "main", IllegalStateException("boom https://site.test/cb?code=abc"))
            val report = CrashLogger.lastReport()
            assertNotNull(report)
            assertTrue(report!!.contains("IllegalStateException"))
            assertFalse(report.contains("code=abc"))
            assertTrue(report.contains("App: 21"))
            CrashLogger.clear()
            assertNull(CrashLogger.lastReport())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun externalUrlPolicyClassifiesSchemesAndFallbackSafely() {
        assertEquals(ExternalUrlPolicy.Action.LoadInWebView, ExternalUrlPolicy.classify("https://accounts.google.com/signin"))
        assertEquals(ExternalUrlPolicy.Action.LoadInWebView, ExternalUrlPolicy.classify("blob:https://example.com/123"))
        assertEquals(ExternalUrlPolicy.Action.LoadInWebView, ExternalUrlPolicy.classify("data:text/plain,hello"))
        assertEquals(ExternalUrlPolicy.Action.LoadInWebView, ExternalUrlPolicy.classify("about:blank"))

        val custom = ExternalUrlPolicy.classify("myapp://oauth/callback?code=secret&state=123")
        assertTrue(custom is ExternalUrlPolicy.Action.External)
        assertEquals("myapp", (custom as ExternalUrlPolicy.Action.External).scheme)
        assertEquals("myapp://oauth/callback", ExternalUrlPolicy.displayTarget("myapp://oauth/callback?code=secret&state=123"))

        val intentUri = ExternalUrlPolicy.classify("intent://scan/#Intent;scheme=zxing;package=com.example;end")
        assertTrue(intentUri is ExternalUrlPolicy.Action.External && intentUri.isIntentUri)

        assertTrue(ExternalUrlPolicy.classify("") is ExternalUrlPolicy.Action.Reject)
        assertTrue(ExternalUrlPolicy.classify("not-a-url") is ExternalUrlPolicy.Action.Reject)

        assertEquals("https://example.com/fallback", ExternalUrlPolicy.safeFallbackUrl("https://example.com/fallback"))
        assertNull(ExternalUrlPolicy.safeFallbackUrl("javascript:alert(1)"))
        assertNull(ExternalUrlPolicy.safeFallbackUrl("intent://loop#Intent;end"))
        assertNull(ExternalUrlPolicy.safeShareUrl("file:///etc/passwd"))
        assertEquals("https://example.com", ExternalUrlPolicy.safeShareUrl("https://example.com"))
    }

    @Test fun fileChooserHelperHandlesMultipleSingleCancelAndReattach() {
        // 3 files via clipData preserved in order
        val three = FileChooserHelper.extractSelection(true, listOf("u1", "u2", "u3"), null)
        assertEquals(listOf("u1", "u2", "u3"), three)

        // Single file via data fallback
        val one = FileChooserHelper.extractSelection(true, emptyList(), "single")
        assertEquals(listOf("single"), one)

        // Cancel returns null even if data present
        assertNull(FileChooserHelper.extractSelection(false, listOf("u1"), "single"))

        // Empty OK returns null
        assertNull(FileChooserHelper.extractSelection(true, emptyList(), null))

        // Capture fallback
        assertEquals(listOf("cam"), FileChooserHelper.extractSelection(true, emptyList(), null, "cam"))

        // Second attach after cancel works
        assertEquals(listOf("a", "b"), FileChooserHelper.extractSelection(true, listOf("a", "b"), null))

        // Accept types normalization & capture kinds
        assertEquals(listOf("image/jpeg", "application/pdf", "image/*"), FileChooserHelper.normalizeAcceptTypes(arrayOf(".jpg,.PDF", "image/*")))
        assertEquals(FileChooserHelper.CaptureKind.IMAGE, FileChooserHelper.captureKind(true, arrayOf("image/*")))
        assertEquals(FileChooserHelper.CaptureKind.VIDEO, FileChooserHelper.captureKind(true, arrayOf("video/mp4")))
        assertEquals(FileChooserHelper.CaptureKind.AUDIO, FileChooserHelper.captureKind(true, arrayOf("audio/*")))
        assertEquals(FileChooserHelper.CaptureKind.NONE, FileChooserHelper.captureKind(false, arrayOf("image/*")))
        assertTrue(FileChooserHelper.isMultiple(FileChooserHelper.MODE_OPEN_MULTIPLE))
        assertTrue(FileChooserHelper.isFolderMode(FileChooserHelper.MODE_OPEN_FOLDER))
    }

    @Test fun insetsLayoutPreventsKeyboardGapAndCoveredStrip() {
        // Gesture nav, keyboard closed
        assertEquals(InsetsLayout.BottomChrome(showBottomBar = true, bottomPaddingPx = 0),
            InsetsLayout.compute(imeBottomPx = 0, navBarBottomPx = 48, editingAddress = false, fullscreen = false))

        // Gesture nav, keyboard open -> bar hidden, bottom padding == exact IME height (no nav double count!)
        assertEquals(InsetsLayout.BottomChrome(showBottomBar = false, bottomPaddingPx = 800),
            InsetsLayout.compute(imeBottomPx = 800, navBarBottomPx = 48, editingAddress = false, fullscreen = false))

        // 3-button nav, keyboard open -> bar hidden, bottom padding == exact IME height
        assertEquals(InsetsLayout.BottomChrome(showBottomBar = false, bottomPaddingPx = 840),
            InsetsLayout.compute(imeBottomPx = 840, navBarBottomPx = 126, editingAddress = false, fullscreen = false))

        // Editing address bar with keyboard closed
        assertEquals(InsetsLayout.BottomChrome(showBottomBar = false, bottomPaddingPx = 126),
            InsetsLayout.compute(imeBottomPx = 0, navBarBottomPx = 126, editingAddress = true, fullscreen = false))

        // Fullscreen video hides bar
        assertEquals(InsetsLayout.BottomChrome(showBottomBar = false, bottomPaddingPx = 0),
            InsetsLayout.compute(imeBottomPx = 0, navBarBottomPx = 126, editingAddress = false, fullscreen = true))

        // Sheet bottom padding takes max, never sum
        assertEquals(840, InsetsLayout.sheetBottomPaddingPx(840, 126))
        assertEquals(126, InsetsLayout.sheetBottomPaddingPx(0, 126))
    }

    @Test fun dataUrlDecoderDecodesBase64AndPlainText() {
        val b64 = DataUrlDecoder.decode("data:text/plain;charset=utf-8;base64,SGVsbG8sIEV2ZXJCcm93c2Uh")
        assertNotNull(b64)
        assertEquals("text/plain", b64!!.mimeType)
        assertEquals("txt", b64.suggestedExtension)
        assertEquals("Hello, EverBrowse!", String(b64.bytes, Charsets.UTF_8))

        val plain = DataUrlDecoder.decode("data:text/csv,a%2Cb%0A1%2C2+3")
        assertNotNull(plain)
        assertEquals("text/csv", plain!!.mimeType)
        assertEquals("csv", plain.suggestedExtension)
        assertArrayEquals("a,b\n1,2+3".toByteArray(Charsets.UTF_8), plain.bytes)

        assertNull(DataUrlDecoder.decode("https://example.com/file.txt"))
        assertNull(DataUrlDecoder.decode("data:text/plain"))
    }

    @Test fun sitePermsSharesAcrossProfilesButGuestRemembersNothingOnDisk() {
        val file = File.createTempFile("eb-perms", ".json")
        try {
            val perms = SitePerms(file)
            perms.set("https://site.test", SitePerms.Kind.CLIPBOARD_READ, true, guest = false)
            perms.set("https://guest-only.test", SitePerms.Kind.CAMERA, true, guest = true)
            assertEquals(true, perms.get("https://site.test", SitePerms.Kind.CLIPBOARD_READ, guest = false))
            assertEquals(true, perms.get("https://guest-only.test", SitePerms.Kind.CAMERA, guest = true))
            assertNull(perms.get("https://guest-only.test", SitePerms.Kind.CAMERA, guest = false))

            val reloaded = SitePerms(file)
            assertEquals(true, reloaded.get("https://site.test", SitePerms.Kind.CLIPBOARD_READ))
            assertNull(reloaded.get("https://guest-only.test", SitePerms.Kind.CAMERA))

            assertTrue(SitePerms.secure("http://127.0.0.1:8080"))
            assertTrue(SitePerms.secure("https://example.com"))
            assertFalse(SitePerms.secure("http://example.com"))
        } finally {
            file.delete()
        }
    }

    @Test fun settingsAutoplayPersists() {
        val file = File.createTempFile("eb-settings", ".json")
        try {
            val s = Settings(file)
            assertTrue(s.autoplay)
            s.autoplay = false
            assertFalse(Settings(file).autoplay)
        } finally {
            file.delete()
        }
    }
}
