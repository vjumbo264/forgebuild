package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.download.*
import java.io.File
import java.security.MessageDigest
import java.util.Random
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class DownloadEngineTest {
    private lateinit var root: File
    private lateinit var state: File
    private lateinit var out: File
    private val engines = ArrayList<DownloadEngine>()
    private val servers = ArrayList<TestServer>()

    private fun bytes(n: Int, seed: Long = 1) = ByteArray(n).also { Random(seed).nextBytes(it) }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun server(n: Int = 600_000) = TestServer(bytes(n)).also { servers.add(it) }
    private fun config() = EngineConfig(connections = 6, minSplit = 16 * 1024, retryBaseMillis = 10, retryMaxMillis = 50,
        readTimeoutMillis = 5000, persistEveryMillis = 50)

    private fun engine(dir: File = state, cfg: EngineConfig = config(), cookies: CookieSource = CookieSource.None,
                       online: () -> Boolean = { true }) =
        DownloadEngine(dir, cfg, cookies, online).also { engines.add(it); it.start() }

    @Before fun setUp() {
        root = kotlin.io.path.createTempDirectory("dl").toFile()
        state = File(root, "state"); out = File(root, "out")
    }

    @After fun tearDown() {
        engines.forEach { it.shutdown() }
        servers.forEach { it.close() }
        root.deleteRecursively()
    }

    private fun await(what: String = "condition", millis: Long = 20_000, check: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!check()) {
            if (System.currentTimeMillis() > end) fail("timed out waiting for $what")
            Thread.sleep(10)
        }
    }

    private fun DownloadEngine.finish(id: String): DownloadTask {
        await("download end") { get(id)!!.state in listOf(DownloadState.COMPLETED, DownloadState.FAILED, DownloadState.NEEDS_LINK) }
        return get(id)!!
    }

    private fun assertContent(task: DownloadTask, expected: ByteArray) {
        assertEquals(task.error ?: "", DownloadState.COMPLETED, task.state)
        assertEquals(sha(expected), sha(File(task.finalPath!!).readBytes()))
        assertTrue("no part files left", out.listFiles()!!.none { it.name.endsWith(".part") })
    }

    private fun request(url: String, name: String = "file.bin") =
        DownloadRequest(url, name, userAgent = "TestUA", referer = "http://example.test/page")

    // fault 1: one connection only
    @Test fun segmentedDownloadUsesSeveralConnectionsAndMatches() {
        val s = server(2_000_000).apply { chunkDelayMillis = 2 }
        val e = engine()
        val task = e.finish(e.add(request(s.url()), out))
        assertContent(task, s.data)
        assertTrue("peak ${s.peak.get()}", s.peak.get() >= 4)
        assertTrue("dynamic splits", task.segments.size >= 4)
    }

    @Test fun serverWithoutRangesUsesOneConnection() {
        val s = server().apply { ranges = false }
        val e = engine()
        assertContent(e.finish(e.add(request(s.url()), out)), s.data)
        assertEquals(1, s.requests.size)
    }

    @Test fun unknownSizeChunkedDownload() {
        val s = server().apply { ranges = false; chunked = true }
        val e = engine()
        assertContent(e.finish(e.add(request(s.url()), out)), s.data)
    }

    @Test fun emptyFile() {
        val s = server(0)
        val e = engine()
        assertContent(e.finish(e.add(request(s.url()), out)), s.data)
    }

    // fault 8: no retry, truncated stream marked complete
    @Test fun droppedConnectionsAreRetried() {
        val s = server().apply { dropNext.set(5); dropAfter = 20_000 }
        val e = engine()
        assertContent(e.finish(e.add(request(s.url()), out)), s.data)
    }

    @Test fun droppedConnectionWithoutRangesRestartsCleanly() {
        val s = server().apply { ranges = false; dropNext.set(1); dropAfter = 100_000 }
        val e = engine()
        assertContent(e.finish(e.add(request(s.url()), out)), s.data)
    }

    @Test fun truncatedForeverFailsAndIsNeverMarkedComplete() {
        val s = server().apply { ranges = false; dropNext.set(1000); dropAfter = 1000 }
        val e = engine(cfg = config().apply { maxRetries = 3 })
        val task = e.finish(e.add(request(s.url()), out))
        assertEquals(DownloadState.FAILED, task.state)
        assertNull(task.finalPath)
        assertFalse(File(out, "file.bin").exists())
    }

    // fault 9: state not crash safe
    @Test fun killedProcessResumesFromDisk() {
        val s = server(1_500_000).apply { chunkDelayMillis = 8 }
        val e = engine()
        val id = e.add(request(s.url()), out)
        await("some progress") { e.get(id)!!.downloaded > 300_000 }
        // Progress reaches disk on a timer; wait for the first save that records bytes.
        await("saved progress") { DownloadTask.fromJson(File(state, "$id.json").readText()).downloaded > 0 }
        // What a killed process leaves behind: copy the state file first (it may lag the data), then the data.
        val state2 = File(root, "state2").apply { mkdirs() }
        File(state, "$id.json").copyTo(File(state2, "$id.json"))
        val saved = File(state, "$id.json").readText()
        val partName = e.get(id)!!.partName
        val part = File(out, partName).readBytes()
        e.shutdown()
        File(out, partName).writeBytes(part)
        assertTrue(DownloadTask.fromJson(saved).downloaded > 0)
        val before = s.requests.size
        s.chunkDelayMillis = 0
        val e2 = engine(state2)
        assertContent(e2.finish(id), s.data)
        val resumed = s.requests.drop(before)
        assertTrue("used ranges", resumed.all { it.headers["range"] != null && it.headers["range"] != "bytes=0-" })
    }

    // faults 4 and 5: resume lost user agent and referer, and had no If-Range
    @Test fun resumeSendsOriginalHeadersAndIfRange() {
        val s = server(1_000_000).apply { chunkDelayMillis = 8 }
        val e = engine()
        val id = e.add(request(s.url()), out)
        await { e.get(id)!!.downloaded > 100_000 }
        e.pause(id)
        val before = s.requests.size
        s.chunkDelayMillis = 0
        e.resume(id)
        assertContent(e.finish(id), s.data)
        s.requests.drop(before).forEach {
            assertEquals("TestUA", it.headers["user-agent"])
            assertEquals("http://example.test/page", it.headers["referer"])
            assertEquals("\"v1\"", it.headers["if-range"])
        }
    }

    @Test fun changedFileOnResumeRestartsWithoutCorruption() {
        val s = server(1_000_000).apply { chunkDelayMillis = 8 }
        val e = engine()
        val id = e.add(request(s.url()), out)
        await { e.get(id)!!.downloaded > 200_000 }
        e.pause(id)
        s.data = bytes(900_000, 99); s.etag = "\"v2\""; s.chunkDelayMillis = 0
        e.resume(id)
        // The user is told and keeps the partial data until choosing to restart.
        assertEquals(DownloadState.FAILED, e.finish(id).state)
        assertTrue(e.get(id)!!.downloaded > 0)
        e.restart(id)
        assertContent(e.finish(id), s.data)
    }

    @Test fun changedFileWithoutValidatorIsCaughtBySampleCheck() {
        val s = server(1_000_000).apply { chunkDelayMillis = 8; etag = null }
        val e = engine()
        val id = e.add(request(s.url()), out)
        await { e.get(id)!!.downloaded > 200_000 }
        e.pause(id)
        s.data = bytes(1_000_000, 42); s.chunkDelayMillis = 0
        e.resume(id)
        // The user is told and keeps the partial data until choosing to restart.
        assertEquals(DownloadState.FAILED, e.finish(id).state)
        assertTrue(e.get(id)!!.downloaded > 0)
        e.restart(id)
        assertContent(e.finish(id), s.data)
    }

    // faults 2 and 3: part file named after the file name
    @Test fun sameNameDownloadsDoNotShareAFile() {
        val a = server(400_000); val b = TestServer(bytes(400_000, 7)).also { servers.add(it) }
        a.chunkDelayMillis = 3; b.chunkDelayMillis = 3
        val e = engine()
        val one = e.add(request(a.url()), out)
        val two = e.add(request(b.url()), out)
        val t1 = e.finish(one); val t2 = e.finish(two)
        assertContent(t1, a.data); assertContent(t2, b.data)
        assertNotEquals(t1.finalPath, t2.finalPath)
    }

    @Test fun serverRenameDoesNotLosePartialFile() {
        val s = server(1_000_000).apply { chunkDelayMillis = 8; disposition = "attachment; filename=\"real name.zip\"" }
        val e = engine()
        val id = e.add(request(s.url()), out)
        await { e.get(id)!!.downloaded > 300_000 }
        e.pause(id)
        val kept = e.get(id)!!.downloaded
        val before = s.requests.size
        s.chunkDelayMillis = 0
        e.resume(id)
        val task = e.finish(id)
        assertContent(task, s.data)
        assertEquals("real name.zip", task.fileName)
        assertTrue(kept > 0 && s.requests.drop(before).none { it.headers["range"] == "bytes=0-" })
    }

    @Test fun redirectsCarryCookies() {
        val s = server()
        val jar = HashMap<String, String>()
        val cookies = object : CookieSource {
            override fun get(profile: String?, url: String) =
                listOfNotNull("session=$profile", jar[profile ?: ""]).joinToString("; ")
            override fun set(profile: String?, url: String, setCookie: String) { jar[profile ?: ""] = setCookie.substringBefore(';') }
        }
        s.requiredCookie = "session=work"
        val e = engine(cookies = cookies)
        assertContent(e.finish(e.add(request(s.url("/redirect")).copy(profile = "work"), out)), s.data)
        assertTrue(s.requests.drop(1).all { it.headers["cookie"]!!.contains("hop=yes") })
    }

    @Test fun throttlingBacksOffAndUsesFewerConnections() {
        val s = server(1_000_000).apply { maxParallel = 2; chunkDelayMillis = 2 }
        val e = engine()
        assertContent(e.finish(e.add(request(s.url()), out)), s.data)
        val t = server().apply { throttleNext.set(4) }
        assertContent(e.finish(e.add(request(t.url(), "b.bin"), out)), t.data)
    }

    // fault 6: pause did not wait for the old writer
    @Test fun rapidPauseResume() {
        val s = server(1_500_000).apply { chunkDelayMillis = 2 }
        val e = engine()
        val id = e.add(request(s.url()), out)
        val random = Random(5)
        repeat(60) {
            e.pause(id); e.resume(id)
            Thread.sleep(random.nextInt(25).toLong())
        }
        s.chunkDelayMillis = 0
        assertContent(e.finish(id), s.data)
    }

    // fault 7: 416 retried forever
    @Test fun permanentRangeErrorGivesUp() {
        val s = server(500_000).apply { chunkDelayMillis = 10 }
        val e = engine()
        val id = e.add(request(s.url()), out)
        await { e.get(id)!!.downloaded > 50_000 }
        e.pause(id)
        s.data = ByteArray(10)
        s.etag = "\"v1\""
        s.chunkDelayMillis = 0
        e.resume(id)
        assertEquals(DownloadState.FAILED, e.finish(id).state)
        assertTrue(e.get(id)!!.downloaded > 0)
        e.restart(id)
        assertContent(e.finish(id), s.data)
        assertTrue(s.requests.size < 60)
    }

    @Test fun serverWithoutResumeKeepsDataUntilRestart() {
        val s = server(600_000).apply { ranges = false; chunkDelayMillis = 8 }
        val e = engine()
        val id = e.add(request(s.url()), out)
        await { e.get(id)!!.downloaded > 50_000 }
        e.pause(id)
        e.resume(id)
        assertEquals(DownloadState.FAILED, e.get(id)!!.state)
        assertEquals(DownloadEngine.CANNOT_RESUME, e.get(id)!!.error)
        assertTrue(e.get(id)!!.downloaded > 0)
        s.chunkDelayMillis = 0
        e.restart(id)
        assertContent(e.finish(id), s.data)
    }

    @Test fun downloadLaterWaitsForResume() {
        val s = server(200_000)
        val e = engine()
        val id = e.add(request(s.url()), out, paused = true)
        assertEquals(DownloadState.PAUSED, e.get(id)!!.state)
        assertTrue(s.requests.isEmpty())
        e.resume(id)
        assertContent(e.finish(id), s.data)
    }

    @Test fun expiredLinkCanBeRefreshed() {
        val s = server(1_000_000).apply { chunkDelayMillis = 8 }
        val e = engine()
        val id = e.add(request(s.url()), out)
        await { e.get(id)!!.downloaded > 200_000 }
        e.pause(id)
        s.gone = true; s.chunkDelayMillis = 0
        e.resume(id)
        assertEquals(DownloadState.NEEDS_LINK, e.finish(id).state)
        val kept = e.get(id)!!.downloaded
        assertTrue(kept > 0)
        e.refreshLink(id, s.url("/new/file.bin"), "TestUA", null)
        assertContent(e.finish(id), s.data)
    }

    @Test fun waitsForNetworkWithoutUsingRetries() {
        val s = server().apply { dropNext.set(1); dropAfter = 5000 }
        val box = java.util.concurrent.atomic.AtomicBoolean(false)
        val e = engine(cfg = config().apply { maxRetries = 0 }, online = { box.get() })
        s.dropNext.set(0)
        val id = e.add(request(s.url()), out)
        await { e.get(id)!!.state == DownloadState.WAITING_NETWORK }
        assertEquals(0, s.requests.size)
        box.set(true)
        assertContent(e.finish(id), s.data)
    }

    @Test fun postDownloadRepeatsTheBody() {
        val s = server().apply { ranges = false }
        val e = engine()
        val id = e.add(request(s.url()).copy(postBody = "a=1&b=2"), out)
        assertContent(e.finish(id), s.data)
        assertEquals("POST", s.requests[0].method)
        assertEquals("a=1&b=2", s.requests[0].body)
    }

    @Test fun queueRespectsLimitAndCancelRemovesPartFile() {
        val s = server(800_000).apply { chunkDelayMillis = 10 }
        val e = engine(cfg = config().apply { maxActive = 1 })
        val a = e.add(request(s.url(), "a.bin"), out)
        val b = e.add(request(s.url(), "b.bin"), out)
        await { e.get(a)!!.downloaded > 0 }
        assertEquals(DownloadState.QUEUED, e.get(b)!!.state)
        e.remove(a)
        await { e.get(b)!!.state == DownloadState.DOWNLOADING }
        assertNull(e.get(a))
        e.pauseAll()
        assertEquals(DownloadState.PAUSED, e.get(b)!!.state)
        e.remove(b)
        assertEquals(0, out.listFiles()!!.size)
        assertEquals(0, state.listFiles()!!.size)
    }

    @Test fun hostileFileNameStaysInTheFolder() {
        val s = server(1000).apply { disposition = "attachment; filename=\"../../evil.sh\"" }
        val e = engine()
        val task = e.finish(e.add(request(s.url()), out))
        assertContent(task, s.data)
        assertEquals(out.absolutePath, File(task.finalPath!!).parentFile!!.absolutePath)
    }
}
