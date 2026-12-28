package com.forgebuild.everbrowse.core

/** Pure-Kotlin helpers for WebView file chooser mode, accept types, capture type, and URI selection. */
object FileChooserHelper {
    /** Matches WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE. */
    const val MODE_OPEN_MULTIPLE = 1
    /** Matches WebChromeClient.FileChooserParams.MODE_OPEN_FOLDER (API 21+ internal / newer WebView). */
    const val MODE_OPEN_FOLDER = 2
    /** Matches WebChromeClient.FileChooserParams.MODE_SAVE. */
    const val MODE_SAVE = 3

    enum class CaptureKind { NONE, IMAGE, VIDEO, AUDIO }

    /**
     * Collects selected items in order: clipData entries first (used for multi-select on Android),
     * then single data URI, then camera/recorder fallback URI. Returns null when cancelled or empty.
     */
    fun <T> extractSelection(
        resultOk: Boolean,
        clipItems: List<T>,
        singleData: T?,
        captureFallback: T? = null,
    ): List<T>? {
        if (!resultOk) return null
        val out = LinkedHashSet<T>()
        clipItems.forEach { if (it != null) out.add(it) }
        if (out.isEmpty() && singleData != null) out.add(singleData)
        if (out.isEmpty() && captureFallback != null) out.add(captureFallback)
        return if (out.isEmpty()) null else out.toList()
    }

    fun isMultiple(mode: Int): Boolean = mode == MODE_OPEN_MULTIPLE

    fun isFolderMode(mode: Int): Boolean = mode == MODE_OPEN_FOLDER

    private val EXT_TO_MIME = mapOf(
        ".jpg" to "image/jpeg",
        ".jpeg" to "image/jpeg",
        ".png" to "image/png",
        ".gif" to "image/gif",
        ".webp" to "image/webp",
        ".svg" to "image/svg+xml",
        ".heic" to "image/heic",
        ".mp4" to "video/mp4",
        ".webm" to "video/webm",
        ".mov" to "video/quicktime",
        ".mkv" to "video/x-matroska",
        ".mp3" to "audio/mpeg",
        ".wav" to "audio/wav",
        ".m4a" to "audio/mp4",
        ".ogg" to "audio/ogg",
        ".pdf" to "application/pdf",
        ".txt" to "text/plain",
        ".csv" to "text/csv",
        ".json" to "application/json",
        ".xml" to "application/xml",
        ".html" to "text/html",
        ".zip" to "application/zip",
        ".doc" to "application/msword",
        ".docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        ".xls" to "application/vnd.ms-excel",
        ".xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        ".ppt" to "application/vnd.ms-powerpoint",
        ".pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    )

    /** Splits comma-separated acceptTypes and converts known file extensions to MIME types. */
    fun normalizeAcceptTypes(raw: Array<String>?): List<String> {
        if (raw == null || raw.isEmpty()) return emptyList()
        val result = LinkedHashSet<String>()
        raw.forEach { entry ->
            entry.split(',').forEach { token ->
                val t = token.trim().lowercase()
                when {
                    t.isEmpty() -> Unit
                    t == "*/*" -> result.add("*/*")
                    t.contains('/') -> result.add(t)
                    EXT_TO_MIME.containsKey(t) -> result.add(EXT_TO_MIME.getValue(t))
                }
            }
        }
        return if (result.contains("*/*") && result.size == 1) listOf("*/*")
        else result.filterNot { it == "*/*" }
    }

    /** Picks the capture intent when <input capture> is requested. */
    fun captureKind(captureEnabled: Boolean, rawAcceptTypes: Array<String>?): CaptureKind {
        if (!captureEnabled) return CaptureKind.NONE
        val types = normalizeAcceptTypes(rawAcceptTypes)
        return when {
            types.any { it.startsWith("video/") } -> CaptureKind.VIDEO
            types.any { it.startsWith("audio/") } -> CaptureKind.AUDIO
            else -> CaptureKind.IMAGE
        }
    }
}
