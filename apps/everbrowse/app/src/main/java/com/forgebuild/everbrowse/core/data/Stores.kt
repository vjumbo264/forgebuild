package com.forgebuild.everbrowse.core.data

import com.forgebuild.everbrowse.core.*
import java.io.File

data class Bookmark(val url: String, val title: String, val added: Long)
data class Visit(val url: String, val title: String, val time: Long)
data class SavedTab(
    val url: String,
    val title: String,
    val desktop: Boolean = false,
    val home: Boolean = false,
    /** Base64 WebView back/forward state; optional, the URL is the fallback. */
    val state: String? = null,
    /** Stable identity, so a tab can remember which tab opened it. */
    val uid: String = "",
    val opener: String? = null,
    /** Redirect pages that Back must skip. */
    val bounced: List<String> = emptyList(),
)
data class Workspace(val tabs: List<SavedTab>, val active: Int)
data class BrowserProfile(
    /** Also the WebView profile name. */
    val id: String,
    val accountId: String,
    val email: String,
    val name: String,
    val avatar: String,
    val needsLogin: Boolean = false,
    /** When the profile was last entered; 0 if never recorded. */
    val lastUsed: Long = 0,
)

private fun readObject(file: File): Map<String, Any?>? =
    runCatching { if (file.isFile) Json.obj(file.readText()) else null }.getOrNull()

/** Bookmarks, shared by every profile and guest. */
class Bookmarks(private val file: File) {
    private val items = ArrayList<Bookmark>().apply {
        readObject(file)?.objects("items")?.forEach { add(Bookmark(it.str("url"), it.str("title"), it.long("added"))) }
    }

    @Synchronized fun all(): List<Bookmark> = items.toList()
    @Synchronized fun contains(url: String) = items.any { it.url == url }

    @Synchronized fun toggle(url: String, title: String, now: Long = System.currentTimeMillis()): Boolean {
        val removed = items.removeAll { it.url == url }
        if (!removed) items.add(0, Bookmark(url, title.ifBlank { url }, now))
        save()
        return !removed
    }

    @Synchronized fun remove(url: String) { if (items.removeAll { it.url == url }) save() }

    private fun save() = AtomicFiles.writeText(
        file, Json.write(mapOf("items" to items.map { mapOf("url" to it.url, "title" to it.title, "added" to it.added) })),
    )
}

/** Browsing history, shared by every profile and guest. Newest first. */
class History(private val file: File, private val limit: Int = 5000) {
    private val items = ArrayList<Visit>().apply {
        readObject(file)?.objects("items")?.forEach { add(Visit(it.str("url"), it.str("title"), it.long("time"))) }
    }
    private var dirty = false

    @Synchronized fun all(): List<Visit> = items.toList()

    @Synchronized fun record(url: String, title: String, now: Long = System.currentTimeMillis()) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        if (items.firstOrNull()?.url == url) items.removeAt(0)
        items.add(0, Visit(url, title.ifBlank { url }, now))
        while (items.size > limit) items.removeAt(items.lastIndex)
        dirty = true
    }

    @Synchronized fun remove(visit: Visit) { if (items.remove(visit)) { dirty = true; flush() } }
    @Synchronized fun clear() { items.clear(); dirty = true; flush() }

    @Synchronized fun flush() {
        if (!dirty) return
        AtomicFiles.writeText(
            file, Json.write(mapOf("items" to items.map { mapOf("url" to it.url, "title" to it.title, "time" to it.time) })),
        )
        dirty = false
    }
}

/** Open tabs, one file per workspace ("guest" or a profile id). */
class TabStore(private val dir: File) {
    private fun file(workspace: String): File {
        require(workspace.matches(Regex("[A-Za-z0-9_-]+")))
        return File(dir, "$workspace.json")
    }

    fun save(workspace: String, value: Workspace) = AtomicFiles.writeText(
        file(workspace),
        Json.write(
            mapOf(
                "active" to value.active,
                "tabs" to value.tabs.map {
                    mapOf("url" to it.url, "title" to it.title, "desktop" to it.desktop, "home" to it.home, "state" to it.state,
                        "uid" to it.uid, "opener" to it.opener, "bounced" to it.bounced)
                },
            ),
        ),
    )

