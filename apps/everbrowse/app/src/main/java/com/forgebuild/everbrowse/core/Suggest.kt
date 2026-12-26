package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.data.Bookmark
import com.forgebuild.everbrowse.core.data.Visit
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Suggestion(val url: String, val title: String, val bookmarked: Boolean)

object Suggest {
    /** History and bookmarks matching every typed word, most often and most recently used first. */
    fun local(query: String, history: List<Visit>, bookmarks: List<Bookmark>, now: Long, limit: Int = 6): List<Suggestion> {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        fun matches(url: String, title: String): Boolean {
            val text = (title + " " + url.substringAfter("://")).lowercase()
            return words.all { it in text }
        }
        val scores = HashMap<String, Double>()
        val titles = HashMap<String, String>()
        history.forEach { v ->
            if (matches(v.url, v.title)) {
                val days = (now - v.time).coerceAtLeast(0) / 86_400_000.0
                scores.merge(v.url, 1.0 / (1.0 + days / 7.0), Double::plus)
                titles.putIfAbsent(v.url, v.title)
            }
        }
        val saved = bookmarks.filter { matches(it.url, it.title) }.associateBy { it.url }
        saved.values.forEach { scores.merge(it.url, 1.0, Double::plus); titles[it.url] = it.title }
        return scores.entries.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .take(limit).map { Suggestion(it.key, titles[it.key] ?: it.key, it.key in saved) }
    }

    /** Whether typed text may leave the phone: not addresses, and nothing resembling a login. */
    fun sendable(text: String): Boolean {
        val q = text.trim()
        if (q.isEmpty() || q.length > 100 || "://" in q || "@" in q) return false
        if (Regex("(?i)(password|passwd|pwd|token|secret)\\s*[:=]").containsMatchIn(q)) return false
        return q.contains(' ') || q.none { it == '.' || it == ':' || it == '/' }
    }

    /** Reply shape: ["typed",["one","two"],...] */
    fun parse(body: String): List<String> = runCatching {
        ((Json.parse(body) as List<*>)[1] as List<*>).filterIsInstance<String>()
    }.getOrDefault(emptyList())

    /** No cookies are sent. Any failure, including being offline, gives no suggestions. */
    fun online(query: String): List<String> = runCatching {
        if (!sendable(query)) return emptyList()
        val address = "https://suggestqueries.google.com/complete/search?client=firefox&ie=utf-8&oe=utf-8&q=" +
            URLEncoder.encode(query.trim(), "UTF-8")
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 3000
        connection.readTimeout = 3000
        try {
            parse(connection.inputStream.bufferedReader().readText()).take(5)
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(emptyList())
}
