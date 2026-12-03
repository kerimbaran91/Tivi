package com.kerim.tivi.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import com.kerim.tivi.data.Channel
import com.kerim.tivi.data.Repo
import com.kerim.tivi.data.VodItem
import com.kerim.tivi.data.VodRepo
import kotlinx.coroutines.launch

/** One search for everything: Sender, Filme, Serien */
class SearchActivity : AppCompatActivity() {
    private lateinit var input: EditText
    private lateinit var results: LinearLayout
    private val h = Handler(Looper.getMainLooper())
    private var query = ""
    private val run = Runnable { build() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg) }
        val (bar, title) = topBar("Suche")
        title.gone(true)
        input = EditText(this).apply {
            hint = "Sender, Filme, Serien suchen"; isSingleLine = true; textSize = 16f
            setTextColor(C.txt); setHintTextColor(C.dim)
            background = round(this@SearchActivity, C.panel, 8); setPadding(dp(12), dp(9), dp(12), dp(9))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString()?.trim() ?: ""
                    h.removeCallbacks(run); h.postDelayed(run, 250)
                }
            })
        }
        bar.addView(input, 1, lp(0, WRAP, 1f).apply { leftMargin = dp(6); rightMargin = dp(4) })
        root.addView(bar)
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(24)) }
        root.addView(ScrollView(this).apply { addView(results) }, lp(MATCH, 0, 1f))
        setContentView(root)

        input.requestFocus()
        input.post { (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, 0) }
        build()
        // make sure the lists are there
        lifecycleScope.launch { Repo.loadChannels(); build(); VodRepo.load(); build() }
    }

    override fun onDestroy() { h.removeCallbacksAndMessages(null); super.onDestroy() }

    private fun build() {
        if (isFinishing) return
        results.removeAllViews()
        if (query.length < 2) {
            results.addView(hint(if (Repo.channels.isEmpty() && VodRepo.movies.isEmpty()) "Listen werden geladen…" else "Mindestens 2 Buchstaben eingeben"))
            return
        }
        val ch = Repo.visibleChannels().filter { it.name.contains(query, true) }
        val mv = VodRepo.movies.filter { it.name.contains(query, true) }
        val se = VodRepo.series.filter { it.name.contains(query, true) }
        if (ch.isEmpty() && mv.isEmpty() && se.isEmpty()) { results.addView(hint("Nichts gefunden")); return }

        if (ch.isNotEmpty()) {
            section("Sender", ch.size) { startActivity(Intent(this, LiveActivity::class.java).putExtra("query", query)) }
            ch.take(8).forEach { results.addView(channelRow(it)) }
        }
        if (mv.isNotEmpty()) {
            section("Filme", mv.size) { startActivity(Intent(this, VodActivity::class.java).putExtra("kind", "movie").putExtra("query", query)) }
            results.addView(posterRow(mv.take(30)))
        }
        if (se.isNotEmpty()) {
            section("Serien", se.size) { startActivity(Intent(this, VodActivity::class.java).putExtra("kind", "series").putExtra("query", query)) }
            results.addView(posterRow(se.take(30)))
        }
    }

    private fun hint(t: String): TextView = tv(t, 15f, C.mut, lines = 0).apply { gravity = Gravity.CENTER; setPadding(dp(30), dp(40), dp(30), 0) }

    private fun section(t: String, n: Int, all: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(18), dp(8), dp(6))
        }
        row.addView(tv("$t (${fmtN(n)})", 18f, C.txt, true), lp(0, WRAP, 1f))
        row.addView(tv("Alle anzeigen", 14f, C.acc, true).apply {
            isClickable = true; background = ripple(this@SearchActivity, Color.TRANSPARENT, 8)
            setPadding(dp(10), dp(8), dp(10), dp(8)); setOnClickListener { all() }
        })
        results.addView(row)
    }

    private fun channelRow(ch: Channel): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        isClickable = true; background = ripple(this@SearchActivity, Color.TRANSPARENT, 10)
        setPadding(dp(16), dp(8), dp(16), dp(8))
        val box = FrameLayout(this@SearchActivity).apply { background = round(this@SearchActivity, C.panel, 8) }
        val logo = ImageView(this@SearchActivity).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(dp(4), dp(4), dp(4), dp(4)) }
        if (ch.logo.isNotBlank()) logo.load(ch.logo) else logo.setImageDrawable(LineIcon("tv", C.dim))
        box.addView(logo, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(box, lp(dp(56), dp(38)).apply { rightMargin = dp(12) })
        addView(tv(ch.name, 16f, C.txt, true), lp(0, WRAP, 1f))
        setOnClickListener { startActivity(Intent(this@SearchActivity, LiveActivity::class.java).putExtra("play", ch.id)) }
    }

    private fun posterRow(items: List<VodItem>): HorizontalScrollView {
        val w = ((resources.displayMetrics.widthPixels - dp(20)) / (posterCols + 0.3f)).toInt()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(10), 0, dp(10), 0) }
        items.forEach { v ->
            val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(4), dp(4), dp(4)) }
            val frame = FrameLayout(this).apply {
                background = round(this@SearchActivity, C.panel, 8); clipToOutline = true
                foreground = ripple(this@SearchActivity, Color.TRANSPARENT, 8); isClickable = true
                setOnClickListener {
                    startActivity(Intent(this@SearchActivity, DetailActivity::class.java).putExtra("kind", v.kind)
                        .putExtra("id", v.id).putExtra("name", v.name).putExtra("img", v.img))
                }
            }
            val img = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            if (v.img.isNotBlank()) img.load(v.img) { crossfade(true) }
            frame.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))
            cell.addView(frame, lp(w - dp(8), (w - dp(8)) * 3 / 2))
            cell.addView(tv(v.name, 13f, C.txt, lines = 2), lp(w - dp(8), WRAP).apply { topMargin = dp(4) })
            row.addView(cell, lp(w, WRAP))
        }
        return HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }
}
