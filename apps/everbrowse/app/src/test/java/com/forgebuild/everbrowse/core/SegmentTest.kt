package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.download.*
import org.junit.Assert.*
import org.junit.Test

/** D2: a finished connection takes half of the largest remaining part. */
class SegmentTest : DownloadTestBase() {
    private fun covered(task: DownloadTask) {
        var at = 0L
        task.segments.sortedBy { it.start }.forEach {
            assertEquals("gap or overlap", at, it.start)
            assertEquals("part not filled exactly", it.end - it.start, it.done)
            at = it.end
        }
        assertEquals(task.total, at)
    }

    @Test fun fastConnectionsKeepSplittingTheSlowOne() {
        val s = server(4_000_000).apply { slowFirstMillis = 100; chunkDelayMillis = 1 }
        val e = engine(cfg = config().apply { connections = 4 })
        val task = e.finish(e.add(request(s.url()), out))
        assertContent(task, s.data)
        covered(task)
        // The slow connection began at byte 0 with a quarter or more; others cut its remainder again and again.
        val inSlowPart = task.segments.count { it.start in 1 until 1_000_000 }
        assertTrue("splits of the slow part: $inSlowPart", inSlowPart >= 3)
        assertTrue("splits down to the minimum", task.segments.first { it.start == 0L }.end < 300_000)
    }

    @Test fun splitsSurvivePauseResumeAndRetry() {
        val s = server(4_000_000).apply { slowFirstMillis = 40; chunkDelayMillis = 2 }
        val e = engine()
        val id = e.add(request(s.url()), out)
        await("data") { e.get(id)!!.downloaded > 1_000_000 }
        e.pause(id)
        e.resume(id)
        await("more") { e.get(id)!!.downloaded > 2_000_000 }
        s.outage = true
        Thread.sleep(300)
        s.outage = false
        val task = e.finish(id)
        assertContent(task, s.data)
        covered(task)
    }

    @Test fun finishedConnectionsReuseTheirSocket() {
        val s = server(4_000_000).apply { keepAlive = true; chunkDelayMillis = 1; slowFirstMillis = 60 }
        val e = engine(cfg = config().apply { connections = 4 })
        assertContent(e.finish(e.add(request(s.url()), out)), s.data)
        assertTrue("sockets ${s.sockets.get()} requests ${s.requests.size}", s.sockets.get() < s.requests.size)
    }
}
