package com.forgebuild.everbrowse.core.download

import java.io.File
import java.net.URLDecoder

object FileNames {
    fun fromContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        Regex("filename\\*\\s*=\\s*([\\w-]+)'[^']*'([^;\\s]+)", RegexOption.IGNORE_CASE).find(header)?.let { m ->
            runCatching { URLDecoder.decode(m.groupValues[2].replace("+", "%2B"), m.groupValues[1]) }
                .getOrNull()?.let { return it }
        }
        Regex("filename\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(header)?.let { return it.groupValues[1] }
        return Regex("filename\\s*=\\s*([^;\\s]+)", RegexOption.IGNORE_CASE).find(header)
            ?.groupValues?.get(1)?.trim('"', '\'')
    }

    /** Strips path and reserved characters so a server cannot choose where a file lands. */
    fun sanitize(name: String): String {
        var clean = name.replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]"), "_").trim().trimStart('.')
        if (clean.length > 150) {
            val ext = clean.substringAfterLast('.', "").take(20)
            clean = clean.take(150 - ext.length - 1) + if (ext.isEmpty()) "" else ".$ext"
        }
        return clean.ifBlank { "download" }
    }

    fun unique(dir: File, name: String): File {
        var file = File(dir, name)
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 1
        while (file.exists()) file = File(dir, "$stem (${n++})$ext")
        return file
    }
}
