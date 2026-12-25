package com.forgebuild.everbrowse.app

import com.forgebuild.everbrowse.core.data.GoogleAccount
import java.net.HttpURLConnection
import java.net.URL

/** Asks Google which accounts a profile's cookie jar holds. Call off the main thread. */
object GoogleSession {
    private const val URL_LIST = "https://accounts.google.com/ListAccounts?gpsia=1&source=ChromiumBrowser&json=standard"

    /** Null when the question could not be answered (offline, changed reply). */
    fun accounts(profile: String, userAgent: String): List<GoogleAccount>? = runCatching {
        val jar = WebProfiles.cookies(profile) ?: return null
        val cookie = jar.getCookie("https://accounts.google.com")
        if (!GoogleAccount.hasSessionCookie(cookie)) return emptyList()
        val c = URL(URL_LIST).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.instanceFollowRedirects = false
            c.connectTimeout = 15000
            c.readTimeout = 15000
            c.doOutput = true
            c.setRequestProperty("Cookie", cookie)
            c.setRequestProperty("Origin", "https://www.google.com")
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(' '.code) }
            if (c.responseCode != 200) return null
            GoogleAccount.parseListAccounts(c.inputStream.bufferedReader().readText())
        } finally {
            c.disconnect()
        }
    }.getOrNull()
}
