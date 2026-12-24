package dev.loklifay.sieva.ui.screens.results

import android.app.Activity
import android.content.res.Resources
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import com.composables.icons.lucide.R as LucideR
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.R
import dev.loklifay.sieva.scan.ConfirmResult
import dev.loklifay.sieva.scan.DeleteEnd
import dev.loklifay.sieva.scan.DeletionState
import dev.loklifay.sieva.scan.ScanState
import dev.loklifay.sieva.scan.isActive
import dev.loklifay.sieva.scan.SelectionSummary
import dev.loklifay.sieva.scan.selectionSummary
import dev.loklifay.sieva.ui.components.ActionSheet
import dev.loklifay.sieva.ui.components.BackButton
import dev.loklifay.sieva.ui.components.DropInaccessibleOnResume
import dev.loklifay.sieva.ui.components.groupCardItems
import dev.loklifay.sieva.ui.components.labelRes
import dev.loklifay.sieva.ui.components.mirroredInRtl
import dev.loklifay.sieva.ui.components.SheetAction
import dev.loklifay.sieva.ui.components.SievaSnackbar
import dev.loklifay.sieva.ui.components.SlidingSegmentedControl
import dev.loklifay.sieva.ui.theme.Radius
import dev.loklifay.sieva.ui.theme.sieva
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.util.formatBytes
import dev.loklifay.sieva.util.SievaLog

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
    val deletion by viewModel.deletionState.collectAsStateWithLifecycle()
    val snackbarHost = remember { SnackbarHostState() }

    val deletionActions = remember(viewModel) {
        DeletionActions(
            markLaunched = viewModel::markLaunched,
            onSystemResult = viewModel::onSystemResult,
            onPermissionResult = viewModel::onPermissionResult,
            retry = viewModel::retryDelete,
            deleteDeferred = viewModel::deleteDeferred,
            dismiss = viewModel::dismissDeletion,
        )
    }
    DeletionEffects(deletion, deletionActions, snackbarHost)
    DropInaccessibleOnResume(viewModel::dropInaccessible)

    val exclusionsUnsaved by viewModel.exclusionsUnsaved.collectAsStateWithLifecycle()
    val deletionIdle = deletion == DeletionState.Idle
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Waits for an idle deletion: a new snackbar would dismiss a deletion message and its Retry.
    LaunchedEffect(exclusionsUnsaved, deletionIdle) {
        if (!exclusionsUnsaved || !deletionIdle) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            do {
                val acted = snackbarHost.offer(
                    context.getString(R.string.exclusions_not_saved),
                    context.getString(R.string.action_retry),
                )
                if (!acted) viewModel.dismissExclusionsUnsaved()
            } while (acted && !viewModel.retrySaveExclusions())
        }
    }

    val done = state as? ScanState.Done
    val hasResults = done != null
    val currentOnBack by rememberUpdatedState(onBack)
    // A screen restored after process death has no results to show.
    LaunchedEffect(hasResults) {
        if (!hasResults) lifecycle.withResumed { currentOnBack() }
    }

    val allGroups = done?.groups.orEmpty()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val kinds = remember(allGroups) { kindsOf(allGroups) }
    val shownKind = remember(allGroups, filter) { shownKind(allGroups, filter) }
    val groups = remember(allGroups, shownKind) { allGroups.filter { shownKind == null || it.kind == shownKind } }
    val skipped = done?.skipped.orEmpty()

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            TopBar(
                groups = groups,
                skipped = skipped,
                onBack = onBack,
                onKeepNewestAll = { viewModel.keepNewestAllGroups(shownKind) },
                onKeepOldestAll = { viewModel.keepOldestAllGroups(shownKind) },
            )

            if (kinds.size > 1) {
                KindFilter(
                    kinds = kinds,
                    selected = shownKind,
                    onSelect = viewModel::setFilter,
                    modifier = Modifier.padding(horizontal = Spacing.lg),
                )
            }

            // The snackbar outlives the last group: a deletion that empties the results still reports here.
            Box(Modifier.weight(1f)) {
                if (hasResults && groups.isEmpty()) {
                    EmptyState(skippedCount = skipped.size, onRescan = onRescan, modifier = Modifier.fillMaxSize())
                } else {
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
                }
                SnackbarHost(snackbarHost, Modifier.align(Alignment.BottomCenter)) { SievaSnackbar(it) }
            }

            if (groups.isNotEmpty()) {
                val summary = remember(groups, selected) { selectionSummary(groups, selected) }
                ActionBar(
                    selectedCount = summary.count,
                    selectedBytes = summary.bytes,
                    permanent = permanent,
                    onPermanentChange = viewModel::setPermanent.takeIf { viewModel.trashSupported },
                    onSelectAllButBest = { viewModel.selectAllButBest(shownKind) },
                    onClear = { viewModel.clearSelection(shownKind) },
                    deleteEnabled = !deletion.isActive,
                    checking = deletion as? DeletionState.Checking,
                    onStopCheck = viewModel::dismissDeletion,
                    onDelete = { viewModel.requestDelete(shownKind) },
                )
            }
        }
    }

    when (val asking = deletion) {
        is DeletionState.Confirming -> DeleteConfirmDialog(
            count = asking.summary.count,
            body = confirmText(asking.summary, asking.permanent),
            onConfirm = { viewModel.confirmDelete(asking.session) },
            onDismiss = { viewModel.dismissDeletion(asking.session) },
        )
        is DeletionState.ConfirmingRedacted -> DeleteConfirmDialog(
            count = asking.count,
            body = pluralStringResource(R.plurals.delete_confirm_redacted, asking.redacted, asking.redacted),
            onConfirm = { viewModel.confirmRedacted(asking.session) },
            onDismiss = { viewModel.dismissDeletion(asking.session) },
        )
        else -> Unit
    }
}

