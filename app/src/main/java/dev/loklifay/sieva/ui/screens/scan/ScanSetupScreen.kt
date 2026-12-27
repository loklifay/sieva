package dev.loklifay.sieva.ui.screens.scan

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.animation.AnimatedVisibility
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil3.compose.AsyncImage
import com.composables.icons.lucide.R as LucideR
import dev.loklifay.sieva.R
import dev.loklifay.sieva.ui.components.rememberFullSheetState
import dev.loklifay.sieva.engine.model.AlbumSelection
import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.engine.model.ScanSettings
import dev.loklifay.sieva.ui.components.OptionCard
import dev.loklifay.sieva.ui.components.Panel
import dev.loklifay.sieva.ui.components.PanelDivider
import dev.loklifay.sieva.ui.components.PanelIconSize
import dev.loklifay.sieva.ui.components.RadioMark
import dev.loklifay.sieva.ui.components.RulerSettingsTile
import dev.loklifay.sieva.ui.components.SlidingSegmentedControl
import dev.loklifay.sieva.ui.components.SwitchRow
import dev.loklifay.sieva.ui.components.albumCoverRequest
import dev.loklifay.sieva.ui.components.iconRes
import dev.loklifay.sieva.ui.components.labelRes
import dev.loklifay.sieva.ui.components.PanelChevron
import dev.loklifay.sieva.ui.theme.Radius
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.ui.theme.sieva
import dev.loklifay.sieva.util.GalleryAccess
import dev.loklifay.sieva.util.GalleryPermission
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanSetupScreen(
    onOpenProgress: () -> Unit,
    onOpenResults: () -> Unit,
    onOpenSettings: (showUpdate: Boolean) -> Unit,
    viewModel: ScanSetupViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    var access by remember { mutableStateOf(accessByKind(context)) }
    val readable = access.filterValues { it != GalleryAccess.NONE }.keys
    // The kind whose switch asked for access, and the one that was refused it.
    var requestedKind by rememberSaveable { mutableStateOf<MediaKind?>(null) }
    var refusedKind by rememberSaveable { mutableStateOf<MediaKind?>(null) }
    var showAlbumSheet by rememberSaveable { mutableStateOf(false) }
    var showMethodSheet by rememberSaveable { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        access = accessByKind(context)
        requestedKind?.let { kind ->
            if (access[kind] == GalleryAccess.NONE) refusedKind = kind else viewModel.setKind(kind, true)
        }
        requestedKind = null
    }

    // Notification permission (Android 13+) is optional: a denial only means no notification.
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }
    fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) access = accessByKind(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val loadedSettings by viewModel.settings.collectAsStateWithLifecycle()
    val lastScan by viewModel.lastScan.collectAsStateWithLifecycle()
    val updateFound by viewModel.updateFound.collectAsStateWithLifecycle()
    val scanRunning = lastScan == LastScan.RUNNING
    val focusManager = LocalFocusManager.current
    var sizeRolling by remember { mutableStateOf(false) }
    var pendingStart by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val startScan = {
        requestNotificationsIfNeeded()
        viewModel.start(readable)
        onOpenProgress()
    }

    val openAppSettings = {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .padding(horizontal = Spacing.lg),
        ) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
            ) {
                Spacer(Modifier.height(Spacing.lg))
                Header(updateFound = updateFound, onOpenSettings = { onOpenSettings(updateFound) })
                Spacer(Modifier.height(Spacing.xl))

                when {
                    readable.isEmpty() -> {
                        val wanted = loadedSettings?.kinds ?: setOf(MediaKind.PHOTO)
                        PermissionGate(
                            kinds = wanted,
                            onGrant = { launcher.launch(GalleryPermission.required(wanted)) },
                            onSettings = openAppSettings,
                        )
                    }
                    else -> {
                        val partial = loadedSettings?.kinds.orEmpty().filterTo(HashSet()) {
                            access[it] == GalleryAccess.PARTIAL
                        }
                        if (partial.isNotEmpty()) {
                            PartialNotice(
                                kinds = partial,
                                onAllowAll = openAppSettings,
                                onSelectMore = { launcher.launch(GalleryPermission.required(partial)) },
                            )
                            Spacer(Modifier.height(Spacing.lg))
                        }
                        loadedSettings?.let { settings ->
                        ScanForm(
                            settings = settings,
                            kinds = settings.kinds intersect readable,
                            onKind = { kind, wanted ->
                                refusedKind = null
                                if (wanted && kind !in readable) {
                                    requestedKind = kind
                                    launcher.launch(GalleryPermission.required(setOf(kind)))
                                } else {
                                    viewModel.setKind(kind, wanted)
                                }
                            },
                            refusedKind = refusedKind?.takeIf { it !in readable },
                            onOpenAppSettings = openAppSettings,
                            onOpenMethod = { showMethodSheet = true },
                            onThreshold = viewModel::setThreshold,
                            onMinSize = viewModel::setMinFileSize,
                            onSizeRolling = { sizeRolling = it },
                            onOpenAlbums = { showAlbumSheet = true },
                        )
                        }
                    }
                }
                Spacer(Modifier.height(Spacing.lg))
            }

            if (readable.isNotEmpty()) {
                Spacer(Modifier.height(Spacing.md))
                LastScanButton(lastScan = lastScan, onOpenResults = onOpenResults, onOpenError = onOpenProgress)
                Button(
                    enabled = scanRunning || loadedSettings?.kinds.orEmpty().any { it in readable },
                    onClick = {
                        when {
                            scanRunning -> onOpenProgress()
                            pendingStart?.isActive == true -> Unit
                            else -> {
                                // Drops focus so a number still being typed is committed before the scan reads it.
                                focusManager.clearFocus(force = true)
                                if (sizeRolling) {
                                    pendingStart = scope.launch {
                                        // A rolling wheel commits its value only once it settles.
                                        snapshotFlow { sizeRolling }.first { !it }
                                        startScan()
                                    }
                                } else {
                                    startScan()
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(Radius.xl),
                ) {
                    Icon(
                        painterResource(LucideR.drawable.lucide_ic_scan_search),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.size(Spacing.sm))
                    Text(
                        stringResource(if (scanRunning) R.string.scan_show_progress else R.string.scan_start),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                Spacer(Modifier.height(Spacing.md))
            }
        }
    }

    val settings = loadedSettings ?: return

    if (showMethodSheet) {
        MethodSheet(
            selected = settings.method,
            onSelect = viewModel::setMethod,
            onDismiss = { showMethodSheet = false },
        )
    }

    if (showAlbumSheet) {
        val albums by viewModel.albums.collectAsStateWithLifecycle()
        val albumKinds = settings.kinds intersect readable
        var albumsRequested by rememberSaveable { mutableStateOf(false) }
        // Reloads on every resume: a changed photo selection leaves the access level the same.
        LaunchedEffect(lifecycleOwner, albumKinds) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.loadAlbums(albumKinds, keepShown = albumsRequested)
                albumsRequested = true
            }
        }
        ModalBottomSheet(
            onDismissRequest = { showAlbumSheet = false },
            sheetState = rememberFullSheetState(),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            AlbumSheet(
                albums = albums,
                selection = settings.albums,
                onMode = viewModel::setAlbumMode,
                onToggle = viewModel::toggleBucket,
                onClear = viewModel::clearAlbums,
                onDone = { showAlbumSheet = false },
            )
        }
    }
}

/** Keeps a finished scan reachable from the home screen: its results, or its error with a retry. */
@Composable
private fun LastScanButton(lastScan: LastScan, onOpenResults: () -> Unit, onOpenError: () -> Unit) {
    val (label, onClick) = when (lastScan) {
        LastScan.DONE -> R.string.scan_show_results to onOpenResults
        LastScan.ERROR -> R.string.scan_show_error to onOpenError
        LastScan.IDLE, LastScan.RUNNING -> return
    }
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm).height(50.dp),
        shape = RoundedCornerShape(Radius.xl),
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Header(updateFound: Boolean, onOpenSettings: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Sieva",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.sieva.textMuted,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onOpenSettings) {
                Box {
                    Icon(
                        painterResource(LucideR.drawable.lucide_ic_settings),
                        contentDescription = stringResource(
                            if (updateFound) R.string.settings_title_update else R.string.settings_title,
                        ),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                    if (updateFound) UpdateDot(Modifier.align(Alignment.TopEnd))
                }
            }
        }
        Text(
            stringResource(R.string.scan_title),
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.padding(top = Spacing.lg),
        )
        Text(
            stringResource(R.string.scan_subtitle),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.sieva.textMuted,
            modifier = Modifier.padding(top = Spacing.sm),
        )
    }
}

