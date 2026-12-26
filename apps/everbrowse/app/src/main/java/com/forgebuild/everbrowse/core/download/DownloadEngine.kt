package com.forgebuild.everbrowse.core.download

import com.forgebuild.everbrowse.core.AtomicFiles
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Multi-connection download engine with dynamic segmentation.
 *
 * One controller thread per active download owns the task; workers fetch byte ranges and write into
 * one preallocated file keyed by download id. A worker with nothing left takes the second half of the
 * largest remaining range. Progress is persisted only after the data is forced to disk.
 */
class DownloadEngine(
    private val stateDir: File,
    val config: EngineConfig,
    private val cookies: CookieSource = CookieSource.None,
    private val isOnline: () -> Boolean = { true },
    private val listener: (DownloadTask) -> Unit = {},
) {
    private val lock = Object()
    private val tasks = LinkedHashMap<String, DownloadTask>()
    private val runs = HashMap<String, Run>()
    /** Last run thread per task, so a new run never starts while an old writer is alive. */
    private val previous = HashMap<String, Thread>()

    init {
        stateDir.mkdirs()
        stateDir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { f -> runCatching { DownloadTask.fromJson(f.readText()) }.getOrNull() }
            .sortedBy { it.created }
            .forEach { t ->
                // Anything that was running when the process died goes back in the queue.
                if (t.state in ACTIVE || t.state == DownloadState.QUEUED) t.state = DownloadState.QUEUED
                tasks[t.id] = t
            }
    }

    /** Starts queued downloads; call once after construction. */
    fun start() = schedule()

    fun all(): List<DownloadTask> = synchronized(lock) { tasks.values.map { it.snapshot() } }

    fun get(id: String): DownloadTask? = synchronized(lock) { tasks[id]?.snapshot() }

    fun add(request: DownloadRequest, directory: File, paused: Boolean = false): String {
        val task = DownloadTask(
            UUID.randomUUID().toString(), request.url, FileNames.sanitize(request.fileName), request.mimeType,
            request.userAgent, request.referer, request.profile, request.postBody, request.postContentType,
            directory.absolutePath, System.currentTimeMillis(),
        )
        if (paused) task.state = DownloadState.PAUSED
        synchronized(lock) { tasks[task.id] = task; save(task) }
        publish(task)
        schedule()
        return task.id
    }

    fun pause(id: String) {
        var run: Run? = null
        val task = synchronized(lock) {
            val t = tasks[id] ?: return
            if (t.state !in ACTIVE && t.state != DownloadState.QUEUED) return
            run = runs.remove(id)
            t.state = DownloadState.PAUSED
            t.speed = 0
            save(t)
            t
        }
        run?.stopNow()
        publish(task)
        schedule()
    }

    fun pauseAll() = all().forEach { pause(it.id) }

    /** The phone moved to another network: old sockets are dead, so reconnect at once. */
    fun networkChanged() = synchronized(lock) { runs.values.toList() }.forEach { it.kick() }

    fun resume(id: String) {
        val task = synchronized(lock) {
            val t = tasks[id] ?: return
            if (t.state != DownloadState.PAUSED && t.state != DownloadState.FAILED && t.state != DownloadState.NEEDS_LINK) return
            // A server without ranges cannot continue: keep what is there until the user chooses to restart.
            if (!t.acceptsRanges && t.downloaded > 0) {
                t.state = DownloadState.FAILED
                t.error = CANNOT_RESUME
            } else {
                t.state = DownloadState.QUEUED
                t.error = null
            }
            save(t)
            t
        }
        publish(task)
        schedule()
    }

    /** Throws away the partial data, at the user's request, and starts again from the beginning. */
    fun restart(id: String) {
        pause(id)
        val old = synchronized(lock) { previous[id] }
        old?.join(5_000)
        synchronized(lock) {
            val t = tasks[id] ?: return
            if (t.state == DownloadState.COMPLETED) return
            File(t.directory, t.partName).delete()
            t.segments = mutableListOf()
            t.total = -1
            t.etag = null
            t.lastModified = null
            t.acceptsRanges = false
            t.state = DownloadState.PAUSED
            save(t)
        }
        resume(id)
    }

    /** Attaches a new link to an existing partial file. The data is checked against it before reuse. */
    fun refreshLink(id: String, url: String, userAgent: String?, referer: String?) {
        var run: Run? = null
        synchronized(lock) {
            val t = tasks[id] ?: return
            if (t.state == DownloadState.COMPLETED) return
            run = runs.remove(id)
            t.url = url
            if (userAgent != null) t.userAgent = userAgent
            if (referer != null) t.referer = referer
            t.etag = null
            t.lastModified = null
            t.state = DownloadState.PAUSED
            save(t)
        }
        run?.stopNow()
        resume(id)
    }

    /** Removes a download. The partial file always goes; a finished file only if [deleteFile]. */
    fun remove(id: String, deleteFile: Boolean = false) {
        val (task, run) = synchronized(lock) {
            val t = tasks.remove(id) ?: return
            val r = runs.remove(id)
            File(stateDir, "$id.json").delete()
            t to r
        }
        run?.stopNow()
        val old = synchronized(lock) { previous.remove(id) }
        if (run != null || old?.isAlive == true) old?.join(5_000)
        File(task.directory, task.partName).delete()
        if (deleteFile) task.finalPath?.let { File(it).delete() }
        publish(task)
        schedule()
    }

    fun shutdown() {
        val (running, threads) = synchronized(lock) {
            val r = runs.values.toList()
            runs.clear()
            r to previous.values.toList()
        }
        running.forEach { it.stopNow() }
        threads.forEach { it.join(5_000) }
    }

    private fun schedule() {
        synchronized(lock) {
            for (t in tasks.values) {
                if (runs.size >= config.maxActive) break
                if (t.state != DownloadState.QUEUED || t.id in runs) continue
                t.state = DownloadState.CONNECTING
                val run = Run(t, previous[t.id])
                runs[t.id] = run
                previous[t.id] = run.thread
                run.thread.start()
            }
        }
    }

    private fun save(t: DownloadTask) {
        if (tasks[t.id] === t) AtomicFiles.writeText(File(stateDir, "${t.id}.json"), t.toJson())
    }

    private fun publish(t: DownloadTask) {
        val snap = synchronized(lock) { t.snapshot() }
        runCatching { listener(snap) }
    }

    // ------------------------------------------------------------------ one download

    private class Changed(message: String) : IOException(message)
    private class Fatal(message: String, val needsLink: Boolean = false) : IOException(message)
    private class Throttled(val code: Int, val retryAfterMillis: Long) : IOException("Server returned HTTP $code")
    /** 401/403/404/410: believed only after several tries, or at once when extra connections can be dropped. */
    private class Gone(val fatal: Fatal) : IOException(fatal.message)

    /** Retry bookkeeping of one connection. */
    private class Worker { var failures = 0; var gone = 0 }

    private class Opened(val conn: HttpURLConnection, val code: Int, val url: String)

    private inner class Run(val task: DownloadTask, private val predecessor: Thread?) {
        @Volatile private var stopped = false
        @Volatile private var abort = false
        private val connections = HashSet<HttpURLConnection>()
        private val owned = HashSet<Segment>()
        private var targetWorkers = 1
        private var liveWorkers = 0
        @Volatile private var epoch = 0
        private var refusedAt = 0L
        private var fatal: Fatal? = null
        private var changed: Changed? = null
        private val workers = ArrayList<Thread>()
        private var file: RandomAccessFile? = null

        val thread = Thread({ control() }, "dl-${task.id.take(8)}").apply { isDaemon = true }

        fun stopNow() {
            stopped = true
            disconnectAll()
            thread.interrupt()
        }

        private val halted get() = stopped || abort

        fun kick() { epoch++; disconnectAll() }

        private fun disconnectAll() {
            val copy = synchronized(connections) { connections.toList() }
            copy.forEach { runCatching { it.disconnect() } }
        }

        private fun current() = synchronized(lock) { runs[task.id] === this }

        private fun setState(s: DownloadState) {
            synchronized(lock) { if (runs[task.id] !== this || task.state == s) return; task.state = s; save(task) }
            publish(task)
        }

        private fun control() {
            var restarts = 0
            val hadData = synchronized(lock) { task.downloaded > 0 }
            try {
                predecessor?.join()
                while (!stopped) {
                    try {
                        attempt()
                        return
                    } catch (e: Changed) {
                        if (hadData || synchronized(lock) { task.downloaded > 0 && task.acceptsRanges }) {
                            throw Fatal("The file on the server is different (${e.message}). Restart to download it from the beginning.")
                        }
                        if (++restarts > 3) throw Fatal("The file keeps changing on the server")
                        discardProgress()
                    }
                }
            } catch (_: InterruptedException) {
                // paused or removed
            } catch (e: Fatal) {
                finishWithError(if (e.needsLink) DownloadState.NEEDS_LINK else DownloadState.FAILED, e.message)
            } catch (e: java.io.FileNotFoundException) {
                finishWithError(DownloadState.FAILED, STORAGE_LOST)
            } catch (e: SecurityException) {
                finishWithError(DownloadState.FAILED, STORAGE_LOST)
            } catch (e: Exception) {
                finishWithError(DownloadState.FAILED, reason(e))
            } finally {
                stopWorkers()
                // Also reached on pause: record how far the writers got.
                persist(force = true)
                runCatching { file?.close() }
                synchronized(lock) { if (runs[task.id] === this) runs.remove(task.id) }
                schedule()
            }
        }

        private fun finishWithError(state: DownloadState, message: String?) {
            stopWorkers()
            synchronized(lock) {
                if (runs[task.id] !== this || stopped) return
                task.state = state
                task.error = message
                task.speed = 0
                save(task)
                runs.remove(task.id)
            }
            publish(task)
        }

        private fun stopWorkers() {
            abort = true
            disconnectAll()
            workers.forEach { it.interrupt() }
            var interrupted = false
            for (w in workers) while (w.isAlive) {
                try { w.join(200); if (w.isAlive) disconnectAll() } catch (_: InterruptedException) { interrupted = true }
            }
            workers.clear()
            if (interrupted) Thread.currentThread().interrupt()
        }

        private fun discardProgress() {
            stopWorkers()
            runCatching { file?.close() }
            file = null
            synchronized(lock) {
                File(task.directory, task.partName).delete()
                task.segments = mutableListOf()
                task.total = -1
                task.etag = null
                task.lastModified = null
                task.acceptsRanges = false
                save(task)
            }
        }

        private fun attempt() {
            stopWorkers()
            abort = false
            fatal = null
            changed = null
            refusedAt = 0
            synchronized(lock) { owned.clear(); liveWorkers = 0; task.retryReason = null; task.attempt = 0 }
            val dir = File(task.directory).apply { mkdirs() }
            val part = File(dir, task.partName)

            // POST bodies and servers without ranges cannot continue a partial file.
            val resumable = task.acceptsRanges && task.total > 0 && part.isFile &&
                part.length() == task.total && task.postBody == null && task.segments.isNotEmpty()
            var first: Pair<Segment, Opened>? = null
            if (!resumable) {
                synchronized(lock) { task.segments = mutableListOf() }
                part.delete()
                first = probe()
            }
            file = RandomAccessFile(part, "rw")
            if (task.total > 0 && file!!.length() != task.total) {
                if (dir.usableSpace in 1 until task.total) throw Fatal("Not enough free space")
                file!!.setLength(task.total)
            }
            if (resumable && task.etag == null && task.lastModified == null) verifySample()
            synchronized(lock) {
                targetWorkers = if (task.acceptsRanges && task.total > 0) config.connections.coerceIn(1, 32) else 1
            }
            setState(DownloadState.DOWNLOADING)

            synchronized(lock) { first?.let { owned.add(it.first) } }
            first?.let { spawn(it) }

            var lastBytes = task.downloaded
            var lastTime = System.nanoTime()
            var lastSave = 0L
            while (!halted) {
                synchronized(lock) {
                    // Spawn only while there is a range to take or split.
                    while (liveWorkers < targetWorkers) {
                        val next = claim() ?: break
                        next.link = Link.CONNECTING
                        spawn(next to null)
                    }
                }
                val done = synchronized(lock) {
                    liveWorkers == 0 && (task.segments.all { it.finished } || fatal != null || changed != null)
                }
                if (done || fatal != null || changed != null) break
                Thread.sleep(50)
                updateState()
                val now = System.nanoTime()
                if ((now - lastSave) / 1_000_000 >= config.persistEveryMillis) {
                    lastSave = now
                    persist()
                    val bytes = synchronized(lock) { task.downloaded }
                    val seconds = (now - lastTime) / 1e9
                    if (seconds > 0.2) {
                        val instant = ((bytes - lastBytes).coerceAtLeast(0) / seconds).toLong()
                        synchronized(lock) { task.speed = if (task.speed == 0L) instant else (task.speed * 2 + instant) / 3 }
                        lastBytes = bytes
                        lastTime = now
                    }
                    publish(task)
                    regrow(bytes)
                }
            }
            stopWorkers()
            if (stopped) return
            persist(force = true)
            changed?.let { throw it }
            fatal?.let { throw it }
            complete(part)
        }

        private var grownAt = 0L
        private var grownBytes = 0L

        private fun regrow(bytes: Long) {
            val now = System.currentTimeMillis()
            synchronized(lock) {
                val wanted = if (task.acceptsRanges && task.total > 0) config.connections.coerceIn(1, 32) else 1
                if (targetWorkers >= wanted || now - maxOf(refusedAt, grownAt) < config.regrowMillis || bytes <= grownBytes) return
                targetWorkers++
                grownAt = now
                grownBytes = bytes
            }
        }

        /** The state follows what the connections are doing. */
        private fun updateState() {
            val state = synchronized(lock) {
                val links = owned.map { it.link }
                when {
                    !isOnline() -> DownloadState.WAITING_NETWORK
                    Link.RECEIVING in links -> DownloadState.DOWNLOADING
                    Link.RETRYING in links -> DownloadState.RETRYING
                    else -> if (task.state == DownloadState.WAITING_NETWORK) DownloadState.CONNECTING else task.state
                }
            }
            if (state == DownloadState.RETRYING || state == DownloadState.WAITING_NETWORK) synchronized(lock) { task.speed = 0 }
            setState(state)
        }

        /** Saves segment offsets only after the bytes they describe are durable. */
        private fun persist(force: Boolean = false) {
            val f = file ?: return
            val copy = synchronized(lock) { task.segments.map { it.copy() } }
            runCatching { f.fd.sync() }.onFailure { return }
            synchronized(lock) {
                if (tasks[task.id] !== task) return
                if (!force && runs[task.id] !== this) return
                val snap = task.snapshot()
                snap.segments = copy.toMutableList()
                AtomicFiles.writeText(File(stateDir, "${task.id}.json"), snap.toJson())
            }
        }

        private fun complete(part: File) {
            val size = file!!.length()
            val expected = synchronized(lock) { if (task.total >= 0) task.total else task.downloaded }
            val covered = synchronized(lock) {
                var at = 0L
                task.segments.sortedBy { it.start }.all { s -> (s.start == at && s.finished).also { at = s.end } } && at == expected
            }
            if (!covered || size != expected) throw Fatal("Size check failed: have $size of $expected bytes")
            file!!.fd.sync()
            file!!.close()
            file = null
            synchronized(lock) {
                if (stopped || runs[task.id] !== this) return
                val target = synchronized(FINAL_NAMES) {
                    var wanted = task.fileName
                    if (FileTypes.vague(wanted) && !task.namedByServer) wanted = FileTypes.fix(wanted, FileTypes.sniff(part))
                    val t = FileNames.unique(File(task.directory), wanted)
                    if (!part.renameTo(t)) throw Fatal("Could not save the finished file")
                    t
                }
                task.finalPath = target.absolutePath
                task.fileName = target.name
                task.total = expected
                task.state = DownloadState.COMPLETED
                task.speed = 0
                task.error = null
                save(task)
                runs.remove(task.id)
            }
            publish(task)
        }

        private fun open(range: String?, validator: String?): Opened {
            var url = task.url
            var method = if (task.postBody != null) "POST" else "GET"
            repeat(12) {
                if (halted) throw InterruptedException()
                val u = URL(url)
                if (u.protocol != "http" && u.protocol != "https") throw Fatal("Unsupported link")
                val conn = u.openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = config.connectTimeoutMillis
                conn.readTimeout = config.readTimeoutMillis
                conn.useCaches = false
                // identity keeps byte offsets equal to file offsets
                conn.setRequestProperty("Accept-Encoding", "identity")
                conn.setRequestProperty("Accept", "*/*")
                task.userAgent?.takeIf { it.isNotBlank() }?.let { conn.setRequestProperty("User-Agent", it) }
                task.referer?.takeIf { it.startsWith("http") }?.let { conn.setRequestProperty("Referer", it) }
                cookies.get(task.profile, url)?.takeIf { it.isNotBlank() }?.let { conn.setRequestProperty("Cookie", it) }
                if (range != null) conn.setRequestProperty("Range", range)
                if (validator != null) conn.setRequestProperty("If-Range", validator)
                synchronized(connections) { connections.add(conn) }
                if (halted) { conn.disconnect(); throw InterruptedException() }
                if (method == "POST") {
                    conn.requestMethod = "POST"
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", task.postContentType ?: "application/x-www-form-urlencoded")
                    conn.outputStream.use { it.write(task.postBody.orEmpty().toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                if (code < 0) throw IOException("No valid answer")
                run {
                    conn.headerFields.entries.filter { it.key.equals("Set-Cookie", true) }
                        .flatMap { it.value }.forEach { cookies.set(task.profile, url, it) }
                }
                if (code in REDIRECTS) {
                    val location = conn.getHeaderField("Location") ?: throw IOException("Redirect without a location")
                    release(conn)
                    url = URL(u, location).toString()
                    if (code != 307 && code != 308) method = "GET"
                } else {
                    return Opened(conn, code, url)
                }
            }
            throw Fatal("Too many redirects")
        }

        private fun release(conn: HttpURLConnection) {
            synchronized(connections) { connections.remove(conn) }
            conn.disconnect()
        }

        private fun statusError(o: Opened, havePartial: Boolean): IOException {
            val code = o.code
            val retryAfter = o.conn.getHeaderField("Retry-After")?.toLongOrNull()?.coerceIn(0, 120) ?: 0
            release(o.conn)
            return when (code) {
                429, 503 -> Throttled(code, retryAfter * 1000)
                401, 403, 404, 410 -> Fatal("The link no longer works (HTTP $code)", needsLink = havePartial).let { if (havePartial) Gone(it) else it }
                416 -> Changed("Range not accepted")
                in 500..599, 408, 425 -> IOException("Server returned HTTP $code")
                else -> Fatal("Server returned HTTP $code")
            }
        }

        /** First request: learns size, range support and validators, and becomes the first worker's stream. */
        private fun probe(): Pair<Segment, Opened> {
            val worker = Worker()
            while (true) {
                try {
                    awaitNetwork()
                    var o = open(if (task.postBody == null) "bytes=0-" else null, null)
                    // An empty file cannot satisfy any range.
                    if (o.code == 416) { release(o.conn); o = open(null, null) }
                    if (o.code != 200 && o.code != 206) throw statusError(o, false)
                    val c = o.conn
                    val disposition = c.getHeaderField("Content-Disposition")
                    val mime = c.contentType?.substringBefore(';')?.trim().orEmpty()
                    val length = c.getHeaderFieldLong("Content-Length", -1)
                    var total = length
                    var ranges = false
                    if (o.code == 206) {
                        val cr = contentRange(c)
                        if (cr == null || cr.first != 0L) throw Fatal("Server sent an invalid range")
                        total = cr.second
                        ranges = total > 0 && task.postBody == null
                    }
                    val serverName = FileNames.fromContentDisposition(disposition)
                    var name = FileNames.sanitize(serverName ?: task.fileName)
                    // A name the server chose is kept, even a real ".bin".
                    if (serverName == null) name = FileTypes.fix(name, mime)
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext in BINARY && mime.contains("html") && disposition?.contains("attachment", true) != true) {
                        release(c)
                        throw Fatal("The site sent a web page instead of the file. Sign in or finish its check in the tab, then download again.", needsLink = true)
                    }
                    return synchronized(lock) {
                        task.fileName = name
                        task.namedByServer = serverName != null
                        if (mime.isNotBlank() && mime != "text/html" && mime != "application/octet-stream") task.mimeType = mime
                        task.total = total
                        task.acceptsRanges = ranges
                        task.etag = c.getHeaderField("ETag")?.takeUnless { it.startsWith("W/") }
                        task.lastModified = c.getHeaderField("Last-Modified")
                        val seg = Segment(0, total)
                        task.segments = mutableListOf(seg)
                        save(task)
                        seg to o
                    }
                } catch (e: Fatal) {
                    throw e
                } catch (e: Changed) {
                    throw Fatal(e.message ?: "Server refused the request")
                } catch (e: IOException) {
                    if (halted) throw InterruptedException()
                    retryAlone(worker, e, DownloadState.CONNECTING)
                }
            }
        }

        /** Retrying while no other connection exists yet. */
        private fun retryAlone(worker: Worker, e: IOException, after: DownloadState) {
            if (e is Gone && ++worker.gone >= PERMANENT_TRIES) throw e.fatal
            setState(if (isOnline()) DownloadState.RETRYING else DownloadState.WAITING_NETWORK)
            if (!backoff(worker, e)) throw Fatal(reason(e))
            setState(after)
        }

        /** Without a validator, compare some already downloaded bytes with the server before reusing them. */
        private fun verifySample() {
            val seg = synchronized(lock) { task.segments.filter { it.done > 0 }.maxByOrNull { it.done }?.copy() } ?: return
            val size = minOf(seg.done, 4096L).toInt()
            val from = seg.position - size
            val worker = Worker()
            while (true) {
                try {
                    awaitNetwork()
                    val o = open("bytes=$from-${from + size - 1}", null)
                    if (o.code == 200) { release(o.conn); throw Changed("Server no longer resumes") }
                    if (o.code != 206) throw statusError(o, true)
                    if (contentRange(o.conn)?.second != task.total) { release(o.conn); throw Changed("Size changed") }
                    val remote = ByteArray(size)
                    o.conn.inputStream.use { input -> readFully(input, remote) }
                    release(o.conn)
                    val local = ByteArray(size)
                    file!!.seek(from)
                    file!!.readFully(local)
                    if (!remote.contentEquals(local)) throw Changed("Content changed")
                    synchronized(lock) {
                        task.etag = o.conn.getHeaderField("ETag")?.takeUnless { it.startsWith("W/") }
                        task.lastModified = o.conn.getHeaderField("Last-Modified")
                    }
                    return
                } catch (e: Fatal) {
                    throw e
                } catch (e: Changed) {
                    throw e
                } catch (e: IOException) {
                    if (halted) throw InterruptedException()
                    retryAlone(worker, e, DownloadState.DOWNLOADING)
                }
            }
        }

        private fun readFully(input: InputStream, into: ByteArray) {
            var at = 0
            while (at < into.size) {
                val n = input.read(into, at, into.size - at)
                if (n < 0) throw IOException("Connection ended early")
                at += n
            }
        }

        /** Returns true if it had to wait. */
        private fun awaitNetwork(): Boolean {
            if (isOnline()) return false
            if (file == null) setState(DownloadState.WAITING_NETWORK)
            while (!isOnline()) {
                if (halted) throw InterruptedException()
                Thread.sleep(100)
            }
            if (file == null) setState(DownloadState.CONNECTING)
            return true
        }

        /** Waits before the next attempt: doubling up to the cap. False when the retry limit is used up. */
        private fun backoff(worker: Worker, e: IOException, segment: Segment? = null): Boolean {
            if (awaitNetwork()) { worker.failures = 0; return true }
            val n = ++worker.failures
            val max = config.maxRetries
            if (max >= 0 && n > max) return false
            val wait = maxOf(
                (config.retryBaseMillis shl (n - 1).coerceAtMost(16)).coerceAtMost(config.retryMaxMillis),
                (e as? Throttled)?.retryAfterMillis ?: 0,
            )
            val started = epoch
            synchronized(lock) {
                segment?.link = Link.RETRYING
                task.retryReason = reason(e)
                task.attempt = n
                task.retryAt = System.currentTimeMillis() + wait
            }
            publish(task)
            val until = System.nanoTime() + wait * 1_000_000
            while (System.nanoTime() < until) {
                if (halted) throw InterruptedException()
                // A new network or a lost one ends the wait early.
                if (epoch != started || !isOnline()) { awaitNetwork(); worker.failures = 0; break }
                Thread.sleep(minOf(50, wait))
            }
            synchronized(lock) { segment?.link = Link.CONNECTING }
            return true
        }

        /** Next range for a free worker: an unowned one, else half of the largest one being fetched. */
        private fun claim(): Segment? {
            task.segments.firstOrNull { !it.finished && it !in owned }?.let { owned.add(it); return it }
            if (!task.acceptsRanges || task.total <= 0) return null
            val victim = owned.filter { !it.finished }.maxByOrNull { it.remaining } ?: return null
            if (victim.remaining < config.minSplit * 2) return null
            val middle = victim.position + victim.remaining / 2
            val half = Segment(middle, victim.end)
            victim.end = middle
            task.segments.add(half)
            owned.add(half)
            return half
        }

        /** Must be called under [lock] or before other workers exist. */
        private fun spawn(job: Pair<Segment, Opened?>) {
            synchronized(lock) { liveWorkers++ }
            val w = Thread({ work(job.first, job.second) }, "dl-w-${task.id.take(8)}").apply { isDaemon = true }
            synchronized(workers) { workers.add(w) }
            w.start()
        }

        /** Leaves if other connections can carry on; the segment is then free for them. */
        private fun shrink(): Boolean = synchronized(lock) {
            if (liveWorkers <= 1) false else {
                targetWorkers = maxOf(1, minOf(targetWorkers, liveWorkers) - 1)
                refusedAt = System.currentTimeMillis()
                true
            }
        }

        private fun work(initial: Segment, initialStream: Opened?) {
            var segment: Segment? = initial
            var stream = initialStream
            val worker = Worker()
            try {
                while (segment != null && !halted && fatal == null && changed == null) {
                    val current: Segment = segment
                    var failure: IOException? = null
                    try {
                        fetch(worker, current, stream)
                        segment = synchronized(lock) {
                            current.link = Link.IDLE
                            owned.remove(current)
                            if (liveWorkers > targetWorkers) null else claim()?.also { it.link = Link.CONNECTING }
                        }
                    } catch (e: Changed) {
                        changed = e
                    } catch (e: Fatal) {
                        fatal = e
                    } catch (e: IOException) {
                        failure = e
                    } catch (e: RuntimeException) {
                        failure = IOException(e)
                    }
                    stream = null
                    val e = failure ?: continue
                    if (halted) break
                    if (!task.acceptsRanges) {
                        // One stream that cannot be resumed: start the segment again.
                        synchronized(lock) { current.done = 0 }
                    }
                    val othersReceive = synchronized(lock) { owned.any { it !== current && it.link == Link.RECEIVING } }
                    // A server that refuses extra connections: use fewer instead of insisting.
                    if ((e is Throttled || e is Gone || (othersReceive && worker.failures >= 2)) && shrink()) break
                    if (e is Gone && ++worker.gone >= PERMANENT_TRIES) { fatal = e.fatal; break }
                    if (!backoff(worker, e, current)) {
                        if (!shrink()) fatal = Fatal(reason(e))
                        break
                    }
                }
            } catch (_: InterruptedException) {
            } catch (e: Exception) {
                if (!halted) fatal = Fatal(reason(e))
            } finally {
                synchronized(lock) {
                    segment?.let { it.link = Link.IDLE; owned.remove(it) }
                    liveWorkers--
                }
            }
        }

        private fun fetch(worker: Worker, segment: Segment, preopened: Opened?) {
            var o = preopened
            if (o == null) {
                awaitNetwork()
                if (task.acceptsRanges) {
                    val (from, to) = synchronized(lock) { segment.position to segment.end }
                    if (from >= to) return
                    val validator = task.etag ?: task.lastModified
                    o = open("bytes=$from-${to - 1}", validator)
                    if ((o.code == 200 || o.code == 206) && portal(o.conn)) { release(o.conn); throw IOException("Web page instead of the file") }
                    if (o.code == 200) { release(o.conn); throw Changed("The file changed on the server") }
                    if (o.code != 206) throw statusError(o, true)
                    val cr = contentRange(o.conn)
                    val etag = o.conn.getHeaderField("ETag")?.takeUnless { it.startsWith("W/") }
                    if (cr == null || cr.first != from || cr.second != task.total ||
                        (task.etag != null && etag != null && etag != task.etag)
                    ) {
                        release(o.conn)
                        throw Changed("The file changed on the server")
                    }
                } else {
                    synchronized(lock) { segment.done = 0 }
                    o = open(null, null)
                    if (o.code != 200) throw statusError(o, false)
                    val length = o.conn.getHeaderFieldLong("Content-Length", -1)
                    if (task.total >= 0 && length >= 0 && length != task.total) { release(o.conn); throw Changed("Size changed") }
                }
            }
            val conn = o.conn
            val expected = conn.getHeaderFieldLong("Content-Length", -1)
            var received = 0L
            var input: InputStream? = null
            try {
                input = conn.inputStream
                val buffer = ByteArray(64 * 1024)
                while (!halted) {
                    val want = synchronized(lock) { minOf(buffer.size.toLong(), segment.remaining).toInt() }
                    if (want <= 0) return
                    val n = input.read(buffer, 0, want)
                    if (n < 0) {
                        synchronized(lock) {
                            if (segment.end < 0) {
                                segment.end = segment.position
                                task.total = segment.end
                                file!!.setLength(segment.end)
                                return
                            }
                        }
                        throw IOException("Connection ended early")
                    }
                    received += n
                    synchronized(lock) {
                        // The end may have moved while reading: another worker took the tail.
                        val take = minOf(n.toLong(), segment.remaining).toInt()
                        if (take > 0) {
                            // Not FileChannel: an interrupt would close it under every other writer.
                            try {
                                file!!.seek(segment.position)
                                file!!.write(buffer, 0, take)
                            } catch (e: IOException) {
                                val full = File(task.directory).usableSpace < buffer.size * 4L
                                throw Fatal(if (full) "Not enough free space" else STORAGE_LOST)
                            }
                            segment.done += take
                            segment.link = Link.RECEIVING
                            // Without ranges every retry starts over, so partial data is not progress.
                            if (task.acceptsRanges) { worker.failures = 0; worker.gone = 0; task.retryReason = null; task.attempt = 0 }
                        }
                    }
                }
                throw InterruptedException()
            } finally {
                // A response read to its end leaves the socket open for this connection's next part.
                if (!halted && expected >= 0 && received == expected && input != null) {
                    synchronized(connections) { connections.remove(conn) }
                    runCatching { input.close() }
                } else release(conn)
            }
        }

        private fun portal(c: HttpURLConnection) =
            c.contentType?.startsWith("text/html", true) == true && !task.mimeType.contains("html") &&
                !task.fileName.substringAfterLast('.').startsWith("htm", true)

        private fun contentRange(c: HttpURLConnection): Pair<Long, Long>? {
            val m = Regex("bytes\\s+(\\d+)-\\d+/(\\d+)").find(c.getHeaderField("Content-Range") ?: "") ?: return null
            return m.groupValues[1].toLong() to m.groupValues[2].toLong()
        }
    }

    companion object {
        const val STORAGE_LOST = "Storage access was lost. Allow it, then retry."
        private const val PERMANENT_TRIES = 3

        /** Plain words for a failure; no class names or stack text reach the screen. */
        fun reason(e: Throwable): String = when (e) {
            is java.net.SocketTimeoutException -> "The server stopped responding"
            is java.net.UnknownHostException -> "Server not found"
            is java.net.ConnectException, is java.net.NoRouteToHostException -> "Could not connect"
            is javax.net.ssl.SSLException -> "Secure connection failed"
            is Throttled -> "The server is busy"
            is Fatal -> e.message ?: "Download failed"
            else -> if (e.message?.startsWith("Server returned HTTP 5") == true) "The server had an error" else "The connection closed"
        }

        const val CANNOT_RESUME = "This server cannot resume. Restart to download from the beginning."
        private val ACTIVE = setOf(DownloadState.CONNECTING, DownloadState.DOWNLOADING, DownloadState.WAITING_NETWORK, DownloadState.RETRYING)
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
        private val BINARY = setOf("apk", "zip", "rar", "7z", "tar", "gz", "iso", "bin", "pdf", "mp4", "mkv", "mp3", "exe", "dmg")
        private val FINAL_NAMES = Any()
    }
}
