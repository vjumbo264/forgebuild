package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.data.SavedTab
import com.forgebuild.everbrowse.core.data.TabStore
import com.forgebuild.everbrowse.core.data.Workspace
import com.forgebuild.everbrowse.core.download.FileTypes
import com.forgebuild.everbrowse.core.nav.Back
import com.forgebuild.everbrowse.core.nav.BackPolicy
import com.forgebuild.everbrowse.core.nav.RedirectTracker
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RoundTwoTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun backGoesToPreviousSite() =
        assertEquals(Back.Go(-1), BackPolicy.decide(listOf("a", "b"), 1, emptySet(), false))

    @Test fun backSkipsRedirectPages() =
        assertEquals(Back.Go(-3), BackPolicy.decide(listOf("start", "r1", "r2", "end"), 3, setOf("r1", "r2"), false))

    @Test fun backWithNothingEarlier() {
        assertEquals(Back.CloseToOpener, BackPolicy.decide(listOf("about:blank", "a"), 1, emptySet(), true))
        assertEquals(Back.Home, BackPolicy.decide(listOf("r", "a"), 1, setOf("r"), false))
    }

    @Test fun scriptRedirectIsMarkedButTapsAreNot() {
        val t = RedirectTracker()
        t.started(); t.finished(1000)
        t.navigating("a", "b", hasGesture = true, serverRedirect = false, now = 1100)
        t.navigating("a", "b", hasGesture = false, serverRedirect = false, now = 9000)
        assertTrue(t.bounced.isEmpty())
        t.navigating("a", "b", hasGesture = false, serverRedirect = false, now = 1500)
        assertEquals(setOf("a"), t.bounced.toSet())
        t.chosen("a")
        assertTrue(t.bounced.isEmpty())
    }

    @Test fun tabKeepsOpenerAndRedirectsAcrossRestart() {
        val store = TabStore(tmp.newFolder())
        val tab = SavedTab("https://b/", "B", uid = "u2", opener = "u1", bounced = listOf("https://r/"))
        store.save("guest", Workspace(listOf(tab), 0))
        assertEquals(tab, store.load("guest").tabs.single())
    }

    @Test fun settingsPersist() {
        val file = File(tmp.newFolder(), "settings.json")
        Settings(file).apply { theme = ThemeChoice.DARK; setDarkenAllowed("x.test", false) }
        val again = Settings(file)
        assertEquals(ThemeChoice.DARK, again.theme)
        assertEquals(false, again.darkenAllowed("x.test"))
        assertEquals(true, again.darkenAllowed("y.test"))
        again.darkenUnsupported = false
        assertEquals(false, Settings(file).darkenAllowed("y.test"))
    }

    @Test fun vagueImageNamesGetAnExtension() {
        assertEquals("photo.jpg", FileTypes.fix("photo", "image/jpeg"))
        assertEquals("photo.png", FileTypes.fix("photo.bin", "image/png"))
        assertEquals("report.pdf", FileTypes.fix("report.pdf", "image/png"))
        assertEquals("fw.bin", FileTypes.fix("fw.bin", "application/octet-stream"))
    }

    @Test fun opaqueIdsAreShortened() {
        val name = FileTypes.fix("AF1QipN" + "x".repeat(80), "image/webp")
        assertTrue(name, Regex("image-[0-9a-f]{8}\\.webp").matches(name))
    }

    @Test fun typeIsReadFromTheBytes() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        assertEquals("image/jpeg", FileTypes.sniff(jpeg))
        val png = byteArrayOf(0x89.toByte()) + "PNG".toByteArray()
        assertEquals("image/png", FileTypes.sniff(png))
        assertEquals("image/webp", FileTypes.sniff("RIFF0000WEBP".toByteArray()))
    }

    @Test fun namesFromAddresses() {
        assertEquals("my cat.jpg", FileTypes.nameFromUrl("https://h.test/a/my%20cat.jpg?w=1"))
        assertEquals("download", FileTypes.nameFromUrl("data:image/png;base64,AAAA"))
        assertEquals("download", FileTypes.nameFromUrl("https://h.test/"))
    }
}
