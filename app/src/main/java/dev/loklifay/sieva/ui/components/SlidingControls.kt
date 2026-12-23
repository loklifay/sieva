package dev.loklifay.sieva.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.ui.theme.sieva
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt


private val STEP_DEFAULT = 14.dp
private val RULER_HEIGHT = 56.dp
private val TICK_THICKNESS = 2.dp
private val MARK_THICKNESS = 3.dp
private const val FLING_CARRY = 0.18f
private const val ECHO_FRAMES = 2
private const val MARK_SHARE = 0.62f
private const val MAJOR_SHARE = 0.5f
private const val MINOR_SHARE = 0.26f
private const val MAJOR_ALPHA = 0.9f
private const val MINOR_ALPHA = 0.45f

/**
 * A measuring-tape value picker: drag or fling the tape, or tap either side of centre to step by one.
 * Values grow towards the layout's end side, so the tape mirrors in RTL.
 */
@Composable
fun RulerPicker(
    range: IntRange,
    value: Int,
    onValueChange: (Int) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    majorEvery: Int = 5,
    stepDp: Dp = STEP_DEFAULT,
    tickLabels: Boolean = true,
    valueText: (Int) -> String = Int::toString,
    tickLabel: (Int) -> String = Int::toString,
) {
    val position = remember { Animatable(value.coerceIn(range).toFloat()) }
    // The value last reported or received. The tape may still be rolling towards it.
    var chosen by remember { mutableIntStateOf(value.coerceIn(range)) }
    var dragging by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val stepPx = with(LocalDensity.current) { stepDp.toPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val direction = if (rtl) -1f else 1f
    val currentOnChange by rememberUpdatedState(onValueChange)
    val low = range.first.toFloat()
    val high = range.last.toFloat()

    LaunchedEffect(value) {
        val received = value.coerceIn(range)
        if (received == chosen) return@LaunchedEffect
        // A late echo of an earlier report is followed by a newer value, which restarts this effect.
        repeat(ECHO_FRAMES) { withFrameNanos {} }
        if (!dragging && received != chosen) {
            chosen = received
            position.animateTo(received.toFloat(), spring(stiffness = Spring.StiffnessMediumLow))
        }
    }

    val choose: (Int) -> Unit = { picked ->
        if (picked != chosen) {
            chosen = picked
            currentOnChange(picked)
        }
    }
    val settleAt: (Float) -> Unit = { target ->
        val snapped = target.roundToInt().coerceIn(range)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            position.animateTo(snapped.toFloat(), spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow))
        }
        choose(snapped)
    }

    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val tickColor = MaterialTheme.colorScheme.onSurfaceVariant
    val markColor = MaterialTheme.colorScheme.primary

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(RULER_HEIGHT)
            .semantics {
                contentDescription = label
                stateDescription = valueText(chosen)
                progressBarRangeInfo =
                    ProgressBarRangeInfo(chosen.toFloat(), low..high, (range.last - range.first - 1).coerceAtLeast(0))
                setProgress { target ->
                    settleAt(target)
                    true
                }
            }
            .pointerInput(range, rtl) {
                detectTapGestures { offset ->
                    val step = if ((offset.x < size.width / 2) != rtl) -1 else 1
                    settleAt((chosen + step).toFloat())
                }
            }
            .draggable(
                orientation = Orientation.Horizontal,
                state = rememberDraggableState { delta ->
                    dragPosition = (dragPosition - direction * delta / stepPx).coerceIn(low, high)
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { position.snapTo(dragPosition) }
                    choose(dragPosition.roundToInt())
                },
                onDragStarted = {
                    dragging = true
                    dragPosition = position.value
                },
                onDragStopped = { velocity ->
                    dragging = false
                    settleAt(dragPosition - direction * velocity / stepPx * FLING_CARRY)
                },
            ),
    ) {
        val centre = size.width / 2
        val visible = (centre / stepPx).toInt() + 1
        val current = position.value
        for (tick in (current.toInt() - visible)..(current.toInt() + visible + 1)) {
            if (tick !in range) continue
            val x = centre + direction * (tick - current) * stepPx
            val fade = (1f - abs(x - centre) / centre).coerceIn(0f, 1f)
            val major = tick % majorEvery == 0
            drawTick(x, major, tickColor.copy(alpha = fade * if (major) MAJOR_ALPHA else MINOR_ALPHA))
            if (major && tickLabels) {
                val faded = labelStyle.copy(color = labelStyle.color.copy(alpha = fade))
                val text = textMeasurer.measure(tickLabel(tick), faded)
                drawText(text, topLeft = Offset(x - text.size.width / 2f, size.height - text.size.height))
            }
        }
        val markWidth = MARK_THICKNESS.toPx()
        drawRoundRect(
            color = markColor,
            topLeft = Offset(centre - markWidth / 2, 0f),
            size = Size(markWidth, size.height * MARK_SHARE),
            cornerRadius = CornerRadius(markWidth / 2),
        )
    }
}

@Suppress("MagicNumber") // Tick geometry (half-widths, centring) — self-describing drawing math.
private fun DrawScope.drawTick(x: Float, major: Boolean, color: Color) {
    val width = TICK_THICKNESS.toPx()
    val height = size.height * if (major) MAJOR_SHARE else MINOR_SHARE
    drawRoundRect(
        color = color,
        topLeft = Offset(x - width / 2, (size.height * MARK_SHARE - height) / 2),
        size = Size(width, height),
        cornerRadius = CornerRadius(width / 2),
    )
}

