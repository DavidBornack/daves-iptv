package com.davebornack.iptv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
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

/** No sources are built in. Add your own playlist and guide URLs in Settings. */
val DEFAULT_SOURCES: List<Source> = emptyList()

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
                listOf(Source("main", "Main", oldPlaylist, oldEpg))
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

    /** True when any source's playlist is missing or its guide is older than that source's own refresh interval. */
    fun isStale(ctx: Context, state: IptvState): Boolean {
        val now = System.currentTimeMillis()
        return state.sources.any { s ->
            hasRealUrl(s.playlistUrl) &&
                (!playlistFile(ctx, s.id).exists() ||
                    (hasRealUrl(s.epgUrl) && now - guideFile(ctx, s.id).lastModified() > s.refreshMinutes * 60_000L))
        }
    }

    private fun hasRealUrl(url: String) = url.isNotBlank() && !url.contains(PLACEHOLDER_HOST)

    /** " - no guide URL: Hot" for sources that have a playlist but no guide address, or empty text. */
    private fun missingGuideNote(state: IptvState): String {
        val names = state.sources.filter { hasRealUrl(it.playlistUrl) && !hasRealUrl(it.epgUrl) }.map { it.name }
        return if (names.isEmpty()) "" else " - no guide URL: " + names.joinToString(", ")
    }

    private val loadMutex = kotlinx.coroutines.sync.Mutex()
    private class ParsedGuide(val sig: String, val at: Long, val data: Map<String, List<Program>>)
    private val guideCache = HashMap<String, ParsedGuide>()

    /** Reads every source's saved files from disk into [state]. Only one load runs at a time. */
    suspend fun loadFromDisk(ctx: Context, state: IptvState) {
        loadMutex.withLock { loadFromDiskNow(ctx, state) }
    }

    private suspend fun loadFromDiskNow(ctx: Context, state: IptvState) {
        val now = System.currentTimeMillis()
        if (state.status.isBlank() || state.status.startsWith("Loading")) state.status = "Loading guide..."
        val data = withContext(Dispatchers.IO) {
            val chansById = state.sources.associate { s ->
                val pl = playlistFile(ctx, s.id)
                s.id to (if (pl.exists()) M3uParser.parse(pl.readText()) else emptyList())
            }
            // Show the channels right away; the guide fills in when it has been read.
            state.sourceData = state.sources.associate { src ->
                src.id to SourceData(chansById[src.id] ?: emptyList(), state.sourceData[src.id]?.guide ?: emptyMap())
            }
            // Sources that share one guide URL share one parse: wanted ids are the union of their playlists.
            val unionWanted = HashMap<String, HashSet<String>>()
            val unionChans = HashMap<String, MutableList<Channel>>()
            for (s in state.sources) {
                val set = unionWanted.getOrPut(s.epgUrl) { HashSet() }
                unionChans.getOrPut(s.epgUrl) { mutableListOf() }.addAll(chansById[s.id] ?: emptyList())
                for (c in chansById[s.id] ?: emptyList()) {
                    c.tvgId.let { if (!it.isNullOrEmpty()) set.add(it) }
                    c.name.let { if (!it.isNullOrEmpty()) set.add(it) }
                }
            }
            val parsedByUrl = HashMap<String, Map<String, List<Program>>>()
            state.sources.associate { s ->
                val pl = playlistFile(ctx, s.id)
                val gd = guideFile(ctx, s.id)
                val chans = chansById[s.id] ?: emptyList()
                val progs: Map<String, List<Program>> = if (gd.exists()) {
                    try {
                        parsedByUrl.getOrPut(s.epgUrl) {
                            val wanted = unionWanted[s.epgUrl] ?: HashSet()
                            val sig = "${gd.absolutePath}|${gd.lastModified()}|${gd.length()}|${wanted.hashCode()}|m2"
                            val cached = guideCache[s.epgUrl]
                            if (cached != null && cached.sig == sig && now - cached.at < 30 * 60_000L) {
                                android.util.Log.i("IptvSources", "${s.name}: guide unchanged, reusing last parse")
                                cached.data
                            } else {
                                val t0 = System.currentTimeMillis()
                                val parsed = gd.inputStream().use { FastXmltv.parse(it, now, wanted, unionChans[s.epgUrl] ?: emptyList()) }
                                android.util.Log.i("IptvSources", "${s.name}: guide parsed in ${System.currentTimeMillis() - t0} ms (${gd.length() / 1024} KB, ${wanted.size} wanted ids)")
                                guideCache[s.epgUrl] = ParsedGuide(sig, now, parsed)
                                parsed
                            }
                        }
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
    private suspend fun refreshOne(ctx: Context, src: Source, sameGuideAs: Source? = null): List<String> {
        val problems = mutableListOf<String>()
        try {
            withContext(Dispatchers.IO) { downloadTo(src.playlistUrl, playlistFile(ctx, src.id)) }
        } catch (e: Exception) {
            android.util.Log.w("IptvSources", "${src.name}: playlist download failed: ${e.javaClass.simpleName}: ${e.message}")
            problems += "${src.name} playlist: ${e.message}"
        }
        if (hasRealUrl(src.epgUrl)) {
            try {
                withContext(Dispatchers.IO) {
                    val sib = if (sameGuideAs != null) guideFile(ctx, sameGuideAs.id) else null
                    val dst = guideFile(ctx, src.id)
                    if (sib != null && sib.exists() && System.currentTimeMillis() - sib.lastModified() < 10 * 60_000L) {
                        sib.copyTo(dst, overwrite = true) // same guide URL, just downloaded: copy instead of downloading again
                    } else {
                        downloadTo(src.epgUrl, dst)
                    }
                }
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
        val seenGuides = HashMap<String, Source>()
        for (s in state.sources) {
            if (!hasRealUrl(s.playlistUrl)) continue
            attempted++
            problems += refreshOne(ctx, s, seenGuides[s.epgUrl])
            if (hasRealUrl(s.epgUrl) && s.epgUrl !in seenGuides) seenGuides[s.epgUrl] = s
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
            val seenGuides = HashMap<String, Source>()
            for (src in due) {
                last[src.id] = now
                problems += refreshOne(ctx, src, seenGuides[src.epgUrl])
                if (hasRealUrl(src.epgUrl) && src.epgUrl !in seenGuides) seenGuides[src.epgUrl] = src
            }
            loadFromDisk(ctx, state)
            state.status = if (problems.isEmpty()) "Updated ${fmt(now)}" + missingGuideNote(state) else "Update failed - " + problems.joinToString("; ")
        }
    }
}
