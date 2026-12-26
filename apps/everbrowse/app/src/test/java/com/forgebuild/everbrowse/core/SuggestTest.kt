package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.data.Bookmark
import com.forgebuild.everbrowse.core.data.Visit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestTest {
    private val day = 86_400_000L
    private val now = 100 * day

    @Test fun frequentAndRecentComeFirst() {
        val history = listOf(
            Visit("https://news.test/", "News", now),
            Visit("https://often.test/news", "Often", now - day),
            Visit("https://often.test/news", "Often", now - 2 * day),
            Visit("https://old.test/news", "Old", now - 90 * day))
        assertEquals(listOf("https://often.test/news", "https://news.test/", "https://old.test/news"),
            Suggest.local("news", history, emptyList(), now).map { it.url })
    }

    @Test fun bookmarksAndTitlesMatch() {
        val found = Suggest.local("kotlin docs", emptyList(), listOf(Bookmark("https://k.test/", "Kotlin Docs", 0)), now)
        assertTrue(found.single().bookmarked)
        assertTrue(Suggest.local("", emptyList(), emptyList(), now).isEmpty())
    }

    @Test fun addressesAndLoginsStayOnThePhone() {
        listOf("https://a.test", "example.com", "me@mail.test", "password: x", "10.0.0.1:80", "a/b").forEach {
            assertFalse(it, Suggest.sendable(it))
        }
        assertTrue(Suggest.sendable("weather in lagos"))
        assertTrue(Suggest.sendable("kotl"))
    }

    @Test fun repliesAreParsed() {
        assertEquals(listOf("cat", "cats"), Suggest.parse("""["ca",["cat","cats"],[]]"""))
        assertTrue(Suggest.parse("<html>offline</html>").isEmpty())
    }
}
