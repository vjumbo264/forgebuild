package com.forgebuild.everbrowse.core

import java.io.File

enum class ThemeChoice { SYSTEM, LIGHT, DARK }

/** App settings, shared by every profile and guest. Lives under files/browser, so backups carry it. */
class Settings(private val file: File) {
    private val values = LinkedHashMap<String, Any?>().apply {
        runCatching { if (file.isFile) putAll(Json.obj(file.readText())) }
    }

    var theme: ThemeChoice
        @Synchronized get() = ThemeChoice.entries.firstOrNull { it.name == values.str("theme") } ?: ThemeChoice.SYSTEM
        @Synchronized set(v) { values["theme"] = v.name; save() }

    var onlineSuggestions: Boolean
        @Synchronized get() = values.bool("onlineSuggestions", true)
        @Synchronized set(v) { values["onlineSuggestions"] = v; save() }

    /** Force a dark style on websites that have none. */
    var darkenUnsupported: Boolean
        @Synchronized get() = values.bool("darkenUnsupported", true)
        @Synchronized set(v) { values["darkenUnsupported"] = v; save() }

    var downloadFolder: String
        @Synchronized get() = values.str("downloadFolder").ifEmpty { "EverBrowse" }
        @Synchronized set(v) { values["downloadFolder"] = v; save() }

    var downloadPrompt: Boolean
        @Synchronized get() = values.bool("downloadPrompt", true)
        @Synchronized set(v) { values["downloadPrompt"] = v; save() }

    var adblock: Boolean
        @Synchronized get() = values.bool("adblock", true)
        @Synchronized set(v) { values["adblock"] = v; save() }

    /** Whether websites may autoplay audio/video without a tap. */
    var autoplay: Boolean
        @Synchronized get() = values.bool("autoplay", true)
        @Synchronized set(v) { values["autoplay"] = v; save() }

    /** Website scale in percent. */
    var scale: Int
        @Synchronized get() = Viewport.clamp((values["scale"] as? Number)?.toInt() ?: 100)
        @Synchronized set(v) { values["scale"] = Viewport.clamp(v); save() }

    @Synchronized fun adblockOn(host: String) = adblock && host !in set("noAdblock")
    @Synchronized fun setAdblockOn(host: String, on: Boolean) = member("noAdblock", host, !on)

    private fun set(key: String) = (values[key] as? List<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
    private fun member(key: String, host: String, present: Boolean) {
        if (host.isBlank()) return
        values[key] = (if (present) set(key) + host else set(key) - host).sorted()
        save()
    }

    @Synchronized fun darkenAllowed(host: String) = darkenUnsupported && host !in noDarken()
    @Synchronized fun setDarkenAllowed(host: String, allowed: Boolean) {
        if (host.isBlank()) return
        val set = noDarken().toMutableSet()
        if (allowed) set.remove(host) else set.add(host)
        values["noDarken"] = set.sorted()
        save()
    }
    private fun noDarken() = (values["noDarken"] as? List<*>)?.filterIsInstance<String>()?.toSet().orEmpty()

    private fun save() = AtomicFiles.writeText(file, Json.write(values))
}
