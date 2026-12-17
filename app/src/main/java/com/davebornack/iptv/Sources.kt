package com.davebornack.iptv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One playlist + guide pair, shown as its own item in the left menu. */
data class Source(
    val id: String,
    val name: String,
    val playlistUrl: String,
    val epgUrl: String,
    val refreshMinutes: Int = 180
)

/** What has been loaded from disk for one source. */
data class SourceData(
    val channels: List<Channel>,
    val guide: Map<String, List<Program>>
)

/**
 * Placeholders used only on the first launch, before anything is saved.
 * Replace the example.com URLs here, or (better) enter the real ones in Settings,
 * which keeps your access tokens out of the source code.
 */
val DEFAULT_SOURCES = listOf(
    Source("main", "Main", "https://example.com/main.m3u", "https://example.com/main.xml"),
    Source("hot", "Hot", "https://example.com/hot.m3u", "https://example.com/hot.xml")
)

object Sources {
    private const val KEY = "sources_json"
    private const val PLACEHOLDER_HOST = "example.com"

    fun playlistFile(ctx: Context, id: String): File = File(ctx.filesDir, "playlist_${safe(id)}.m3u")
    fun guideFile(ctx: Context, id: String): File = File(ctx.filesDir, "guide_${safe(id)}.xml")

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    /** Loads the saved sources into [state]. Carries over the old single-URL settings if they exist. */
    fun load(ctx: Context, state: IptvState) {
        val prefs = Store.prefs(ctx)
        val json = prefs.getString(KEY, null)
        val list: List<Source> = if (json != null) {
            parse(json)
        } else {
            val oldPlaylist = prefs.getString("playlist_url", "").orEmpty()
            val oldEpg = prefs.getString("epg_url", "").orEmpty()
            if (oldPlaylist.isNotBlank()) {
                listOf(Source("main", "Main", oldPlaylist, oldEpg), DEFAULT_SOURCES[1])
            } else {
                DEFAULT_SOURCES
            }
        }
        state.sources = list
        if (state.activeSource !in list.map { it.id }) state.activeSource = list.firstOrNull()?.id ?: ""
        if (json == null) persist(ctx, list)
    }

    fun save(ctx: Context, state: IptvState, list: List<Source>) {
        val cleaned = list.map { it.copy(name = it.name.trim(), playlistUrl = it.playlistUrl.trim(), epgUrl = it.epgUrl.trim()) }
        persist(ctx, cleaned)
        state.sources = cleaned
        if (state.activeSource !in cleaned.map { it.id }) state.activeSource = cleaned.firstOrNull()?.id ?: ""
    }

