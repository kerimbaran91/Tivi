package com.kerim.tivi.cast

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import android.view.ViewGroup
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.framework.CastButtonFactory
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import com.kerim.tivi.data.Progress
import com.kerim.tivi.data.VodRepo

/** Sends movies, episodes and live channels to a Chromecast / Cast TV */
object Cast {
    /** What should play on the TV */
    data class Media(
        val url: String, val title: String, val sub: String, val img: String,
        val ext: String, val live: Boolean, val startMs: Long = 0,
        val progress: Progress? = null      // template for saving the position (movies/episodes)
    )

    private var app: Context? = null
    private var ctx: CastContext? = null
    private var pending: Media? = null
    private var current: Media? = null
    /** The screen that is open can offer what is playing right now (when the Cast button is used) */
    var provider: (() -> Media?)? = null
    /** Called after something started on the TV (e.g. to pause the phone player) */
    var onStartedOnTv: (() -> Unit)? = null

    fun init(c: Context) {
        app = c.applicationContext
        ctx = try {
            @Suppress("DEPRECATION") CastContext.getSharedInstance(c.applicationContext)
        } catch (e: Throwable) { null }
        ctx?.sessionManager?.addSessionManagerListener(listener, CastSession::class.java)
    }

    fun available() = ctx != null

    private fun session(): CastSession? = ctx?.sessionManager?.currentCastSession?.takeIf { it.isConnected }

    fun connected() = session() != null

    /** Plays on the TV; if no TV is connected yet, Google's device list opens first */
    fun play(act: FragmentActivity, m: Media) {
        val a = app ?: return
        if (ctx == null) { toast("Chromecast ist auf diesem Handy nicht verfügbar"); return }
        val s = session()
        if (s != null) { load(s, m); return }
        pending = m
        // dry run of the device list: if it would fail, say why instead of crashing the app
        try { androidx.mediarouter.app.MediaRouteChooserDialog(act).create() } catch (e: Throwable) {
            pending = null
            toast("Geräteliste: ${e.javaClass.simpleName} ${e.message ?: ""}")
            return
        }
        try {
            // Google's own Cast button opens the official device list (robust on all phones).
            // It has to be attached to the screen, so an invisible one is added for a moment.
            val root = act.findViewById<ViewGroup>(android.R.id.content)
            val btn = MediaRouteButton(act).apply { alpha = 0f }
            CastButtonFactory.setUpMediaRouteButton(a, btn)
            root.addView(btn, ViewGroup.LayoutParams(1, 1))
            btn.post {
                val shown = try { btn.showDialog() } catch (e: Exception) { toast("Geräteliste: ${e.javaClass.simpleName} ${e.message ?: ""}"); true }
                if (!shown) toast("Kein Fernseher gefunden – ist der TV an und im selben WLAN?")
                btn.postDelayed({ try { root.removeView(btn) } catch (_: Exception) {} }, 500)
            }
        } catch (e: Exception) {
            pending = null
            toast("Geräteliste: ${e.javaClass.simpleName} ${e.message ?: ""}")
        }
    }

    private fun mime(m: Media): Pair<String, String> {
        var url = m.url
        if (m.live) {
            // Cast TVs play HLS much better than raw TS
            if (Regex("/live/[^/]+/[^/]+/\\d+\\.ts$").containsMatchIn(url)) url = url.removeSuffix(".ts") + ".m3u8"
            return url to if (url.contains(".m3u8", true)) "application/x-mpegURL" else "video/mp2t"
        }
        if (url.contains(".m3u8", true)) return url to "application/x-mpegURL"
        return url to when (m.ext.lowercase()) {
            "mkv" -> "video/x-matroska"; "avi" -> "video/x-msvideo"; "ts" -> "video/mp2t"; "webm" -> "video/webm"
            else -> "video/mp4"
        }
    }

    private fun load(s: CastSession, m: Media) {
        val client = s.remoteMediaClient ?: return
        val (url, type) = mime(m)
        val md = MediaMetadata(if (m.live) MediaMetadata.MEDIA_TYPE_GENERIC else MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, m.title)
            if (m.sub.isNotBlank()) putString(MediaMetadata.KEY_SUBTITLE, m.sub)
            if (m.img.startsWith("http")) addImage(WebImage(Uri.parse(m.img)))
        }
        val info = MediaInfo.Builder(url)
            .setStreamType(if (m.live) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(type)
            .setMetadata(md)
            .build()
        val req = MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true)
            .setCurrentTime(if (m.live) 0 else m.startMs.coerceAtLeast(0)).build()
        pending = null
        current = m
        client.removeProgressListener(progress)
        client.addProgressListener(progress, 5000)
        try {
            client.load(req).setResultCallback { r ->
                if (!r.status.isSuccess) toast("Der Fernseher kann diesen Inhalt nicht abspielen (Format wird nicht unterstützt)")
            }
        } catch (e: Exception) { toast("Senden an den TV fehlgeschlagen") }
        onStartedOnTv?.invoke()
        app?.let { a ->
            try { a.startActivity(Intent(a, ExpandedControls::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
    }

    /** Keeps "Fortsetzen" up to date while it plays on the TV */
    private val progress = RemoteMediaClient.ProgressListener { pos, dur -> save(pos, dur) }

    private fun save(pos: Long, dur: Long) {
        val m = current ?: return
        val p = m.progress ?: return
        if (m.live || dur <= 0 || pos <= 0) return
        VodRepo.savePosition(p.copy(pos = pos, dur = dur, t = System.currentTimeMillis()))
    }

    private val listener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(s: CastSession, id: String) {
            com.kerim.tivi.data.Downloads.casting = true
            val m = pending ?: provider?.invoke()
            if (m != null) load(s, m)
        }
        override fun onSessionResumed(s: CastSession, wasSuspended: Boolean) {
            com.kerim.tivi.data.Downloads.casting = true
            pending?.let { load(s, it) }
        }
        override fun onSessionEnding(s: CastSession) {
            s.remoteMediaClient?.let { c -> save(c.approximateStreamPosition, c.streamDuration) }
        }
        override fun onSessionEnded(s: CastSession, error: Int) { current = null; com.kerim.tivi.data.Downloads.casting = false }
        override fun onSessionStarting(s: CastSession) {}
        override fun onSessionStartFailed(s: CastSession, error: Int) { pending = null; toast("Verbindung zum TV fehlgeschlagen") }
        override fun onSessionResuming(s: CastSession, id: String) {}
        override fun onSessionResumeFailed(s: CastSession, error: Int) {}
        override fun onSessionSuspended(s: CastSession, reason: Int) {}
    }

    private fun toast(s: String) { app?.let { Toast.makeText(it, s, Toast.LENGTH_LONG).show() } }
}
