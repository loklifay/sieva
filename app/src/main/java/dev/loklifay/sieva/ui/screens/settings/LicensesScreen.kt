package dev.loklifay.sieva.ui.screens.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as LucideR
import dev.loklifay.sieva.R
import dev.loklifay.sieva.ui.components.BackTopBar
import dev.loklifay.sieva.ui.theme.Radius
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.ui.theme.sieva
import dev.loklifay.sieva.util.Links
import dev.loklifay.sieva.util.openSafely

/** Sieva's own licence, then the bundled components grouped by licence, since a group shares its terms. */
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState()),
        ) {
            BackTopBar(title = stringResource(R.string.settings_licenses), onBack = onBack)
            Column(
                Modifier.padding(horizontal = Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                LicenseCard(
                    title = APP_NAME,
                    badge = APP_LICENSE,
                    iconRes = LucideR.drawable.lucide_ic_scale,
                ) {
                    Text(stringResource(R.string.licenses_app_body), style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        LinkPill(
                            label = stringResource(R.string.licenses_read_gpl),
                            iconRes = LucideR.drawable.lucide_ic_book_open,
                            onClick = { uriHandler.openSafely(Links.GPL) },
                        )
                        LinkPill(
                            label = stringResource(R.string.settings_source_code),
                            iconRes = LucideR.drawable.lucide_ic_code_xml,
                            onClick = { uriHandler.openSafely(Links.REPOSITORY) },
                        )
                    }
                }
                Text(
                    stringResource(R.string.licenses_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.sieva.textMuted,
                    modifier = Modifier.padding(top = Spacing.sm, start = Spacing.xxs),
                )
                ComponentGroup(
                    license = stringResource(R.string.licenses_apache),
                    iconRes = LucideR.drawable.lucide_ic_feather,
                    components = APACHE_COMPONENTS,
                    onReadLicense = { uriHandler.openSafely(Links.APACHE) },
                )
                ComponentGroup(
                    license = stringResource(R.string.licenses_mit_isc),
                    iconRes = LucideR.drawable.lucide_ic_shapes,
                    components = MIT_ISC_COMPONENTS,
                    onReadLicense = { uriHandler.openSafely(Links.LUCIDE_LICENSE) },
                )
                Spacer(Modifier.height(Spacing.xl))
            }
        }
    }
}

@Composable
private fun LicenseCard(
    title: String,
    badge: String,
    iconRes: Int,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(Radius.xl)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, MaterialTheme.sieva.border, shape)
            .padding(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.sieva.textMuted,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.size(Spacing.md))
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(
                badge,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.sieva.textMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(Radius.pill))
                    .border(1.dp, MaterialTheme.sieva.border, RoundedCornerShape(Radius.pill))
                    .padding(horizontal = Spacing.sm, vertical = Spacing.xxs),
            )
        }
        content()
    }
}

@Composable
private fun ComponentGroup(license: String, iconRes: Int, components: List<String>, onReadLicense: () -> Unit) {
    LicenseCard(title = license, badge = components.size.toString(), iconRes = iconRes) {
        components.forEach { component ->
            Text(
                component,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.sieva.textMuted,
            )
        }
        LinkPill(
            label = stringResource(R.string.licenses_read),
            iconRes = LucideR.drawable.lucide_ic_arrow_up_right,
            onClick = onReadLicense,
        )
    }
}

@Composable
private fun LinkPill(label: String, iconRes: Int, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Radius.pill)
    Row(
        Modifier
            .clip(shape)
            .border(1.dp, MaterialTheme.sieva.border, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.md, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.size(Spacing.xs))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

// Product names and licence identifiers are proper names, the same in every language.
private const val APP_NAME = "Sieva"
private const val APP_LICENSE = "GPL-3.0-or-later"

/** From the release runtime classpath (`:app:dependencies`). Licences as each project publishes them. */
private val APACHE_COMPONENTS = listOf(
    "AndroidX — Activity, AppCompat, Core, Compose, Lifecycle, Navigation, DataStore, ExifInterface, " +
        "SplashScreen, Hilt",
    "Dagger Hilt",
    "Kotlin, kotlinx.coroutines, kotlinx.serialization, kotlinx.atomicfu",
    "Coil",
    "Accompanist Drawable Painter, Okio, Guava, JSpecify, javax.inject",
)

/** The glyphs are Lucide's (ISC, the Feather-derived ones MIT). The Android packaging is MIT. */
private val MIT_ISC_COMPONENTS = listOf("Lucide icons, packaged by Composables (icons-lucide-android)")
