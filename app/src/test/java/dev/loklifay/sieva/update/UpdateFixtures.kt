package dev.loklifay.sieva.update

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow

internal fun idleUpdates(state: UpdateState = UpdateState()): AppUpdates =
    mockk { every { this@mockk.state } returns MutableStateFlow(state) }

internal fun testRelease(notes: String = "### New") = AppRelease(
    versionName = "9999.1.2",
    versionCode = 99_990_102,
    notes = notes,
    apkUrl = "https://github.com/sieva.apk",
    sizeBytes = 2_559_517,
    sha256 = "0".repeat(64),
)
