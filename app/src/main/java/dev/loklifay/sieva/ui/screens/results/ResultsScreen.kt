package dev.loklifay.sieva.ui.screens.results

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.IntentSenderRequest
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.composables.icons.lucide.R as LucideR
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.R
import dev.loklifay.sieva.scan.ConfirmResult
import dev.loklifay.sieva.scan.ScanState
import dev.loklifay.sieva.scan.SelectionSummary
import dev.loklifay.sieva.scan.selectionSummary
import dev.loklifay.sieva.ui.components.ActionSheet
import dev.loklifay.sieva.ui.components.groupCardItems
import dev.loklifay.sieva.ui.components.mirroredInRtl
import dev.loklifay.sieva.ui.components.SheetAction
import dev.loklifay.sieva.ui.components.SievaSnackbar
import dev.loklifay.sieva.ui.components.SlidingSegmentedControl
import dev.loklifay.sieva.ui.theme.Radius
import dev.loklifay.sieva.ui.theme.sieva
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.util.formatBytes
import dev.loklifay.sieva.util.GalleryPermission
import kotlinx.coroutines.launch

@Composable
fun ResultsScreen(
    onOpenGroup: (Int, Long?) -> Unit,
    onRescan: () -> Unit,
    onBack: () -> Unit,
    viewModel: ResultsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val selected by viewModel.selected.collectAsStateWithLifecycle()
    val permanent by viewModel.permanent.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var pendingDelete by remember { mutableStateOf<SelectionSummary?>(null) }
    val snackbarHost = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val deleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        viewModel.onSystemResult(
            when {
                result.resultCode == Activity.RESULT_OK -> ConfirmResult.CONFIRMED
                // The contract reports a dialog that could not open as a cancel carrying the exception.
                result.data?.hasExtra(ActivityResultContracts.StartIntentSenderForResult.EXTRA_SEND_INTENT_EXCEPTION) ==
                    true -> ConfirmResult.FAILED_TO_OPEN
                else -> ConfirmResult.CANCELLED
            },
        )
    }

    // Android 8-9: the write grant is requested here. The OS grants it silently when reading is already allowed.
    var awaitingWrite by remember { mutableStateOf<SelectionSummary?>(null) }
    val writeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val pending = awaitingWrite
        awaitingWrite = null
        if (granted && pending != null) viewModel.delete(pending)
    }

    // The confirmed snapshot and a retry from the snackbar both start here, behind the same write check.
    fun startDelete(summary: SelectionSummary) {
        val missing = GalleryPermission.missingForDelete(context)
        if (missing == null) {
            viewModel.delete(summary)
        } else {
            awaitingWrite = summary
            writeLauncher.launch(missing)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ResultsEvent.LaunchConfirm ->
                    deleteLauncher.launch(IntentSenderRequest.Builder(event.intentSender).build())
                is ResultsEvent.DeleteFailed -> scope.launch {
                    snackbarHost.currentSnackbarData?.dismiss()
                    val result = snackbarHost.showSnackbar(
                        message = context.getString(R.string.delete_failed),
                        actionLabel = event.retry?.let { context.getString(R.string.action_retry) },
                        duration = SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) event.retry?.let(::startDelete)
                }
            }
        }
    }

    val done = state as? ScanState.Done
    val groups = done?.groups.orEmpty()
    val skipped = done?.skipped.orEmpty()

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            TopBar(
                groups = groups,
                skipped = skipped,
                onBack = onBack,
                onKeepNewestAll = viewModel::keepNewestAllGroups,
                onKeepOldestAll = viewModel::keepOldestAllGroups,
            )

            if (groups.isEmpty()) {
                EmptyState(onRescan = onRescan, modifier = Modifier.weight(1f))
            } else {
                Box(Modifier.weight(1f)) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(Spacing.lg),
                ) {
                    groups.forEachIndexed { index, group ->
                        groupCardItems(
                            group = group,
                            selectedIds = selected,
                            onToggle = viewModel::toggle,
                            onOpen = onOpenGroup,
                            onKeepNewest = { viewModel.keepNewest(group.id) },
                            onKeepOldest = { viewModel.keepOldest(group.id) },
                            onHide = { viewModel.hideGroup(group.id) },
                            onNotDuplicate = { imageId -> viewModel.notDuplicate(group.id, imageId) },
                            spacedFromPrevious = index > 0,
                        )
                    }
                }
                SnackbarHost(snackbarHost, Modifier.align(Alignment.BottomCenter)) { SievaSnackbar(it) }
                }

                val summary = remember(groups, selected) { selectionSummary(groups, selected) }
                ActionBar(
                    selectedCount = summary.count,
                    selectedBytes = summary.bytes,
                    permanent = permanent,
                    onPermanentChange = viewModel::setPermanent.takeIf { viewModel.trashSupported },
                    onSelectAllButBest = viewModel::selectAllButBest,
                    onClear = viewModel::clearSelection,
                    onDelete = { pendingDelete = viewModel.deletionSummary() },
                )
            }
        }
    }

    pendingDelete?.let { summary ->
        DeleteConfirmDialog(
            count = summary.count,
            sizeText = formatBytes(context, summary.bytes),
            permanent = permanent || !viewModel.trashSupported,
            wipedGroups = summary.wipedGroups,
            onConfirm = {
                pendingDelete = null
                startDelete(summary)
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
private fun TopBar(
    groups: List<DuplicateGroup>,
    skipped: List<GalleryImage>,
    onBack: () -> Unit,
    onKeepNewestAll: () -> Unit,
    onKeepOldestAll: () -> Unit,
) {
    val context = LocalContext.current
    val duplicates = groups.sumOf { it.images.size - 1 }
    val reclaimable = groups.sumOf { it.reclaimableBytes }
    var bulkMenu by remember { mutableStateOf(false) }
    var skippedSheet by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.sm, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                painterResource(LucideR.drawable.lucide_ic_arrow_left),
                contentDescription = stringResource(R.string.action_back),
                modifier = Modifier.mirroredInRtl(),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.results_title), style = MaterialTheme.typography.titleLarge)
            if (groups.isNotEmpty()) {
                Text(
                    stringResource(
                        R.string.results_summary,
                        pluralStringResource(R.plurals.results_groups, groups.size, groups.size),
                        pluralStringResource(R.plurals.results_duplicates, duplicates, duplicates),
                        formatBytes(context, reclaimable),
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (skipped.isNotEmpty()) {
                SkippedLine(count = skipped.size, onClick = { skippedSheet = true })
            }
        }
        if (groups.isNotEmpty()) {
            IconButton(onClick = { bulkMenu = true }) {
                Icon(
                    painterResource(LucideR.drawable.lucide_ic_ellipsis_vertical),
                    contentDescription = stringResource(R.string.action_more),
                )
            }
        }
    }

    if (skippedSheet) {
        SkippedFilesSheet(images = skipped, onDismiss = { skippedSheet = false })
    }

    if (bulkMenu) {
        ActionSheet(
            title = stringResource(R.string.results_bulk_title),
            onDismiss = { bulkMenu = false },
            actions = listOf(
                SheetAction(LucideR.drawable.lucide_ic_clock_arrow_up, stringResource(R.string.bulk_keep_newest)) {
                    onKeepNewestAll()
                },
                SheetAction(LucideR.drawable.lucide_ic_clock_arrow_down, stringResource(R.string.bulk_keep_oldest)) {
                    onKeepOldestAll()
                },
            ),
        )
    }
}

@Composable
private fun EmptyState(onRescan: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painterResource(LucideR.drawable.lucide_ic_circle_check),
            contentDescription = null,
            tint = MaterialTheme.sieva.success,
            modifier = Modifier.height(40.dp),
        )
        Spacer(Modifier.height(Spacing.lg))
        Text(
            stringResource(R.string.results_empty_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Text(
            stringResource(R.string.results_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.sm),
        )
        Spacer(Modifier.height(Spacing.xl))
        Button(onClick = onRescan, shape = RoundedCornerShape(Radius.xl)) {
            Icon(
                painterResource(LucideR.drawable.lucide_ic_refresh_cw),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(Spacing.sm))
            Text(stringResource(R.string.results_rescan))
        }
    }
}

@Composable
private fun ActionBar(
    selectedCount: Int,
    selectedBytes: Long,
    permanent: Boolean,
    onPermanentChange: ((Boolean) -> Unit)?,
    onSelectAllButBest: () -> Unit,
    onClear: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val sieva = MaterialTheme.sieva
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        HorizontalDivider(color = sieva.border)
        Column(Modifier.padding(Spacing.md)) {
        Row(
            Modifier.fillMaxWidth().height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(
                onClick = onSelectAllButBest,
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(Radius.pill),
            ) {
                Icon(
                    painterResource(LucideR.drawable.lucide_ic_list_checks),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(Spacing.sm))
                Text(
                    stringResource(R.string.select_all_duplicates),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
            }
            // The gap lives inside the animated child, so it collapses with it — no width snap on clear.
            AnimatedVisibility(
                visible = selectedCount > 0,
                enter = fadeIn() + expandHorizontally(),
                exit = fadeOut() + shrinkHorizontally(),
            ) {
                IconButton(onClick = onClear, modifier = Modifier.padding(start = Spacing.xs)) {
                    Icon(
                        painterResource(LucideR.drawable.lucide_ic_rotate_ccw),
                        contentDescription = stringResource(R.string.clear_selection),
                    )
                }
            }
        }

        Spacer(Modifier.height(Spacing.sm))
        // No OS trash: deletion is permanent and the dialog says so.
        if (onPermanentChange != null) {
            ModeToggle(permanent = permanent, onChange = onPermanentChange)
            Spacer(Modifier.height(Spacing.sm))
        }
        Button(
            onClick = onDelete,
            enabled = selectedCount > 0,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(Radius.lg),
            colors = ButtonDefaults.buttonColors(
                containerColor = sieva.danger,
                contentColor = Color.White,
            ),
        ) {
            Icon(
                painterResource(deleteModeIcon(permanent)),
                contentDescription = null,
                modifier = Modifier.height(18.dp),
            )
            Spacer(Modifier.padding(horizontal = 4.dp))
            Text(
                if (selectedCount > 0) {
                    pluralStringResource(
                        R.plurals.selected_summary,
                        selectedCount,
                        selectedCount,
                        formatBytes(context, selectedBytes),
                    )
                } else {
                    stringResource(R.string.delete_action)
                },
                style = MaterialTheme.typography.labelLarge,
            )
        }
        }
    }
}

@Composable
private fun ModeToggle(permanent: Boolean, onChange: (Boolean) -> Unit) {
    SlidingSegmentedControl(
        options = listOf(
            stringResource(R.string.delete_mode_trash),
            stringResource(R.string.delete_mode_permanent),
        ),
        iconsRes = listOf(deleteModeIcon(permanent = false), deleteModeIcon(permanent = true)),
        selectedIndex = if (permanent) 1 else 0,
        onSelect = { onChange(it == 1) },
    )
}

/** The glyph of a delete mode, shared by the mode switch and the delete button so the two agree. */
private fun deleteModeIcon(permanent: Boolean): Int =
    if (permanent) LucideR.drawable.lucide_ic_flame else LucideR.drawable.lucide_ic_trash_2

/** The "N files couldn't be read" line. Tapping it lists them. */
@Composable
private fun SkippedLine(count: Int, onClick: () -> Unit) {
    val warning = MaterialTheme.sieva.warning
    Row(
        Modifier
            .clip(RoundedCornerShape(Radius.sm))
            .clickable(onClickLabel = stringResource(R.string.skipped_show), onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            pluralStringResource(R.plurals.results_skipped, count, count),
            style = MaterialTheme.typography.labelMedium,
            color = warning,
        )
        Icon(
            painterResource(LucideR.drawable.lucide_ic_chevron_right),
            contentDescription = null,
            tint = warning,
            modifier = Modifier.size(14.dp).mirroredInRtl(),
        )
    }
}

@Composable
private fun DeleteConfirmDialog(
    count: Int,
    sizeText: String,
    permanent: Boolean,
    wipedGroups: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sieva = MaterialTheme.sieva
    val mainText = if (permanent) {
        pluralStringResource(R.plurals.delete_confirm_permanent, count, count, sizeText)
    } else {
        pluralStringResource(R.plurals.delete_confirm_trash, count, count, sizeText)
    }
    val wipeText = if (wipedGroups > 0) {
        pluralStringResource(R.plurals.delete_confirm_wipe, wipedGroups, wipedGroups)
    } else {
        null
    }
    val body = if (wipeText != null) "$mainText\n\n$wipeText" else mainText
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.delete_confirm_title, count, count)) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.delete_action), color = sieva.danger)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