    fun load(workspace: String): Workspace {
        val m = readObject(file(workspace)) ?: return Workspace(emptyList(), 0)
        val tabs = m.objects("tabs").map {
            SavedTab(it.str("url"), it.str("title"), it.bool("desktop"), it.bool("home"), it.strOrNull("state"),
                it.str("uid"), it.strOrNull("opener"), (it["bounced"] as? List<*>)?.filterIsInstance<String>().orEmpty())
        }
        return Workspace(tabs, m.long("active").toInt().coerceIn(0, maxOf(0, tabs.size - 1)))
    }

    fun delete(workspace: String) { file(workspace).delete() }
}

/** Saved profiles. A profile exists only once its Google login has succeeded. */
class ProfileRegistry(private val file: File) {
    private val profiles = ArrayList<BrowserProfile>()
    private val doomed = LinkedHashSet<String>()
    var active: String? = null
        private set

    init {
        readObject(file)?.let { m ->
            m.objects("profiles").forEach {
                profiles.add(
                    BrowserProfile(
                        it.str("id"), it.str("accountId"), it.str("email"), it.str("name"), it.str("avatar"),
                        it.bool("needsLogin"), (it["lastUsed"] as? Number)?.toLong() ?: 0,
                    ),
                )
            }
            (m["doomed"] as? List<*>)?.filterIsInstance<String>()?.let { doomed.addAll(it) }
            active = m.strOrNull("active")?.takeIf { id -> profiles.any { it.id == id } }
        }
    }

    @Synchronized fun all(): List<BrowserProfile> = profiles.toList()
    @Synchronized fun get(id: String?): BrowserProfile? = profiles.firstOrNull { it.id == id }

    /** The profile that already holds this Google account, if any. */
    @Synchronized fun holding(account: GoogleAccount): BrowserProfile? = profiles.firstOrNull { account.matches(it) }

    /** Saves a new profile; refuses an account that already has one. */
    @Synchronized fun add(id: String, account: GoogleAccount): BrowserProfile? {
        if (holding(account) != null) return null
        val p = BrowserProfile(id, account.id, account.email, account.name, account.avatar)
        profiles.add(p)
        doomed.remove(id)
        save()
        return p
    }

    @Synchronized fun update(profile: BrowserProfile) {
        val i = profiles.indexOfFirst { it.id == profile.id }
        if (i >= 0 && profiles[i] != profile) { profiles[i] = profile; save() }
    }

    /** Most recently used first; never-used profiles last. */
    @Synchronized fun recent(): List<BrowserProfile> = profiles.sortedByDescending { it.lastUsed }

    @Synchronized fun activate(id: String?, now: Long = System.currentTimeMillis()) {
        // Stamp both the profile being left and the one being entered.
        for (i in profiles.indices) if (profiles[i].id == id || profiles[i].id == active) profiles[i] = profiles[i].copy(lastUsed = now)
        active = id?.takeIf { wanted -> profiles.any { it.id == wanted } }
        save()
    }

    /** Forgets a profile and queues its WebView data for deletion. */
    @Synchronized fun remove(id: String) {
        profiles.removeAll { it.id == id }
        if (active == id) active = null
        doomed.add(id)
        save()
    }

    /** Records a WebView profile that must be deleted unless it is added later. */
    @Synchronized fun doom(id: String) { doomed.add(id); save() }
    @Synchronized fun doomed(): List<String> = doomed.toList()
    @Synchronized fun deleted(id: String) { if (doomed.remove(id)) save() }

    private fun save() = AtomicFiles.writeText(
        file,
        Json.write(
            mapOf(
                "active" to active,
                "doomed" to doomed.toList(),
                "profiles" to profiles.map {
                    mapOf(
                        "id" to it.id, "accountId" to it.accountId, "email" to it.email, "name" to it.name,
                        "avatar" to it.avatar, "needsLogin" to it.needsLogin, "lastUsed" to it.lastUsed,
                    )
                },
            ),
        ),
    )
}
