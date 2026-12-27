package com.forgebuild.everbrowse

import android.content.Context
import android.view.View
import android.webkit.WebView

/**
 * While [keepLive] is set the page is not told that the app left the screen, so it goes on
 * polling and is already up to date on return. Only the tab on screen gets this.
 */
class LiveWebView(context: Context) : WebView(context) {
    var keepLive = false
        set(value) {
            field = value
            setRendererPriorityPolicy(if (value) RENDERER_PRIORITY_IMPORTANT else RENDERER_PRIORITY_BOUND, !value)
        }

    override fun onWindowVisibilityChanged(visibility: Int) =
        super.onWindowVisibilityChanged(if (keepLive) View.VISIBLE else visibility)
}
