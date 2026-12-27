package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.download.*
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** D1: the download keeps going while the server or the network misbehaves. */
class RetryTest : DownloadTestBase() {
    // Root cause of "connection closed and the download stopped": eight failures, shared by every connection, ended it.
    @Test fun manyDroppedConnectionsNeverFailTheDownload() {
        val s = server().apply { dropNext.set(60); dropAfter = 3_000 }
        val e = engine()
        assertContent(e.finish(e.add(request(s.url()), out)), s.data)
    }

    // The server (or the route to it) is gone for a while although the phone still reports a network.
    @Test fun serverUnreachableForAWhileNeverFailsTheDownload() {
        val s = server(1_500_000).apply { chunkDelayMillis = 4 }
        val e = engine()
        val id = e.add(request(s.url()), out)
        await("data") { e.get(id)!!.downloaded > 100_000 }
        s.outage = true
        Thread.sleep(2_000)
        s.outage = false
        assertContent(e.finish(id), s.data)
    }

    @Test fun stalledConnectionsTimeOutAndContinue() {
        val s = server().apply { stallNext.set(4); dropAfter = 8_000 }
        val e = engine(cfg = config().apply { readTimeoutMillis = 500 })
        assertContent(e.finish(e.add(request(s.url()), out)), s.data)
    }

    @Test fun busyAndUnavailableAnswersAreRetried() {
        val s = server().apply { throttleNext.set(8); unavailableNext.set(12) }
        val e = engine()
        assertContent(e.finish(e.add(request(s.url()), out)), s.data)
    }

    @Test fun serverThatAllowsOneConnectionStillFinishes() {
        val s = server(1_000_000).apply { maxParallel = 1; chunkDelayMillis = 1 }
        val e = engine()
        assertContent(e.finish(e.add(request(s.url()), out)), s.data)
    }

    @Test fun offlineShowsWaitingAndResumesByItself() {
        val online = java.util.concurrent.atomic.AtomicBoolean(true)
        val s = server(1_500_000).apply { chunkDelayMillis = 4 }
        val e = engine(online = { online.get() })
        val id = e.add(request(s.url()), out)
        await("data") { e.get(id)!!.downloaded > 100_000 }
        online.set(false); s.outage = true
        await("waiting") { e.get(id)!!.state == DownloadState.WAITING_NETWORK }
        Thread.sleep(500)
        s.outage = false; online.set(true); e.networkChanged()
        assertContent(e.finish(id), s.data)
    }

    @Test fun retryingIsVisibleAndCanBePausedAndCancelled() {
        val s = server(1_500_000).apply { chunkDelayMillis = 4 }
        val e = engine(cfg = config().apply { retryBaseMillis = 20_000; retryMaxMillis = 20_000 })
        val id = e.add(request(s.url()), out)
        await("data") { e.get(id)!!.downloaded > 100_000 }
        s.outage = true
        await("retrying") { e.get(id)!!.state == DownloadState.RETRYING }
        assertNotNull(e.get(id)!!.retryReason)
        assertTrue(e.get(id)!!.retryAt > System.currentTimeMillis())
        val before = System.currentTimeMillis()
        e.pause(id)
        assertEquals(DownloadState.PAUSED, e.get(id)!!.state)
        s.outage = false
        e.resume(id)
        assertContent(e.finish(id), s.data)
        assertTrue("did not sit out the backoff", System.currentTimeMillis() - before < 15_000)
        s.outage = true
        val other = e.add(request(s.url(), "other.bin"), out)
        await("retrying") { e.get(other)!!.state == DownloadState.RETRYING }
        e.remove(other)
        assertNull(e.get(other))
    }

    @Test fun finiteRetryLimitKeepsThePartialFile() {
        val s = server(1_500_000).apply { chunkDelayMillis = 4 }
        val e = engine(cfg = config().apply { maxRetries = 3 })
        val id = e.add(request(s.url()), out)
        await("data") { e.get(id)!!.downloaded > 100_000 }
        s.outage = true
        assertEquals(DownloadState.FAILED, e.finish(id).state)
        assertTrue(out.listFiles()!!.any { it.name.endsWith(".part") })
        s.outage = false
        e.resume(id)
        assertContent(e.finish(id), s.data)
    }

    @Test fun linkExpiringMidDownloadAsksForANewOne() {
        val s = server(1_500_000).apply { chunkDelayMillis = 4 }
        val e = engine()
        val id = e.add(request(s.url()), out)
        await("data") { e.get(id)!!.downloaded > 100_000 }
        s.gone = true; s.dropNext.set(0); e.networkChanged()
        val task = e.finish(id)
        assertEquals(DownloadState.NEEDS_LINK, task.state)
        assertTrue(task.downloaded > 0)
        e.refreshLink(id, s.url("/new.bin"), null, null)
        assertContent(e.finish(id), s.data)
    }

    @Test fun killedWhileRetryingResumesFromDisk() {
        val s = server(1_500_000).apply { chunkDelayMillis = 4 }
        val first = engine()
        val id = first.add(request(s.url()), out)
        await("data") { first.get(id)!!.downloaded > 200_000 }
        s.outage = true
        await("retrying") { first.get(id)!!.state == DownloadState.RETRYING }
        first.shutdown()
        s.outage = false
        val second = engine()
        assertContent(second.finish(id), s.data)
    }

    /** Real delays (1 s doubling to 30 s) and a three minute outage. Set LONG_TESTS=1. */
    @Test fun severalMinutesOffline() {
        assumeTrue(System.getenv("LONG_TESTS") == "1")
        val online = java.util.concurrent.atomic.AtomicBoolean(true)
        val s = server(3_000_000).apply { chunkDelayMillis = 4 }
        val e = engine(cfg = EngineConfig(connections = 4, persistEveryMillis = 100), online = { online.get() })
        val id = e.add(request(s.url()), out)
        await("data") { e.get(id)!!.downloaded > 200_000 }
        s.outage = true
        Thread.sleep(100_000)
        online.set(false)
        Thread.sleep(80_000)
        assertNotEquals(DownloadState.FAILED, e.get(id)!!.state)
        online.set(true); s.outage = false
        assertContent(e.finish(id, 90_000), s.data)
    }
}
