package com.forgebuild.everbrowse.core

/**
 * Tracks usable networks without confusing slow validation for being offline.
 *
 * Android often leaves NET_CAPABILITY_VALIDATED false (or lags it) on slow,
 * high-latency connections, and briefly drops activeNetwork during handovers.
 * Any non-suspended network with NET_CAPABILITY_INTERNET counts as usable, and
 * losing the last usable network waits [dropGraceMs] before reporting offline.
 */
class NetworkPolicy(private val dropGraceMs: Long = DEFAULT_DROP_GRACE_MS) {
    enum class State { ONLINE, SLOW, OFFLINE }

    private data class Entry(val usable: Boolean, val validated: Boolean)

    private val networks = LinkedHashMap<String, Entry>()
    private var everUsable = false
    private var lastUsableAt = 0L
    private var lastEmitted: Boolean? = null

    @Synchronized
    fun update(key: String, usable: Boolean, validated: Boolean, nowMs: Long): Boolean? {
        if (usable) {
            networks[key] = Entry(true, validated)
            everUsable = true
            lastUsableAt = nowMs
        } else {
            val had = networks.remove(key) != null
            if (had && networks.isEmpty()) {
                lastUsableAt = nowMs
            }
        }
        return emitIfChanged(nowMs)
    }

    @Synchronized
    fun remove(key: String, nowMs: Long): Boolean? {
        val had = networks.remove(key) != null
        if (had && networks.isEmpty()) {
            lastUsableAt = nowMs
        }
        return emitIfChanged(nowMs)
    }

    @Synchronized
    fun hasUsable(): Boolean = networks.isNotEmpty()

    @Synchronized
    fun hasValidated(): Boolean = networks.values.any { it.validated }

    @Synchronized
    fun isOnline(nowMs: Long): Boolean {
        if (networks.isNotEmpty()) return true
        if (!everUsable) return false
        return (nowMs - lastUsableAt) < dropGraceMs
    }

    @Synchronized
    fun state(nowMs: Long): State = when {
        hasValidated() -> State.ONLINE
        isOnline(nowMs) -> State.SLOW
        else -> State.OFFLINE
    }

    /** Remaining milliseconds until a dropped network flips offline, or null if not waiting. */
    @Synchronized
    fun nextCheckDelayMs(nowMs: Long): Long? {
        if (networks.isNotEmpty() || !everUsable) return null
        val remaining = dropGraceMs - (nowMs - lastUsableAt)
        return remaining.takeIf { it > 0L }
    }

    /** Re-evaluates after the handover grace window passes. Returns the new value only on change. */
    @Synchronized
    fun poll(nowMs: Long): Boolean? = emitIfChanged(nowMs)

    private fun emitIfChanged(nowMs: Long): Boolean? {
        val now = isOnline(nowMs)
        if (lastEmitted == now) return null
        lastEmitted = now
        return now
    }

    companion object {
        const val DEFAULT_DROP_GRACE_MS = 3_000L
    }
}
