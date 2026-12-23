package dev.loklifay.sieva.ui.screens.viewer

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import com.composables.icons.lucide.R as LucideR
import dev.loklifay.sieva.R
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.ui.components.MediaThumbnail
import dev.loklifay.sieva.ui.theme.Spacing
import dev.loklifay.sieva.util.SievaLog
import dev.loklifay.sieva.util.formatDuration
import kotlinx.coroutines.delay
import java.io.IOException

internal enum class PlaybackStatus { IDLE, PREPARING, READY, FAILED }

/** Opens the player on the first play. Main thread only. */
@Stable
internal class MediaPlayback(private val context: Context, private val item: MediaItem) {
    var status by mutableStateOf(PlaybackStatus.IDLE)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(item.durationMs)
        private set
    var aspect by mutableFloatStateOf(item.aspect)
        private set

    private var player: MediaPlayer? = null

    /** [pause] clears it, so a player prepared in the background stays silent. */
    private var playWhenReady = false
    private var surface: Surface? = null
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(
            if (item.kind == MediaKind.VIDEO) {
                AudioAttributes.CONTENT_TYPE_MOVIE
            } else {
                AudioAttributes.CONTENT_TYPE_MUSIC
            },
        )
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { change -> if (change < 0) pause() }
        .build()

    fun toggle() = when {
        isPlaying -> pause()
        status == PlaybackStatus.READY -> play()
        status == PlaybackStatus.PREPARING -> playWhenReady = true
        else -> open()
    }

    private fun open() {
        release()
        status = PlaybackStatus.PREPARING
        playWhenReady = true
        val opened = MediaPlayer()
        player = opened
        opened.setAudioAttributes(attributes)
        opened.setSurface(surface)
        opened.setOnVideoSizeChangedListener { _, width, height ->
            if (width > 0 && height > 0) aspect = width.toFloat() / height
        }
        opened.setOnPreparedListener {
            status = PlaybackStatus.READY
            if (it.duration > 0) durationMs = it.duration.toLong()
            if (positionMs > 0) seekTo(positionMs)
            if (playWhenReady) play()
        }
        opened.setOnCompletionListener {
            pause()
            seekTo(0)
        }
        opened.setOnErrorListener { _, what, extra ->
            fail("player error $what/$extra", null)
            true
        }
        try {
            opened.setDataSource(context, Uri.parse(item.uri))
            opened.prepareAsync()
        } catch (e: IOException) {
            fail("source refused", e)
        } catch (e: SecurityException) {
            fail("source refused", e)
        } catch (e: IllegalStateException) {
            fail("source refused", e)
        }
    }

    private fun play() {
        val ready = player ?: return
        if (audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        ready.start()
        isPlaying = true
    }

    fun pause() {
        playWhenReady = false
        if (!isPlaying) return
        player?.pause()
        isPlaying = false
        audioManager.abandonAudioFocusRequest(focus)
    }

    fun seekTo(milliseconds: Long) {
        positionMs = milliseconds
        if (status == PlaybackStatus.READY) player?.seekTo(milliseconds, MediaPlayer.SEEK_CLOSEST)
    }

    fun refreshPosition() {
        if (isPlaying) player?.let { positionMs = it.currentPosition.toLong() }
    }

    fun attach(target: Surface?) {
        player?.setSurface(target)
        surface?.release()
        surface = target
    }

    private fun fail(reason: String, cause: Throwable?) {
        SievaLog.w("${item.displayName} cannot be played: $reason", cause)
        release()
        status = PlaybackStatus.FAILED
    }

    fun release() {
        if (isPlaying) audioManager.abandonAudioFocusRequest(focus)
        isPlaying = false
        player?.release()
        player = null
        status = PlaybackStatus.IDLE
    }
}

/** Null for a photo. Pauses in the background and is released when another item is shown. */
@Composable
internal fun rememberPlayback(item: MediaItem): MediaPlayback? {
    if (item.kind == MediaKind.PHOTO) return null
    val context = LocalContext.current
    val playback = remember(item.uri) { MediaPlayback(context, item) }
    DisposableEffect(playback) { onDispose { playback.release() } }
    LifecycleStartEffect(playback) { onStopOrDispose { playback.pause() } }
    LaunchedEffect(playback, playback.isPlaying) {
        while (playback.isPlaying) {
            playback.refreshPosition()
            delay(POSITION_REFRESH_MS)
        }
    }
    return playback
}

/** [playback] is null on the pages beside the current one. */
@Composable
internal fun PlaybackPage(item: MediaItem, playback: MediaPlayback?, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        MediaThumbnail(
            item,
            Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
            glyphSize = 96.dp,
            glyphTint = Color.White.copy(alpha = 0.4f),
        )
        if (playback == null) return@Box
        if (item.kind == MediaKind.VIDEO && playback.status != PlaybackStatus.IDLE) {
            // The surface is transparent until the first frame, so the thumbnail stays visible under it.
            VideoSurface(
                playback,
                Modifier.fillMaxSize().wrapContentSize().aspectRatio(playback.aspect.takeIf { it > 0f } ?: 1f),
            )
        }
        val label = stringResource(if (playback.isPlaying) R.string.viewer_pause else R.string.viewer_play)
        Box(
            Modifier.fillMaxSize().clickable(onClickLabel = label, onClick = playback::toggle),
            contentAlignment = Alignment.Center,
        ) {
            when {
                playback.status == PlaybackStatus.PREPARING -> CircularProgressIndicator(color = Color.White)
                playback.status == PlaybackStatus.FAILED -> Text(
                    stringResource(R.string.viewer_play_failed),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(Spacing.xl),
                )
                !playback.isPlaying -> Icon(
                    painterResource(LucideR.drawable.lucide_ic_play),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.5f))
                        .padding(Spacing.lg)
                        .size(32.dp),
                )
            }
        }
    }
}

@Composable
private fun VideoSurface(playback: MediaPlayback, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { context ->
            TextureView(context).apply {
                isOpaque = false
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) =
                        playback.attach(Surface(texture))

                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                        playback.attach(null)
                        return true
                    }

                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                }
            }
        },
        update = { it.keepScreenOn = playback.isPlaying },
        modifier = modifier,
    )
}

@Composable
internal fun PlaybackControls(playback: MediaPlayback, modifier: Modifier = Modifier) {
    val seekLabel = stringResource(R.string.viewer_seek)
    // Held while dragging, so the player's own position does not pull the thumb back.
    var dragged by remember(playback) { mutableStateOf<Float?>(null) }
    val duration = playback.durationMs.coerceAtLeast(1).toFloat()
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = playback::toggle) {
            Icon(
                painterResource(
                    if (playback.isPlaying) LucideR.drawable.lucide_ic_pause else LucideR.drawable.lucide_ic_play,
                ),
                contentDescription = stringResource(
                    if (playback.isPlaying) R.string.viewer_pause else R.string.viewer_play,
                ),
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
        Slider(
            value = (dragged ?: playback.positionMs.toFloat()).coerceIn(0f, duration),
            onValueChange = { dragged = it },
            onValueChangeFinished = {
                dragged?.let { playback.seekTo(it.toLong()) }
                dragged = null
            },
            valueRange = 0f..duration,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.3f),
            ),
            modifier = Modifier.weight(1f).semantics { contentDescription = seekLabel },
        )
        Text(
            "${formatDuration(dragged?.toLong() ?: playback.positionMs)} / ${formatDuration(playback.durationMs)}",
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(start = Spacing.sm),
        )
    }
}

private const val POSITION_REFRESH_MS = 200L
