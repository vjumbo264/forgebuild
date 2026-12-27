package com.forgebuild.everbrowse.core.download

import java.io.File

enum class Category(val folder: String) {
    COMPRESSED("Compressed"), DOCUMENTS("Documents"), MUSIC("Music"), VIDEO("Video"),
    IMAGES("Images"), PROGRAMS("Programs"), OTHER("Other");

    companion object {
        private val BY_EXTENSION = mapOf(
            COMPRESSED to "zip rar 7z tar gz bz2 xz zst tgz iso",
            DOCUMENTS to "pdf doc docx xls xlsx ppt pptx txt md csv epub odt ods odp rtf html htm json xml",
            MUSIC to "mp3 m4a aac flac wav ogg opus wma mid",
            VIDEO to "mp4 mkv webm avi mov wmv flv 3gp m4v ts mpg mpeg",
            IMAGES to "jpg jpeg png gif webp bmp svg heic heif avif ico tiff",
            PROGRAMS to "apk apks xapk aab exe msi deb rpm dmg pkg appimage jar",
        ).flatMap { (c, list) -> list.split(' ').map { it to c } }.toMap()

        fun of(name: String, mime: String? = null): Category {
            BY_EXTENSION[name.substringAfterLast('.', "").lowercase()]?.let { return it }
            val type = mime.orEmpty().lowercase()
            return when {
                type.startsWith("audio/") -> MUSIC
                type.startsWith("video/") -> VIDEO
                type.startsWith("image/") -> IMAGES
                type.startsWith("text/") -> DOCUMENTS
                else -> OTHER
            }
        }
    }
}

object Plan {
    /** A folder name under Download: no separators tricks, never empty. */
    fun folderName(text: String): String =
        text.split('/', '\\').map { it.trim() }.filter { it.isNotEmpty() && it != "." && it != ".." }
            .joinToString("/") { FileNames.sanitize(it) }.ifEmpty { "EverBrowse" }

    fun directory(downloads: File, folder: String, name: String, mime: String?): File =
        File(File(downloads, folderName(folder)), Category.of(name, mime).folder)

    /** Downloads, finished or not, with the same link or the same target file. */
    fun duplicates(tasks: List<DownloadTask>, url: String, name: String, directory: File): List<DownloadTask> =
        tasks.filter { it.url == url || (it.fileName == name && it.directory == directory.absolutePath) }

    /** The unfinished download a new link should go to: expired first, then failed, then the newest. */
    fun updatable(duplicates: List<DownloadTask>): DownloadTask? =
        duplicates.filter { it.state != DownloadState.COMPLETED }.maxWithOrNull(
            compareBy<DownloadTask> {
                when (it.state) { DownloadState.NEEDS_LINK -> 2; DownloadState.FAILED -> 1; else -> 0 }
            }.thenBy { it.created })

    /** "file (2).zip": free both on disk and among unfinished downloads. */
    fun numbered(name: String, directory: File, tasks: List<DownloadTask>): String {
        val taken = tasks.filter { it.directory == directory.absolutePath }.map { it.fileName }.toSet()
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        var n = 1
        var wanted = name
        while (wanted in taken || File(directory, wanted).exists()) {
            n++
            wanted = name.substring(0, dot) + " ($n)" + name.substring(dot)
        }
        return wanted
    }

    /** Shortens in the middle so the extension stays visible. */
    fun middle(name: String, max: Int = 34): String {
        if (name.length <= max) return name
        val tail = (max / 3).coerceAtLeast(8)
        return name.take(max - tail - 1) + "…" + name.takeLast(tail)
    }
}
