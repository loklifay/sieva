package dev.loklifay.sieva.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.SingletonImageLoader
import dev.loklifay.sieva.engine.model.GalleryImage
import kotlinx.coroutines.launch

/**
 * On every resume, runs [dropInaccessible] and evicts the cached decodes of the images it dropped.
 * Narrowing a partial grant in Settings does not restart the process.
 */
@Composable
fun DropInaccessibleOnResume(dropInaccessible: suspend () -> List<GalleryImage>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentDropInaccessible by rememberUpdatedState(dropInaccessible)
    LifecycleResumeEffect(context) {
        val job = scope.launch {
            val dropped = currentDropInaccessible()
            if (dropped.isNotEmpty()) SingletonImageLoader.get(context).evictGalleryImages(dropped)
        }
        onPauseOrDispose { job.cancel() }
    }
}
