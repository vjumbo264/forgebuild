package com.forgebuild.everbrowse.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.forgebuild.everbrowse.core.NetworkPolicy
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Shared connectivity tracker for both the download engine and WebView.
 *
 * Uses all non-suspended INTERNET networks (without strictly requiring
 * NET_CAPABILITY_VALIDATED, which lags or fails on slow links) and applies a
 * short grace window on loss so brief handovers do not flap websites offline.
 */
object NetworkState {
    private val policy = NetworkPolicy()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(Boolean) -> Unit>()
    private val checkOffline = Runnable {
        val changed = policy.poll(SystemClock.elapsedRealtime())
        if (changed != null) dispatch(changed)
        else scheduleIfNeeded()
    }

    @Volatile private var started = false
    @Volatile private var registered = false

    fun start(context: Context) {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            seed(cm)
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val caps = cm.getNetworkCapabilities(network)
                    if (caps != null) applyCaps(network, caps)
                    else {
                        val changed = policy.update(network.toString(), usable = true, validated = false, nowMs = SystemClock.elapsedRealtime())
                        handle(changed)
                    }
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    applyCaps(network, caps)
                }

                override fun onLost(network: Network) {
                    handle(policy.remove(network.toString(), SystemClock.elapsedRealtime()))
                }

                override fun onUnavailable() {
                    scheduleIfNeeded()
                }
            }
            registered = runCatching { cm.registerNetworkCallback(request, callback) }.isSuccess
        }
    }

    fun isOnline(context: Context): Boolean {
        start(context)
        if (!registered) {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            return isUsable(caps)
        }
        return policy.isOnline(SystemClock.elapsedRealtime())
    }

    fun addListener(context: Context, listener: (Boolean) -> Unit) {
        start(context)
        listeners.add(listener)
    }

    fun removeListener(listener: (Boolean) -> Unit) {
        listeners.remove(listener)
    }

    private fun seed(cm: ConnectivityManager) {
        val now = SystemClock.elapsedRealtime()
        @Suppress("DEPRECATION")
        val existing = runCatching { cm.allNetworks }.getOrNull().orEmpty()
        if (existing.isNotEmpty()) {
            existing.forEach { n ->
                val caps = cm.getNetworkCapabilities(n) ?: return@forEach
                policy.update(n.toString(), isUsable(caps), isValidated(caps), now)
            }
            return
        }
        cm.activeNetwork?.let { active ->
            cm.getNetworkCapabilities(active)?.let { caps ->
                policy.update(active.toString(), isUsable(caps), isValidated(caps), now)
            }
        }
    }

    private fun applyCaps(network: Network, caps: NetworkCapabilities) {
        val changed = policy.update(network.toString(), isUsable(caps), isValidated(caps), SystemClock.elapsedRealtime())
        handle(changed)
    }

    private fun isUsable(caps: NetworkCapabilities): Boolean {
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.P ||
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
    }

    private fun isValidated(caps: NetworkCapabilities): Boolean =
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

    private fun handle(changed: Boolean?) {
        if (changed != null) dispatch(changed)
        scheduleIfNeeded()
    }

    private fun scheduleIfNeeded() {
        main.removeCallbacks(checkOffline)
        policy.nextCheckDelayMs(SystemClock.elapsedRealtime())?.let { delay ->
            main.postDelayed(checkOffline, delay)
        }
    }

    private fun dispatch(online: Boolean) {
        main.post { listeners.forEach { it(online) } }
    }
}
