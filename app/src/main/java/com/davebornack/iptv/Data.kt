package com.davebornack.iptv

import android.content.Context
import android.content.SharedPreferences
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale

data class Channel(
    val name: String,
    val group: String,
    val url: String,
    val tvgId: String,
    val logo: String?
)

data class Program(
    val channelId: String,
    val start: Long,
    val stop: Long,
    val title: String,
    val desc: String = ""
)

object M3uParser {
    private val attr = Regex("([\\w-]+)=\"([^\"]*)\"")

    fun parse(text: String): List<Channel> {
        val out = mutableListOf<Channel>()
        var attrs: Map<String, String>? = null
        var name = ""
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF") -> {
                    attrs = attr.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    name = line.substringAfterLast(',', "").trim()
                }
                line.isNotEmpty() && !line.startsWith("#") && attrs != null -> {
                    val a = attrs!!
                    out.add(
                        Channel(
                            name = name.ifBlank { a["tvg-name"] ?: "Channel" },
                            group = a["group-title"] ?: "Other",
                            url = line,
                            tvgId = a["tvg-id"] ?: "",
                            logo = a["tvg-logo"]
                        )
                    )
                    attrs = null
                }
            }
        }
        return out
    }
}

object XmltvParser {
    private val fmt = SimpleDateFormat("yyyyMMddHHmmssZ", Locale.US)

    /** Keeps only programs that end after [now] and start within the next 6 hours. */
    fun parse(stream: InputStream, now: Long): Map<String, List<Program>> {
        val parser = Xml.newPullParser()
        parser.setInput(stream, null)
        val result = HashMap<String, MutableList<Program>>()
        val windowEnd = now + 6 * 3600_000L

        var chan = ""
        var start = 0L
        var stop = 0L
        var title = ""
        var desc = ""
        var inProg = false
        var inTitle = false
        var inDesc = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "programme" -> {
                        inProg = true
                        chan = parser.getAttributeValue(null, "channel") ?: ""
                        start = parseTime(parser.getAttributeValue(null, "start"))
                        stop = parseTime(parser.getAttributeValue(null, "stop"))
                        title = ""
                        desc = ""
                    }
                    "title" -> if (inProg && title.isEmpty()) inTitle = true
                    "desc" -> if (inProg && desc.isEmpty()) inDesc = true
                }
                XmlPullParser.TEXT -> {
                    if (inTitle) title += parser.text
                    if (inDesc && desc.length < 400) desc += parser.text
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "title" -> inTitle = false
                    "desc" -> inDesc = false
                    "programme" -> {
                        if (inProg && chan.isNotEmpty() && stop > now && start < windowEnd) {
                            result.getOrPut(chan) { mutableListOf() }
                                .add(Program(chan, start, stop, title.trim(), desc.trim()))
                        }
                        inProg = false
                    }
                }
            }
            event = parser.next()
        }
        result.values.forEach { list -> list.sortBy { it.start } }
        return result
    }

    private fun parseTime(s: String?): Long =
        try {
            fmt.parse(s!!.trim().replace(" ", ""))!!.time
        } catch (e: Exception) {
            0L
        }
}

object Store {
    fun playlist(ctx: Context): File = File(ctx.filesDir, "playlist.m3u")
    fun guide(ctx: Context): File = File(ctx.filesDir, "guide.xml")
    fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("iptv", Context.MODE_PRIVATE)
}

/** Downloads [url] to [dest] through a temp file, so a failed download keeps the last good copy. */
fun downloadTo(url: String, dest: File) {
    val conn = URL(url).openConnection() as HttpURLConnection
    try {
        conn.connectTimeout = 15_000
        conn.readTimeout = 60_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "VLC/3.0.20 LibVLC/3.0.20")
        if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        if (dest.exists()) dest.delete()
        tmp.renameTo(dest)
    } finally {
        conn.disconnect()
    }
}