package dev.loklifay.sieva.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.painterResource
import com.composables.icons.lucide.R as LucideR
import dev.loklifay.sieva.R
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateItem
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.ui.theme.Radius
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.ui.theme.sieva
import dev.loklifay.sieva.util.formatBytes
import dev.loklifay.sieva.util.formatDuration

/**
 * The group's match type as an outlined pill (border in the match colour, no fill).
 * [neutralColor] is the SIMILAR colour. The always-dark viewer overrides it for legibility.
 */
@Composable
fun MatchBadge(
    group: DuplicateGroup,
    modifier: Modifier = Modifier,
    neutralColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val sieva = MaterialTheme.sieva
    val (label, color) = when (group.matchKind) {
        MatchKind.EXACT -> stringResource(R.string.match_exact) to sieva.danger
        MatchKind.PIXELS -> stringResource(R.string.match_pixels) to sieva.warning
        MatchKind.SIMILAR ->
            stringResource(R.string.match_similar, group.similarityPercent) to neutralColor
    }
    Box(
        modifier
            .border(1.dp, color, RoundedCornerShape(Radius.pill))
            .padding(horizontal = 10.dp, vertical = 3.dp),
    ) {
        Text(label, color = color, style = MaterialTheme.typography.labelMedium)
    }
}

/** TalkBack text for the colours and glyphs of a thumbnail. Empty when it has none. */
@Composable
internal fun copyStatus(item: DuplicateItem, markedForDeletion: Boolean): String = listOfNotNull(
    stringResource(item.media.kind.labelRes()).takeIf { item.media.kind != MediaKind.PHOTO },
    item.media.lengthText(),
    stringResource(R.string.tile_marked_for_deletion).takeIf { markedForDeletion },
    stringResource(R.string.viewer_this_is_best).takeIf { item.isBest },
    stringResource(R.string.viewer_favorite).takeIf { item.media.isFavorite },
).joinToString(", ")