@Composable
private fun UpdateDot(modifier: Modifier = Modifier) {
    Box(
        modifier
            .offset(x = 3.dp, y = (-3).dp)
            .size(12.dp)
            .background(MaterialTheme.colorScheme.background, CircleShape)
            .padding(2.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape),
    )
}

/** Every parameter in one card: rows that open a sheet, the threshold ruler and the size wheels inline. */
@Composable
private fun ScanForm(
    settings: ScanSettings,
    kinds: Set<MediaKind>,
    onKind: (MediaKind, Boolean) -> Unit,
    refusedKind: MediaKind?,
    onOpenAppSettings: () -> Unit,
    onOpenMethod: () -> Unit,
    onThreshold: (Int) -> Unit,
    onMinSize: (Long) -> Unit,
    onSizeRolling: (Boolean) -> Unit,
    onOpenAlbums: () -> Unit,
) {
    val resources = LocalContext.current.resources
    Panel {
        MediaKind.entries.forEach { kind ->
            SwitchRow(
                title = stringResource(kind.labelRes()),
                hint = stringResource(R.string.kind_audio_hint).takeIf { kind == MediaKind.AUDIO },
                iconRes = kind.iconRes(),
                checked = kind in kinds,
                // The last kind cannot be turned off.
                enabled = kinds != setOf(kind),
                onCheckedChange = { onKind(kind, it) },
            )
            if (kind == refusedKind) RefusedNotice(onOpenAppSettings)
            PanelDivider()
        }
        ValueRow(
            iconRes = settings.method.iconRes(),
            title = stringResource(R.string.scan_method),
            value = stringResource(settings.method.titleRes()),
            onClick = onOpenMethod,
        )
        AnimatedVisibility(visible = settings.method != HashMethod.EXACT) {
            Column {
                PanelDivider()
                RulerSettingsTile(
                    title = stringResource(R.string.scan_threshold),
                    iconRes = LucideR.drawable.lucide_ic_sliders_horizontal,
                    range = ScanSettings.MIN_THRESHOLD..ScanSettings.MAX_THRESHOLD,
                    value = settings.similarityThreshold,
                    onValueChange = onThreshold,
                    valueText = { resources.getString(R.string.scan_threshold_value, it) },
                    majorEvery = THRESHOLD_MAJOR,
                    modifier = Modifier.padding(
                        start = Spacing.lg,
                        end = Spacing.lg,
                        top = Spacing.md,
                        bottom = Spacing.sm,
                    ),
                )
            }
        }
        PanelDivider()
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = Spacing.lg, end = Spacing.md, top = Spacing.xs, bottom = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(LucideR.drawable.lucide_ic_scale),
                contentDescription = null,
                tint = MaterialTheme.sieva.textMuted,
                modifier = Modifier.size(PanelIconSize),
            )
            Spacer(Modifier.size(Spacing.md))
            Text(
                stringResource(R.string.scan_min_size),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.size(Spacing.md))
            MinSizePicker(bytes = settings.minFileSizeBytes, onChange = onMinSize, onRollingChange = onSizeRolling)
        }
        PanelDivider()
        ValueRow(
            iconRes = LucideR.drawable.lucide_ic_folder,
            title = stringResource(R.string.scan_albums),
            value = albumSummary(settings.albums),
            onClick = onOpenAlbums,
        )
    }
}

