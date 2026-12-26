package com.forgebuild.everbrowse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import com.forgebuild.everbrowse.app.Ads
import com.forgebuild.everbrowse.app.NetworkState
import com.forgebuild.everbrowse.app.Favicons
import com.forgebuild.everbrowse.app.PageFeatures
import com.forgebuild.everbrowse.app.originOf
import com.forgebuild.everbrowse.core.SitePerms
import com.forgebuild.everbrowse.core.Adblock
import com.forgebuild.everbrowse.core.hostOf
import com.forgebuild.everbrowse.core.download.Plan
import android.Manifest
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.forgebuild.everbrowse.app.BackupManager
import com.forgebuild.everbrowse.app.GoogleSession
import com.forgebuild.everbrowse.app.WebProfiles
import com.forgebuild.everbrowse.core.data.BrowserProfile
import com.forgebuild.everbrowse.core.data.GoogleAccount
import com.forgebuild.everbrowse.core.data.SessionCheck
import com.forgebuild.everbrowse.core.data.Workspace
import com.forgebuild.everbrowse.core.download.FileNames
import android.app.AlarmManager
import android.app.AlertDialog as AndroidAlertDialog
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.Toast
import android.app.UiModeManager
import android.content.res.Configuration
import com.forgebuild.everbrowse.core.ThemeChoice
import com.forgebuild.everbrowse.core.nav.Back
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.forgebuild.engine.permissions.EnginePermission
import com.forgebuild.engine.permissions.PermissionWiring
import com.forgebuild.engine.ui.components.EngineLinearWavyProgress
import com.forgebuild.engine.ui.icons.EngineIcons
import com.forgebuild.engine.ui.theme.ForgeBuildTheme
import com.forgebuild.engine.ui.theme.SpacingTokens
import kotlinx.coroutines.launch

/**
 * EverBrowse — ultra-persistent tabbed browser.
 *
 * Anti-refresh strategy:
 *  - configChanges in manifest -> Activity survives screen/keyboard/theme changes.
 *  - Tabs hold long-lived WebView instances with JS/DOM/databases enabled.
 *  - Full WebView state saved/restored across process death.
 *  - BrowserKeepAliveService (START_STICKY + PARTIAL_WAKE_LOCK + persistent notification).
 *  - Robust multi-window, Desktop Site mode, and full Google Colab / rich app compatibility.
 */
class MainActivity : ComponentActivity() {

    private companion object { const val GUEST = "guest" }

