package com.kerim.tivi.ui

import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer

/**
 * Live TV: reconnects automatically when the stream drops, and tries the
 * other format (HLS <-> TS) once when the provider sends something unexpected.
 */
class LiveRetry(private val onMsg: (String) -> Unit) {
    private val h = Handler(Looper.getMainLooper())
    private var tries = 0
    private var flipped = false
    private val maxTries = 6

    /** New channel */
    fun reset() { tries = 0; flipped = false; h.removeCallbacksAndMessages(null) }

    /** Stream runs again */
    fun ok() { tries = 0 }

    fun cancel() = h.removeCallbacksAndMessages(null)

    /**
     * @param url the live URL currently playing
     * @param replace puts a rebuilt media item in place of the current one
     * @return true if a new attempt was started (no error needs to be shown)
     */
    fun onError(p: ExoPlayer, e: PlaybackException, url: String, replace: (MediaItem) -> Unit): Boolean {
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            p.seekToDefaultPosition(); p.prepare(); p.play()
            return true
        }
        if (PlayerFactory.isFormatProblem(e) && !flipped) {
            flipped = true
            val guessHls = url.contains(".m3u8", true) || url.contains("type=m3u8", true) || url.contains("/hls/", true)
            replace(PlayerFactory.item(url, forceHls = !guessHls))
            p.prepare(); p.play()
            return true
        }
        if (httpCode(e) == 404) return false
        if (tries >= maxTries) return false
        tries++
        onMsg("Verbindung unterbrochen – neuer Versuch ($tries/$maxTries)…")
        h.postDelayed({ p.prepare(); p.play() }, (tries * 1500L).coerceAtMost(6000L))
        return true
    }

    private fun httpCode(e: Throwable): Int {
        var c: Throwable? = e
        while (c != null) {
            if (c is HttpDataSource.InvalidResponseCodeException) return c.responseCode
            c = c.cause
        }
        return 0
    }
}