/** Android stops asking for a permission after the second refusal. */
@Composable
private fun RefusedNotice(onOpenAppSettings: () -> Unit) {
    Column(
        Modifier.padding(start = Spacing.lg + PanelIconSize + Spacing.md, end = Spacing.lg, bottom = Spacing.sm),
    ) {
        Text(
            stringResource(R.string.kind_refused),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.sieva.warning,
        )
        TextButton(onClick = onOpenAppSettings, contentPadding = PaddingValues(0.dp)) {
            Text(stringResource(R.string.permission_settings))
        }
    }
}

@Composable
private fun albumSummary(selection: AlbumSelection): String = when {
    !selection.isActive -> stringResource(R.string.scan_albums_all)
    selection.mode == AlbumSelection.Mode.EXCLUDE ->
        pluralStringResource(R.plurals.scan_albums_excluded, selection.buckets.size, selection.buckets.size)
    else -> pluralStringResource(R.plurals.scan_albums_included, selection.buckets.size, selection.buckets.size)
}

/** A row of the parameters card: the parameter's name small, its value below, a chevron to change it. */
@Composable
private fun ValueRow(iconRes: Int, title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.lg, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = null,
            tint = MaterialTheme.sieva.textMuted,
            modifier = Modifier.size(PanelIconSize),
        )
        Spacer(Modifier.size(Spacing.md))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.sieva.textMuted)
            Text(value, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 2.dp))
        }
        PanelChevron()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MethodSheet(selected: HashMethod, onSelect: (HashMethod) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberFullSheetState(),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .selectableGroup()
                .padding(horizontal = Spacing.lg)
                .padding(bottom = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text(
                stringResource(R.string.scan_method),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = Spacing.xxs, bottom = Spacing.xs),
            )
            HashMethod.entries.forEach { method ->
                OptionCard(
                    title = stringResource(method.titleRes()),
                    hint = stringResource(method.hintRes()),
                    selected = method == selected,
                    leadingIconRes = method.iconRes(),
                    onClick = {
                        onSelect(method)
                        onDismiss()
                    },
                )
            }
        }
    }
}

