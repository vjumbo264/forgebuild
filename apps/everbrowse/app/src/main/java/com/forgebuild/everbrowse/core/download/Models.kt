package com.forgebuild.everbrowse.core.download

import com.forgebuild.everbrowse.core.*

enum class DownloadState { QUEUED, CONNECTING, DOWNLOADING, WAITING_NETWORK, PAUSED, NEEDS_LINK, COMPLETED, FAILED }

/** Byte range [start, end) of the target file; end = -1 while the size is unknown. */
class Segment(var start: Long, var end: Long, var done: Long = 0L) {
    val position: Long get() = start + done
    val remaining: Long get() = if (end < 0) Long.MAX_VALUE else end - position
    val finished: Boolean get() = end >= 0 && position >= end
    fun copy() = Segment(start, end, done)
}

data class DownloadRequest(
    val url: String,
    val fileName: String,
    val mimeType: String = "application/octet-stream",
    val userAgent: String? = null,
    val referer: String? = null,
    /** WebView profile whose cookies this download uses; null = default (guest). */
    val profile: String? = null,
    val postBody: String? = null,
    val postContentType: String? = null,
)

/** Persisted state of one download. Mutated only under the engine's per-task lock. */
class DownloadTask(
    val id: String,
    var url: String,
    var fileName: String,
    var mimeType: String,
    var userAgent: String?,
    var referer: String?,
    val profile: String?,
    val postBody: String?,
    val postContentType: String?,
    val directory: String,
    val created: Long,
) {
    var state = DownloadState.QUEUED
    var total = -1L
    var etag: String? = null
    var lastModified: String? = null
    var namedByServer = false
    var acceptsRanges = false
    var segments: MutableList<Segment> = mutableListOf()
    var error: String? = null
    var finalPath: String? = null
    var speed = 0L

    val downloaded: Long get() = segments.sumOf { it.done }
    val partName: String get() = ".everbrowse-$id.part"

    fun snapshot(): DownloadTask = DownloadTask(
        id, url, fileName, mimeType, userAgent, referer, profile, postBody, postContentType, directory, created,
    ).also {
        it.state = state; it.total = total; it.etag = etag; it.lastModified = lastModified; it.namedByServer = namedByServer
        it.acceptsRanges = acceptsRanges; it.segments = segments.map { s -> s.copy() }.toMutableList()
        it.error = error; it.finalPath = finalPath; it.speed = speed
    }

    fun toJson(): String = Json.write(
        linkedMapOf(
            "id" to id, "url" to url, "fileName" to fileName, "mimeType" to mimeType,
            "userAgent" to userAgent, "referer" to referer, "profile" to profile,
            "postBody" to postBody, "postContentType" to postContentType,
            "directory" to directory, "created" to created, "state" to state.name, "total" to total,
            "etag" to etag, "lastModified" to lastModified, "namedByServer" to namedByServer, "ranges" to acceptsRanges,
            "error" to error, "finalPath" to finalPath,
            "segments" to segments.map { mapOf("s" to it.start, "e" to it.end, "d" to it.done) },
        ),
    )

    companion object {
        fun fromJson(text: String): DownloadTask {
            val m = Json.obj(text)
            val t = DownloadTask(
                m.str("id"), m.str("url"), m.str("fileName", "download"), m.str("mimeType"),
                m.strOrNull("userAgent"), m.strOrNull("referer"), m.strOrNull("profile"),
                m.strOrNull("postBody"), m.strOrNull("postContentType"), m.str("directory"), m.long("created"),
            )
            require(t.id.isNotBlank())
            t.state = runCatching { DownloadState.valueOf(m.str("state")) }.getOrDefault(DownloadState.PAUSED)
            t.total = m.long("total", -1)
            t.etag = m.strOrNull("etag"); t.lastModified = m.strOrNull("lastModified")
            t.namedByServer = m.bool("namedByServer")
            t.acceptsRanges = m.bool("ranges"); t.error = m.strOrNull("error"); t.finalPath = m.strOrNull("finalPath")
            t.segments = m.objects("segments").map { Segment(it.long("s"), it.long("e", -1), it.long("d")) }.toMutableList()
            return t
        }
    }
}

interface CookieSource {
    fun get(profile: String?, url: String): String?
    fun set(profile: String?, url: String, setCookie: String)

    object None : CookieSource {
        override fun get(profile: String?, url: String): String? = null
        override fun set(profile: String?, url: String, setCookie: String) {}
    }
}

data class EngineConfig(
    var connections: Int = 8,
    var maxActive: Int = 3,
    /** A segment is only split when each half keeps at least this many bytes. */
    var minSplit: Long = 512 * 1024,
    var maxRetries: Int = 8,
    var retryBaseMillis: Long = 1000,
    var retryMaxMillis: Long = 30_000,
    var connectTimeoutMillis: Int = 30_000,
    var readTimeoutMillis: Int = 30_000,
    var persistEveryMillis: Long = 700,
)
