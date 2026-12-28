package com.forgebuild.everbrowse

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView

/**
 * While [keepLive] is set the page is not told that the app left the screen, so it goes on
 * polling and is already up to date on return. Only the tab on screen gets this.
 */
class LiveWebView(context: Context) : WebView(context) {
    /** Monotonic timestamp of the latest real touch inside this WebView (for gesture-gated bridges). */
    @Volatile var lastUserTouchMs: Long = 0L
        private set

    fun hasRecentGesture(windowMs: Long = 5_000L): Boolean {
        val last = lastUserTouchMs
        return last > 0L && (SystemClock.elapsedRealtime() - last) <= windowMs
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev != null && (ev.actionMasked == MotionEvent.ACTION_DOWN || ev.actionMasked == MotionEvent.ACTION_UP)) {
            lastUserTouchMs = SystemClock.elapsedRealtime()
        }
        return super.dispatchTouchEvent(ev)
    }

    var keepLive = false
        set(value) {
            field = value
            runCatching {
                setRendererPriorityPolicy(if (value) RENDERER_PRIORITY_IMPORTANT else RENDERER_PRIORITY_BOUND, !value)
            }
        }

    override fun onWindowVisibilityChanged(visibility: Int) =
        super.onWindowVisibilityChanged(if (keepLive) View.VISIBLE else visibility)
}