/**
 * Carries out what [deletion] asks of the screen: system dialogs, the write permission and messages. Each starts
 * only while the screen is resumed, and the step it answers is saved so a recreated Activity still matches it.
 */
@Composable
private fun DeletionEffects(deletion: DeletionState, actions: DeletionActions, snackbarHost: SnackbarHostState) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // (session, step) of the launched dialog or prompt whose result is still due.
    var launched by rememberSaveable { mutableStateOf<LongArray?>(null) }

    fun takeLaunched(): LongArray? = launched.also {
        launched = null
        if (it == null) SievaLog.w("a deletion result arrived with no launched step")
    }

    val deleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val step = takeLaunched() ?: return@rememberLauncherForActivityResult
        val outcome = when {
            result.resultCode == Activity.RESULT_OK -> ConfirmResult.CONFIRMED
            // The contract reports a dialog that could not open as a cancel carrying the exception.
            result.data?.hasExtra(ActivityResultContracts.StartIntentSenderForResult.EXTRA_SEND_INTENT_EXCEPTION) ==
                true -> ConfirmResult.FAILED_TO_OPEN
            else -> ConfirmResult.CANCELLED
        }
        actions.onSystemResult(step[0], step[1], outcome)
    }

    // Android 8-9: the OS grants the write permission silently when reading is already allowed.
    val writeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val step = takeLaunched() ?: return@rememberLauncherForActivityResult
        actions.onPermissionResult(step[0], step[1], granted)
    }

    LaunchedEffect(deletion) {
        when (deletion) {
            is DeletionState.AwaitingSystem -> if (deletion.launched) {
                // A launch this screen did not record cannot deliver its result here.
                if (!launched.matches(deletion.session, deletion.step)) {
                    actions.onSystemResult(deletion.session, deletion.step, ConfirmResult.CANCELLED)
                }
            } else {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    if (actions.markLaunched(deletion.session, deletion.step)) {
                        launched = longArrayOf(deletion.session, deletion.step)
                        deleteLauncher.launch(IntentSenderRequest.Builder(deletion.intentSender).build())
                    }
                }
            }
            is DeletionState.AwaitingPermission -> if (deletion.launched) {
                if (!launched.matches(deletion.session, deletion.step)) {
                    actions.onPermissionResult(deletion.session, deletion.step, false)
                }
            } else {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    if (actions.markLaunched(deletion.session, deletion.step)) {
                        launched = longArrayOf(deletion.session, deletion.step)
                        writeLauncher.launch(deletion.permission)
                    }
                }
            }
            is DeletionState.Failed -> lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val acted = snackbarHost.offer(
                    failureText(context.resources, deletion),
                    context.getString(R.string.action_retry),
                )
                if (acted) actions.retry(deletion.session) else actions.dismiss(deletion.session)
            }
            is DeletionState.Deferred -> lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val resources = context.resources
                val acted = snackbarHost.offer(
                    resources.getQuantityString(R.plurals.delete_more_pending, deletion.total, deletion.total),
                    resources.getQuantityString(R.plurals.delete_more_action, deletion.next, deletion.next),
                )
                if (acted) actions.deleteDeferred(deletion.session) else actions.dismiss(deletion.session)
            }
            is DeletionState.Kept -> lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                snackbarHost.offer(
                    context.resources.getQuantityString(R.plurals.delete_kept, deletion.count, deletion.count),
                )
                actions.dismiss(deletion.session)
            }
            DeletionState.Idle, is DeletionState.Confirming, is DeletionState.ConfirmingRedacted,
            is DeletionState.Working, is DeletionState.Checking -> Unit
        }
    }
}

internal fun failureText(resources: Resources, failed: DeletionState.Failed): String {
    val refused = failed.remaining - failed.unreadable
    val cause = when (failed.end) {
        DeleteEnd.REFUSED -> resources.getQuantityString(R.plurals.delete_refused, refused, refused)
        DeleteEnd.UNREADABLE -> null
        else -> resources.getString(R.string.delete_failed)
    }
    val unreadable = failed.unreadable.takeIf { it > 0 }
        ?.let { resources.getQuantityString(R.plurals.delete_unreadable, it, it) }
    return listOfNotNull(cause, unreadable).joinToString(" ")
}

