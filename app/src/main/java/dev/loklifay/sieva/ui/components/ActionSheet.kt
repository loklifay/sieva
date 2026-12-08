package dev.loklifay.sieva.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.loklifay.sieva.ui.theme.Radius
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.ui.theme.sieva

/**
 * State shared by every sheet: opens fully, never rests half-way. Material3 1.5 has no
 * `skipPartiallyExpanded`, so the anchors limit the values it settles at.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberFullSheetState(): SheetState =
    rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))

/** One row in an [ActionSheet]: a leading glyph, a label, and the work it performs when tapped. */
data class SheetAction(
    val iconRes: Int,
    val label: String,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/** A bottom sheet of actions: icon + label rows under a quiet title. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionSheet(
    title: String,
    actions: List<SheetAction>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberFullSheetState(),
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = modifier,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = Spacing.md)
                .padding(bottom = Spacing.md),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = Spacing.xs, top = Spacing.xs, bottom = Spacing.sm),
            )
            actions.forEach { action ->
                ActionRow(action = action, onDismiss = onDismiss)
            }
        }
    }
}

@Composable
private fun ActionRow(action: SheetAction, onDismiss: () -> Unit) {
    val sieva = MaterialTheme.sieva
    val tint = if (action.destructive) sieva.danger else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.lg))
            .clickable {
                action.onClick()
                onDismiss()
            }
            .padding(horizontal = Spacing.sm, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Icon(
            painterResource(action.iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.size(Spacing.md))
        Text(action.label, style = MaterialTheme.typography.titleMedium, color = tint)
    }
}
