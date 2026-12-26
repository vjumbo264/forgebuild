package com.forgebuild.everbrowse.app

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.forgebuild.everbrowse.core.Adblock
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Filter lists: downloaded at run time, refreshed every four days, last good copy kept. */
object Ads {
    private val LISTS = mapOf(
        "easylist.txt" to "https://easylist.to/easylist/easylist.txt",
        "easyprivacy.txt" to "https://easylist.to/easylist/easyprivacy.txt",
        "annoyance.txt" to "https://secure.fanboy.co.nz/fanboy-annoyance.txt")
    private const val MAX_AGE = 4 * 86_400_000L

    @Volatile var engine: Adblock = Adblock.of(emptySequence())
        private set
    @Volatile private var started = false
    /** Open once the copy on disk has been read, so a cold start's first page is filtered too. */
    private val ready = CountDownLatch(1)

    fun start(context: Context) {
        if (started) return
        started = true
        val dir = File(context.filesDir, "adblock").apply { mkdirs() }
        thread(name = "adblock", priority = Thread.NORM_PRIORITY - 1) {
            load(dir)
            // With no copy on disk there is nothing to wait for.
            ready.countDown()
            var changed = false
            LISTS.forEach { (name, address) ->
                val file = File(dir, name)
                if (System.currentTimeMillis() - file.lastModified() > MAX_AGE) changed = fetch(address, file) || changed
            }
            if (changed) load(dir)
        }
    }

    private fun load(dir: File) {
        val files = LISTS.keys.map { File(dir, it) }.filter { it.isFile }
        if (files.isEmpty()) return
        val from = SystemClock.elapsedRealtime()
        runCatching {
            engine = Adblock.of(files.asSequence().flatMap { f -> sequence { f.useLines { yieldAll(it) } } })
            Log.i("EVTEST", "adblock rules=${engine.ruleCount} loadMs=${SystemClock.elapsedRealtime() - from}")
        }.onFailure { Log.w("EverBrowse", "filter lists unreadable", it) }
    }

    /** A reply that is not a filter list never replaces the good copy. */
    private fun fetch(address: String, target: File): Boolean = runCatching {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        val part = File(target.path + ".part")
        try {
            require(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
            connection.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
        } finally {
            connection.disconnect()
        }
        require(part.length() > 10_000 && part.bufferedReader().use { it.readLine().orEmpty() }.startsWith("["))
        check(part.renameTo(target))
        true
    }.onFailure { Log.w("EVTEST", "adblock fetch failed $address: $it") }.getOrDefault(false)

    private fun empty() = WebResourceResponse("text/plain", "utf-8", 200, "OK",
        mapOf("Access-Control-Allow-Origin" to "*"), ByteArrayInputStream(ByteArray(0)))

    /** Runs on WebView's network threads. */
    fun intercept(request: WebResourceRequest, page: String): WebResourceResponse? {
        if (request.isForMainFrame) return null
        // Network threads only; the main thread never waits here.
        ready.await(5, TimeUnit.SECONDS)
        val url = request.url.toString()
        val type = Adblock.classify(url, request.requestHeaders["Accept"].orEmpty(), false)
        return if (engine.blocks(url, page, type)) empty() else null
    }
}
