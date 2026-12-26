package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.Adblock.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdblockTest {
    private val engine = Adblock.of(sequenceOf(
        "! comment", "||ads.example^", "/banner/*/img^", "|https://track.test/p?", "swf|",
        "||cdn.test^\$third-party,script", "@@||ads.example/allowed^", "||pop.test^\$popup",
        "||only.test^\$domain=a.com|~b.a.com", "||strange.test^\$csp=x", "@@||friendly.test^\$document",
        "##.ad-box", "site.com##.side-ad", "site.com#@#.ad-box", "~quiet.com##.promo"))

    private fun blocked(url: String, page: String = "https://news.com/", type: Type = Type.SCRIPT) =
        engine.blocks(url, page, type)

    @Test fun hostAnchorsAndSeparators() {
        assertTrue(blocked("https://ads.example/x.js"))
        assertTrue(blocked("https://sub.ads.example:8080/x.js"))
        assertFalse(blocked("https://ads.example.org/x.js"))
        assertFalse(blocked("https://notads.example/x.js"))
        assertTrue(blocked("https://h.com/banner/12/img?x=1", type = Type.IMAGE))
        assertFalse(blocked("https://h.com/banner/12/imgx", type = Type.IMAGE))
        assertTrue(blocked("https://track.test/p?id=1"))
        assertTrue(blocked("https://h.com/movie.swf", type = Type.OTHER))
    }

    @Test fun exceptionsAndOptions() {
        assertFalse(blocked("https://ads.example/allowed/x.js"))
        assertTrue(blocked("https://cdn.test/a.js"))
        assertFalse(blocked("https://cdn.test/a.js", page = "https://www.cdn.test/"))
        assertFalse(blocked("https://cdn.test/a.png", type = Type.IMAGE))
        assertTrue(blocked("https://pop.test/", type = Type.POPUP))
        assertFalse(blocked("https://pop.test/x.js"))
        assertTrue(blocked("https://only.test/x", page = "https://a.com/"))
        assertFalse(blocked("https://only.test/x", page = "https://b.a.com/"))
        assertFalse(blocked("https://only.test/x", page = "https://z.com/"))
        assertFalse(blocked("https://strange.test/x"))
        assertFalse(blocked("https://ads.example/x.js", page = "https://friendly.test/page"))
    }

    @Test fun signInAndPlainNavigationAreNeverBlocked() {
        val all = Adblock.of(sequenceOf("||google.com^", "||gstatic.com^"))
        assertFalse(all.blocks("https://accounts.google.com/x.js", "https://news.com/", Type.SCRIPT))
        assertFalse(all.blocks("https://x.google.com/y.js", "https://accounts.google.com/signin", Type.SCRIPT))
        assertFalse(all.blocks("https://www.google.com/", "https://news.com/", Type.DOCUMENT))
    }

    @Test fun hidingRespectsSites() {
        assertTrue(".ad-box{" in engine.css("news.com"))
        assertFalse(".side-ad" in engine.css("news.com"))
        assertTrue(".side-ad{" in engine.css("www.site.com"))
        assertFalse(".ad-box" in engine.css("site.com"))
        assertFalse(".promo" in engine.css("quiet.com"))
        assertEquals("", engine.css("accounts.google.com"))
    }
}
