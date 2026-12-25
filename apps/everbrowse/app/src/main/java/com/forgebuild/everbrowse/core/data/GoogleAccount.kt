package com.forgebuild.everbrowse.core.data

import com.forgebuild.everbrowse.core.Json

data class GoogleAccount(val id: String, val email: String, val name: String, val avatar: String, val signedIn: Boolean = true) {
    fun matches(profile: BrowserProfile): Boolean =
        (id.isNotBlank() && id == profile.accountId) || email.equals(profile.email, ignoreCase = true)

    companion object {
        /**
         * Parses the accounts.google.com/ListAccounts reply (the call Chromium uses to learn which
         * accounts a cookie jar holds). Null means the reply was not understood, which is different
         * from an empty list (nobody signed in).
         */
        fun parseListAccounts(body: String): List<GoogleAccount>? {
            val start = body.indexOf('[')
            val end = body.lastIndexOf(']')
            if (start < 0 || end <= start) return null
            val root = runCatching { Json.parse(body.substring(start, end + 1)) }.getOrNull() as? List<*> ?: return null
            if (root.getOrNull(0) != "gaia.l.a.r") return null
            val rows = root.getOrNull(1) as? List<*> ?: return emptyList()
            return rows.mapNotNull { row ->
                val r = row as? List<*> ?: return@mapNotNull null
                val email = r.getOrNull(3) as? String ?: return@mapNotNull null
                if (!email.contains('@')) return@mapNotNull null
                val valid = (r.getOrNull(9) as? Number)?.toInt() != 0
                val signedOut = (r.getOrNull(14) as? Number)?.toInt() == 1
                GoogleAccount(
                    id = r.getOrNull(10) as? String ?: "",
                    email = email,
                    name = r.getOrNull(2) as? String ?: email,
                    avatar = r.getOrNull(4) as? String ?: "",
                    signedIn = valid && !signedOut,
                )
            }
        }

        /** True when a Cookie header carries a Google account session. */
        fun hasSessionCookie(cookieHeader: String?): Boolean {
            val names = cookieHeader.orEmpty().split(';').map { it.substringBefore('=').trim() }
            return "SID" in names || "__Secure-1PSID" in names
        }

        /** Pages that add a second account to a signed-in browser. */
        fun isAddSessionUrl(url: String): Boolean {
            val u = runCatching { java.net.URI(url) }.getOrNull() ?: return url.startsWith("https://accounts.google.com/AddSession")
            if (u.host != "accounts.google.com") return false
            val path = u.path.orEmpty()
            return path.endsWith("/AddSession") || path.contains("/signin/v2/addsession") ||
                u.rawQuery.orEmpty().contains("flowEntry=AddSession")
        }
    }
}

/** What to do after reading a profile's accounts. */
sealed class SessionCheck {
    data class Fine(val account: GoogleAccount) : SessionCheck()
    /** The bound account is not signed in: keep the profile and tabs, ask for a new sign-in. */
    object Expired : SessionCheck()
    /** Another account is signed in alongside, or instead of, the bound one. */
    data class Intruder(val others: List<GoogleAccount>) : SessionCheck()

    companion object {
        fun of(profile: BrowserProfile, accounts: List<GoogleAccount>): SessionCheck {
            val live = accounts.filter { it.signedIn }
            val others = live.filterNot { it.matches(profile) }
            if (others.isNotEmpty()) return Intruder(others)
            return live.firstOrNull()?.let { Fine(it) } ?: Expired
        }
    }
}
