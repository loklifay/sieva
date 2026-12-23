package dev.loklifay.sieva.ui.screens.viewer

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.isSupported
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.composables.icons.lucide.R as LucideR
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.loklifay.sieva.R
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateItem
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.scan.GalleryAccessCheck
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.ScanState
import dev.loklifay.sieva.ui.components.DropInaccessibleOnResume
import dev.loklifay.sieva.ui.components.MatchBadge
import dev.loklifay.sieva.ui.components.MediaThumbnail
import dev.loklifay.sieva.ui.components.copyStatus
import dev.loklifay.sieva.ui.components.galleryImageRequestBuilder
import dev.loklifay.sieva.ui.components.rememberGalleryImageRequest
import dev.loklifay.sieva.ui.components.mirroredInRtl
import dev.loklifay.sieva.ui.theme.LightSystemBarIcons
import dev.loklifay.sieva.ui.theme.Radius
import dev.loklifay.sieva.ui.theme.RinvaDark
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.util.SievaLog
import dev.loklifay.sieva.util.formatBytes
import dev.loklifay.sieva.util.formatDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.roundToInt

@HiltViewModel
class ViewerViewModel @Inject constructor(
    private val controller: ScanController,
    private val accessCheck: GalleryAccessCheck,
) : ViewModel() {
    val state = controller.state
    val selected = controller.selected
    internal val alignments = AlignmentCache()
    fun toggle(imageId: Long) = controller.toggle(imageId)

    suspend fun dropInaccessible(): List<MediaItem> = accessCheck.dropInaccessible()
}

@Composable
fun ViewerScreen(
    groupId: Int,
    onBack: () -> Unit,
    imageId: Long = -1L,
    viewModel: ViewerViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val selected by viewModel.selected.collectAsStateWithLifecycle()
    val group = (state as? ScanState.Done)?.groups?.firstOrNull { it.id == groupId }
    val currentOnBack by rememberUpdatedState(onBack)
    DropInaccessibleOnResume(viewModel::dropInaccessible)

    LightSystemBarIcons()
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (group == null) {
            // The group was deleted while open: step back.
            LaunchedEffect(Unit) { currentOnBack() }
            return@Box
        }

        val scope = rememberCoroutineScope()
        // A large virtual page count mapped by modulo gives endless, cyclic swiping in both directions.
        val realCount = group.items.size
        val initialIndex = group.items.indexOfFirst { it.media.id == imageId }.coerceAtLeast(0)
        val pagerState = rememberPagerState(initialPage = CYCLIC_BASE, pageCount = { CYCLIC_PAGES })
        var difference by remember { mutableStateOf(false) }
        var zoomed by remember { mutableStateOf(false) }

        // When the group shrinks under the viewer, the settled page keeps its photo and the others move around it.
        val ids = remember(group.items) { group.items.map { it.media.id } }
        var shownIds by rememberSaveable(stateSaver = IdsSaver) { mutableStateOf(ids) }
        var pageShift by rememberSaveable { mutableIntStateOf(initialIndex - CYCLIC_BASE) }
        if (shownIds != ids) {
            val settledPage = pagerState.settledPage
            val previousIndex = copyIndex(settledPage, pageShift, shownIds.size)
            pageShift = remapIndex(shownIds[previousIndex], previousIndex, ids) - settledPage
            shownIds = ids
        }

        val index = copyIndex(pagerState.currentPage, pageShift, realCount)
        val current = group.items[index]
        val best = group.best
        // Counterpart for the diff: the best copy, or the other copy of a two-copy group when viewing the best.
        val counterpart = when {
            current.media.id != best.media.id -> best
            realCount == 2 -> group.items.first { it.media.id != current.media.id }
            else -> null
        }
        val canDiff = counterpart != null && group.kind == MediaKind.PHOTO
        val playback = rememberPlayback(current.media)
        val differenceSupported = remember { BlendMode.Difference.isSupported() }
        // Non-null only while the diff is on and has a counterpart.
        val diffTarget = if (difference && canDiff) counterpart else null
        val showDifference = diffTarget != null

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = !zoomed && !showDifference,
            beyondViewportPageCount = 1,
        ) { page ->
            val realPage = copyIndex(page, pageShift, realCount)
            val isCurrent = page == pagerState.currentPage
            if (diffTarget != null && realPage == index) {
                DifferenceLayer(
                    current = current.media,
                    counterpart = diffTarget.media,
                    alignments = viewModel.alignments,
                    isCurrent = isCurrent,
                    onZoomChange = { zoomed = it },
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (group.kind != MediaKind.PHOTO) {
                PlaybackPage(
                    item = group.items[realPage].media,
                    playback = playback.takeIf { isCurrent },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                ZoomablePage(
                    image = group.items[realPage].media,
                    isCurrent = isCurrent,
                    onZoomChange = { zoomed = it },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        TopControls(
            group = group,
            onBack = onBack,
            difference = difference,
            differenceEnabled = canDiff && differenceSupported,
            onToggleDifference = { difference = !difference },
            modifier = Modifier.align(Alignment.TopCenter).systemBarsPadding(),
        )

        if (showDifference) {
            Text(
                stringResource(R.string.viewer_difference_hint),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.8f),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .systemBarsPadding()
                    .padding(top = 64.dp)
                    .clip(RoundedCornerShape(Radius.pill))
                    .background(Color.Black.copy(alpha = 0.5f))
                    .padding(horizontal = Spacing.md, vertical = Spacing.xs),
            )
        }

        BottomPanel(
            group = group,
            current = current,
            currentIndex = index,
            best = best,
            selectedIds = selected,
            onSelectIndex = { target ->
                scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + (target - index)) }
            },
            onToggleDelete = { viewModel.toggle(current.media.id) },
            isSelected = current.media.id in selected,
            playback = playback,
            modifier = Modifier.align(Alignment.BottomCenter).systemBarsPadding(),
        )
    }
}

/** Zoom and pan of one page. The same object is read by the gesture detectors, so they never go stale. */
@Stable
internal class ZoomPan {
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)

    /** Changes only when crossing 1x, so composition reading it is not invalidated on every pinch frame. */
    val isZoomed by derivedStateOf { scale > 1f }

    fun transform(pan: Offset, zoom: Float, viewport: IntSize) {
        scale = (scale * zoom).coerceIn(1f, MAX_SCALE)
        offset = clampPan(offset + pan, scale, viewport.width.toFloat(), viewport.height.toFloat())
    }

    fun toggle() {
        if (isZoomed) {
            scale = 1f
            offset = Offset.Zero
        } else {
            scale = DOUBLE_TAP_SCALE
        }
    }
}

