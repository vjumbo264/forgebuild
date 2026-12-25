package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.data.SavedTab
import com.forgebuild.everbrowse.core.data.TabStore
import com.forgebuild.everbrowse.core.data.Workspace
import com.forgebuild.everbrowse.core.nav.Back
import com.forgebuild.everbrowse.core.nav.BackPolicy
import com.forgebuild.everbrowse.core.nav.RedirectTracker
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationTest {
    private fun redirect(gesture: Boolean = false, server: Boolean = false, after: Long = 100): Set<String> =
        RedirectTracker().apply {
            started(); finished(1000)
            navigating("https://a/hop", "https://b/", gesture, server, 1000 + after)
        }.bounced

    @Test fun onlyUntappedQuickNavigationsCountAsRedirects() {
        assertEquals(setOf("https://a/hop"), redirect())
        assertEquals(emptySet<String>(), redirect(gesture = true))
        assertEquals(emptySet<String>(), redirect(server = true))
        assertEquals(emptySet<String>(), redirect(after = 60_000))
    }

    @Test fun choosingAnAddressMakesItAStopAgain() {
        val t = RedirectTracker().apply { started(); navigating("u", "v", false, false, 0) }
        t.chosen("u")
        assertEquals(emptySet<String>(), t.bounced)
    }

    @Test fun backSkipsRedirectPagesAndBlankEntries() {
        val h = listOf("about:blank", "a", "hop", "b")
        assertEquals(Back.Go(-2), BackPolicy.decide(h, 3, setOf("hop"), false))
        assertEquals(Back.Go(-1), BackPolicy.decide(h, 3, emptySet(), false))
    }

    @Test fun nothingEarlierGoesToOpenerElseHome() {
        assertEquals(Back.CloseToOpener, BackPolicy.decide(listOf("about:blank", "b"), 1, emptySet(), true))
        assertEquals(Back.Home, BackPolicy.decide(listOf("hop", "b"), 1, setOf("hop"), false))
        assertEquals(Back.Home, BackPolicy.decide(emptyList(), -1, emptySet(), false))
    }

    @Test fun openerAndRedirectsSurviveRestore() {
        val dir = Files.createTempDirectory("tabs").toFile()
        val tab = SavedTab("u", "t", uid = "2", opener = "1", bounced = listOf("hop"))
        TabStore(dir).save("guest", Workspace(listOf(tab), 0))
        assertEquals(tab, TabStore(dir).load("guest").tabs.single())
    }

    @Test fun settingsPersist() {
        val file = File(Files.createTempDirectory("s").toFile(), "settings.json")
        Settings(file).apply { theme = ThemeChoice.DARK; setDarkenAllowed("x.test", false) }
        val again = Settings(file)
        assertEquals(ThemeChoice.DARK, again.theme)
        assertEquals(false, again.darkenAllowed("x.test"))
        assertEquals(true, again.darkenAllowed("y.test"))
    }
}
