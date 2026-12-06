package com.kerim.tivi.ui

import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.kerim.tivi.data.Playlist
import com.kerim.tivi.data.Repo
import kotlinx.coroutines.launch

/** Add or edit a playlist (Xtream or M3U link) */
class AddPlaylistActivity : AppCompatActivity() {
    private var type = "xtream"
    private var editing: Playlist? = null
    private lateinit var segX: TextView
    private lateinit var segM: TextView
    private lateinit var boxX: LinearLayout
    private lateinit var boxM: LinearLayout
    private lateinit var name: EditText
    private lateinit var server: EditText
    private lateinit var user: EditText
    private lateinit var pass: EditText
    private lateinit var url: EditText
    private lateinit var err: TextView
    private lateinit var save: LinearLayout
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        editing = intent.getStringExtra("id")?.let { id -> Repo.store.playlists().firstOrNull { it.id == id } }
        val first = intent.getBooleanExtra("first", false)

        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg) }
        outer.addView(topBar(if (editing != null) "Playlist bearbeiten" else "Playlist hinzufügen", back = !first).first)
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(sidePad(16), dp(4), sidePad(16), dp(24)) }

        if (first) form.addView(tv("Willkommen bei Tivi! Trag die Zugangsdaten deines Anbieters ein.", 15f, C.mut, lines = 0),
            lp(MATCH, WRAP).apply { bottomMargin = dp(16) })

        // Xtream / M3U switch
        val seg = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; background = round(this@AddPlaylistActivity, C.panel, 10); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        segX = segment("Xtream Codes") { setType("xtream") }
        segM = segment("M3U-Link") { setType("m3u") }
        seg.addView(segX, lp(0, WRAP, 1f)); seg.addView(segM, lp(0, WRAP, 1f))
        form.addView(seg, lp(MATCH, WRAP).apply { bottomMargin = dp(18) })

        name = field(form, "Name", "z. B. Mein IPTV", InputType.TYPE_CLASS_TEXT)
        boxX = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        server = field(boxX, "Server-Adresse", "http://server.com:8080", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        user = field(boxX, "Benutzername", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        pass = field(boxX, "Passwort", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        form.addView(boxX)
        boxM = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        url = field(boxM, "M3U-Link", "http://…/get.php?username=…", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        form.addView(boxM)

        err = tv("", 14f, C.bad, lines = 0).apply { setPadding(0, dp(4), 0, dp(8)) }
        form.addView(err)
        save = bigButton("Speichern", "check", true) { save() }
        form.addView(save, lp(MATCH, WRAP).apply { topMargin = dp(8) })

        outer.addView(ScrollView(this).apply { addView(form) }, lp(MATCH, 0, 1f))
        setContentView(outer)

        editing?.let { e ->
            name.setText(e.name); server.setText(e.server); user.setText(e.user); pass.setText(e.pass); url.setText(e.url)
            setType(e.type)
        } ?: setType("xtream")
        err.gone(true)
    }

    private fun segment(text: String, onClick: () -> Unit): TextView = tv(text, 15f, C.txt, true).apply {
        gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(10)); isClickable = true
        setOnClickListener { onClick() }
    }

    private fun setType(t: String) {
        type = t
        segX.background = if (t == "xtream") round(this, C.navSel, 8) else ripple(this, Color.TRANSPARENT, 8)
        segM.background = if (t == "m3u") round(this, C.navSel, 8) else ripple(this, Color.TRANSPARENT, 8)
        segX.setTextColor(if (t == "xtream") C.txt else C.mut); segM.setTextColor(if (t == "m3u") C.txt else C.mut)
        boxX.gone(t != "xtream"); boxM.gone(t != "m3u")
    }

    private fun field(parent: LinearLayout, label: String, hint: String, input: Int): EditText {
        parent.addView(tv(label, 13f, C.mut, true), lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
        val e = EditText(this).apply {
            this.hint = hint; inputType = input; isSingleLine = true
            setTextColor(C.txt); setHintTextColor(C.dim); textSize = 16f
            background = round(this@AddPlaylistActivity, C.panel, 10)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        parent.addView(e, lp(MATCH, WRAP).apply { bottomMargin = dp(14) })
        return e
    }

    private fun save() {
        if (busy) return
        err.gone(true)
        val n = name.text.toString().trim()
        val id = editing?.id ?: System.currentTimeMillis().toString()
        val pl = if (type == "xtream") {
            var s = server.text.toString().trim().trimEnd('/')
            val u = user.text.toString().trim(); val p = pass.text.toString().trim()
            if (s.isEmpty() || u.isEmpty() || p.isEmpty()) { showErr("Bitte Server, Benutzername und Passwort ausfüllen."); return }
            if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
            Playlist(id, n.ifBlank { "Xtream" }, "xtream", server = s, user = u, pass = p, epgUrl = editing?.epgUrl ?: "")
        } else {
            val l = url.text.toString().trim()
            if (!l.startsWith("http")) { showErr("Bitte einen gültigen M3U-Link eingeben (beginnt mit http)."); return }
            val m = Playlist(id, n.ifBlank { "M3U Playlist" }, "m3u", url = l)
            m.asXtream()?.copy(url = l) ?: m
        }
        busy = true
        setSaving(true)
        lifecycleScope.launch {
            val e = if (pl.type == "xtream") Repo.checkLogin(pl) else null
            busy = false
            setSaving(false)
            if (e != null) { showErr(e); return@launch }
            val old = editing
            if (old != null) {
                Repo.store.replacePlaylist(pl)
                Repo.store.setLastLoaded(pl.id, 0)
                if (Repo.store.activeId == pl.id || Repo.store.active()?.id == pl.id) Repo.resetForSwitch()
            } else {
                Repo.store.addPlaylist(pl)
                Repo.resetForSwitch()
            }
            Repo.store.clearAccount(pl.id)
            toast("Playlist gespeichert")
            finish()
        }
    }

    private fun setSaving(on: Boolean) {
        save.alpha = if (on) 0.6f else 1f
        ((save.getChildAt(save.childCount - 1)) as? TextView)?.text = if (on) "Wird geprüft…" else "Speichern"
    }

    private fun showErr(s: String) { err.text = s; err.gone(false) }

    override fun onBackPressed() {
        if (intent.getBooleanExtra("first", false) && Repo.store.active() == null) { finishAffinity(); return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }
}
