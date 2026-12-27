package dev.loklifay.sieva.ui.screens.settings

import android.os.Build
import androidx.compose.foundation.Image
import dev.loklifay.sieva.ui.components.PanelRow
import dev.loklifay.sieva.ui.components.SwitchRow
import dev.loklifay.sieva.ui.components.PanelLabel
import dev.loklifay.sieva.ui.components.PanelDivider
import dev.loklifay.sieva.ui.components.PanelChevron
import dev.loklifay.sieva.ui.components.Panel
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.composables.icons.lucide.R as LucideR
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.loklifay.sieva.BuildConfig
import dev.loklifay.sieva.R
import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.data.settings.ThemeMode
import dev.loklifay.sieva.ui.components.BackTopBar
import dev.loklifay.sieva.ui.components.IconPillOption
import dev.loklifay.sieva.ui.components.IconPillTile
import dev.loklifay.sieva.ui.theme.Radius
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.ui.theme.sieva
import dev.loklifay.sieva.util.AppIconManager
import dev.loklifay.sieva.util.AppIconManager.AppIcon
import dev.loklifay.sieva.util.Links
import dev.loklifay.sieva.util.openSafely
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val appIconManager: AppIconManager,
) : ViewModel() {
    val themeMode: StateFlow<ThemeMode> = settings.themeMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.SYSTEM)

    /** Null until the setting is read: a failed read is retried, and the switch is not offered meanwhile. */
    val cacheEnabled: StateFlow<Boolean?> = settings.cacheEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val colorGateEnabled: StateFlow<Boolean> = settings.colorGateEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Null until the setting is read. */
    val locationWarningEnabled: StateFlow<Boolean?> = settings.locationWarningEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    // The enabled alias is the source of truth, mirrored into state for the picker.
    private val _appIcon = MutableStateFlow(appIconManager.getCurrentIcon())
    val appIcon: StateFlow<AppIcon> = _appIcon.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settings.saveThemeMode(mode) }
    }

    fun setCacheEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.saveCacheEnabled(enabled) }
    }

    fun setColorGateEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.saveColorGateEnabled(enabled) }
    }

    fun setLocationWarningEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.saveLocationWarningEnabled(enabled) }
    }

    fun setAppIcon(icon: AppIcon) {
        appIconManager.setIcon(icon)
        _appIcon.value = icon
    }
}

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenLicenses: () -> Unit,
    showUpdate: Boolean = false,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val uriHandler = LocalUriHandler.current
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val cacheEnabled by viewModel.cacheEnabled.collectAsStateWithLifecycle()
    val colorGateEnabled by viewModel.colorGateEnabled.collectAsStateWithLifecycle()
    val locationWarningEnabled by viewModel.locationWarningEnabled.collectAsStateWithLifecycle()
    val appIcon by viewModel.appIcon.collectAsStateWithLifecycle()
    // Read afresh on each composition: a change recreates the activity, so there is nothing to observe.
    val language = AppLanguage.current()
    var showLanguageSheet by remember { mutableStateOf(false) }

    val themeOptions = listOf(
        IconPillOption(
            key = ThemeMode.SYSTEM.name,
            label = stringResource(R.string.settings_theme_system),
            iconRes = LucideR.drawable.lucide_ic_monitor,
        ),
        IconPillOption(
            key = ThemeMode.LIGHT.name,
            label = stringResource(R.string.settings_theme_light),
            iconRes = LucideR.drawable.lucide_ic_sun,
        ),
        IconPillOption(
            key = ThemeMode.DARK.name,
            label = stringResource(R.string.settings_theme_dark),
            iconRes = LucideR.drawable.lucide_ic_moon,
        ),
    )

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState()),
        ) {
            BackTopBar(title = stringResource(R.string.settings_title), onBack = onBack)

            Column(Modifier.padding(horizontal = Spacing.lg)) {
                PanelLabel(stringResource(R.string.settings_appearance), Modifier.padding(top = Spacing.sm))
                Panel {
                    IconPillTile(
                        title = stringResource(R.string.settings_theme),
                        iconRes = LucideR.drawable.lucide_ic_sun_moon,
                        selectedKey = themeMode.name,
                        options = themeOptions,
                        onSelect = { viewModel.setThemeMode(ThemeMode.valueOf(it)) },
                        modifier = Modifier.padding(
                            start = Spacing.lg,
                            end = Spacing.md,
                            top = Spacing.md,
                            bottom = Spacing.sm,
                        ),
                    )
                    PanelDivider()
                    PanelRow(
                        iconRes = LucideR.drawable.lucide_ic_languages,
                        title = stringResource(R.string.settings_language),
                        onClick = { showLanguageSheet = true },
                    ) {
                        LanguageBadge(language.flagRes, small = true)
                        Spacer(Modifier.width(Spacing.sm))
                        Text(
                            language.endonym ?: stringResource(R.string.settings_language_system),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.sieva.textMuted,
                        )
                        Spacer(Modifier.width(Spacing.xs))
                        PanelChevron()
                    }
                    PanelDivider()
                    PanelRow(
                        iconRes = LucideR.drawable.lucide_ic_images,
                        title = stringResource(R.string.app_icon_title),
                    ) {
                        IconOption(
                            label = stringResource(R.string.app_icon_light),
                            foregroundRes = R.drawable.ic_launcher_fg,
                            background = colorResource(R.color.ic_launcher_bg_light),
                            selected = appIcon == AppIcon.LIGHT,
                            onClick = { viewModel.setAppIcon(AppIcon.LIGHT) },
                        )
                        Spacer(Modifier.width(Spacing.sm))
                        IconOption(
                            label = stringResource(R.string.app_icon_dark),
                            foregroundRes = R.drawable.ic_launcher_dark_fg,
                            background = colorResource(R.color.ic_launcher_bg_dark),
                            selected = appIcon == AppIcon.DARK,
                            onClick = { viewModel.setAppIcon(AppIcon.DARK) },
                        )
                    }
                }

                PanelLabel(stringResource(R.string.settings_scanning))
                Panel {
                    SwitchRow(
                        title = stringResource(R.string.settings_cache),
                        hint = stringResource(R.string.settings_cache_hint),
                        iconRes = LucideR.drawable.lucide_ic_database_zap,
                        // Drawn at the default while unread, so a normal open changes only the enabled look.
                        checked = cacheEnabled ?: true,
                        enabled = cacheEnabled != null,
                        onCheckedChange = viewModel::setCacheEnabled,
                    )
                }

                // Android 9 and below never redact the location.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    PanelLabel(stringResource(R.string.settings_deletion))
                    Panel {
                        SwitchRow(
                            title = stringResource(R.string.settings_location_warning),
                            hint = stringResource(R.string.settings_location_warning_hint),
                            iconRes = LucideR.drawable.lucide_ic_map_pin,
                            checked = locationWarningEnabled ?: false,
                            enabled = locationWarningEnabled != null,
                            onCheckedChange = viewModel::setLocationWarningEnabled,
                        )
                    }
                }

                PanelLabel(stringResource(R.string.settings_experiments))
                Panel {
                    SwitchRow(
                        title = stringResource(R.string.settings_color_gate),
                        hint = stringResource(R.string.settings_color_gate_hint),
                        iconRes = LucideR.drawable.lucide_ic_flask_conical,
                        checked = colorGateEnabled,
                        onCheckedChange = viewModel::setColorGateEnabled,
                    )
                }

                UpdateSection(scrollTo = showUpdate)

                PanelLabel(stringResource(R.string.settings_about))
                Panel {
                    PanelRow(
                        iconRes = LucideR.drawable.lucide_ic_code_xml,
                        title = stringResource(R.string.settings_source_code),
                        hint = stringResource(R.string.settings_source_code_desc),
                        onClick = { uriHandler.openSafely(Links.REPOSITORY) },
                    ) { PanelChevron(iconRes = LucideR.drawable.lucide_ic_arrow_up_right) }
                    PanelDivider()
                    PanelRow(
                        iconRes = LucideR.drawable.lucide_ic_scale,
                        title = stringResource(R.string.settings_licenses),
                        hint = stringResource(R.string.settings_licenses_desc),
                        onClick = onOpenLicenses,
                    ) { PanelChevron() }
                }
                Footer()
            }
        }
    }

    if (showLanguageSheet) {
        LanguageSheet(
            selected = language,
            onSelect = AppLanguage::apply,
            onDismiss = { showLanguageSheet = false },
        )
    }
}

