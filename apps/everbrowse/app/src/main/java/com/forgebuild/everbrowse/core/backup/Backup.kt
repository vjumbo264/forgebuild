package com.forgebuild.everbrowse.core.backup

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * What goes in a backup, as paths relative to the app data directory. Caches, downloads and the
 * download list are never included.
 */
object BackupContents {
    val ROOTS = listOf("app_webview", "files/browser")
    private val SKIP_DIRS = setOf(
        "cache", "code cache", "gpucache", "dawncache", "dawngraphitecache", "dawnwebgpucache", "grshadercache",
        "graphitedawncache", "shadercache", "cachestorage", "crashpad", "browsermetrics", "safe browsing",
    )
    private val SKIP_FILES = setOf("webview_data.lock", "variations_seed", "variations_seed_new", "variations_stamp", "lock")

    fun included(dir: File): Boolean = dir.name.lowercase() !in SKIP_DIRS
    fun includedFile(file: File): Boolean = file.name.lowercase() !in SKIP_FILES && !file.name.endsWith(".tmp")

    fun list(dataDir: File): List<String> = ROOTS.flatMap { root ->
        File(dataDir, root).walkTopDown().onEnter { included(it) }
            .filter { it.isFile && includedFile(it) }
            .map { it.relativeTo(dataDir).invariantSeparatorsPath }.toList()
    }.sorted()
}

/** Copies live files so that the copy matches one moment in time, or fails. */
object Snapshot {
    private fun fingerprint(dataDir: File) = BackupContents.list(dataDir).map {
        val f = File(dataDir, it)
        Triple(it, f.length(), f.lastModified())
    }

    fun take(dataDir: File, into: File, attempts: Int = 6, pauseMillis: Long = 700, during: (Int) -> Unit = {}): List<String> {
        repeat(attempts) { attempt ->
            into.deleteRecursively()
            into.mkdirs()
            val before = fingerprint(dataDir)
            val ok = runCatching {
                before.forEach { (path, _, _) -> File(dataDir, path).copyTo(File(into, path), overwrite = true) }
                during(attempt)
            }.isSuccess
            if (ok && fingerprint(dataDir) == before) return before.map { it.first }
            Thread.sleep(pauseMillis)
        }
        into.deleteRecursively()
        throw IOException("Browser data kept changing; the backup will be retried")
    }
}

object BackupArchive {
    private const val END = ""

    fun write(out: OutputStream, key: BackupKey, root: File, paths: List<String>) {
        DataOutputStream(Container.encryptor(out, key).buffered()).use { data ->
            for (path in paths) {
                val file = File(root, path)
                data.writeUTF(path)
                var left = file.length()
                data.writeLong(left)
                file.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (left > 0) {
                        val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                        if (n < 0) throw IOException("$path shrank while being backed up")
                        data.write(buffer, 0, n)
                        left -= n
                    }
                }
            }
            data.writeUTF(END)
            data.writeInt(paths.size)
        }
    }

    private fun safe(path: String): Boolean =
        BackupContents.ROOTS.any { path.startsWith("$it/") } && path.split('/').none { it == ".." || it == "." || it.isEmpty() }

    /** Reads and authenticates the whole archive; [sink] is null when only verifying. */
    private fun walk(input: InputStream, key: BackupKey, header: Container.Header, sink: File?): Int {
        DataInputStream(Container.decryptor(input, header, key).buffered()).use { data ->
            var count = 0
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val path = data.readUTF()
                if (path == END) break
                if (!safe(path)) throw WrongPasswordOrDamaged("The backup holds an unsafe path")
                var left = data.readLong()
                val out = sink?.let { File(it, path).also { f -> f.parentFile!!.mkdirs() }.outputStream() }
                out.use {
                    while (left > 0) {
                        val n = data.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                        if (n < 0) throw WrongPasswordOrDamaged()
                        it?.write(buffer, 0, n)
                        left -= n
                    }
                }
                count++
            }
            if (data.readInt() != count || data.read() != -1) throw WrongPasswordOrDamaged()
            return count
        }
    }

    fun verify(input: InputStream, key: BackupKey): Int = input.use {
        val header = Container.readHeader(it)
        walk(it, key, header, null)
    }

    /**
     * Decrypts into [staging]. On any failure staging is removed and nothing else has been touched.
     * Returns the key so the restored install can keep backing up.
     */
    fun extract(input: InputStream, password: CharArray, staging: File): BackupKey = input.use {
        staging.deleteRecursively()
        try {
            val header = Container.readHeader(it)
            val key = BackupKey.derive(password, header.salt, header.params)
            staging.mkdirs()
            walk(it, key, header, staging)
            key
        } catch (e: Exception) {
            staging.deleteRecursively()
            throw if (e is WrongPasswordOrDamaged) e else WrongPasswordOrDamaged()
        }
    }
}

/**
 * Swaps verified restored data into place. Runs at process start, before any WebView exists, and can
 * be repeated safely if the process dies part way.
 */
object RestoreSwap {
    private const val READY = "ready"

    fun markReady(staging: File) = File(staging, READY).writeText("1")

    fun applyIfReady(dataDir: File, staging: File): Boolean {
        if (!File(staging, READY).isFile) { staging.deleteRecursively(); return false }
        for (root in BackupContents.ROOTS) {
            val incoming = File(staging, root)
            if (!incoming.exists()) continue
            val current = File(dataDir, root)
            val old = File(dataDir, "$root.old")
            if (current.exists()) {
                old.deleteRecursively()
                check(current.renameTo(old)) { "could not set aside $root" }
            }
            current.parentFile?.mkdirs()
            check(incoming.renameTo(current)) { "could not restore $root" }
        }
        staging.deleteRecursively()
        BackupContents.ROOTS.forEach { File(dataDir, "$it.old").deleteRecursively() }
        return true
    }
}

/** The user's chosen backup folder. */
interface BackupFolder {
    fun list(): List<String>
    fun create(name: String): OutputStream
    fun open(name: String): InputStream
    /** Returns false if the folder refused the rename. */
    fun rename(from: String, to: String): Boolean
    fun delete(name: String)
}

/** Write to a temporary file, read it back, rename, then drop all but the newest [keep]. */
object BackupRotation {
    const val SUFFIX = ".evbk"
    private const val PREFIX = "everbrowse-backup-"
    private const val PART = "everbrowse-incomplete-"

    fun versions(folder: BackupFolder): List<String> =
        folder.list().filter { it.startsWith(PREFIX) && it.endsWith(SUFFIX) }.sortedDescending()

    fun save(folder: BackupFolder, key: BackupKey, root: File, paths: List<String>, now: Long = System.currentTimeMillis(), keep: Int = 3): String {
        folder.list().filter { it.startsWith(PART) }.forEach { folder.delete(it) }
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(now))
        val temp = "$PART$stamp$SUFFIX"
        val name = "$PREFIX$stamp$SUFFIX"
        try {
            folder.create(temp).use { BackupArchive.write(it, key, root, paths) }
            if (BackupArchive.verify(folder.open(temp), key) != paths.size) throw IOException("Verification failed")
            if (!folder.rename(temp, name)) throw IOException("The folder would not rename the backup")
        } catch (e: Exception) {
            runCatching { folder.delete(temp) }
            throw e
        }
        versions(folder).drop(keep).forEach { folder.delete(it) }
        return name
    }
}
