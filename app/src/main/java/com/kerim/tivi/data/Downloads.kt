package com.kerim.tivi.data

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A downloaded (or downloading) movie or episode */
data class Dl(
    val key: String,          // movie id or episode id
    val dmId: Long,           // only for downloads from Tivi 1.4 (Android DownloadManager)
    val kind: String,         // "movie" | "episode"
    val title: String,        // what is shown in lists / notification
    val img: String,
    val file: String,         // file name in Filme/Tivi
    val seriesId: String = "", val seriesName: String = "", val season: Int = 0, val ep: Int = 0,
    val epTitle: String = "", val ext: String = "", val t: Long = System.currentTimeMillis(),
    val url: String = "",     // source
    val uri: String = "",     // where the file is (content:// or file://)
    val status: Int = Downloads.QUEUED,
    val done: Long = 0, val total: Long = 0,
    val error: String = ""
) {
    fun toJson(): JSONObject = JSONObject().put("k", key).put("d", dmId).put("kind", kind).put("t", title).put("i", img)
        .put("f", file).put("sid", seriesId).put("sn", seriesName).put("s", season).put("e", ep).put("et", epTitle)
        .put("x", ext).put("time", t).put("url", url).put("uri", uri).put("st", status).put("dn", done).put("tt", total)
        .put("err", error)

    companion object {
        fun fromJson(o: JSONObject) = Dl(o.optString("k"), o.optLong("d"), o.optString("kind"), o.optString("t"), o.optString("i"),
            o.optString("f"), o.optString("sid"), o.optString("sn"), o.optInt("s"), o.optInt("e"), o.optString("et"),
            o.optString("x"), o.optLong("time"), o.optString("url"), o.optString("uri"),
            if (o.has("st")) o.optInt("st") else Downloads.LEGACY, o.optLong("dn"), o.optLong("tt"), o.optString("err"))
    }
}

/** State of one download for the UI */
data class DlState(val status: Int, val done: Long, val total: Long, val error: String, val speed: Long) {
    val complete get() = status == Downloads.DONE
    val failed get() = status == Downloads.FAILED
    val paused get() = status == Downloads.PAUSED
    val running get() = status == Downloads.QUEUED || status == Downloads.RUNNING
    val percent get() = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
}

/**
 * Tivi's own downloader (DownloadService): one download after the other,
 * files in the public folder Filme/Tivi, pauses itself while something is
 * watched (the subscription allows only one connection).
 */
object Downloads {
    const val QUEUED = 0; const val RUNNING = 1; const val PAUSED = 2; const val DONE = 3; const val FAILED = 4
    const val LEGACY = 9   // started with Tivi 1.4 (DownloadManager)

    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("tivi_dl", Context.MODE_PRIVATE)
    private val lock = Any()
    private var items: MutableList<Dl>? = null
    private var lastSave = 0L

    /** Live speed of the running download (bytes/s) */
    @Volatile var speed = 0L
    /** Something is being watched in Tivi (phone) – the one connection is needed there */
    @Volatile var watching = false
        set(v) { val was = field; field = v; if (was && !v) kickLater() }
    /** Something plays on the TV via Chromecast */
    @Volatile var casting = false
        set(v) { val was = field; field = v; if (was && !v) kickLater() }

