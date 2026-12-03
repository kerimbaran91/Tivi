package com.kerim.tivi.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.kerim.tivi.data.Progress
import com.kerim.tivi.data.Repo
import com.kerim.tivi.data.VodItem
import com.kerim.tivi.data.VodRepo
import kotlinx.coroutines.launch

/**
 * Filme / Serien: "Verlauf" right at the top (finished titles included),
 * then the category picker and a poster grid.
 */
class VodActivity : AppCompatActivity() {
    private var kind = "movie"
    private var category = ""
    private var query = ""
    private lateinit var search: EditText
    private lateinit var title: TextView
    private lateinit var empty: TextView
    private lateinit var rv: RecyclerView
    private val adapter = Adapter()
    private val prefs by lazy { getSharedPreferences("tivi_ui", Context.MODE_PRIVATE) }
    private val cols by lazy { posterCols }

    companion object { const val ALL = "\u0001all"; const val NEW = "\u0001new" }

    private sealed class Row {
        class Header(val text: String) : Row()
        class History(val items: List<Progress>) : Row()
        class NewRow(val items: List<VodItem>) : Row()
        object CatBar : Row()
        class Poster(val v: VodItem) : Row()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kind = intent.getStringExtra("kind") ?: "movie"
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg) }
        val (bar, t) = topBar(if (kind == "movie") "Filme" else "Serien")
        title = t
        search = EditText(this).apply {
            hint = if (kind == "movie") "Filme suchen" else "Serien suchen"; isSingleLine = true; textSize = 16f
            setTextColor(C.txt); setHintTextColor(C.dim)
            background = round(this@VodActivity, C.panel, 8); setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { query = s?.toString()?.trim() ?: ""; build() }
            })
        }
        bar.addView(search, 1, lp(0, WRAP, 1f).apply { leftMargin = dp(6) })
        bar.addView(iconButton("search") { toggleSearch() })
        root.addView(bar)

        val box = FrameLayout(this)
        rv = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@VodActivity, cols).apply {
                spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                    override fun getSpanSize(position: Int) = if (this@VodActivity.adapter.rows.getOrNull(position) is Row.Poster) 1 else cols
                }
            }
            adapter = this@VodActivity.adapter
            setPadding(dp(10), 0, dp(10), dp(20)); clipToPadding = false
            setItemViewCacheSize(12)
        }
        box.addView(rv, FrameLayout.LayoutParams(MATCH, MATCH))
        empty = tv("", 15f, C.mut, lines = 0).apply { gravity = Gravity.CENTER; setPadding(dp(30), 0, dp(30), 0) }
        box.addView(empty, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER))
        root.addView(box, lp(MATCH, 0, 1f))
        setContentView(root)

        category = prefs.getString("cat_$kind", ALL) ?: ALL
        lifecycleScope.launch { Repo.status.collect { if (items().isEmpty()) build() } }
        lifecycleScope.launch {
            build()
            val err = VodRepo.load()
            build()
            if (err != null && items().isEmpty()) { empty.text = err; empty.gone(false) }
        }
        val q0 = intent.getStringExtra("query")
        if (!q0.isNullOrBlank()) rv.post { toggleSearch(); search.setText(q0); search.setSelection(q0.length) }
        else if (intent.getBooleanExtra("search", false)) rv.post { toggleSearch() }
    }

    override fun onResume() { super.onResume(); build() }

    private fun toggleSearch() {
        val show = search.visibility != View.VISIBLE
        search.gone(!show); title.gone(show)
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (show) { search.requestFocus(); imm.showSoftInput(search, 0) }
        else { search.setText(""); imm.hideSoftInputFromWindow(search.windowToken, 0) }
    }

    private fun items(): List<VodItem> = if (kind == "movie") VodRepo.movies else VodRepo.series
    private fun cats(): List<String> = if (kind == "movie") VodRepo.movieCats else VodRepo.seriesCats
    private fun allLabel() = if (kind == "movie") "Alle Filme" else "Alle Serien"
    private fun newLabel() = if (kind == "movie") "Neu hinzugefügt" else "Neu & neue Folgen"

    private fun history(): List<Progress> = VodRepo.historyList().filter {
        if (kind == "movie") it.kind == "movie" else it.seriesId.isNotEmpty()
    }

    private fun build() {
        if (isFinishing) return
        val all = items()
        if (category != ALL && category != NEW && all.isNotEmpty() && category !in cats()) category = ALL
        val fresh = VodRepo.newest(kind)
        if (category == NEW && all.isNotEmpty() && fresh.isEmpty()) category = ALL
        val rows = ArrayList<Row>()
        if (query.isNotEmpty()) {
            val hits = all.filter { it.name.contains(query, true) }
            rows.add(Row.Header("${fmtN(hits.size)} Treffer"))
            hits.forEach { rows.add(Row.Poster(it)) }
        } else {
            val h = history()
            if (h.isNotEmpty()) { rows.add(Row.Header("Verlauf")); rows.add(Row.History(h)) }
            if (fresh.isNotEmpty() && category != NEW) { rows.add(Row.Header(newLabel())); rows.add(Row.NewRow(fresh.take(40))) }
            if (all.isNotEmpty()) {
                rows.add(Row.CatBar)
                val l = when (category) { ALL -> all; NEW -> fresh; else -> all.filter { it.cat == category } }
                l.forEach { rows.add(Row.Poster(it)) }
            }
        }
        adapter.rows = rows
        adapter.notifyDataSetChanged()
        val loading = Repo.status.value.isNotEmpty()
        val loadText = if (loading) Repo.status.value else if (kind == "movie") "Filme werden geladen…" else "Serien werden geladen…"
        empty.text = when {
            query.isNotEmpty() -> if (all.isEmpty()) loadText else if (rows.size <= 1) "Nichts gefunden" else ""
            all.isNotEmpty() -> ""
            rows.isNotEmpty() -> ""
            else -> loadText
        }
        empty.gone(empty.text.isEmpty())
    }

    private fun pickCategory() {
        val fresh = VodRepo.newest(kind)
        val keys = (if (fresh.isNotEmpty()) listOf(NEW) else emptyList()) + listOf(ALL) + cats()
        val counts = HashMap<String, Int>(); items().forEach { counts[it.cat] = (counts[it.cat] ?: 0) + 1 }
        val labels = keys.map {
            when (it) {
                NEW -> "★ ${newLabel()} (${fmtN(fresh.size)})"
                ALL -> "${allLabel()} (${fmtN(items().size)})"
                else -> "$it (${fmtN(counts[it] ?: 0)})"
            }
        }
        AlertDialog.Builder(this).setTitle("Kategorie wählen")
            .setSingleChoiceItems(labels.toTypedArray(), keys.indexOf(category)) { d, w ->
                category = keys[w]; prefs.edit().putString("cat_$kind", category).apply()
                build()
                val pos = adapter.rows.indexOfFirst { it is Row.CatBar }
                if (pos >= 0) (rv.layoutManager as GridLayoutManager).scrollToPositionWithOffset(pos, 0)
                d.dismiss()
            }.show()
    }

    private fun openDetail(v: VodItem) {
        startActivity(Intent(this, DetailActivity::class.java).putExtra("kind", v.kind).putExtra("id", v.id)
            .putExtra("name", v.name).putExtra("img", v.img))
    }

    private fun openFromHistory(p: Progress) {
        if (p.kind == "movie") startActivity(Intent(this, DetailActivity::class.java).putExtra("kind", "movie")
            .putExtra("id", p.id).putExtra("name", p.name).putExtra("img", p.img))
        else startActivity(Intent(this, DetailActivity::class.java).putExtra("kind", "series")
            .putExtra("id", p.seriesId).putExtra("name", p.name).putExtra("img", p.img))
    }

    private fun historyMenu(p: Progress) {
        AlertDialog.Builder(this).setTitle(p.name)
            .setItems(arrayOf("Details öffnen", "Aus Verlauf entfernen")) { _, w ->
                if (w == 0) openFromHistory(p) else { VodRepo.removeHistory(p.id); build() }
            }.show()
    }

    // ---------- Adapter ----------

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var rows: List<Row> = emptyList()
        private val posterW by lazy { (resources.displayMetrics.widthPixels - dp(20)) / cols - dp(8) }

        override fun getItemViewType(position: Int) = when (rows[position]) {
            is Row.Header -> 0; is Row.History -> 1; Row.CatBar -> 2; is Row.Poster -> 3; is Row.NewRow -> 4
        }
        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val c = this@VodActivity
            return when (viewType) {
                0 -> object : RecyclerView.ViewHolder(tv("", 18f, C.txt, true).apply {
                    setPadding(dp(6), dp(14), dp(6), dp(8)); layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
                }) {}
                1 -> object : RecyclerView.ViewHolder(RecyclerView(c).apply {
                    layoutManager = LinearLayoutManager(c, LinearLayoutManager.HORIZONTAL, false)
                    layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
                    adapter = HistAdapter()
                }) {}
                2 -> object : RecyclerView.ViewHolder(tv("", 16f, C.txt, true).apply {
                    isClickable = true; gravity = Gravity.CENTER_VERTICAL
                    background = ripple(c, C.panel, 10)
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                    setCompoundDrawablesRelative(null, null, LineIcon("dropdown", C.mut).apply { setBounds(0, 0, dp(20), dp(20)) }, null)
                    layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { setMargins(dp(2), dp(14), dp(2), dp(10)) }
                }) {}
                4 -> object : RecyclerView.ViewHolder(RecyclerView(c).apply {
                    layoutManager = LinearLayoutManager(c, LinearLayoutManager.HORIZONTAL, false)
                    layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
                    adapter = NewAdapter()
                }) {}
                else -> PosterH(c)
            }
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            when (val r = rows[position]) {
                is Row.Header -> (h.itemView as TextView).text = r.text
                is Row.History -> ((h.itemView as RecyclerView).adapter as HistAdapter).let { it.items = r.items; it.notifyDataSetChanged() }
                is Row.NewRow -> ((h.itemView as RecyclerView).adapter as NewAdapter).let { it.items = r.items; it.notifyDataSetChanged() }
                Row.CatBar -> (h.itemView as TextView).apply {
                    val n = if (category == ALL) items().size else items().count { it.cat == category }
                    text = when (category) {
                        ALL -> "${allLabel()}  ·  ${fmtN(items().size)}"
                        NEW -> "★ ${newLabel()}  ·  ${fmtN(VodRepo.newest(kind).size)}"
                        else -> "$category  ·  ${fmtN(n)}"
                    }
                    setOnClickListener { pickCategory() }
                }
                is Row.Poster -> (h as PosterH).bind(r.v)
            }
        }

        inner class PosterH(c: Context) : RecyclerView.ViewHolder(LinearLayout(c)) {
            val img = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val name = c.tv("", 13f, C.txt, lines = 2)
            val badge = newBadge(c)
            init {
                (itemView as LinearLayout).apply {
                    orientation = LinearLayout.VERTICAL
                    isClickable = true
                    background = ripple(c, Color.TRANSPARENT, 8)
                    setPadding(dp(4), dp(4), dp(4), dp(8))
                    layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
                    val frame = FrameLayout(c).apply { background = round(c, C.panel, 8); clipToOutline = true; foreground = ripple(c, Color.TRANSPARENT, 8) }
                    frame.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))
                    frame.addView(badge, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).apply { setMargins(dp(5), dp(5), 0, 0) })
                    addView(frame, lp(MATCH, posterW * 3 / 2))
                    addView(name, lp(MATCH, WRAP).apply { topMargin = dp(5) })
                }
            }
            fun bind(v: VodItem) {
                name.text = v.name
                badge.gone(!VodRepo.isNew(v))
                if (v.img.isNotBlank()) img.load(v.img) { crossfade(true) } else img.setImageDrawable(null)
                itemView.setOnClickListener { openDetail(v) }
            }
        }
    }

    private fun newBadge(c: Context): TextView = c.tv("NEU", 11f, Color.WHITE, true).apply {
        background = round(c, C.acc, 5); setPadding(dp(6), dp(2), dp(6), dp(2))
    }

    /** "Heute", "Gestern", "vor 3 Tagen" */
    private fun ago(t: Long): String {
        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }
        val today = cal.timeInMillis
        return when {
            t >= today -> "Heute"
            t >= today - 86_400_000L -> "Gestern"
            else -> "vor ${((today - t) / 86_400_000L) + 1} Tagen"
        }
    }

    /** Horizontal row "Neu hinzugefügt": newest first, with date */
    private inner class NewAdapter : RecyclerView.Adapter<NewAdapter.H>() {
        var items: List<VodItem> = emptyList()
        private val w by lazy { ((resources.displayMetrics.widthPixels - dp(20)) / (cols + 0.3f)).toInt() }

        inner class H(val root: LinearLayout, val img: ImageView, val name: TextView, val sub: TextView) : RecyclerView.ViewHolder(root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): H {
            val c = this@VodActivity
            val root = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(4), dp(4), dp(4), dp(6))
                layoutParams = RecyclerView.LayoutParams(w, WRAP)
            }
            val frame = FrameLayout(c).apply { background = round(c, C.panel, 8); clipToOutline = true; foreground = ripple(c, Color.TRANSPARENT, 8); isClickable = true }
            val img = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            frame.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))
            frame.addView(newBadge(c), FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).apply { setMargins(dp(5), dp(5), 0, 0) })
            root.addView(frame, lp(MATCH, (w - dp(8)) * 3 / 2))
            val name = tv("", 13f, C.txt, lines = 1)
            val sub = tv("", 12f, C.mut, lines = 1)
            root.addView(name, lp(MATCH, WRAP).apply { topMargin = dp(5) })
            root.addView(sub)
            return H(root, img, name, sub)
        }

        override fun onBindViewHolder(h: H, position: Int) {
            val v = items[position]
            h.name.text = v.name
            h.sub.text = ago(v.added)
            if (v.img.isNotBlank()) h.img.load(v.img) { crossfade(true) } else h.img.setImageDrawable(null)
            (h.root.getChildAt(0) as FrameLayout).setOnClickListener { openDetail(v) }
        }

        override fun getItemCount() = items.size
    }

    /** Horizontal history row: poster, progress, episode badge, ✓ when finished */
    private inner class HistAdapter : RecyclerView.Adapter<HistAdapter.H>() {
        var items: List<Progress> = emptyList()
        private val w by lazy { ((resources.displayMetrics.widthPixels - dp(20)) / (cols + 0.3f)).toInt() }

        inner class H(val root: LinearLayout, val img: ImageView, val badge: TextView, val prog: ProgressBar,
                      val name: TextView, val sub: TextView) : RecyclerView.ViewHolder(root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): H {
            val c = this@VodActivity
            val root = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; isClickable = true; isLongClickable = true
                background = ripple(c, Color.TRANSPARENT, 8)
                setPadding(dp(4), dp(4), dp(4), dp(6))
                layoutParams = RecyclerView.LayoutParams(w, WRAP)
            }
            val frame = FrameLayout(c).apply { background = round(c, C.panel, 8); clipToOutline = true; foreground = ripple(c, Color.TRANSPARENT, 8) }
            val img = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            frame.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))
            val badge = tv("", 11f, C.txt, true).apply {
                background = round(c, Color.parseColor("#CC131619"), 6); setPadding(dp(6), dp(2), dp(6), dp(2))
            }
            frame.addView(badge, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).apply { setMargins(dp(5), dp(5), 0, 0) })
            val prog = progressBar()
            frame.addView(prog, FrameLayout.LayoutParams(MATCH, dp(4), Gravity.BOTTOM))
            root.addView(frame, lp(MATCH, (w - dp(8)) * 3 / 2))
            val name = tv("", 13f, C.txt, lines = 1)
            val sub = tv("", 12f, C.mut, lines = 1)
            root.addView(name, lp(MATCH, WRAP).apply { topMargin = dp(5) })
            root.addView(sub)
            return H(root, img, badge, prog, name, sub)
        }

        override fun onBindViewHolder(h: H, position: Int) {
            val p = items[position]
            val done = VodRepo.isDone(p)
            h.name.text = p.name
            if (p.img.isNotBlank()) h.img.load(p.img) { crossfade(true) } else h.img.setImageDrawable(null)
            h.prog.progress = if (p.dur > 0) (p.pos * 1000 / p.dur).toInt() else 0
            h.prog.gone(done)
            if (p.seriesId.isNotEmpty()) {
                h.badge.text = if (done) "✓ S${p.season} E${p.ep}" else "S${p.season} E${p.ep}"
                h.badge.gone(false)
            } else { h.badge.text = "✓ Gesehen"; h.badge.gone(!done) }
            h.sub.text = when {
                done -> "Gesehen"
                p.dur > 0 -> "Noch ${com.kerim.tivi.data.fmtTime(p.dur - p.pos)}"
                else -> com.kerim.tivi.data.fmtTime(p.pos)
            }
            h.root.setOnClickListener { openFromHistory(p) }
            h.root.setOnLongClickListener { historyMenu(p); true }
        }

        override fun getItemCount() = items.size
    }
}