    // ---- browser state ----
    private val tabs = mutableStateListOf<BrowserTab>()
    private var activeTabIndex by mutableIntStateOf(0)
    private var addressText by mutableStateOf("")
    private var showOnboarding by mutableStateOf(false)
    private var hasPromptedPermissions by mutableStateOf(false)
    private var resumeCounter by mutableIntStateOf(0)
    private var showDownloadsSheet by mutableStateOf(false)
    private var cancelAsk by mutableStateOf<String?>(null)
    private var panel by mutableStateOf<Panel?>(null)
    private var showSettings by mutableStateOf(false)
    /** The address bar has focus; [draft] is what it shows then. */
    private var editing by mutableStateOf(false)
    private var draft by mutableStateOf(TextFieldValue(""))
    private var themeChoice by mutableStateOf(ThemeChoice.SYSTEM)
    private var promptFor by mutableStateOf<DownloadCoordinator.PendingDownload?>(null)
    /** A link captured while refreshing an old download whose name differs. */
    private var attachTo by mutableStateOf<Pair<DownloadRecord, DownloadCoordinator.PendingDownload>?>(null)
    private var startedName by mutableStateOf<String?>(null)
    private class Ask(val origin: String, val kind: SitePerms.Kind, val answer: (Boolean) -> Unit)
    private val asks = mutableStateListOf<Ask>()
    private val access = SiteAccess(this)
    private var captureUri: Uri? = null
    private val captureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = captureUri
        captureUri = null
        val cb = filePathCallback ?: return@registerForActivityResult
        filePathCallback = null
        val shot = result.data?.data ?: uri
        cb.onReceiveValue(if (result.resultCode == RESULT_OK && shot != null) arrayOf(shot) else null)
    }

    // ---- profiles ----
    private val data by lazy { (application as EverBrowseApp).data }
    /** Workspace on screen: a profile id, or null for guest. */
    private var workspace by mutableStateOf<String?>(null)
    /** Profile currently being signed in (new or expired). */
    private var loginId by mutableStateOf<String?>(null)
    private var beforeLogin: String? = null
    private var checking = false
    private var recheck: String? = null
    private var lastCheck = 0L
    private var dataVersion by mutableIntStateOf(0)
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            BackupManager.setFolder(this, uri)
            dataVersion++
        }
    }
    private var restoreFile by mutableStateOf<Uri?>(null)
    private val restorePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> restoreFile = uri }

    // File-upload callback held across system picker
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var contextMenuTarget by mutableStateOf<WebContextMenuTarget?>(null)
    private var pendingDownload: DownloadCoordinator.PendingDownload? = null

    // Storage and notification permissions launcher for downloads
    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val pending = pendingDownload
        if (pending != null) {
            executeDownload(pending)
        }
    }

    // All Files Access launcher for Android 11+ (API 30+)
    private val manageStorageLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        val pending = pendingDownload
        if (pending != null) {
            executeDownload(pending)
        }
    }

    // System file picker for web <input type=file>
    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val cb = filePathCallback ?: return@registerForActivityResult
        val uris: Array<Uri>? = if (result.resultCode == RESULT_OK) {
            result.data?.let { WebChromeClient.FileChooserParams.parseResult(result.resultCode, it) }
        } else null
        cb.onReceiveValue(uris)
        filePathCallback = null
    }

    /** Sets the app's night mode, which WebView reports to sites as prefers-color-scheme. */
    private fun applyTheme(choice: ThemeChoice) {
        if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(UiModeManager::class.java).setApplicationNightMode(
                when (choice) {
                    ThemeChoice.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                    ThemeChoice.LIGHT -> UiModeManager.MODE_NIGHT_NO
                    ThemeChoice.DARK -> UiModeManager.MODE_NIGHT_YES
                })
        } else if (nightFor(this) != choice) {
            recreate()
        }
    }

    /** The choice this context was built with (Android 11 and older). */
    private fun nightFor(context: Context) = appliedTheme

    private var appliedTheme = ThemeChoice.SYSTEM

    override fun attachBaseContext(base: Context) {
        var context = base
        if (Build.VERSION.SDK_INT < 31) {
            appliedTheme = com.forgebuild.everbrowse.core.Settings(java.io.File(base.filesDir, "browser/settings.json")).theme
            if (appliedTheme != ThemeChoice.SYSTEM) {
                val config = Configuration(base.resources.configuration)
                val night = if (appliedTheme == ThemeChoice.DARK) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                context = base.createConfigurationContext(config)
            }
        }
        super.attachBaseContext(context)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        // uiMode is handled here (no restart), so the theme's isLightTheme has to be re-applied.
        theme.applyStyle(R.style.Theme_ForgeBuild, true)
        super.onConfigurationChanged(newConfig)
    }

    private val networkListener: (Boolean) -> Unit = { online ->
        tabs.forEach { it.webView.setNetworkAvailable(online) }
        parked.values.forEach { (list, _) -> list.forEach { it.webView.setNetworkAvailable(online) } }
    }

    override fun onResume() {
        super.onResume()
        resumeCounter++
    }

    override fun onDestroy() {
        NetworkState.removeListener(networkListener)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Fades out as soon as the first frame is ready: startup never waits for the animation.
        installSplashScreen().setOnExitAnimationListener { splash ->
            splash.view.animate().alpha(0f).setDuration(150).withEndAction { splash.remove() }
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        themeChoice = data.settings.theme
        applyTheme(themeChoice)

        DownloadCoordinator.init(this)
        BrowserKeepAliveService.start(this)

        (application as EverBrowseApp).deleteDoomedProfiles()
        NetworkState.addListener(this, networkListener)
        Ads.start(this)
        PageFeatures.ask = { origin, kind, answer -> asks.firstOrNull() = Ask(origin, kind, answer) }
        openWorkspace(data.profiles.active.takeIf { WebProfiles.supported })
        openIntent(intent)

        // Auto-prompt keep-alive setup on startup if missing
        if (!hasPromptedPermissions && needsKeepAlivePermissions()) {
            showOnboarding = true
            hasPromptedPermissions = true
        }

        setContent {
            val dark = when (themeChoice) {
                ThemeChoice.SYSTEM -> isSystemInDarkTheme()
                ThemeChoice.LIGHT -> false
                ThemeChoice.DARK -> true
            }
            ForgeBuildTheme(darkTheme = dark) {
                val drawerState = rememberDrawerState(DrawerValue.Closed)
                val scope = rememberCoroutineScope()
                val currentTab = tabs.getOrNull(activeTabIndex)

                // Sync address bar text with current tab URL
                LaunchedEffect(activeTabIndex, currentTab?.currentUrl) {
                    if (currentTab != null) {
                        addressText = if (currentTab.isHomePage) "" else currentTab.currentUrl
                    }
                }

                // Handle back gesture: WebView back -> Home -> Close tab -> Minimize to back
                BackHandler(enabled = true) {
                    when {
                        drawerState.isOpen -> {
                            scope.launch { drawerState.close() }
                        }
                        else -> goBack()
                    }
                }

                ModalNavigationDrawer(
                    drawerState = drawerState,
                    // gesturesEnabled = drawerState.isOpen:
                    // When open -> scrim tap closes drawer; when closed -> no accidental swipe gestures while scrolling web pages
                    gesturesEnabled = drawerState.isOpen,
                    drawerContent = {
                        TabsDrawerSheet(
                            tabs = tabs,
                            activeTabIndex = activeTabIndex,
                            isDesktop = currentTab?.isDesktopMode == true,
                            onSelectTab = { index ->
                                activeTabIndex = index
                                val t = tabs.getOrNull(index)
                                addressText = if (t?.isHomePage == true) "" else (t?.currentUrl ?: "")
                                scope.launch { drawerState.close() }
                            },
                            onCloseTab = { index ->
                                closeTab(index)
                            },
                            onNewTab = {
                                newTab(AddressResolver.HOME_URL)
                                scope.launch { drawerState.close() }
                            },
                            onCloseAllTabs = {
                                closeOtherTabs()
                                scope.launch { drawerState.close() }
                            },
                            onOpenPanel = {
                                panel = it
                                scope.launch { drawerState.close() }
                            },
                            onOpenSettings = {
                                showSettings = true
                                scope.launch { drawerState.close() }
                            },
                            darkenSite = currentTab?.takeIf { dark && !it.isHomePage && dataVersion >= 0 && data.settings.darkenUnsupported }
                                ?.let { dataVersion; data.settings.darkenAllowed(Uri.parse(it.currentUrl).host.orEmpty()) },
                            onToggleDarken = {
                                currentTab?.let { t ->
                                    val host = Uri.parse(t.currentUrl).host.orEmpty()
                                    data.settings.setDarkenAllowed(host, !data.settings.darkenAllowed(host))
                                    dataVersion++
                                    t.allowDarkening(data.settings.darkenAllowed(host))
                                    t.reload(bypassCache = false)
                                }
                            },
                            adblockSite = currentTab?.takeIf { !it.isHomePage && dataVersion >= 0 && data.settings.adblock }
                                ?.let { dataVersion; data.settings.adblockOn(hostOf(it.currentUrl)) },
                            onToggleAdblock = {
                                currentTab?.let { t ->
                                    val host = hostOf(t.currentUrl)
                                    data.settings.setAdblockOn(host, !data.settings.adblockOn(host))
                                    dataVersion++
                                    t.reload(bypassCache = false)
                                    BackupManager.schedule(this@MainActivity)
                                }
                            },
                            onToggleDesktopMode = {
                                currentTab?.toggleDesktopMode()
                                val msg = if (currentTab?.isDesktopMode == true) "Desktop site enabled" else "Mobile site enabled"
                                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                            },
                            onOpenDownloads = {
                                scope.launch { drawerState.close() }
                                showDownloadsSheet = true
                            },
                            onCloseDrawer = {
                                scope.launch { drawerState.close() }
                            }
                        )
                    }
                ) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        BrowserScreen(
                            onOpenDrawer = { scope.launch { drawerState.open() } }
                        )

                        if (showSettings) {
                            SettingsScreen(
                                theme = themeChoice,
                                version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(),
                                onTheme = { themeChoice = it; data.settings.theme = it; applyTheme(it); BackupManager.schedule(this@MainActivity) },
                                darkenUnsupported = dataVersion.let { data.settings.darkenUnsupported },
                                onDarkenUnsupported = { on ->
                                    data.settings.darkenUnsupported = on
                                    tabs.forEach { t -> t.allowDarkening(data.settings.darkenAllowed(Uri.parse(t.currentUrl).host.orEmpty())) }
                                    dataVersion++
                                    BackupManager.schedule(this@MainActivity)
                                },
                                onlineSuggestions = dataVersion.let { data.settings.onlineSuggestions },
                                onOnlineSuggestions = { data.settings.onlineSuggestions = it; dataVersion++ },
                                onHistory = { panel = Panel.LIBRARY },
                                downloadPrompt = dataVersion.let { data.settings.downloadPrompt },
                                onDownloadPrompt = { data.settings.downloadPrompt = it; dataVersion++; BackupManager.schedule(this@MainActivity) },
                                downloadFolder = dataVersion.let { data.settings.downloadFolder },
                                onDownloadFolder = {
                                    data.settings.downloadFolder = com.forgebuild.everbrowse.core.download.Plan.folderName(it)
                                    dataVersion++; BackupManager.schedule(this@MainActivity)
                                },
                                adblock = dataVersion.let { data.settings.adblock },
                                onAdblock = { on ->
                                    data.settings.adblock = on; dataVersion++
                                    tabs.forEach { if (!it.isHomePage) it.reload(bypassCache = false) }
                                    BackupManager.schedule(this@MainActivity)
                                },
                                scale = dataVersion.let { data.settings.scale },
                                onScale = { percent ->
                                    data.settings.scale = percent; dataVersion++
                                    (tabs + parked.values.flatMap { it.first }).forEach { t ->
                                        t.applyScale(data.settings.scale)
                                        if (!t.isHomePage) t.reload(bypassCache = false)
                                    }
                                    BackupManager.schedule(this@MainActivity)
                                },
                                permissions = dataVersion.let { data.permissions.all() },
                                onRevoke = { kind, origin -> data.permissions.revoke(origin, kind); dataVersion++ },
                                onFlip = { kind, origin, allow -> data.permissions.set(origin, kind, allow); dataVersion++ },
                                onBackup = { panel = Panel.BACKUP },
                                onKeepAlive = { showOnboarding = true },
                                onClose = { showSettings = false })
                        }

                        Panels()

                        asks.firstOrNull()?.let { a ->
                            fun reply(yes: Boolean) {
                                // The same question asked twice gets one answer.
                                val same = asks.filter { it.origin == a.origin && it.kind == a.kind }
                                asks.removeAll(same)
                                same.forEach { it.answer(yes) }
                                dataVersion++
                                if (yes && a.kind == SitePerms.Kind.NOTIFICATIONS && Build.VERSION.SDK_INT >= 33)
                                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 71)
                            }
                            SitePermissionDialog(Uri.parse(a.origin).host.orEmpty(), a.kind, ::reply)
                        }

                        if (showOnboarding) {
                            OnboardingDialog()
                        }
                        if (showDownloadsSheet) {
                            DownloadsScreen(
                                records = DownloadCoordinator.downloads,
                                onRefreshFromBrowser = { record ->
                                    // Open the source page; the next download captured there replaces the link.
                                    DownloadCoordinator.refreshing = record.id
                                    showDownloadsSheet = false
                                    newTab(record.referer!!)
                                    Toast.makeText(this@MainActivity, "Start the download again on this page to refresh the link", Toast.LENGTH_LONG).show()
                                },
                                onClose = { showDownloadsSheet = false },
                                askCancel = cancelAsk, onAsked = { cancelAsk = null })
                        }
                        startedName?.let { name ->
                            LaunchedEffect(name) { kotlinx.coroutines.delay(5000); startedName = null }
                            if (!showDownloadsSheet) androidx.compose.foundation.layout.Box(
                                Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) {
                                StartedBar(name, { startedName = null; showSettings = false; showDownloadsSheet = true })
                            }
                        }
                        promptFor?.let { pending ->
                            DownloadPrompt(
                                pending,
                                onStart = { p, later -> promptFor = null; startNow(p, later) },
                                onRefreshOld = { id -> promptFor = null; attach(id, pending) },
                                onOverwrite = { ids, p ->
                                    promptFor = null
                                    // Only what this download replaces: the same name, else the one
                                    // older copy of the link. Numbered copies are left alone.
                                    val old = DownloadCoordinator.downloads.filter { it.id in ids }
                                    old.filter { it.fileName == p.suggestedName }
                                        .ifEmpty { listOfNotNull(old.maxByOrNull { it.timestamp }) }
                                        .forEach { DownloadCoordinator.removeDownload(this@MainActivity, it, true) }
                                    startNow(p, false)
                                },
                                onCancel = { promptFor = null })
                        }
                        attachTo?.let { (old, pending) ->
                            androidx.compose.material3.AlertDialog(
                                onDismissRequest = { attachTo = null },
                                title = { Text("Use this link for the old download?") },
                                text = { Text("Old: ${old.fileName}\nNew: ${pending.suggestedName}\nThe data is checked before anything is reused.") },
                                confirmButton = { androidx.compose.material3.TextButton(onClick = { attachTo = null; attach(old.id, pending) }) { Text("Use it") } },
                                dismissButton = { androidx.compose.material3.TextButton(onClick = { attachTo = null }) { Text("Cancel") } })
                        }

                        contextMenuTarget?.let { target ->
                            WebContextMenuSheet(
                                target = target,
                                onDismiss = { contextMenuTarget = null },
                                onOpenInNewTab = { url ->
                                    val from = currentTab?.uid
                                    newTab(url)
                                    tabs.last().opener = from
                                },
                                onOpenInBackgroundTab = { url ->
                                    val bgTab = BrowserTab(System.nanoTime(), this@MainActivity, url, profileId = workspace)
                                    bgTab.opener = currentTab?.uid
                                    wireTab(bgTab)
                                    tabs.add(bgTab)
                                    Toast.makeText(this@MainActivity, "Opened in background tab", Toast.LENGTH_SHORT).show()
                                },
                                onDownloadImage = { imgUrl ->
                                    if (imgUrl.startsWith("blob:")) {
                                        currentTab?.downloadBlob(imgUrl)
                                    } else {
                                        val (name, mime) = DownloadCoordinator.guessName(imgUrl, null, "image/*")
                                        val pending = DownloadCoordinator.PendingDownload(
                                            url = imgUrl,
                                            suggestedName = name,
                                            mimeType = mime,
                                            userAgent = currentTab?.webView?.settings?.userAgentString,
                                            referer = currentTab?.currentUrl,
                                            profile = currentTab?.profileId
                                        )
                                        triggerDownload(pending)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    // ---------------- tab management ----------------

    private fun newTab(url: String) {
        val tab = BrowserTab(System.nanoTime(), this, url, profileId = workspace)
        wireTab(tab)
        tabs.add(tab)
        activeTabIndex = tabs.lastIndex
        addressText = if (tab.isHomePage) "" else tab.currentUrl
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        val removed = tabs.removeAt(index)
        removed.webView.destroy()
        if (tabs.isEmpty()) {
            newTab(AddressResolver.HOME_URL)
        }
        activeTabIndex = activeTabIndex.coerceIn(0, tabs.lastIndex)
        persist()
        val current = tabs.getOrNull(activeTabIndex)
        addressText = if (current?.isHomePage == true) "" else (current?.currentUrl ?: "")
    }

    private fun goBack() {
        when (tabs.getOrNull(activeTabIndex)?.goBack()) {
            is Back.Go -> persist()
            Back.CloseToOpener -> closeToOpener(activeTabIndex)
            // Keep alive: never kill the process from Back.
            else -> if (tabs.size > 1) closeTab(activeTabIndex) else moveTaskToBack(true)
        }
    }

    /** Closes a tab and shows the one that opened it, if that still exists. */
    private fun closeToOpener(index: Int) {
        val opener = tabs.getOrNull(index)?.opener
        closeTab(index)
        val at = tabs.indexOfFirst { it.uid == opener }
        if (at >= 0) activeTabIndex = at
        val current = tabs.getOrNull(activeTabIndex)
        addressText = if (current?.isHomePage == true) "" else (current?.currentUrl ?: "")
        persist()
    }

    private fun chooseFile(params: WebChromeClient.FileChooserParams): Boolean {
        val intent = params.createIntent()
        if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        return runCatching { fileChooserLauncher.launch(intent) }.onFailure {
            filePathCallback?.onReceiveValue(null)
            filePathCallback = null
        }.isSuccess
    }

    /** A page's "take a photo / record a video" input. */
    private fun capture(types: String) {
        val video = types.contains("video")
        val file = java.io.File(java.io.File(cacheDir, "capture").apply { mkdirs() },
            "capture-${System.currentTimeMillis()}" + if (video) ".mp4" else ".jpg")
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        captureUri = uri
        val intent = Intent(if (video) android.provider.MediaStore.ACTION_VIDEO_CAPTURE else android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = android.content.ClipData.newRawUri("capture", uri)
        runCatching { captureLauncher.launch(intent) }.onFailure {
            filePathCallback?.onReceiveValue(null)
            filePathCallback = null
        }
    }

    private fun sitePermission(origin: String, kind: SitePerms.Kind, done: (Boolean) -> Unit) {
        val known = data.permissions.get(origin, kind)
        if (known != null) done(known)
        else asks.add(Ask(origin, kind) { data.permissions.set(origin, kind, it); done(it) })
    }

    private val guardedWorkers = HashSet<String>()

    /** Each WebView profile has its own service worker controller. */
    private fun blockServiceWorkers(profile: String?) {
        if (!guardedWorkers.add(profile.orEmpty())) return
        runCatching {
            val controller = if (profile == null) android.webkit.ServiceWorkerController.getInstance()
            else androidx.webkit.ProfileStore.getInstance().getOrCreateProfile(profile).serviceWorkerController
            val app = data
            controller.setServiceWorkerClient(object : android.webkit.ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest): android.webkit.WebResourceResponse? {
                    val page = request.requestHeaders["Referer"].orEmpty()
                    return if (app.settings.adblockOn(hostOf(page))) Ads.intercept(request, page) else null
                }
            })
        }
    }

    /** A tapped website notification: show its tab in its profile, then tell the page. */
    private fun openNote(intent: Intent?) {
        val key = intent?.getStringExtra("eb_note") ?: return
        intent.removeExtra("eb_note")
        android.util.Log.i("EVTEST", "note tap key=$key known=${PageFeatures.notes.keys}")
        val note = PageFeatures.notes[key] ?: return
        if (note.profile != workspace) switchTo(note.profile)
        val at = tabs.indexOfFirst { it.uid == note.tabUid }
        if (at < 0) return
        activeTabIndex = at
        panel = null
        showSettings = false
        addressText = if (tabs[at].isHomePage) "" else tabs[at].currentUrl
        val sent = runCatching { note.reply.postMessage(org.json.JSONObject().put("type", "click").put("id", note.pageId).toString()) }
        android.util.Log.i("EVTEST", "note click tab=$at id=${note.pageId} result=$sent")
    }

    private fun closeOtherTabs() {
        val keep = tabs.getOrNull(activeTabIndex) ?: return
        val toRemove = tabs.filter { it.id != keep.id }
        toRemove.forEach { it.webView.destroy() }
        tabs.clear()
        tabs.add(keep)
        activeTabIndex = 0
        persist()
    }

    private fun wireTab(tab: BrowserTab) {
        PageFeatures.attach(tab, tab.webView, data)
        tab.webView.setNetworkAvailable(NetworkState.isOnline(this))
        tab.applyScale(data.settings.scale)
        blockServiceWorkers(tab.profileId)
        tab.webView.webViewClient = object : TrackingClient(tab) {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                val scheme = uri.scheme?.lowercase() ?: ""

                // One Google account per profile: never open Google's "add another account" page.
                if (tab.profileId != null && GoogleAccount.isAddSessionUrl(uri.toString())) {
                    Toast.makeText(this@MainActivity, "A profile holds one Google account. Add another profile instead.", Toast.LENGTH_LONG).show()
                    return true
                }

                // A jump to an ad site that nobody tapped, or an ad opened in a new window.
                if (request.isForMainFrame && data.settings.adblockOn(hostOf(tab.pageUrl))) {
                    val popup = tab.isNewWindow && !view.canGoBack()
                    val from = if (popup) tabs.firstOrNull { it.uid == tab.opener }?.pageUrl.orEmpty() else tab.pageUrl
                    val blocked = (popup && Ads.engine.blocks(uri.toString(), from, Adblock.Type.POPUP)) ||
                        (!request.hasGesture() && from.isNotEmpty() && Ads.engine.blocks(uri.toString(), from, Adblock.Type.OTHER))
                    if (blocked) {
                        if (popup) { val at = tabs.indexOf(tab); if (at >= 0) view.post { closeToOpener(at) } }
                        return true
                    }
                }

                // Let WebView handle all web links and internal browser execution schemes
                // (including blob:, data:, about:, javascript:, file:, content:)
                if (scheme in listOf("http", "https", "about", "data", "blob", "javascript", "content", "file")) {
                    return super.shouldOverrideUrlLoading(view, request)
                }

                // Only launch external applications for actual intent/app schemes (e.g. mailto:, tel:, sms:, market:, intent:)
                val url = uri.toString()
                return try {
                    val intent = if (url.startsWith("intent:")) {
                        Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                    } else {
                        Intent(Intent.ACTION_VIEW, uri)
                    }
                    startActivity(intent)
                    true
                } catch (e: Exception) {
                    true
                }
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                if (data.settings.adblockOn(hostOf(tab.pageUrl))) Ads.intercept(request, tab.pageUrl) else null

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                tab.pageUrl = url
                val isHome = url.isBlank() || url == AddressResolver.HOME_URL || url == "about:blank"
                tab.isHomePage = isHome
                tab.currentUrl = url
                tab.isLoading = true
                tab.progress = 10
                super.onPageStarted(view, url, favicon)
                tab.allowDarkening(data.settings.darkenAllowed(Uri.parse(url).host.orEmpty()))
                if (tabs.getOrNull(activeTabIndex) == tab) {
                    addressText = if (isHome) "" else url
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                val isHome = url.isBlank() || url == AddressResolver.HOME_URL || url == "about:blank"
                tab.isHomePage = isHome
                tab.currentUrl = url
                tab.title = view.title?.takeIf { it.isNotBlank() } ?: tab.title
                tab.isLoading = false
                tab.progress = 100
                super.onPageFinished(view, url)
                tab.applyDesktopViewport()
                tab.watchForms()
                if (!isHome && loginId == null) {
                    data.history.record(url, tab.title)
                }
                persist()
                checkSession(tab, url)
                if (tabs.getOrNull(activeTabIndex) == tab) {
                    addressText = if (isHome) "" else url
                }
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: android.webkit.WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    tab.isLoading = false
                    tab.progress = 100
                }
            }
        }

        tab.webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                tab.progress = newProgress
                val url = view.url ?: ""
                if (url.isNotBlank() && url != AddressResolver.HOME_URL && url != "about:blank") {
                    tab.isHomePage = false
                    tab.currentUrl = url
                    if (tabs.getOrNull(activeTabIndex) == tab && addressText.isBlank()) {
                        addressText = url
                    }
                }
                if (newProgress >= 100) {
                    tab.isLoading = false
                }
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                tab.title = title ?: ""
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                val origin = originOf(request.origin.toString())
                val granted = ArrayList<String>()
                // Protected media is what paid video players need; it exposes no sensor.
                if (PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID in request.resources)
                    granted.add(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)
                val wanted = request.resources.mapNotNull {
                    when (it) {
                        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> it to SitePerms.Kind.CAMERA
                        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> it to SitePerms.Kind.MICROPHONE
                        else -> null
                    }
                }
                fun next(i: Int) {
                    if (i == wanted.size) {
                        // The page may have withdrawn the request while we were asking.
                        runCatching { if (granted.isEmpty()) request.deny() else request.grant(granted.toTypedArray()) }
                        return
                    }
                    val (resource, kind) = wanted[i]
                    sitePermission(origin, kind) { yes ->
                        if (!yes) next(i + 1)
                        else access.need(kind) { ok -> if (ok) granted.add(resource); next(i + 1) }
                    }
                }
                next(0)
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                sitePermission(originOf(origin.orEmpty()), SitePerms.Kind.LOCATION) { yes ->
                    if (!yes) callback?.invoke(origin, false, false)
                    else access.need(SitePerms.Kind.LOCATION) { callback?.invoke(origin, it, false) }
                }
            }

            override fun onReceivedIcon(view: WebView, icon: Bitmap) {
                Favicons.save(this@MainActivity, view.url.orEmpty(), icon)
            }

            override fun onReceivedTouchIconUrl(view: WebView, url: String, precomposed: Boolean) {
                Favicons.fetchTouchIcon(this@MainActivity, view.url.orEmpty(), url)
            }

            // JavaScript confirmation/alert dialogs (vital for web app confirmations and runtime prompts)
            override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                AndroidAlertDialog.Builder(this@MainActivity)
                    .setTitle(view?.title?.takeIf { it.isNotBlank() } ?: "Notice")
                    .setMessage(message ?: "")
                    .setPositiveButton(android.R.string.ok) { _, _ -> result?.confirm() }
                    .setOnCancelListener { result?.confirm() }
                    .show()
                return true
            }

            override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                AndroidAlertDialog.Builder(this@MainActivity)
                    .setTitle(view?.title?.takeIf { it.isNotBlank() } ?: "Confirmation")
                    .setMessage(message ?: "")
                    .setPositiveButton(android.R.string.ok) { _, _ -> result?.confirm() }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> result?.cancel() }
                    .setOnCancelListener { result?.cancel() }
                    .show()
                return true
            }

            override fun onJsPrompt(
                view: WebView?,
                url: String?,
                message: String?,
                defaultValue: String?,
                result: JsPromptResult?
            ): Boolean {
                val input = EditText(this@MainActivity).apply {
                    setText(defaultValue ?: "")
                }
                AndroidAlertDialog.Builder(this@MainActivity)
                    .setTitle(view?.title?.takeIf { it.isNotBlank() } ?: "Input")
                    .setMessage(message ?: "")
                    .setView(input)
                    .setPositiveButton(android.R.string.ok) { _, _ -> result?.confirm(input.text.toString()) }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> result?.cancel() }
                    .setOnCancelListener { result?.cancel() }
                    .show()
                return true
            }

            // Support multi-window popups (e.g. Google Sign-In, OAuth popups, target="_blank" links)
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: android.os.Message?
            ): Boolean {
                // A tab of another profile, running out of sight, may not add tabs to this one.
                if (resultMsg == null || !tabs.contains(tab)) return false
                if (!isUserGesture && data.settings.adblockOn(hostOf(tab.pageUrl))) return false
                val newTab = BrowserTab(
                    id = System.nanoTime(),
                    context = this@MainActivity,
                    initialUrl = "",
                    isNewWindow = true,
                    profileId = tab.profileId
                )
                newTab.opener = tab.uid
                wireTab(newTab)
                tabs.add(newTab)
                activeTabIndex = tabs.lastIndex
                addressText = ""
                val transport = resultMsg.obj as? WebView.WebViewTransport
                transport?.webView = newTab.webView
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView?) {
                val index = tabs.indexOfFirst { it.webView == window }
                if (index >= 0 && tabs.size > 1) {
                    closeToOpener(index)
                }
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback
                val types = fileChooserParams.acceptTypes.joinToString(",")
                if (fileChooserParams.isCaptureEnabled) {
                    access.need(SitePerms.Kind.CAMERA) { ok -> if (ok) capture(types) else chooseFile(fileChooserParams) }
                    return true
                }
                return chooseFile(fileChooserParams)
            }
        }

        // blob: downloads arrive as a finished temporary file.
        tab.onBlobFile = { token, file ->
            val (name, mime) = tab.blobInfo(token) ?: ("download" to "application/octet-stream")
            if (file == null) {
                Toast.makeText(this, "Download failed: the page's file could not be read", Toast.LENGTH_LONG).show()
            } else {
                io.execute {
                    val saved = runCatching {
                        val target = FileNames.unique(DownloadCoordinator.directoryFor(this, FileNames.sanitize(name), mime).apply { mkdirs() }, FileNames.sanitize(name))
                        file.copyTo(target)
                        file.delete()
                        DownloadCoordinator.named(target)
                    }
                    runOnUiThread {
                        saved.onSuccess { DownloadCoordinator.addFinished(it, mime); startedName = it.name }
                            .onFailure { Toast.makeText(this, "Download failed: ${it.message}", Toast.LENGTH_LONG).show() }
                    }
                }
            }
        }

        // Long-press context menu for links, images, and image-links
        tab.webView.setOnLongClickListener { v ->
            val hr = (v as? WebView)?.hitTestResult ?: return@setOnLongClickListener false
            val type = hr.type
            val extra = hr.extra

            when (type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                    if (!extra.isNullOrBlank()) {
                        contextMenuTarget = WebContextMenuTarget(
                            type = type,
                            linkUrl = extra
                        )
                        true
                    } else false
                }
                WebView.HitTestResult.IMAGE_TYPE -> {
                    if (!extra.isNullOrBlank()) {
                        contextMenuTarget = WebContextMenuTarget(
                            type = type,
                            imageUrl = extra
                        )
                        true
                    } else false
                }
                WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                    val handler = Handler(Looper.getMainLooper()) { msg: Message ->
                        val dataBundle = msg.data
                        val linkUrl = dataBundle?.getString("url")
                        val title = dataBundle?.getString("title")
                        contextMenuTarget = WebContextMenuTarget(
                            type = type,
                            linkUrl = linkUrl?.takeIf { it.isNotBlank() },
                            imageUrl = extra,
                            titleOrText = title
                        )
                        true
                    }
                    val msg = handler.obtainMessage()
                    tab.webView.requestFocusNodeHref(msg)
                    true
                }
                else -> false
            }
        }

        // Downloads save directly to system Downloads folder with blob support
        tab.webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            if (url.startsWith("blob:")) {
                val (name, resolvedMime) = DownloadCoordinator.guessName(url, contentDisposition, mimeType)
                tab.downloadBlob(url, name, resolvedMime)
            } else {
                val (name, resolvedMime) = DownloadCoordinator.guessName(url, contentDisposition, mimeType)
                val pending = DownloadCoordinator.PendingDownload(
                    url = url,
                    suggestedName = name,
                    mimeType = resolvedMime,
                    userAgent = userAgent.ifBlank { tab.webView.settings.userAgentString },
                    referer = tab.currentUrl,
                    contentLength = contentLength,
                    profile = tab.profileId,
                    postBody = tab.lastPost?.takeIf { it.first == url }?.second,
                    postContentType = tab.lastPost?.takeIf { it.first == url }?.let { "application/x-www-form-urlencoded" }
                )
                triggerDownload(pending)
            }
        }
    }

    private fun triggerDownload(pending: DownloadCoordinator.PendingDownload) {
        pendingDownload = pending

        // 1. Notification permission so progress bar and actions show in notification bar
        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                storagePermissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
        }

        // 2. Storage permissions:
        // On Android 11+ (API 30+), request All Files Access (actual storage permission)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                AndroidAlertDialog.Builder(this)
                    .setTitle("Storage Permission Required")
                    .setMessage("EverBrowse needs Storage Permission (All Files Access) to download and save files directly to your device storage.")
                    .setPositiveButton("Grant Permission") { _, _ ->
                        try {
                            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                data = Uri.parse("package:$packageName")
                            }
                            manageStorageLauncher.launch(intent)
                        } catch (_: Exception) {
                            try {
                                val intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                                manageStorageLauncher.launch(intent)
                            } catch (_: Exception) {
                                executeDownload(pending)
                            }
                        }
                    }
                    .setNegativeButton("Continue Anyway") { _, _ ->
                        executeDownload(pending)
                    }
                    .show()
                return
            }
        } else {
            // Android <= 29/32: Request standard WRITE_EXTERNAL_STORAGE and READ_EXTERNAL_STORAGE
            val needed = mutableListOf<String>()
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            if (needed.isNotEmpty()) {
                Toast.makeText(this, "Please allow storage permission to save downloads to your device", Toast.LENGTH_SHORT).show()
                storagePermissionLauncher.launch(needed.toTypedArray())
                return
            }
        }

        executeDownload(pending)
    }

    private fun executeDownload(pending: DownloadCoordinator.PendingDownload) {
        val old = DownloadCoordinator.refreshing?.let { id -> DownloadCoordinator.downloads.firstOrNull { it.id == id } }
        val web = pending.url.startsWith("http")
        if (old != null && web) {
            DownloadCoordinator.refreshing = null
            if (old.fileName == FileNames.sanitize(pending.suggestedName)) attach(old.id, pending)
            else attachTo = old to pending
            return
        }
        val name = FileNames.sanitize(pending.suggestedName)
        val directory = DownloadCoordinator.directoryFor(this, name, pending.mimeType)
        val duplicate = Plan.duplicates(DownloadCoordinator.tasks(this), pending.url, name, directory).isNotEmpty() ||
            java.io.File(directory, name).exists()
        if (web && (data.settings.downloadPrompt || duplicate)) promptFor = pending else startNow(pending, false)
    }

    private fun attach(id: String, pending: DownloadCoordinator.PendingDownload) {
        DownloadCoordinator.attach(this, id, pending)
        startedName = pending.suggestedName
    }

    private fun startNow(pending: DownloadCoordinator.PendingDownload, later: Boolean) {
        startedName = pending.suggestedName
        DownloadCoordinator.startDownload(this, pending, { ok, result ->
            if (!ok) Toast.makeText(this@MainActivity, "Download failed: $result", Toast.LENGTH_LONG).show()
        }, later)
    }

    // ---------------- persistence, workspaces, profiles ----------------

    private val saveTabs = Runnable { persistNow() }
    private val saver = Handler(Looper.getMainLooper())

    private fun persist() {
        saver.removeCallbacks(saveTabs)
        saver.postDelayed(saveTabs, 800)
        BackupManager.schedule(this)
    }

    private fun persistNow() {
        saver.removeCallbacks(saveTabs)
        // The tabs of a sign-in in progress are never saved.
        if (tabs.isEmpty() || loginId != null) return
        data.tabs.save(workspace ?: GUEST, Workspace(tabs.map { it.snapshot() }, activeTabIndex))
        parked.forEach { (id, kept) -> data.tabs.save(id, Workspace(kept.first.map { it.snapshot() }, kept.second)) }
        io.execute { data.history.flush() }
    }

    private fun destroyTabs() {
        tabs.forEach { (it.webView.parent as? ViewGroup)?.removeView(it.webView); it.webView.destroy() }
        tabs.clear()
    }

    /** Tabs of the workspaces not on screen, kept alive so switching never reloads a page. */
    private val parked = HashMap<String, Pair<List<BrowserTab>, Int>>()

    private fun parkTabs() {
        if (tabs.isEmpty()) return
        tabs.forEach { (it.webView.parent as? ViewGroup)?.removeView(it.webView) }
        parked[workspace ?: GUEST] = tabs.toList() to activeTabIndex
        tabs.clear()
    }

    private fun openWorkspace(id: String?) {
        // Same workspace: what is on screen is a finished sign-in tab, which is replaced.
        if (workspace == id) destroyTabs() else parkTabs()
        workspace = id
        parked.remove(id ?: GUEST)?.let { (kept, active) ->
            tabs.addAll(kept)
            activeTabIndex = active.coerceIn(0, tabs.lastIndex)
            val current = tabs[activeTabIndex]
            addressText = if (current.isHomePage) "" else current.currentUrl
            return
        }
        val saved = data.tabs.load(id ?: GUEST)
        saved.tabs.forEach { s ->
            val tab = BrowserTab(System.nanoTime(), this, AddressResolver.HOME_URL, profileId = id)
            wireTab(tab)
            tab.restore(s)
            tabs.add(tab)
        }
        if (tabs.isEmpty()) newTab(AddressResolver.HOME_URL) else activeTabIndex = saved.active
        val current = tabs.getOrNull(activeTabIndex)
        addressText = if (current?.isHomePage != false) "" else current.currentUrl
    }

    private fun switchTo(id: String?) {
        if (loginId != null) cancelLogin()
        if (id == workspace) return
        persistNow()
        data.profiles.activate(id)
        openWorkspace(id)
        lastCheck = 0
        tabs.getOrNull(activeTabIndex)?.let { checkSession(it, "https://accounts.google.com/") }
        BackupManager.schedule(this)
    }

    private fun startLogin(existing: BrowserProfile?) {
        if (!WebProfiles.supported) {
            Toast.makeText(this, "Update Android System WebView from the Play Store to use profiles", Toast.LENGTH_LONG).show()
            return
        }
        if (loginId != null) cancelLogin()
        persistNow()
        beforeLogin = workspace
        val id = existing?.id ?: "p_" + java.util.UUID.randomUUID().toString().replace("-", "")
        if (existing == null) data.profiles.doom(id)
        parkTabs()
        loginId = id
        workspace = id
        newTab("https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmyaccount.google.com%2F")
    }

    private fun cancelLogin() {
        val id = loginId ?: return
        destroyTabs()
        loginId = null
        if (data.profiles.get(id) == null) {
            WebProfiles.wipe(id)
        }
        openWorkspace(beforeLogin)
    }

    /** Reads which Google accounts the tab's profile holds and enforces one account per profile. */
    private fun checkSession(tab: BrowserTab, url: String) {
        val id = tab.profileId ?: return
        val host = Uri.parse(url).host.orEmpty()
        if (!(host.endsWith(".google.com") || host == "google.com" || host.endsWith(".youtube.com"))) return
        val signingIn = loginId == id
        val now = System.currentTimeMillis()
        if (checking) {
            // The page that completes a sign-in may finish while an earlier check is running.
            if (signingIn) recheck = url
            return
        }
        if (!signingIn && now - lastCheck < 30_000) return
        checking = true
        lastCheck = now
        val agent = tab.webView.settings.userAgentString
        io.execute {
            val accounts = GoogleSession.accounts(id, agent)
            runOnUiThread {
                checking = false
                // A tab closed meanwhile (cancelled sign-in, workspace switch) no longer counts.
                if (accounts != null && !isDestroyed && tabs.contains(tab)) {
                    applyAccounts(id, accounts)
                }
                val next = recheck
                recheck = null
                if (next != null && loginId != null && !isDestroyed) tabs.getOrNull(activeTabIndex)?.let { checkSession(it, next) }
            }
        }
    }

    private fun applyAccounts(id: String, accounts: List<GoogleAccount>) {
        val profile = data.profiles.get(id)
        val live = accounts.filter { it.signedIn }
        if (loginId == id) {
            val account = live.firstOrNull() ?: return
            val problem = when {
                live.size > 1 -> "Only one Google account per profile. Try again with one account."
                profile != null && !account.matches(profile) -> "Sign in with ${profile.email}, the account of this profile."
                profile == null && data.profiles.holding(account) != null -> "${account.email} already has a profile."
                else -> null
            }
            if (problem != null) {
                WebProfiles.cookies(id)?.removeAllCookies(null)
                Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
                cancelLogin()
                return
            }
            if (profile == null) data.profiles.add(id, account)
            else data.profiles.update(profile.copy(name = account.name, avatar = account.avatar, needsLogin = false))
            loginId = null
            data.profiles.activate(id)
            // Signing in again keeps the profile's saved tabs; only a new profile keeps the sign-in tab.
            if (profile == null) persistNow() else openWorkspace(id)
            dataVersion++
            Toast.makeText(this, "Profile ready: ${account.name} (${account.email})", Toast.LENGTH_LONG).show()
            BackupManager.schedule(this, 3_000)
            return
        }
        if (profile == null) return
        when (val check = SessionCheck.of(profile, accounts)) {
            is SessionCheck.Fine -> data.profiles.update(profile.copy(name = check.account.name, avatar = check.account.avatar, needsLogin = false))
            SessionCheck.Expired -> data.profiles.update(profile.copy(needsLogin = true))
            is SessionCheck.Intruder -> {
                // Google cannot sign out a single account, so the whole session is dropped.
                WebProfiles.cookies(id)?.removeAllCookies(null)
                data.profiles.update(profile.copy(needsLogin = true))
                Toast.makeText(this, "${check.others.first().email} was signed in to ${profile.email}'s profile, so the profile was signed out. Sign in again with ${profile.email}.", Toast.LENGTH_LONG).show()
                tabs.getOrNull(activeTabIndex)?.reload()
            }
        }
        dataVersion++
    }

    private fun deleteProfile(profile: BrowserProfile) {
        if (workspace == profile.id) switchTo(null)
        parked.remove(profile.id)?.first?.forEach { it.webView.destroy() }
        WebProfiles.wipe(profile.id)
        data.profiles.remove(profile.id)
        data.tabs.delete(profile.id)
        dataVersion++
        BackupManager.schedule(this, 3_000)
    }

    private fun openIntent(intent: Intent?) {
        if (intent?.data?.scheme == "ebcancel") {
            cancelAsk = intent.data?.schemeSpecificPart
            showSettings = false
            showDownloadsSheet = true
            intent.data = null
        }
        if (intent?.data?.scheme == "ebdownloads") {
            intent.data = null
            showSettings = false
            panel = null
            showDownloadsSheet = true
            return
        }
        val url = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString ?: return
        intent.data = null
        val current = tabs.getOrNull(activeTabIndex)
        if (current?.isHomePage == true) current.load(url) else newTab(url)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        android.util.Log.i("EVTEST", "note newIntent data=${intent.data} extra=${intent.getStringExtra("eb_note")}")
        openIntent(intent)
        openNote(intent)
    }

    override fun onStop() {
        persistNow()
        data.profiles.activate(data.profiles.active)
        WebProfiles.flush()
        if (BackupManager.enabled(this)) BackupManager.backUpNow(this) {}
        super.onStop()
    }

    @Composable
    private fun Panels() {
        dataVersion // redraw when stores change
        when (panel) {
            Panel.PROFILES -> ProfilesScreen(
                profiles = data.profiles.recent(),
                active = workspace,
                tabCount = { id ->
                    if (id == workspace) tabs.size
                    else parked[id ?: GUEST]?.first?.size ?: data.tabs.load(id ?: GUEST).tabs.size
                },
                onEnter = { switchTo(it); panel = null },
                onAdd = { panel = null; startLogin(null) },
                onSignIn = { panel = null; startLogin(it) },
                onDelete = { deleteProfile(it) },
                onClose = { panel = null })
            Panel.LIBRARY -> {
                val tab = tabs.getOrNull(activeTabIndex)
                LibrarySheet(
                    data = data,
                    version = dataVersion,
                    currentUrl = tab?.takeIf { !it.isHomePage }?.currentUrl,
                    currentTitle = tab?.title.orEmpty(),
                    onChanged = { dataVersion++; BackupManager.schedule(this, 3_000) },
                    onOpen = { tab?.load(it); panel = null },
                    onDismiss = { panel = null })
            }
            Panel.BACKUP -> BackupSheet(
                version = dataVersion,
                onPickFolder = { folderPicker.launch(null) },
                onPickRestore = { restorePicker.launch(arrayOf("*/*")) },
                onChanged = { dataVersion++ },
                onDismiss = { panel = null })
            null -> {}
        }
        restoreFile?.let { file ->
            RestoreDialog(file) { restoreFile = null }
        }
    }

    // ---------------- UI ----------------

    @Composable
    private fun BrowserScreen(
        onOpenDrawer: () -> Unit
    ) {
        val tab = tabs.getOrNull(activeTabIndex)
        val s = SpacingTokens.Spacing
        val keyboardController = LocalSoftwareKeyboardController.current
        val focusManager = LocalFocusManager.current
        val isLoading = tab?.isLoading == true || (tab?.progress ?: 100) < 100

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            dataVersion
            ProfileBar(
                profile = data.profiles.get(workspace),
                signingIn = loginId != null,
                onClick = { panel = Panel.PROFILES },
                onSignIn = { data.profiles.get(workspace)?.let { startLogin(it) } },
                onCancel = { cancelLogin() })

            // --- Top Navigation Bar: Google Material 3 Expressive floating pill bar ---
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .padding(horizontal = s.xs, vertical = s.xxs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(s.xxs)
                    ) {
                        // 1. Hamburger Menu & Tabs Button with Tab Count Badge
                        BadgedBox(
                            badge = {
                                if (tabs.size > 1) {
                                    Badge(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ) {
                                        Text(
                                            text = "${tabs.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        ) {
                            IconButton(onClick = onOpenDrawer) {
                                Icon(
                                    imageVector = EngineIcons.Menu,
                                    contentDescription = "Menu and tabs",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        // 2. Home Button
                        IconButton(
                            onClick = {
                                tab?.load(AddressResolver.HOME_URL)
                                addressText = ""
                            }
                        ) {
                            Icon(
                                imageVector = EngineIcons.Home,
                                contentDescription = "Home page",
                                tint = if (tab?.isHomePage == true) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // 3. Compact Search & URL Input Bar: Floating pill with leading site/security badge
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Leading Site / Security Icon
                                val isSecure = tab?.currentUrl?.startsWith("https://") == true
                                val leadingIcon = when {
                                    tab?.isHomePage == true -> EngineIcons.Search
                                    isSecure -> EngineIcons.Security
                                    else -> EngineIcons.Language
                                }
                                val leadingTint = when {
                                    tab?.isHomePage == true -> MaterialTheme.colorScheme.primary
                                    isSecure -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }

                                Icon(
                                    imageVector = leadingIcon,
                                    contentDescription = null,
                                    tint = leadingTint,
                                    modifier = Modifier.size(18.dp)
                                )

                                Spacer(Modifier.width(8.dp))

                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (if (editing) draft.text.isEmpty() else addressText.isEmpty()) {
                                        Text(
                                            text = if (tab?.isHomePage == true) "Search Google or type URL" else "Search or type URL",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                    val addressSelectionColors = TextSelectionColors(
                                        handleColor = MaterialTheme.colorScheme.primary,
                                        backgroundColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                    )
                                    CompositionLocalProvider(LocalTextSelectionColors provides addressSelectionColors) {
                                        // A separate field appears only while editing, so the tap that opens
                                        // it cannot write the old link back into the empty box.
                                        if (editing) {
                                            val focus = remember { FocusRequester() }
                                            var focused by remember { mutableStateOf(false) }
                                            LaunchedEffect(Unit) { focus.requestFocus() }
                                        BasicTextField(
                                            value = draft,
                                            onValueChange = { draft = it },
                                            modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { state ->
                                                if (state.isFocused) focused = true
                                                else if (focused) editing = false
                                            },
                                             singleLine = true,
                                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                                color = MaterialTheme.colorScheme.onSurface
                                            ),
                                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                            keyboardOptions = KeyboardOptions(
                                                keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Go),
                                            keyboardActions = KeyboardActions(onGo = {
                                                val typed = draft.text
                                                if (typed.isNotBlank()) {
                                                    keyboardController?.hide()
                                                    focusManager.clearFocus()
                                                    editing = false
                                                    tab?.load(typed)
                                                }
                                            })
                                        )
                                        } else {
                                            Text(
                                                addressText,
                                                modifier = Modifier.fillMaxWidth().clickable { draft = TextFieldValue(""); editing = true },
                                                maxLines = 1,
                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface))
                                        }
                                    }
                                }

                                if (isLoading) {
                                    IconButton(
                                        onClick = { tab?.stopLoading() },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = EngineIcons.Close,
                                            contentDescription = "Cancel loading",
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                } else if (editing && draft.text.isNotEmpty()) {
                                    IconButton(
                                        onClick = { draft = TextFieldValue("") },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = EngineIcons.Close,
                                            contentDescription = "Clear",
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        // 4. Action Button: Refresh Tab (ALWAYS present and active - forces fresh reload)
                        IconButton(
                            onClick = {
                                if (tab?.isHomePage == true) {
                                    addressText = ""
                                    Toast.makeText(this@MainActivity, "Home page refreshed", Toast.LENGTH_SHORT).show()
                                } else {
                                    tab?.reload(bypassCache = true)
                                }
                            }
                        ) {
                            Icon(
                                imageVector = EngineIcons.Refresh,
                                contentDescription = "Refresh page",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // 6. New Tab Quick Button
                        IconButton(
                            onClick = { newTab(AddressResolver.HOME_URL) }
                        ) {
                            Icon(
                                imageVector = EngineIcons.Add,
                                contentDescription = "New tab",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // --- Expressive Loading Progress ---
                    if (isLoading) {
                        EngineLinearWavyProgress(
                            progress = { ((tab?.progress ?: 0) / 100f).coerceIn(0.05f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                        )
                    }
                }
            }

            // --- Main Content Area: Native Home Page OR Active WebView ---
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (tab != null) {
                    if (editing) {
                        BackHandler { editing = false; focusManager.clearFocus() }
                        Box(Modifier.fillMaxSize().zIndex(1f)) {
                            AddressOverlay(
                                query = draft.text,
                                page = tab.takeIf { !it.isHomePage }?.let { it.displayTitle to it.currentUrl },
                                data = data,
                                onOpen = { keyboardController?.hide(); focusManager.clearFocus(); editing = false; tab.load(it) },
                                onFill = { draft = TextFieldValue(it, TextRange(it.length)) })
                        }
                    }
                    // Continuous WebView attachment with explicit layout parameters and visibility control
                    key(tab.id) {
                        AndroidView(
                            factory = {
                                tab.webView.apply {
                                    (parent as? ViewGroup)?.removeView(this)
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    visibility = if (tab.isHomePage) View.GONE else View.VISIBLE
                                }
                            },
                            update = { view ->
                                view.visibility = if (tab.isHomePage) View.GONE else View.VISIBLE
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    if (tab.isHomePage) {
                        HomePageView(
                            sites = remember(dataVersion, tab.isHomePage) { data.sites.top(data.history.all(), System.currentTimeMillis()) },
                            onSearch = { query ->
                                keyboardController?.hide()
                                focusManager.clearFocus()
                                tab.load(query)
                                addressText = query
                            },
                            onPin = { data.sites.pin(it); dataVersion++; BackupManager.schedule(this@MainActivity) },
                            onUnpin = { data.sites.unpin(it.host); dataVersion++; BackupManager.schedule(this@MainActivity) },
                            onMove = { site, by -> data.sites.move(site.host, by); dataVersion++ },
                            onRemove = { data.sites.remove(it.host); dataVersion++; BackupManager.schedule(this@MainActivity) },
                            onOpenKeepAlive = {
                                showOnboarding = true
                            },
                            needsKeepAliveSetup = needsKeepAlivePermissions()
                        )
                    }
                }
            }
        }
    }

    // ---------------- permissions & admin onboarding ----------------

    private fun needsKeepAlivePermissions(): Boolean {
        val _counter = resumeCounter
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryExempt = if (Build.VERSION.SDK_INT >= 23) pm.isIgnoringBatteryOptimizations(packageName) else true
        val exactAlarmAllowed = if (Build.VERSION.SDK_INT >= 31) {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.canScheduleExactAlarms()
        } else true
        val notifGranted = if (Build.VERSION.SDK_INT >= 33) {
            PermissionWiring.isGranted(this, Manifest.permission.POST_NOTIFICATIONS)
        } else true
        return !batteryExempt || !exactAlarmAllowed || !notifGranted
    }

    @Composable
    private fun OnboardingDialog() {
        val _counter = resumeCounter
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryExempt = if (Build.VERSION.SDK_INT >= 23) pm.isIgnoringBatteryOptimizations(packageName) else true
        val exactAlarmAllowed = if (Build.VERSION.SDK_INT >= 31) {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.canScheduleExactAlarms()
        } else true
        val notifGranted = if (Build.VERSION.SDK_INT >= 33) {
            PermissionWiring.isGranted(this, Manifest.permission.POST_NOTIFICATIONS)
        } else true
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val adminComponent = ComponentName(this, AdminReceiver::class.java)
        val adminActive = dpm.isAdminActive(adminComponent)

        AlertDialog(
            onDismissRequest = { showOnboarding = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        EngineIcons.Security,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Background Keep-Alive", style = MaterialTheme.typography.titleLarge)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(SpacingTokens.Spacing.sm)) {
                    Text(
                        "Grant these permissions so EverBrowse stays resident and never refreshes your open tabs in the background.",
                        style = MaterialTheme.typography.bodyMedium
                    )

                    // Battery Optimization
                    PermissionRow(
                        title = "Ignore Battery Optimization",
                        subtitle = "Lets browser process stay alive in background",
                        isGranted = batteryExempt,
                        onClick = { requestIgnoreBatteryOpt() }
                    )

                    // Exact Alarms
                    PermissionRow(
                        title = "Exact Alarms",
                        subtitle = "Timed watchdog keep-alive",
                        isGranted = exactAlarmAllowed,
                        onClick = { requestExactAlarm() }
                    )

                    // Notifications
                    PermissionRow(
                        title = "Notifications",
                        subtitle = "Ongoing service notification",
                        isGranted = notifGranted,
                        onClick = {
                            PermissionWiring.request(this@MainActivity, EnginePermission.NOTIFICATIONS)
                        }
                    )

                    // Device Admin (Correctly checks isAdminActive)
                    PermissionRow(
                        title = "Device Admin",
                        subtitle = if (adminActive) "Device admin active" else "Optional process persistence",
                        isGranted = adminActive,
                        onClick = {
                            if (!adminActive) {
                                PermissionWiring.requestDeviceAdmin(
                                    this@MainActivity, AdminReceiver::class.java,
                                    "Lets EverBrowse resist being killed so your tabs stay loaded."
                                )
                            }
                        }
                    )
                }
            },
            confirmButton = {
                Button(onClick = { showOnboarding = false }) {
                    Text("Done")
                }
            }
        )
    }

    @Composable
    private fun PermissionRow(
        title: String,
        subtitle: String,
        isGranted: Boolean,
        onClick: () -> Unit
    ) {
        val s = SpacingTokens.Spacing
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(s.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (isGranted) {
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.padding(s.xxs)
                    ) {
                        Text(
                            text = "Granted",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = s.xs, vertical = s.xxs)
                        )
                    }
                } else {
                    FilledTonalButton(
                        onClick = onClick,
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text("Grant", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }

    private fun requestExactAlarm() {
        if (Build.VERSION.SDK_INT >= 31) {
            runCatching {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                        .setData(Uri.parse("package:$packageName"))
                )
            }.onFailure {
                runCatching {
                    startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.parse("package:$packageName"))
                    )
                }
            }
        } else {
            Toast.makeText(this, "Exact alarms permitted on this Android version", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestIgnoreBatteryOpt() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (Build.VERSION.SDK_INT >= 23 && !pm.isIgnoringBatteryOptimizations(packageName)) {
            runCatching {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:$packageName"))
                startActivity(intent)
            }.onFailure {
                runCatching {
                    val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    startActivity(intent)
                }.onFailure {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.parse("package:$packageName"))
                    startActivity(intent)
                }
            }
        } else {
            Toast.makeText(this, "Already exempted from battery optimization", Toast.LENGTH_SHORT).show()
        }
    }
}
