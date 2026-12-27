package com.forgebuild.everbrowse

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import com.forgebuild.engine.ui.icons.EngineIcons
import com.forgebuild.everbrowse.ui.Group
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp

/**
 * Data payload describing the long-pressed web element (link, image, or image with link).
 */
data class WebContextMenuTarget(
    val type: Int,
    val linkUrl: String? = null,
    val imageUrl: String? = null,
    val titleOrText: String? = null
) {
    val isImage: Boolean
        get() = type == WebView.HitTestResult.IMAGE_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE

    val isLink: Boolean
        get() = type == WebView.HitTestResult.SRC_ANCHOR_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE

    val displayTitle: String
        get() = when {
            !titleOrText.isNullOrBlank() -> titleOrText
            !linkUrl.isNullOrBlank() -> linkUrl
            !imageUrl.isNullOrBlank() -> imageUrl
            else -> "Web Item"
        }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebContextMenuSheet(
    target: WebContextMenuTarget,
    onDismiss: () -> Unit,
    onOpenInNewTab: (String) -> Unit,
    onOpenInBackgroundTab: (String) -> Unit,
    onDownloadImage: (String) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
        onDismiss()
    }

    fun shareText(text: String, title: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(Intent.createChooser(intent, title))
        onDismiss()
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text(if (target.isImage && target.isLink) "Picture link" else if (target.isImage) "Picture" else "Link",
                    style = MaterialTheme.typography.titleMedium)
                Text(target.displayTitle, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val link = target.linkUrl
            if (target.isLink && !link.isNullOrBlank()) Group {
                ContextMenuItem(EngineIcons.Add, "Open in new tab") { onOpenInNewTab(link); onDismiss() }
                ContextMenuItem(EngineIcons.Tabs, "Open in background tab") { onOpenInBackgroundTab(link); onDismiss() }
                ContextMenuItem(Glyphs.Copy, "Copy link") { copyToClipboard("Link", link) }
                ContextMenuItem(Glyphs.Share, "Share link") { shareText(link, "Share link") }
            }
            val picture = target.imageUrl
            if (target.isImage && !picture.isNullOrBlank()) Group {
                ContextMenuItem(EngineIcons.Download, "Download picture") { onDownloadImage(picture); onDismiss() }
                ContextMenuItem(Glyphs.Picture, "Open picture in new tab") { onOpenInNewTab(picture); onDismiss() }
                ContextMenuItem(Glyphs.Copy, "Copy picture link") { copyToClipboard("Picture link", picture) }
                ContextMenuItem(Glyphs.Share, "Share picture link") { shareText(picture, "Share picture link") }
            }
        }
    }
}

@Composable
private fun ContextMenuItem(icon: ImageVector, title: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Text(title, style = MaterialTheme.typography.bodyLarge)
    }
}
