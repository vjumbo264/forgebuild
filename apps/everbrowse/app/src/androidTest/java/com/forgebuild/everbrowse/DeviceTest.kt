package com.forgebuild.everbrowse

import android.content.Context
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.forgebuild.everbrowse.app.WebProfiles
import com.forgebuild.everbrowse.core.backup.BackupArchive
import com.forgebuild.everbrowse.core.backup.BackupKey
import com.forgebuild.everbrowse.core.backup.KdfParams
import com.forgebuild.everbrowse.core.backup.RestoreSwap
import com.forgebuild.everbrowse.core.backup.Snapshot
import com.forgebuild.everbrowse.core.data.GoogleAccount
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Run one method per process (see everbrowse-tests.yml): write, then verify after the process has
 * died, then back up, wipe app data and restore.
 */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val site = "https://example.com/"
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    /** Copied off the device by the script, because "pm clear" deletes it. */
    private val backupFile get() = File(context.filesDir, "test.evbk")

    private fun <T> onMain(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun open(profile: String?) = onMain { WebView(context).also { WebProfiles.attach(it, profile) } }
    private fun cookie(profile: String?) = onMain { WebProfiles.cookies(profile)!!.getCookie(site).orEmpty() }

    @Test fun write() {
        onMain { assertTrue("multi-profile unsupported by this WebView", WebProfiles.supported) }
        listOf("p_one" to "one", "p_two" to "two", null to "guest").forEach { (profile, value) ->
            open(profile)
            onMain { WebProfiles.cookies(profile)!!.setCookie(site, "who=$value; Max-Age=86400; Secure; HttpOnly") }
        }
        Thread.sleep(2000)
        onMain { WebProfiles.flush() }
        // Chromium commits its profile list on a timer (about 10 s).
        Thread.sleep(20_000)
    }

    @Test fun verify() {
        val names = onMain { androidx.webkit.ProfileStore.getInstance().allProfileNames }
        assertTrue("profile list lost: $names", names.containsAll(listOf("p_one", "p_two")))
        open("p_one"); open("p_two"); open(null)
        assertEquals("who=one", cookie("p_one"))
        assertEquals("who=two", cookie("p_two"))
        assertEquals("who=guest", cookie(null))
    }

    /** Must run in a process that has not loaded any WebView. */
    @Test fun backup() {
        val staging = File(context.cacheDir, "snap")
        val paths = Snapshot.take(context.dataDir, staging)
        assertTrue(paths.any { it.startsWith("app_webview/") })
        val key = BackupKey.derive("correct horse".toCharArray(), params = KdfParams(8192, 2, 1))
        backupFile.outputStream().use { BackupArchive.write(it, key, staging, paths) }
    }

    @Test fun restore() {
        val staging = File(context.filesDir, "restore-staging")
        BackupArchive.extract(backupFile.inputStream(), "correct horse".toCharArray(), staging)
        RestoreSwap.markReady(staging)
        // The app's Application class applies it when the next process starts.
    }

    private fun state(label: String, vararg profiles: String?): String {
        val names = onMain { androidx.webkit.ProfileStore.getInstance().allProfileNames.sorted() }
        val jars = profiles.joinToString { p -> open(p); "$p=" + cookie(p) }
        val dirs = File(context.dataDir, "app_webview").list().orEmpty().filter { it.contains("Profile") || it == "Default" }.sorted()
        return "$label names=$names $jars dirs=$dirs"
    }

    /** Separate process: a profile can only be deleted before it is loaded. */
    @Test fun delete() {
        onMain { assertTrue(WebProfiles.delete("p_one")) }
        android.util.Log.i("EVTEST", state("sameProcess", "p_two", null))
        Thread.sleep(20_000)
    }

    /** Next process: the survivors must still hold their own cookies, and a new profile an empty jar. */
    @Test fun afterDelete() {
        val report = state("nextProcess", "p_two", null, "p_three")
        android.util.Log.i("EVTEST", report)
        assertTrue(report, cookie("p_two") == "who=two" && cookie(null) == "who=guest" && cookie("p_three") == "")
    }

    /** The live reply for an empty cookie jar must still be understood by the parser. */
    @Test fun listAccountsShape() {
        val c = URL("https://accounts.google.com/ListAccounts?gpsia=1&source=ChromiumBrowser&json=standard")
            .openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Origin", "https://www.google.com")
        c.outputStream.use { it.write(' '.code) }
        assertEquals(200, c.responseCode)
        assertEquals(emptyList<GoogleAccount>(), GoogleAccount.parseListAccounts(c.inputStream.bufferedReader().readText()))
    }
}
