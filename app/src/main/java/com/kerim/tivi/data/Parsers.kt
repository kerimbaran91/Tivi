package com.kerim.tivi.data

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import android.util.Xml
import org.json.JSONArray
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.Reader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.zip.GZIPInputStream

object M3uParser {
    private val attrRe = Regex("""([\w-]+)="([^"]*)"""")
    private val epgRe = Regex("""(?:url-tvg|x-tvg-url)="([^"]+)"""")

    class Result(val channels: List<Channel>, val movies: List<VodItem>, val epgUrl: String?)

    /** Live channels and movies/series (by URL pattern) are separated like other players do */
    fun parse(reader: BufferedReader, progress: (Int) -> Unit = {}): Result {
        val out = ArrayList<Channel>()
        val vod = ArrayList<VodItem>()
        var epg: String? = null
        var attrs: Map<String, String> = emptyMap()
        var name = ""
        var grp = ""
        var pending = false
        var n = 0
        // the same stream in several groups gets its own id per entry (favourites, "playing" mark)
        val seen = HashMap<String, Int>()
        reader.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.isEmpty() -> {}
                line.startsWith("#EXTM3U") -> epg = epgRe.find(line)?.groupValues?.get(1)?.split(",")?.firstOrNull()
                line.startsWith("#EXTINF") -> {
                    attrs = attrRe.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    name = nameAfterComma(line)
                    grp = attrs["group-title"] ?: ""
                    pending = true
                }
                line.startsWith("#EXTGRP:") -> grp = line.substringAfter(":").trim()
                line.startsWith("#") -> {}
                else -> if (pending) {
                    val chName = name.ifBlank { attrs["tvg-name"] ?: "Eintrag ${out.size + 1}" }
                    val low = line.lowercase()
                    val isVod = low.contains("/movie/") || low.contains("/series/") ||
                        low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".avi")
                    if (isVod) {
                        vod.add(VodItem(line.hashCode().toString(16), chName, attrs["tvg-logo"] ?: "",
                            grp.ifBlank { "Sonstige" }, "", line.substringAfterLast('.', "mp4").take(4), "movie", line))
                    } else {
                        out.add(
                            Channel(
                                id = line.hashCode().toString(16).let { base ->
                                    val k = (seen[base] ?: 0) + 1; seen[base] = k
                                    if (k == 1) base else "$base-$k"
                                },
                                name = chName,
                                group = grp.ifBlank { "Ohne Gruppe" },
                                logo = attrs["tvg-logo"] ?: "",
                                url = line,
                                epgId = attrs["tvg-id"] ?: "",
                                num = attrs["tvg-chno"]?.toIntOrNull() ?: (out.size + 1),
                                archive = (attrs["catchup-days"] ?: attrs["tvg-rec"] ?: attrs["timeshift"])?.toIntOrNull()
                                    ?: if (attrs.containsKey("catchup") || attrs.containsKey("catchup-source")) 3 else 0,
                                catchupSrc = attrs["catchup-source"] ?: ""
                            )
                        )
                    }
                    n++
                    if (n % 500 == 0) progress(n)
                    pending = false; grp = ""
                }
            }
        }
        return Result(out, vod, epg)
    }

    private fun nameAfterComma(line: String): String {
        var inQ = false
        for (i in line.indices) {
            val c = line[i]
            if (c == '"') inQ = !inQ
            else if (c == ',' && !inQ) return line.substring(i + 1).trim()
        }
        return ""
    }
}

/** Reads a JSON array of objects piece by piece (low memory). The map is reused: copy values right away. */
object JsonStream {
    fun objects(r: Reader, each: (Map<String, String>) -> Unit) {
        val jr = JsonReader(r)
        jr.isLenient = true
        if (jr.peek() != JsonToken.BEGIN_ARRAY) throw Exception("Unerwartete Antwort vom Server (Zugangsdaten prüfen)")
        jr.beginArray()
        val m = HashMap<String, String>()
        while (jr.hasNext()) {
            if (jr.peek() != JsonToken.BEGIN_OBJECT) { jr.skipValue(); continue }
            m.clear()
            jr.beginObject()
            while (jr.hasNext()) {
                val k = jr.nextName()
                when (jr.peek()) {
                    JsonToken.STRING, JsonToken.NUMBER -> m[k] = jr.nextString()
                    JsonToken.BOOLEAN -> m[k] = jr.nextBoolean().toString()
                    JsonToken.NULL -> jr.nextNull()
                    else -> jr.skipValue()
                }
            }
            jr.endObject()
            each(m)
        }
        jr.endArray()
    }

    fun writeChannels(f: File, l: List<Channel>) {
        val tmp = File(f.path + ".tmp")
        JsonWriter(tmp.bufferedWriter()).use { w ->
            w.beginArray()
            for (c in l) {
                w.beginObject()
                w.name("i").value(c.id); w.name("n").value(c.name); w.name("g").value(c.group); w.name("l").value(c.logo)
                w.name("u").value(c.url); w.name("e").value(c.epgId); w.name("c").value(c.num.toLong())
                w.name("a").value(c.archive.toLong()); w.name("cs").value(c.catchupSrc)
                w.endObject()
            }
            w.endArray()
        }
        tmp.renameTo(f)
    }

