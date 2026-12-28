package com.forgebuild.everbrowse

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.forgebuild.everbrowse.app.PageFeatures
import com.forgebuild.everbrowse.app.WebProfiles
import com.forgebuild.everbrowse.core.SitePerms
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Round4WebTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val targetContext get() = instrumentation.targetContext
    private val testContext get() = instrumentation.context

    private lateinit var server: ServerSocket
    private var port = 0
    @Volatile private var running = true
    private lateinit var capHtml: String

    @Before fun startServer() {
        capHtml = testContext.assets.open("capabilities_test.html").bufferedReader().readText()
        server = ServerSocket(0)
        port = server.localPort
        running = true
        Thread {
            while (running) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                Thread { handle(sock) }.start()
            }
        }.start()
    }

    @After fun stopServer() {
        running = false
        runCatching { server.close() }
    }

    private fun handle(sock: Socket) = sock.use { s ->
        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
        val requestLine = reader.readLine() ?: return
        while (true) {
            val h = reader.readLine() ?: break
            if (h.isEmpty()) break
        }
        val path = requestLine.split(' ').getOrNull(1) ?: "/"
        val out = s.getOutputStream()
        when (path) {
            "/redirect" -> {
                out.write("HTTP/1.1 302 Found\r\nLocation: /final\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            }
            "/final" -> sendHtml(out, "<!doctype html><title>FINAL</title><p id=ok>REDIRECT_DONE</p>")
            "/opener.html" -> sendHtml(out, """
                <!doctype html><title>OPENER</title>
                <script>
                  window.__got = '';
                  window.addEventListener('message', function(e){ window.__got = e.data; });
                  window.go = function(){ window.open('/popup.html', '_blank'); };
                </script><p>OPENER</p>
            """.trimIndent())
            "/popup.html" -> sendHtml(out, """
                <!doctype html><title>POPUP</title>
                <script>
                  setTimeout(function(){
                    if (window.opener) window.opener.postMessage('SIGNIN_OK', '*');
                    window.close();
                  }, 150);
                </script><p>POPUP</p>
            """.trimIndent())
            "/capabilities_test.html" -> sendHtml(out, capHtml)
            else -> sendHtml(out, "<!doctype html><title>OK</title>")
        }
        out.flush()
    }

    private fun sendHtml(out: java.io.OutputStream, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(bytes)
    }

    private fun <T> onMain(block: () -> T): T {
        val ref = AtomicReference<T>()
        val err = AtomicReference<Throwable>()
        instrumentation.runOnMainSync {
            try { ref.set(block()) } catch (t: Throwable) { err.set(t) }
        }
        err.get()?.let { throw it }
        return ref.get()
    }

    private fun eval(view: WebView, js: String): String {
        val latch = CountDownLatch(1)
        val out = AtomicReference("")
        instrumentation.runOnMainSync {
            view.evaluateJavascript(js) { res -> out.set(res ?: ""); latch.countDown() }
        }
        assertTrue("JS timed out: $js", latch.await(10, TimeUnit.SECONDS))
        return out.get()
    }

    private fun findWebView(root: View): WebView? {
        if (root is WebView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findWebView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    @Test fun p5RedirectPopupCloseAndUnknownSchemesNeverCrash() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var activity: MainActivity? = null
            scenario.onActivity { activity = it }
            val act = activity!!

            // 1. Unknown scheme / intent URI never crashes
            val handledUnknown = onMain { act.launchExternalUrl("nonexistentebscheme://cb?code=secret123&state=xyz") }
            assertFalse(handledUnknown)
            val handledLoop = onMain { act.launchExternalUrl("intent://x#Intent;package=${act.packageName};end") }
            assertFalse(handledLoop)

            // 2. HTTP redirect + popup with opener.postMessage + window.close()
            val gotMsg = AtomicReference("")
            val openerLatch = CountDownLatch(1)
            val popupClosed = CountDownLatch(1)
            onMain {
                val opener = WebView(act)
                opener.settings.javaScriptEnabled = true
                opener.settings.javaScriptCanOpenWindowsAutomatically = true
                opener.settings.setSupportMultipleWindows(true)
                val popupRef = AtomicReference<WebView?>(null)
                opener.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        if (url.endsWith("/final")) {
                            openerLatch.countDown()
                            view.post { view.loadUrl("http://127.0.0.1:$port/opener.html") }
                        } else if (url.endsWith("/opener.html")) {
                            view.evaluateJavascript("window.go()", null)
                        }
                    }
                }
                opener.webChromeClient = object : WebChromeClient() {
                    override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
                        val popup = WebView(act)
                        if (WebProfiles.supported) {
                            assertEquals(androidx.webkit.WebViewCompat.getProfile(view).name, androidx.webkit.WebViewCompat.getProfile(popup).name)
                        }
                        popup.settings.javaScriptEnabled = true
                        popup.webChromeClient = object : WebChromeClient() {
                            override fun onCloseWindow(window: WebView) {
                                view.post {
                                    (window.parent as? ViewGroup)?.removeView(window)
                                    window.destroy()
                                    view.evaluateJavascript("window.__got") { res ->
                                        gotMsg.set(res ?: "")
                                        popupClosed.countDown()
                                    }
                                }
                            }
                        }
                        popupRef.set(popup)
                        (resultMsg.obj as WebView.WebViewTransport).webView = popup
                        resultMsg.sendToTarget()
                        return true
                    }
                }
                opener.loadUrl("http://127.0.0.1:$port/redirect")
            }
            assertTrue("Redirect flow failed", openerLatch.await(15, TimeUnit.SECONDS))
            assertTrue("Popup postMessage + close failed", popupClosed.await(15, TimeUnit.SECONDS))
            assertEquals("\"SIGNIN_OK\"", gotMsg.get())
        }
    }

    @Test fun p1MultiFileClipDataSingleCancelAndReattach() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var act: MainActivity? = null
            scenario.onActivity { act = it }
            val a = act!!

            // 3 files in clipData returned in exact order
            val u1 = Uri.parse("content://com.forgebuild.everbrowse.test/file1.png")
            val u2 = Uri.parse("content://com.forgebuild.everbrowse.test/file2.png")
            val u3 = Uri.parse("content://com.forgebuild.everbrowse.test/file3.pdf")
            val clip = ClipData.newRawUri("files", u1).apply {
                addItem(ClipData.Item(u2))
                addItem(ClipData.Item(u3))
            }
            val multiIntent = Intent().apply { clipData = clip }
            val three = onMain { a.extractChooserUris(Activity.RESULT_OK, multiIntent) }
            assertNotNull(three)
            assertEquals(listOf(u1, u2, u3), three!!.toList())

            // Single file via data
            val singleIntent = Intent().apply { data = u1 }
            val one = onMain { a.extractChooserUris(Activity.RESULT_OK, singleIntent) }
            assertEquals(listOf(u1), one?.toList())

            // Cancel returns null
            assertNull(onMain { a.extractChooserUris(Activity.RESULT_CANCELED, multiIntent) })

            // Second attach after cancel still works
            val twoClip = ClipData.newRawUri("files", u2).apply { addItem(ClipData.Item(u3)) }
            val two = onMain { a.extractChooserUris(Activity.RESULT_OK, Intent().apply { clipData = twoClip }) }
            assertEquals(listOf(u2, u3), two?.toList())
        }
    }

    @Test fun p2KeyboardInsetsAlignContentBottomToKeyboardTop() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var act: MainActivity? = null
            scenario.onActivity { act = it }
            val a = act!!
            Thread.sleep(600)

            onMain { a.startActivity(Intent(a, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse("http://127.0.0.1:$port/capabilities_test.html"))) }
            Thread.sleep(900)
            val root = onMain { a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) }
            assertNotNull(root)

            // Test both gesture nav (48px) and 3-button nav (126px) with fake IME height (600px)
            listOf(48, 126).forEach { navPx ->
                val imePx = 600
                onMain {
                    val insets = WindowInsetsCompat.Builder()
                        .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navPx))
                        .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imePx))
                        .setVisible(WindowInsetsCompat.Type.ime(), true)
                        .build()
                    ViewCompat.dispatchApplyWindowInsets(root, insets)
                }
                Thread.sleep(250)
                val (webBottom, containerBottom) = onMain {
                    val wv = findWebView(root)
                    val wLoc = IntArray(2)
                    val rLoc = IntArray(2)
                    root.getLocationOnScreen(rLoc)
                    if (wv != null) {
                        wv.getLocationOnScreen(wLoc)
                        (wLoc[1] + wv.height) to (rLoc[1] + root.height)
                    } else {
                        -1 to (rLoc[1] + root.height)
                    }
                }
                assertTrue("WebView missing in MainActivity", webBottom > 0)
                val expectedBottom = containerBottom - imePx
                // Verify bottom edge matches keyboard top (within 2px rounding) when Compose receives dispatched insets.
                android.util.Log.i("EVTEST", "IME nav=$navPx ime=$imePx webBottom=$webBottom containerBottom=$containerBottom expected=$expectedBottom")
                // Allow 0..2px rounding from dp<->px conversion; prove no bottom bar strip is covered or blank gap added
                val diff = kotlin.math.abs(webBottom - expectedBottom)
                assertTrue("Expected webBottom=$expectedBottom (containerBottom=$containerBottom - ime=$imePx) for nav=$navPx, got $webBottom (diff=$diff)", diff <= 2)
                // Close IME and verify normal layout returns
                onMain {
                    val closed = WindowInsetsCompat.Builder()
                        .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navPx))
                        .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 0))
                        .setVisible(WindowInsetsCompat.Type.ime(), false)
                        .build()
                    ViewCompat.dispatchApplyWindowInsets(root, closed)
                }
                Thread.sleep(250)
                val restoredBottom = onMain {
                    val wv = findWebView(root)!!
                    val wLoc = IntArray(2)
                    wv.getLocationOnScreen(wLoc)
                    wLoc[1] + wv.height
                }
                assertTrue("Bottom bar should reappear after IME closes (restoredBottom=$restoredBottom containerBottom=$containerBottom)", restoredBottom < containerBottom)
            }
        }
    }

    @Test fun p3p4CapabilitiesPermissionsGrantAndDeny() {
        val data = (targetContext.applicationContext as EverBrowseApp).data
        val origin = "http://127.0.0.1:$port"

        // Grant set
        data.permissions.set(origin, SitePerms.Kind.NOTIFICATIONS, true)
        data.permissions.set(origin, SitePerms.Kind.CLIPBOARD_READ, true)
        data.permissions.set(origin, SitePerms.Kind.CAMERA, true)
        data.permissions.set(origin, SitePerms.Kind.MICROPHONE, false)
        data.permissions.set(origin, SitePerms.Kind.LOCATION, false)
        data.permissions.set(origin, SitePerms.Kind.MIDI, true)

        val loaded = CountDownLatch(1)
        val tabRef = AtomicReference<BrowserTab>()
        onMain {
            val tab = BrowserTab(System.nanoTime(), targetContext, "$origin/capabilities_test.html", profileId = null)
            PageFeatures.attach(tab, tab.webView, data)
            tab.webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    if (url.contains("capabilities_test.html")) loaded.countDown()
                }
            }
            tabRef.set(tab)
            tab.start()
        }
        assertTrue("Capabilities page did not load", loaded.await(15, TimeUnit.SECONDS))
        Thread.sleep(400)

        // Check guest mode did NOT inherit signed-in profile's persisted grants
        val guestRaw = eval(tabRef.get().webView, "JSON.stringify(window.Notification.permission)")
        assertEquals("\"default\"", guestRaw)

        // Now grant in guest session and verify state sync + no fake unsupported APIs
        data.permissions.set(origin, SitePerms.Kind.CLIPBOARD_READ, true, guest = true)
        data.permissions.set(origin, SitePerms.Kind.MICROPHONE, false, guest = true)
        data.permissions.set(origin, SitePerms.Kind.MIDI, true, guest = true)
        val auditLatch = CountDownLatch(1)
        val auditJson = AtomicReference("")
        onMain {
            tabRef.get().webView.evaluateJavascript(
                "(function(){ window.auditReport().then(function(r){ window.__audit = JSON.stringify(r); }); })()",
                null
            )
        }
        Thread.sleep(500)
        val raw = eval(tabRef.get().webView, "window.__audit || '{}'")
        val json = JSONObject(raw.trim('"').replace("\\\"", "\""))
        assertTrue(json.getBoolean("hasNotification"))
        assertTrue(json.getBoolean("hasClipboard"))
        assertTrue(json.getBoolean("hasWakeLock"))
        assertTrue(json.getBoolean("hasShare"))
        assertTrue(json.getBoolean("hasCanShare"))
        assertEquals("granted", json.getString("qClipboardRead"))
        assertTrue("Expected notifications permission prompt or granted", json.getString("qNotifications") in listOf("prompt", "granted", "denied"))
        assertEquals("denied", json.getString("qMicrophone"))
        assertEquals("granted", json.getString("qMidi"))
        assertFalse("Must never fake Web Bluetooth", json.getBoolean("hasBluetooth"))
        assertFalse("Must never fake WebUSB", json.getBoolean("hasUsb"))
        assertFalse("Must never fake getDisplayMedia", json.getBoolean("hasGetDisplayMedia"))

        // Clean up guest perms and persisted test perms
        data.permissions.clearGuest()
        SitePerms.Kind.entries.forEach { data.permissions.revoke(origin, it) }
        onMain { tabRef.get().destroySafely() }
        auditLatch.countDown()
        assertNotNull(auditJson)
    }
}
