package dev.loklifay.sieva.ui.screens.scan

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import com.composables.icons.lucide.R as LucideR
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.loklifay.sieva.R
import dev.loklifay.sieva.engine.model.ScanPhase
import dev.loklifay.sieva.engine.model.ScanProgress
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.ScanState
import dev.loklifay.sieva.scan.labelRes
import dev.loklifay.sieva.ui.theme.Radius
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.ui.theme.sieva
import javax.inject.Inject

@HiltViewModel
class ScanningViewModel @Inject constructor(private val controller: ScanController) : ViewModel() {
    val state = controller.state
    fun cancel(run: Long) = controller.cancel(run)
    fun retry() = controller.retry()
}

@Composable
fun ScanningScreen(
    onFinish: () -> Unit,
    onCancel: () -> Unit,
    viewModel: ScanningViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentOnFinish by rememberUpdatedState(onFinish)
    val currentOnCancel by rememberUpdatedState(onCancel)

    val finished = state is ScanState.Done
    val cancelled = state is ScanState.Idle
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // A screen under a back gesture is not resumed, and the gesture decides where it leads.
    LaunchedEffect(finished, cancelled) {
        when {
            finished -> lifecycle.withResumed { currentOnFinish() }
            cancelled -> lifecycle.withResumed { currentOnCancel() }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(Spacing.xl),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (val current = state) {
                is ScanState.Scanning -> ScanningBody(current.progress, current.overall) {
                    viewModel.cancel(current.run)
                }
                is ScanState.Error -> ErrorBody(onRetry = viewModel::retry, onBack = onCancel)
                else -> Unit
            }
        }
    }
}

@Composable
private fun ColumnScope.ScanningBody(progress: ScanProgress, overall: Float, onCancel: () -> Unit) {
    val determinate = progress.phase != ScanPhase.SCANNING
    val shown by animateFloatAsState(overall, tween(300), label = "progress")

    Text(
        stringResource(R.string.scanning_title),
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
    )
    Spacer(Modifier.height(Spacing.sm))
    Text(
        stringResource(progress.phase.labelRes()),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.sieva.textMuted,
    )
    Spacer(Modifier.height(Spacing.xxl))

    if (determinate) {
        Text(
            stringResource(R.string.scan_threshold_value, (shown * PERCENT).toInt()),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(Spacing.md))
        LinearProgressIndicator(
            progress = { shown },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            trackColor = MaterialTheme.sieva.surfaceSunken,
        )
        Spacer(Modifier.height(Spacing.sm))
        Text(
            stringResource(R.string.scanning_count, progress.current, progress.total),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.sieva.textMuted,
        )
    } else {
        LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth().height(6.dp),
            trackColor = MaterialTheme.sieva.surfaceSunken,
        )
    }

    Spacer(Modifier.height(Spacing.xxl))
    OutlinedButton(
        onClick = onCancel,
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
        shape = RoundedCornerShape(Radius.xl),
    ) {
        Text(stringResource(R.string.scanning_cancel))
    }
}

@Composable
private fun ColumnScope.ErrorBody(onRetry: () -> Unit, onBack: () -> Unit) {
    Icon(
        painterResource(LucideR.drawable.lucide_ic_image_off),
        contentDescription = null,
        tint = MaterialTheme.sieva.danger,
        modifier = Modifier.size(40.dp),
    )
    Spacer(Modifier.height(Spacing.lg))
    Text(
        stringResource(R.string.scan_error_title),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
    )
    Spacer(Modifier.height(Spacing.sm))
    Text(
        stringResource(R.string.scan_error_text),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.sieva.textMuted,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(Spacing.xl))
    Button(
        onClick = onRetry,
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
        shape = RoundedCornerShape(Radius.xl),
    ) {
        Text(stringResource(R.string.action_retry), style = MaterialTheme.typography.labelLarge)
    }
    Spacer(Modifier.height(Spacing.sm))
    OutlinedButton(
        onClick = onBack,
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
        shape = RoundedCornerShape(Radius.xl),
    ) {
        Text(stringResource(R.string.action_back))
    }
}

private const val PERCENT = 100
