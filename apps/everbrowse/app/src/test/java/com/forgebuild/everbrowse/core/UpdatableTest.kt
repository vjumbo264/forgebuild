package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.download.*
import org.junit.Assert.*
import org.junit.Test

class UpdatableTest {
    private fun task(id: String, state: DownloadState, created: Long) =
        DownloadTask(id, "http://x/$id", "f.bin", "", null, null, null, null, null, "/d", created).also { it.state = state }

    @Test fun expiredThenFailedThenNewestAndNeverFinished() {
        val paused = task("p", DownloadState.PAUSED, 3)
        val failed = task("f", DownloadState.FAILED, 2)
        val expired = task("e", DownloadState.NEEDS_LINK, 1)
        val done = task("d", DownloadState.COMPLETED, 4)
        assertEquals("e", Plan.updatable(listOf(paused, failed, expired, done))!!.id)
        assertEquals("f", Plan.updatable(listOf(paused, failed, done))!!.id)
        assertEquals("p", Plan.updatable(listOf(paused, done))!!.id)
        assertNull(Plan.updatable(listOf(done)))
    }
}
