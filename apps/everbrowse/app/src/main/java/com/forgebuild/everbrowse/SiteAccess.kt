package com.forgebuild.everbrowse

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
import com.forgebuild.everbrowse.ui.AppDialog
import androidx.core.content.ContextCompat
import com.forgebuild.everbrowse.core.SitePerms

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
        if (!ok && needed(wait.kind).none(activity::shouldShowRequestPermissionRationale)) offer = wait.kind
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
        SitePerms.Kind.NOTIFICATIONS -> emptyArray()
    }

    /** Approximate location is enough; the others have a single permission. */
    private fun held(kind: SitePerms.Kind) = needed(kind).let { all ->
        all.isEmpty() || all.any { ContextCompat.checkSelfPermission(activity, it) == PackageManager.PERMISSION_GRANTED }
    }

    /** Set when Android no longer asks; the activity shows [SettingsOffer]. */
    var offer by mutableStateOf<SitePerms.Kind?>(null)

    @Composable
    fun SettingsOffer() {
        val kind = offer ?: return
        AppDialog("Allow ${kind.name.lowercase()} for EverBrowse",
            "It is turned off in Android settings, so sites cannot use it.", "Open settings", {
                offer = null
                runCatching {
                    activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + activity.packageName)))
                }
            }, { offer = null }, dismiss = "Not now")
    }
}

@Composable
fun SitePermissionDialog(host: String, kind: SitePerms.Kind, onDismiss: () -> Unit, reply: (Boolean) -> Unit) {
    val what = when (kind) {
        SitePerms.Kind.CAMERA -> "use your camera"
        SitePerms.Kind.MICROPHONE -> "use your microphone"
        SitePerms.Kind.LOCATION -> "know your location"
        SitePerms.Kind.NOTIFICATIONS -> "send you notifications"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Allow $host to $what?") },
        text = { Text("You can change this later in Settings, under Site permissions.") },
        confirmButton = { Button(onClick = { reply(true) }) { Text("Allow") } },
        dismissButton = { TextButton(onClick = { reply(false) }) { Text("Block") } })
}