/** The position of [id] in [ids], or [previousIndex] clamped to the new size when the photo is gone. */
internal fun remapIndex(id: Long, previousIndex: Int, ids: List<Long>): Int =
    ids.indexOf(id).takeIf { it >= 0 } ?: previousIndex.coerceIn(0, ids.lastIndex)

/** Pages cycle through the [count] copies, offset by [shift]. */
internal fun copyIndex(page: Int, shift: Int, count: Int): Int = (page + shift).mod(count)

private val IdsSaver = Saver<List<Long>, LongArray>(save = { it.toLongArray() }, restore = { it.toList() })

/** Keeps a view scaled about its centre from leaving the viewport: at most (scale - 1) * size / 2 each way. */
internal fun clampPan(offset: Offset, scale: Float, width: Float, height: Float): Offset {
    if (scale <= 1f) return Offset.Zero
    val maxX = (scale - 1f) * width / 2f
    val maxY = (scale - 1f) * height / 2f
    return Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
}

/** The label of the accessibility action that does what a double tap does. */
@Composable
internal fun zoomActionLabel(zoom: ZoomPan): String {
    return stringResource(if (zoom.isZoomed) R.string.viewer_fit else R.string.viewer_zoom_in)
}

/**
 * Double-tap, or the [actionLabel] accessibility action, toggles the zoom. Pinch/pan is captured only once
 * zoomed (or always, with [captureAtRest]), so at 1x a one-finger drag is left for the pager.
 */
