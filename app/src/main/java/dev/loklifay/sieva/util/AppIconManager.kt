package dev.loklifay.sieva.util

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Switches the launcher icon by enabling one activity-alias and disabling the other.
 * The enabled alias is the persistent record, so no preference is stored.
 */
@Singleton
class AppIconManager @Inject constructor(@param:ApplicationContext private val context: Context) {

    enum class AppIcon(val aliasName: String) {
        LIGHT(".MainActivityLightAlias"),
        DARK(".MainActivityDarkAlias"),
    }

    private val packageName = context.packageName

    fun getCurrentIcon(): AppIcon = AppIcon.entries.firstOrNull { icon ->
        val state = context.packageManager.getComponentEnabledSetting(componentOf(icon))
        state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
            (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && icon == AppIcon.LIGHT)
    } ?: AppIcon.LIGHT

    /**
     * Enables the target alias before disabling the others, so a launcher entry always exists.
     * Applies every state, since an interrupted switch can leave both aliases disabled.
     */
    fun setIcon(icon: AppIcon) {
        val ordered = listOf(icon) + AppIcon.entries.filter { it != icon }
        val packageManager = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.setComponentEnabledSettings(
                ordered.map { entry ->
                    PackageManager.ComponentEnabledSetting(
                        componentOf(entry),
                        stateFor(entry, icon),
                        PackageManager.DONT_KILL_APP,
                    )
                },
            )
        } else {
            ordered.forEach { entry ->
                packageManager.setComponentEnabledSetting(
                    componentOf(entry),
                    stateFor(entry, icon),
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
    }

    private fun componentOf(icon: AppIcon) = ComponentName(packageName, "$packageName${icon.aliasName}")

    private fun stateFor(entry: AppIcon, target: AppIcon) = if (entry == target) {
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    } else {
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }
}
