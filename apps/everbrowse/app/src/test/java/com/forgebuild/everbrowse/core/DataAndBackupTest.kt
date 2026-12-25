package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.backup.*
import com.forgebuild.everbrowse.core.data.*
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class DataAndBackupTest {
    private val root = kotlin.io.path.createTempDirectory("data").toFile()
    @After fun tearDown() { root.deleteRecursively() }

    private val fast = KdfParams(memoryKiB = 64, iterations = 1)
    private fun key(password: String = "correct horse") = BackupKey.derive(password.toCharArray(), params = fast)

    private fun fill(dir: File, tag: String = "a"): File {
        fun put(path: String, text: ByteArray) = File(dir, path).apply { parentFile!!.mkdirs(); writeBytes(text) }
        put("app_webview/Default/Cookies", "cookies-$tag".toByteArray())
        put("app_webview/Profile 1/Local Storage/leveldb/000003.log", ByteArray(700_000) { (it % 251).toByte() })
        put("app_webview/Default/Cache/data_0", "cached".toByteArray())
        put("app_webview/webview_data.lock", byteArrayOf())
        put("files/browser/bookmarks.json", "{\"$tag\":1}".toByteArray())
        put("files/downloads/x.json", "download list".toByteArray())
        return dir
    }

    private class DirFolder(val dir: File) : BackupFolder {
        var failAfter = Long.MAX_VALUE
        init { dir.mkdirs() }
        override fun list() = dir.list().orEmpty().toList()
        override fun create(name: String): OutputStream {
            val real = File(dir, name).outputStream()
            return object : OutputStream() {
                var n = 0L
                override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (n + len > failAfter) throw IOException("disk pulled")
                    n += len; real.write(b, off, len)
                }
                override fun close() = real.close()
            }
        }
        override fun open(name: String): InputStream = File(dir, name).inputStream()
        override fun rename(from: String, to: String) = File(dir, from).renameTo(File(dir, to))
        override fun delete(name: String) { File(dir, name).delete() }
    }

    @Test fun contentsSkipCachesLocksAndDownloads() {
        val list = BackupContents.list(fill(File(root, "d")))
        assertEquals(
            listOf("app_webview/Default/Cookies", "app_webview/Profile 1/Local Storage/leveldb/000003.log", "files/browser/bookmarks.json"),
            list,
        )
    }

    @Test fun roundTripRestoresOntoFreshAndExistingInstall() {
        val source = fill(File(root, "src"))
        val folder = DirFolder(File(root, "folder"))
        val name = BackupRotation.save(folder, key(), source, BackupContents.list(source))
        for (target in listOf(File(root, "fresh"), fill(File(root, "used"), "old"))) {
            val staging = File(target, "files/restore")
            BackupArchive.extract(folder.open(name), "correct horse".toCharArray(), staging)
            RestoreSwap.markReady(staging)
            assertTrue(RestoreSwap.applyIfReady(target, staging))
            for (path in BackupContents.list(source)) assertArrayEquals(File(source, path).readBytes(), File(target, path).readBytes())
            assertFalse(File(target, "app_webview.old").exists())
        }
        assertEquals("download list", File(root, "used/files/downloads/x.json").readText())
    }

    @Test fun wrongPasswordAndTamperingRestoreNothing() {
        val source = fill(File(root, "src"))
        val folder = DirFolder(File(root, "folder"))
        val name = BackupRotation.save(folder, key(), source, BackupContents.list(source))
        val good = File(folder.dir, name).readBytes()
        val staging = File(root, "staging")
        fun rejected(bytes: ByteArray, password: String = "correct horse") {
            assertThrows(WrongPasswordOrDamaged::class.java) {
                BackupArchive.extract(bytes.inputStream(), password.toCharArray(), staging)
            }
            assertFalse(staging.exists())
        }
        rejected(good, "wrong")
        // header magic, KDF field, salt, file salt, chunk flag, first chunk, last byte
        for (i in listOf(0, 9, 20, 40, 66, 100, good.size / 2, good.size - 1)) {
            rejected(good.clone().also { it[i] = (it[i].toInt() xor 1).toByte() })
        }
        rejected(good.copyOf(good.size - 1))
        rejected(good.copyOf(Container.CHUNK + 200))
        rejected(good + byteArrayOf(0))
        rejected(byteArrayOf())
    }

    @Test fun eachBackupUsesFreshSaltAndHidesContent() {
        val source = fill(File(root, "src"))
        val folder = DirFolder(File(root, "folder"))
        val k = key()
        val a = BackupRotation.save(folder, k, source, BackupContents.list(source), now = 1000)
        val b = BackupRotation.save(folder, k, source, BackupContents.list(source), now = 2000)
        val x = File(folder.dir, a).readBytes()
        assertFalse(x.contentEquals(File(folder.dir, b).readBytes()))
        assertFalse(String(x, Charsets.ISO_8859_1).contains("cookies-a"))
    }

    @Test fun keepsThreeAndSurvivesInterruptedWrite() {
        val source = fill(File(root, "src"))
        val folder = DirFolder(File(root, "folder"))
        val paths = BackupContents.list(source)
        val k = key()
        repeat(5) { BackupRotation.save(folder, k, source, paths, now = 1000L * it) }
        val kept = BackupRotation.versions(folder)
        assertEquals(3, kept.size)
        folder.failAfter = 300_000
        assertThrows(IOException::class.java) { BackupRotation.save(folder, k, source, paths, now = 99_000) }
        assertEquals(kept, BackupRotation.versions(folder))
        assertEquals(3, folder.list().size)
        kept.forEach { assertEquals(paths.size, BackupArchive.verify(folder.open(it), k)) }
    }

    @Test fun snapshotRetriesWhileDataChanges() {
        val source = fill(File(root, "src"))
        val copy = File(root, "copy")
        var tries = 0
        Snapshot.take(source, copy, pauseMillis = 1) {
            tries++
            if (it < 2) File(source, "app_webview/Default/Cookies").appendText("x")
        }
        assertEquals(3, tries)
        assertEquals(File(source, "app_webview/Default/Cookies").readText(), File(copy, "app_webview/Default/Cookies").readText())
        assertThrows(IOException::class.java) {
            Snapshot.take(source, copy, attempts = 2, pauseMillis = 1) { File(source, "app_webview/Default/Cookies").appendText("y") }
        }
    }

    @Test fun unsafePathsAreRefused() {
        val source = File(root, "src")
        File(source, "files/browser").mkdirs()
        File(source, "files/evil").writeText("x")
        val out = java.io.ByteArrayOutputStream()
        BackupArchive.write(out, key(), source, listOf("files/browser/../evil"))
        assertThrows(WrongPasswordOrDamaged::class.java) {
            BackupArchive.extract(out.toByteArray().inputStream(), "correct horse".toCharArray(), File(root, "st"))
        }
    }

    @Test fun profilesRejectDuplicatesAndPersist() {
        val file = File(root, "profiles.json")
        val reg = ProfileRegistry(file)
        val account = GoogleAccount("1", "a@gmail.com", "A", "")
        assertNotNull(reg.add("p1", account))
        assertNull(reg.add("p2", account.copy(id = "", email = "A@Gmail.com")))
        assertNull(reg.add("p3", account.copy(email = "renamed@gmail.com")))
        reg.activate("p1")
        assertEquals("p1", ProfileRegistry(file).active)
        reg.remove("p1")
        val again = ProfileRegistry(file)
        assertNull(again.active)
        assertEquals(listOf("p1"), again.doomed())
        assertTrue(again.all().isEmpty())
    }

    @Test fun accountParsingAndSessionRules() {
        val body = """["gaia.l.a.r",[["gaia.l.a",1,"Ann \u00e9","ann@gmail.com","https://x/p.jpg",1,1,0,null,1,"111",null,null,null,0]]]"""
        val ann = GoogleAccount.parseListAccounts(body)!!.single()
        assertEquals("111", ann.id)
        assertEquals("Ann é", ann.name)
        assertEquals(emptyList<GoogleAccount>(), GoogleAccount.parseListAccounts("""["gaia.l.a.r",[]]"""))
        assertNull(GoogleAccount.parseListAccounts("<html>sign in</html>"))
        val profile = BrowserProfile("p", "111", "ann@gmail.com", "Ann", "")
        val bob = GoogleAccount("222", "bob@gmail.com", "Bob", "")
        assertTrue(SessionCheck.of(profile, listOf(ann)) is SessionCheck.Fine)
        assertEquals(SessionCheck.Expired, SessionCheck.of(profile, listOf(ann.copy(signedIn = false))))
        assertEquals(SessionCheck.Expired, SessionCheck.of(profile, emptyList()))
        assertTrue(SessionCheck.of(profile, listOf(ann, bob)) is SessionCheck.Intruder)
        assertTrue(SessionCheck.of(profile, listOf(bob)) is SessionCheck.Intruder)
        assertTrue(GoogleAccount.hasSessionCookie("NID=1; SID=abc"))
        assertFalse(GoogleAccount.hasSessionCookie("NID=1; SIDX=abc"))
        assertTrue(GoogleAccount.isAddSessionUrl("https://accounts.google.com/AddSession?continue=x"))
        assertFalse(GoogleAccount.isAddSessionUrl("https://evil.com/AddSession"))
    }

    @Test fun tabsBookmarksHistoryPersist() {
        val tabs = TabStore(File(root, "tabs"))
        val value = Workspace(listOf(SavedTab("https://a", "A", desktop = true, state = "AAA="), SavedTab("everbrowse://home", "Home", home = true)), 1)
        tabs.save("guest", value)
        assertEquals(value, TabStore(File(root, "tabs")).load("guest"))
        assertTrue(tabs.load("p_other").tabs.isEmpty())

        val marks = Bookmarks(File(root, "b.json"))
        assertTrue(marks.toggle("https://a", "A \"quoted\" 😀"))
        assertEquals("A \"quoted\" 😀", Bookmarks(File(root, "b.json")).all().single().title)
        assertFalse(marks.toggle("https://a", "A"))

        val history = History(File(root, "h.json"), limit = 3)
        listOf("https://1", "https://2", "https://2", "about:blank", "https://3", "https://4").forEach { history.record(it, "") }
        history.flush()
        assertEquals(listOf("https://4", "https://3", "https://2"), History(File(root, "h.json")).all().map { it.url })
    }
}