/** A titled row with the chosen value shown large, over a [RulerPicker]. */
@Composable
fun RulerSettingsTile(
    title: String,
    range: IntRange,
    value: Int,
    onValueChange: (Int) -> Unit,
    valueText: (Int) -> String,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
    majorEvery: Int = 5,
    stepDp: Dp = STEP_DEFAULT,
    tickLabels: Boolean = true,
    tickLabel: (Int) -> String = Int::toString,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (iconRes != null) {
                Icon(
                    painterResource(iconRes),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.sieva.textMuted,
                )
                Spacer(Modifier.width(Spacing.md))
            }
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            AnimatedContent(
                targetState = value,
                transitionSpec = {
                    val up = targetState > initialState
                    (slideInVertically { if (up) it else -it } + fadeIn()) togetherWith
                        (slideOutVertically { if (up) -it else it } + fadeOut())
                },
                label = "ruler_value",
            ) { shown ->
                Text(
                    text = valueText(shown),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        RulerPicker(
            range = range,
            value = value,
            onValueChange = onValueChange,
            label = title,
            majorEvery = majorEvery,
            stepDp = stepDp,
            tickLabels = tickLabels,
            valueText = valueText,
            tickLabel = tickLabel,
            modifier = Modifier.padding(top = Spacing.xs),
        )
    }
}

private val CONTROL_HEIGHT = 44.dp
private val INDICATOR_INSET = 4.dp

/**
 * A segmented control whose selection pill slides to the chosen option. When [enabled] is false
 * the pill fades out and taps are ignored.
 */
@Composable
fun SlidingSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    iconsRes: List<Int>? = null,
    enabled: Boolean = true,
) {
    val position by animateFloatAsState(
        targetValue = selectedIndex.coerceAtLeast(0).toFloat(),
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow),
        label = "segment_position",
    )
    val pillAlpha by animateFloatAsState(if (enabled) 1f else 0f, label = "segment_alpha")
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(CONTROL_HEIGHT)
            .clip(CircleShape)
            .background(MaterialTheme.sieva.surfaceSunken)
            .padding(INDICATOR_INSET),
    ) {
        val segmentWidth = maxWidth / options.size
        Box(
            modifier = Modifier
                .offset { IntOffset((segmentWidth.toPx() * position).roundToInt(), 0) }
                .width(segmentWidth)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = pillAlpha)),
        )
        Row(modifier = Modifier.fillMaxWidth().selectableGroup()) {
            options.forEachIndexed { index, label ->
                val selected = enabled && index == selectedIndex
                val content by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    label = "segment_text",
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            enabled = enabled,
                            onClick = { onSelect(index) },
                        ),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    iconsRes?.getOrNull(index)?.let { res ->
                        Icon(
                            painterResource(res),
                            contentDescription = null,
                            tint = content,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = content,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

private val SLOT_WIDTH = 48.dp
private val SLOT_HEIGHT = 40.dp
private val PILL_INSET = 4.dp
private const val FULL_TURN = 360f
private const val SELECTED_SCALE = 1.12f

/** One choice in an [IconPillTile]. */
data class IconPillOption(val key: String, val label: String, val iconRes: Int)

/** A compact row of icon pills with a sliding, spinning selection pill — used for the theme switch. */
@Composable
fun IconPillTile(
    title: String,
    selectedKey: String,
    options: List<IconPillOption>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
) {
    val selectedIndex = options.indexOfFirst { it.key == selectedKey }.coerceAtLeast(0)
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(
                painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.sieva.textMuted,
            )
            Spacer(Modifier.width(Spacing.md))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            AnimatedContent(
                targetState = options[selectedIndex].label,
                transitionSpec = {
                    (slideInVertically { it / 2 } + fadeIn()) togetherWith (slideOutVertically { -it / 2 } + fadeOut())
                },
                label = "pill_label",
            ) { label ->
                Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.sieva.textMuted)
            }
        }
        Spacer(Modifier.width(Spacing.md))

        val indicator by animateFloatAsState(
            targetValue = selectedIndex.toFloat(),
            animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
            label = "pill_indicator",
        )
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(MaterialTheme.sieva.surfaceSunken)
                .padding(PILL_INSET),
        ) {
            Box(
                modifier = Modifier
                    .offset { IntOffset((SLOT_WIDTH.toPx() * indicator).roundToInt(), 0) }
                    .size(SLOT_WIDTH, SLOT_HEIGHT)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            )
            Row(modifier = Modifier.selectableGroup()) {
                options.forEach { option ->
                    PillSlot(option = option, selected = option.key == selectedKey, onClick = { onSelect(option.key) })
                }
            }
        }
    }
}

@Composable
private fun PillSlot(option: IconPillOption, selected: Boolean, onClick: () -> Unit) {
    val tint by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "pill_tint",
    )
    val turn by animateFloatAsState(
        targetValue = if (selected) FULL_TURN else 0f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessLow),
        label = "pill_turn",
    )
    val scale by animateFloatAsState(
        targetValue = if (selected) SELECTED_SCALE else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "pill_scale",
    )
    Box(
        modifier = Modifier
            .size(SLOT_WIDTH, SLOT_HEIGHT)
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = option.label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(option.iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer {
                    rotationZ = turn
                    scaleX = scale
                    scaleY = scale
                },
        )
    }
}
