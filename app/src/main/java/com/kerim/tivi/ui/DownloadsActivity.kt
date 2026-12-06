package com.kerim.tivi.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import coil.load
import com.kerim.tivi.data.Dl
import com.kerim.tivi.data.Downloads
import com.kerim.tivi.data.Episode
import com.kerim.tivi.data.VodItem
import com.kerim.tivi.data.VodRepo
import java.util.Locale

/** Settings → Downloads: files in Filme/Tivi – play, share, delete */
class DownloadsActivity : AppCompatActivity() {
    private lateinit var list: LinearLayout
    private val h = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { build(); if (Downloads.all().any { Downloads.state(it)?.running == true }) h.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg) }
        outer.addView(topBar("Downloads").first)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(sidePad(12), dp(4), sidePad(12), dp(24)) }
        outer.addView(ScrollView(this).apply { addView(list) }, lp(MATCH, 0, 1f))
        setContentView(outer)
    }

    override fun onResume() { super.onResume(); h.removeCallbacks(tick); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }

    private fun build() {
        list.removeAllViews()
        val all = Downloads.all()
        if (all.isEmpty()) {
            list.addView(tv("Noch keine Downloads.\n\nAuf der Detailseite eines Films oder einer Serie oben rechts auf ⋮ tippen → „herunterladen“.", 15f, C.mut, lines = 0).apply {
                gravity = Gravity.CENTER; setPadding(dp(24), dp(48), dp(24), 0)
            })
            return
        }
        list.addView(tv("Gespeichert im Ordner Filme/tivi – auch im Dateimanager zu finden.", 13f, C.dim, lines = 0).apply { setPadding(dp(6), dp(4), dp(6), dp(10)) })
        all.forEach { d -> list.addView(row(d), lp(MATCH, WRAP).apply { bottomMargin = dp(6) }) }
    }

    private fun row(d: Dl): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        isClickable = true; isLongClickable = true
        background = ripple(this@DownloadsActivity, C.panel, 10)
        setPadding(dp(10), dp(10), dp(6), dp(10))
        val c = this@DownloadsActivity
        val frame = FrameLayout(c).apply { background = round(c, C.panel2, 6); clipToOutline = true }
        val img = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        if (d.img.isNotBlank()) img.load(d.img)
        frame.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(frame, lp(dp(54), dp(80)).apply { rightMargin = dp(12) })
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(if (d.kind == "episode") d.seriesName else d.title, 16f, C.txt, true, lines = 2))
        if (d.kind == "episode") col.addView(tv("S${d.season} E${d.ep}" + if (d.epTitle.isNotBlank()) " · ${d.epTitle}" else "", 13f, C.mut))
        val st = Downloads.state(d)
        val (line, color) = when {
            st == null -> "Datei nicht mehr vorhanden" to C.bad
            st.complete -> "Fertig · ${gb(st.total)}" to C.ok
            st.failed -> st.error.ifBlank { "Fehlgeschlagen" } to C.bad
            st.paused -> "Pausiert" + (if (st.total > 0) " · ${st.percent} %" else "") to C.warn
            st.status == Downloads.RUNNING && st.total > 0 ->
                "${st.percent} % · ${gb(st.done)} von ${gb(st.total)}" + (if (st.speed > 0) " · ${speed(st.speed)}" else "") to C.mut
            Downloads.hold -> "Wartet – du schaust gerade etwas" to C.warn
            st.status == Downloads.QUEUED && st.done > 0 -> "Wartet · ${st.percent} %" to C.mut
            st.status == Downloads.QUEUED -> "In der Warteschlange" to C.mut
            else -> "Wird gestartet…" to C.mut
        }
        col.addView(tv(line, 13f, color), lp(MATCH, WRAP).apply { topMargin = dp(4) })
        if (st != null && (st.running || st.paused) && st.total > 0) col.addView(progressBar().apply { progress = st.percent * 10 }, lp(MATCH, dp(4)).apply { topMargin = dp(6) })
        addView(col, lp(0, WRAP, 1f))
        addView(iconButton("more") { menu(d) })
        setOnClickListener { if (st?.complete == true) play(d) else menu(d) }
        setOnLongClickListener { menu(d); true }
    }

    private fun speed(b: Long): String = if (b >= 1_048_576L) String.format(Locale.GERMANY, "%.1f MB/s", b / 1_048_576.0)
        else String.format(Locale.GERMANY, "%d KB/s", b / 1024)

    private fun gb(b: Long): String = if (b >= 1_073_741_824L) String.format(Locale.GERMANY, "%.2f GB", b / 1_073_741_824.0)
        else String.format(Locale.GERMANY, "%.0f MB", b / 1_048_576.0)

    private fun menu(d: Dl) {
        val st = Downloads.state(d)
        val labels = ArrayList<String>(); val acts = ArrayList<() -> Unit>()
        if (st?.complete == true) {
            labels.add("Abspielen"); acts.add { play(d) }
            labels.add("Teilen / Öffnen mit…"); acts.add { share(d) }
        }
        if (st?.running == true) { labels.add("Pausieren"); acts.add { Downloads.pause(d.key); build() } }
        if (st?.paused == true) { labels.add("Fortsetzen"); acts.add { Downloads.resume(d.key); h.removeCallbacks(tick); h.post(tick) } }
        if (st?.failed == true) { labels.add("Nochmal versuchen"); acts.add { retry(d) } }
        labels.add(if (st?.running == true) "Download abbrechen" else "Löschen"); acts.add { delete(d) }
        AlertDialog.Builder(this).setTitle(d.title).setItems(labels.toTypedArray()) { _, w -> acts[w]() }.show()
    }

    private fun play(d: Dl) {
        val uri = Downloads.uri(d.key) ?: run { toast("Datei nicht gefunden"); return }
        if (d.kind == "episode") {
            VodRepo.queue = listOf(Episode(d.key, d.season, d.ep, d.epTitle, d.ext, "", d.img, 0))
            VodRepo.queueSeries = VodRepo.series.firstOrNull { it.id == d.seriesId } ?: VodItem(d.seriesId, d.seriesName, d.img, "", "", "", "series")
            val p = VodRepo.progress(d.key)
            startActivity(Intent(this, PlayerActivity::class.java).putExtra("kind", "episode").putExtra("qIndex", 0)
                .putExtra("start", if (p != null && !VodRepo.isWatched(d.key)) p.pos else 0L))
        } else {
            val p = VodRepo.progress(d.key)
            startActivity(Intent(this, PlayerActivity::class.java).putExtra("kind", "movie").putExtra("id", d.key)
                .putExtra("name", d.title).putExtra("img", d.img).putExtra("url", uri.toString())
                .putExtra("start", if (p != null && !VodRepo.isDone(p)) p.pos else 0L))
        }
    }

    private fun share(d: Dl) {
        val uri = Downloads.uri(d.key) ?: run { toast("Datei nicht gefunden"); return }
        val i = Intent(Intent.ACTION_SEND).apply {
            type = Downloads.mime(d); putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try { startActivity(Intent.createChooser(i, "Teilen / Öffnen mit")) } catch (e: Exception) { toast("Keine passende App gefunden") }
    }

    private fun retry(d: Dl) {
        if (d.url.isNotBlank() && d.dmId == 0L && d.uri.isNotBlank()) { Downloads.resume(d.key); h.removeCallbacks(tick); h.post(tick); return }
        val url = if (d.kind == "episode") VodRepo.episodeUrl(Episode(d.key, d.season, d.ep, d.epTitle, d.ext, "", d.img, 0))
                  else VodRepo.movies.firstOrNull { it.id == d.key }?.let { VodRepo.movieUrl(it) }
                      ?: VodRepo.movieUrl(VodItem(d.key, d.title, d.img, "", "", d.ext, "movie"))
        Downloads.remove(d.key)
        Downloads.start(url, d)
        h.removeCallbacks(tick); h.post(tick)
    }

    private fun delete(d: Dl) {
        AlertDialog.Builder(this).setTitle("Löschen?")
            .setMessage("${d.title} wird vom Handy gelöscht.")
            .setPositiveButton("Löschen") { _, _ -> Downloads.remove(d.key); build() }
            .setNegativeButton("Abbrechen", null).show()
    }
}
