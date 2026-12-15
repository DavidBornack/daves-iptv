package com.davebornack.iptv

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

/**
 * Retries playback automatically when a stream drops.
 * Reads "retry_count" (0 = off) and "retry_delay" (seconds) from the saved settings each time,
 * so changes in Settings apply immediately.
 */
class PlaybackRetry(
    private val player: ExoPlayer,
    private val state: IptvState,
    private val prefs: SharedPreferences
) : Player.Listener {

    private val handler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    private var attempts = 0

    override fun onPlayerError(error: PlaybackException) {
        val max = prefs.getInt("retry_count", 10)
        val delaySec = prefs.getInt("retry_delay", 2)
        cancelPending()
        if (attempts >= max) {
            val tried = attempts
            attempts = 0
            handler.post {
                state.status = "Playback failed after $tried retries: ${error.errorCodeName}"
                state.fullscreen = false   // drop back to the guide instead of a dead player
            }
            return
        }
        attempts++
        val n = attempts
        // Posted so it shows after any other error listener has set its own status.
        handler.post { state.status = "Connection lost - retry $n of $max in ${delaySec}s" }
        val run = Runnable {
            try {
                player.prepare()
                player.playWhenReady = true
            } catch (e: Exception) {
                handler.post { state.status = "Playback failed: ${e.message}"; state.fullscreen = false }
            }
        }
        pending = run
        handler.postDelayed(run, delaySec * 1000L)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_READY) attempts = 0
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        // A new channel was chosen: start counting again and drop any scheduled retry.
        attempts = 0
        cancelPending()
    }

    private fun cancelPending() {
        pending?.let { handler.removeCallbacks(it) }
        pending = null
    }
}
