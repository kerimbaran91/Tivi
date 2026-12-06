package com.kerim.tivi.ui

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.kerim.tivi.BuildConfig
import com.kerim.tivi.data.Repo
import com.kerim.tivi.data.VodRepo
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg) }
        outer.addView(topBar("Einstellungen").first)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(sidePad(12), dp(4), sidePad(12), dp(24)) }
        outer.addView(ScrollView(this).apply { addView(list) }, lp(MATCH, 0, 1f))
        setContentView(outer)
    }

    override fun onResume() { super.onResume(); build() }

    private fun build() {
        list.removeAllViews()
        val st = Repo.store
        section("Allgemein")
        row("list", "Playlists", Repo.store.active()?.name ?: "Keine Playlist") { startActivity(Intent(this, PlaylistActivity::class.java)) }
        row("down", "Downloads", "Heruntergeladene Filme und Folgen (Ordner Filme/tivi)") { startActivity(Intent(this, DownloadsActivity::class.java)) }
        row("sync", "Sender, Filme und Serien neu laden", "Holt die aktuellen Listen vom Anbieter") { reload() }
        row("history", "Verlauf löschen", "Leert die Verlauf-Liste bei Filmen und Serien") { clearHistory() }
        section("Wiedergabe")
        val bufNames = arrayOf("Klein (schneller Start)", "Normal", "Groß (weniger Ruckeln)")
        row("video", "Puffer", bufNames[st.buffer.coerceIn(0, 2)]) {
            AlertDialog.Builder(this).setTitle("Puffer")
                .setSingleChoiceItems(bufNames, st.buffer.coerceIn(0, 2)) { d, w -> st.buffer = w; d.dismiss(); build() }.show()
        }
        val seeks = intArrayOf(5, 10, 15, 30, 60)
        row("ff", "Spulen pro Tipp", "${st.seekFwd} Sekunden") {
            AlertDialog.Builder(this).setTitle("Spulen pro Tipp")
                .setSingleChoiceItems(seeks.map { "$it Sekunden" }.toTypedArray(), seeks.indexOf(st.seekFwd)) { d, w ->
                    st.seekFwd = seeks[w]; st.seekBack = seeks[w]; d.dismiss(); build()
                }.show()
        }
        section("App")
        row("down", "Nach Updates suchen", "Lädt neue Versionen direkt in die App") { UpdateUi.run(this, true) }
        row("info", "Version", "tivi ${BuildConfig.VERSION_NAME}") {}
    }

    private fun section(t: String) {
        list.addView(tv(t, 14f, C.acc, true).apply { setPadding(dp(8), dp(18), dp(8), dp(8)) })
    }

    private fun row(iconKind: String, title: String, sub: String, onClick: () -> Unit) {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            isClickable = true; background = ripple(this@SettingsActivity, C.panel, 10)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            addView(icon(iconKind, 22, C.mut), lp(dp(22), dp(22)).apply { rightMargin = dp(14) })
            val col = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL }
            col.addView(tv(title, 16f, C.txt, true))
            col.addView(tv(sub, 13f, C.mut, lines = 2), lp(MATCH, WRAP).apply { topMargin = dp(2) })
            addView(col, lp(0, WRAP, 1f))
            setOnClickListener { onClick() }
        }
        list.addView(r, lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
    }

    private fun reload() {
        if (Repo.store.active() == null) return
        toast("Listen werden neu geladen…")
        Repo.appScope.launch {
            Repo.loadAccount(true)
            val e = Repo.loadChannels(true)
            val v = VodRepo.load(true)
            val ctx = applicationContext
            android.widget.Toast.makeText(ctx, e ?: v ?: "Listen aktualisiert", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun clearHistory() {
        AlertDialog.Builder(this).setTitle("Verlauf löschen?")
            .setMessage("Alle Einträge im Verlauf von Filmen und Serien werden entfernt.")
            .setPositiveButton("Löschen") { _, _ ->
                VodRepo.historyList().forEach { VodRepo.removeHistory(it.id) }
                toast("Verlauf gelöscht")
            }
            .setNegativeButton("Abbrechen", null).show()
    }
}
