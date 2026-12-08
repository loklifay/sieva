package dev.loklifay.sieva.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.loklifay.sieva.ui.theme.Radius
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.ui.theme.sieva

/** A selectable row: title, optional hint, and a trailing mark that fills in when chosen. */
@Composable
fun OptionCard(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    leadingIconRes: Int? = null,
) {
    val sieva = MaterialTheme.sieva
    val border by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primary else sieva.border,
        label = "optionBorder",
    )
    val fill by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,
        label = "optionFill",
    )
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.xl))
            .background(fill)
            .border(if (selected) 1.5.dp else 1.dp, border, RoundedCornerShape(Radius.xl))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = Spacing.md, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIconRes != null) {
            Icon(
                painterResource(leadingIconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp),
            )
            androidx.compose.foundation.layout.Spacer(Modifier.size(Spacing.md))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (hint != null) {
                Text(
                    hint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.sieva.textMuted,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        RadioMark(selected)
    }
}

/** The ring-and-dot selection mark used by [OptionCard]. */
@Composable
fun RadioMark(selected: Boolean, modifier: Modifier = Modifier) {
    val ring by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.sieva.borderStrong,
        label = "radioRing",
    )
    Box(
        modifier
            .size(20.dp)
            .clip(RoundedCornerShape(Radius.pill))
            .border(if (selected) 6.dp else 1.5.dp, ring, RoundedCornerShape(Radius.pill)),
    )
}
