package dev.loklifay.sieva.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.composables.icons.lucide.R as LucideR
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.loklifay.sieva.BuildConfig
import dev.loklifay.sieva.R
import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.ui.components.Panel
import dev.loklifay.sieva.ui.components.PanelDivider
import dev.loklifay.sieva.ui.components.PanelIconSize
import dev.loklifay.sieva.ui.components.PanelLabel
import dev.loklifay.sieva.ui.components.PanelRow
import dev.loklifay.sieva.ui.components.SwitchRow
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.ui.theme.sieva
import dev.loklifay.sieva.update.AppRelease
import dev.loklifay.sieva.update.AppUpdates
import dev.loklifay.sieva.update.UpdateProblem
import dev.loklifay.sieva.update.UpdateStage
import dev.loklifay.sieva.update.UpdateState
import dev.loklifay.sieva.util.formatBytes
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class UpdateViewModel @Inject constructor(updates: AppUpdates, settings: SettingsRepository) : ViewModel() {
    val isSupported: Boolean = updates.isSupported
    val state: StateFlow<UpdateState> = updates.state
    val busy: StateFlow<Boolean> = updates.busy.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Null until the setting is read. */
    val autoCheck: StateFlow<Boolean?> = settings.updateAutoCheck
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val lastCheckMs: StateFlow<Long?> = settings.updateLastCheckMs
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val actions = UpdateActions(
        check = updates::check,
        download = updates::download,
        cancel = updates::cancelDownload,
        install = updates::install,
        setAutoCheck = updates::setAutoCheck,
    )
}

class UpdateActions(
    val check: () -> Unit,
    val download: () -> Unit,
    val cancel: () -> Unit,
    val install: () -> Unit,
    val setAutoCheck: (Boolean) -> Unit,
)

@Composable
fun UpdateSection(
    state: UpdateState,
    busy: Boolean,
    autoCheck: Boolean?,
    lastCheckMs: Long?,
    actions: UpdateActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        PanelLabel(stringResource(R.string.update_section))
        Panel {
            val downloaded = state.release != null && state.stage == UpdateStage.Downloaded
            PanelRow(
                iconRes = if (downloaded) {
                    LucideR.drawable.lucide_ic_package_check
                } else {
                    LucideR.drawable.lucide_ic_download
                },
                title = updateTitle(state),
                hint = updateHint(state, busy, lastCheckMs),
            ) { UpdateButton(state, busy, actions) }
            state.release?.let { WhatsNew(it) }
            (state.stage as? UpdateStage.Downloading)?.let { ProgressLine(it.fraction) }
            PanelDivider()
            SwitchRow(
                title = stringResource(R.string.update_auto_check),
                hint = stringResource(
                    if (autoCheck == true) R.string.update_auto_check_on else R.string.update_auto_check_off,
                ),
                iconRes = LucideR.drawable.lucide_ic_refresh_cw,
                checked = autoCheck ?: false,
                enabled = autoCheck != null,
                onCheckedChange = actions.setAutoCheck,
            )
        }
    }
}

@Composable
private fun updateTitle(state: UpdateState): String {
    val release = state.release ?: return stringResource(R.string.settings_version, BuildConfig.VERSION_NAME)
    return stringResource(
        if (state.stage == UpdateStage.Downloaded) R.string.update_downloaded else R.string.update_found,
        release.versionName,
    )
}

@Composable
private fun updateHint(state: UpdateState, busy: Boolean, lastCheckMs: Long?): String = when {
    state.checking -> stringResource(R.string.update_checking)
    state.problem != null -> stringResource(state.problem.messageRes())
    state.release != null -> releaseHint(state.release, state.stage, busy)
    state.upToDate -> stringResource(R.string.update_latest)
    lastCheckMs != null -> stringResource(R.string.update_last_check, formatMoment(lastCheckMs))
    else -> stringResource(R.string.update_never_checked)
}

@Composable
private fun releaseHint(release: AppRelease, stage: UpdateStage, busy: Boolean): String {
    val context = LocalContext.current
    val size = formatBytes(context, release.sizeBytes).replace(' ', '\u00A0')
    return when (stage) {
        UpdateStage.Available -> stringResource(R.string.update_found_hint, BuildConfig.VERSION_NAME, size)
        is UpdateStage.Downloading -> stringResource(
            R.string.update_progress,
            formatBytes(context, (release.sizeBytes * stage.fraction).toLong()),
            size,
        )
        UpdateStage.Downloaded -> stringResource(if (busy) R.string.update_busy else R.string.update_confirm_hint)
    }
}

private fun UpdateProblem.messageRes(): Int = when (this) {
    UpdateProblem.CHECK -> R.string.update_check_failed
    UpdateProblem.DOWNLOAD -> R.string.update_download_failed
    UpdateProblem.INSTALL -> R.string.update_install_failed
}

@Composable
private fun formatMoment(epochMs: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(epochMs, locale) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(epochMs))
    }
}

@Composable
private fun UpdateButton(state: UpdateState, busy: Boolean, actions: UpdateActions) {
    when {
        state.checking -> CircularProgressIndicator(Modifier.size(PanelIconSize), strokeWidth = 2.dp)
        state.release == null -> QuietButton(R.string.update_check, actions.check)
        state.stage is UpdateStage.Downloading -> QuietButton(R.string.action_cancel, actions.cancel)
        state.stage == UpdateStage.Downloaded -> StrongButton(R.string.update_install, actions.install, !busy)
        else -> StrongButton(R.string.update_download, actions.download)
    }
}

@Composable
private fun QuietButton(labelRes: Int, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, contentPadding = BUTTON_PADDING, modifier = Modifier.heightIn(BUTTON_HEIGHT)) {
        Text(stringResource(labelRes), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun StrongButton(labelRes: Int, onClick: () -> Unit, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        contentPadding = BUTTON_PADDING,
        modifier = Modifier.heightIn(BUTTON_HEIGHT),
    ) {
        Text(stringResource(labelRes), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun WhatsNew(release: AppRelease) {
    val notes = remember(release.notes) { releaseNotes(release.notes) }
    if (notes.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { open = !open }
            .padding(start = TEXT_INDENT, end = Spacing.lg, top = Spacing.sm, bottom = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xxs),
    ) {
        Text(stringResource(R.string.update_whats_new), style = MaterialTheme.typography.labelLarge)
        Icon(
            painterResource(
                if (open) LucideR.drawable.lucide_ic_chevron_up else LucideR.drawable.lucide_ic_chevron_down,
            ),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
        )
    }
    AnimatedVisibility(visible = open) {
        Column(
            Modifier.padding(start = TEXT_INDENT, end = Spacing.lg, bottom = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) { notes.forEach { Note(it) } }
    }
}

@Composable
private fun Note(note: NoteLine) {
    if (note.style == NoteStyle.HEADING) {
        Text(note.text, style = MaterialTheme.typography.labelLarge)
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        if (note.style == NoteStyle.BULLET) Text("•", style = MaterialTheme.typography.bodyMedium, color = color)
        Text(note.text, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

@Composable
private fun ProgressLine(fraction: Float) {
    Box(Modifier.fillMaxWidth().height(3.dp).background(MaterialTheme.sieva.surfaceSunken)) {
        Box(Modifier.fillMaxWidth(fraction).height(3.dp).background(MaterialTheme.colorScheme.primary))
    }
}

private val TEXT_INDENT = Spacing.lg + PanelIconSize + Spacing.md
private val BUTTON_HEIGHT = 36.dp
private val BUTTON_PADDING = PaddingValues(horizontal = Spacing.lg)
