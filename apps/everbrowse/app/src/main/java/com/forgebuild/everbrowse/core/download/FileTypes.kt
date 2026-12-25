package com.forgebuild.everbrowse.core.download

import java.io.File
import java.net.URLDecoder

/**
 * Gives downloads a real extension. Android's guesser turns unknown or wildcard types
 * (image wildcards, octet-stream) into ".bin" and keeps opaque CDN ids as names.
 */
object FileTypes {
    private val byMime = mapOf(
        "image/jpeg" to "jpg", "image/jpg" to "jpg", "image/png" to "png", "image/gif" to "gif",
        "image/webp" to "webp", "image/avif" to "avif", "image/heic" to "heic", "image/svg+xml" to "svg",
        "image/bmp" to "bmp", "video/mp4" to "mp4", "video/webm" to "webm", "video/x-matroska" to "mkv",
        "video/quicktime" to "mov", "audio/mpeg" to "mp3", "audio/mp4" to "m4a", "audio/ogg" to "ogg",
        "audio/wav" to "wav", "audio/flac" to "flac", "application/pdf" to "pdf", "application/zip" to "zip",
        "application/gzip" to "gz", "application/x-7z-compressed" to "7z", "application/vnd.rar" to "rar",
        "application/json" to "json", "application/vnd.android.package-archive" to "apk",
        "application/epub+zip" to "epub", "text/plain" to "txt", "text/csv" to "csv", "text/html" to "html",
        "application/msword" to "doc",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx",
    )

    fun extensionFor(mime: String?): String? = byMime[mime?.substringBefore(';')?.trim()?.lowercase()]

    fun mimeFor(name: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext == "jpeg") return "image/jpeg"
        return byMime.entries.firstOrNull { it.value == ext }?.key
    }

    /** The type shown by a file's first bytes, if it is one of the common ones. */
    fun sniff(head: ByteArray): String? {
        fun at(offset: Int, text: String) =
            head.size >= offset + text.length && text.indices.all { head[offset + it] == text[it].code.toByte() }
        return when {
            at(0, "\u00ff\u00d8\u00ff") -> "image/jpeg"
            at(0, "\u0089PNG") -> "image/png"
            at(0, "GIF8") -> "image/gif"
            at(0, "RIFF") && at(8, "WEBP") -> "image/webp"
            at(0, "RIFF") && at(8, "WAVE") -> "audio/wav"
            at(4, "ftypavif") -> "image/avif"
            at(4, "ftypheic") -> "image/heic"
            at(4, "ftypM4A") -> "audio/mp4"
            at(4, "ftyp") -> "video/mp4"
            at(0, "%PDF") -> "application/pdf"
            at(0, "PK\u0003\u0004") -> "application/zip"
            at(0, "\u001f\u008b") -> "application/gzip"
            at(0, "ID3") -> "audio/mpeg"
            at(0, "OggS") -> "audio/ogg"
            else -> null
        }
    }

    fun sniff(file: File): String? = runCatching {
        file.inputStream().use { input ->
            val head = ByteArray(16)
            val n = input.read(head)
            if (n <= 0) null else sniff(head.copyOf(n))
        }
    }.getOrNull()

    /** True when the name says nothing about what the file is. */
    fun vague(name: String): Boolean {
        val ext = name.substringAfterLast('.', "")
        return ext.isEmpty() || ext.equals("bin", true) || ext.length > 8 || ext.any { !it.isLetterOrDigit() }
    }

    /** [name] with the extension its type calls for, when it lacks a meaningful one. */
    fun fix(name: String, mime: String?): String {
        if (!vague(name)) return name
        val ext = extensionFor(mime) ?: return name
        var stem = if (name.endsWith(".bin", true)) name.dropLast(4) else name
        // Opaque ids from image hosts are unreadable.
        if (stem.length > 40 && !stem.contains(' ')) {
            val kind = mime!!.substringBefore('/').takeIf { it == "image" || it == "video" || it == "audio" } ?: "file"
            stem = "$kind-" + Integer.toHexString(stem.hashCode()).padStart(8, '0')
        }
        return "$stem.$ext"
    }

    /** A first name from the address alone. */
    fun nameFromUrl(url: String): String {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return "download"
        val path = url.substringBefore('#').substringBefore('?').substringAfter("://").substringAfter('/', "")
        val last = path.trimEnd('/').substringAfterLast('/')
        return runCatching { URLDecoder.decode(last.replace("+", "%2B"), "UTF-8") }.getOrDefault(last)
            .ifBlank { "download" }
    }
}
