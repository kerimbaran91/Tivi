package com.kerim.tivi.data

import android.content.Context
import org.json.JSONArray
import java.security.SecureRandom

class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("tivi", Context.MODE_PRIVATE)

    fun playlists(): List<Playlist> {
        val arr = JSONArray(p.getString("playlists", "[]"))
        return (0 until arr.length()).map { Playlist.fromJson(arr.getJSONObject(it)) }
    }

    private fun savePlaylists(list: List<Playlist>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        p.edit().putString("playlists", arr.toString()).apply()
    }

    var activeId: String?
        get() = p.getString("active", null)
        set(v) { p.edit().putString("active", v).apply() }

    fun active(): Playlist? {
        val all = playlists()
        return all.firstOrNull { it.id == activeId } ?: all.firstOrNull()
    }

    /** Adds (or replaces a playlist with the same source) and makes it active. */
    fun addPlaylist(pl: Playlist): Playlist {
        val list = playlists().toMutableList()
        val existing = list.indexOfFirst { it.sameSource(pl) }
        val result = if (existing >= 0) pl.copy(id = list[existing].id) else pl
        if (existing >= 0) list[existing] = result else list.add(result)
        savePlaylists(list)
        activeId = result.id
        p.edit().putLong("loaded_${result.id}", 0).apply()
        return result
    }

    fun replacePlaylist(pl: Playlist) {
        savePlaylists(playlists().map { if (it.id == pl.id) pl else it })
    }

    /** Account info from the provider (Xtream user_info) */
    fun setAccount(pid: String, exp: Long, status: String, maxc: Int, active: Int) {
        p.edit().putLong("acc_exp_$pid", exp).putString("acc_st_$pid", status)
            .putInt("acc_max_$pid", maxc).putInt("acc_act_$pid", active)
            .putLong("acc_t_$pid", System.currentTimeMillis()).apply()
    }
    fun clearAccount(pid: String) {
        p.edit().remove("acc_exp_$pid").remove("acc_st_$pid").remove("acc_max_$pid").remove("acc_act_$pid").remove("acc_t_$pid").apply()
    }
    fun accExp(pid: String) = p.getLong("acc_exp_$pid", -1L)   // -1 unknown, 0 unlimited
    fun accStatus(pid: String) = p.getString("acc_st_$pid", "") ?: ""
    fun accMax(pid: String) = p.getInt("acc_max_$pid", 0)
    fun accActive(pid: String) = p.getInt("acc_act_$pid", 0)
    fun accTime(pid: String) = p.getLong("acc_t_$pid", 0)

    fun removePlaylist(id: String) {
        savePlaylists(playlists().filter { it.id != id })
        if (activeId == id) activeId = playlists().firstOrNull()?.id
    }

    fun lastLoaded(id: String) = p.getLong("loaded_$id", 0)
    fun setLastLoaded(id: String, t: Long) = p.edit().putLong("loaded_$id", t).apply()
    fun lastEpg(id: String) = p.getLong("epg_$id", 0)
    fun setLastEpg(id: String, t: Long) = p.edit().putLong("epg_$id", t).apply()

    // Favorites and recents, per playlist
    fun favorites(pid: String): MutableList<String> = readList("fav_$pid")
    fun isFavorite(pid: String, chId: String) = favorites(pid).contains(chId)
    fun toggleFavorite(pid: String, chId: String): Boolean {
        val l = favorites(pid)
        val now = if (l.contains(chId)) { l.remove(chId); false } else { l.add(chId); true }
        writeList("fav_$pid", l)
        return now
    }

    fun recents(pid: String): MutableList<String> = readList("rec_$pid")
    fun addRecent(pid: String, chId: String) {
        val l = recents(pid)
        l.remove(chId); l.add(0, chId)
        writeList("rec_$pid", l.take(30))
    }

    private fun readList(key: String): MutableList<String> {
        val arr = JSONArray(p.getString(key, "[]"))
        return (0 until arr.length()).map { arr.getString(it) }.toMutableList()
    }

    private fun writeList(key: String, l: List<String>) {
        val arr = JSONArray(); l.forEach { arr.put(it) }
        p.edit().putString(key, arr.toString()).apply()
    }

    // Device identity for the remote upload
    val deviceHex: String
        get() {
            var v = p.getString("dev_id", null)
            if (v == null) {
                val b = ByteArray(6); SecureRandom().nextBytes(b)
                v = b.joinToString("") { "%02x".format(it) }
                p.edit().putString("dev_id", v).apply()
            }
            return v
        }

    val deviceKey: String
        get() {
            var v = p.getString("dev_key", null)
            if (v == null) {
                v = "%06d".format(SecureRandom().nextInt(1_000_000))
                p.edit().putString("dev_key", v).apply()
            }
            return v
        }

    val deviceIdPretty: String get() = deviceHex.uppercase().chunked(2).joinToString(":")

    var ntfySince: String?
        get() = p.getString("ntfy_since", null)
        set(v) { p.edit().putString("ntfy_since", v).apply() }

    var lastUpdateCheck: Long
        get() = p.getLong("upd_check", 0)
        set(v) { p.edit().putLong("upd_check", v).apply() }

    // Parental lock
    var pin: String?
        get() = p.getString("pin", null)
        set(v) { p.edit().putString("pin", v).apply() }

    // ---------- Group management (per playlist and kind: tv / movie / series) ----------
    fun grpSort(pid: String, k: String) = p.getString("gs_${pid}_$k", "default") ?: "default"
    fun setGrpSort(pid: String, k: String, v: String) { p.edit().putString("gs_${pid}_$k", v).apply(); grpVer++ }
    fun grpHidden(pid: String, k: String): Set<String> = p.getStringSet("gh_${pid}_$k", emptySet())!!.toSet()
    fun setGrpHidden(pid: String, k: String, v: Set<String>) { p.edit().putStringSet("gh_${pid}_$k", v).apply(); grpVer++ }
    fun grpOrder(pid: String, k: String): List<String> =
        (p.getString("go_${pid}_$k", "") ?: "").split('\u0001').filter { it.isNotEmpty() }
    fun setGrpOrder(pid: String, k: String, v: List<String>) { p.edit().putString("go_${pid}_$k", v.joinToString("\u0001")).apply(); grpVer++ }
    fun grpKnown(pid: String, k: String): Set<String>? = p.getStringSet("gk_${pid}_$k", null)?.toSet()
    fun setGrpKnown(pid: String, k: String, v: Set<String>) { p.edit().putStringSet("gk_${pid}_$k", v).apply() }
    fun grpShowNew(pid: String, k: String) = p.getBoolean("gn_${pid}_$k", true)
    fun setGrpShowNew(pid: String, k: String, v: Boolean) { p.edit().putBoolean("gn_${pid}_$k", v).apply() }
    @Volatile var grpVer = 0

    var lockedGroups: Set<String>
        get() = p.getStringSet("locked", emptySet())!!.toSet()
        set(v) { p.edit().putStringSet("locked", v).apply() }

    // ---------- Settings ----------
    private fun b(k: String, d: Boolean) = p.getBoolean(k, d)
    private fun i(k: String, d: Int) = p.getInt(k, d)
    private fun setB(k: String, v: Boolean) = p.edit().putBoolean(k, v).apply()
    private fun setI(k: String, v: Int) = p.edit().putInt(k, v).apply()

    var startOnBoot: Boolean get() = b("s_boot", false); set(v) = setB("s_boot", v)
    var doubleBack: Boolean get() = b("s_dback", false); set(v) = setB("s_dback", v)
    var userAgent: String
        get() = p.getString("s_ua", null)?.ifBlank { null } ?: DEFAULT_UA
        set(v) { p.edit().putString("s_ua", v).apply() }
    var epgKeepDays: Int get() = i("s_epg_keep", 1); set(v) = setI("s_epg_keep", v)
    var epgIntervalH: Int get() = i("s_epg_int", 24); set(v) = setI("s_epg_int", v)
    var epgOnStart: Boolean get() = b("s_epg_start", false); set(v) = setB("s_epg_start", v)
    var fontScale: Int get() = i("s_font", 1); set(v) = setI("s_font", v)          // 0 small, 1 normal, 2 large
    var uiAlpha: Int get() = i("s_alpha", 10); set(v) = setI("s_alpha", v)         // transparency in %
    var infoTimeout: Int get() = i("s_info_to", 5); set(v) = setI("s_info_to", v)  // seconds
    var buffer: Int get() = i("s_buf", 1); set(v) = setI("s_buf", v)               // 0 small, 1 normal, 2 large
    var decoderFallback: Boolean get() = b("s_dec_fb", true); set(v) = setB("s_dec_fb", v)
    var afr: Boolean get() = b("s_afr", false); set(v) = setB("s_afr", v)
    var externalPlayer: Boolean get() = b("s_ext", false); set(v) = setB("s_ext", v)
    var seekBack: Int get() = i("s_seek_b", 10); set(v) = setI("s_seek_b", v)
    var seekFwd: Int get() = i("s_seek_f", 10); set(v) = setI("s_seek_f", v)
    var preferSurround: Boolean get() = b("s_surround", false); set(v) = setB("s_surround", v)
    var liveHls: Boolean get() = b("s_live_hls", false); set(v) = setB("s_live_hls", v)
    var pinForSettings: Boolean get() = b("s_pin_set", false); set(v) = setB("s_pin_set", v)

    /** Remote key -> action in the full-screen player */
    fun keyAction(key: String): String = p.getString("k_$key", null) ?: DEFAULT_KEYS[key] ?: "none"
    fun setKeyAction(key: String, action: String) = p.edit().putString("k_$key", action).apply()
    fun resetKeys() { val e = p.edit(); DEFAULT_KEYS.keys.forEach { e.remove("k_$it") }; e.apply() }

    /** TV guide: false = preview on top, true = details open inside the focused row */
    var guideExpand: Boolean
        get() = p.getBoolean("guide_expand", false)
        set(v) { p.edit().putBoolean("guide_expand", v).apply() }

    /** Last search terms, newest first */
    var searchHistory: List<String>
        get() = (p.getString("search_hist", "") ?: "").split('\u0001').filter { it.isNotBlank() }
        set(v) { p.edit().putString("search_hist", v.take(12).joinToString("\u0001")).apply() }

    var startWithLast: Boolean
        get() = p.getBoolean("start_last", true)
        set(v) { p.edit().putBoolean("start_last", v).apply() }

    var aspectMode: Int
        get() = p.getInt("aspect", 0)
        set(v) { p.edit().putInt("aspect", v).apply() }

    companion object {
        const val DEFAULT_UA = "VLC/3.0.20 LibVLC/3.0.20"
        val DEFAULT_KEYS = linkedMapOf(
            "ok" to "list", "ok_long" to "bar", "left" to "list", "left_long" to "none",
            "right" to "last", "right_long" to "info", "up" to "next", "up_long" to "history",
            "down" to "prev", "down_long" to "search", "menu" to "menu", "ch_up" to "next", "ch_down" to "prev",
            "info" to "info", "guide" to "guide", "record" to "record"
        )
    }
}
