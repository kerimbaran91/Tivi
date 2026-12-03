package com.kerim.tivi.ui

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.kerim.tivi.data.Playlist
import com.kerim.tivi.data.Repo
import kotlinx.coroutines.launch

/** Playlist menu: every playlist with its expiry date */
class PlaylistActivity : AppCompatActivity() {
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg) }
        val (bar, _) = topBar("Playlists")
        bar.addView(iconButton("plus") { startActivity(Intent(this, AddPlaylistActivity::class.java)) })
        outer.addView(bar)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(sidePad(16), dp(4), sidePad(16), dp(24)) }
        outer.addView(ScrollView(this).apply { addView(list) }, lp(MATCH, 0, 1f))
        setContentView(outer)
        lifecycleScope.launch { Repo.version.collect { build() } }
    }

    override fun onResume() {
        super.onResume()
        build()
        lifecycleScope.launch { Repo.store.playlists().forEach { Repo.loadAccountFor(it) }; build() }
    }

    private fun build() {
        list.removeAllViews()
        val all = Repo.store.playlists()
        val activeId = Repo.store.active()?.id
        all.forEach { pl -> list.addView(card(pl, pl.id == activeId), lp(MATCH, WRAP).apply { bottomMargin = dp(10) }) }
        list.addView(bigButton("Playlist hinzufügen", "plus", all.isEmpty()) {
            startActivity(Intent(this, AddPlaylistActivity::class.java))
        }, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        if (all.isNotEmpty()) list.addView(tv("Tippen = Playlist benutzen · Gedrückt halten = bearbeiten oder löschen", 13f, C.dim, lines = 0).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0)
        })
    }

    private fun card(pl: Playlist, active: Boolean): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        isClickable = true; isLongClickable = true
        background = ripple(this@PlaylistActivity, if (active) C.navSel else C.panel, 12)
        setPadding(dp(16), dp(14), dp(12), dp(14))
        val col = LinearLayout(this@PlaylistActivity).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(pl.name, 18f, C.txt, true))
        col.addView(tv(if (pl.type == "xtream") "Xtream Codes" else "M3U-Link", 13f, C.mut), lp(WRAP, WRAP).apply { topMargin = dp(2) })
        val (t, c) = expiryText(pl)
        col.addView(tv(t, 14f, c, true), lp(WRAP, WRAP).apply { topMargin = dp(6) })
        if (pl.type == "xtream") {
            val max = Repo.store.accMax(pl.id)
            if (max > 0) col.addView(tv("Verbindungen: ${Repo.store.accActive(pl.id)} von $max", 13f, C.dim), lp(WRAP, WRAP).apply { topMargin = dp(2) })
        }
        addView(col, lp(0, WRAP, 1f))
        if (active) addView(icon("check", 24, C.acc))
        addView(iconButton("more") { menu(pl) })
        setOnClickListener { activate(pl) }
        setOnLongClickListener { menu(pl); true }
    }

    private fun activate(pl: Playlist) {
        if (Repo.store.active()?.id == pl.id) { finish(); return }
        Repo.store.activeId = pl.id
        Repo.resetForSwitch()
        toast("${pl.name} wird benutzt")
        finish()
    }

    private fun menu(pl: Playlist) {
        AlertDialog.Builder(this).setTitle(pl.name)
            .setItems(arrayOf("Benutzen", "Bearbeiten", "Neu laden", "Löschen")) { _, w ->
                when (w) {
                    0 -> activate(pl)
                    1 -> startActivity(Intent(this, AddPlaylistActivity::class.java).putExtra("id", pl.id))
                    2 -> {
                        Repo.store.setLastLoaded(pl.id, 0)
                        com.kerim.tivi.data.VodRepo.markStale(pl.id)
                        lifecycleScope.launch { Repo.loadAccountFor(pl, true); build() }
                        if (Repo.store.active()?.id == pl.id) Repo.resetForSwitch()
                        toast("Sender, Filme und Serien werden neu geladen")
                    }
                    3 -> AlertDialog.Builder(this).setTitle("Playlist löschen?")
                        .setMessage("${pl.name} wird mit Verlauf und Favoriten entfernt.")
                        .setPositiveButton("Löschen") { _, _ ->
                            val wasActive = Repo.store.active()?.id == pl.id
                            Repo.store.removePlaylist(pl.id)
                            Repo.purge(pl.id)
                            if (wasActive) Repo.resetForSwitch()
                            build()
                        }
                        .setNegativeButton("Abbrechen", null).show()
                }
            }.show()
    }
}
