package dev.loklifay.sieva.scan

import androidx.annotation.StringRes
import dev.loklifay.sieva.R
import dev.loklifay.sieva.engine.model.ScanPhase

/** The label of a phase, shared by the scanning screen and the progress notification. */
@StringRes
fun ScanPhase.labelRes(): Int = when (this) {
    ScanPhase.SCANNING -> R.string.scanning_phase_scanning
    ScanPhase.HASHING -> R.string.scanning_phase_hashing
    ScanPhase.COMPARING -> R.string.scanning_phase_comparing
    ScanPhase.VERIFYING -> R.string.scanning_phase_verifying
    ScanPhase.DONE -> R.string.scanning_phase_done
}