private fun MediaItem.lengthText(): String? = durationMs.takeIf { it > 0 }?.let(::formatDuration)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DuplicateTile(
    item: DuplicateItem,
    selected: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: () -> Unit = onOpen,
) {
    val sieva = MaterialTheme.sieva
    val borderColor = when {
        selected -> sieva.danger
        item.isBest -> sieva.success
        else -> sieva.border
    }
    val borderWidth = if (selected || item.isBest) 2.dp else 1.dp
    val status = copyStatus(item, markedForDeletion = selected)

    Column(modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(Radius.lg))
                .border(borderWidth, borderColor, RoundedCornerShape(Radius.lg))
                .background(sieva.surfaceSunken)
                .semantics {
                    this.selected = selected
                    if (status.isNotEmpty()) stateDescription = status
                }
                .combinedClickable(onClick = onToggle, onLongClick = onLongClick),
        ) {
            MediaThumbnail(
                item.media,
                Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(Radius.lg)),
            )

            if (item.media.kind != MediaKind.PHOTO) {
                KindTag(
                    item.media.kind,
                    item.media.lengthText(),
                    Modifier.align(Alignment.BottomStart).padding(Spacing.xs),
                )
            }

            StatusDot(
                selected = selected,
                isBest = item.isBest,
                modifier = Modifier.align(Alignment.TopEnd).padding(Spacing.xs),
            )

            if (item.media.isFavorite) {
                Icon(
                    painterResource(LucideR.drawable.lucide_ic_star),
                    contentDescription = null,
                    tint = sieva.warning,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(Spacing.xs)
                        .clip(RoundedCornerShape(Radius.pill))
                        .background(Color.Black.copy(alpha = 0.45f))
                        .padding(4.dp)
                        .size(14.dp),
                )
            }

            Icon(
                painterResource(LucideR.drawable.lucide_ic_maximize_2),
                contentDescription = stringResource(R.string.action_open),
                tint = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(Spacing.xs)
                    .clip(RoundedCornerShape(Radius.sm))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(onClick = onOpen)
                    .padding(5.dp)
                    .size(16.dp),
            )
        }
        Text(
            text = formatBytes(LocalContext.current, item.media.sizeBytes),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** For videos and audio. Includes the length when known. */
@Composable
private fun KindTag(kind: MediaKind, length: String?, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(Radius.sm))
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(horizontal = 5.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(kind.iconRes()),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(12.dp),
        )
        if (length != null) Text(length, color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

/** The corner status mark: red when marked for deletion, green when best, a neutral outline otherwise. */
@Composable
private fun StatusDot(selected: Boolean, isBest: Boolean, modifier: Modifier = Modifier) {
    val sieva = MaterialTheme.sieva
    val fill = when {
        selected -> sieva.danger
        isBest -> sieva.success
        else -> Color.Black.copy(alpha = 0.35f)
    }
    val marked = selected || isBest
    Box(
        modifier
            .size(22.dp)
            .clip(RoundedCornerShape(Radius.pill))
            .background(fill)
            .border(1.5.dp, if (marked) fill else Color.White.copy(alpha = 0.8f), RoundedCornerShape(Radius.pill)),
        contentAlignment = Alignment.Center,
    ) {
        if (marked) {
            Icon(
                painterResource(if (selected) LucideR.drawable.lucide_ic_trash_2 else LucideR.drawable.lucide_ic_check),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

private const val TILES_PER_ROW = 3
private const val ARC_START_LEFT = 180f
private const val ARC_START_TOP = 270f
private const val ARC_START_BOTTOM = 90f
private const val ARC_QUARTER = 90f

/** The part of a group's card that one lazy item draws. The segments stack into a single rounded, bordered card. */
private enum class CardSegment { Top, Middle, Bottom }

@Composable
private fun Modifier.cardSegment(segment: CardSegment): Modifier {
    val radius = Radius.xl
    val shape = when (segment) {
        CardSegment.Top -> RoundedCornerShape(topStart = radius, topEnd = radius)
        CardSegment.Middle -> RectangleShape
        CardSegment.Bottom -> RoundedCornerShape(bottomStart = radius, bottomEnd = radius)
    }
    val stroke = MaterialTheme.sieva.border
    return this
        .background(MaterialTheme.colorScheme.surfaceVariant, shape)
        .drawBehind { drawSegmentBorder(segment, radius.toPx(), 1.dp.toPx(), stroke) }
        .padding(horizontal = Spacing.md)
}

/** Strokes only the sides of the card outline that fall inside this segment, so seams between items stay clean. */
private fun DrawScope.drawSegmentBorder(segment: CardSegment, radius: Float, width: Float, color: Color) {
    val half = width / 2
    val left = half
    val right = size.width - half
    val arc = radius - half
    val path = Path()
    when (segment) {
        CardSegment.Top -> {
            path.moveTo(left, size.height)
            path.lineTo(left, half + arc)
            path.arcTo(Rect(left, half, left + 2 * arc, half + 2 * arc), ARC_START_LEFT, ARC_QUARTER, false)
            path.lineTo(right - arc, half)
            path.arcTo(Rect(right - 2 * arc, half, right, half + 2 * arc), ARC_START_TOP, ARC_QUARTER, false)
            path.lineTo(right, size.height)
        }
        CardSegment.Middle -> {
            path.moveTo(left, 0f)
            path.lineTo(left, size.height)
            path.moveTo(right, 0f)
            path.lineTo(right, size.height)
        }
        CardSegment.Bottom -> {
            val bottom = size.height - half
            path.moveTo(left, 0f)
            path.lineTo(left, bottom - arc)
            path.arcTo(Rect(left, bottom - 2 * arc, left + 2 * arc, bottom), ARC_START_LEFT, -ARC_QUARTER, false)
            path.lineTo(right - arc, bottom)
            path.arcTo(Rect(right - 2 * arc, bottom - 2 * arc, right, bottom), ARC_START_BOTTOM, -ARC_QUARTER, false)
            path.lineTo(right, 0f)
        }
    }
    drawPath(path, color, style = Stroke(width))
}

const val DUPLICATE_TILE_TAG = "duplicate_tile"

/**
 * One group as lazy items: a header and one item per row of three copies, so only visible rows compose.
 * [spacedFromPrevious] adds the gap to the group above. The list has no item spacing.
 */
fun LazyListScope.groupCardItems(
    group: DuplicateGroup,
    selectedIds: Set<Long>,
    onToggle: (Long) -> Unit,
    onOpen: (Int, Long?) -> Unit,
    onKeepNewest: () -> Unit,
    onKeepOldest: () -> Unit,
    onHide: () -> Unit,
    onNotDuplicate: (Long) -> Unit,
    spacedFromPrevious: Boolean,
) {
    val images = group.items
    val rowCount = (images.size + TILES_PER_ROW - 1) / TILES_PER_ROW

    item(key = "g${group.id}-h", contentType = "group-header") {
        GroupHeaderItem(group, spacedFromPrevious, onOpen, onKeepNewest, onKeepOldest, onHide)
    }

    items(
        rowCount,
        key = { index -> "g${group.id}-r$index" },
        contentType = { "group-row" },
    ) { index ->
        val from = index * TILES_PER_ROW
        val rowItems = images.subList(from, minOf(from + TILES_PER_ROW, images.size))
        GroupRowItem(group, rowItems, selectedIds, index == rowCount - 1, onToggle, onOpen, onNotDuplicate)
    }
}

@Composable
private fun GroupHeaderItem(
    group: DuplicateGroup,
    spacedFromPrevious: Boolean,
    onOpen: (Int, Long?) -> Unit,
    onKeepNewest: () -> Unit,
    onKeepOldest: () -> Unit,
    onHide: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier
            .padding(top = if (spacedFromPrevious) Spacing.md else 0.dp)
            .fillMaxWidth()
            .cardSegment(CardSegment.Top)
            .padding(top = Spacing.md)
            .clip(RoundedCornerShape(Radius.md))
            .clickable { onOpen(group.id, null) }
            .padding(vertical = Spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MatchBadge(group)
        Box(Modifier.weight(1f))
        Text(
            pluralStringResource(R.plurals.group_count, group.items.size, group.items.size),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) {
            Icon(
                painterResource(LucideR.drawable.lucide_ic_ellipsis_vertical),
                contentDescription = stringResource(R.string.action_more),
                tint = MaterialTheme.sieva.textMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
    if (menuOpen) {
        ActionSheet(
            title = stringResource(R.string.group_actions_title),
            onDismiss = { menuOpen = false },
            actions = buildList {
                add(
                    SheetAction(LucideR.drawable.lucide_ic_clock_arrow_up, stringResource(R.string.group_keep_newest)) {
                        onKeepNewest()
                    },
                )
                add(
                    SheetAction(
                        LucideR.drawable.lucide_ic_clock_arrow_down,
                        stringResource(R.string.group_keep_oldest),
                    ) { onKeepOldest() },
                )
                add(
                    SheetAction(LucideR.drawable.lucide_ic_maximize_2, stringResource(R.string.action_open)) {
                        onOpen(group.id, null)
                    },
                )
                if (group.matchKind == MatchKind.SIMILAR) {
                    add(
                        SheetAction(LucideR.drawable.lucide_ic_eye_off, stringResource(R.string.group_hide)) {
                            onHide()
                        },
                    )
                }
            },
        )
    }
}

@Composable
private fun GroupRowItem(
    group: DuplicateGroup,
    rowItems: List<DuplicateItem>,
    selectedIds: Set<Long>,
    last: Boolean,
    onToggle: (Long) -> Unit,
    onOpen: (Int, Long?) -> Unit,
    onNotDuplicate: (Long) -> Unit,
) {
    // The split-out correction applies only to look-alikes. Exact and pixel matches are objective.
    val isSimilar = group.matchKind == MatchKind.SIMILAR
    var tileMenuId by remember { mutableStateOf<Long?>(null) }
    // Rows are keyed by index, so an edit to the group can move the sheet's photo out of this row.
    val menuTarget = tileMenuId?.takeIf { id -> isSimilar && rowItems.any { it.media.id == id } }
    LaunchedEffect(menuTarget) { if (menuTarget == null) tileMenuId = null }
    Row(
        Modifier
            .fillMaxWidth()
            .cardSegment(if (last) CardSegment.Bottom else CardSegment.Middle)
            .padding(top = Spacing.sm, bottom = if (last) Spacing.md else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        rowItems.forEach { item ->
            Box(Modifier.weight(1f).testTag(DUPLICATE_TILE_TAG)) {
                DuplicateTile(
                    item = item,
                    selected = item.media.id in selectedIds,
                    onToggle = { onToggle(item.media.id) },
                    onOpen = { onOpen(group.id, item.media.id) },
                    onLongClick = {
                        if (isSimilar) tileMenuId = item.media.id else onOpen(group.id, item.media.id)
                    },
                )
            }
        }
        repeat(TILES_PER_ROW - rowItems.size) { Box(Modifier.weight(1f)) }
    }
    menuTarget?.let { imageId ->
        ActionSheet(
            title = stringResource(R.string.group_actions_title),
            onDismiss = { tileMenuId = null },
            actions = listOf(
                SheetAction(
                    LucideR.drawable.lucide_ic_split,
                    stringResource(R.string.tile_not_duplicate),
                    destructive = true,
                ) { onNotDuplicate(imageId) },
                SheetAction(LucideR.drawable.lucide_ic_maximize_2, stringResource(R.string.action_open)) {
                    onOpen(group.id, imageId)
                },
            ),
        )
    }
}
