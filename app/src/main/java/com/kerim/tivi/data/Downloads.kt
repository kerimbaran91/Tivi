package com.kerim.tivi.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject

/** A downloaded (or downloading) movie or episode */
data class Dl(
    val key: String,          // movie id or episode id
    val dmId: Long,           // Android DownloadManager id
    val kind: String,         // "movie" | "episode"
    val title: String,        // what is shown in lists
    val img: String,
    val file: String,         // file name in Filme/Tivi
    val seriesId: String = "", val seriesName: String = "", val season: Int = 0, val ep: Int = 0,
    val epTitle: String = "", val ext: String = "", val t: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().put("k", key).put("d", dmId).put("kind", kind).put("t", title).put("i", img)
        .put("f", file).put("sid", seriesId).put("sn", seriesName).put("s", season).put("e", ep).put("et", epTitle)
        .put("x", ext).put("time", t)

    companion object {
        fun fromJson(o: JSONObject) = Dl(o.optString("k"), o.optLong("d"), o.optString("kind"), o.optString("t"), o.optString("i"),
            o.optString("f"), o.optString("sid"), o.optString("sn"), o.optInt("s"), o.optInt("e"), o.optString("et"),
            o.optString("x"), o.optLong("time"))
    }
}

/** State of one download for the UI */
data class DlState(val status: Int, val done: Long, val total: Long, val reason: Int) {
    val complete get() = status == DownloadManager.STATUS_SUCCESSFUL
    val failed get() = status == DownloadManager.STATUS_FAILED
    val running get() = status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING || status == DownloadManager.STATUS_PAUSED
    val percent get() = if (total > 0) (done * 100 / total).toInt() else 0
}

/**
 * Downloads go to the public folder Filme/Tivi (visible in "Eigene Dateien"),
 * via Android's DownloadManager: notification with progress, continues after
 * the connection drops.
 */
object Downloads {
    private lateinit var app: Context
    private val dm get() = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val prefs get() = app.getSharedPreferences("tivi_dl", Context.MODE_PRIVATE)

    fun init(ctx: Context) { app = ctx.applicationContext }

    fun all(): List<Dl> {
        val arr = try { JSONArray(prefs.getString("list", "[]")) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).map { Dl.fromJson(arr.getJSONObject(it)) }.sortedByDescending { it.t }
    }

    private fun saveAll(l: List<Dl>) {
        val a = JSONArray(); l.forEach { a.put(it.toJson()) }
        prefs.edit().putString("list", a.toString()).apply()
    }

    fun get(key: String): Dl? = all().firstOrNull { it.key == key }

    /** Safe file name: "Name.mp4", "Serie S01E03.mkv" */
    private fun fileName(base: String, ext: String): String {
        val clean = base.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(90).ifBlank { "Tivi" }
        return "$clean.${ext.ifBlank { "mp4" }}"
    }

    /** Starts a download; false if it could not be started */
    fun start(url: String, d: Dl): Boolean {
        if (get(d.key)?.let { state(it)?.let { s -> s.running || s.complete } } == true) return true
        remove(d.key)
        return try {
            val name = fileName(if (d.kind == "episode") d.seriesName + String.format(java.util.Locale.ROOT, " S%02dE%02d", d.season, d.ep) else d.title, d.ext)
            val req = DownloadManager.Request(Uri.parse(url))
                .setTitle(if (d.kind == "episode") "${d.seriesName} · S${d.season} E${d.ep}" else d.title)
                .setDescription("Tivi")
                .addRequestHeader("User-Agent", Repo.UA)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_MOVIES, "Tivi/$name")
            val id = dm.enqueue(req)
            saveAll(all().filter { it.key != d.key } + d.copy(dmId = id, file = name, t = System.currentTimeMillis()))
            true
        } catch (e: Exception) { false }
    }

    /** Removes the download and deletes the file */
    fun remove(key: String) {
        val d = get(key) ?: return
        try { dm.remove(d.dmId) } catch (_: Exception) {}
        saveAll(all().filter { it.key != key })
    }

    fun state(d: Dl): DlState? = try {
        dm.query(DownloadManager.Query().setFilterById(d.dmId)).use { c ->
            if (!c.moveToFirst()) null
            else DlState(
                c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)))
        }
    } catch (e: Exception) { null }

    /** content:// link of a finished download (Tivi may always read its own downloads) */
    fun uri(key: String): Uri? {
        val d = get(key) ?: return null
        val s = state(d) ?: return null
        if (!s.complete) return null
        return try { dm.getUriForDownloadedFile(d.dmId) } catch (e: Exception) { null }
    }

    fun isDownloaded(key: String) = uri(key) != null

    /** Downloaded or running – for the small symbol */
    fun has(key: String): Boolean = get(key)?.let { state(it)?.let { s -> s.complete || s.running } } == true

    fun mime(d: Dl): String = when (d.ext.lowercase()) {
        "mkv" -> "video/x-matroska"; "avi" -> "video/x-msvideo"; "ts" -> "video/mp2t"; "webm" -> "video/webm"
        else -> "video/mp4"
    }

    fun reasonText(reason: Int): String = when (reason) {
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Kein Speicherplatz mehr"
        DownloadManager.ERROR_HTTP_DATA_ERROR, DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "Anbieter hat die Verbindung abgelehnt"
        DownloadManager.ERROR_CANNOT_RESUME -> "Konnte nicht fortgesetzt werden"
        DownloadManager.ERROR_FILE_ERROR -> "Datei konnte nicht gespeichert werden"
        DownloadManager.PAUSED_WAITING_FOR_NETWORK -> "Wartet auf Internet"
        DownloadManager.PAUSED_WAITING_TO_RETRY -> "Neuer Versuch gleich"
        DownloadManager.PAUSED_QUEUED_FOR_WIFI -> "Wartet auf WLAN"
        in 400..599 -> "Anbieter-Fehler $reason"
        else -> "Fehlgeschlagen"
    }
}
