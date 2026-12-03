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
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.framework.CastButtonFactory
import com.kerim.tivi.cast.Cast
import com.kerim.tivi.data.Channel
import com.kerim.tivi.data.Downloads
import com.kerim.tivi.data.Repo
import kotlinx.coroutines.launch

/** Live TV in portrait: small picture on top, category picker, channel list */
class LiveActivity : AppCompatActivity() {
    private lateinit var playerBox: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var playerMsg: TextView
    private lateinit var nowName: TextView
    private lateinit var nowProg: TextView
    private lateinit var infoRow: LinearLayout
    private lateinit var catBtn: TextView
    private lateinit var search: EditText
    private lateinit var empty: TextView
    private lateinit var rv: RecyclerView
    private val adapter = ChAdapter()
    private var player: ExoPlayer? = null
    private var playUrl = ""
    private val retry = LiveRetry { m -> playerMsg.text = m; playerMsg.gone(false) }
    private var playing: Channel? = null
    private var category = ""
    private var query = ""
    private var current: List<Channel> = emptyList()
    private val prefs by lazy { getSharedPreferences("tivi_ui", Context.MODE_PRIVATE) }

    companion object { const val FAV = "\u0001fav"; const val REC = "\u0001rec"; const val ALL = "\u0001all" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg) }
        val (bar, title) = topBar("Live-TV")
        search = EditText(this).apply {
            hint = "Sender suchen"; isSingleLine = true; textSize = 16f
            setTextColor(C.txt); setHintTextColor(C.dim)
            background = round(this@LiveActivity, C.panel, 8); setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { query = s?.toString()?.trim() ?: ""; showList() }
            })
        }
        bar.addView(search, 1, lp(0, WRAP, 1f).apply { leftMargin = dp(6) })
        bar.addView(iconButton("search") { toggleSearch(title) })
        root.addView(bar)

        // Small player (16:9), appears when a channel is chosen
        playerBox = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        playerView = PlayerView(this).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
        }
        playerBox.addView(playerView, FrameLayout.LayoutParams(MATCH, MATCH))
        playerMsg = tv("", 14f, C.txt, lines = 3).apply { gravity = Gravity.CENTER; setPadding(dp(20), 0, dp(20), 0); visibility = View.GONE }
        playerBox.addView(playerMsg, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER))
        val fs = iconButton("fullscreen") { openFullscreen() }
        playerBox.addView(fs, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END or Gravity.BOTTOM).apply { setMargins(0, 0, dp(4), dp(4)) })
        playerBox.setOnClickListener { openFullscreen() }
        if (Cast.available()) try {
            val mr = MediaRouteButton(this)
            CastButtonFactory.setUpMediaRouteButton(applicationContext, mr)
            playerBox.addView(mr, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END or Gravity.TOP).apply { setMargins(0, dp(4), dp(4), 0) })
        } catch (_: Exception) {}
        // tablet in landscape: channel list left, picture right
        val split = isTablet && isLandscape
        val pictureW = if (split) (resources.displayMetrics.widthPixels * 0.58f).toInt() else resources.displayMetrics.widthPixels

        // Now playing
        infoRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(4)); visibility = View.GONE }
        nowName = tv("", 17f, C.txt, true); nowProg = tv("", 14f, C.mut)
        infoRow.addView(nowName); infoRow.addView(nowProg)

        // Category picker
        catBtn = tv("", 16f, C.txt, true).apply {
            isClickable = true; gravity = Gravity.CENTER_VERTICAL
            background = ripple(this@LiveActivity, C.panel, 10)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setCompoundDrawablesRelative(null, null, LineIcon("dropdown", C.mut).apply { setBounds(0, 0, dp(20), dp(20)) }, null)
            setOnClickListener { pickCategory() }
        }

        val listBox = FrameLayout(this)
        rv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@LiveActivity)
            adapter = this@LiveActivity.adapter
            setPadding(dp(8), 0, dp(8), dp(16)); clipToPadding = false
        }
        listBox.addView(rv, FrameLayout.LayoutParams(MATCH, MATCH))
        empty = tv("", 15f, C.mut, lines = 0).apply { gravity = Gravity.CENTER; setPadding(dp(30), 0, dp(30), 0) }
        listBox.addView(empty, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER))
        val catLp = lp(MATCH, WRAP).apply { setMargins(dp(12), dp(8), dp(12), dp(6)) }
        if (split) {
            val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            left.addView(catBtn, catLp); left.addView(listBox, lp(MATCH, 0, 1f))
            val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), dp(12), 0) }
            right.addView(playerBox, lp(MATCH, (pictureW - dp(12)) * 9 / 16))
            right.addView(infoRow)
            body.addView(left, lp(0, MATCH, 0.42f)); body.addView(right, lp(0, MATCH, 0.58f))
            root.addView(body, lp(MATCH, 0, 1f))
            // picture area always visible, with a hint until a channel is chosen
            playerBox.gone(false)
            playerMsg.text = "Sender antippen zum Abspielen"; playerMsg.gone(false)
        } else {
            root.addView(playerBox, lp(MATCH, pictureW * 9 / 16))
            root.addView(infoRow)
            root.addView(catBtn, catLp)
            root.addView(listBox, lp(MATCH, 0, 1f))
        }
        setContentView(root)
        restoreId = savedInstanceState?.getString("playing")

        category = prefs.getString("live_cat", ALL) ?: ALL
        intent.getStringExtra("query")?.takeIf { it.isNotBlank() }?.let { q -> toggleSearch(title); search.setText(q); search.setSelection(q.length) }
        lifecycleScope.launch { Repo.version.collect { showList() } }
        lifecycleScope.launch { Repo.status.collect { if (current.isEmpty()) showList() } }
        lifecycleScope.launch {
            val err = Repo.loadChannels()
            intent.getStringExtra("play")?.let { id -> intent.removeExtra("play"); Repo.byId(id)?.let { play(it) } }
            // screen turned (tablet): keep the channel running
            restoreId?.let { id -> restoreId = null; if (playing == null) Repo.byId(id)?.let { play(it) } }
            if (err != null && Repo.channels.isEmpty()) { empty.text = err; empty.gone(false) }
            Repo.loadEpg()
        }
    }

    private fun toggleSearch(title: TextView) {
        val show = search.visibility != View.VISIBLE
        search.gone(!show); title.gone(show)
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (show) { search.requestFocus(); imm.showSoftInput(search, 0) }
        else { search.setText(""); imm.hideSoftInputFromWindow(search.windowToken, 0) }
    }

    private fun catLabel(c: String) = when (c) { FAV -> "Favoriten"; REC -> "Zuletzt gesehen"; ALL -> "Alle Sender"; else -> c }

    private fun channelsOf(c: String): List<Channel> = when (c) {
        FAV -> Repo.favoritesList(); REC -> Repo.recentList(); ALL -> Repo.visibleChannels(); else -> Repo.inGroup(c)
    }

    private fun showList() {
        if (category != ALL && category != FAV && category != REC && Repo.channels.isNotEmpty() && category !in Repo.groups()) category = ALL
        var l = if (query.isNotEmpty()) Repo.visibleChannels().filter { it.name.contains(query, true) } else channelsOf(category)
        current = l
        catBtn.text = if (query.isNotEmpty()) "Suche: ${fmtN(l.size)} Treffer" else "${catLabel(category)}  ·  ${fmtN(l.size)}"
        adapter.favs = Repo.store.active()?.let { Repo.store.favorites(it.id).toSet() } ?: emptySet()
        adapter.items = l
        adapter.notifyDataSetChanged()
        val loading = Repo.loadingChannels || Repo.status.value.isNotEmpty()
        empty.text = when {
            l.isNotEmpty() -> ""
            Repo.channels.isEmpty() && loading -> Repo.status.value.ifEmpty { "Sender werden geladen…" }
            Repo.channels.isEmpty() -> "Keine Sender geladen"
            query.isNotEmpty() -> "Kein Sender gefunden"
            category == FAV -> "Noch keine Favoriten.\nSender gedrückt halten, um ihn zu den Favoriten hinzuzufügen."
            category == REC -> "Noch nichts angesehen."
            else -> "Keine Sender in dieser Kategorie"
        }
        empty.gone(l.isNotEmpty())
        playing?.let { p -> nowProgText(p) }
    }

    private fun pickCategory() {
        val keys = ArrayList<String>()
        if (Repo.favoritesList().isNotEmpty()) keys.add(FAV)
        if (Repo.recentList().isNotEmpty()) keys.add(REC)
        keys.add(ALL); keys.addAll(Repo.groups())
        val labels = keys.map { k -> if (k == ALL || k == FAV || k == REC) "${catLabel(k)} (${channelsOf(k).size})" else "${catLabel(k)} (${Repo.inGroup(k).size})" }
        val sel = keys.indexOf(category)
        AlertDialog.Builder(this).setTitle("Kategorie wählen")
            .setSingleChoiceItems(labels.toTypedArray(), sel) { d, w ->
                category = keys[w]; prefs.edit().putString("live_cat", category).apply()
                if (search.visibility == View.VISIBLE) search.setText("")
                showList(); rv.scrollToPosition(0); d.dismiss()
            }.show()
    }

    private fun play(ch: Channel) {
        if (playing?.id == ch.id && player != null) { openFullscreen(); return }
        playing = ch
        Repo.lastPlayedId = ch.id
        Repo.store.active()?.let { Repo.store.addRecent(it.id, ch.id) }
        playerBox.gone(false); infoRow.gone(false)
        nowName.text = ch.name
        nowProgText(ch)
        playerMsg.gone(true)
        val p = player ?: PlayerFactory.create(this, live = true).also { np ->
            player = np
            playerView.player = np
            np.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    if (retry.onError(np, error, playUrl) { item -> np.setMediaItem(item) }) return
                    playerMsg.text = PlayerFactory.errorText(error); playerMsg.gone(false)
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) { playerMsg.gone(true); retry.ok() }
                }
            })
        }
        retry.reset()
        Downloads.watching = true
        playUrl = PlayerFactory.liveUrl(ch.url)
        p.setMediaItem(PlayerFactory.item(playUrl))
        p.prepare(); p.playWhenReady = true
        adapter.playingId = ch.id; adapter.notifyDataSetChanged()
    }

    private fun nowProgText(ch: Channel) {
        val (now, next) = Repo.nowNext(ch)
        nowProg.text = when {
            now != null && next != null -> "${hm(now.start)}  ${now.title}\nDanach ${hm(next.start)}  ${next.title}"
            now != null -> "${hm(now.start)}–${hm(now.stop)}  ${now.title}"
            else -> "Keine Programminfo"
        }
        nowProg.maxLines = 2
    }

    private fun openFullscreen() {
        val ch = playing ?: return
        val list = current.takeIf { l -> l.any { it.id == ch.id } } ?: listOf(ch)
        Repo.playList = list
        releasePlayer()
        startActivity(Intent(this, PlayerActivity::class.java).putExtra("kind", "live")
            .putExtra("index", list.indexOfFirst { it.id == ch.id }.coerceAtLeast(0)))
    }

    private fun releasePlayer() {
        retry.cancel()
        if (player != null) Downloads.watching = false
        player?.release(); player = null; playerView.player = null
    }

    private var resumeId: String? = null
    private var restoreId: String? = null

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        (playing?.id ?: resumeId)?.let { outState.putString("playing", it) }
    }

    override fun onPause() {
        super.onPause()
        Cast.provider = null; Cast.onStartedOnTv = null
        resumeId = playing?.id
        if (player != null) releasePlayer()
    }

    override fun onResume() {
        super.onResume()
        Cast.provider = { playing?.let { ch -> Cast.Media(PlayerFactory.liveUrl(ch.url), ch.name, "", ch.logo, "", true) } }
        Cast.onStartedOnTv = { player?.pause() }
        if (Cast.connected()) return   // TV is playing: no second stream on the phone
        // fullscreen may have switched the channel
        val id = Repo.lastPlayedId ?: resumeId ?: return
        if (playing == null) return
        val ch = Repo.byId(id) ?: playing ?: return
        playing = null
        play(ch)
    }

    override fun onDestroy() { releasePlayer(); super.onDestroy() }

    private fun favMenu(ch: Channel) {
        val pid = Repo.store.active()?.id ?: return
        val fav = Repo.store.isFavorite(pid, ch.id)
        AlertDialog.Builder(this).setTitle(ch.name)
            .setItems(arrayOf(if (fav) "Aus Favoriten entfernen" else "Zu Favoriten hinzufügen", "Vollbild", "Auf TV abspielen")) { _, w ->
                when (w) {
                    2 -> { Repo.store.addRecent(pid, ch.id); Cast.play(this, Cast.Media(PlayerFactory.liveUrl(ch.url), ch.name, "", ch.logo, "", true)) }
                    0 -> { val on = Repo.store.toggleFavorite(pid, ch.id); toast(if (on) "Zu Favoriten hinzugefügt" else "Aus Favoriten entfernt"); showList() }
                    1 -> { playing = null; play(ch); openFullscreen() }
                }
            }.show()
    }

    inner class ChAdapter : RecyclerView.Adapter<ChAdapter.H>() {
        var items: List<Channel> = emptyList()
        var favs: Set<String> = emptySet()
        var playingId: String? = null

        inner class H(val root: LinearLayout, val logo: ImageView, val name: TextView, val now: TextView,
                      val prog: ProgressBar, val star: ImageView) : RecyclerView.ViewHolder(root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): H {
            val c = this@LiveActivity
            val root = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                isClickable = true; isLongClickable = true
                background = ripple(c, Color.TRANSPARENT, 10)
                setPadding(dp(8), dp(10), dp(8), dp(10))
                layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
            }
            val logoBox = FrameLayout(c).apply { background = round(c, C.panel, 8) }
            val logo = ImageView(c).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(dp(4), dp(4), dp(4), dp(4)) }
            logoBox.addView(logo, FrameLayout.LayoutParams(MATCH, MATCH))
            root.addView(logoBox, lp(dp(64), dp(44)).apply { rightMargin = dp(12) })
            val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            val name = tv("", 16f, C.txt, true)
            val now = tv("", 13f, C.mut)
            val prog = progressBar()
            col.addView(name); col.addView(now, lp(MATCH, WRAP).apply { topMargin = dp(1) })
            col.addView(prog, lp(MATCH, dp(3)).apply { topMargin = dp(5) })
            root.addView(col, lp(0, WRAP, 1f))
            val star = ImageView(c).apply { setImageDrawable(LineIcon("star", C.acc)) }
            root.addView(star, lp(dp(18), dp(18)).apply { leftMargin = dp(8) })
            return H(root, logo, name, now, prog, star)
        }

        override fun onBindViewHolder(h: H, position: Int) {
            val ch = items[position]
            h.name.text = ch.name
            h.name.setTextColor(if (ch.id == playingId) C.acc else C.txt)
            if (ch.logo.isNotBlank()) h.logo.load(ch.logo) { crossfade(false) } else h.logo.setImageDrawable(LineIcon("tv", C.dim))
            val (now, _) = Repo.nowNext(ch)
            if (now != null) {
                h.now.text = "${hm(now.start)}  ${now.title}"; h.now.gone(false); h.prog.gone(false)
                val t = System.currentTimeMillis()
                h.prog.progress = ((t - now.start) * 1000 / (now.stop - now.start).coerceAtLeast(1)).toInt()
            } else { h.now.gone(true); h.prog.gone(true) }
            h.star.gone(ch.id !in favs)
            h.root.setOnClickListener { play(ch) }
            h.root.setOnLongClickListener { favMenu(ch); true }
        }

        override fun getItemCount() = items.size
    }
}
