package com.kerim.tivi.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object Repo {
    val UA: String get() = if (::store.isInitialized) store.userAgent else Store.DEFAULT_UA

    lateinit var store: Store
    private lateinit var appCtx: Context

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true).followSslRedirects(true)
            .build()
    }

    @Volatile var channels: List<Channel> = emptyList(); private set
    @Volatile var loadedFor: String? = null; private set
    @Volatile private var groupMap: Map<String, List<Channel>> = emptyMap()
    @Volatile private var groupList: List<String> = emptyList()

    lateinit var epgDb: EpgDb; private set
    private val progCache = ConcurrentHashMap<String, List<Programme>>()

    /** Bumped whenever channels or EPG change, UI observes it */
    val version = MutableStateFlow(0)
    val status = MutableStateFlow("")

    /** List that the player switches through */
    var playList: List<Channel> = emptyList()

    /** Work that must finish even when the screen that started it is closed (e.g. refresh from the settings) */
    val appScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)

    private val loadLock = Mutex()
    /** A channel list is being loaded right now */
    val loadingChannels: Boolean get() = loadLock.isLocked
    private val epgLock = Mutex()

    fun init(ctx: Context) {
        if (::appCtx.isInitialized) return
        appCtx = ctx.applicationContext
        store = Store(appCtx)
        epgDb = EpgDb(appCtx)
    }

    /** Last channel shown in the full-screen player (the start screen focuses it) */
    @Volatile var lastPlayedId: String? = null

    private fun setChannels(input: List<Channel>) {
        // Exactly the provider's order (like TiviMate): the list is already sorted when it is fetched
        val l = input
        val m = LinkedHashMap<String, ArrayList<Channel>>()
        for (c in l) m.getOrPut(c.group) { ArrayList() }.add(c)
        groupMap = m
        groupList = m.keys.toList()
        channels = l
    }

    /** Visible TV groups (group management: order, hidden groups) */
    fun groups(): List<String> = Groups.visible("tv", groupList)
    /** All TV groups of the playlist as the provider sends them */
    fun allGroups(): List<String> = groupList

    private var visG: List<String>? = null
    private var visC: List<Channel>? = null
    private var visOut: List<Channel> = emptyList()
    /** Channels of all visible groups, in group order */
    @Synchronized
    fun visibleChannels(): List<Channel> {
        val g = groups()
        val c = channels
        if (visG === g && visC === c) return visOut
        val hidden = Groups.hidden("tv")
        val out = if (hidden.isEmpty() && store.grpSort(store.active()?.id ?: "", "tv") == Groups.DEFAULT) c
                  else g.flatMap { groupMap[it] ?: emptyList() }
        visG = g; visC = c; visOut = out
        return out
    }
    fun inGroup(g: String): List<Channel> = groupMap[g] ?: emptyList()

    fun byId(id: String) = channels.firstOrNull { it.id == id }

    fun get(url: String): okhttp3.Response {
        val req = Request.Builder().url(url).header("User-Agent", UA).build()
        val r = http.newCall(req).execute()
        if (!r.isSuccessful) { r.close(); throw Exception("HTTP ${r.code}") }
        return r
    }

    // "ch2": lists cached with the old self-made order are fetched again once
    private fun cacheFile(pid: String): File {
        File(appCtx.filesDir, "ch_$pid.json").delete(); File(appCtx.filesDir, "ord_$pid.txt").delete()
        return File(appCtx.filesDir, "ch2_$pid.json")
    }
    private fun epgFile(pid: String) = File(appCtx.cacheDir, "epg_$pid.xml")

    private fun fmtN(n: Int) = String.format(java.util.Locale.GERMANY, "%,d", n)

    /** Load channels of the active playlist: from cache, then from network if stale/forced */
    suspend fun loadChannels(force: Boolean = false): String? = loadLock.withLock {
        withContext(Dispatchers.IO) {
            var pl = store.active() ?: return@withContext "Keine Playlist"
            // M3U link of an Xtream panel -> use the fast Xtream API, keep the link as fallback
            pl.asXtream()?.let { x -> store.replacePlaylist(x); pl = x }
            try {
                if (loadedFor != pl.id) {
                    val f = cacheFile(pl.id)
                    if (f.exists()) {
                        setChannels(try { JsonStream.readChannels(f) } catch (e: Exception) { f.delete(); emptyList() })
                        progCache.clear()
                        loadedFor = pl.id
                        version.value++
                    }
                }
                val stale = System.currentTimeMillis() - store.lastLoaded(pl.id) > 12 * 3600_000L
                if (force || stale || loadedFor != pl.id) {
                    status.value = "Kanäle werden geladen…"
                    val list = fetchChannels(pl)
                    setChannels(list)
                    loadedFor = pl.id
                    JsonStream.writeChannels(cacheFile(pl.id), list)
                    store.setLastLoaded(pl.id, System.currentTimeMillis())
                    progCache.clear()
                    version.value++
                }
                status.value = ""
                null
            } catch (e: OutOfMemoryError) {
                status.value = ""
                "Zu wenig Speicher zum Laden der Kanäle"
            } catch (e: Exception) {
                status.value = ""
                if (e is java.net.SocketTimeoutException) "Der Server antwortet nicht (Zeitüberschreitung)"
                else "Laden fehlgeschlagen: ${e.message}"
            }
        }
    }

    private fun fetchChannels(pl: Playlist): List<Channel> {
        if (pl.type == "xtream") {
            try {
                val base = pl.xtreamBase()
                val auth = "username=${enc(pl.user)}&password=${enc(pl.pass)}"
                val cats = get("$base/player_api.php?$auth&action=get_live_categories").use {
                    XtreamParser.categories(it.body!!.string())
                }
                val list = get("$base/player_api.php?$auth&action=get_live_streams").use {
                    XtreamParser.live(it.body!!.charStream().buffered(65536), cats, pl) { n ->
                        status.value = "Kanäle werden geladen… ${fmtN(n)}"
                    }
                }
                // Like TiviMate: categories in the order of get_live_categories,
                // channels inside a category in the order the provider sends them (stable sort)
                val catPos = HashMap<String, Int>()
                cats.values.forEachIndexed { i, n -> catPos.putIfAbsent(n, i) }
                return list.sortedBy { catPos[it.group] ?: Int.MAX_VALUE }
            } catch (e: Exception) {
                if (pl.url.isBlank()) throw e   // no M3U link to fall back to
            }
        }
        return get(pl.url).use { r ->
            val res = M3uParser.parse(r.body!!.charStream().buffered(65536)) { n ->
                status.value = "Playlist wird gelesen… ${fmtN(n)} Einträge"
            }
            if (pl.epgUrl.isBlank() && !res.epgUrl.isNullOrBlank()) {
                store.replacePlaylist(pl.copy(epgUrl = res.epgUrl!!))
            }
            VodRepo.setM3uMovies(pl.id, res.movies)
            res.channels
        }
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    fun epgUrlFor(pl: Playlist): String? = when {
        pl.epgUrl.isNotBlank() -> pl.epgUrl
        pl.type == "xtream" -> "${pl.xtreamBase()}/xmltv.php?username=${enc(pl.user)}&password=${enc(pl.pass)}"
        else -> null
    }

    /** Account / expiry info (Xtream) – refreshed every 6 hours */
    suspend fun loadAccount(force: Boolean = false) { store.active()?.let { loadAccountFor(it, force) } }

    suspend fun loadAccountFor(pl: Playlist, force: Boolean = false) = withContext(Dispatchers.IO) {
        if (pl.type != "xtream") return@withContext
        if (!force && store.accExp(pl.id) >= 0 && System.currentTimeMillis() - store.accTime(pl.id) < 6 * 3600_000L) return@withContext
        try {
            val txt = get("${pl.xtreamBase()}/player_api.php?username=${enc(pl.user)}&password=${enc(pl.pass)}").use { it.body!!.string() }
            val ui = org.json.JSONObject(txt).optJSONObject("user_info") ?: return@withContext
            val exp = ui.optString("exp_date").toLongOrNull()?.let { it * 1000 } ?: 0L
            store.setAccount(pl.id, exp, ui.optString("status"), ui.optString("max_connections").toIntOrNull() ?: 0,
                ui.optString("active_cons").toIntOrNull() ?: 0)
            version.value++
        } catch (e: Exception) { }
    }

    /** Checks Xtream login data; null = ok, otherwise a German error text */
    suspend fun checkLogin(pl: Playlist): String? = withContext(Dispatchers.IO) {
        try {
            val txt = get("${pl.xtreamBase()}/player_api.php?username=${enc(pl.user)}&password=${enc(pl.pass)}").use { it.body!!.string() }
            val o = org.json.JSONObject(txt)
            val ui = o.optJSONObject("user_info") ?: return@withContext "Server antwortet nicht wie ein Xtream-Server"
            if (ui.optInt("auth", 1) == 0) return@withContext "Benutzername oder Passwort falsch"
            null
        } catch (e: java.net.UnknownHostException) { "Server nicht gefunden – Adresse prüfen"
        } catch (e: java.net.SocketTimeoutException) { "Server antwortet nicht (Zeitüberschreitung)"
        } catch (e: org.json.JSONException) { "Benutzername oder Passwort falsch"
        } catch (e: Exception) { "Verbindung fehlgeschlagen: ${e.message}" }
    }

    /** TV guide: downloaded at most once a day, parsed with low priority straight into the database */
    suspend fun loadEpg(force: Boolean = false) = epgLock.withLock {
        withContext(Dispatchers.IO) {
            val pl = store.active() ?: return@withContext
            val url = epgUrlFor(pl) ?: return@withContext
            val stale = System.currentTimeMillis() - store.lastEpg(pl.id) > store.epgIntervalH * 3600_000L
            if (!force && !stale && epgDb.hasData(pl.id)) return@withContext
            val f = epgFile(pl.id)
            val tid = android.os.Process.myTid()
            val oldPrio = android.os.Process.getThreadPriority(tid)
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                status.value = "TV-Programm wird geladen…"
                get(url).use { r ->
                    val tmp = File(f.path + ".tmp")
                    r.body!!.byteStream().use { inp -> tmp.outputStream().use { inp.copyTo(it, 65536) } }
                    tmp.renameTo(f)
                }
                val chs = channels
                // no channels (e.g. no internet while switching): keep the old guide instead of saving an empty one
                if (chs.isEmpty()) { f.delete(); return@withContext }
                val ids = chs.mapNotNull { it.epgId.lowercase().ifBlank { null } }.toHashSet()
                val names = chs.map { it.name.lowercase() }.toHashSet()
                val back = maxOf((chs.maxOfOrNull { it.archive } ?: 0).coerceAtMost(7), store.epgKeepDays) * 24 + 3
                epgDb.clear(pl.id)
                val w = epgDb.Writer(pl.id)
                var ok = false
                try {
                    f.inputStream().use {
                        EpgParser.parseInto(it, w, ids, names, back) { n -> status.value = "TV-Programm: ${fmtN(n)} Sendungen…" }
                    }
                    ok = true
                } finally { w.finish(ok) }
                f.delete()
                store.setLastEpg(pl.id, System.currentTimeMillis())
                progCache.clear()
                version.value++
            } catch (e: Throwable) {
                // EPG is optional
            } finally {
                status.value = ""
                try { android.os.Process.setThreadPriority(tid, oldPrio) } catch (e: Exception) {}
            }
        }
    }

    /** Programmes of a channel around now (cached per channel) */
    fun programmes(ch: Channel): List<Programme> {
        val pid = loadedFor ?: return emptyList()
        progCache[ch.id]?.let { return it }
        val now = System.currentTimeMillis()
        val back = ch.archive.coerceAtMost(7) * 24 * 3600_000L + 3 * 3600_000L
        var l = emptyList<Programme>()
        try {
            val id = ch.epgId.lowercase()
            if (id.isNotEmpty()) l = epgDb.programmes(pid, id, now - back, now + 48 * 3600_000L)
            if (l.isEmpty()) {
                val byName = epgDb.idForName(pid, ch.name.lowercase())
                if (byName != null) l = epgDb.programmes(pid, byName, now - back, now + 48 * 3600_000L)
            }
        } catch (e: Exception) { }
        progCache[ch.id] = l
        return l
    }

    fun clearEpg() {
        val pid = store.active()?.id ?: return
        epgDb.clear(pid); store.setLastEpg(pid, 0); progCache.clear(); version.value++
    }

    fun nowNext(ch: Channel): Pair<Programme?, Programme?> {
        val l = programmes(ch)
        val now = System.currentTimeMillis()
        val i = l.indexOfFirst { it.start <= now && it.stop > now }
        if (i < 0) return null to l.firstOrNull { it.start > now }
        return l[i] to l.getOrNull(i + 1)
    }

    /** URL to watch a past programme (catch-up), or null if the channel has no archive */
    fun archiveUrl(ch: Channel, start: Long, stop: Long): String? {
        if (ch.archive <= 0) return null
        val pl = store.active() ?: return null
        val durMin = ((stop - start) / 60_000L).coerceAtLeast(1)
        if (pl.type == "xtream") {
            val f = java.text.SimpleDateFormat("yyyy-MM-dd:HH-mm", java.util.Locale.US)
            return "${pl.xtreamBase()}/timeshift/${pl.user}/${pl.pass}/$durMin/${f.format(java.util.Date(start))}/${ch.id}.ts"
        }
        val utc = start / 1000; val utcEnd = stop / 1000; val now = System.currentTimeMillis() / 1000
        val src = ch.catchupSrc
        if (src.isBlank()) return ch.url + (if (ch.url.contains("?")) "&" else "?") + "utc=$utc&lutc=$now"
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = start }
        fun two(v: Int) = "%02d".format(v)
        var u = src
            .replace("\${start}", utc.toString()).replace("{utc}", utc.toString()).replace("\${timestamp}", now.toString())
            .replace("{utcend}", utcEnd.toString()).replace("\${end}", utcEnd.toString()).replace("{lutc}", now.toString())
            .replace("{duration}", ((stop - start) / 1000).toString()).replace("\${duration}", ((stop - start) / 1000).toString())
            .replace("{Y}", cal.get(java.util.Calendar.YEAR).toString()).replace("{m}", two(cal.get(java.util.Calendar.MONTH) + 1))
            .replace("{d}", two(cal.get(java.util.Calendar.DAY_OF_MONTH))).replace("{H}", two(cal.get(java.util.Calendar.HOUR_OF_DAY)))
            .replace("{M}", two(cal.get(java.util.Calendar.MINUTE))).replace("{S}", two(cal.get(java.util.Calendar.SECOND)))
        if (!u.startsWith("http")) u = ch.url + u
        return u
    }

    fun favoritesList(): List<Channel> {
        val pid = store.active()?.id ?: return emptyList()
        val ids = store.favorites(pid)
        val m = channels.associateBy { it.id }
        return ids.mapNotNull { m[it] }
    }

    fun recentList(): List<Channel> {
        val pid = store.active()?.id ?: return emptyList()
        val m = channels.associateBy { it.id }
        return store.recents(pid).mapNotNull { m[it] }
    }


    /** Removes everything stored for a deleted playlist (guide, channel and movie lists) */
    fun purge(pid: String) {
        appScope.launch(Dispatchers.IO) {
            try { epgDb.clear(pid) } catch (e: Exception) { }
            listOf("ch2_$pid.json", "ch_$pid.json", "ord_$pid.txt",
                   "vod2_movie_$pid.json", "vod2_series_$pid.json", "vod_movie_$pid.json", "vod_series_$pid.json")
                .forEach { File(appCtx.filesDir, it).delete() }
            epgFile(pid).delete()
        }
    }

    fun resetForSwitch() {
        VodRepo.reset()
        loadedFor = null
        setChannels(emptyList())
        progCache.clear()
        version.value++
    }
}
