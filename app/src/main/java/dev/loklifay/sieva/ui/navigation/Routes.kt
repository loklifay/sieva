package dev.loklifay.sieva.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
object ScanRoute

@Serializable
data class SettingsRoute(val showUpdate: Boolean = false)

@Serializable
object LicensesRoute

@Serializable
object ScanningRoute

@Serializable
object ResultsRoute

/** [imageId] is the copy to open at, or -1 for the group's first copy (e.g. opened from the header). */
@Serializable
data class ViewerRoute(val groupId: Int, val imageId: Long = -1L)
