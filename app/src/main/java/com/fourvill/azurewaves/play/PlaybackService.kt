package com.fourvill.azurewaves.play

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.Equalizer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.fourvill.azurewaves.Prefs
import com.fourvill.azurewaves.data.Store
import com.fourvill.azurewaves.data.Track
import com.fourvill.azurewaves.net.StreamResolver
import com.fourvill.azurewaves.net.toMediaItem
import com.fourvill.azurewaves.net.toTrack
import com.fourvill.azurewaves.ui.MainActivity
import com.fourvill.azurewaves.widget.Widgets
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Background playback with Media3. MediaSessionService shows the media notification and
 * publishes lock screen / bluetooth / headphone controls through the MediaSession.
 * YouTube tracks are resolved lazily by StreamResolver inside ExoPlayer's loader thread.
 */
class PlaybackService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private var eq: Equalizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var sleepAt = 0L
    private var lastErrorItem: String? = null
    private var lastErrorAt = 0L

    private val sleepRunnable = Runnable {
        sleepAt = 0L
        Prefs.setSleepMinutes(0)
        player?.let { if (it.isPlaying) it.pause() }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        // Small buffers keep RAM low while streaming.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 30_000, 2_500, 5_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val mediaSourceFactory = DefaultMediaSourceFactory(StreamResolver.dataSourceFactory(this))
        val p = ExoPlayer.Builder(this, mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player = p

        val launch = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        session = MediaSession.Builder(this, p)
            .setSessionActivity(launch)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo
                ): MediaSession.ConnectionResult {
                    val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                        .add(SessionCommand(CMD_STOP_IF_IDLE, Bundle.EMPTY))
                        .build()
                    return MediaSession.ConnectionResult.accept(
                        commands,
                        MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                    )
                }

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle
                ): ListenableFuture<SessionResult> {
                    if (customCommand.customAction == CMD_STOP_IF_IDLE) {
                        val pl = player
                        if (pl == null || !pl.isPlaying) {
                            pl?.let { saveQueue(it) }
                            stopSelf()
                        }
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                    return super.onCustomCommand(session, controller, customCommand, args)
                }
            })
            .build()

        p.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_TIMELINE_CHANGED,
                        Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_MEDIA_METADATA_CHANGED,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                        Player.EVENT_REPEAT_MODE_CHANGED
                    )
                ) {
                    if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                        val track = player.currentMediaItem?.toTrack()
                        if (track != null) Store.addRecent(track)
                    }
                    onStateChanged(player)
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                applyEq()
            }

            override fun onPlayerError(error: PlaybackException) {
                handleError(error)
            }
        })

        restoreQueue()
        applyEq()
    }

    /** Restores the last queue (paused) so the app resumes where the user stopped. */
    private fun restoreQueue() {
        val p = player ?: return
        if (p.mediaItemCount > 0) return
        val saved = Store.savedQueue() ?: return
        if (saved.tracks.isEmpty()) return
        val items = saved.tracks.map { it.toMediaItem() }
        p.setMediaItems(items, saved.index.coerceIn(0, items.size - 1), saved.positionMs.coerceAtLeast(0L))
        p.prepare()
    }

    private fun onStateChanged(p: Player) {
        val item = p.currentMediaItem
        val hasTrack = item != null
        val title = item?.mediaMetadata?.title?.toString() ?: "AzureWaves"
        val artist = item?.mediaMetadata?.artist?.toString() ?: "Nothing playing"
        val art = item?.mediaMetadata?.artworkUri?.toString() ?: ""
        Widgets.pushState(this, title, artist, p.isPlaying, hasTrack, art)
        saveQueue(p)
    }

    private fun saveQueue(p: Player) {
        val count = p.mediaItemCount
        if (count == 0) return
        val tracks = ArrayList<Track>(count)
        for (i in 0 until count) {
            p.getMediaItemAt(i).toTrack()?.let { tracks.add(it) }
        }
        if (tracks.isEmpty()) return
        val index = p.currentMediaItemIndex.coerceIn(0, tracks.size - 1)
        Store.saveQueue(tracks, index, p.currentPosition.coerceAtLeast(0L))
    }

    private fun handleError(error: PlaybackException) {
        val p = player ?: return
        val item = p.currentMediaItem ?: return
        val causes = generateSequence<Throwable>(error) { it.cause }.toList()
        val forbidden = causes.any {
            it is HttpDataSource.InvalidResponseCodeException && (it.responseCode == 403 || it.responseCode == 410)
        }
        if (forbidden) StreamResolver.invalidate(item.mediaId)
        val now = System.currentTimeMillis()
        val retry = forbidden && (lastErrorItem != item.mediaId || now - lastErrorAt > 20_000L)
        if (retry) {
            // The cached googlevideo link expired or was refused: get a fresh one and restart this song once.
            lastErrorItem = item.mediaId
            lastErrorAt = now
            p.seekTo(p.currentMediaItemIndex, 0L)
            p.prepare()
            p.play()
            return
        }
        val reason = causes.lastOrNull { it.message != null }?.message ?: "Stream unavailable"
        handler.post {
            runCatching { Toast.makeText(applicationContext, "Can't play this song: $reason", Toast.LENGTH_LONG).show() }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        if (p == null || !p.isPlaying) {
            p?.let { saveQueue(it) }
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        player?.let { saveQueue(it) }
        handler.removeCallbacks(sleepRunnable)
        eq?.release()
        eq = null
        session?.let { s ->
            runCatching { s.player.release() }
            runCatching { s.release() }
        }
        session = null
        player = null
        instance = null
        super.onDestroy()
    }

    // ---- equalizer (Android built-in AudioEffect) ----
    fun applyEq() {
        val p = player ?: return
        eq?.release()
        eq = null
        val preset = Prefs.eqPreset()
        val sid = p.audioSessionId
        if (preset == "Off" || sid == 0 || sid == C.AUDIO_SESSION_ID_UNSET) return
        try {
            val e = Equalizer(0, sid)
            if (e.numberOfBands <= 0) {
                e.release()
                return
            }
            val range = e.bandLevelRange
            val min = range[0].toInt()
            val max = range[1].toInt()
            for (i in 0 until e.numberOfBands) {
                val hz = e.getCenterFreq(i.toShort()) / 1000
                val db = when (preset) {
                    "Bass" -> if (hz <= 250) 6.0 else if (hz <= 500) 2.0 else 0.0
                    "Vocal" -> if (hz in 500..4000) 4.0 else -1.5
                    "Treble" -> if (hz >= 4000) 6.0 else if (hz >= 2000) 2.0 else 0.0
                    "Electronic" -> if (hz <= 125) 4.0 else if (hz >= 4000) 4.0 else 1.0
                    else -> 0.0
                }
                val level = (db * 100).toInt().coerceIn(min, max).toShort()
                e.setBandLevel(i.toShort(), level)
            }
            e.enabled = true
            eq = e
        } catch (_: Throwable) {
            eq = null
        }
    }

    // ---- sleep timer ----
    fun setSleepTimer(minutes: Int) {
        handler.removeCallbacks(sleepRunnable)
        Prefs.setSleepMinutes(minutes)
        sleepAt = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0L
        if (minutes > 0) handler.postDelayed(sleepRunnable, minutes * 60_000L)
    }

    fun sleepRemainingMinutes(): Int {
        if (sleepAt == 0L) return 0
        return ((sleepAt - System.currentTimeMillis()) / 60_000L).toInt().coerceAtLeast(1)
    }

    companion object {
        const val CMD_STOP_IF_IDLE = "com.fourvill.azurewaves.STOP_IF_IDLE"

        @Volatile
        var instance: PlaybackService? = null
            private set
    }
}

@Suppress("unused")
private fun unusedItem(m: MediaItem) = m
