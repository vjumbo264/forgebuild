package com.forgebuild.everbrowse.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.forgebuild.everbrowse.core.hostOf
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Site icons, one per host, kept on disk. The largest one seen wins. Not backed up. */
object Favicons {
    private fun file(context: Context, host: String) =
        File(context.filesDir, "icons").apply { mkdirs() }.let { File(it, host.replace(Regex("[^a-z0-9.-]"), "_") + ".png") }

    fun load(context: Context, host: String): Bitmap? =
        file(context, host).takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }

    @Synchronized fun save(context: Context, pageUrl: String, icon: Bitmap) {
        val host = hostOf(pageUrl)
        if (host.isEmpty() || icon.width < 8 || icon.width > 512) return
        val old = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val target = file(context, host)
        if (target.isFile) BitmapFactory.decodeFile(target.path, old)
        if (icon.width <= old.outWidth) return
        runCatching { target.outputStream().use { icon.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    fun fetchTouchIcon(context: Context, pageUrl: String, iconUrl: String) {
        val app = context.applicationContext
        thread {
            runCatching {
                val connection = URL(iconUrl).openConnection() as HttpURLConnection
                connection.connectTimeout = 12000
                connection.readTimeout = 12000
                val bytes = try {
                    connection.inputStream.use { it.readNBytesCompat(1_000_000) }
                } finally {
                    connection.disconnect()
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { save(app, pageUrl, it) }
            }
        }
    }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < limit) {
            val n = read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}