@Composable
private fun UpdateSection(scrollTo: Boolean, viewModel: UpdateViewModel = hiltViewModel()) {
    if (!viewModel.isSupported) return
    val state by viewModel.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val autoCheck by viewModel.autoCheck.collectAsStateWithLifecycle()
    val lastCheckMs by viewModel.lastCheckMs.collectAsStateWithLifecycle()
    val requester = remember { BringIntoViewRequester() }
    var scrollPending by rememberSaveable { mutableStateOf(scrollTo) }
    LaunchedEffect(Unit) {
        if (scrollPending) requester.bringIntoView()
        scrollPending = false
    }
    UpdateSection(
        state = state,
        busy = busy,
        autoCheck = autoCheck,
        lastCheckMs = lastCheckMs,
        actions = viewModel.actions,
        modifier = Modifier.bringIntoViewRequester(requester),
    )
}

/** Version and the privacy promise, quietly at the end. */
@Composable
private fun Footer() {
    Column(
        Modifier.fillMaxWidth().padding(top = Spacing.xl, bottom = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Sieva · " + stringResource(R.string.settings_version, BuildConfig.VERSION_NAME),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.sieva.textMuted,
        )
        Text(
            stringResource(R.string.settings_privacy),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.sieva.textMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Spacing.xxs, start = Spacing.lg, end = Spacing.lg),
        )
    }
}

/** One launcher icon to pick, small, with a check badge when chosen. */
@Composable
private fun IconOption(
    label: String,
    foregroundRes: Int,
    background: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(Radius.md)
    Box(
        Modifier
            .clip(shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    ) {
        Image(
            painter = painterResource(foregroundRes),
            contentDescription = label,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(ICON_PREVIEW)
                .clip(shape)
                .background(background)
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.sieva.border,
                    shape = shape,
                ),
        )
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(2.dp)
                    .size(14.dp)
                    .clip(RoundedCornerShape(Radius.pill))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(LucideR.drawable.lucide_ic_check),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(10.dp),
                )
            }
        }
    }
}

private val ICON_PREVIEW = 36.dp
