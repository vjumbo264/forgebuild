package com.forgebuild.everbrowse

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.forgebuild.everbrowse.app.NetworkState
import com.forgebuild.everbrowse.app.WebProfiles
import com.forgebuild.everbrowse.core.download.Category
import com.forgebuild.everbrowse.core.download.Plan
import com.forgebuild.everbrowse.core.download.CookieSource
import com.forgebuild.everbrowse.core.download.DownloadEngine
import com.forgebuild.everbrowse.core.download.DownloadRequest
import com.forgebuild.everbrowse.core.download.DownloadState
import com.forgebuild.everbrowse.core.download.DownloadTask
import com.forgebuild.everbrowse.core.download.EngineConfig
import com.forgebuild.everbrowse.core.download.FileNames
import com.forgebuild.everbrowse.core.download.FileTypes
import com.forgebuild.everbrowse.core.download.Link
import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder
import java.util.UUID

/** One connection's share of the file, all as fractions of the whole. */
data class Part(val start: Float, val length: Float, val fill: Float, val link: Link = Link.IDLE)

enum class DownloadStatus { PENDING, DOWNLOADING, PAUSED, COMPLETED, FAILED, CANCELLED }

/** UI view of one engine task (or of a file written directly from a data:/blob: source). */
class DownloadRecord(
    val id: String,
    url: String,
    fileName: String,
    mimeType: String,
    val timestamp: Long = System.currentTimeMillis()
) {
    var url by mutableStateOf(url)
    var fileName by mutableStateOf(fileName)
    var mimeType by mutableStateOf(mimeType)
    var totalBytes by mutableLongStateOf(-1L)
    var downloadedBytes by mutableLongStateOf(0L)
    var status by mutableStateOf(DownloadStatus.PENDING)
    var localPath by mutableStateOf<String?>(null)
    var contentUri by mutableStateOf<String?>(null)
    var errorMessage by mutableStateOf<String?>(null)
    var speed by mutableLongStateOf(0L)
    var segments by mutableStateOf<List<Float>>(emptyList())
    var waitingNetwork by mutableStateOf(false)
    var needsLink by mutableStateOf(false)
    var retrying by mutableStateOf(false)
    var retryReason by mutableStateOf<String?>(null)
    var retryAt by mutableLongStateOf(0L)
    var referer: String? = null
    var parts by mutableStateOf<List<Part>>(emptyList())
    val category get() = Category.of(fileName, mimeType)

    val progress: Float
        get() = when {
            status == DownloadStatus.COMPLETED -> 1f
            totalBytes > 0 -> (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
            else -> 0f
        }

    /** Speed, time left and segment percentages for the list and the notification. */
    fun detail(): String = buildString {
        if (needsLink) append("Link expired: tap retry to refresh it")
        else if (waitingNetwork) append("Waiting for network")
        else if (retrying) append("Retrying: ").append(retryReason ?: "The connection closed")
        else if (status == DownloadStatus.PENDING) append("Queued")
        else if (speed > 0) {
            append(DownloadCoordinator.formatBytes(speed)).append("/s")
            if (totalBytes > 0) {
                val left = (totalBytes - downloadedBytes) / speed
                append(" • ").append(if (left >= 3600) "${left / 3600} h ${left % 3600 / 60} min" else if (left >= 60) "${left / 60} min" else "$left s").append(" left")
            }
        }
    }
}

/**
 * Android face of the download engine: mirrors engine tasks into Compose state, posts
 * notifications and handles files. All state changes happen on the main thread.
 */
object DownloadCoordinator {
    const val CHANNEL_ID = "everbrowse_downloads"

    val downloads = mutableStateListOf<DownloadRecord>()
    val activeCount: Int
        get() = downloads.count { it.status != DownloadStatus.COMPLETED && it.status != DownloadStatus.FAILED && it.status != DownloadStatus.CANCELLED }

    data class PendingDownload(
        val url: String,
        val suggestedName: String,
        val mimeType: String = "application/octet-stream",
        val userAgent: String? = null,
        val referer: String? = null,
        val contentLength: Long = -1L,
        val profile: String? = null,
        val postBody: String? = null,
        val postContentType: String? = null
    )

    private lateinit var app: Context
    private var engine: DownloadEngine? = null
    private val main = Handler(Looper.getMainLooper())
    private val lastNotified = HashMap<String, Long>()
    private val callbacks = HashMap<String, (Boolean, String) -> Unit>()
    /** Download whose expired link the next captured download should replace. */
    var refreshing by mutableStateOf<String?>(null)

    @Synchronized
    fun init(context: Context) {
        if (engine != null) return
        app = context.applicationContext
        ensureChannel(app)
        val config = EngineConfig(connections = setting("connections", 8), maxActive = setting("maxActive", 3),
            maxRetries = setting("retries", -1))
        val cookies = object : CookieSource {
            override fun get(profile: String?, url: String) = WebProfiles.cookies(profile)?.getCookie(url)
            override fun set(profile: String?, url: String, setCookie: String) {
                WebProfiles.cookies(profile)?.setCookie(url, setCookie)
            }
        }
        val e = DownloadEngine(File(app.filesDir, "download-state"), config, cookies, ::online) { task ->
            main.post { apply(task) }
        }
        engine = e
        e.all().forEach { apply(it) }
        loadExtra()
        e.start()
        watchNetwork(e)
    }

    /** A switch between Wi-Fi and mobile data leaves old sockets hanging: reconnect at once. */
    private fun watchNetwork(e: DownloadEngine) {
        val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
        runCatching {
            cm.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                private var last: android.net.Network? = null
                override fun onAvailable(network: android.net.Network) {
                    if (last != null && last != network) e.networkChanged()
                    last = network
                }
            })
        }
    }

    /** Failed attempts in a row before giving up; -1 = keep trying. */
    var retryLimit: Int
        get() = engine?.config?.maxRetries ?: -1
        set(value) { engine?.config?.maxRetries = value; saveSetting("retries", value) }

    var connections: Int
        get() = engine?.config?.connections ?: 8
        set(value) { engine?.config?.connections = value; saveSetting("connections", value) }
    var maxActive: Int
        get() = engine?.config?.maxActive ?: 3
        set(value) { engine?.config?.maxActive = value; saveSetting("maxActive", value) }

    private fun settings() = java.util.Properties().apply {
        val f = File(app.filesDir, "browser/settings.properties")
        if (f.isFile) f.inputStream().use { load(it) }
    }
    private fun setting(key: String, fallback: Int) = settings().getProperty(key)?.toIntOrNull() ?: fallback
    private fun saveSetting(key: String, value: Int) {
        val f = File(app.filesDir, "browser/settings.properties")
        f.parentFile?.mkdirs()
        val p = settings().apply { setProperty(key, value.toString()) }
        f.outputStream().use { p.store(it, null) }
    }

    private fun online(): Boolean = NetworkState.isOnline(app)

    private fun apply(task: DownloadTask) {
        val engine = engine ?: return
        val nm = app.getSystemService(NotificationManager::class.java)
        if (engine.get(task.id) == null) {
            downloads.removeAll { it.id == task.id }
            nm.cancel(task.id.hashCode())
            DownloadService.update(app, running())
            return
        }
        val record = downloads.firstOrNull { it.id == task.id }
            ?: DownloadRecord(task.id, task.url, task.fileName, task.mimeType, task.created).also { r ->
                val at = downloads.indexOfFirst { it.timestamp < r.timestamp }
                if (at < 0) downloads.add(r) else downloads.add(at, r)
            }
        val before = record.status
        record.url = task.url
        record.fileName = task.finalPath?.let { File(it).name } ?: task.fileName
        record.mimeType = task.mimeType
        record.referer = task.referer
        record.totalBytes = task.total
        record.downloadedBytes = task.downloaded
        record.speed = task.speed
        record.localPath = task.finalPath
        record.errorMessage = task.error
        record.waitingNetwork = task.state == DownloadState.WAITING_NETWORK
        record.needsLink = task.state == DownloadState.NEEDS_LINK
        val wasRetrying = record.retrying
        record.retrying = task.state == DownloadState.RETRYING
        record.retryReason = task.retryReason
        record.retryAt = task.retryAt
        record.parts = if (task.total <= 0) emptyList() else task.segments.filter { it.end > it.start }.map {
            Part(it.start.toFloat() / task.total, (it.end - it.start).toFloat() / task.total,
                (it.done.toFloat() / (it.end - it.start)).coerceIn(0f, 1f), it.link)
        }
        record.segments = task.segments.filter { it.end > it.start }.map { (it.done.toFloat() / (it.end - it.start)).coerceIn(0f, 1f) }
        record.status = when (task.state) {
            DownloadState.QUEUED -> DownloadStatus.PENDING
            DownloadState.CONNECTING, DownloadState.DOWNLOADING, DownloadState.WAITING_NETWORK,
            DownloadState.RETRYING -> DownloadStatus.DOWNLOADING
            DownloadState.PAUSED -> DownloadStatus.PAUSED
            DownloadState.COMPLETED -> DownloadStatus.COMPLETED
            DownloadState.FAILED, DownloadState.NEEDS_LINK -> DownloadStatus.FAILED
        }
        val changed = before != record.status
        if (changed && record.status == DownloadStatus.COMPLETED) finished(record)
        if (changed && record.status == DownloadStatus.FAILED) callbacks.remove(record.id)?.invoke(false, record.errorMessage ?: "failed")
        val now = System.currentTimeMillis()
        if (changed || wasRetrying != record.retrying || now - (lastNotified[record.id] ?: 0) > 800) {
            lastNotified[record.id] = now
            notify(record)
        }
        DownloadService.update(app, running())
    }

    private fun running() = downloads.count { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.PENDING }

    private fun finished(record: DownloadRecord) {
        val path = record.localPath ?: return
        MediaScannerConnection.scanFile(app, arrayOf(path), arrayOf(record.mimeType)) { _, uri ->
            if (uri != null) main.post { record.contentUri = uri.toString() }
        }
        callbacks.remove(record.id)?.invoke(true, record.fileName)
    }

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "EverBrowse Downloads", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
    }

    private fun action(record: DownloadRecord, action: String): PendingIntent = PendingIntent.getBroadcast(
        app, (record.id + action).hashCode(),
        Intent(app, DownloadActionReceiver::class.java).setAction(action).putExtra(DownloadActionReceiver.EXTRA_DOWNLOAD_ID, record.id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** Cancelling deletes data, so the notification asks in the app first. */
    private fun askCancel(record: DownloadRecord): PendingIntent = PendingIntent.getActivity(
        app, record.id.hashCode(),
        Intent(app, MainActivity::class.java).setData(Uri.parse("ebcancel:" + record.id))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun notify(record: DownloadRecord) {
        val nm = app.getSystemService(NotificationManager::class.java)
        val open = PendingIntent.getActivity(app, 1, Intent(app, MainActivity::class.java).setData(Uri.parse("ebdownloads:"))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_everbrowse)
            .setContentTitle(record.fileName)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
        when (record.status) {
            DownloadStatus.DOWNLOADING, DownloadStatus.PENDING -> {
                val text = record.detail()
                b.setContentText(text.substringBefore('\n'))
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setProgress(100, (record.progress * 100).toInt(), record.totalBytes <= 0)
                    .setOngoing(true)
                    .addAction(0, "Pause", action(record, DownloadActionReceiver.ACTION_PAUSE_DOWNLOAD))
                    .addAction(0, "Pause all", action(record, DownloadActionReceiver.ACTION_PAUSE_ALL))
                    .addAction(0, "Cancel", askCancel(record))
            }
            DownloadStatus.PAUSED -> b.setContentText("Paused")
                .addAction(0, "Resume", action(record, DownloadActionReceiver.ACTION_RESUME_DOWNLOAD))
                .addAction(0, "Cancel", askCancel(record))
            DownloadStatus.COMPLETED -> b.setContentText("Download complete").setAutoCancel(true)
            else -> b.setContentText(record.errorMessage ?: "Download failed").setAutoCancel(true)
        }
        runCatching { nm.notify(record.id.hashCode(), b.build()) }
    }

    private fun settings(context: Context) =
        com.forgebuild.everbrowse.core.Settings(File(context.filesDir, "browser/settings.json"))

    fun directoryFor(context: Context, name: String, mime: String?): File =
        Plan.directory(getDownloadDirectory(context), settings(context).downloadFolder, name, mime)

    fun tasks(context: Context) = run { init(context); engine!!.all() }

    fun attach(context: Context, id: String, pending: PendingDownload) {
        init(context)
        engine?.refreshLink(id, pending.url, pending.userAgent, pending.referer)
    }

    fun restart(context: Context, id: String) { init(context); Thread { engine?.restart(id) }.start() }

    fun editLink(context: Context, record: DownloadRecord, url: String) {
        init(context)
        engine?.refreshLink(record.id, url.trim(), null, null)
    }

    fun startDownload(context: Context, pending: PendingDownload, onComplete: ((Boolean, String) -> Unit)? = null,
                      paused: Boolean = false) {
        init(context)
        val engine = engine!!
        val name = FileNames.sanitize(pending.suggestedName)
        if (pending.url.startsWith("data:")) {
            saveDirect(name, pending.mimeType, onComplete) { out ->
                val comma = pending.url.indexOf(',')
                require(comma > 0) { "Malformed data URL" }
                val body = pending.url.substring(comma + 1)
                out.write(
                    if (pending.url.substring(0, comma).contains(";base64")) Base64.decode(body, Base64.DEFAULT)
                    else URLDecoder.decode(body.replace("+", "%2B"), "UTF-8").toByteArray())
            }
            return
        }
        val directory = directoryFor(app, name, pending.mimeType).apply { mkdirs() }
        val id = engine.add(
            DownloadRequest(pending.url, Plan.numbered(name, directory, engine.all()), pending.mimeType, pending.userAgent,
                pending.referer, pending.profile, pending.postBody, pending.postContentType),
            directory, paused)
        if (onComplete != null) callbacks[id] = onComplete
    }

    private fun saveDirect(name: String, mime: String, onComplete: ((Boolean, String) -> Unit)?, write: (FileOutputStream) -> Unit) {
        Thread {
            val result = runCatching {
                val file = FileNames.unique(directoryFor(app, name, mime).apply { mkdirs() }, name)
                FileOutputStream(file).use(write)
                named(file)
            }
            main.post {
                result.onSuccess { addFinished(it, mime); onComplete?.invoke(true, it.name) }
                    .onFailure { onComplete?.invoke(false, it.message ?: "could not save") }
            }
        }.start()
    }

    /** Renames a finished file whose name does not say what it is. */
    fun named(file: File): File {
        if (!FileTypes.vague(file.name)) return file
        val better = FileTypes.fix(file.name, FileTypes.sniff(file))
        if (better == file.name) return file
        val target = FileNames.unique(file.parentFile!!, better)
        return if (file.renameTo(target)) target else file
    }

    /** Lists a file that was written outside the engine (data: and blob: sources). Main thread. */
    fun addFinished(file: File, mime: String) {
        val record = DownloadRecord(UUID.randomUUID().toString(), "", file.name, mime)
        record.localPath = file.absolutePath
        record.totalBytes = file.length()
        record.downloadedBytes = file.length()
        record.status = DownloadStatus.COMPLETED
        downloads.add(0, record)
        saveExtra()
        finished(record)
        notify(record)
    }

    // Files written outside the engine (data:, blob:, and the previous version's list).
    private fun extraFile() = File(app.filesDir, "download-extra.json")

    private fun saveExtra() {
        val array = org.json.JSONArray()
        downloads.filter { it.url.isEmpty() }.take(50).forEach {
            array.put(org.json.JSONObject().put("id", it.id).put("name", it.fileName).put("mime", it.mimeType)
                .put("path", it.localPath).put("time", it.timestamp))
        }
        extraFile().writeText(array.toString())
    }

    private fun restoreExtra(id: String, name: String, mime: String, path: String, time: Long) {
        val file = File(path)
        if (!file.isFile || downloads.any { it.id == id }) return
        val r = DownloadRecord(id, "", name, mime, time)
        r.localPath = path
        r.totalBytes = file.length()
        r.downloadedBytes = file.length()
        r.status = DownloadStatus.COMPLETED
        downloads.add(r)
    }

    private fun loadExtra() {
        runCatching {
            val array = org.json.JSONArray(extraFile().readText())
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                restoreExtra(o.getString("id"), o.getString("name"), o.getString("mime"), o.getString("path"), o.getLong("time"))
            }
        }
        // Finished files listed by everbrowse-v16 and earlier.
        val old = app.getSharedPreferences("everbrowse_downloads_prefs", Context.MODE_PRIVATE)
        runCatching {
            val array = org.json.JSONArray(old.getString("download_history", null) ?: return)
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                if (o.optString("status") == "COMPLETED") restoreExtra(
                    o.getString("id"), o.getString("fileName"), o.optString("mimeType"), o.optString("localPath"), o.optLong("timestamp"))
            }
            saveExtra()
            old.edit().clear().apply()
        }
    }

    fun pauseDownload(context: Context, id: String) { init(context); engine?.pause(id) }
    fun pauseAll(context: Context) { init(context); engine?.pauseAll() }
    fun resumeDownload(context: Context, id: String) { init(context); engine?.resume(id) }
    fun retryDownload(context: Context, record: DownloadRecord) = resumeDownload(context, record.id)

    fun cancelDownload(context: Context, id: String) {
        init(context)
        drop(id, false)
    }

    fun removeDownload(context: Context, record: DownloadRecord, deleteFile: Boolean = false) {
        if (deleteFile) record.localPath?.let { File(it).delete() }
        drop(record.id, deleteFile)
    }

    private fun drop(id: String, deleteFile: Boolean) {
        downloads.removeAll { it.id == id }
        saveExtra()
        callbacks.remove(id)
        app.getSystemService(NotificationManager::class.java).cancel(id.hashCode())
        val e = engine ?: return
        Thread { e.remove(id, deleteFile) }.start()
    }

    fun clearCompleted(context: Context) {
        downloads.filter { it.status == DownloadStatus.COMPLETED || it.status == DownloadStatus.FAILED }
            .forEach { removeDownload(context, it) }
    }

    fun getDownloadDirectory(context: Context): File {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                dir
            } else {
                val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
                if (!dir.exists()) dir.mkdirs()
                dir
            }
        } else {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists()) dir.mkdirs()
            dir
        }
    }

    fun openFile(context: Context, record: DownloadRecord) {
        val uri: Uri? = when {
            !record.localPath.isNullOrBlank() -> {
                val f = File(record.localPath!!)
                if (f.exists()) getFileUri(context, f) else null
            }
            !record.contentUri.isNullOrBlank() -> Uri.parse(record.contentUri)
            else -> null
        }
        if (uri == null) {
            Toast.makeText(context, "File not found or still downloading", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, record.mimeType.ifBlank { "*/*" })
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
            }
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "No app available to open this file", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(context, "Cannot open file: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
        }
    }

    /** One chooser for the whole selection. */
    fun shareFiles(context: Context, records: List<DownloadRecord>) {
        if (records.size == 1) return shareFile(context, records[0])
        val uris = ArrayList(records.mapNotNull { r ->
            r.localPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }?.let { getFileUri(context, it) }
                ?: r.contentUri?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
        })
        if (uris.isEmpty()) {
            Toast.makeText(context, "Files not found", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share ${uris.size} files"))
    }

    fun shareFile(context: Context, record: DownloadRecord) {
        val uri: Uri? = when {
            !record.localPath.isNullOrBlank() -> {
                val f = File(record.localPath!!)
                if (f.exists()) getFileUri(context, f) else null
            }
            !record.contentUri.isNullOrBlank() -> Uri.parse(record.contentUri)
            else -> null
        }
        if (uri == null) {
            Toast.makeText(context, "File not found", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = record.mimeType.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share ${record.fileName}"))
    }

    fun openDownloadsFolder(context: Context) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                setDataAndType(Uri.fromFile(downloadsDir), "*/*")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            try {
                val intent = Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(context, "Downloads folder: /Downloads", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun createOpenFileIntent(context: Context, file: File?, mimeType: String): Intent {
        val uri = if (file != null) getFileUri(context, file) else Uri.EMPTY
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType.ifBlank { "*/*" })
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
        }
    }

    private fun getFileUri(context: Context, file: File): Uri {
        return try {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } catch (_: Exception) {
            Uri.fromFile(file)
        }
    }

    fun guessName(url: String, contentDisposition: String?, mimeType: String?): Pair<String, String> {
        val given = FileNames.fromContentDisposition(contentDisposition)?.takeIf { it.isNotBlank() }
        // "image/*" and friends are not real types.
        val declared = mimeType?.takeIf { it.isNotBlank() && !it.contains('*') && it != "application/octet-stream" }
        val name = FileTypes.fix(given ?: FileTypes.nameFromUrl(url), declared)
        val mime = declared ?: FileTypes.mimeFor(name) ?: "application/octet-stream"
        return name to mime
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format("%.2f GB", gb)
            mb >= 1.0 -> String.format("%.1f MB", mb)
            kb >= 1.0 -> String.format("%.0f KB", kb)
            else -> "$bytes B"
        }
    }
}
