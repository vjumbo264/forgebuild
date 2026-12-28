package com.forgebuild.everbrowse

import android.os.Parcel
import android.util.Base64
import com.forgebuild.everbrowse.app.WebProfiles
import com.forgebuild.everbrowse.core.data.SavedTab
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebResourceRequest
import android.webkit.WebViewClient
import android.graphics.Bitmap
import android.os.SystemClock
import com.forgebuild.everbrowse.core.nav.Back
import com.forgebuild.everbrowse.core.nav.BackPolicy
import com.forgebuild.everbrowse.core.nav.RedirectTracker
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import androidx.compose.runtime.getValue
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import com.forgebuild.everbrowse.core.Viewport
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * One browser tab. The WebView instance is created once per tab and kept alive
 * for the tab's lifetime; across configuration changes the SAME WebView is
 * reused (the Activity is not destroyed thanks to configChanges), and across
 * process death within the same task the full WebView state bundle is saved /
 * restored so pages come back without a network refresh.
 */
class BrowserTab(
    val id: Long,
    context: Context,
    private val initialUrl: String = AddressResolver.HOME_URL,
    val isNewWindow: Boolean = false,
    /** WebView profile this tab lives in; null = guest (default profile). */
    val profileId: String? = null,
) {
    companion object {
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
    }

    var isHomePage by mutableStateOf(
        if (isNewWindow) false
        else (initialUrl.isBlank() || initialUrl == AddressResolver.HOME_URL || initialUrl == "about:blank")
    )
    var currentUrl by mutableStateOf(if (isHomePage) AddressResolver.HOME_URL else initialUrl)
    var title by mutableStateOf(if (isHomePage) "Home" else if (isNewWindow) "Loading..." else "")
    var isLoading by mutableStateOf(isNewWindow)
    /** Why the main page did not load; cleared when another load starts. */
    var loadError by mutableStateOf<String?>(null)
    var progress by mutableIntStateOf(if (isNewWindow) 10 else 100)
    var isDesktopMode by mutableStateOf(false)
    /** The page address, readable from WebView's background threads. */
    @Volatile var pageUrl: String = initialUrl
    @Volatile var isDestroyed: Boolean = false
    @Volatile var wakeLockCount: Int = 0
    /** Non-null if attaching the tab's profile failed (never silently falls back to guest). */
    @Volatile var profileAttachError: String? = null
    private var scaleHandler: ScriptHandler? = null
    private var scalePercent = 100
    /**
     * Receives blob: files in chunks. Pages can see this object, so only a token issued by
     * [downloadBlob] is accepted.
     */
    inner class PageBridge {
        private val open = HashMap<String, Pair<File, FileOutputStream>>()

        fun expect(token: String, file: File) = synchronized(open) { open[token] = file to FileOutputStream(file) }

        @JavascriptInterface
        fun chunk(token: String, base64: String) = synchronized(open) {
            open[token]?.second?.write(Base64.decode(base64, Base64.DEFAULT)); Unit
        }

        @JavascriptInterface
        fun done(token: String, ok: Boolean) {
            val (file, out) = synchronized(open) { open.remove(token) } ?: return
            out.close()
            webView.post { onBlobFile?.invoke(token, if (ok) file else null); if (!ok) file.delete() }
        }

        /** A urlencoded form about to be POSTed, kept in case it turns into a download. */
        @JavascriptInterface
        fun form(action: String, body: String) {
            if (body.length <= 100_000) lastPost = action to body
        }
    }

    @Volatile var lastPost: Pair<String, String>? = null
    var onBlobFile: ((token: String, file: File?) -> Unit)? = null
    private val blobNames = HashMap<String, Pair<String, String>>()
    fun blobInfo(token: String) = blobNames.remove(token)
    private val bridge = PageBridge()
    var previousWebUrlBeforeHome: String? = null
    var uid: String = UUID.randomUUID().toString()
        private set
    /** uid of the tab whose link opened this one. */
    var opener: String? = null
    val redirects = RedirectTracker()


    private val mobileUserAgent: String

    @SuppressLint("SetJavaScriptEnabled")
    val webView: LiveWebView = LiveWebView(context).apply {
        // Must come first: a WebView cannot change profile once it has been used.
        runCatching { WebProfiles.attach(this, profileId) }.onFailure { err ->
            profileAttachError = err.message ?: "Could not attach profile"
            com.forgebuild.everbrowse.core.CrashLogger.recordEvent("profile_attach_error", err.toString())
        }
        // Solid opaque background: DO NOT set Color.TRANSPARENT as it breaks hardware-accelerated
        // Canvas/WebGL/Monaco editor rendering on Android.
        setBackgroundColor(Color.WHITE)
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
        setInitialScale(0)

        val rawUa = settings.userAgentString
        mobileUserAgent = rawUa.replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+\\s*"), "")

        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = true
            allowContentAccess = true
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportMultipleWindows(true)
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            offscreenPreRaster = true
            textZoom = 100
            userAgentString = mobileUserAgent
        }

        // Enable third-party and cross-origin cookies so web apps, auth dialogs,
        // and embedded frames work smoothly
        val cookieManager = if (profileId == null) CookieManager.getInstance() else WebProfiles.cookies(profileId)
        cookieManager?.setAcceptCookie(true)
        cookieManager?.setAcceptThirdPartyCookies(this, true)

        // Enable WebAuthn/Passkeys and Payment Request API when the system WebView supports them.
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) {
                WebSettingsCompat.setWebAuthenticationSupport(
                    settings, WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER
                )
            }
        }
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.PAYMENT_REQUEST)) {
                WebSettingsCompat.setPaymentRequestEnabled(settings, true)
            }
        }

        addJavascriptInterface(bridge, "EverBrowseBlobBridge")

        // crash_fix_1: see ShapeDetectionPolicy.
        runCatching {
            val provider = androidx.webkit.WebViewCompat.getCurrentWebViewPackage(context)?.packageName
            if (!com.forgebuild.everbrowse.core.ShapeDetectionPolicy.isSafe(provider) &&
                WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(
                    this, com.forgebuild.everbrowse.core.ShapeDetectionPolicy.HIDE_SCRIPT, setOf("*"))
            }
        }
    }

    fun setAutoplay(enabled: Boolean) {
        if (isDestroyed) return
        runCatching { webView.settings.mediaPlaybackRequiresUserGesture = !enabled }
    }

    /** Detaches and destroys the underlying WebView at most once. */
    fun destroySafely() {
        if (isDestroyed) return
        isDestroyed = true
        wakeLockCount = 0
        runCatching { scaleHandler?.remove() }
        scaleHandler = null
        com.forgebuild.everbrowse.app.PageFeatures.clearTab(this)
        runCatching { (webView.parent as? android.view.ViewGroup)?.removeView(webView) }
        runCatching { webView.stopLoading() }
        runCatching { webView.removeJavascriptInterface("EverBrowseBlobBridge") }
        runCatching { webView.removeJavascriptInterface("EverBrowseAds") }
        runCatching { webView.removeJavascriptInterface("EverBrowseSite") }
        runCatching { webView.webViewClient = WebViewClient() }
        runCatching { webView.webChromeClient = null }
        runCatching { webView.destroy() }
    }

    var restoredFromState = false
        private set

    /** Loads the first page. Called once the tab is wired, so that page gets every feature. */
    fun start() {
        if (!isHomePage && initialUrl.isNotBlank()) load(initialUrl)
    }

    /** Sites with their own dark style use it; others are darkened unless the user said not to. */
    fun allowDarkening(allowed: Boolean) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, allowed)
        }
    }

    fun downloadBlob(blobUrl: String, suggestedName: String? = null, mimeType: String? = null) {
        val token = UUID.randomUUID().toString()
        blobNames[token] = (suggestedName ?: "download") to (mimeType ?: "application/octet-stream")
        bridge.expect(token, File(webView.context.cacheDir, "blob-$token"))
        val js = """
            (async function() {
                var t = ${JSONObject.quote(token)};
                try {
                    var blob = await (await fetch(${JSONObject.quote(blobUrl)})).blob();
                    for (var at = 0; at < blob.size; at += 524288) {
                        var data = await new Promise(function(ok, no) {
                            var r = new FileReader();
                            r.onload = function() { ok(r.result.substring(r.result.indexOf(',') + 1)); };
                            r.onerror = no;
                            r.readAsDataURL(blob.slice(at, at + 524288));
                        });
                        window.EverBrowseBlobBridge.chunk(t, data);
                    }
                    window.EverBrowseBlobBridge.done(t, true);
                } catch (e) {
                    window.EverBrowseBlobBridge.done(t, false);
                }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    /** Notes urlencoded form posts so a POST-generated download can be repeated by the engine. */
    fun watchForms() {
        webView.evaluateJavascript("""
            (function() {
                if (window.__everbrowseForms) return;
                window.__everbrowseForms = true;
                document.addEventListener('submit', function(e) {
                    var f = e.target;
                    if ((f.method || '').toLowerCase() !== 'post' || f.enctype === 'multipart/form-data') return;
                    var data = new FormData(f);
                    if (e.submitter && e.submitter.name) data.append(e.submitter.name, e.submitter.value);
                    window.EverBrowseBlobBridge.form(f.action, new URLSearchParams(data).toString());
                }, true);
            })();
        """.trimIndent(), null)
    }

    /** Back/forward history as text for the tab store. */
    fun packState(): String? {
        if (isDestroyed || isHomePage) return null
        val bundle = Bundle()
        webView.saveState(bundle) ?: return null
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(bundle)
            Base64.encodeToString(parcel.marshall(), Base64.NO_WRAP).takeIf { it.length < 400_000 }
        } finally {
            parcel.recycle()
        }
    }

    fun restore(saved: SavedTab) {
        if (saved.uid.isNotBlank()) uid = saved.uid
        opener = saved.opener
        redirects.bounced.addAll(saved.bounced)
        if (saved.desktop) setDesktopMode(true, reloadNow = false)
        isHomePage = saved.home
        currentUrl = if (saved.home) AddressResolver.HOME_URL else saved.url
        title = saved.title
        if (saved.home) return
        val restored = saved.state?.let { text ->
            runCatching {
                val bytes = Base64.decode(text, Base64.NO_WRAP)
                val parcel = Parcel.obtain()
                try {
                    parcel.unmarshall(bytes, 0, bytes.size)
                    parcel.setDataPosition(0)
                    val bundle = parcel.readBundle(javaClass.classLoader)!!
                    webView.restoreState(bundle) != null
                } finally {
                    parcel.recycle()
                }
            }.getOrDefault(false)
        } ?: false
        if (!restored) webView.loadUrl(saved.url)
    }

    fun snapshot() = SavedTab(
        currentUrl, title, isDesktopMode, isHomePage, packState(), uid, opener, redirects.bounced.toList())

    /** Website scale; desktop mode uses the same script to lay out at 1280 wide. */
    fun applyScale(percent: Int = scalePercent) {
        scalePercent = percent
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        scaleHandler?.remove()
        val device = webView.context.resources.configuration.screenWidthDp
        scaleHandler = Viewport.script(device, percent, isDesktopMode)
            ?.let { WebViewCompat.addDocumentStartJavaScript(webView, it, setOf("*")) }
    }

    fun setDesktopMode(enabled: Boolean, reloadNow: Boolean = true) {
        if (isDesktopMode != enabled) {
            isDesktopMode = enabled
            webView.settings.userAgentString = if (enabled) DESKTOP_USER_AGENT else mobileUserAgent
            webView.settings.useWideViewPort = true
            webView.settings.loadWithOverviewMode = true
            applyScale()
            if (reloadNow && !isHomePage) {
                reload()
            }
        }
    }

    fun toggleDesktopMode() {
        setDesktopMode(!isDesktopMode, reloadNow = true)
    }

    /**
     * Expands the page viewport to a true desktop layout (1280px) when Desktop Mode is enabled,
     * overriding any responsive mobile meta viewport tags that crush/squeeze desktop layouts.
     */
    fun applyDesktopViewport() {
        if (!isHomePage && isDesktopMode && !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            val js = """
                (function() {
                    var meta = document.querySelector('meta[name="viewport"]');
                    if (!meta) {
                        meta = document.createElement('meta');
                        meta.name = 'viewport';
                        document.head.appendChild(meta);
                    }
                    meta.setAttribute('content', 'width=1280, initial-scale=0.1, user-scalable=yes');
                })();
            """.trimIndent()
            webView.evaluateJavascript(js, null)
        }
    }

    fun load(url: String) {
        if (isDestroyed) return
        val resolved = AddressResolver.resolve(url)
        if (resolved == AddressResolver.HOME_URL) {
            if (!isHomePage && currentUrl.isNotBlank() && currentUrl != AddressResolver.HOME_URL) {
                previousWebUrlBeforeHome = currentUrl
            }
            isHomePage = true
            currentUrl = AddressResolver.HOME_URL
            title = "Home"
            isLoading = false
            progress = 100
            webView.stopLoading()
        } else {
            previousWebUrlBeforeHome = null
            redirects.chosen(resolved)
            // Colab and sites open in standard mobile mode by default, unless user has toggled desktop mode
            isHomePage = false
            currentUrl = resolved
            isLoading = true
            progress = 10
            webView.loadUrl(resolved)
        }
    }

    fun stopLoading() {
        if (!isDestroyed && !isHomePage) {
            webView.stopLoading()
            isLoading = false
            progress = 100
        }
    }

    fun reload(bypassCache: Boolean = true) {
        if (isDestroyed) return
        if (isHomePage) {
            isLoading = false
            progress = 100
            return
        }
        isLoading = true
        progress = 15
        if (bypassCache) {
            val prevCacheMode = webView.settings.cacheMode
            webView.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            if (webView.url.isNullOrBlank() || webView.url == "about:blank") {
                if (currentUrl.isNotBlank() && currentUrl != AddressResolver.HOME_URL) {
                    webView.loadUrl(currentUrl)
                } else {
                    webView.reload()
                }
            } else {
                webView.reload()
            }
            webView.postDelayed({
                try {
                    webView.settings.cacheMode = prevCacheMode
                } catch (_: Exception) {}
            }, 2500)
        } else {
            if (webView.url.isNullOrBlank() || webView.url == "about:blank") {
                if (currentUrl.isNotBlank() && currentUrl != AddressResolver.HOME_URL) {
                    webView.loadUrl(currentUrl)
                } else {
                    webView.reload()
                }
            } else {
                webView.reload()
            }
        }
    }

    /**
     * One step back. Returns [Back.Go] when this tab moved, [Back.CloseToOpener] when the caller
     * should close it, and [Back.Home] when there is nothing earlier (the tab is on Home already).
     */
    fun goBack(): Back {
        if (isDestroyed) return Back.Home
        if (isHomePage) {
            val prev = previousWebUrlBeforeHome
            if (!prev.isNullOrBlank() && prev != AddressResolver.HOME_URL) {
                previousWebUrlBeforeHome = null
                isHomePage = false
                currentUrl = prev
                if (webView.url != prev) webView.loadUrl(prev)
                return Back.Go(-1)
            }
            return if (opener != null) Back.CloseToOpener else Back.Home
        }
        val list = webView.copyBackForwardList()
        val urls = List(list.size) { list.getItemAtIndex(it).url }
        val step = BackPolicy.decide(urls, list.currentIndex, redirects.bounced, opener != null)
        when (step) {
            is Back.Go -> {
                // Chromium already leaves some redirect entries out of its offsets and refuses
                // the longer jump, so take the largest one it accepts.
                var steps = step.steps
                while (steps < -1 && !webView.canGoBackOrForward(steps)) steps++
                webView.goBackOrForward(steps)
            }
            Back.Home -> { load(AddressResolver.HOME_URL); previousWebUrlBeforeHome = null }
            Back.CloseToOpener -> {}
        }
        return if (step == Back.Home) Back.Go(0) else step
    }

    val displayTitle: String
        get() = when {
            isHomePage -> "Home"
            title.isNotBlank() -> title
            currentUrl.isNotBlank() -> currentUrl
            else -> "New Tab"
        }

    val displayUrl: String
        get() = when {
            isHomePage -> "everbrowse://home"
            currentUrl.isNotBlank() -> currentUrl
            else -> ""
        }
}

/** Every tab's client extends this, so redirects are always noticed. */
open class TrackingClient(private val owner: BrowserTab) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (request.isForMainFrame) {
            owner.redirects.navigating(
                view.url, request.url.toString(), request.hasGesture(),
                Build.VERSION.SDK_INT >= 24 && request.isRedirect, SystemClock.elapsedRealtime())
        }
        return false
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = owner.redirects.started()

    override fun onPageFinished(view: WebView, url: String) = owner.redirects.finished(SystemClock.elapsedRealtime())
}
