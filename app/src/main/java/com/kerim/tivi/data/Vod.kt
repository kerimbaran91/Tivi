package com.kerim.tivi.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class VodItem(
    val id: String, val name: String, val img: String, val cat: String,
    val rating: String, val ext: String, val kind: String, // "movie" | "series"
    val url: String = "",  // direct link (movies from M3U lists)
    val added: Long = 0    // ms: movie added / series last changed (new episodes) at the provider
) {
    fun toJson(): JSONObject = JSONObject().put("i", id).put("n", name).put("p", img).put("c", cat)
        .put("r", rating).put("x", ext).put("k", kind).put("u", url).put("a", added)

    companion object {
        fun fromJson(o: JSONObject) = VodItem(o.optString("i"), o.optString("n"), o.optString("p"),
            o.optString("c"), o.optString("r"), o.optString("x"), o.optString("k"), o.optString("u"), o.optLong("a"))
    }
}

data class Episode(
    val id: String, val season: Int, val num: Int, val title: String,
    val ext: String, val plot: String, val img: String, val durSecs: Int
)

class VodDetail(
    val plot: String, val genre: String, val year: String, val duration: String,
    val cast: String, val director: String, val img: String, val rating: String,
    val trailer: String = "", val backdrop: String = "", val ext: String = ""
)

data class Progress(
    val id: String, val kind: String, val name: String, val img: String,
    val pos: Long, val dur: Long, val t: Long,
    val seriesId: String = "", val season: Int = 0, val ep: Int = 0, val epTitle: String = ""
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("k", kind).put("n", name).put("img", img)
        .put("p", pos).put("d", dur).put("t", t).put("s", seriesId).put("se", season).put("e", ep).put("et", epTitle)

    companion object {
        fun fromJson(o: JSONObject) = Progress(o.optString("id"), o.optString("k"), o.optString("n"),
            o.optString("img"), o.optLong("p"), o.optLong("d"), o.optLong("t"), o.optString("s"),
            o.optInt("se"), o.optInt("e"), o.optString("et"))
    }
}

