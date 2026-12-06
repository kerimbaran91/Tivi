package com.kerim.tivi.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.kerim.tivi.data.Repo
import com.kerim.tivi.data.VodRepo
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Start screen: Live-TV, Filme, Serien – expiry date bottom left */
class HomeActivity : AppCompatActivity() {
    private lateinit var plName: TextView
    private lateinit var expiry: TextView
    private lateinit var status: TextView
    private lateinit var subLive: TextView
    private lateinit var subMovies: TextView
    private lateinit var subSeries: TextView
    private var loadJob: Job? = null
    private var loadedFor: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.bg)
            setPadding(dp(if (isTablet) 28 else 16), dp(8), dp(if (isTablet) 28 else 16), dp(14))
        }

        // Header: app name + playlist, settings on the right
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true; background = ripple(this@HomeActivity, Color.TRANSPARENT, 8)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            setOnClickListener { startActivity(Intent(this@HomeActivity, PlaylistActivity::class.java)) }
        }
        // logo lettering: "ti" white, "vi" blue (like the app icon)
        titles.addView(tv("", 30f, C.txt, true).apply {
            text = android.text.SpannableString("tivi").apply {
                setSpan(android.text.style.ForegroundColorSpan(C.acc), 2, 4, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        })
        plName = tv("", 14f, C.mut)
        titles.addView(plName)
        head.addView(titles, lp(0, WRAP, 1f))
        head.addView(iconButton("search") { if (Repo.store.active() == null) startActivity(Intent(this, AddPlaylistActivity::class.java)) else startActivity(Intent(this, SearchActivity::class.java)) })
        head.addView(iconButton("settings") { startActivity(Intent(this, SettingsActivity::class.java)) })
        root.addView(head, lp(MATCH, WRAP).apply { bottomMargin = dp(14) })

        subLive = tv("", 14f, C.mut); subMovies = tv("", 14f, C.mut); subSeries = tv("", 14f, C.mut)
        val side = isTablet && isLandscape
        val tiles = LinearLayout(this).apply { orientation = if (side) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        fun tlp(first: Boolean) = if (side) lp(0, MATCH, 1f).apply { if (!first) leftMargin = dp(14) }
                                  else lp(MATCH, 0, 1f).apply { if (!first) topMargin = dp(12) }
        tiles.addView(tile("Live-TV", "tv", subLive) { open(LiveActivity::class.java, null) }, tlp(true))
        tiles.addView(tile("Filme", "movie", subMovies) { open(VodActivity::class.java, "movie") }, tlp(false))
        tiles.addView(tile("Serien", "series", subSeries) { open(VodActivity::class.java, "series") }, tlp(false))
        root.addView(tiles, lp(MATCH, 0, 1f))

        status = tv("", 13f, C.dim).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) }
        root.addView(status, lp(MATCH, WRAP))

        // Bottom: expiry date on the left
        val foot = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        expiry = tv("", 14f, C.mut, true)
        foot.addView(expiry, lp(0, WRAP, 1f))
        root.addView(foot, lp(MATCH, WRAP).apply { topMargin = dp(10) })

        setContentView(root)

        lifecycleScope.launch { Repo.status.collect { status.text = it } }
        lifecycleScope.launch { Repo.version.collect { refresh() } }
    }

    private fun tile(title: String, iconKind: String, sub: TextView, onClick: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            isClickable = true; isFocusable = true
            background = ripple(this@HomeActivity, C.panel, 14)
            setPadding(dp(24), dp(16), dp(20), dp(16))
            addView(icon(iconKind, 52), LinearLayout.LayoutParams(dp(52), dp(52)).apply { rightMargin = dp(20) })
            val col = LinearLayout(this@HomeActivity).apply { orientation = LinearLayout.VERTICAL }
            col.addView(tv(title, 24f, C.txt, true))
            col.addView(sub, lp(WRAP, WRAP).apply { topMargin = dp(2) })
            addView(col, lp(0, WRAP, 1f))
            addView(icon("chevron", 22, C.mut))
            setOnClickListener { onClick() }
        }

    private fun open(cls: Class<*>, kind: String?) {
        if (Repo.store.active() == null) { startActivity(Intent(this, AddPlaylistActivity::class.java)); return }
        startActivity(Intent(this, cls).apply { if (kind != null) putExtra("kind", kind) })
    }

    override fun onResume() {
        super.onResume()
        val pl = Repo.store.active()
        if (pl == null) {
            startActivity(Intent(this, AddPlaylistActivity::class.java).putExtra("first", true))
            refresh(); return
        }
        if (loadedFor != pl.id || loadJob?.isActive != true) startLoading()
        // expiry date missing (e.g. no internet at start) -> try again
        if (pl.type == "xtream" && Repo.store.accExp(pl.id) < 0 && loadJob?.isActive != true)
            lifecycleScope.launch { Repo.loadAccount(true); refresh() }
        refresh()
        UpdateUi.run(this, false)
        if (!com.kerim.tivi.data.Downloads.hold) com.kerim.tivi.data.Downloads.kick()   // unfinished downloads continue
    }

    private fun startLoading() {
        val pl = Repo.store.active() ?: return
        if (loadedFor == pl.id && loadJob?.isCompleted == true &&
            System.currentTimeMillis() - Repo.store.lastLoaded(pl.id) < 12 * 3600_000L) return
        loadedFor = pl.id
        loadJob?.cancel()
        loadJob = Repo.appScope.launch {
            Repo.loadAccount()
            val err = Repo.loadChannels()
            if (err != null && Repo.channels.isEmpty()) toast(err, true)
            VodRepo.load()
            refresh()
            Repo.loadEpg()
        }
    }

    private fun refresh() {
        if (isFinishing || isDestroyed) return
        val pl = Repo.store.active()
        plName.text = pl?.name ?: "Keine Playlist – tippen zum Hinzufügen"
        val (t, c) = expiryText(pl)
        expiry.text = t; expiry.setTextColor(c)
        expiry.visibility = if (t.isEmpty()) View.INVISIBLE else View.VISIBLE
        val loaded = Repo.loadedFor == pl?.id && pl != null
        subLive.text = if (loaded && Repo.channels.isNotEmpty()) "${fmtN(Repo.channels.size)} Sender" else "Sender"
        val nm = VodRepo.movies.count { VodRepo.isNew(it) }
        val ns = VodRepo.series.count { VodRepo.isNew(it) }
        subMovies.text = if (VodRepo.movies.isNotEmpty()) "${fmtN(VodRepo.movies.size)} Filme" + (if (nm > 0) " · ${fmtN(nm)} neu" else "") else "Filme"
        subSeries.text = if (VodRepo.series.isNotEmpty()) "${fmtN(VodRepo.series.size)} Serien" + (if (ns > 0) " · ${fmtN(ns)} neu" else "") else "Serien"
    }
}
