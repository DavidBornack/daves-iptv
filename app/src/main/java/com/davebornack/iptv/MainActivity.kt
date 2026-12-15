package com.davebornack.iptv

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@androidx.annotation.OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {

    private lateinit var player: ExoPlayer
    private val state = IptvState()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val preset = Store.prefs(this).getInt("buffer_preset", 1)
        state.bufferPreset = preset
        // min, max, start-playback, resume-after-rebuffer (milliseconds)
        val (minMs, maxMs, startMs, rebufMs) = when (preset) {
            0 -> listOf(2_000, 8_000, 1_000, 2_000)
            2 -> listOf(30_000, 120_000, 5_000, 10_000)
            else -> listOf(15_000, 50_000, 2_500, 5_000)
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(minMs, maxMs, startMs, rebufMs)
            .build()

        val vlcUserAgent = "VLC/3.0.20 LibVLC/3.0.20"

        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(vlcUserAgent)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(mapOf("User-Agent" to vlcUserAgent))

        player = ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(this).setDataSourceFactory(httpDataSourceFactory)
            )
            .build()

        player.addListener(PlaybackRetry(player, state, Store.prefs(this)))
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                state.status = "Playback error: ${error.errorCodeName}"
            }
        })

        Sources.load(this, state)

        val actions = Actions(
            onRefresh = { refresh() },
            onPreview = { pick(it) },
            onOpenFullscreen = { channel ->
                pick(channel)
                state.fullscreen = true
            },
            onSaveSources = { list ->
                Sources.save(this, state, list)
                refresh()
            },
            onBufferPreset = { p ->
                Store.prefs(this).edit().putInt("buffer_preset", p).apply()
                state.bufferPreset = p
            },
            onYouTube = { openYouTube() },
            onPlex = { openPlex() }
        )

        setContent {
            IptvTheme {
                AppScreen(state, player, actions)
            }
        }

        loadFromDisk()

        // Refresh on launch when the saved guide is more than an hour old, then every 3 hours while open.
        if (Sources.isStale(this, state)) refresh()
        lifecycleScope.launch { Sources.runScheduler(this@MainActivity, state) }
    }

    override fun onStop() {
        super.onStop()
        player.pause()
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }

    /** Opens the YouTube app if one is installed, otherwise YouTube's website. */
    private fun openYouTube() {
        val packages = listOf(
            "com.amazon.firetv.youtube",
            "com.google.android.youtube.tv",
            "com.google.android.youtube"
        )
        for (p in packages) {
            val intent = packageManager.getLaunchIntentForPackage(p)
            if (intent != null) {
                startActivity(intent)
                return
            }
        }
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com")))
    }

    /** Opens the Plex app on this device, otherwise Plex's website. */
    private fun openPlex() {
        val intent = packageManager.getLaunchIntentForPackage("com.plexapp.android")
        if (intent != null) {
            startActivity(intent)
        } else {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://app.plex.tv")))
        }
    }

    private fun pick(ch: Channel) {
        if (true) {   // VLC is the only player engine
            state.selected = ch   // the VLC engine plays whatever state.selected points at
            return
        }
        if (state.selected?.url == ch.url) return
        state.selected = ch
        player.setMediaItem(MediaItem.fromUri(ch.url))
        player.prepare()
        player.playWhenReady = true
    }



    private fun loadFromDisk() {
        lifecycleScope.launch { Sources.loadFromDisk(this@MainActivity, state) }
    }

    private fun refresh() {
        lifecycleScope.launch { Sources.refreshAll(this@MainActivity, state) }
    }
}