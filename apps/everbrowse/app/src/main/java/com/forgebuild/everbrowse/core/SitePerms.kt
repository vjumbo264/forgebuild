package com.forgebuild.everbrowse.core

import java.io.File

/**
 * What a site may do, remembered per origin and shared by every signed-in profile.
 * Guest tabs use an in-memory session map so guest mode remembers nothing on disk.
 */
class SitePerms(private val file: File) {
    enum class Kind {
        NOTIFICATIONS,
        CAMERA,
        MICROPHONE,
        LOCATION,
        CLIPBOARD_READ,
        MIDI,
        PROTECTED_MEDIA,
    }

    private val values = LinkedHashMap<String, Boolean>()
    private val guestValues = HashMap<String, Boolean>()

    init {
        runCatching {
            if (file.isFile) Json.obj(file.readText()).forEach { (k, v) -> if (v is Boolean) values[k] = v }
        }
    }

    private fun key(origin: String, kind: Kind) = "${kind.name} ${origin.trimEnd('/').lowercase()}"

    /** null means the site has not been answered yet. */
    @Synchronized fun get(origin: String, kind: Kind, guest: Boolean = false): Boolean? =
        if (guest) guestValues[key(origin, kind)] else values[key(origin, kind)]

    @Synchronized fun set(origin: String, kind: Kind, allow: Boolean, guest: Boolean = false) {
        if (guest) {
            guestValues[key(origin, kind)] = allow
            return
        }
        values[key(origin, kind)] = allow
        save()
    }

    @Synchronized fun clearGuest() {
        guestValues.clear()
    }

    @Synchronized fun revoke(origin: String, kind: Kind) {
        if (values.remove(key(origin, kind)) != null) save()
    }

    @Synchronized fun all(): List<Triple<Kind, String, Boolean>> = values.entries.mapNotNull { entry ->
        val kindName = entry.key.substringBefore(' ')
        val kind = Kind.entries.firstOrNull { it.name == kindName } ?: return@mapNotNull null
        Triple(kind, entry.key.substringAfter(' '), entry.value)
    }.sortedWith(compareBy({ it.second }, { it.first }))

    private fun save() = AtomicFiles.writeText(file, Json.write(values))

    companion object {
        /** Only secure pages may ask. [debug] also admits the CI emulator's host machine. */
        fun secure(origin: String, debug: Boolean = false) =
            origin.startsWith("https://") || origin.startsWith("http://localhost") ||
                origin.startsWith("http://127.0.0.1") ||
                (debug && origin.startsWith("http://10.0.2.2"))
    }
}
