package com.kerim.tivi.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.kerim.tivi.R
import com.kerim.tivi.data.Dl
import com.kerim.tivi.data.Downloads
import com.kerim.tivi.data.Repo
import com.kerim.tivi.ui.DownloadsActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.FileOutputStream
import java.io.IOException
import java.util.ArrayDeque
import java.util.Locale

/**
 * Downloads one file after the other (the subscription allows one connection).
 * Notification: title, progress bar with percent, speed below.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null
    private val nm by lazy { getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager }

    /** Thrown to leave the transfer: paused, cancelled or someone is watching */
    private class Stop : Exception()
    private class HttpErr(val code: Int) : IOException("HTTP $code")

    companion object {
        const val CH = "downloads"
        const val ID_RUN = 7001
        const val A_PAUSE = "pause"; const val A_RESUME = "resume"; const val A_CANCEL = "cancel"
        fun idFor(key: String) = 8000 + (key.hashCode() and 0xFFFFF)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(NotificationChannel(CH, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false); description = "Fortschritt der Downloads"
            })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // must go to the foreground right away
        val first = Downloads.next()
        try {
            ServiceCompat.startForeground(this, ID_RUN, build(first, "Wird vorbereitet…", 0, 0, true),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }

        val key = intent?.getStringExtra("key")
        when (intent?.action) {
            A_PAUSE -> key?.let { Downloads.pause(it); showPaused(it) }
            A_RESUME -> key?.let { nm.cancel(idFor(it)); Downloads.resume(it) }
            A_CANCEL -> key?.let { nm.cancel(idFor(it)); Downloads.remove(it) }
        }
        if (worker?.isActive != true) worker = scope.launch { loop() }
        return START_STICKY
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private suspend fun loop() {
        while (scope.isActive) {
            val d = Downloads.next() ?: break
            runOne(d)
        }
        Downloads.speed = 0
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun current(key: String) = Downloads.get(key)
    private fun stillWanted(key: String) = current(key)?.let { it.status == Downloads.QUEUED || it.status == Downloads.RUNNING } == true

    /** One download incl. retries */
    private suspend fun runOne(start: Dl) {
        val key = start.key
        var tries = 0
        while (scope.isActive) {
            if (!stillWanted(key)) return
            if (Downloads.hold) {
                Downloads.speed = 0
                Downloads.update(key) { it.copy(status = Downloads.QUEUED) }
                notifyRun(current(key), if (Downloads.casting) "Pausiert – läuft gerade auf dem TV" else "Pausiert – du schaust gerade etwas", false)
                delay(1500); continue
            }
            try {
                transfer(key)
                return
            } catch (e: Stop) {
                // paused / cancelled / watching: loop decides
            } catch (e: HttpErr) {
                tries++
                val fatal = e.code == 404 || e.code == 401 || e.code == 410
                if (fatal || tries >= 8) { fail(key, if (e.code == 404) "Datei beim Anbieter nicht gefunden" else "Anbieter-Fehler ${e.code}"); return }
                notifyRun(current(key), if (e.code == 403 || e.code == 429 || e.code == 458) "Anbieter lehnt ab (Verbindung belegt?) – neuer Versuch…" else "Anbieter-Fehler ${e.code} – neuer Versuch…", false)
                delay((tries * 5000L).coerceAtMost(30_000L))
            } catch (e: Exception) {
                tries++
                if (tries >= 40) { fail(key, "Verbindung immer wieder unterbrochen"); return }
                Downloads.speed = 0
                notifyRun(current(key), "Verbindung unterbrochen – neuer Versuch…", false)
                delay((tries * 3000L).coerceAtMost(30_000L))
            }
        }
    }

    private fun fail(key: String, msg: String) {
        val d = Downloads.update(key) { it.copy(status = Downloads.FAILED, error = msg) } ?: return
        Downloads.speed = 0
        post(idFor(key), NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Download fehlgeschlagen")
            .setContentText("${d.title} – $msg")
            .setContentIntent(openList())
            .setAutoCancel(true).build())
    }

    private fun transfer(key: String) {
        var d = current(key) ?: throw Stop()
        // target file in Filme/Tivi
        var target = d.uri.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
        if (target == null) {
            target = Downloads.createTarget(d) ?: throw IOException("Datei konnte nicht angelegt werden")
            d = Downloads.update(key) { it.copy(uri = target.toString(), done = 0) } ?: throw Stop()
        }
        val from = d.done
        val req = Request.Builder().url(d.url).header("User-Agent", Repo.UA)
            .apply { if (from > 0) header("Range", "bytes=$from-") }.build()
        Repo.http.newCall(req).execute().use { r ->
            if (r.code == 416 && d.total > 0 && from >= d.total) { finish(key, target); return }
            if (!r.isSuccessful) throw HttpErr(r.code)
            val body = r.body ?: throw IOException("Leere Antwort")
            val resumed = r.code == 206 && from > 0
            val startAt = if (resumed) from else 0L
            val len = body.contentLength()
            val total = if (len > 0) startAt + len else 0L
            d = Downloads.update(key) { it.copy(status = Downloads.RUNNING, total = total, done = startAt, error = "") } ?: throw Stop()

            val pfd = contentResolver.openFileDescriptor(target, if (resumed) "rw" else "rwt") ?: throw IOException("Datei nicht beschreibbar")
            pfd.use { fd ->
                FileOutputStream(fd.fileDescriptor).use { out ->
                    val ch = out.channel
                    if (resumed) ch.position(startAt) else ch.truncate(0)
                    val inp = body.byteStream()
                    val buf = ByteArray(128 * 1024)
                    var done = startAt
                    val samples = ArrayDeque<Pair<Long, Long>>()
                    var lastUi = 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - lastUi >= 1000) {
                            lastUi = now
                            samples.addLast(now to done)
                            while (samples.size > 6) samples.removeFirst()
                            val (t0, b0) = samples.first()
                            Downloads.speed = if (now > t0) (done - b0) * 1000 / (now - t0) else 0
                            val cur = Downloads.update(key, force = false) { it.copy(done = done) }
                            if (cur == null || cur.status != Downloads.RUNNING && cur.status != Downloads.QUEUED || Downloads.hold) {
                                Downloads.update(key) { it.copy(done = done) }
                                throw Stop()
                            }
                            notifyRun(cur, null, true)
                        }
                    }
                    out.flush()
                    try { fd.fileDescriptor.sync() } catch (_: Exception) {}
                    Downloads.update(key) { it.copy(done = done) }
                    if (total > 0 && done < total) throw IOException("Verbindung abgebrochen")
                }
            }
            finish(key, target)
        }
    }

    private fun finish(key: String, target: Uri) {
        Downloads.publish(target)
        val d = Downloads.update(key) { it.copy(status = Downloads.DONE, done = if (it.total > 0) it.total else it.done, total = if (it.total > 0) it.total else it.done) } ?: return
        Downloads.speed = 0
        post(idFor(key), NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Download fertig")
            .setContentText(d.title)
            .setContentIntent(openList())
            .setAutoCancel(true).build())
    }

    // ---------- notifications ----------

    private fun mb(b: Long): String = if (b >= 1_073_741_824L) String.format(Locale.GERMANY, "%.2f GB", b / 1_073_741_824.0)
        else String.format(Locale.GERMANY, "%.1f MB", b / 1_048_576.0)

    private fun speedText(bps: Long): String = if (bps >= 1_048_576L) String.format(Locale.GERMANY, "%.1f MB/s", bps / 1_048_576.0)
        else String.format(Locale.GERMANY, "%d KB/s", bps / 1024)

    private fun left(secs: Long): String = when {
        secs < 60 -> "noch ${secs.coerceAtLeast(1)} Sek."
        secs < 3600 -> "noch ${secs / 60} Min."
        else -> "noch ${secs / 3600} Std. ${(secs % 3600) / 60} Min."
    }

    private fun notifyRun(d: Dl?, msg: String?, running: Boolean) {
        if (d == null) return
        val text = msg ?: run {
            val sp = Downloads.speed
            val parts = ArrayList<String>()
            parts.add(speedText(sp))
            if (d.total > 0) parts.add("${mb(d.done)} von ${mb(d.total)}") else parts.add(mb(d.done))
            if (d.total > 0 && sp > 0) parts.add(left((d.total - d.done) / sp))
            parts.joinToString(" · ")
        }
        val waiting = Downloads.all().count { (it.status == Downloads.QUEUED || it.status == Downloads.RUNNING) && it.key != d.key }
        post(ID_RUN, build(d, text + if (waiting > 0 && msg == null) "" else "", d.done, d.total, !running && d.total <= 0, waiting))
    }

    private fun build(d: Dl?, text: String, done: Long, total: Long, indeterminate: Boolean, waiting: Int = 0): android.app.Notification {
        val title = d?.title ?: "Downloads"
        val pct = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
        val rv = RemoteViews(packageName, R.layout.notif_download).apply {
            setTextViewText(R.id.n_title, title + if (waiting > 0) "  (+$waiting)" else "")
            setProgressBar(R.id.n_bar, 1000, if (total > 0) (done * 1000 / total).toInt() else 0, indeterminate || total <= 0)
            setTextViewText(R.id.n_pct, if (total > 0) "$pct %" else "")
            setTextViewText(R.id.n_speed, text)
        }
        val b = NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(rv)
            .setCustomBigContentView(rv)
            .setContentTitle(title)
            .setContentText(if (total > 0) "$pct % · $text" else text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openList())
        if (d != null) {
            b.addAction(0, "Pause", action(A_PAUSE, d.key))
            b.addAction(0, "Abbrechen", action(A_CANCEL, d.key))
        }
        return b.build()
    }

    /** Paused by the user: keep a notification with "Fortsetzen" */
    private fun showPaused(key: String) {
        val d = Downloads.get(key) ?: return
        val pct = if (d.total > 0) (d.done * 100 / d.total).toInt() else 0
        post(idFor(key), NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(d.title)
            .setContentText("Pausiert" + if (d.total > 0) " · $pct %" else "")
            .setProgress(100, pct, false)
            .setContentIntent(openList())
            .addAction(0, "Fortsetzen", action(A_RESUME, key))
            .addAction(0, "Abbrechen", action(A_CANCEL, key))
            .setSilent(true).build())
    }

    private fun post(id: Int, n: android.app.Notification) {
        try { NotificationManagerCompat.from(this).notify(id, n) } catch (_: SecurityException) {}
    }

    private fun action(a: String, key: String): PendingIntent {
        val i = Intent(this, DownloadService::class.java).setAction(a).putExtra("key", key)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val code = (a + key).hashCode()
        return if (Build.VERSION.SDK_INT >= 26) PendingIntent.getForegroundService(this, code, i, flags)
               else PendingIntent.getService(this, code, i, flags)
    }

    private fun openList(): PendingIntent = PendingIntent.getActivity(this, 1,
        Intent(this, DownloadsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}
