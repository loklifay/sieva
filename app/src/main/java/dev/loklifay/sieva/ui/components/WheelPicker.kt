package dev.loklifay.sieva.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Height of one row of a [WheelPicker]. The wheel shows three, the chosen one in the middle. */
val WheelItemHeight = 38.dp

/**
 * A vertical drum picker: fling or drag to roll, tap a neighbour to step. With [cyclic] items repeat.
 * [onSelect] fires once the wheel settles, before [onRollingChange] reports `false`. The caller draws the band.
 */
@Composable
fun WheelPicker(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    cyclic: Boolean = false,
    enabled: Boolean = true,
    minWidth: Dp = 48.dp,
    onSelectedClick: (() -> Unit)? = null,
    onSelectedClickLabel: String? = null,
    onRollingChange: (Boolean) -> Unit = {},
) {
    val size = items.size
    val count = if (cyclic) size * CYCLE_REPEATS else size
    val state = remember(items, cyclic) {
        LazyListState(firstVisibleItemIndex = if (cyclic) CYCLE_MIDDLE * size + selectedIndex else selectedIndex)
    }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val currentSelected by rememberUpdatedState(selectedIndex)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnRollingChange by rememberUpdatedState(onRollingChange)

    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }.collect { rolling ->
            if (!rolling) {
                val centred = state.centredIndex() % size
                if (centred != currentSelected) currentOnSelect(centred)
            }
            currentOnRollingChange(rolling)
        }
    }
    DisposableEffect(Unit) { onDispose { currentOnRollingChange(false) } }
    LaunchedEffect(state) {
        snapshotFlow { state.centredIndex() }.distinctUntilChanged().collect {
            if (state.isScrollInProgress) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        }
    }
    // Selection changed from outside (typed value, other wheel): roll the short way.
    LaunchedEffect(selectedIndex, state) {
        if (state.isScrollInProgress) return@LaunchedEffect
        val centred = state.centredIndex()
        if (centred % size != selectedIndex) {
            state.animateScrollToItem(state.nearestIndexOf(selectedIndex, size, cyclic))
        }
    }

    val style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val width = remember(items, style) {
        val widest = items.maxOfOrNull { measurer.measure(it, style).size.width } ?: 0
        with(density) { widest.toDp() } + WIDTH_PADDING
    }
    val selectedText = items.getOrNull(selectedIndex).orEmpty()

    LazyColumn(
        state = state,
        modifier = modifier
            .width(max(minWidth, width))
            .height(WheelItemHeight * VISIBLE_ROWS)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .semantics {
                contentDescription = label
                stateDescription = selectedText
            },
        contentPadding = PaddingValues(vertical = WheelItemHeight),
        flingBehavior = rememberSnapFlingBehavior(state, snapPosition = SnapPosition.Center),
        userScrollEnabled = enabled,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items(count) { index ->
            Box(
                Modifier
                    .height(WheelItemHeight)
                    .fillMaxWidth()
                    .clickable(
                        enabled = enabled,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = onSelectedClickLabel.takeIf { index % size == selectedIndex },
                    ) {
                        if (index == state.centredIndex()) {
                            onSelectedClick?.invoke()
                        } else {
                            scope.launch { state.animateScrollToItem(index) }
                        }
                    }
                    .graphicsLayer {
                        val distance = state.distanceFromCentre(index)
                        alpha = (1f - distance * FADE_PER_ROW).coerceIn(MIN_ALPHA, 1f)
                        val scale = (1f - distance * SHRINK_PER_ROW).coerceIn(MIN_SCALE, 1f)
                        scaleX = scale
                        scaleY = scale
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(items[index % size], style = style, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** The row nearest the viewport's centre. With the padding above, that is the selected one. */
private fun LazyListState.centredIndex(): Int {
    val info = layoutInfo
    val centre = (info.viewportStartOffset + info.viewportEndOffset) / 2f
    return info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2f - centre) }?.index ?: firstVisibleItemIndex
}

/** How many rows [index]'s centre sits from the viewport's centre. */
private fun LazyListState.distanceFromCentre(index: Int): Float {
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return VISIBLE_ROWS.toFloat()
    val centre = (info.viewportStartOffset + info.viewportEndOffset) / 2f
    return abs(item.offset + item.size / 2f - centre) / item.size
}

/** The list index showing [target] closest to where the wheel stands now. */
private fun LazyListState.nearestIndexOf(target: Int, size: Int, cyclic: Boolean): Int {
    if (!cyclic) return target
    val centred = centredIndex()
    val base = centred - centred % size + target
    return listOf(base - size, base, base + size).minBy { abs(it - centred) }
}

// Enough repeats that no fling reaches either end. The wheel starts in the middle.
private const val CYCLE_REPEATS = 1_000
private const val CYCLE_MIDDLE = CYCLE_REPEATS / 2
private const val VISIBLE_ROWS = 3
private const val FADE_PER_ROW = 0.6f
private const val MIN_ALPHA = 0.15f
private const val SHRINK_PER_ROW = 0.18f
private const val MIN_SCALE = 0.7f
private const val DISABLED_ALPHA = 0.38f
private val WIDTH_PADDING = 16.dp
