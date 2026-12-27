package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.download.*
import java.io.File
import java.security.MessageDigest
import java.util.Random
import org.junit.After
import org.junit.Assert.*
import org.junit.Before

open class DownloadTestBase {
    protected lateinit var root: File
    protected lateinit var state: File
    protected lateinit var out: File
    protected val engines = ArrayList<DownloadEngine>()
    protected val servers = ArrayList<TestServer>()

    protected fun bytes(n: Int, seed: Long = 1) = ByteArray(n).also { Random(seed).nextBytes(it) }
    protected fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    protected fun server(n: Int = 600_000) = TestServer(bytes(n)).also { servers.add(it) }
    protected fun config() = EngineConfig(connections = 6, minSplit = 16 * 1024, retryBaseMillis = 10, retryMaxMillis = 50,
        readTimeoutMillis = 5000, persistEveryMillis = 50)

    protected fun engine(dir: File = state, cfg: EngineConfig = config(), cookies: CookieSource = CookieSource.None,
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

    protected fun await(what: String = "condition", millis: Long = 20_000, check: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!check()) {
            if (System.currentTimeMillis() > end) fail("timed out waiting for $what")
            Thread.sleep(10)
        }
    }

    protected fun DownloadEngine.finish(id: String, millis: Long = 20_000): DownloadTask {
        await("download end", millis) { get(id)!!.state in listOf(DownloadState.COMPLETED, DownloadState.FAILED, DownloadState.NEEDS_LINK) }
        return get(id)!!
    }

    protected fun assertContent(task: DownloadTask, expected: ByteArray) {
        assertEquals(task.error ?: "", DownloadState.COMPLETED, task.state)
        assertEquals(sha(expected), sha(File(task.finalPath!!).readBytes()))
        assertTrue("no part files left", out.listFiles()!!.none { it.name.endsWith(".part") })
    }

    protected fun request(url: String, name: String = "file.bin") =
        DownloadRequest(url, name, userAgent = "TestUA", referer = "http://example.test/page")
}
