package com.forgebuild.everbrowse

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.forgebuild.everbrowse.core.nav.Back
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Back through real redirects in a real WebView. */
@RunWith(AndroidJUnit4::class)
class BackTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun serve(): ServerSocket {
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            // One thread per connection: an idle preconnect must not block the next request.
            while (!server.isClosed) runCatching {
                val socket = server.accept()
                thread(isDaemon = true) { runCatching { socket.use { s ->
                    val path = s.getInputStream().bufferedReader().readLine().orEmpty().split(" ").getOrElse(1) { "/" }
                    val body = when (path) {
                        "/js" -> "<script>setTimeout(function(){location.href='/end'},300)</script>js"
                        "/meta" -> "<meta http-equiv='refresh' content='1;url=/end'>meta"
                        else -> "<title>${path.drop(1)}</title>$path"
                    }
                    val head = if (path == "/302") "HTTP/1.1 302 Found\r\nLocation: /end\r\n" else "HTTP/1.1 200 OK\r\n"
                    s.getOutputStream().write(
                        "${head}Content-Type: text/html\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                } } }
            }
        }
        return server
    }

    private fun <T> onMain(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private var note = ""

    private fun settle(tab: BrowserTab, path: String) {
        val end = System.currentTimeMillis() + 20_000
        while (onMain { tab.webView.url }?.endsWith(path) != true) {
            check(System.currentTimeMillis() < end) {
                "never reached $path ($note): " + onMain {
                    val list = tab.webView.copyBackForwardList()
                    "url=${tab.webView.url} index=${list.currentIndex} history=" +
                        List(list.size) { list.getItemAtIndex(it).url } + " bounced=" + tab.redirects.bounced
                }
            }
            Thread.sleep(200)
        }
        Thread.sleep(1500)
    }

    @Test fun oneBackPassesEveryKindOfRedirect() {
        val server = serve()
        val base = "http://127.0.0.1:${server.localPort}"
        for (kind in listOf("/302", "/meta", "/js")) {
            val tab = onMain {
                BrowserTab(1, instrumentation.targetContext).also { t ->
                    t.webView.webViewClient = TrackingClient(t)
                    t.load("$base/start")
                }
            }
            settle(tab, "/start")
            // Stay long enough that leaving is clearly not an automatic redirect.
            Thread.sleep(3000)
            onMain { tab.load("$base$kind") }
            settle(tab, "/end")
            val did = onMain { "" + tab.goBack() + " can-2=" + tab.webView.canGoBackOrForward(-2) }
            android.util.Log.i("EVTEST", "$kind back=$did")
            note = "$kind back=$did"
            settle(tab, "/start")
            Thread.sleep(2000)
            assertEquals(kind, "$base/start", onMain { tab.webView.url })
            assertEquals(kind, Back.Go(0), onMain { tab.goBack() })
            onMain { tab.webView.destroy() }
        }
        server.close()
    }
}