@Composable
private fun AlbumSheet(
    albums: List<GalleryAlbum>?,
    selection: AlbumSelection,
    onMode: (AlbumSelection.Mode) -> Unit,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
    onDone: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg).padding(bottom = Spacing.lg)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.albums_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            if (selection.isActive) {
                TextButton(onClick = onClear) { Text(stringResource(R.string.albums_clear)) }
            }
        }
        Spacer(Modifier.height(Spacing.md))
        SlidingSegmentedControl(
            options = listOf(
                stringResource(R.string.albums_mode_include),
                stringResource(R.string.albums_mode_exclude),
            ),
            selectedIndex = if (selection.mode == AlbumSelection.Mode.EXCLUDE) 1 else 0,
            onSelect = { onMode(if (it == 0) AlbumSelection.Mode.INCLUDE else AlbumSelection.Mode.EXCLUDE) },
            enabled = selection.buckets.isNotEmpty(),
        )
        Spacer(Modifier.height(Spacing.md))
        AlbumList(albums = albums, selection = selection, onToggle = onToggle)
        Spacer(Modifier.height(Spacing.md))
        Button(
            onClick = onDone,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(Radius.xl),
        ) {
            Text(stringResource(R.string.albums_done), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun AlbumList(albums: List<GalleryAlbum>?, selection: AlbumSelection, onToggle: (String) -> Unit) {
    when {
        albums == null -> Box(
            Modifier.fillMaxWidth().padding(Spacing.xxl),
            contentAlignment = Alignment.Center,
        ) { CircularProgressIndicator() }
        else -> {
            // Never pruned automatically: a partial access grant or a failed query also hides albums.
            val missing = remember(selection, albums) { selection.missingFrom(albums.map { it.name }) }
            if (albums.isEmpty() && missing.isEmpty()) AlbumsEmpty() else LazyColumn(
                modifier = Modifier.height(360.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                items(missing, key = { it }) { name ->
                    MissingAlbumItem(name = name, onClick = { onToggle(name) })
                }
                items(albums, key = { it.name }) { album ->
                    AlbumItem(
                        album = album,
                        selected = album.name in selection.buckets,
                        onClick = { onToggle(album.name) },
                    )
                }
                if (albums.isEmpty()) item { AlbumsEmpty() }
            }
        }
    }
}

@Composable
private fun AlbumsEmpty() {
    Text(
        stringResource(R.string.albums_empty),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.sieva.textMuted,
        modifier = Modifier.padding(vertical = Spacing.lg),
    )
}

@Composable
private fun AlbumItem(album: GalleryAlbum, selected: Boolean, onClick: () -> Unit) {
    AlbumRow(
        name = album.name,
        detail = pluralStringResource(R.plurals.albums_count, album.count, album.count),
        selected = selected,
        onClick = onClick,
    ) { modifier ->
        if (album.coverUri == null) {
            AlbumGlyph(LucideR.drawable.lucide_ic_folder, modifier)
        } else {
            val context = LocalContext.current
            AsyncImage(
                model = remember(context, album) { albumCoverRequest(context, album) },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = modifier,
            )
        }
    }
}

/** A chosen album the gallery no longer reports, kept so it can be unchosen. */
@Composable
private fun MissingAlbumItem(name: String, onClick: () -> Unit) {
    AlbumRow(
        name = name,
        detail = stringResource(R.string.albums_missing),
        selected = true,
        onClick = onClick,
    ) { modifier -> AlbumGlyph(LucideR.drawable.lucide_ic_folder_x, modifier) }
}

@Composable
private fun AlbumGlyph(iconRes: Int, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Icon(
            painterResource(iconRes),
            contentDescription = null,
            tint = MaterialTheme.sieva.textMuted,
            modifier = Modifier.size(PanelIconSize),
        )
    }
}

@Composable
private fun AlbumRow(
    name: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
    cover: @Composable (Modifier) -> Unit,
) {
    val sieva = MaterialTheme.sieva
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.lg))
            .toggleable(value = selected, role = Role.Checkbox, onValueChange = { onClick() })
            .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        cover(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(Radius.md))
                .background(sieva.surfaceSunken),
        )
        Spacer(Modifier.size(Spacing.md))
        Column(Modifier.weight(1f)) {
            Text(
                name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = sieva.textMuted,
            )
        }
        RadioMark(selected)
    }
}