    fun readChannels(f: File): List<Channel> {
        val out = ArrayList<Channel>()
        f.bufferedReader().use { r ->
            objects(r) { m ->
                out.add(Channel(m["i"] ?: "", m["n"] ?: "", m["g"] ?: "", m["l"] ?: "", m["u"] ?: "", m["e"] ?: "",
                    m["c"]?.toIntOrNull() ?: 0, m["a"]?.toIntOrNull() ?: 0, m["cs"] ?: ""))
            }
        }
        return out
    }
}

object XtreamParser {
    fun categories(json: String): Map<String, String> {
        val arr = JSONArray(json)
        val m = LinkedHashMap<String, String>()   // keeps the provider's category order
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            m[o.optString("category_id")] = o.optString("category_name")
        }
        return m
    }

    fun live(r: Reader, cats: Map<String, String>, pl: Playlist, progress: (Int) -> Unit = {}): List<Channel> {
        val base = pl.xtreamBase()
        val out = ArrayList<Channel>()
        JsonStream.objects(r) { m ->
            val sid = m["stream_id"] ?: return@objects
            out.add(
                Channel(
                    id = sid,
                    name = m["name"] ?: "",
                    group = cats[m["category_id"]] ?: "Ohne Gruppe",
                    logo = m["stream_icon"] ?: "",
                    url = "$base/live/${pl.user}/${pl.pass}/$sid.ts",
                    epgId = m["epg_channel_id"] ?: "",
                    num = m["num"]?.toDoubleOrNull()?.toInt() ?: (out.size + 1),
                    archive = if (m["tv_archive"]?.toDoubleOrNull()?.toInt() == 1)
                        (m["tv_archive_duration"]?.toDoubleOrNull()?.toInt() ?: 3).coerceAtLeast(1) else 0
                )
            )
            if (out.size % 500 == 0) progress(out.size)
        }
        return out
    }
}

object EpgParser {
    private val fmtZ = SimpleDateFormat("yyyyMMddHHmmssZ", Locale.US)
    private val fmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)

    /** "20261119203000 +0100", "20261119203000+0100" and "20261119203000" (local time) */
    private fun time(s: String?): Long {
        if (s.isNullOrBlank()) return 0
        val t = s.replace(" ", "")
        return try {
            if (t.length > 14) fmtZ.parse(t)!!.time else fmt.parse(t.take(14).padEnd(14, '0'))!!.time
        } catch (e: Exception) { 0 }
    }

    fun open(input: InputStream): InputStream {
        val b = BufferedInputStream(input, 65536)
        b.mark(2)
        val m1 = b.read(); val m2 = b.read()
        b.reset()
        return if (m1 == 0x1f && m2 == 0x8b) GZIPInputStream(b, 65536) else b
    }

    /** Streams the XMLTV file straight into the database; only channels of the playlist are kept */
    fun parseInto(input: InputStream, w: EpgDb.Writer, wantedIds: Set<String>, wantedNames: Set<String>,
                  hoursBack: Int, progress: (Int) -> Unit) {
        val now = System.currentTimeMillis()
        val from = now - hoursBack * 3600_000L
        val to = now + 48 * 3600_000L
        val accepted = HashSet<String>(wantedIds)
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(open(input), null)
        var curChannel: String? = null
        var progCh: String? = null
        var start = 0L; var stop = 0L
        var title = ""; var desc = ""
        var held: Held? = null
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "channel" -> curChannel = p.getAttributeValue(null, "id")?.lowercase()
                    "display-name" -> {
                        val c = curChannel
                        if (c != null) {
                            val dn = p.nextText().trim().lowercase()
                            if (dn in wantedNames) { w.name(dn, c); accepted.add(c) }
                        }
                    }
                    "programme" -> {
                        val c = p.getAttributeValue(null, "channel")?.lowercase()
                        if (c != null && c in accepted) {
                            start = time(p.getAttributeValue(null, "start"))
                            stop = time(p.getAttributeValue(null, "stop"))
                            // without an end time the programme lasts until the next one starts (decided later)
                            progCh = if (start > 0 && start < to && (stop == 0L || stop > from)) c else null
                        } else progCh = null
                        title = ""; desc = ""
                    }
                    "title" -> if (progCh != null && title.isEmpty()) title = p.nextText().trim()
                    "desc" -> if (progCh != null && desc.isEmpty()) desc = p.nextText().trim()
                }
            } else if (ev == XmlPullParser.END_TAG) {
                when (p.name) {
                    "channel" -> curChannel = null
                    "programme" -> {
                        val c = progCh
                        if (c != null) {
                            // a programme without end time waits for the next one of the same channel
                            val h = held
                            if (h != null) {
                                val end = if (h.ch == c && start > h.start) start else h.start + 3600_000L
                                if (end > from) w.prog(h.ch, h.start, end, h.title, h.desc)
                                held = null
                            }
                            if (stop == 0L) held = Held(c, start, title, desc)
                            else w.prog(c, start, stop, title, desc)
                            if (w.count() % 2000 == 0) progress(w.count())
                        }
                        progCh = null
                    }
                }
            }
            ev = p.next()
        }
        held?.let { h -> if (h.start + 3600_000L > from) w.prog(h.ch, h.start, h.start + 3600_000L, h.title, h.desc) }
    }

    private class Held(val ch: String, val start: Long, val title: String, val desc: String)
}