    /** give the provider a moment to free the connection (and don't start if the next video starts right away) */
    private fun kickLater() {
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (!hold) kick() }, 3000)
    }
    val hold get() = watching || casting

    fun init(ctx: Context) { app = ctx.applicationContext; migrate() }

    private fun list(): MutableList<Dl> = synchronized(lock) {
        items ?: run {
            val arr = try { JSONArray(prefs.getString("list", "[]")) } catch (e: Exception) { JSONArray() }
            (0 until arr.length()).map { Dl.fromJson(arr.getJSONObject(it)) }.toMutableList().also { items = it }
        }
    }

    private fun persist(force: Boolean = true) = synchronized(lock) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSave < 4000) return@synchronized
        lastSave = now
        val a = JSONArray(); list().forEach { a.put(it.toJson()) }
        prefs.edit().putString("list", a.toString()).apply()
    }

    fun all(): List<Dl> = synchronized(lock) { list().sortedByDescending { it.t } }
    fun get(key: String): Dl? = synchronized(lock) { list().firstOrNull { it.key == key } }

    fun update(key: String, force: Boolean = true, f: (Dl) -> Dl): Dl? = synchronized(lock) {
        val l = list(); val i = l.indexOfFirst { it.key == key }
        if (i < 0) return@synchronized null
        l[i] = f(l[i]); persist(force); l[i]
    }

    /** Next download in line (oldest first) */
    fun next(): Dl? = synchronized(lock) {
        list().filter { it.status == QUEUED || it.status == RUNNING }.minByOrNull { it.t }
    }

    /** Safe file name: "Name.mp4", "Serie S01E03.mkv" */
    fun fileName(d: Dl): String {
        val base = if (d.kind == "episode") d.seriesName + String.format(java.util.Locale.ROOT, " S%02dE%02d", d.season, d.ep) else d.title
        val clean = base.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(90).ifBlank { "tivi" }
        return "$clean.${d.ext.ifBlank { "mp4" }}"
    }

    /** Puts a download in line; false if it could not be started */
    fun start(url: String, d: Dl): Boolean {
        val old = get(d.key)
        if (old != null && old.status != FAILED && old.status != LEGACY) {
            if (old.status == PAUSED) resume(d.key)
            return true
        }
        if (old != null) remove(d.key)
        synchronized(lock) {
            list().add(d.copy(dmId = 0, url = url, file = fileName(d), status = QUEUED, done = 0, total = 0, uri = "",
                error = "", t = System.currentTimeMillis()))
            persist()
        }
        kick()
        return true
    }

    fun pause(key: String) { update(key) { if (it.status == QUEUED || it.status == RUNNING) it.copy(status = PAUSED) else it } }

    fun resume(key: String) {
        update(key) { if (it.status == PAUSED || it.status == FAILED) it.copy(status = QUEUED, error = "") else it }
        kick()
    }

    /** Removes the download and deletes the file */
    fun remove(key: String) {
        val d = synchronized(lock) {
            val l = list(); val d = l.firstOrNull { it.key == key } ?: return
            l.remove(d); persist(); d
        }
        deleteFile(d)
    }

    private fun deleteFile(d: Dl) {
        try {
            if (d.dmId > 0) (app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(d.dmId)
            else if (d.uri.startsWith("content://")) app.contentResolver.delete(Uri.parse(d.uri), null, null)
            else if (d.uri.startsWith("file://")) Uri.parse(d.uri).path?.let { File(it).delete() }
        } catch (_: Exception) {}
    }

    /** Starts (or wakes) the download service */
    fun kick() {
        if (!::app.isInitialized || next() == null) return
        try { ContextCompat.startForegroundService(app, Intent(app, com.kerim.tivi.download.DownloadService::class.java)) } catch (_: Exception) {}
    }

    /** Creates the (still hidden) file in Filme/Tivi */
    fun createTarget(d: Dl): Uri? = try {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, d.file)
                put(MediaStore.Video.Media.MIME_TYPE, mime(d))
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/tivi")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            app.contentResolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v)
        } else {
            val dir = File(app.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "tivi").apply { mkdirs() }
            Uri.fromFile(File(dir, d.file))
        }
    } catch (e: Exception) { null }

    /** Makes the finished file visible to other apps */
    fun publish(uri: Uri) {
        if (Build.VERSION.SDK_INT >= 29 && uri.scheme == "content") try {
            app.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        } catch (_: Exception) {}
    }

    fun state(d: Dl): DlState? {
        if (d.status == LEGACY) return legacyState(d)
        return DlState(d.status, d.done, d.total, d.error, if (d.status == RUNNING) speed else 0)
    }

    /** link of a finished download */
    fun uri(key: String): Uri? {
        val d = get(key) ?: return null
        if (d.status != DONE || d.uri.isBlank()) return null
        return Uri.parse(d.uri)
    }

    fun isDownloaded(key: String) = uri(key) != null

    /** Downloaded, waiting or loading – for the small symbol */
    fun has(key: String): Boolean = get(key)?.let { it.status != FAILED && it.status != LEGACY } == true

    fun mime(d: Dl): String = when (d.ext.lowercase()) {
        "mkv" -> "video/x-matroska"; "avi" -> "video/x-msvideo"; "ts" -> "video/mp2t"; "webm" -> "video/webm"
        else -> "video/mp4"
    }

    // ---------- downloads started with Tivi 1.4 (DownloadManager) ----------

    private fun migrate() {
        val dm = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        synchronized(lock) {
            val l = list()
            var changed = false
            for (i in l.indices) {
                val d = l[i]
                if (d.status != LEGACY) continue
                val st = legacyState(d)
                l[i] = if (st?.complete == true) {
                    val u = try { dm.getUriForDownloadedFile(d.dmId)?.toString() } catch (e: Exception) { null }
                    if (u != null) d.copy(status = DONE, uri = u, done = st.total, total = st.total) else d.copy(status = FAILED, error = "Datei nicht gefunden")
                } else {
                    try { dm.remove(d.dmId) } catch (_: Exception) {}
                    d.copy(dmId = 0, status = FAILED, error = "Bitte neu starten")
                }
                changed = true
            }
            if (changed) persist()
        }
    }

    private fun legacyState(d: Dl): DlState? = try {
        val dm = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        dm.query(DownloadManager.Query().setFilterById(d.dmId)).use { c ->
            if (!c.moveToFirst()) null
            else {
                val s = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                DlState(if (s == DownloadManager.STATUS_SUCCESSFUL) DONE else if (s == DownloadManager.STATUS_FAILED) FAILED else RUNNING,
                    c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                    c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)), "", 0)
            }
        }
    } catch (e: Exception) { null }
}