@Composable
private fun PermissionGate(kinds: Set<MediaKind>, onGrant: () -> Unit, onSettings: () -> Unit) {
    val title = when (kinds.singleOrNull()) {
        MediaKind.PHOTO -> R.string.permission_title
        MediaKind.VIDEO -> R.string.permission_title_videos
        MediaKind.AUDIO -> R.string.permission_title_audio
        null -> R.string.permission_title_files
    }
    val body = if (kinds == setOf(MediaKind.PHOTO)) R.string.permission_body else R.string.permission_body_files
    Column {
        Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
        Text(
            stringResource(body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.sieva.textMuted,
            modifier = Modifier.padding(top = Spacing.sm),
        )
        Spacer(Modifier.height(Spacing.xl))
        Button(
            onClick = onGrant,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(Radius.xl),
        ) {
            Text(stringResource(R.string.permission_grant), style = MaterialTheme.typography.labelLarge)
        }
        Spacer(Modifier.height(Spacing.sm))
        OutlinedButton(
            onClick = onSettings,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(Radius.xl),
        ) {
            Text(stringResource(R.string.permission_settings))
        }
    }
}

@Composable
private fun PartialNotice(kinds: Set<MediaKind>, onAllowAll: () -> Unit, onSelectMore: () -> Unit) {
    val sieva = MaterialTheme.sieva
    val texts = PartialTexts.of(kinds)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.lg))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, sieva.warning, RoundedCornerShape(Radius.lg))
            .padding(start = Spacing.md, end = Spacing.md, top = Spacing.md, bottom = Spacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(LucideR.drawable.lucide_ic_image_off), contentDescription = null, tint = sieva.warning)
            Spacer(Modifier.size(Spacing.md))
            Text(
                stringResource(texts.notice),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            NoticeAction(stringResource(texts.allowAll), sieva.warning, onAllowAll)
            NoticeAction(stringResource(texts.selectMore), sieva.textMuted, onSelectMore)
        }
    }
}

@Composable
private fun NoticeAction(text: String, color: Color, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        shape = RoundedCornerShape(Radius.sm),
        contentPadding = PaddingValues(0.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = color)
    }
}

private enum class PartialTexts(val notice: Int, val allowAll: Int, val selectMore: Int) {
    PHOTOS(
        R.string.permission_partial_notice,
        R.string.permission_allow_all,
        R.string.permission_select_more,
    ),
    VIDEOS(
        R.string.permission_partial_notice_videos,
        R.string.permission_allow_all_videos,
        R.string.permission_select_more_videos,
    ),
    PHOTOS_AND_VIDEOS(
        R.string.permission_partial_notice_photos_videos,
        R.string.permission_allow_all_photos_videos,
        R.string.permission_select_more_photos_videos,
    ),
    ;

    companion object {
        fun of(kinds: Set<MediaKind>): PartialTexts = when {
            MediaKind.VIDEO !in kinds -> PHOTOS
            MediaKind.PHOTO !in kinds -> VIDEOS
            else -> PHOTOS_AND_VIDEOS
        }
    }
}

private fun accessByKind(context: Context): Map<MediaKind, GalleryAccess> =
    MediaKind.entries.associateWith { GalleryPermission.access(context, it) }

private fun HashMethod.titleRes(): Int = when (this) {
    HashMethod.EXACT -> R.string.scan_method_exact
    HashMethod.PERCEPTUAL -> R.string.scan_method_perceptual
    HashMethod.BOTH -> R.string.scan_method_both
}

private fun HashMethod.iconRes(): Int = when (this) {
    HashMethod.EXACT -> LucideR.drawable.lucide_ic_copy_check
    HashMethod.PERCEPTUAL -> LucideR.drawable.lucide_ic_scan_search
    HashMethod.BOTH -> LucideR.drawable.lucide_ic_layers
}

private fun HashMethod.hintRes(): Int = when (this) {
    HashMethod.EXACT -> R.string.scan_method_exact_hint
    HashMethod.PERCEPTUAL -> R.string.scan_method_perceptual_hint
    HashMethod.BOTH -> R.string.scan_method_both_hint
}

private const val THRESHOLD_MAJOR = 10