/** What [DeletionEffects] reports back, each call keyed by session and step. */
private class DeletionActions(
    val markLaunched: (Long, Long) -> Boolean,
    val onSystemResult: (Long, Long, ConfirmResult) -> Unit,
    val onPermissionResult: (Long, Long, Boolean) -> Unit,
    val retry: (Long) -> Unit,
    val deleteDeferred: (Long) -> Unit,
    val dismiss: (Long) -> Unit,
)

private fun LongArray?.matches(session: Long, step: Long): Boolean =
    this != null && this[0] == session && this[1] == step

/** Replaces any other snackbar. Returns true when [action] was tapped. */
private suspend fun SnackbarHostState.offer(message: String, action: String? = null): Boolean {
    currentSnackbarData?.dismiss()
    return showSnackbar(message, actionLabel = action, duration = SnackbarDuration.Long) ==
        SnackbarResult.ActionPerformed
}

@Composable
private fun TopBar(
    groups: List<DuplicateGroup>,
    skipped: List<MediaItem>,
    onBack: () -> Unit,
    onKeepNewestAll: () -> Unit,
    onKeepOldestAll: () -> Unit,
) {
    val context = LocalContext.current
    val duplicates = groups.sumOf { it.items.size - 1 }
    val reclaimable = groups.sumOf { it.reclaimableBytes }
    var bulkMenu by remember { mutableStateOf(false) }
    var skippedSheet by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.sm, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(onBack)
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
internal fun EmptyState(skippedCount: Int, onRescan: () -> Unit, modifier: Modifier = Modifier) {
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
        val body = if (skippedCount > 0) R.string.results_empty_body_incomplete else R.string.results_empty_body
        Text(
            stringResource(body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.sm),
        )
        Spacer(Modifier.height(Spacing.xl))
        Button(onClick = onRescan, shape = RoundedCornerShape(Radius.xl)) {
            Icon(
                painterResource(LucideR.drawable.lucide_ic_scan_search),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(Spacing.sm))
            Text(stringResource(R.string.results_rescan))
        }
    }
}

/** Bulk actions follow the filter. */
@Composable
private fun KindFilter(
    kinds: List<MediaKind>,
    selected: MediaKind?,
    onSelect: (MediaKind?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = listOf<MediaKind?>(null) + kinds
    SlidingSegmentedControl(
        options = options.map { stringResource(it?.labelRes() ?: R.string.results_filter_all) },
        selectedIndex = options.indexOf(selected),
        onSelect = { onSelect(options[it]) },
        modifier = modifier,
    )
}

@Composable
internal fun ActionBar(
    selectedCount: Int,
    selectedBytes: Long,
    permanent: Boolean,
    onPermanentChange: ((Boolean) -> Unit)?,
    onSelectAllButBest: () -> Unit,
    onClear: () -> Unit,
    deleteEnabled: Boolean,
    checking: DeletionState.Checking?,
    onStopCheck: (Long) -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val sieva = MaterialTheme.sieva
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        HorizontalDivider(color = sieva.border)
        Column(Modifier.padding(Spacing.md)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(
                onClick = onSelectAllButBest,
                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                shape = RoundedCornerShape(Radius.pill),
            ) {
                Icon(
                    painterResource(LucideR.drawable.lucide_ic_list_checks),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(Spacing.sm))
                Text(stringResource(R.string.select_all_duplicates), style = MaterialTheme.typography.labelLarge)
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
        if (checking != null) {
            CheckProgress(checking.progress, onStop = { onStopCheck(checking.session) })
            return@Column
        }
        Button(
            onClick = onDelete,
            enabled = selectedCount > 0 && deleteEnabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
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

/** Replaces the delete button while identical copies are compared. */
@Composable
private fun CheckProgress(progress: Float, onStop: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.delete_checking, (progress * PERCENT).toInt()),
                style = MaterialTheme.typography.labelLarge,
            )
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.xs),
                trackColor = MaterialTheme.sieva.surfaceSunken,
            )
        }
        Spacer(Modifier.size(Spacing.md))
        TextButton(onClick = onStop) { Text(stringResource(R.string.action_cancel)) }
    }
}

private const val PERCENT = 100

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
private fun confirmText(summary: SelectionSummary, permanent: Boolean): String {
    val count = summary.count
    val sizeText = formatBytes(LocalContext.current, summary.bytes)
    val wipedGroups = summary.wipedGroups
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
    return if (wipeText != null) "$mainText\n\n$wipeText" else mainText
}

@Composable
private fun DeleteConfirmDialog(count: Int, body: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val sieva = MaterialTheme.sieva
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
