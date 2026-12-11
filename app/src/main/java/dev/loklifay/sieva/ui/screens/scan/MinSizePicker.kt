package dev.loklifay.sieva.ui.screens.scan

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.loklifay.sieva.R
import dev.loklifay.sieva.ui.components.WheelItemHeight
import dev.loklifay.sieva.ui.components.WheelPicker
import dev.loklifay.sieva.ui.theme.Radius
import dev.loklifay.sieva.ui.theme.sieva

/** The units the size wheel offers. Decimal, as the file sizes elsewhere in the app: 1 KB is 1000 bytes. */
internal enum class SizeUnit(val bytes: Long) { KB(1_000L), MB(1_000_000L) }

/** A size as the two wheels show it. */
internal data class WheelSize(val number: Long, val unit: SizeUnit) {
    val bytes: Long get() = number * unit.bytes
}

/**
 * Splits [bytes] into wheel values: whole megabytes when exact, else kilobytes (rounded down).
 * Zero keeps [unitForZero].
 */
internal fun wheelSizeOf(bytes: Long, unitForZero: SizeUnit): WheelSize = when {
    bytes <= 0L -> WheelSize(0, unitForZero)
    bytes % SizeUnit.MB.bytes == 0L -> WheelSize(bytes / SizeUnit.MB.bytes, SizeUnit.MB)
    else -> WheelSize(bytes / SizeUnit.KB.bytes, SizeUnit.KB)
}

/** The number wheel's rows: the presets, plus a typed number in its sorted place so it can be shown. */
internal fun wheelNumbers(current: Long): List<Long> = (SIZE_PRESETS + current).distinct().sorted()

/** What the field accepts: digits only, at most [MAX_DIGITS] of them. Anything else is refused as typed. */
internal fun isTypedSize(text: CharSequence): Boolean = text.length <= MAX_DIGITS && text.all(Char::isDigit)

private val TypedSizeInput = InputTransformation { if (!isTypedSize(asCharSequence())) revertAllChanges() }

/**
 * The minimum file size as two clock-style wheels, a cyclic number (0 keeps every file) and the unit.
 * A tap on the number turns it into a field. Done or leaving the field applies it.
 */
@Composable
internal fun MinSizePicker(
    bytes: Long,
    onChange: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onRollingChange: (Boolean) -> Unit = {},
) {
    var lastUnit by rememberSaveable { mutableStateOf(SizeUnit.KB) }
    val size = wheelSizeOf(bytes, lastUnit)
    SideEffect { if (size.number > 0) lastUnit = size.unit }
    val numbers = remember(size.number) { wheelNumbers(size.number) }
    val units = listOf(stringResource(R.string.scan_unit_kb), stringResource(R.string.scan_unit_mb))
    var editing by rememberSaveable { mutableStateOf(false) }
    val label = stringResource(R.string.scan_min_size)
    var numberRolling by remember { mutableStateOf(false) }
    var unitRolling by remember { mutableStateOf(false) }

    Box(modifier) {
        Box(
            Modifier
                .matchParentSize()
                .padding(vertical = WheelItemHeight)
                .clip(RoundedCornerShape(Radius.lg))
                .background(MaterialTheme.colorScheme.background),
        )
        Row {
            Box(contentAlignment = Alignment.Center) {
                WheelPicker(
                    items = numbers.map(Long::toString),
                    selectedIndex = numbers.indexOf(size.number),
                    onSelect = { onChange(numbers[it] * size.unit.bytes) },
                    label = label,
                    cyclic = true,
                    minWidth = NUMBER_MIN_WIDTH,
                    onSelectedClick = { editing = true },
                    onSelectedClickLabel = stringResource(R.string.scan_min_size_type),
                    onRollingChange = {
                        numberRolling = it
                        onRollingChange(numberRolling || unitRolling)
                    },
                )
                if (editing) {
                    TypedSize(
                        initial = size.number,
                        onDone = { typed ->
                            editing = false
                            typed?.let { onChange(it * size.unit.bytes) }
                        },
                        modifier = Modifier.matchParentSize().padding(vertical = WheelItemHeight),
                    )
                } else {
                    // The underline says the number can be typed, not only rolled.
                    Box(
                        Modifier
                            .offset(y = WheelItemHeight / 2 - UNDERLINE_RISE)
                            .size(width = UNDERLINE_WIDTH, height = 1.5.dp)
                            .background(MaterialTheme.sieva.borderStrong),
                    )
                }
            }
            WheelPicker(
                items = units,
                selectedIndex = size.unit.ordinal,
                onSelect = { index ->
                    val unit = SizeUnit.entries[index]
                    lastUnit = unit
                    if (size.number > 0) onChange(size.number * unit.bytes)
                },
                label = label,
                enabled = size.number > 0,
                onRollingChange = {
                    unitRolling = it
                    onRollingChange(numberRolling || unitRolling)
                },
            )
        }
    }
}

@Composable
private fun TypedSize(initial: Long, onDone: (Long?) -> Unit, modifier: Modifier = Modifier) {
    val start = initial.toString()
    val state = rememberTextFieldState(start, initialSelection = TextRange(0, start.length))
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val commit = { onDone(state.text.toString().toLongOrNull()) }

    BasicTextField(
        state = state,
        inputTransformation = TypedSizeInput,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = MaterialTheme.typography.titleLarge.copy(
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        onKeyboardAction = { commit() },
        modifier = modifier
            .clip(RoundedCornerShape(Radius.lg))
            .background(MaterialTheme.colorScheme.background)
            .focusRequester(focus)
            .onFocusChanged {
                if (focused && !it.isFocused) commit()
                focused = it.isFocused
            },
        decorator = { field ->
            Box(Modifier.fillMaxWidth().height(WheelItemHeight), contentAlignment = Alignment.Center) { field() }
        },
    )
}

private val SIZE_PRESETS = listOf(0L, 1L, 2L, 3L, 5L, 10L, 15L, 20L, 25L, 50L, 75L, 100L)
private const val MAX_DIGITS = 4
private val NUMBER_MIN_WIDTH = 64.dp
private val UNDERLINE_WIDTH = 22.dp
private val UNDERLINE_RISE = 6.dp
