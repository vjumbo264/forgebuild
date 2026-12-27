package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.download.*
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test

/** The "done when" cases of D1 (keep retrying) and D2 (dynamic segmentation). */
class RetryAndSplitTest : DownloadTestBase() {
    @Test fun survivesRepeatedDropsAndBusyAnswers() {
        val s = server(1_500_000).apply { chunkDelayMillis = 2; dropNext.set(25); dropAfter = 9000; throttleNext.set(3); unavailableNext.set(3) }
        val e = engine()
        assertContent(e.finish(e.add(request(s.url()), out), 60_000), s.data)
    }

    @Test fun stalledConnectionsAreReconnected() {
        val s = server(800_000).apply { stallNext.set(3); dropAfter = 8192 }
        val e = engine(cfg = config().apply { readTimeoutMillis = 800 })
        assertContent(e.finish(e.add(request(s.url()), out), 60_000), s.data)
    }

    @Test fun severalMinutesOfOutageThenFinishes() {
        val s = server(1_500_000).apply { chunkDelayMillis = 5 }
        val online = AtomicBoolean(true)
        // Real backoff values, so the 30 s cap is what is exercised.
        val e = engine(cfg = config().apply { retryBaseMillis = 1000; retryMaxMillis = 30_000 }, online = { online.get() })
        val id = e.add(request(s.url()), out)
        await { e.get(id)!!.downloaded > 100_000 }
        // Server unreachable while the phone still has a network, then no network at all.
        s.outage = true
        await("retrying") { e.get(id)!!.state == DownloadState.RETRYING }
        assertNotNull(e.get(id)!!.retryReason)
        Thread.sleep(150_000)
        assertEquals(DownloadState.RETRYING, e.get(id)!!.state)
        online.set(false)
        await("waiting") { e.get(id)!!.state == DownloadState.WAITING_NETWORK }
        Thread.sleep(40_000)
        s.outage = false
        online.set(true)
        assertContent(e.finish(id, 90_000), s.data)
    }

    @Test fun pauseAndCancelWorkWhileWaiting() {
        val s = server().apply { outage = true }
        val e = engine(cfg = config().apply { retryBaseMillis = 30_000; retryMaxMillis = 30_000 })
        val id = e.add(request(s.url()), out)
        await { e.get(id)!!.state == DownloadState.RETRYING }
        e.pause(id)
        assertEquals(DownloadState.PAUSED, e.get(id)!!.state)
        e.resume(id)
        e.remove(id)
        assertNull(e.get(id))
    }

    /** One slow connection: the others must keep taking half of what it still has. */
    @Test fun fastConnectionsKeepSplittingTheSlowOnesRemainder() {
        val s = server(3_000_000).apply { slowFirstMillis = 200; chunkDelayMillis = 1; keepAlive = true }
        val e = engine(cfg = config().apply { connections = 4 })
        val id = e.add(request(s.url()), out)
        await("splits") { e.get(id)!!.segments.size >= 8 }
        e.pause(id)
        e.resume(id)
        s.dropNext.set(3)
        s.dropAfter = 5000
        val task = e.finish(id, 90_000)
        assertContent(task, s.data)
        // No byte twice or missed: the parts tile the file exactly.
        var at = 0L
        task.segments.sortedBy { it.start }.forEach { assertEquals(at, it.start); assertEquals(it.end - it.start, it.done); at = it.end }
        assertEquals(s.data.size.toLong(), at)
        // The slow part was cut down again and again, far below its first quarter share.
        assertTrue("slow part ${task.segments.first { it.start == 0L }.end}", task.segments.first { it.start == 0L }.end < 400_000)
        assertTrue("sockets ${s.sockets.get()} requests ${s.requests.size}", s.sockets.get() < s.requests.size)
    }
}
