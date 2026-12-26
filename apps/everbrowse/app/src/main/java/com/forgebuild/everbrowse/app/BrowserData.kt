package com.forgebuild.everbrowse.app

import android.content.Context
import com.forgebuild.everbrowse.core.data.Bookmarks
import com.forgebuild.everbrowse.core.data.History
import com.forgebuild.everbrowse.core.data.ProfileRegistry
import com.forgebuild.everbrowse.core.data.TabStore
import java.io.File

/** Everything under files/browser is part of the backup. */
class BrowserData(context: Context) {
    private val dir = File(context.filesDir, "browser")
    val settings = com.forgebuild.everbrowse.core.Settings(File(dir, "settings.json"))
    val bookmarks = Bookmarks(File(dir, "bookmarks.json"))
    val sites = com.forgebuild.everbrowse.core.Sites(File(dir, "sites.json"))
    val permissions = com.forgebuild.everbrowse.core.SitePerms(File(dir, "permissions.json"))
    val history = History(File(dir, "history.json"))
    val tabs = TabStore(File(dir, "tabs"))
    val profiles = ProfileRegistry(File(dir, "profiles.json"))
}
