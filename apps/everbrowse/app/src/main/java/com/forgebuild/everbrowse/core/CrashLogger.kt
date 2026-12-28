package com.forgebuild.everbrowse.core

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Local crash and WebView-error logger.
 * Stores stack traces only after stripping URL queries, fragments, tokens, cookies, emails,
 * and profile identifiers so Victor can safely copy and paste a report.
 */
object CrashLogger {
    private val URL_QUERY_OR_FRAGMENT = Regex("""(https?://[^\s?#"'<>]+|content://[^\s?#"'<>]+|[a-zA-Z][a-zA-Z0-9+.-]*://[^\s?#"'<>]+)[?#][^\s"'<>,)]+""")
    private val AUTH_HEADER = Regex("""(?i)(Bearer|Basic)\s+[A-Za-z0-9._~+/=-]+""")
    private val SECRET_PARAM = Regex("""(?i)(access_token|id_token|refresh_token|auth_token|token|code|state|nonce|client_secret|password|passwd|session|sessionid|cookie|set-cookie|sapisid|hsid|ssid|sid|apisid|key|api_key|apikey)=[^\s&;,"')]+""")
    private val COOKIE_HEADER = Regex("""(?i)(Cookie|Set-Cookie)\s*:\s*[^
]+""")
    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val PROFILE_ID = Regex("""p_[0-9a-fA-F]{16,}""")

    private const val MAX_BYTES = 32_768

    @Volatile private var reportFile: File? = null
    @Volatile private var eventFile: File? = null
    @Volatile private var metaProvider: () -> String = { "" }
    @Volatile private var installed = false

    fun install(dir: File, meta: () -> String = { "" }) {
        dir.mkdirs()
        reportFile = File(dir, "last_crash.txt")
        eventFile = File(dir, "last_event.txt")
        metaProvider = meta
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { recordThrowable("FATAL", thread.name, throwable) }
            previous?.uncaughtException(thread, throwable)
        }
    }

    /** Strips sensitive query strings, fragments, tokens, cookies, emails, and profile ids. */
    fun sanitize(raw: String): String {
        var out = raw
        out = COOKIE_HEADER.replace(out) { "${it.groupValues[1]}: <redacted>" }
        out = AUTH_HEADER.replace(out) { "${it.groupValues[1]} <redacted>" }
        out = URL_QUERY_OR_FRAGMENT.replace(out) { "${it.groupValues[1]}?<redacted>" }
        out = SECRET_PARAM.replace(out) { "${it.groupValues[1]}=<redacted>" }
        out = EMAIL.replace(out, "<email>")
        out = PROFILE_ID.replace(out, "p_<id>")
        return if (out.length > MAX_BYTES) out.take(MAX_BYTES) + "
...(truncated)" else out
    }

    fun formatThrowable(kind: String, threadName: String, throwable: Throwable, meta: String = "", nowMs: Long = System.currentTimeMillis()): String {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        return buildString {
            append("EverBrowse ").append(kind).append(" report
")
            append("Time: ").append(timestamp(nowMs)).append('
')
            if (meta.isNotBlank()) append(meta.trimEnd()).append('
')
            append("Thread: ").append(threadName).append('
')
            append(sanitize(sw.toString()).trimEnd()).append('
')
        }
    }

    fun recordThrowable(kind: String, threadName: String, throwable: Throwable) {
        val target = reportFile ?: return
        val text = formatThrowable(kind, threadName, throwable, runCatching { metaProvider() }.getOrDefault(""))
        runCatching { AtomicFiles.writeText(target, text) }
    }

    fun recordEvent(category: String, detail: String) {
        val target = eventFile ?: return
        val line = "${timestamp(System.currentTimeMillis())} [$category] ${sanitize(detail).replace('
', ' ').take(400)}"
        runCatching {
            val prev = if (target.isFile) target.readLines().takeLast(29) else emptyList()
            AtomicFiles.writeText(target, (prev + line).joinToString("
") + "
")
        }
    }

    fun lastReport(): String? {
        val crash = reportFile?.takeIf { it.isFile }?.readText()?.trim().orEmpty()
        val events = eventFile?.takeIf { it.isFile }?.readText()?.trim().orEmpty()
        return when {
            crash.isNotEmpty() && events.isNotEmpty() -> "$crash

Recent WebView events:
$events"
            crash.isNotEmpty() -> crash
            events.isNotEmpty() -> "No fatal crash recorded.

Recent WebView events:
$events"
            else -> null
        }
    }

    fun clear() {
        runCatching { reportFile?.delete() }
        runCatching { eventFile?.delete() }
    }

    private fun timestamp(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(ms))
}
