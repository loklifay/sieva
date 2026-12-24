package dev.loklifay.sieva.ui.screens.results

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as LucideR
import dev.loklifay.sieva.R
import dev.loklifay.sieva.ui.components.rememberFullSheetState
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.ui.components.mirroredInRtl
import dev.loklifay.sieva.ui.theme.Radius
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.ui.theme.sieva
import dev.loklifay.sieva.util.SievaLog
import kotlinx.coroutines.launch

/** Where a file lives, as the user would look for it: its folder and name. */
internal fun MediaItem.displayPath(): String = relativePath.orEmpty() + displayName

/** The images a scan could not read, by path, with a way to copy the whole list out or open one elsewhere. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SkippedFilesSheet(images: List<MediaItem>, onDismiss: () -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember(images) { mutableStateOf(false) }
    val clipLabel = stringResource(R.string.skipped_title)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberFullSheetState(),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = Spacing.lg)
                .padding(bottom = Spacing.md),
        ) {
            Text(
                clipLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                stringResource(R.string.skipped_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.sieva.textMuted,
                modifier = Modifier.padding(top = Spacing.xs, bottom = Spacing.md),
            )
            FilledTonalButton(
                onClick = {
                    copied = false
                    val text = images.joinToString("\n") { it.displayPath() }
                    scope.launch {
                        try {
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(clipLabel, text)))
                            copied = true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (
                            @Suppress("TooGenericExceptionCaught") // The system may refuse a large or restricted clip.
                            e: Exception,
                        ) {
                            SievaLog.e("Skipped file list could not be copied", e)
                        }
                    }
                },
                shape = RoundedCornerShape(Radius.pill),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    painterResource(if (copied) LucideR.drawable.lucide_ic_check else LucideR.drawable.lucide_ic_copy),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(Spacing.sm))
                Text(stringResource(if (copied) R.string.skipped_copied else R.string.skipped_copy))
            }
            LazyColumn(Modifier.padding(top = Spacing.sm)) {
                items(images, key = { it.id }) { image -> SkippedRow(image) }
            }
        }
    }
}

@Composable
private fun SkippedRow(image: MediaItem) {
    val context = LocalContext.current
    // A path reads left to right in every language. Without this an RTL layout reorders its slashes.
    val pathStyle = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.lg))
            .clickable(onClickLabel = stringResource(R.string.action_open)) { openInViewer(context, image) }
            .padding(horizontal = Spacing.xs, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(LucideR.drawable.lucide_ic_file_x),
            contentDescription = null,
            tint = MaterialTheme.sieva.warning,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.size(Spacing.md))
        Column(Modifier.weight(1f)) {
            Text(
                image.displayName,
                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            image.relativePath?.let { folder ->
                Text(folder, style = pathStyle, color = MaterialTheme.sieva.textMuted)
            }
        }
        Spacer(Modifier.size(Spacing.sm))
        Icon(
            painterResource(LucideR.drawable.lucide_ic_arrow_up_right),
            contentDescription = null,
            tint = MaterialTheme.sieva.textMuted,
            modifier = Modifier.size(16.dp).mirroredInRtl(),
        )
    }
}

private fun MediaKind.mimeType(): String = when (this) {
    MediaKind.PHOTO -> "image/*"
    MediaKind.VIDEO -> "video/*"
    MediaKind.AUDIO -> "audio/*"
}

/** Another app may decode what Sieva could not. The MediaStore content URI carries the read grant. */
internal fun openInViewer(context: Context, image: MediaItem): Boolean {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(Uri.parse(image.uri), image.kind.mimeType())
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
        return true
    } catch (e: ActivityNotFoundException) {
        SievaLog.w("No app can view ${image.displayName}", e)
        // A toast, not a snackbar: the results screen's snackbar host sits under this sheet's window.
        Toast.makeText(context, R.string.skipped_no_viewer, Toast.LENGTH_SHORT).show()
        return false
    }
}
