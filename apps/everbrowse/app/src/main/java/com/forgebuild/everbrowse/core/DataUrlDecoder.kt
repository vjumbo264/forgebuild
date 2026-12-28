package com.forgebuild.everbrowse.core

import java.net.URLDecoder
import java.util.Base64

/** Decodes data: URLs into bytes and a MIME type for downloading generated files. */
object DataUrlDecoder {
    data class Decoded(val mimeType: String, val bytes: ByteArray, val suggestedExtension: String)

    private const val MAX_DECODED_BYTES = 50 * 1024 * 1024 // 50 MB safety cap

    fun decode(url: String): Decoded? {
        if (!url.startsWith("data:", ignoreCase = true)) return null
        val comma = url.indexOf(',')
        if (comma < 5) return null
        val header = url.substring(5, comma)
        val payload = url.substring(comma + 1)
        val parts = header.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        val isBase64 = parts.any { it.equals("base64", ignoreCase = true) }
        val mime = parts.firstOrNull { !it.equals("base64", ignoreCase = true) && !it.startsWith("charset=", ignoreCase = true) }
            ?.lowercase()
            ?.takeIf { it.contains('/') }
            ?: "text/plain"
        val bytes = runCatching {
            if (isBase64) {
                val cleaned = payload.filterNot { it.isWhitespace() }
                if ((cleaned.length * 3L) / 4L > MAX_DECODED_BYTES) return null
                Base64.getDecoder().decode(cleaned)
            } else {
                val text = URLDecoder.decode(payload.replace("+", "%2B"), "UTF-8")
                text.toByteArray(Charsets.UTF_8).also { if (it.size > MAX_DECODED_BYTES) return null }
            }
        }.getOrNull() ?: return null
        val ext = when {
            mime == "text/plain" -> "txt"
            mime == "text/html" -> "html"
            mime == "text/csv" -> "csv"
            mime == "application/json" -> "json"
            mime == "application/pdf" -> "pdf"
            mime == "image/png" -> "png"
            mime == "image/jpeg" -> "jpg"
            mime == "image/webp" -> "webp"
            mime == "image/svg+xml" -> "svg"
            mime == "image/gif" -> "gif"
            else -> "bin"
        }
        return Decoded(mimeType = mime, bytes = bytes, suggestedExtension = ext)
    }
}
