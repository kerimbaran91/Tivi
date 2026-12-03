package com.kerim.tivi.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import androidx.appcompat.app.AlertDialog
import com.kerim.tivi.cast.Cast
import com.kerim.tivi.data.Dl
import com.kerim.tivi.data.Downloads
import com.kerim.tivi.data.Episode
import com.kerim.tivi.data.Progress
import com.kerim.tivi.data.VodItem
import com.kerim.tivi.data.VodRepo
import com.kerim.tivi.data.fmtTime
import kotlinx.coroutines.launch

/** Detail page for a movie or a series. "Fortsetzen" always comes first. */
class DetailActivity : AppCompatActivity() {
    private lateinit var item: VodItem
    private lateinit var backdrop: ImageView
    private lateinit var poster: ImageView
    private lateinit var titleView: TextView
    private lateinit var meta: TextView
    private lateinit var dlInfo: TextView
    private lateinit var buttons: LinearLayout
    private lateinit var plot: TextView
    private lateinit var people: TextView
    private lateinit var seasonBox: LinearLayout
    private lateinit var seasonRow: LinearLayout
    private lateinit var epList: LinearLayout
    private var episodes: List<Episode> = emptyList()
    private var season = 1
    private var trailer = ""
    private var seriesLoaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val kind = intent.getStringExtra("kind") ?: "movie"
        val id = intent.getStringExtra("id") ?: run { finish(); return }
        item = find(kind, id) ?: VodItem(id, intent.getStringExtra("name") ?: "", intent.getStringExtra("img") ?: "", "", "", "", kind)

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(30)) }

        // Backdrop with back button
        val w = resources.displayMetrics.widthPixels
        val sp = sidePad(16)
        val top = FrameLayout(this).apply { setBackgroundColor(C.cell) }
        backdrop = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        top.addView(backdrop, FrameLayout.LayoutParams(MATCH, MATCH))
        top.addView(android.view.View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(C.bg, Color.TRANSPARENT))
        }, FrameLayout.LayoutParams(MATCH, minOf(w * 9 / 32, (resources.displayMetrics.heightPixels * 0.22f).toInt()), Gravity.BOTTOM))
        val back = iconButton("back") { finish() }.apply { background = round(this@DetailActivity, Color.parseColor("#88000000"), 22) }
        top.addView(back, FrameLayout.LayoutParams(dp(44), dp(44)).apply { setMargins(dp(8), dp(8), 0, 0) })
        // small, hidden menu: download, play on TV
        val more = iconButton("more") { moreMenu() }.apply { background = round(this@DetailActivity, Color.parseColor("#88000000"), 22) }
        top.addView(more, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END).apply { setMargins(0, dp(8), dp(8), 0) })
        col.addView(top, lp(MATCH, minOf(w * 9 / 16, (resources.displayMetrics.heightPixels * 0.45f).toInt())))

        // Poster + title
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(sp, 0, sp, 0) }
        val pFrame = FrameLayout(this).apply { background = round(this@DetailActivity, C.panel, 8); clipToOutline = true }
        poster = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        pFrame.addView(poster, FrameLayout.LayoutParams(MATCH, MATCH))
        head.addView(pFrame, lp(dp(96), dp(144)).apply { topMargin = -dp(48); rightMargin = dp(14) })
        val tcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM }
        titleView = tv(item.name, 21f, C.txt, true, lines = 3)
        meta = tv("", 14f, C.mut, lines = 3)
        dlInfo = tv("", 12f, C.mut)
        tcol.addView(titleView); tcol.addView(meta, lp(MATCH, WRAP).apply { topMargin = dp(4) })
        tcol.addView(dlInfo, lp(MATCH, WRAP).apply { topMargin = dp(3) })
        head.addView(tcol, lp(0, WRAP, 1f))
        col.addView(head)

        buttons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(sp, dp(18), sp, 0) }
        col.addView(buttons)

        plot = tv("", 15f, C.txt, lines = 4).apply {
            setPadding(sp, dp(16), sp, 0); setLineSpacing(0f, 1.15f)
            setOnClickListener { maxLines = if (maxLines == 4) Int.MAX_VALUE else 4 }
        }
        col.addView(plot)
        people = tv("", 13f, C.mut, lines = 0).apply { setPadding(sp, dp(10), sp, 0) }
        col.addView(people)

        // Seasons and episodes (series only)
        seasonBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(18), 0, 0) }
        seasonRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(sp - dp(4), 0, sp - dp(4), 0) }
        seasonBox.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(seasonRow) })
        epList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(sp - dp(8), dp(8), sp - dp(8), 0) }
        seasonBox.addView(epList)
        seasonBox.gone(true)
        col.addView(seasonBox)

        setContentView(ScrollView(this).apply { setBackgroundColor(C.bg); addView(col) })

        showImages(item.img, item.img)
        buildButtons()

        lifecycleScope.launch {
            if (find(kind, id) == null) { VodRepo.load(); find(kind, id)?.let { item = it; titleView.text = it.name } }
            if (kind == "series") loadSeries() else loadMovie()
        }
    }

    private fun find(kind: String, id: String): VodItem? =
        (if (kind == "series") VodRepo.series else VodRepo.movies).firstOrNull { it.id == id }

    private fun showImages(back: String, post: String) {
        if (back.isNotBlank()) backdrop.load(back) { crossfade(true) }
        if (post.isNotBlank()) poster.load(post) { crossfade(true) }
    }

    private suspend fun loadMovie() {
        val d = VodRepo.detail(item) ?: run { meta.text = item.rating.takeIf { it.isNotBlank() && it != "0" }?.let { "★ $it" } ?: ""; return }
        trailer = d.trailer
        if (item.ext.isBlank() && item.url.isBlank() && d.ext.isNotBlank()) item = item.copy(ext = d.ext)
        meta.text = listOf(yearOf(d.year), d.duration.takeIf { it.isNotBlank() }, d.genre.takeIf { it.isNotBlank() },
            d.rating.ifBlank { item.rating }.takeIf { it.isNotBlank() && it != "0" }?.let { "★ $it" })
            .filterNotNull().filter { it.isNotBlank() }.joinToString("  •  ")
        plot.text = d.plot
        people.text = listOf(d.director.takeIf { it.isNotBlank() }?.let { "Regie: $it" }, d.cast.takeIf { it.isNotBlank() }?.let { "Mit: $it" })
            .filterNotNull().joinToString("\n")
        showImages(d.backdrop.ifBlank { d.img }, d.img.ifBlank { item.img })
        buildButtons()
    }

    private suspend fun loadSeries() {
        plot.text = "Folgen werden geladen…"
        val info = VodRepo.seriesInfo(item)
        if (info == null) { plot.text = "Folgen konnten nicht geladen werden. Bitte Internet prüfen."; return }
        episodes = info.episodes
        seriesLoaded = true
        val d = info.detail
        trailer = d.trailer
        val seasons = episodes.map { it.season }.distinct().size
        meta.text = listOf(yearOf(d.year), d.genre, if (seasons == 1) "1 Staffel" else "$seasons Staffeln",
            d.rating.ifBlank { item.rating }.takeIf { it.isNotBlank() && it != "0" }?.let { "★ $it" } ?: "")
            .filter { it.isNotBlank() }.joinToString("  •  ")
        plot.text = d.plot.ifBlank { "" }
        people.text = d.cast.takeIf { it.isNotBlank() }?.let { "Mit: $it" } ?: ""
        showImages(d.backdrop.ifBlank { d.img }, d.img.ifBlank { item.img })
        val (target, _) = resumeTarget()
        season = target?.season ?: episodes.firstOrNull()?.season ?: 1
        seasonBox.gone(episodes.isEmpty())
        buildSeasons(); showSeason(season); buildButtons()
    }

    override fun onResume() {
        super.onResume()
        if (::buttons.isInitialized) {
            buildButtons()
            if (seriesLoaded) { buildSeasons(); showSeason(season) }
        }
    }

    // ---------- Buttons ----------

    private fun buildButtons() {
        buttons.removeAllViews()
        dlInfo.text = if (item.kind == "movie") Downloads.get(item.id)?.let { d ->
            Downloads.state(d)?.let { st -> when { st.complete -> "⤓ Heruntergeladen"; st.running -> "⤓ Download ${st.percent} %"; else -> "" } }
        } ?: "" else ""
        dlInfo.gone(dlInfo.text.isEmpty())
        fun add(v: android.view.View) = buttons.addView(v, lp(MATCH, WRAP).apply { bottomMargin = dp(10) })
        if (item.kind == "series") {
            if (!seriesLoaded) return
            if (episodes.isEmpty()) { add(tv("Keine Folgen vorhanden.", 15f, C.mut)); return }
            val (ep, pos) = resumeTarget()
            val first = episodes[0]
            when {
                ep != null && pos > 0 -> add(bigButton("Fortsetzen · S${ep.season} E${ep.num}", "play", true) { play(ep, pos) })
                ep != null -> add(bigButton("Nächste Folge · S${ep.season} E${ep.num}", "play", true) { play(ep, 0) })
                else -> add(bigButton("Abspielen · S${first.season} E${first.num}", "play", true) { play(first, 0) })
            }
            if (ep != null) add(bigButton("Von Anfang abspielen", "restart", false) { play(first, 0) })
        } else {
            val p = VodRepo.progress(item.id)
            if (p != null && !VodRepo.isDone(p) && p.pos > 0) {
                val left = if (p.dur > 0) " · noch ${fmtTime(p.dur - p.pos)}" else ""
                add(bigButton("Fortsetzen$left", "play", true) { playMovie(p.pos) })
                add(bigButton("Von Anfang abspielen", "restart", false) { playMovie(0) })
            } else add(bigButton(if (VodRepo.isWatched(item.id)) "Nochmal abspielen" else "Abspielen", "play", true) { playMovie(0) })
        }
        if (trailer.isNotBlank()) add(bigButton("Trailer", "trailer", false) {
            val url = if (trailer.startsWith("http")) trailer else "https://www.youtube.com/watch?v=$trailer"
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { toast("Keine App für Trailer gefunden") }
        })
    }

    /** Episode to continue with + start position */
    private fun resumeTarget(): Pair<Episode?, Long> {
        val (epId, done) = VodRepo.seriesPointer(item.id)
        val i = episodes.indexOfFirst { it.id == epId }
        if (i < 0) return null to 0L
        return if (done) (episodes.getOrNull(i + 1) to 0L)
        else episodes[i] to (VodRepo.progress(episodes[i].id)?.pos ?: 0L)
    }

    private fun playMovie(start: Long) {
        if (item.url.isBlank() && com.kerim.tivi.data.Repo.store.active()?.type != "xtream") {
            toast("Dieser Film ist in deiner Playlist nicht mehr vorhanden"); return
        }
        startActivity(Intent(this, PlayerActivity::class.java).putExtra("kind", "movie").putExtra("id", item.id)
            .putExtra("name", item.name).putExtra("img", item.img).putExtra("url", VodRepo.movieUrl(item)).putExtra("start", start))
    }

    private fun play(e: Episode, start: Long) {
        VodRepo.queue = episodes
        VodRepo.queueSeries = item
        startActivity(Intent(this, PlayerActivity::class.java).putExtra("kind", "episode")
            .putExtra("qIndex", episodes.indexOf(e)).putExtra("start", start))
    }

    // ---------- Download / TV (⋮ menu) ----------

    private fun moreMenu() {
        val labels = ArrayList<String>(); val acts = ArrayList<() -> Unit>()
        if (item.kind == "movie") {
            labels.add("Auf TV abspielen"); acts.add { castMovie() }
            val st = Downloads.get(item.id)?.let { Downloads.state(it) }
            when {
                st?.complete == true -> { labels.add("Download löschen"); acts.add { confirmDelete(item.id, item.name) } }
                st?.running == true -> { labels.add("Download abbrechen"); acts.add { Downloads.remove(item.id); buildButtons(); toast("Download abgebrochen") } }
                else -> { labels.add("Film herunterladen"); acts.add { downloadMovie() } }
            }
        } else {
            if (!seriesLoaded || episodes.isEmpty()) { toast("Folgen werden noch geladen…"); return }
            val (ep, pos) = resumeTarget()
            val e = ep ?: episodes[0]
            labels.add("Auf TV abspielen · S${e.season} E${e.num}"); acts.add { castEpisode(e, if (ep != null) pos else 0) }
            val inSeason = episodes.filter { it.season == season }
            val missing = inSeason.filter { !Downloads.has(it.id) }
            if (missing.isNotEmpty()) {
                labels.add("Staffel $season herunterladen (${missing.size} Folgen)")
                acts.add { missing.forEach { downloadEpisode(it, quiet = true) }; toast("${missing.size} Folgen werden heruntergeladen"); showSeason(season) }
            }
        }
        labels.add("Downloads anzeigen"); acts.add { startActivity(Intent(this, DownloadsActivity::class.java)) }
        AlertDialog.Builder(this).setItems(labels.toTypedArray()) { _, w -> acts[w]() }.show()
    }

    private fun episodeMenu(e: Episode) {
        val labels = ArrayList<String>(); val acts = ArrayList<() -> Unit>()
        val p = VodRepo.progress(e.id)
        val start = if (p != null && !VodRepo.isWatched(e.id)) p.pos else 0L
        labels.add("Abspielen"); acts.add { play(e, start) }
        labels.add("Auf TV abspielen"); acts.add { castEpisode(e, start) }
        val st = Downloads.get(e.id)?.let { Downloads.state(it) }
        when {
            st?.complete == true -> { labels.add("Download löschen"); acts.add { confirmDelete(e.id, "Folge ${e.num}") } }
            st?.running == true -> { labels.add("Download abbrechen"); acts.add { Downloads.remove(e.id); showSeason(season) } }
            else -> { labels.add("Folge herunterladen"); acts.add { downloadEpisode(e) } }
        }
        AlertDialog.Builder(this).setTitle("S${e.season} E${e.num} · ${e.title.ifBlank { "Folge ${e.num}" }}")
            .setItems(labels.toTypedArray()) { _, w -> acts[w]() }.show()
    }

    /** Android 13+: allow notifications once, so the progress bar is visible */
    private fun askNotif() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 5)
    }

    private fun downloadMovie() {
        askNotif()
        if (item.url.isBlank() && com.kerim.tivi.data.Repo.store.active()?.type != "xtream") { toast("Film nicht verfügbar"); return }
        val ok = Downloads.start(VodRepo.movieUrl(item), Dl(item.id, 0, "movie", item.name, item.img, "", ext = item.ext.ifBlank { "mp4" }))
        toast(if (ok) "Download gestartet – Fortschritt siehst du in der Benachrichtigung" else "Download konnte nicht gestartet werden", true)
        if (ok && Downloads.hold) toast("Der Download startet, sobald du nichts mehr schaust", true)
        buildButtons()
    }

    private fun downloadEpisode(e: Episode, quiet: Boolean = false) {
        askNotif()
        val ok = Downloads.start(VodRepo.episodeUrl(e), Dl(e.id, 0, "episode", "${item.name} · S${e.season} E${e.num}", e.img.ifBlank { item.img }, "",
            item.id, item.name, e.season, e.num, e.title, e.ext.ifBlank { "mp4" }))
        if (!quiet) toast(if (ok) "Download gestartet – Fortschritt siehst du in der Benachrichtigung" else "Download konnte nicht gestartet werden", true)
        showSeason(season)
    }

    private fun confirmDelete(key: String, name: String) {
        AlertDialog.Builder(this).setTitle("Download löschen?")
            .setMessage("$name wird vom Handy gelöscht.")
            .setPositiveButton("Löschen") { _, _ -> Downloads.remove(key); buildButtons(); if (seriesLoaded) showSeason(season) }
            .setNegativeButton("Abbrechen", null).show()
    }

    private fun castMovie() {
        val p = VodRepo.progress(item.id)
        val start = if (p != null && !VodRepo.isDone(p)) p.pos else 0L
        Cast.play(this, Cast.Media(VodRepo.movieUrl(item), item.name, "", item.img, item.ext, false, start,
            Progress(item.id, "movie", item.name, item.img, 0, 0, 0)))
    }

    private fun castEpisode(e: Episode, start: Long) {
        Cast.play(this, Cast.Media(VodRepo.episodeUrl(e), "${item.name} · S${e.season} E${e.num}", e.title, e.img.ifBlank { item.img }, e.ext, false, start,
            Progress(e.id, "episode", item.name, item.img, 0, 0, 0, item.id, e.season, e.num, e.title)))
    }

    // ---------- Seasons / episodes ----------

    private fun buildSeasons() {
        seasonRow.removeAllViews()
        episodes.map { it.season }.distinct().forEach { s ->
            val on = s == season
            seasonRow.addView(tv("Staffel $s", 15f, if (on) C.focusTxt else C.txt, true).apply {
                isClickable = true
                background = if (on) round(this@DetailActivity, C.focus, 18) else ripple(this@DetailActivity, C.panel, 18)
                setPadding(dp(16), dp(9), dp(16), dp(9))
                setOnClickListener { season = s; buildSeasons(); showSeason(s) }
            }, lp(WRAP, WRAP).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
    }

    private fun showSeason(s: Int) {
        epList.removeAllViews()
        val (target, _) = resumeTarget()
        episodes.filter { it.season == s }.forEach { e -> epList.addView(episodeRow(e, e.id == target?.id)) }
    }

    private fun episodeRow(e: Episode, isTarget: Boolean): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        background = ripple(this@DetailActivity, if (isTarget) C.panel else Color.TRANSPARENT, 10)
        setPadding(dp(8), dp(8), dp(8), dp(8))
        val c = this@DetailActivity
        val frame = FrameLayout(c).apply { background = round(c, C.panel, 6); clipToOutline = true; foreground = ripple(c, Color.TRANSPARENT, 6) }
        val img = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))
        val thumb = e.img.ifBlank { item.img }
        if (thumb.isNotBlank()) img.load(thumb) { crossfade(true) }
        val p = VodRepo.progress(e.id)
        val watched = VodRepo.isWatched(e.id)
        if (p != null && p.dur > 0 && !watched) {
            val bar = progressBar().apply { progress = (p.pos * 1000 / p.dur).toInt() }
            frame.addView(bar, FrameLayout.LayoutParams(MATCH, dp(4), Gravity.BOTTOM))
        }
        addView(frame, lp(dp(128), dp(72)).apply { rightMargin = dp(12) })
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv("${e.num}. ${e.title.ifBlank { "Folge ${e.num}" }}", 15f, if (isTarget) C.acc else C.txt, true, lines = 2))
        var info = when {
            watched -> "✓ Gesehen"
            p != null && p.dur > 0 -> "Noch ${fmtTime(p.dur - p.pos)}"
            e.durSecs > 0 -> "${e.durSecs / 60} Min."
            else -> ""
        }
        Downloads.get(e.id)?.let { d -> Downloads.state(d) }?.let { st ->
            val t = when { st.complete -> "⤓ Offline"; st.running -> "⤓ ${st.percent} %"; else -> "" }
            if (t.isNotEmpty()) info = if (info.isEmpty()) t else "$info  ·  $t"
        }
        if (info.isNotEmpty()) col.addView(tv(info, 13f, if (watched) C.ok else C.mut), lp(WRAP, WRAP).apply { topMargin = dp(3) })
        addView(col, lp(0, WRAP, 1f))
        setOnClickListener {
            val start = if (p != null && !watched) p.pos else 0L
            play(e, start)
        }
        isLongClickable = true
        setOnLongClickListener { episodeMenu(e); true }
        layoutParams = lp(MATCH, WRAP).apply { bottomMargin = dp(4) }
    }
}

// ---------- hidden menu: download / TV ----------

/** "2026-03-12" / "2026" -> "2026" */
fun yearOf(s: String): String = Regex("(19|20)\\d{2}").find(s)?.value ?: ""
