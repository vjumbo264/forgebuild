package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.backup.*
import com.forgebuild.everbrowse.core.data.*
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** G10: what round 2 added is in the backup, and a round 1 backup still restores. */
class BackupRound2Test {
    private val root = kotlin.io.path.createTempDirectory("g10").toFile()
    @After fun tearDown() { root.deleteRecursively() }

    private val password = "correct horse"
    private fun key() = BackupKey.derive(password.toCharArray(), params = KdfParams(memoryKiB = 64, iterations = 1))

    private fun roundTrip(source: File): File {
        val out = ByteArrayOutputStream()
        BackupArchive.write(out, key(), source, BackupContents.list(source))
        val staging = File(root, "staging")
        BackupArchive.extract(out.toByteArray().inputStream(), password.toCharArray(), staging)
        RestoreSwap.markReady(staging)
        val target = File(root, "target")
        // Data made after the backup must not leak into the restored state.
        File(target, "files/browser/sites.json").apply { parentFile!!.mkdirs() }.writeText("{\"removed\":[\"later.example\"]}")
        RestoreSwap.applyIfReady(target, staging)
        return File(target, "files/browser")
    }

    @Test fun newDataSurvivesARoundTrip() {
        val source = File(root, "source")
        val dir = File(source, "files/browser").apply { mkdirs() }
        Settings(File(dir, "settings.json")).apply {
            scale = 80; adblock = false; setAdblockOn("ads.example", false); setDarkenAllowed("dark.example", false)
            theme = ThemeChoice.DARK; onlineSuggestions = false; downloadFolder = "Mine"; downloadPrompt = false
        }
        Sites(File(dir, "sites.json")).apply { pin(Site("a.example", "https://a.example/", "A", false)); remove("b.example") }
        SitePerms(File(dir, "permissions.json")).set("https://a.example", SitePerms.Kind.NOTIFICATIONS, true)
        History(File(dir, "history.json")).apply { record("https://a.example/?q=search", "search", 5); flush() }
        ProfileRegistry(File(dir, "profiles.json")).apply {
            add("p1", GoogleAccount("1", "a@example.com", "A", "")); activate("p1", 1234)
        }

        val restored = roundTrip(source)
        Settings(File(restored, "settings.json")).apply {
            assertEquals(80, scale); assertFalse(adblock); assertFalse(darkenAllowed("dark.example"))
            assertEquals(ThemeChoice.DARK, theme); assertEquals("Mine", downloadFolder); assertFalse(downloadPrompt)
            assertFalse(onlineSuggestions)
            adblock = true
            assertFalse(adblockOn("ads.example"))
        }
        assertEquals(listOf("a.example"), Sites(File(restored, "sites.json")).top(emptyList(), 10).map { it.host })
        assertEquals(true, SitePerms(File(restored, "permissions.json")).get("https://a.example", SitePerms.Kind.NOTIFICATIONS))
        assertEquals("search", History(File(restored, "history.json")).all().single().title)
        assertEquals(1234L, ProfileRegistry(File(restored, "profiles.json")).get("p1")!!.lastUsed)
    }

    @Test fun roundOneBackupRestoresWithDefaults() {
        // Exactly the files and fields a v17 install wrote: no settings, sites, permissions or lastUsed.
        val source = File(root, "v17")
        val dir = File(source, "files/browser").apply { mkdirs() }
        File(dir, "bookmarks.json").writeText("""{"items":[{"url":"https://a.example/","title":"A","added":1}]}""")
        File(dir, "profiles.json").writeText("""{"active":"p1","doomed":[],"profiles":[{"id":"p1","accountId":"1","email":"a@example.com","name":"A","avatar":"","needsLogin":false}]}""")

        val restored = roundTrip(source)
        assertEquals("A", Bookmarks(File(restored, "bookmarks.json")).all().single().title)
        assertEquals(0L, ProfileRegistry(File(restored, "profiles.json")).get("p1")!!.lastUsed)
        assertEquals("Not used yet", LastUsed.label(0, 10))
        assertEquals(100, Settings(File(restored, "settings.json")).scale)
        assertEquals(emptyList<Site>(), Sites(File(restored, "sites.json")).top(emptyList(), 10))
    }
}
