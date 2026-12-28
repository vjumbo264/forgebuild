package com.forgebuild.everbrowse.core

/**
 * Classifies links so WebView stays on internal web schemes and external/intent schemes
 * never crash the browser or leak query tokens in confirmation dialogs.
 */
object ExternalUrlPolicy {
    private val INTERNAL_SCHEMES = setOf(
        "http", "https", "about", "data", "blob", "javascript", "content", "file"
    )

    sealed class Action {
        /** Let WebView handle the navigation itself. */
        data object LoadInWebView : Action()
        /** Reject silently or with a generic notice (e.g. malformed or empty scheme). */
        data class Reject(val reason: String) : Action()
        /** Prompt the user before opening an external app via Intent. */
        data class External(val scheme: String, val displayLabel: String, val isIntentUri: Boolean) : Action()
    }

    fun classify(rawUrl: String): Action {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return Action.Reject("Empty link")
        val colon = trimmed.indexOf(':')
        if (colon <= 0) return Action.Reject("Invalid link")
        val scheme = trimmed.substring(0, colon).lowercase()
        if (scheme in INTERNAL_SCHEMES) return Action.LoadInWebView
        if (!scheme.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) {
            return Action.Reject("Invalid link scheme")
        }
        val label = when (scheme) {
            "tel" -> "Phone app"
            "mailto" -> "Email app"
            "sms", "smsto", "mms" -> "Messaging app"
            "geo" -> "Maps app"
            "market" -> "Play Store"
            "intent" -> "another app"
            else -> "$scheme link"
        }
        return Action.External(scheme = scheme, displayLabel = label, isIntentUri = scheme == "intent")
    }

    /** Only allow http/https fallback URLs from intent:// links (never javascript:/file:/intent: loops). */
    fun safeFallbackUrl(candidate: String?): String? {
        if (candidate.isNullOrBlank()) return null
        val trimmed = candidate.trim()
        val lower = trimmed.lowercase()
        return if (lower.startsWith("https://") || lower.startsWith("http://")) trimmed else null
    }

    /** Strip query/fragment before showing a destination to the user in a dialog or log. */
    fun displayTarget(rawUrl: String): String {
        val q = rawUrl.indexOf('?')
        val h = rawUrl.indexOf('#')
        val cut = listOf(q, h).filter { it >= 0 }.minOrNull() ?: rawUrl.length
        return rawUrl.substring(0, cut).take(80)
    }

    /** Only allow safe schemes when sharing pages via Web Share. */
    fun safeShareUrl(candidate: String?): String? {
        if (candidate.isNullOrBlank()) return null
        val trimmed = candidate.trim()
        val lower = trimmed.lowercase()
        return if (lower.startsWith("https://") || lower.startsWith("http://")) trimmed else null
    }
}
