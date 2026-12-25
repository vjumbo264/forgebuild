package com.forgebuild.everbrowse.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.forgebuild.everbrowse.core.backup.BackupArchive
import com.forgebuild.everbrowse.core.backup.BackupFolder
import com.forgebuild.everbrowse.core.backup.BackupKey
import com.forgebuild.everbrowse.core.backup.BackupRotation
import com.forgebuild.everbrowse.core.backup.KdfParams
import com.forgebuild.everbrowse.core.backup.RestoreSwap
import com.forgebuild.everbrowse.core.backup.Snapshot
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The folder picked with the Storage Access Framework. */
class SafFolder(private val context: Context, private val tree: Uri) : BackupFolder {
    private val resolver get() = context.contentResolver
    private val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun children(): Map<String, Uri> {
        val query = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val out = LinkedHashMap<String, Uri>()
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        (resolver.query(query, columns, null, null, null) ?: throw IOException("The backup folder is not reachable")).use {
            while (it.moveToNext()) out[it.getString(1)] = DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0))
        }
        return out
    }

    private fun find(name: String) = children()[name] ?: throw IOException("Missing $name")

    override fun list() = children().keys.toList()
    override fun create(name: String) = resolver.openOutputStream(
        DocumentsContract.createDocument(resolver, root, "application/octet-stream", name)
            ?: throw IOException("Could not create a file in the folder"), "w")!!
    override fun open(name: String) = resolver.openInputStream(find(name))!!
    override fun rename(from: String, to: String) =
        DocumentsContract.renameDocument(resolver, find(from), to) != null
    override fun delete(name: String) {
        children()[name]?.let { DocumentsContract.deleteDocument(resolver, it) }
    }
}

/** Keeps the derived key (never the password), wrapped by an Android Keystore key. */
object BackupManager {
    private const val ALIAS = "everbrowse-backup-wrap"
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var scheduled: Runnable? = null

    private fun prefs(c: Context) = c.getSharedPreferences("backup", Context.MODE_PRIVATE)

    fun folder(c: Context): Uri? = prefs(c).getString("folder", null)?.let(Uri::parse)
    fun enabled(c: Context) = folder(c) != null && prefs(c).contains("key")
    fun status(c: Context): String = prefs(c).getString("status", "No backup yet")!!
    private fun report(c: Context, text: String) = prefs(c).edit().putString("status", text).apply()

    fun setFolder(c: Context, uri: Uri) {
        c.contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        prefs(c).edit().putString("folder", uri.toString()).apply()
    }

    private fun wrapper(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String) = Base64.decode(s, Base64.NO_WRAP)

    fun storeKey(c: Context, key: BackupKey) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, wrapper()) }
        val sealed = cipher.doFinal(key.key)
        prefs(c).edit()
            .putString("key", b64(sealed)).putString("iv", b64(cipher.iv)).putString("salt", b64(key.salt))
            .putString("params", "${key.params.memoryKiB},${key.params.iterations},${key.params.parallelism}")
            .apply()
    }

    private fun loadKey(c: Context): BackupKey? = runCatching {
        val p = prefs(c)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, wrapper(), GCMParameterSpec(128, unb64(p.getString("iv", null)!!)))
        val (m, i, par) = p.getString("params", null)!!.split(',').map { it.toInt() }
        BackupKey(cipher.doFinal(unb64(p.getString("key", null)!!)), unb64(p.getString("salt", null)!!), KdfParams(m, i, par))
    }.getOrNull()

    /** Sets or changes the password, then writes a new backup with it. */
    fun setPassword(c: Context, password: CharArray, done: (String) -> Unit) {
        val app = c.applicationContext
        worker.execute {
            val result = runCatching { storeKey(app, BackupKey.derive(password)) }
            password.fill(' ')
            main.post { if (result.isSuccess) backUpNow(app, done) else done("Could not set the password") }
        }
    }

    /** Debounced automatic save. Main thread. */
    fun schedule(c: Context, delayMillis: Long = 20_000) {
        if (!enabled(c)) return
        val app = c.applicationContext
        scheduled?.let(main::removeCallbacks)
        scheduled = Runnable { backUpNow(app) {} }.also { main.postDelayed(it, delayMillis) }
    }

    fun backUpNow(c: Context, done: (String) -> Unit) {
        val app = c.applicationContext
        scheduled?.let(main::removeCallbacks)
        WebProfiles.flush()
        worker.execute {
            val message = runCatching {
                val key = loadKey(app) ?: throw IOException("Set a backup password first")
                val tree = folder(app) ?: throw IOException("Pick a backup folder first")
                val staging = File(app.cacheDir, "backup-snapshot")
                try {
                    val paths = Snapshot.take(app.dataDir, staging)
                    BackupRotation.save(SafFolder(app, tree), key, staging, paths)
                } finally {
                    staging.deleteRecursively()
                }
                "Last backup: " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date())
            }.getOrElse { "Backup failed: ${it.message}" }
            report(app, message)
            main.post {
                // Browsing kept the data busy: try again shortly instead of waiting for the next change.
                if (message.contains("kept changing")) schedule(app, 60_000)
                done(message)
            }
        }
    }

    /**
     * Verifies and unpacks a chosen backup. Nothing current changes unless it succeeds; the swap
     * happens at the next process start.
     */
    fun restore(c: Context, file: Uri, password: CharArray, done: (Boolean, String) -> Unit) {
        val app = c.applicationContext
        worker.execute {
            val result = runCatching {
                val staging = File(app.filesDir, "restore-staging")
                val key = BackupArchive.extract(app.contentResolver.openInputStream(file)!!, password, staging)
                RestoreSwap.markReady(staging)
                storeKey(app, key)
            }
            password.fill(' ')
            main.post { done(result.isSuccess, result.exceptionOrNull()?.message ?: "Restored. EverBrowse will now close; open it again.") }
        }
    }
}
