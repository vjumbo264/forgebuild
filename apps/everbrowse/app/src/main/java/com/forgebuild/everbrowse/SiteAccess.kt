package com.forgebuild.everbrowse

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.forgebuild.everbrowse.core.SitePerms
import com.forgebuild.everbrowse.ui.AppDialog

/**
 * The Android half of a site permission: allowing a site is not enough until the app itself
 * holds the matching runtime permission. Create it as an Activity field.
 */
class SiteAccess(private val activity: ComponentActivity) {
    private class Wait(val kind: SitePerms.Kind, val done: (Boolean) -> Unit)

    private val queue = ArrayDeque<Wait>()

    private val launcher = activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        val wait = queue.removeFirstOrNull() ?: return@registerForActivityResult
        val ok = held(wait.kind)
        wait.done(ok)
        // Android stops showing its prompt after two refusals: only Settings can change it then.
        if (!ok && needed(wait.kind).isNotEmpty() && needed(wait.kind).none(activity::shouldShowRequestPermissionRationale)) {
            offer = wait.kind
        }
        launchNext()
    }

    fun need(kind: SitePerms.Kind, done: (Boolean) -> Unit) {
        if (held(kind)) return done(true)
        queue.addLast(Wait(kind, done))
        if (queue.size == 1) launchNext()
    }

    private fun launchNext() {
        while (queue.isNotEmpty() && held(queue.first().kind)) queue.removeFirst().done(true)
        queue.firstOrNull()?.let { launcher.launch(needed(it.kind)) }
    }

    private fun needed(kind: SitePerms.Kind): Array<String> = when (kind) {
        SitePerms.Kind.CAMERA -> arrayOf(Manifest.permission.CAMERA)
        SitePerms.Kind.MICROPHONE -> arrayOf(Manifest.permission.RECORD_AUDIO)
        SitePerms.Kind.LOCATION -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        SitePerms.Kind.NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()
        SitePerms.Kind.CLIPBOARD_READ, SitePerms.Kind.MIDI, SitePerms.Kind.PROTECTED_MEDIA -> emptyArray()
    }

    /** Approximate location is enough; the others have a single permission. */
    fun held(kind: SitePerms.Kind): Boolean = needed(kind).let { all ->
        all.isEmpty() || all.any { ContextCompat.checkSelfPermission(activity, it) == PackageManager.PERMISSION_GRANTED }
    }

    /** Set when Android no longer asks; the activity shows [SettingsOffer]. */
    var offer by mutableStateOf<SitePerms.Kind?>(null)

    @Composable
    fun SettingsOffer() {
        val kind = offer ?: return
        val label = kind.name.lowercase().replace('_', ' ')
        AppDialog("Allow $label for EverBrowse",
            "It is turned off in Android settings, so sites cannot use it.", "Open settings", {
                offer = null
                runCatching {
                    activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + activity.packageName)))
                }
            }, { offer = null }, dismiss = "Not now")
    }
}

@Composable
fun SitePermissionDialog(host: String, kind: SitePerms.Kind, guest: Boolean, onDismiss: () -> Unit, reply: (Boolean) -> Unit) {
    val what = when (kind) {
        SitePerms.Kind.CAMERA -> "use your camera"
        SitePerms.Kind.MICROPHONE -> "use your microphone"
        SitePerms.Kind.LOCATION -> "know your location"
        SitePerms.Kind.NOTIFICATIONS -> "send you notifications"
        SitePerms.Kind.CLIPBOARD_READ -> "read text from your clipboard"
        SitePerms.Kind.MIDI -> "connect to MIDI devices"
        SitePerms.Kind.PROTECTED_MEDIA -> "play protected (DRM) media"
    }
    val note = if (guest) "This choice applies only to this guest session and is not saved."
        else "You can change this later in Settings, under Site permissions."
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Allow $host to $what?") },
        text = { Text(note) },
        confirmButton = { Button(onClick = { reply(true) }) { Text("Allow") } },
        dismissButton = { TextButton(onClick = { reply(false) }) { Text("Block") } })
}
