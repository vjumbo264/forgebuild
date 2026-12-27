package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.data.Visit
import java.io.File
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowsingTest {
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L
    private fun temp() = File.createTempFile("ebtest", ".json").apply { delete() }
    private fun visit(url: String, ago: Int = 0) = Visit(url, url, now - ago * day)

    @Test fun sitesRankPinAndRemove() {
        val file = temp()
        val history = listOf(visit("https://a.com/x"), visit("https://b.com/1"), visit("https://b.com/2", 1),
            visit("https://old.com/", 200), visit("https://old.com/q", 200))
        val sites = Sites(file)
        assertEquals(listOf("b.com", "a.com", "old.com"), sites.top(history, now).map { it.host })
        assertEquals("https://b.com/", sites.top(history, now)[0].url)
        sites.pin(sites.top(history, now).last())
        sites.pin(Site("z.com", "https://z.com/", "Z", false))
        sites.move("z.com", -1)
        sites.remove("b.com")
        assertEquals(listOf("z.com", "old.com", "a.com"), Sites(file).top(history, now).map { it.host })
        assertEquals(listOf("z.com", "old.com"), Sites(file).top(emptyList(), now, 1).map { it.host })
        sites.unpin("z.com")
        sites.historyCleared()
        assertEquals(listOf("old.com", "b.com", "a.com"), Sites(file).top(history, now).map { it.host })
    }

    @Test fun permissionsPersistAndRevoke() {
        val file = temp()
        SitePerms(file).set("https://A.com/", SitePerms.Kind.NOTIFICATIONS, true)
        val again = SitePerms(file)
        assertEquals(true, again.get("https://a.com", SitePerms.Kind.NOTIFICATIONS))
        assertNull(again.get("https://a.com", SitePerms.Kind.CAMERA))
        again.revoke("https://a.com", SitePerms.Kind.NOTIFICATIONS)
        assertTrue(SitePerms(file).all().isEmpty())
        assertTrue(SitePerms.secure("https://a.com"))
        assertFalse(SitePerms.secure("http://a.com"))
        assertFalse(SitePerms.secure("http://10.0.2.2:8000"))
    }

    @Test fun scaleChangesLayoutWidth() {
        assertNull(Viewport.script(400, 100, false))
        assertEquals(800, Viewport.width(400, 50, false))
        assertEquals(200, Viewport.width(400, 200, false))
        assertEquals(800, Viewport.width(400, 10, false))
        assertEquals(1280, Viewport.width(400, 100, true))
        assertTrue("width=800, initial-scale=0.5" in Viewport.script(400, 50, false)!!)
    }

    @Test fun lastUsedLabels() {
        val utc = TimeZone.getTimeZone("UTC")
        val noon = 20_000 * day + day / 2
        assertEquals("Not used yet", LastUsed.label(0, noon, utc))
        val now = 200 * day + day / 2 // 20 July 1970, 12:00 UTC
        assertEquals("Used just now", LastUsed.label(now - 20_000, now, utc))
        assertEquals("Used 3 min ago", LastUsed.label(now - 3 * 60_000, now, utc))
        assertEquals("Used at 9:12 AM", LastUsed.label(now - 168 * 60_000, now, utc))
        assertEquals("Used yesterday, 12:00 PM", LastUsed.label(now - day, now, utc))
        assertEquals("Used 3 days ago", LastUsed.label(now - 3 * day, now, utc))
        assertEquals("Used 21 April", LastUsed.label(now - 90 * day, now, utc))
        assertEquals("Used 20 July 1970", LastUsed.label(now, now + 365 * day, utc))
    }

    @Test fun offlineSuggestionsAreEmpty() {
        assertTrue(Suggest.online("password: x").isEmpty())
        assertTrue(Suggest.online("https://a.com").isEmpty())
        assertTrue(Suggest.parse("<html>no network</html>").isEmpty())
    }

    @Test fun profilesSortByLastUseAndSettingsPersist() {
        val file = temp()
        val registry = com.forgebuild.everbrowse.core.data.ProfileRegistry(file)
        fun account(n: Int) = com.forgebuild.everbrowse.core.data.GoogleAccount("id$n", "u$n@x.com", "U$n", "")
        (1..3).forEach { registry.add("p$it", account(it)) }
        registry.activate("p2", now - 5 * day)
        registry.activate(null, now - 4 * day)
        registry.activate("p1", now)
        val again = com.forgebuild.everbrowse.core.data.ProfileRegistry(file)
        assertEquals(listOf("p1", "p2", "p3"), again.recent().map { it.id })
        assertEquals(now - 4 * day, again.get("p2")!!.lastUsed)
        assertEquals(0L, again.get("p3")!!.lastUsed)
        val settingsFile = temp()
        Settings(settingsFile).apply { scale = 75; adblock = true; setAdblockOn("a.com", false) }
        val settings = Settings(settingsFile)
        assertEquals(75, settings.scale)
        assertFalse(settings.adblockOn("a.com"))
        assertTrue(settings.adblockOn("b.com"))
    }
}
