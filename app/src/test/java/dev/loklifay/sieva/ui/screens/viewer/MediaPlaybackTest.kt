package dev.loklifay.sieva.ui.screens.viewer

import android.app.Application
import android.media.MediaPlayer
import android.net.Uri
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MediaPlaybackTest {
    private val context = RuntimeEnvironment.getApplication()
    private val item = MediaItem(
        1, "content://media/external/audio/media/1", "track.mp3", 1_000, 0, 0, 0, null,
        kind = MediaKind.AUDIO, durationMs = 5_000,
    )
    private val playback = MediaPlayback(context, item)
    private lateinit var player: ShadowMediaPlayer

    @Before
    fun prepareOnDemand() {
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(context, Uri.parse(item.uri)),
            ShadowMediaPlayer.MediaInfo(5_000, -1),
        )
        ShadowMediaPlayer.setCreateListener { _: MediaPlayer, shadow -> player = shadow }
    }

    @Test
    fun `playback starts once prepared`() {
        playback.toggle()
        assertEquals(PlaybackStatus.PREPARING, playback.status)
        player.invokePreparedListener()
        assertTrue(playback.isPlaying)
        assertTrue(player.isReallyPlaying)
    }

    @Test
    fun `a pause while preparing keeps the player silent until the next play`() {
        playback.toggle()
        playback.pause()
        player.invokePreparedListener()
        assertEquals(PlaybackStatus.READY, playback.status)
        assertFalse(playback.isPlaying)
        assertFalse(player.isReallyPlaying)

        playback.toggle()
        assertTrue(playback.isPlaying)
    }

    @Test
    fun `play pressed again while still preparing is honoured`() {
        playback.toggle()
        playback.pause()
        playback.toggle()
        player.invokePreparedListener()
        assertTrue(playback.isPlaying)
    }
}
