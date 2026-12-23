package dev.loklifay.sieva.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as LucideR
import dev.loklifay.sieva.ui.theme.Radius
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.ui.theme.sieva

/** Size of a row's leading glyph in a [Panel]. [PanelDivider] indents to the text past it. */
val PanelIconSize = 20.dp

/** A group of rows on one raised rounded surface. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.xxl))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        content = content,
    )
}

/** The quiet heading above a [Panel]. */
@Composable
fun PanelLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.sieva.textMuted,
        modifier = modifier.padding(start = Spacing.lg, top = Spacing.xl, bottom = Spacing.sm),
    )
}

/** A hairline between [Panel] rows, indented to the text so the glyphs read as one column. */
@Composable
fun PanelDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier.padding(start = Spacing.lg + PanelIconSize + Spacing.md),
        color = MaterialTheme.sieva.border,
    )
}

/**
 * A [Panel] row: glyph, title, optional hint, and [trailing] content. Clickable when [onClick] is given.
 * A toggle passes its own `toggleable` modifier.
 */
@Composable
fun PanelRow(
    iconRes: Int,
    title: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = Spacing.lg, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = null,
            tint = MaterialTheme.sieva.textMuted,
            modifier = Modifier.size(PanelIconSize),
        )
        Spacer(Modifier.width(Spacing.md))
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
        Spacer(Modifier.width(Spacing.md))
        trailing()
    }
}

@Composable
fun SwitchRow(
    title: String,
    iconRes: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    enabled: Boolean = true,
) {
    PanelRow(
        iconRes = iconRes,
        title = title,
        hint = hint,
        modifier = modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        ),
    ) { Switch(checked = checked, onCheckedChange = null, enabled = enabled) }
}

/** The trailing chevron of a row that opens something. */
@Composable
fun PanelChevron(modifier: Modifier = Modifier, iconRes: Int = LucideR.drawable.lucide_ic_chevron_right) {
    Icon(
        painterResource(iconRes),
        contentDescription = null,
        tint = MaterialTheme.sieva.textMuted,
        modifier = modifier
            .size(18.dp)
            .then(if (iconRes == LucideR.drawable.lucide_ic_chevron_right) Modifier.mirroredInRtl() else Modifier),
    )
}