fun fmtTime(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

object VodRepo {
    private lateinit var ctx: Context
    @Volatile var movies: List<VodItem> = emptyList(); private set
    @Volatile var series: List<VodItem> = emptyList(); private set
    @Volatile var movieCats: List<String> = emptyList(); private set
    @Volatile var seriesCats: List<String> = emptyList(); private set
    @Volatile private var loadedFor: String? = null
    private val lock = Mutex()

    /** Episodes queued for the player (series autoplay) */
    var queue: List<Episode> = emptyList()
    var queueSeries: VodItem? = null

    fun init(c: Context) { ctx = c.applicationContext }

    private fun pl() = Repo.store.active()
    private fun prefs() = ctx.getSharedPreferences("tivi_vod", Context.MODE_PRIVATE)

    /** Next load() fetches movies and series again from the provider */
    fun markStale(pid: String) { prefs().edit().remove("loaded_$pid").apply() }

    fun reset() { loadedFor = null; movies = emptyList(); series = emptyList(); movieCats = emptyList(); seriesCats = emptyList() }

    private fun file(pid: String, k: String): File {
        File(ctx.filesDir, "vod_${k}_$pid.json").delete()   // old cache with self-made order
        return File(ctx.filesDir, "vod2_${k}_$pid.json")
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
    private fun api(p: Playlist, action: String) =
        "${p.xtreamBase()}/player_api.php?username=${enc(p.user)}&password=${enc(p.pass)}&action=$action"

    private fun fetchText(url: String) = Repo.get(url).use { it.body!!.string() }

    /** Movies found in an M3U list (stored by Repo while reading the playlist) */
    fun setM3uMovies(pid: String, l: List<VodItem>) {
        writeList(file(pid, "movie"), l)
        writeList(file(pid, "series"), emptyList())
        movies = l; series = emptyList(); movieCats = cats(l); seriesCats = emptyList(); loadedFor = pid
    }

    /** Returns error text or null */
    suspend fun load(force: Boolean = false): String? = lock.withLock {
        withContext(Dispatchers.IO) {
            val p = pl() ?: return@withContext "Keine Playlist"
            if (p.type != "xtream") {
                if (loadedFor != p.id) {
                    val fm = file(p.id, "movie")
                    if (fm.exists()) try { movies = readList(fm); movieCats = cats(movies); series = emptyList(); seriesCats = emptyList(); loadedFor = p.id } catch (e: Exception) {}
                }
                return@withContext if (movies.isEmpty()) "Diese Playlist enthält keine Filme." else null
            }
            try {
                if (loadedFor != p.id && !force) {
                    val fm = file(p.id, "movie"); val fs = file(p.id, "series")
                    if (fm.exists() && fs.exists()) {
                        try { movies = readList(fm); series = readList(fs) } catch (e: Exception) { fm.delete(); fs.delete() }
                        movieCats = cats(movies); seriesCats = cats(series)
                        loadedFor = p.id
                    }
                }
                val stale = System.currentTimeMillis() - prefs().getLong("loaded_${p.id}", 0) > 12 * 3600_000L ||
                    prefs().getInt("fmt_${p.id}", 0) < 2   // older cache without "added" dates
                if (force || stale || loadedFor != p.id) {
                    Repo.status.value = "Filme und Serien werden geladen…"
                    val mc = XtreamParser.categories(fetchText(api(p, "get_vod_categories")))
                    val m = Repo.get(api(p, "get_vod_streams")).use { parseItems(it.body!!.charStream().buffered(65536), mc, "movie", "stream_id", "stream_icon") }
                    val sc = XtreamParser.categories(fetchText(api(p, "get_series_categories")))
                    val s = Repo.get(api(p, "get_series")).use { parseItems(it.body!!.charStream().buffered(65536), sc, "series", "series_id", "cover") }
                    // keep the provider's category order also in the cache (like TiviMate)
                    fun byCat(l: List<VodItem>, c: Map<String, String>): List<VodItem> {
                        val pos = HashMap<String, Int>(); c.values.forEachIndexed { i, n -> pos.putIfAbsent(n, i) }
                        return l.sortedBy { pos[it.cat] ?: Int.MAX_VALUE }
                    }
                    movies = byCat(m, mc); series = byCat(s, sc)
                    movieCats = orderedCats(mc, m); seriesCats = orderedCats(sc, s)
                    writeList(file(p.id, "movie"), movies); writeList(file(p.id, "series"), series)
                    prefs().edit().putLong("loaded_${p.id}", System.currentTimeMillis()).putInt("fmt_${p.id}", 2).apply()
                    loadedFor = p.id
                }
                null
            } catch (e: OutOfMemoryError) {
                "Zu wenig Speicher – die Film-/Serienliste deines Anbieters ist sehr groß."
            } catch (e: Exception) {
                if (movies.isEmpty() && series.isEmpty()) "Laden fehlgeschlagen: ${e.message}" else null
            } finally {
                Repo.status.value = ""
            }
        }
    }

    /** provider date: unix seconds (sometimes ms) -> ms; 0 if missing or in the future */
    private fun toMs(v: String?): Long {
        val n = v?.trim()?.toLongOrNull() ?: return 0L
        val ms = if (n > 100_000_000_000L) n else n * 1000
        return if (ms > System.currentTimeMillis() + 86_400_000L || ms < 946_684_800_000L) 0L else ms
    }

    const val NEW_DAYS = 7
    fun isNew(v: VodItem) = v.added > System.currentTimeMillis() - NEW_DAYS * 86_400_000L

    /** new in the last 7 days, newest first */
    fun newest(kind: String): List<VodItem> =
        (if (kind == "series") series else movies).filter { isNew(it) }.sortedByDescending { it.added }

    private fun cats(l: List<VodItem>): List<String> { val s = LinkedHashSet<String>(); l.forEach { s.add(it.cat) }; return s.toList() }
    private fun orderedCats(m: Map<String, String>, l: List<VodItem>): List<String> {
        val used = l.map { it.cat }.toHashSet()
        return m.values.filter { it in used }.distinct() + (used - m.values.toSet()).toList()
    }

    private fun parseItems(r: java.io.Reader, cats: Map<String, String>, kind: String, idKey: String, imgKey: String): List<VodItem> {
        val out = ArrayList<VodItem>()
        JsonStream.objects(r) { m ->
            val id = m[idKey] ?: return@objects
            out.add(VodItem(id, m["name"] ?: "", m[imgKey] ?: "", cats[m["category_id"]] ?: "Sonstige",
                m["rating"] ?: "", m["container_extension"] ?: "mp4", kind,
                added = toMs(m[if (kind == "series") "last_modified" else "added"])))
        }
        return out
    }

    private fun readList(f: File): List<VodItem> {
        val out = ArrayList<VodItem>()
        f.bufferedReader().use { r ->
            JsonStream.objects(r) { m ->
                out.add(VodItem(m["i"] ?: "", m["n"] ?: "", m["p"] ?: "", m["c"] ?: "", m["r"] ?: "", m["x"] ?: "", m["k"] ?: "", m["u"] ?: "",
                    m["a"]?.toLongOrNull() ?: 0L))
            }
        }
        return out
    }

    private fun writeList(f: File, l: List<VodItem>) {
        val tmp = File(f.path + ".tmp")
        android.util.JsonWriter(tmp.bufferedWriter()).use { w ->
            w.beginArray()
            for (v in l) {
                w.beginObject()
                w.name("i").value(v.id); w.name("n").value(v.name); w.name("p").value(v.img); w.name("c").value(v.cat)
                w.name("r").value(v.rating); w.name("x").value(v.ext); w.name("k").value(v.kind); w.name("u").value(v.url)
                w.name("a").value(v.added)
                w.endObject()
            }
            w.endArray()
        }
        tmp.renameTo(f)
    }

    fun movieUrl(v: VodItem): String { if (v.url.isNotBlank()) return v.url; val p = pl()!!; return "${p.xtreamBase()}/movie/${p.user}/${p.pass}/${v.id}.${v.ext.ifBlank { "mp4" }}" }
    fun episodeUrl(e: Episode): String { val p = pl()!!; return "${p.xtreamBase()}/series/${p.user}/${p.pass}/${e.id}.${e.ext.ifBlank { "mp4" }}" }

    private fun s(o: JSONObject?, k: String) = o?.optString(k)?.let { if (it == "null") "" else it } ?: ""

    /** backdrop_path is an array in most panels, sometimes a plain string */
    private fun backdrop(o: JSONObject?): String {
        if (o == null) return ""
        o.optJSONArray("backdrop_path")?.let { a -> if (a.length() > 0) return a.optString(0) }
        return s(o, "backdrop_path")
    }

    private val detailCache = java.util.concurrent.ConcurrentHashMap<String, VodDetail>()

    /** Details for the hero area (cached; movies and series) */
    suspend fun detail(v: VodItem): VodDetail? {
        val key = "${v.kind}:${v.id}"
        detailCache[key]?.let { return it }
        val d = if (v.kind == "series") seriesInfo(v)?.detail else movieInfo(v)
        if (d != null) detailCache[key] = d
        return d
    }

    suspend fun movieInfo(v: VodItem): VodDetail? = withContext(Dispatchers.IO) {
        if (pl()?.type != "xtream" || v.url.isNotBlank()) return@withContext null
        try {
            val o = JSONObject(fetchText(api(pl()!!, "get_vod_info&vod_id=${v.id}")))
            val i = o.optJSONObject("info")
            VodDetail(s(i, "plot").ifBlank { s(i, "description") }, s(i, "genre"),
                s(i, "releasedate").take(4).ifBlank { s(i, "year") }, s(i, "duration"),
                s(i, "cast").ifBlank { s(i, "actors") }, s(i, "director"),
                s(i, "movie_image").ifBlank { v.img }, s(i, "rating").ifBlank { v.rating },
                s(i, "youtube_trailer"), backdrop(i), s(o.optJSONObject("movie_data"), "container_extension"))
        } catch (e: Exception) { null }
    }

    class SeriesInfo(val detail: VodDetail, val episodes: List<Episode>)

    suspend fun seriesInfo(v: VodItem): SeriesInfo? = withContext(Dispatchers.IO) {
        try {
            val o = JSONObject(fetchText(api(pl()!!, "get_series_info&series_id=${v.id}")))
            val i = o.optJSONObject("info")
            val d = VodDetail(s(i, "plot"), s(i, "genre"), s(i, "releaseDate").take(4).ifBlank { s(i, "releasedate").take(4) },
                "", s(i, "cast"), s(i, "director"), s(i, "cover").ifBlank { v.img }, s(i, "rating").ifBlank { v.rating },
                s(i, "youtube_trailer"), backdrop(i))
            val eps = ArrayList<Episode>()
            val epsObj = o.optJSONObject("episodes")
            if (epsObj != null) {
                epsObj.keys().forEach { key ->
                    val arr = epsObj.optJSONArray(key) ?: return@forEach
                    for (k in 0 until arr.length()) {
                        val e = arr.getJSONObject(k)
                        val inf = e.optJSONObject("info")
                        eps.add(Episode(e.optString("id"), e.optInt("season", key.toIntOrNull() ?: 1),
                            e.optInt("episode_num", k + 1), s(e, "title"), e.optString("container_extension", "mp4"),
                            s(inf, "plot"), s(inf, "movie_image"), inf?.optInt("duration_secs") ?: 0))
                    }
                }
            } else {
                val arr = o.optJSONArray("episodes")
                if (arr != null) for (k in 0 until arr.length()) {
                    val sub = arr.optJSONArray(k) ?: continue
                    for (j in 0 until sub.length()) {
                        val e = sub.getJSONObject(j); val inf = e.optJSONObject("info")
                        eps.add(Episode(e.optString("id"), e.optInt("season", k + 1), e.optInt("episode_num", j + 1),
                            s(e, "title"), e.optString("container_extension", "mp4"), s(inf, "plot"), s(inf, "movie_image"),
                            inf?.optInt("duration_secs") ?: 0))
                    }
                }
            }
            eps.sortWith(compareBy({ it.season }, { it.num }))
            SeriesInfo(d, eps)
        } catch (e: Exception) { null }
    }

    // ---------- Progress / resume ----------

    private fun pid() = pl()?.id ?: "none"

    fun progressMap(): MutableMap<String, Progress> {
        val o = JSONObject(prefs().getString("prog_${pid()}", "{}"))
        val m = LinkedHashMap<String, Progress>()
        o.keys().forEach { k -> m[k] = Progress.fromJson(o.getJSONObject(k)) }
        return m
    }

    private fun saveMap(m: Map<String, Progress>) {
        val o = JSONObject()
        m.values.sortedByDescending { it.t }.take(200).forEach { o.put(it.id, it.toJson()) }
        prefs().edit().putString("prog_${pid()}", o.toString()).apply()
    }

    fun progress(id: String): Progress? = progressMap()[id]

    fun watched(): MutableSet<String> = prefs().getStringSet("w_${pid()}", emptySet())!!.toMutableSet()
    fun isWatched(id: String) = id in watched()

    fun setWatched(id: String, on: Boolean) {
        val w = watched(); if (on) w.add(id) else w.remove(id)
        prefs().edit().putStringSet("w_${pid()}", w).apply()
        if (on) { val m = progressMap(); m.remove(id); saveMap(m) }
    }

    // ---------- History (Verlauf): everything played, finished ones included ----------
    private fun histMap(): MutableMap<String, Progress> {
        val o = JSONObject(prefs().getString("hist_${pid()}", "{}"))
        val m = LinkedHashMap<String, Progress>()
        o.keys().forEach { k -> m[k] = Progress.fromJson(o.getJSONObject(k)) }
        return m
    }

    private fun saveHist(m: Map<String, Progress>) {
        val o = JSONObject()
        m.values.sortedByDescending { it.t }.take(300).forEach { o.put(it.id, it.toJson()) }
        prefs().edit().putString("hist_${pid()}", o.toString()).apply()
    }

    private fun addHistory(p: Progress) {
        val m = histMap()
        val key = if (p.seriesId.isNotEmpty()) "series:${p.seriesId}" else p.id
        m[key] = p.copy(id = key)
        saveHist(m)
    }

    /** Newest first; a finished title has pos == dur */
    fun historyList(): List<Progress> {
        val h = histMap()
        // Titles played before the history existed
        progressMap().values.filter { it.kind == "movie" || it.id.startsWith("series:") }.forEach { if (it.id !in h) h[it.id] = it }
        return h.values.sortedByDescending { it.t }
    }

    fun isDone(p: Progress) = p.dur > 0 && p.dur - p.pos < 30_000

    fun removeHistory(id: String) {
        val m = histMap(); m.remove(id); saveHist(m)
        val pm = progressMap(); pm.remove(id); saveMap(pm)
    }

    /** Called regularly by the player. Under 30 s left counts as watched. */
    fun savePosition(p: Progress) {
        if (p.pos >= 10_000 || (p.dur > 0 && p.dur - p.pos < 30_000)) addHistory(p)
        if (p.dur > 0 && p.dur - p.pos < 30_000) {
            setWatched(p.id, true)
            if (p.seriesId.isNotEmpty()) {
                val m = progressMap(); m.remove("series:${p.seriesId}"); saveMap(m)
                prefs().edit().putString("sp_${pid()}_${p.seriesId}", p.id).putBoolean("spdone_${pid()}_${p.seriesId}", true).apply()
            }
            return
        }
        if (p.pos < 10_000) return
        if (isWatched(p.id)) { val w = watched(); w.remove(p.id); prefs().edit().putStringSet("w_${pid()}", w).apply() }
        val m = progressMap()
        m[p.id] = p
        if (p.seriesId.isNotEmpty()) {
            m["series:${p.seriesId}"] = p.copy(id = "series:${p.seriesId}")
            prefs().edit().putString("sp_${pid()}_${p.seriesId}", p.id).putBoolean("spdone_${pid()}_${p.seriesId}", false).apply()
        }
        saveMap(m)
    }

    /** Last episode id played in a series and whether it was finished */
    fun seriesPointer(seriesId: String): Pair<String?, Boolean> =
        prefs().getString("sp_${pid()}_$seriesId", null) to prefs().getBoolean("spdone_${pid()}_$seriesId", false)

    /** Items for the "Weiterschauen" list: movies and series (one entry per series) */
    fun continueList(): List<Progress> =
        progressMap().values.filter { it.kind == "movie" || it.id.startsWith("series:") }.sortedByDescending { it.t }

    // ---------- My list (watchlist) ----------
    private fun myKeys(): MutableList<String> {
        val a = org.json.JSONArray(prefs().getString("my_${pid()}", "[]"))
        return (0 until a.length()).map { a.getString(it) }.toMutableList()
    }
    fun inMyList(v: VodItem) = "${v.kind}:${v.id}" in myKeys()
    fun toggleMyList(v: VodItem): Boolean {
        val l = myKeys(); val k = "${v.kind}:${v.id}"
        val on = if (l.remove(k)) false else { l.add(0, k); true }
        val a = org.json.JSONArray(); l.forEach { a.put(it) }
        prefs().edit().putString("my_${pid()}", a.toString()).apply()
        return on
    }
    fun myList(): List<VodItem> {
        val m = HashMap<String, VodItem>()
        movies.forEach { m["movie:${it.id}"] = it }; series.forEach { m["series:${it.id}"] = it }
        return myKeys().mapNotNull { m[it] }
    }

    fun removeContinue(id: String) { val m = progressMap(); m.remove(id); saveMap(m) }
}
