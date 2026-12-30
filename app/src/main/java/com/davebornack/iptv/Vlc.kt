package com.davebornack.iptv

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

val LocalVlc = compositionLocalOf<VlcController?> { null }
val LocalAppState = compositionLocalOf<IptvState?> { null }

private const val STALL_MS = 10_000L

/** Optional VLC playback engine. Uses libVLC's own default behavior and a configurable network cache. */
class VlcController(
    context: Context,
    private val state: IptvState,
    private val prefs: SharedPreferences
) {
    private val libVlc = LibVLC(context, arrayListOf<String>())
    // Rewind buffer: while a channel plays, libVLC records the same stream (one connection) into this cache folder.
    // Rewinding replays that recording from an earlier point; going back to live reconnects to the channel.
    private val timeshiftDir = java.io.File(context.cacheDir, "rewind").apply { mkdirs() }
    @Volatile private var recording = false
    private var recStartPlayerTime = 0L
    /** True while replaying from the recording instead of watching live. */
    var behindLive by mutableStateOf(false)
    private val timeshiftMaxBytes = 700L * 1024 * 1024
    val mediaPlayer = MediaPlayer(libVlc)
    private val handler = Handler(Looper.getMainLooper())
    private var currentUrl: String? = null
    private var pending: Runnable? = null
    private var attempts = 0
    @Volatile private var lastProgress = System.currentTimeMillis()
    // Stopping the old stream can block for seconds on a slow network close, so switching runs off the main thread.
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var startGen = 0
    // Playback waits until the video surface is attached and laid out; starting earlier makes VLC fail to open its video output.
    @Volatile private var ready = false
    private var pendingUrl: String? = null
    private var attachedLayout: VLCVideoLayout? = null
    @Volatile private var voutCount = 0
    private var recoveries = 0

    /** Frozen-stream watchdog: if playback should be running but no time has advanced for a while, reconnect. */
    private val watchdog = object : Runnable {
        override fun run() {
            val url = currentUrl
            if (url != null && !paused && pending == null &&
                System.currentTimeMillis() - lastProgress > STALL_MS
            ) {
                lastProgress = System.currentTimeMillis()
                state.status = "Stream stalled - reconnecting"
                retry()
            }
            // Keep the rewind buffer from filling the Stick's storage: restart the stream (empty buffer) when it gets too big.
            if (url != null && !paused && !behindLive && pending == null && timeshiftBytes() > timeshiftMaxBytes) {
                state.status = "Rewind buffer reset"
                start(url)
            }
            handler.postDelayed(this, 3000)
        }
    }

    private fun timeshiftBytes(): Long =
        try { timeshiftDir.listFiles()?.sumOf { it.length() } ?: 0L } catch (e: Exception) { 0L }

    /** If video never appeared after playback started (video output failed to open), re-attach the surface once or twice. */
    private val voutCheck = Runnable {
        if (currentUrl != null && !paused && voutCount == 0 && mediaPlayer.videoTracksCount > 0 && recoveries < 2) {
            recoveries++
            val l = attachedLayout
            if (l != null) {
                try {
                    mediaPlayer.detachViews()
                    mediaPlayer.attachViews(l, null, false, false)
                } catch (e: Exception) {
                }
            }
        }
    }

    init {
        try { timeshiftDir.listFiles()?.forEach { it.delete() } } catch (e: Exception) { }
        handler.postDelayed(watchdog, 3000)
        mediaPlayer.setEventListener { event ->
            when (event.type) {
                MediaPlayer.Event.Playing -> {
                    if (!behindLive && !recording) startRecording()
                    attempts = 0
                    lastProgress = System.currentTimeMillis()
                    handler.removeCallbacks(voutCheck)
                    handler.postDelayed(voutCheck, 4000)
                }
                MediaPlayer.Event.Vout -> voutCount = event.voutCount
                MediaPlayer.Event.TimeChanged -> lastProgress = System.currentTimeMillis()
                MediaPlayer.Event.EncounteredError -> handler.post { retry() }
                MediaPlayer.Event.EndReached -> handler.post { if (behindLive) goLive() else retry() }
            }
        }
    }

    fun attach(layout: VLCVideoLayout) {
        mediaPlayer.attachViews(layout, null, false, false)
        attachedLayout = layout
        // Wait until the view has a size and a window, then a short moment for its surface to exist.
        val check = object : Runnable {
            override fun run() {
                if (attachedLayout !== layout) return
                if (layout.width > 0 && layout.height > 0 && layout.isAttachedToWindow) {
                    handler.postDelayed({
                        if (attachedLayout === layout) {
                            ready = true
                            pendingUrl?.let { u -> pendingUrl = null; play(u) }
                        }
                    }, 400)
                } else {
                    handler.postDelayed(this, 100)
                }
            }
        }
        handler.post(check)
    }

    fun detach() {
        ready = false
        attachedLayout = null
        mediaPlayer.detachViews()
    }

    fun play(url: String) {
        if (!ready) {
            pendingUrl = url
            return
        }
        cancelPending()
        attempts = 0
        currentUrl = url
        paused = false
        start(url)
    }

    private fun start(url: String) {
        val media = Media(libVlc, Uri.parse(url))
        val cache = prefs.getInt("vlc_cache_ms", 5000)
        media.addOption(":network-caching=$cache")
        media.addOption(":live-caching=$cache")
        media.addOption(":http-reconnect")
        recording = false
        behindLive = false
        try { timeshiftDir.listFiles()?.forEach { it.delete() } } catch (e: Exception) { }
        lastProgress = System.currentTimeMillis()
        voutCount = 0
        recoveries = 0
        val gen = ++startGen
        io.execute {
            try {
                if (gen != startGen) { media.release(); return@execute }
                mediaPlayer.media = media
                media.release()
                mediaPlayer.play()
            } catch (e: Exception) {
            }
        }
    }

    /** Same retry settings as the ExoPlayer engine. */
    private fun retry() {
        val url = currentUrl ?: return
        val max = prefs.getInt("retry_count", 10)
        val delaySec = prefs.getInt("retry_delay", 2)
        cancelPending()
        if (attempts >= max) {
            val tried = attempts
            attempts = 0
            state.status = "Playback failed after $tried retries (VLC)"
            state.fullscreen = false
            return
        }
        attempts++
        state.status = "Connection lost - retry $attempts of $max in ${delaySec}s"
        val run = Runnable { start(url) }
        pending = run
        handler.postDelayed(run, delaySec * 1000L)
    }

    fun pause() {
        mediaPlayer.pause()
        paused = true
    }

    var paused by mutableStateOf(false)

    private fun startRecording() {
        try {
            val ok = mediaPlayer.record(timeshiftDir.absolutePath)
            recording = ok
            recStartPlayerTime = mediaPlayer.time.coerceAtLeast(0L)
            android.util.Log.i("IptvRewind", "record started ok=$ok at playerTime=$recStartPlayerTime")
        } catch (e: Exception) {
            android.util.Log.w("IptvRewind", "record failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** Returns to the live channel after a replay. */
    fun goLive() {
        val url = currentUrl ?: return
        attempts = 0
        start(url)
    }

    private fun replayFrom(file: java.io.File, startMs: Long) {
        recording = false
        behindLive = true
        paused = false
        val media = Media(libVlc, Uri.fromFile(file))
        media.addOption(":start-time=${startMs / 1000.0}")
        lastProgress = System.currentTimeMillis()
        val gen = ++startGen
        io.execute {
            try {
                if (gen != startGen) { media.release(); return@execute }
                mediaPlayer.media = media
                media.release()
                mediaPlayer.play()
            } catch (e: Exception) {
            }
        }
    }

    /** Jump [ms] milliseconds (negative = back). Returns a short message when it cannot be done, else an empty string. */
    fun seekBy(ms: Long): String {
        val mp = mediaPlayer
        if (behindLive) {
            val t = mp.time
            val len = mp.length
            if (ms > 0 && len > 0 && t + ms >= len - 2000) { goLive(); return "" }
            var target = (t + ms).coerceAtLeast(0L)
            if (len > 0) target = target.coerceAtMost(len)
            mp.time = target
            lastProgress = System.currentTimeMillis()
            return ""
        }
        if (ms > 0) return "Already live"
        val file = timeshiftDir.listFiles()?.filter { it.isFile }?.maxByOrNull { it.lastModified() }
        android.util.Log.i("IptvRewind", "rewind: recording=$recording file=${file?.name} bytes=${file?.length()} playerTime=${mp.time} recStart=$recStartPlayerTime")
        if (!recording || file == null) return "Rewind isn't available on this stream (no recording started)"
        val elapsed = mp.time - recStartPlayerTime
        if (elapsed < 3000) return "Not enough buffered yet - try again in a few seconds"
        replayFrom(file, (elapsed + ms).coerceAtLeast(0L))
        return ""
    }

    fun togglePause() {
        if (mediaPlayer.isPlaying) { mediaPlayer.pause(); paused = true } else { mediaPlayer.play(); paused = false }
    }

    private fun cycle(tracks: Array<MediaPlayer.TrackDescription>?, current: Int, set: (Int) -> Unit): String {
        if (tracks == null || tracks.isEmpty()) return "none available"
        val i = tracks.indexOfFirst { it.id == current }
        val next = tracks[(i + 1) % tracks.size]
        set(next.id)
        return next.name ?: "track ${next.id}"
    }

    fun cycleAudio(): String = "Audio: " + cycle(mediaPlayer.audioTracks, mediaPlayer.audioTrack) { mediaPlayer.setAudioTrack(it) }
    fun cycleSubtitles(): String = "Subtitles: " + cycle(mediaPlayer.spuTracks, mediaPlayer.spuTrack) { mediaPlayer.setSpuTrack(it) }
    fun cycleQuality(): String = "Quality: " + cycle(mediaPlayer.videoTracks, mediaPlayer.videoTrack) { mediaPlayer.setVideoTrack(it) }

    private val scales = listOf(
        MediaPlayer.ScaleType.SURFACE_BEST_FIT to "Best fit",
        MediaPlayer.ScaleType.SURFACE_FILL to "Fill",
        MediaPlayer.ScaleType.SURFACE_16_9 to "16:9",
        MediaPlayer.ScaleType.SURFACE_4_3 to "4:3",
        MediaPlayer.ScaleType.SURFACE_ORIGINAL to "Original"
    )
    private var scaleIndex = 0

    fun cycleAspect(): String {
        scaleIndex = (scaleIndex + 1) % scales.size
        mediaPlayer.videoScale = scales[scaleIndex].first
        return "Aspect: " + scales[scaleIndex].second
    }

    private fun cancelPending() {
        pending?.let { handler.removeCallbacks(it) }
        pending = null
    }

    fun release() {
        startGen++
        handler.removeCallbacks(watchdog)
        cancelPending()
        mediaPlayer.stop()
        mediaPlayer.detachViews()
        mediaPlayer.release()
        libVlc.release()
        io.shutdown()
    }
}

@Composable
fun rememberVlcController(state: IptvState): VlcController {
    val ctx = LocalContext.current
    val controller = remember { VlcController(ctx.applicationContext, state, Store.prefs(ctx)) }
    DisposableEffect(controller) {
        val owner = ctx as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) controller.pause()
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
            controller.release()
        }
    }
    return controller
}

/** Only one surface can show VLC at a time, so [active] decides which composable currently owns it. */
@Composable
fun VlcSurface(controller: VlcController, active: Boolean, modifier: Modifier) {
    val layout = remember { mutableStateOf<VLCVideoLayout?>(null) }
    AndroidView(modifier = modifier, factory = { ctx -> VLCVideoLayout(ctx).also { it.keepScreenOn = true; layout.value = it } })
    DisposableEffect(layout.value, active) {
        val l = layout.value
        if (l != null && active) controller.attach(l)
        onDispose { if (l != null && active) controller.detach() }
    }
}
