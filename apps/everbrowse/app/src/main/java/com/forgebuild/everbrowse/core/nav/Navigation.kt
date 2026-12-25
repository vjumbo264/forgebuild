package com.forgebuild.everbrowse.core.nav

/** What one press of Back does. */
sealed interface Back {
    /** Move this many entries in the WebView history (negative). */
    data class Go(val steps: Int) : Back
    /** Close this tab and return to the tab that opened it. */
    object CloseToOpener : Back
    /** Nothing earlier exists. */
    object Home : Back
}

object BackPolicy {
    private fun blank(url: String) = url.isBlank() || url == "about:blank"

    /** [bounced] holds pages that sent the browser onwards by themselves; going back to one would bounce again. */
    fun decide(history: List<String>, index: Int, bounced: Set<String>, hasOpener: Boolean): Back {
        for (i in minOf(index, history.size) - 1 downTo 0) {
            val url = history[i]
            if (!blank(url) && url !in bounced && url != history.getOrNull(index)) return Back.Go(i - index)
        }
        return if (hasOpener) Back.CloseToOpener else Back.Home
    }
}

/**
 * Spots meta refresh and script redirects: a navigation nobody tapped, starting while the page
 * is still loading or just after it finished. Server (30x) redirects leave no history entry.
 */
class RedirectTracker(private val windowMillis: Long = 2500) {
    private var loading = false
    private var finishedAt = 0L
    val bounced = LinkedHashSet<String>()

    fun started() { loading = true }
    fun finished(now: Long) { loading = false; finishedAt = now }

    fun navigating(current: String?, target: String, hasGesture: Boolean, serverRedirect: Boolean, now: Long) {
        if (hasGesture || serverRedirect || current.isNullOrBlank() || current == "about:blank" || current == target) return
        if (loading || now - finishedAt < windowMillis) {
            bounced.add(current)
            while (bounced.size > 50) bounced.remove(bounced.first())
        }
    }

    /** The user asked for this address, so it is a real stop again. */
    fun chosen(url: String) { bounced.remove(url) }
}
