package com.forgebuild.everbrowse.core

import java.io.File

/** What a site may do, remembered per origin and shared by every profile and guest. */
class SitePerms(private val file: File) {
    enum class Kind { NOTIFICATIONS, CAMERA, MICROPHONE, LOCATION }

    private val values = LinkedHashMap<String, Boolean>()

    init {
        runCatching { if (file.isFile) Json.obj(file.readText()).forEach { (k, v) -> if (v is Boolean) values[k] = v } }
    }

    private fun key(origin: String, kind: Kind) = "${kind.name} ${origin.trimEnd('/').lowercase()}"

    /** null means the site has not been answered yet. */
    @Synchronized fun get(origin: String, kind: Kind): Boolean? = values[key(origin, kind)]

    @Synchronized fun set(origin: String, kind: Kind, allow: Boolean) { values[key(origin, kind)] = allow; save() }

    @Synchronized fun revoke(origin: String, kind: Kind) { if (values.remove(key(origin, kind)) != null) save() }

    @Synchronized fun all(): List<Triple<Kind, String, Boolean>> = values.entries.map {
        Triple(Kind.valueOf(it.key.substringBefore(' ')), it.key.substringAfter(' '), it.value)
    }.sortedWith(compareBy({ it.second }, { it.first }))

    private fun save() = AtomicFiles.writeText(file, Json.write(values))

    companion object {
        /** Only secure pages may ask. [debug] also admits the CI emulator's host machine. */
        fun secure(origin: String, debug: Boolean = false) =
            origin.startsWith("https://") || origin.startsWith("http://localhost") ||
                (debug && origin.startsWith("http://10.0.2.2"))
    }
}
