package com.forgebuild.everbrowse.core

import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Small scriptable HTTP/1.1 server for download tests. */
class TestServer(@Volatile var data: ByteArray) : AutoCloseable {
    class Request(val method: String, val path: String, val headers: Map<String, String>, val body: String)

    @Volatile var ranges = true
    @Volatile var etag: String? = "\"v1\""
    @Volatile var lastModified: String? = null
    @Volatile var disposition: String? = null
    @Volatile var contentType = "application/octet-stream"
    @Volatile var chunkDelayMillis = 0L
    @Volatile var chunked = false
    /** The next N body responses are cut off after this many bytes. */
    val dropNext = AtomicInteger(0)
    @Volatile var dropAfter = 1000
    val throttleNext = AtomicInteger(0)
    @Volatile var maxParallel = Int.MAX_VALUE
    @Volatile var requiredCookie: String? = null
    @Volatile var gone = false
    /** While true every connection is closed without an answer and running bodies are cut. */
    @Volatile var outage = false
    val unavailableNext = AtomicInteger(0)
    /** The next N bodies stop sending after [dropAfter] bytes but stay open. */
    val stallNext = AtomicInteger(0)
    @Volatile var keepAlive = false
    /** The body whose range starts at byte 0 is sent this slowly (milliseconds per 8 KB). */
    @Volatile var slowFirstMillis = 0L
    val sockets = AtomicInteger(0)
    val requests = CopyOnWriteArrayList<Request>()
    private val parallel = AtomicInteger(0)
    val peak = AtomicInteger(0)

    private val server = ServerSocket(0, 100, InetAddress.getByName("127.0.0.1"))
    fun url(path: String = "/file.bin") = "http://127.0.0.1:${server.localPort}$path"

    private val acceptor = Thread {
        while (!server.isClosed) {
            val s = runCatching { server.accept() }.getOrNull() ?: break
            sockets.incrementAndGet()
            Thread {
                runCatching { val input = s.getInputStream().buffered(); while (serve(s, input)) { /* next request */ } }
                runCatching { s.close() }
            }.apply { isDaemon = true }.start()
        }
    }.apply { isDaemon = true; start() }

    private fun line(i: InputStream): String {
        val b = StringBuilder()
        while (true) {
            val c = i.read()
            if (c < 0 || c == '\n'.code) break
            if (c != '\r'.code) b.append(c.toChar())
        }
        return b.toString()
    }

    /** Returns true when the socket may carry another request. */
    private fun serve(s: Socket, input: InputStream): Boolean {
        val out = s.getOutputStream()
        val first = line(input).split(" ")
        if (first.size < 2) return false
        val headers = HashMap<String, String>()
        while (true) {
            val l = line(input)
            if (l.isEmpty()) break
            headers[l.substringBefore(':').trim().lowercase()] = l.substringAfter(':').trim()
        }
        val body = ByteArray(headers["content-length"]?.toInt() ?: 0)
        var at = 0
        while (at < body.size) { val n = input.read(body, at, body.size - at); if (n < 0) break; at += n }
        val req = Request(first[0], first[1], headers, String(body))
        requests.add(req)
        if (outage) return false

        fun head(status: String, extra: List<String>) {
            out.write((listOf("HTTP/1.1 $status", "Connection: ${if (keepAlive) "keep-alive" else "close"}") + extra + "" + "").joinToString("\r\n").toByteArray())
            out.flush()
        }
        if (req.path.startsWith("/redirect")) {
            head("302 Found", listOf("Location: /file.bin", "Set-Cookie: hop=yes; Path=/", "Content-Length: 0")); return keepAlive
        }
        if (gone && !req.path.startsWith("/new")) { head("403 Forbidden", listOf("Content-Length: 0")); return keepAlive }
        requiredCookie?.let {
            if (headers["cookie"]?.contains(it) != true) { head("401 Unauthorized", listOf("Content-Length: 0")); return keepAlive }
        }
        if (throttleNext.getAndDecrement() > 0) { head("429 Too Many Requests", listOf("Content-Length: 0", "Retry-After: 0")); return keepAlive }
        if (unavailableNext.getAndDecrement() > 0) { head("503 Service Unavailable", listOf("Content-Length: 0")); return keepAlive }

        val live = parallel.incrementAndGet()
        try {
            if (live > maxParallel) { head("503 Busy", listOf("Content-Length: 0")); return keepAlive }
            peak.getAndUpdate { maxOf(it, live) }
            val d = data
            var from = 0
            var to = d.size - 1
            var partial = false
            val range = headers["range"]
            val ifRange = headers["if-range"]
            if (ranges && range != null && (ifRange == null || ifRange == etag || ifRange == lastModified)) {
                val m = Regex("bytes=(\\d+)-(\\d*)").find(range)!!
                from = m.groupValues[1].toInt()
                if (m.groupValues[2].isNotEmpty()) to = minOf(to, m.groupValues[2].toInt())
                if (from >= d.size) { head("416 Range Not Satisfiable", listOf("Content-Length: 0")); return keepAlive }
                partial = true
            }
            val length = to - from + 1
            val extra = ArrayList<String>()
            extra.add("Content-Type: $contentType")
            if (partial) extra.add("Content-Range: bytes $from-$to/${d.size}")
            if (chunked) extra.add("Transfer-Encoding: chunked") else extra.add("Content-Length: $length")
            etag?.let { extra.add("ETag: $it") }
            lastModified?.let { extra.add("Last-Modified: $it") }
            disposition?.let { extra.add("Content-Disposition: $it") }
            head(if (partial) "206 Partial Content" else "200 OK", extra)
            val cut = if (dropNext.getAndDecrement() > 0) dropAfter else Int.MAX_VALUE
            var sent = 0
            val stall = stallNext.getAndDecrement() > 0
            val delay = if (from == 0 && slowFirstMillis > 0) slowFirstMillis else chunkDelayMillis
            while (sent < length) {
                if (outage) return false
                if (stall && sent >= dropAfter) { Thread.sleep(30_000); return false }
                val n = minOf(8192, length - sent, cut - sent)
                if (n <= 0) return false
                if (chunked) out.write("${n.toString(16)}\r\n".toByteArray())
                out.write(d, from + sent, n)
                if (chunked) out.write("\r\n".toByteArray())
                out.flush()
                sent += n
                if (delay > 0) Thread.sleep(delay)
            }
            if (chunked) { out.write("0\r\n\r\n".toByteArray()); out.flush() }
            return keepAlive
        } finally {
            parallel.decrementAndGet()
        }
    }

    override fun close() { server.close() }
}
