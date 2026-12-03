package com.kerim.tivi.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.framework.CastButtonFactory
import com.kerim.tivi.cast.Cast
import com.kerim.tivi.data.Downloads
import com.kerim.tivi.data.Episode
import com.kerim.tivi.data.Progress
import com.kerim.tivi.data.Repo
import com.kerim.tivi.data.VodRepo

/**
 * Full-screen player (landscape) for movies, episodes and live TV.
 * Movies and episodes are saved to the second, so "Fortsetzen" starts exactly there.
 */
class PlayerActivity : AppCompatActivity() {
    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private lateinit var top: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var nextBtn: TextView
    private lateinit var msg: TextView
    private var kind = "movie"
    private var qIndex = 0
    private var retries = 0
    private var wasPaused = false
    private val liveRetry = LiveRetry { m -> msg.text = m; msg.visibility = View.VISIBLE }
    private val handler = Handler(Looper.getMainLooper())
    private val saver = object : Runnable { override fun run() { save(); handler.postDelayed(this, 5000) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (android.os.Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        hideBars()
        kind = intent.getStringExtra("kind") ?: "movie"
        qIndex = intent.getIntExtra("qIndex", 0)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        view = PlayerView(this).apply {
            useController = true
            controllerShowTimeoutMs = 3500
            controllerAutoShow = true
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            setShowSubtitleButton(true)
            if (kind == "live") { setShowFastForwardButton(false); setShowRewindButton(false) }
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
                this@PlayerActivity.top.visibility = v
                if (v != View.VISIBLE) hideBars()
            })
        }
        root.addView(view, FrameLayout.LayoutParams(MATCH, MATCH))

        // Top: back + title (+ next episode)
        top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.parseColor("#CC000000"), Color.TRANSPARENT))
            setPadding(dp(16), dp(12), dp(16), dp(28))
        }
        top.addView(iconButton("back") { finish() })
        titleView = tv("", 17f, C.txt, true).apply { setPadding(dp(8), 0, dp(8), 0) }
        top.addView(titleView, lp(0, WRAP, 1f))
        nextBtn = tv("Nächste Folge", 15f, C.txt, true).apply {
            isClickable = true
            background = ripple(this@PlayerActivity, Color.parseColor("#55FFFFFF"), 18)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setCompoundDrawablesRelative(LineIcon("next").apply { setBounds(0, 0, dp(16), dp(16)) }, null, null, null)
            compoundDrawablePadding = dp(8)
            setOnClickListener { nextEpisode() }
            visibility = View.GONE
        }
        top.addView(nextBtn)
        if (Cast.available()) try {
            val mr = MediaRouteButton(this)
            CastButtonFactory.setUpMediaRouteButton(applicationContext, mr)
            top.addView(mr, lp(dp(48), dp(48)).apply { leftMargin = dp(6) })
        } catch (_: Exception) {}
        root.addView(top, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))

        msg = tv("", 16f, C.txt, lines = 3).apply {
            gravity = Gravity.CENTER; setPadding(dp(24), dp(14), dp(24), dp(14))
            background = round(this@PlayerActivity, Color.parseColor("#CC131619"), 12)
            visibility = View.GONE
        }
        root.addView(msg, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        setContentView(root)

        val p = PlayerFactory.create(this, live = kind == "live")
        player = p
        view.player = p
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { msg.visibility = View.GONE; retries = 0; liveRetry.ok() }
                if (state == Player.STATE_ENDED && kind != "live") onEnded()
            }
            override fun onPlayerError(error: PlaybackException) {
                if (kind == "live") {
                    val idx = p.currentMediaItemIndex
                    val ch = Repo.playList.getOrNull(idx)
                    val cur = p.currentMediaItem
                    if (ch != null && cur != null && liveRetry.onError(p, error, PlayerFactory.liveUrl(ch.url)) { item ->
                            p.replaceMediaItem(idx, item.buildUpon().setMediaId(cur.mediaId).setMediaMetadata(cur.mediaMetadata).build())
                        }) return
                }
                if (kind != "live" && retries < 2) {
                    retries++
                    val pos = p.currentPosition
                    msg.text = "Verbindung unterbrochen – neuer Versuch…"; msg.visibility = View.VISIBLE
                    handler.postDelayed({ p.prepare(); p.seekTo(pos); p.play() }, 2000L * retries)
                    return
                }
                msg.text = PlayerFactory.errorText(error); msg.visibility = View.VISIBLE
                view.showController()
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (kind == "live") {
                    if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) liveRetry.reset()
                    liveChanged(mediaItem)
                }
            }
        })

        if (kind == "live") startLive() else start(intent.getLongExtra("start", 0))
    }

    private fun hideBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    // ---------- Live ----------

    private fun startLive() {
        val list = Repo.playList
        if (list.isEmpty()) { finish(); return }
        val items = list.map { ch ->
            PlayerFactory.item(PlayerFactory.liveUrl(ch.url)).buildUpon().setMediaId(ch.id)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(ch.name).build()).build()
        }
        val idx = intent.getIntExtra("index", 0).coerceIn(0, items.size - 1)
        Downloads.watching = true
        player?.apply { setMediaItems(items, idx, 0); prepare(); playWhenReady = true }
        titleView.text = list[idx].name
    }

    private fun liveChanged(mi: MediaItem?) {
        val id = mi?.mediaId ?: return
        val ch = Repo.playList.firstOrNull { it.id == id } ?: return
        titleView.text = ch.name
        msg.visibility = View.GONE
        Repo.lastPlayedId = ch.id
        Repo.store.active()?.let { Repo.store.addRecent(it.id, ch.id) }
    }

    // ---------- Movies / episodes ----------

    private fun currentEpisode(): Episode? = VodRepo.queue.getOrNull(qIndex)

    private fun start(startPos: Long) {
        val p = player ?: return
        val url: String
        if (kind == "episode") {
            val e = currentEpisode() ?: run { finish(); return }
            url = Downloads.uri(e.id)?.toString() ?: VodRepo.episodeUrl(e)
            val sName = VodRepo.queueSeries?.name ?: ""
            titleView.text = "$sName · S${e.season} E${e.num}" + (if (e.title.isNotBlank()) " · ${e.title}" else "")
            nextBtn.visibility = if (qIndex + 1 < VodRepo.queue.size) View.VISIBLE else View.GONE
        } else {
            url = intent.getStringExtra("id")?.let { Downloads.uri(it)?.toString() }
                ?: intent.getStringExtra("url") ?: run { finish(); return }
            titleView.text = intent.getStringExtra("name") ?: ""
        }
        retries = 0
        msg.visibility = View.GONE
        // the subscription has one connection: pause downloads while streaming (not for downloaded files)
        Downloads.watching = !url.startsWith("content://") && !url.startsWith("file://")
        p.setMediaItem(PlayerFactory.item(url), startPos.coerceAtLeast(0))
        p.prepare(); p.playWhenReady = true
    }

    private fun save() {
        val p = player ?: return
        if (kind == "live") return
        val pos = p.currentPosition; val dur = p.duration
        if (dur <= 0 || pos <= 0) return
        val now = System.currentTimeMillis()
        if (kind == "episode") {
            val e = currentEpisode() ?: return
            val s = VodRepo.queueSeries ?: return
            VodRepo.savePosition(Progress(e.id, "episode", s.name, s.img, pos, dur, now, s.id, e.season, e.num, e.title))
        } else {
            val id = intent.getStringExtra("id") ?: return
            VodRepo.savePosition(Progress(id, "movie", intent.getStringExtra("name") ?: "", intent.getStringExtra("img") ?: "", pos, dur, now))
        }
    }

    private fun onEnded() {
        save()
        if (kind == "episode" && qIndex + 1 < VodRepo.queue.size) {
            msg.text = "Nächste Folge startet…"; msg.visibility = View.VISIBLE
            handler.postDelayed({ if (!isFinishing) nextEpisode() }, 1500)
        } else finish()
    }

    private fun nextEpisode() {
        if (qIndex + 1 >= VodRepo.queue.size) return
        save()
        qIndex++
        val e = VodRepo.queue[qIndex]
        val p = VodRepo.progress(e.id)
        start(if (p != null && !VodRepo.isWatched(e.id)) p.pos else 0)
    }

    // ---------- Lifecycle ----------

    /** What plays right now – for the Cast button */
    private fun castMedia(): Cast.Media? {
        val p = player ?: return null
        val pos = p.currentPosition
        return when (kind) {
            "live" -> Repo.playList.getOrNull(p.currentMediaItemIndex)?.let { ch ->
                Cast.Media(PlayerFactory.liveUrl(ch.url), ch.name, "", ch.logo, "", true) }
            "episode" -> {
                val e = currentEpisode() ?: return null
                val s = VodRepo.queueSeries ?: return null
                Cast.Media(VodRepo.episodeUrl(e), "${s.name} · S${e.season} E${e.num}", e.title, e.img.ifBlank { s.img }, e.ext, false, pos,
                    Progress(e.id, "episode", s.name, s.img, 0, 0, 0, s.id, e.season, e.num, e.title))
            }
            else -> {
                val id = intent.getStringExtra("id") ?: return null
                val name = intent.getStringExtra("name") ?: ""; val img = intent.getStringExtra("img") ?: ""
                val movie = VodRepo.movies.firstOrNull { it.id == id }
                val url = movie?.let { VodRepo.movieUrl(it) } ?: intent.getStringExtra("url") ?: return null
                Cast.Media(url, name, "", img, movie?.ext ?: "mp4", false, pos, Progress(id, "movie", name, img, 0, 0, 0))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Cast.provider = { castMedia() }
        Cast.onStartedOnTv = { save(); player?.pause(); finish() }
        hideBars()
        handler.post(saver)
        // back from the lock screen: live TV continues by itself (at the live point)
        if (wasPaused && kind == "live") player?.let { p -> Downloads.watching = true; p.seekToDefaultPosition(); p.prepare(); p.play() }
        wasPaused = false
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(saver)
        Cast.provider = null; Cast.onStartedOnTv = null
        save()
        player?.pause()
        wasPaused = true
        Downloads.watching = false
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        liveRetry.cancel()
        player?.release(); player = null
        super.onDestroy()
    }
}