internal fun Modifier.zoomGestures(zoom: ZoomPan, captureAtRest: Boolean, actionLabel: String): Modifier = this
    .semantics {
        customActions = listOf(
            CustomAccessibilityAction(actionLabel) {
                zoom.toggle()
                true
            },
        )
    }
    .pointerInput(zoom) { detectTapGestures(onDoubleTap = { zoom.toggle() }) }
    .then(
        if (captureAtRest || zoom.isZoomed) {
            Modifier.pointerInput(zoom) {
                detectTransformGestures { _, pan, scaleChange, _ -> zoom.transform(pan, scaleChange, size) }
            }
        } else {
            Modifier
        },
    )
    .graphicsLayer {
        scaleX = zoom.scale
        scaleY = zoom.scale
        translationX = zoom.offset.x
        translationY = zoom.offset.y
    }

/** Reports the zoom state of the page that is the pager's current one, so the swipe lock follows the real scale. */
@Composable
private fun ReportZoom(zoom: ZoomPan, isCurrent: Boolean, onZoomChange: (Boolean) -> Unit) {
    val currentOnZoomChange by rememberUpdatedState(onZoomChange)
    val zoomed = zoom.isZoomed
    LaunchedEffect(zoom, zoomed, isCurrent) { if (isCurrent) currentOnZoomChange(zoomed) }
}

@Composable
private fun ZoomablePage(
    image: MediaItem,
    isCurrent: Boolean,
    onZoomChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val zoom = remember(image.id) { ZoomPan() }
    ReportZoom(zoom, isCurrent, onZoomChange)
    AsyncImage(
        model = rememberGalleryImageRequest(image),
        contentDescription = image.displayName,
        contentScale = ContentScale.Fit,
        modifier = modifier.zoomGestures(zoom, captureAtRest = false, actionLabel = zoomActionLabel(zoom)),
    )
}

private class DiffBitmaps(val base: ImageBitmap, val overlay: ImageBitmap, val align: Offset)

private sealed interface DiffState {
    data object Loading : DiffState
    data object Failed : DiffState
    class Ready(val bitmaps: DiffBitmaps) : DiffState
}

/**
 * Draws the top copy with [BlendMode.Difference] over the base, so identical pixels go black. Both are
 * software bitmaps (hardware ones cannot be read for alignment). [alignmentOffset] only reduces the diff.
 */
@Composable
private fun DifferenceLayer(
    current: MediaItem,
    counterpart: MediaItem,
    alignments: AlignmentCache,
    isCurrent: Boolean,
    onZoomChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var state by remember(current, counterpart) { mutableStateOf<DiffState>(DiffState.Loading) }
    val zoom = remember(current, counterpart) { ZoomPan() }
    ReportZoom(zoom, isCurrent, onZoomChange)

    LaunchedEffect(current, counterpart) {
        val loader = SingletonImageLoader.get(context)
        val base = loadBitmap(loader, context, current)
        val overlay = if (base != null) loadBitmap(loader, context, counterpart) else null
        state = if (base != null && overlay != null) {
            val align = alignments[current, counterpart] ?: withContext(Dispatchers.Default) {
                try {
                    alignmentOffset(base, overlay) { ensureActive() }
                } catch (e: CancellationException) {
                    throw e
                } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                    // Alignment is optional: the unaligned diff is still valid.
                    SievaLog.w("Diff alignment failed, drawing unaligned", e)
                    null
                }
            }?.also { alignments[current, counterpart] = it } ?: Offset.Zero
            DiffState.Ready(DiffBitmaps(base.asImageBitmap(), overlay.asImageBitmap(), align))
        } else {
            DiffState.Failed
        }
    }

    when (val loaded = state) {
        DiffState.Loading -> Box(modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Color.White)
        }
        DiffState.Failed -> Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.viewer_difference_failed),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(Spacing.xl),
            )
        }
        is DiffState.Ready -> {
            val bitmaps = loaded.bitmaps
            Canvas(modifier.zoomGestures(zoom, captureAtRest = true, actionLabel = zoomActionLabel(zoom))) {
                val (dstOffset, dstSize) = fitInto(bitmaps.base.width, bitmaps.base.height, size.width, size.height)
                val shifted = IntOffset(
                    dstOffset.x + (bitmaps.align.x * dstSize.width).roundToInt(),
                    dstOffset.y + (bitmaps.align.y * dstSize.height).roundToInt(),
                )
                drawImage(image = bitmaps.base, dstOffset = dstOffset, dstSize = dstSize)
                drawImage(
                    image = bitmaps.overlay,
                    dstOffset = shifted,
                    dstSize = dstSize,
                    blendMode = BlendMode.Difference,
                )
            }
        }
    }
}

