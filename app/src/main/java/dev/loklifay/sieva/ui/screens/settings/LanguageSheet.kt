package dev.loklifay.sieva.ui.screens.settings

import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.composables.icons.lucide.R as LucideR
import dev.loklifay.sieva.R
import dev.loklifay.sieva.ui.components.rememberFullSheetState
import dev.loklifay.sieva.ui.components.RadioMark
import dev.loklifay.sieva.ui.theme.Radius
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.ui.theme.sieva

/**
 * The languages the app is translated into, in picker order. [tag] is the BCP-47 tag from
 * `xml/locales_config.xml` (a test keeps the two in sync).
 */
enum class AppLanguage(val tag: String?, @param:DrawableRes val flagRes: Int?, val endonym: String?) {
    SYSTEM(null, null, null),
    ARABIC("ar", R.drawable.flag_eg, "العربية"),
    GERMAN("de", R.drawable.flag_de, "Deutsch"),
    ENGLISH("en", R.drawable.flag_gb, "English"),
    SPANISH("es", R.drawable.flag_es, "Español"),
    PERSIAN("fa", R.drawable.flag_ir, "فارسی"),
    FRENCH("fr", R.drawable.flag_fr, "Français"),
    HINDI("hi", R.drawable.flag_in, "हिन्दी"),
    INDONESIAN("id", R.drawable.flag_id, "Bahasa Indonesia"),
    JAPANESE("ja", R.drawable.flag_jp, "日本語"),
    KOREAN("ko", R.drawable.flag_kr, "한국어"),
    BURMESE("my", R.drawable.flag_mm, "မြန်မာ"),
    POLISH("pl", R.drawable.flag_pl, "Polski"),
    PORTUGUESE("pt-PT", R.drawable.flag_pt, "Português"),
    RUSSIAN("ru", R.drawable.flag_ru, "Русский"),
    TURKISH("tr", R.drawable.flag_tr, "Türkçe"),
    UKRAINIAN("uk", R.drawable.flag_ua, "Українська"),
    URDU("ur", R.drawable.flag_pk, "اردو"),
    VIETNAMESE("vi", R.drawable.flag_vn, "Tiếng Việt"),
    CHINESE("zh-Hans", R.drawable.flag_cn, "中文"),
    ;

    companion object {
        /**
         * The app's own language, or [SYSTEM] when it follows the device. Matched on the language alone:
         * a tag may come back with a region or script added, and Indonesian as the legacy "in".
         */
        fun current(): AppLanguage {
            val locale = AppCompatDelegate.getApplicationLocales()[0] ?: return SYSTEM
            val language = if (locale.language == "in") "id" else locale.language
            return entries.firstOrNull { it.tag?.substringBefore('-') == language } ?: SYSTEM
        }

        /** Applies [language] to the whole app. AppCompat recreates the activity and persists the choice. */
        fun apply(language: AppLanguage) {
            val locales = language.tag?.let(LocaleListCompat::forLanguageTags) ?: LocaleListCompat.getEmptyLocaleList()
            AppCompatDelegate.setApplicationLocales(locales)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageSheet(
    selected: AppLanguage,
    onSelect: (AppLanguage) -> Unit,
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
                .padding(horizontal = Spacing.md),
        ) {
            Text(
                stringResource(R.string.settings_language),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = Spacing.xs, top = Spacing.xs, bottom = Spacing.sm),
            )
            LazyColumn(Modifier.selectableGroup().padding(bottom = Spacing.md)) {
                items(AppLanguage.entries, key = { it.name }) { language ->
                    LanguageRow(
                        language = language,
                        selected = language == selected,
                        onClick = {
                            onDismiss()
                            if (language != selected) onSelect(language)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LanguageRow(language: AppLanguage, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.lg))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = Spacing.sm, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LanguageBadge(language.flagRes)
        Spacer(Modifier.size(Spacing.md))
        Text(
            language.endonym ?: stringResource(R.string.settings_language_system),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        RadioMark(selected)
    }
}

/**
 * The flag, or for the system choice a globe in a frame of the same size, so the names line up.
 * [small] is the settings row's size. The sheet's rows use the full one.
 */
@Composable
internal fun LanguageBadge(@DrawableRes flagRes: Int?, small: Boolean = false) {
    val shape = RoundedCornerShape(Radius.sm)
    val scale = if (small) SMALL_FLAG else 1f
    val frame = Modifier
        .size(width = FLAG_WIDTH * scale, height = FLAG_HEIGHT * scale)
        .clip(shape)
        .border(1.dp, MaterialTheme.sieva.border, shape)
    if (flagRes == null) {
        Box(frame.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(LucideR.drawable.lucide_ic_globe),
                contentDescription = null,
                tint = MaterialTheme.sieva.textMuted,
                modifier = Modifier.height(14.dp * scale),
            )
        }
    } else {
        Image(
            painterResource(flagRes),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = frame,
        )
    }
}

// The source flags are 80×53, a 3:2 frame.
private val FLAG_WIDTH = 30.dp
private val FLAG_HEIGHT = 20.dp
private const val SMALL_FLAG = 0.8f