    private fun persist(ctx: Context, list: List<Source>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("playlist", it.playlistUrl)
                    .put("epg", it.epgUrl)
                    .put("every", it.refreshMinutes)
            )
        }
        Store.prefs(ctx).edit().putString(KEY, arr.toString()).apply()
    }

    private fun parse(json: String): List<Source> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Source(o.getString("id"), o.getString("name"), o.optString("playlist"), o.optString("epg"), o.optInt("every", 180))
        }
    }

    /** True when any source's guide file is missing or more than an hour old. */
    fun isStale(ctx: Context, state: IptvState): Boolean {
        val now = System.currentTimeMillis()
        return state.sources.any { s ->
            hasRealUrl(s.playlistUrl) &&
                (!playlistFile(ctx, s.id).exists() ||
                    (hasRealUrl(s.epgUrl) && now - guideFile(ctx, s.id).lastModified() > 3_600_000L))
        }
    }

    private fun hasRealUrl(url: String) = url.isNotBlank() && !url.contains(PLACEHOLDER_HOST)

    /** " - no guide URL: Hot" for sources that have a playlist but no guide address, or empty text. */
    private fun missingGuideNote(state: IptvState): String {
        val names = state.sources.filter { hasRealUrl(it.playlistUrl) && !hasRealUrl(it.epgUrl) }.map { it.name }
        return if (names.isEmpty()) "" else " - no guide URL: " + names.joinToString(", ")
    }

    /** Reads every source's saved files from disk into [state]. */
    suspend fun loadFromDisk(ctx: Context, state: IptvState) {
        val now = System.currentTimeMillis()
        val data = withContext(Dispatchers.IO) {
            state.sources.associate { s ->
                val pl = playlistFile(ctx, s.id)
                val gd = guideFile(ctx, s.id)
                val chans = if (pl.exists()) M3uParser.parse(pl.readText()) else emptyList()
                val progs: Map<String, List<Program>> = if (gd.exists()) {
                    try {
                        gd.inputStream().use { XmltvParser.parse(it, now) }
                    } catch (e: Exception) {
                        android.util.Log.w("IptvSources", "${s.name}: guide parse failed: ${e.javaClass.simpleName}: ${e.message}")
                        emptyMap()
                    }
                } else {
                    emptyMap()
                }
                val matched = chans.count { progs[it.tvgId] != null || progs[it.name] != null }
                android.util.Log.i(
                    "IptvSources",
                    "${s.name}: playlist ${if (pl.exists()) pl.length() else -1} bytes, ${chans.size} channels; " +
                        "guide ${if (gd.exists()) gd.length() else -1} bytes, age ${if (gd.exists()) (now - gd.lastModified()) / 60_000 else -1} min, " +
                        "${progs.size} guide channels, ${progs.values.sumOf { it.size }} programs, $matched channels matched"
                )
                s.id to SourceData(chans, progs)
            }
        }
        state.sourceData = data
        if (state.status.isBlank() || state.status.startsWith("Loading")) {
            state.status = "${state.channels.size} channels"
        }
    }

    /** Downloads one source's playlist and guide. Returns a list of problems (empty on success). */
    private suspend fun refreshOne(ctx: Context, src: Source): List<String> {
        val problems = mutableListOf<String>()
        try {
            withContext(Dispatchers.IO) { downloadTo(src.playlistUrl, playlistFile(ctx, src.id)) }
        } catch (e: Exception) {
            android.util.Log.w("IptvSources", "${src.name}: playlist download failed: ${e.javaClass.simpleName}: ${e.message}")
            problems += "${src.name} playlist: ${e.message}"
        }
        if (hasRealUrl(src.epgUrl)) {
            try {
                withContext(Dispatchers.IO) { downloadTo(src.epgUrl, guideFile(ctx, src.id)) }
            } catch (e: Exception) {
                android.util.Log.w("IptvSources", "${src.name}: guide download failed: ${e.javaClass.simpleName}: ${e.message}")
                problems += "${src.name} guide: ${e.message}"
            }
        }
        return problems
    }

    /** Downloads every source. One failing source never blocks the others. */
    suspend fun refreshAll(ctx: Context, state: IptvState) {
        state.status = "Updating..."
        val problems = mutableListOf<String>()
        var attempted = 0
        for (s in state.sources) {
            if (!hasRealUrl(s.playlistUrl)) continue
            attempted++
            problems += refreshOne(ctx, s)
        }
        loadFromDisk(ctx, state)
        state.status = when {
            attempted == 0 -> "Add your URLs in Settings"
            problems.isEmpty() -> "Updated ${fmt(System.currentTimeMillis())}" + missingGuideNote(state)
            else -> "Update failed - " + problems.joinToString("; ")
        }
    }

    /** Runs forever: once a minute, refreshes only the sources whose own interval has passed. */
    suspend fun runScheduler(ctx: Context, state: IptvState) {
        val last = mutableMapOf<String, Long>()
        while (true) {
            delay(60_000)
            val now = System.currentTimeMillis()
            val due = state.sources.filter {
                hasRealUrl(it.playlistUrl) &&
                    now - (last[it.id] ?: playlistFile(ctx, it.id).lastModified()) >= it.refreshMinutes * 60_000L
            }
            if (due.isEmpty()) continue
            val problems = mutableListOf<String>()
            for (src in due) {
                last[src.id] = now
                problems += refreshOne(ctx, src)
            }
            loadFromDisk(ctx, state)
            state.status = if (problems.isEmpty()) "Updated ${fmt(now)}" + missingGuideNote(state) else "Update failed - " + problems.joinToString("; ")
        }
    }
}