private suspend fun loadBitmap(loader: ImageLoader, context: android.content.Context, image: MediaItem): Bitmap? {
    val request = galleryImageRequestBuilder(context, image)
        .size(DIFF_DECODE, DIFF_DECODE)
        .allowHardware(false)
        .build()
    return (loader.execute(request) as? SuccessResult)?.image?.toBitmap()
}

/** The fractional overlay translation (as a share of the draw size) that best lines it up with base. */
private fun alignmentOffset(base: Bitmap, overlay: Bitmap, checkActive: () -> Unit): Offset {
    val baseGrid = lumaGrid(base, ALIGN_GRID)
    val overlayGrid = lumaGrid(overlay, ALIGN_GRID)
    val best = bestAlignment(baseGrid, overlayGrid, ALIGN_GRID, ALIGN_WINDOW, checkActive)
    // base[x] matched overlay[x+dx], so the overlay is drawn shifted by the opposite amount.
    return Offset(-best.x.toFloat() / ALIGN_GRID, -best.y.toFloat() / ALIGN_GRID)
}

/**
 * The (dx, dy) in ±[window] minimising the SAD over a central [grid]×[grid] window. [checkActive] may throw to stop.
 * Ties go to the smaller |dx| + |dy|, so a flat grid is never shifted.
 */
internal fun bestAlignment(
    a: IntArray,
    b: IntArray,
    grid: Int,
    window: Int,
    checkActive: () -> Unit = {},
): IntOffset {
    /** A partial sum above [limit] once it is exceeded. */
    fun score(dx: Int, dy: Int, limit: Long): Long {
        var sum = 0L
        for (y in window until grid - window) {
            val baseRow = y * grid
            val overlayRow = (y + dy) * grid + dx
            for (x in window until grid - window) {
                sum += abs(a[baseRow + x] - b[overlayRow + x]).toLong()
            }
            if (sum > limit) return sum
        }
        return sum
    }
    var best = IntOffset.Zero
    var bestScore = score(0, 0, Long.MAX_VALUE)
    if (bestScore == 0L) return best
    for (dy in -window..window) {
        checkActive()
        for (dx in -window..window) {
            if (dx == 0 && dy == 0) continue
            val candidate = score(dx, dy, bestScore)
            val closer = abs(dx) + abs(dy) < abs(best.x) + abs(best.y)
            if (candidate < bestScore || (candidate == bestScore && closer)) {
                bestScore = candidate
                best = IntOffset(dx, dy)
            }
        }
    }
    return best
}

@Suppress("MagicNumber") // Luma channel weights and masks — the ITU-R 601 formula, self-describing.
private fun lumaGrid(bitmap: Bitmap, grid: Int): IntArray {
    val scaled = Bitmap.createScaledBitmap(bitmap, grid, grid, true)
    val pixels = IntArray(grid * grid)
    scaled.getPixels(pixels, 0, grid, 0, 0, grid, grid)
    if (scaled !== bitmap) scaled.recycle()
    return IntArray(grid * grid) { i ->
        val p = pixels[i]
        ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
    }
}

/** The destination rect (offset + size) that fits [w]×[h] into [cw]×[ch], centred, keeping aspect. */
private fun fitInto(w: Int, h: Int, cw: Float, ch: Float): Pair<IntOffset, IntSize> {
    if (w <= 0 || h <= 0) return IntOffset.Zero to IntSize(cw.toInt(), ch.toInt())
    val scale = minOf(cw / w, ch / h)
    val dw = (w * scale)
    val dh = (h * scale)
    val left = ((cw - dw) / 2f).roundToInt()
    val top = ((ch - dh) / 2f).roundToInt()
    return IntOffset(left, top) to IntSize(dw.roundToInt(), dh.roundToInt())
}

