package com.forgebuild.everbrowse.app

import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** androidx.webkit multi-profile. ProfileStore is UI-thread only; CookieManager is not. */
object WebProfiles {
    private val cache = ConcurrentHashMap<String, CookieManager>()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    val supported: Boolean get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    /** Must run before anything else touches [view]. A null id keeps the default (guest) profile. */
    fun attach(view: WebView, id: String?) {
        if (id == null) return
        check(supported) { "Profiles need a newer Android System WebView" }
        val store = ProfileStore.getInstance()
        val isNew = id !in store.allProfileNames
        store.getOrCreateProfile(id)
        WebViewCompat.setProfile(view, id)
        val profile = WebViewCompat.getProfile(view)
        cache[id] = profile.cookieManager
        // WebView saves its name-to-folder list late. If it was lost, a "new" profile can be given
        // another profile's old folder, so a new profile is always emptied before use.
        if (isNew) {
            profile.cookieManager.removeAllCookies(null)
            profile.webStorage.deleteAllData()
        }
    }

    /** Cookie jar of a profile; null if it does not exist, never the guest jar by mistake. */
    fun cookies(id: String?): CookieManager? {
        if (id == null) return CookieManager.getInstance()
        cache[id]?.let { return it }
        if (!supported) return null
        // A deleted profile has no jar; asking the store for it anyway can throw inside WebView.
        val load = {
            runCatching {
                val store = ProfileStore.getInstance()
                if (id in store.allProfileNames) store.getProfile(id)?.cookieManager?.let { cache[id] = it }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) load()
        else {
            val latch = CountDownLatch(1)
            main.post { load(); latch.countDown() }
            latch.await(5, TimeUnit.SECONDS)
        }
        return cache[id]
    }

    /** Clears a profile's cookies and storage now; the profile itself goes at the next start. */
    fun wipe(id: String) {
        cache.remove(id)
        if (!supported) return
        val profile = ProfileStore.getInstance().getProfile(id) ?: return
        profile.cookieManager.removeAllCookies(null)
        profile.cookieManager.flush()
        profile.webStorage.deleteAllData()
        profile.geolocationPermissions.clearAll()
    }

    /** Deletes a profile not loaded in this process. True when it is gone. */
    fun delete(id: String): Boolean {
        if (!supported) return false
        return runCatching { ProfileStore.getInstance().deleteProfile(id); true }.getOrDefault(false)
    }

    fun flush() {
        CookieManager.getInstance().flush()
        cache.values.forEach { it.flush() }
    }
}
