package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.data.Visit
import java.io.File

data class Site(val host: String, val url: String, val title: String, val pinned: Boolean)

fun hostOf(url: String): String =
    runCatching { java.net.URI(url.substringBefore('?').substringBefore('#')).host?.lowercase() }.getOrNull().orEmpty()

/** Home screen sites: the user's pins first, then hosts ranked by how often and how recently they were visited. */
class Sites(private val file: File) {
    private data class Pin(val host: String, val url: String, val title: String)
    private val pins = ArrayList<Pin>()
    private val removed = LinkedHashSet<String>()

    init {
        runCatching {
            if (file.isFile) Json.obj(file.readText()).let { m ->
                m.objects("pins").forEach { pins.add(Pin(it.str("host"), it.str("url"), it.str("title"))) }
                (m["removed"] as? List<*>)?.filterIsInstance<String>()?.let { removed.addAll(it) }
            }
        }
    }

    @Synchronized fun top(history: List<Visit>, now: Long, limit: Int = 8): List<Site> {
        val pinned = pins.map { Site(it.host, it.url, it.title, true) }
        val taken = pins.map { it.host }.toSet()
        val ranked = history.groupBy { hostOf(it.url) }
            .filterKeys { it.isNotEmpty() && it !in taken && it !in removed }
            .map { (host, visits) ->
                val score = visits.sumOf { 1.0 / (1.0 + (now - it.time).coerceAtLeast(0) / 604_800_000.0) }
                val latest = visits.maxBy { it.time }
                // The tile opens the site's front page, not whatever was read last.
                val root = latest.url.substringBefore("://") + "://" + latest.url.substringAfter("://").substringBefore('/') + "/"
                val title = visits.firstOrNull { it.url == root }?.title ?: host.removePrefix("www.")
                Triple(score, latest.time, Site(host, root, title, false))
            }
            .sortedWith(compareByDescending<Triple<Double, Long, Site>> { it.first }.thenByDescending { it.second })
            .map { it.third }
        return pinned + ranked.take((limit - pinned.size).coerceAtLeast(0))
    }

    @Synchronized fun pin(site: Site) {
        if (pins.any { it.host == site.host }) return
        removed.remove(site.host)
        pins.add(Pin(site.host, site.url, site.title))
        save()
    }

    @Synchronized fun unpin(host: String) { if (pins.removeAll { it.host == host }) save() }

    /** Moves a pinned site one or more places; negative is earlier. */
    @Synchronized fun move(host: String, by: Int) {
        val from = pins.indexOfFirst { it.host == host }
        if (from < 0) return
        val item = pins.removeAt(from)
        pins.add((from + by).coerceIn(0, pins.size), item)
        save()
    }

    @Synchronized fun remove(host: String) {
        pins.removeAll { it.host == host }
        removed.add(host)
        save()
    }

    /** Clearing history also forgets removals, so a site can return once visited again. */
    @Synchronized fun historyCleared() { removed.clear(); save() }

    private fun save() = AtomicFiles.writeText(file, Json.write(mapOf(
        "pins" to pins.map { mapOf("host" to it.host, "url" to it.url, "title" to it.title) },
        "removed" to removed.toList())))
}