@Composable
private fun TopControls(
    group: DuplicateGroup,
    onBack: () -> Unit,
    difference: Boolean,
    differenceEnabled: Boolean,
    onToggleDifference: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().padding(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphButton(
            LucideR.drawable.lucide_ic_arrow_left,
            modifier = Modifier.clickable(role = Role.Button, onClick = onBack),
            contentDescription = stringResource(R.string.action_back),
            mirrored = true,
        )
        Spacer(Modifier.size(Spacing.sm))
        MatchBadge(group, neutralColor = Color.White.copy(alpha = 0.85f))
        Box(Modifier.weight(1f))
        if (differenceEnabled) {
            GlyphButton(
                LucideR.drawable.lucide_ic_layers,
                modifier = Modifier.toggleable(
                    value = difference,
                    role = Role.Switch,
                    onValueChange = { onToggleDifference() },
                ),
                active = difference,
                label = stringResource(R.string.viewer_difference),
            )
        }
    }
}

@Composable
private fun BottomPanel(
    group: DuplicateGroup,
    current: DuplicateItem,
    currentIndex: Int,
    best: DuplicateItem,
    selectedIds: Set<Long>,
    onSelectIndex: (Int) -> Unit,
    onToggleDelete: () -> Unit,
    isSelected: Boolean,
    playback: MediaPlayback?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.6f))
            .padding(Spacing.md),
    ) {
        if (playback != null) PlaybackControls(playback)
        ImageMeta(image = current.media)
        Spacer(Modifier.height(Spacing.xs))
        VsBest(current = current, best = best)
        Spacer(Modifier.height(Spacing.sm))

        val filmstrip = rememberLazyListState(initialFirstVisibleItemIndex = currentIndex)
        val currentThumbPx = with(LocalDensity.current) { CURRENT_THUMB_SIDE.roundToPx() }
        LaunchedEffect(current.media.id) { filmstrip.reveal(currentIndex, current.media.id, currentThumbPx) }
        LazyRow(
            state = filmstrip,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(group.items, key = { _, item -> item.media.id }) { index, item ->
                FilmstripThumb(
                    item = item,
                    isCurrent = item.media.id == current.media.id,
                    isSelected = item.media.id in selectedIds,
                    onClick = { onSelectIndex(index) },
                )
            }
        }

        Spacer(Modifier.height(Spacing.md))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.xl))
                .background(if (isSelected) RinvaDark.dangerHover else Color.White.copy(alpha = 0.12f))
                .clickable(role = Role.Button, onClick = onToggleDelete)
                .padding(Spacing.md),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(
                    if (isSelected) LucideR.drawable.lucide_ic_check else LucideR.drawable.lucide_ic_trash_2,
                ),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(Spacing.sm))
            Text(
                when {
                    isSelected -> stringResource(R.string.viewer_unmark)
                    current.isBest -> stringResource(R.string.viewer_delete_best)
                    else -> stringResource(R.string.viewer_mark_delete)
                },
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ImageMeta(image: MediaItem) {
    val context = LocalContext.current
    val date = remember(image.dateModifiedSeconds) {
        android.text.format.DateUtils.formatDateTime(
            context,
            image.dateModifiedSeconds * 1000L,
            android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_YEAR,
        )
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (image.isFavorite) {
                Icon(
                    painterResource(LucideR.drawable.lucide_ic_star),
                    contentDescription = stringResource(R.string.viewer_favorite),
                    tint = RinvaDark.warning,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.size(Spacing.xs))
            }
            Text(
                image.displayName,
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        val meta = listOfNotNull(date, image.bucketName).joinToString("  ·  ")
        Text(meta, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun VsBest(current: DuplicateItem, best: DuplicateItem) {
    val context = LocalContext.current
    val media = current.media
    val resolution = stringResource(R.string.viewer_resolution, media.width, media.height)
    val size = formatBytes(context, current.media.sizeBytes)
    val facts = listOfNotNull(
        // MediaStore leaves the size of some videos unknown, and audio has none.
        resolution.takeIf { media.pixels > 0 },
        media.durationMs.takeIf { it > 0 }?.let(::formatDuration),
        size,
    ).joinToString(" · ")
    val detail = if (current.media.id == best.media.id) {
        stringResource(R.string.viewer_this_is_best)
    } else {
        val sizeDelta = current.media.sizeBytes - best.media.sizeBytes
        val sign = if (sizeDelta >= 0) "+" else "-"
        "${stringResource(R.string.viewer_vs_best)}  $sign${formatBytes(context, abs(sizeDelta))}"
    }
    Column {
        Text(facts, color = Color.White, style = MaterialTheme.typography.labelLarge)
        Text(detail, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
    }
}

/** Does nothing when the item is fully visible. The distance is taken once it has grown to [settledSize]. */
private suspend fun LazyListState.reveal(index: Int, key: Long, settledSize: Int) {
    snapshotFlow { layoutInfo.totalItemsCount }.first { it > index }
    fun item() = layoutInfo.visibleItemsInfo.find { it.key == key }
    if (item() == null) animateScrollToItem(index)
    val settled = snapshotFlow { item() }.first { it == null || it.size >= settledSize } ?: return
    val distance = revealDistance(
        start = settled.offset,
        end = settled.offset + settled.size,
        viewportStart = layoutInfo.viewportStartOffset,
        viewportEnd = layoutInfo.viewportEndOffset,
    )
    if (distance != 0) animateScrollBy(distance.toFloat())
}

/** 0 when [start]..[end] is already inside the viewport. */
internal fun revealDistance(start: Int, end: Int, viewportStart: Int, viewportEnd: Int): Int = when {
    start < viewportStart -> start - viewportStart
    end > viewportEnd -> end - viewportEnd
    else -> 0
}

@Composable
private fun FilmstripThumb(
    item: DuplicateItem,
    isCurrent: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    // Semantic colour first. The current thumb gets the ring and larger size only when nothing stronger applies.
    val ring = when {
        isSelected -> RinvaDark.danger
        item.isBest -> RinvaDark.success
        isCurrent -> Color.White
        else -> Color.White.copy(alpha = 0.25f)
    }
    val targetBorder = when {
        isCurrent -> 3.dp
        isSelected || item.isBest -> 2.dp
        else -> 1.dp
    }
    val side by animateDpAsState(if (isCurrent) CURRENT_THUMB_SIDE else THUMB_SIDE, label = "thumbSize")
    val borderWidth by animateDpAsState(targetBorder, label = "thumbBorder")
    val status = copyStatus(item, markedForDeletion = isSelected)
    MediaThumbnail(
        item.media,
        glyphSize = 20.dp,
        glyphTint = Color.White.copy(alpha = 0.6f),
        modifier = Modifier
            .semantics {
                selected = isCurrent
                // A stateDescription would replace the spoken "selected".
                if (status.isNotEmpty()) contentDescription = status
            }
            .size(side)
            .clip(RoundedCornerShape(Radius.md))
            .border(borderWidth, ring, RoundedCornerShape(Radius.md))
            .clickable(onClick = onClick),
    )
}

@Composable
private fun GlyphButton(
    iconRes: Int,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    label: String? = null,
    contentDescription: String? = null,
    mirrored: Boolean = false,
) {
    Row(
        Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(Radius.pill))
            .background(if (active) Color.White.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.4f))
            .then(modifier)
            .padding(horizontal = if (label != null) Spacing.md else Spacing.sm, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(18.dp).then(if (mirrored) Modifier.mirroredInRtl() else Modifier),
        )
        if (label != null) {
            Spacer(Modifier.size(Spacing.xs))
            Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
    }
}

private val THUMB_SIDE = 54.dp
private val CURRENT_THUMB_SIDE = 68.dp
private const val DIFF_DECODE = 1600
private const val ALIGN_GRID = 160
private const val ALIGN_WINDOW = 16
private const val CYCLIC_PAGES = 100_000
private const val CYCLIC_BASE = CYCLIC_PAGES / 2
private const val MAX_SCALE = 8f
private const val DOUBLE_TAP_SCALE = 2.5f
