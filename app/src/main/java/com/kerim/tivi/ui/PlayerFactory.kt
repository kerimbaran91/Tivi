package com.kerim.tivi.ui

import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.Display
import androidx.media3.common.C as MC
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.TsExtractor
import com.kerim.tivi.data.Repo
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Live picture moves between the guide preview and the full-screen player. Many TV sticks (e.g. Xiaomi,
 * Amlogic with HEVC) show only black when a running decoder is handed a new surface, so the video
 * decoder is started again on every surface change instead (sound and connection keep running).
 */
/** Audio delay (live, bar → "Audio-Verzögerung"): positive = sound later than the picture */
object AudioDelay { @Volatile var ms = 0 }

private class LiveRenderers(ctx: Context) : DefaultRenderersFactory(ctx) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink? {
        val base = super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams) ?: return null
        // the picture follows the sound clock: shifting the clock moves the picture against the sound
        return object : androidx.media3.exoplayer.audio.ForwardingAudioSink(base) {
            override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
                val pos = super.getCurrentPositionUs(sourceEnded)
                if (pos == androidx.media3.exoplayer.audio.AudioSink.CURRENT_POSITION_NOT_SET) return pos
                return (pos + AudioDelay.ms * 1000L).coerceAtLeast(0)
            }
        }
    }

    override fun buildVideoRenderers(
        context: Context, extensionRendererMode: Int,
        mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector, enableDecoderFallback: Boolean,
        eventHandler: android.os.Handler, eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long, out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>
    ) {
        out.add(object : androidx.media3.exoplayer.video.MediaCodecVideoRenderer(
            context, codecAdapterFactory, mediaCodecSelector, allowedVideoJoiningTimeMs, enableDecoderFallback,
            eventHandler, eventListener, 50
        ) {
            override fun codecNeedsSetOutputSurfaceWorkaround(name: String) = true
        })
    }
}

/** Builds every player from the settings (buffer, decoder fallback, surround, skip steps, user agent) */
object PlayerFactory {
    /** One shared HTTP client: connections to the provider stay open, so switching channels is faster */
    private val client by lazy {
        Repo.http.newBuilder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /** live = TV channels: start as soon as about 1 second of picture is there */
    fun create(ctx: Context, live: Boolean = false): ExoPlayer {
        val st = Repo.store
        val http = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(client).setUserAgent(Repo.UA)
        val load = when {
            st.buffer == 2 -> DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 120_000, if (live) 2_000 else 3_000, 6_000).build()
            live && st.buffer == 0 -> DefaultLoadControl.Builder().setBufferDurationsMs(2_000, 15_000, 500, 1_500).build()
            live -> DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 50_000, 1_000, 2_000).build()
            st.buffer == 0 -> DefaultLoadControl.Builder().setBufferDurationsMs(2_000, 15_000, 1_000, 2_000).build()
            else -> DefaultLoadControl()
        }
        // FFmpeg renderers are used for formats the device's own decoders cannot handle (e.g. DTS)
        val renderers = (if (live) LiveRenderers(ctx) else DefaultRenderersFactory(ctx))
            .setEnableDecoderFallback(st.decoderFallback)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        // Lenient TS parsing: many IPTV streams start without a clean keyframe
        val extractors = DefaultExtractorsFactory()
            .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS)
            .setTsExtractorTimestampSearchBytes(TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES * 3)
            .setConstantBitrateSeekingEnabled(true)
        val p = ExoPlayer.Builder(ctx, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx, http), extractors))
            .setLoadControl(load)
            .setSeekBackIncrementMs(st.seekBack * 1000L)
            .setSeekForwardIncrementMs(st.seekFwd * 1000L)
            .build()
        if (st.preferSurround) {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setPreferredAudioMimeTypes(MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_DTS).build()
        }
        return p
    }

    /** Live URL in the format chosen in the settings (TS or HLS for Xtream) */
    fun liveUrl(url: String): String {
        if (Repo.store.liveHls && Repo.store.active()?.type == "xtream" && url.contains("/live/") && url.endsWith(".ts"))
            return url.removeSuffix(".ts") + ".m3u8"
        return url
    }

    /** forceHls: null = guess from the URL, true/false = forced (used when retrying) */
    fun item(url: String, forceHls: Boolean? = null, start: Long = 0): androidx.media3.common.MediaItem {
        val b = androidx.media3.common.MediaItem.Builder().setUri(url)
        val hls = forceHls ?: (url.contains(".m3u8", true) || url.contains("type=m3u8", true) || url.contains("/hls/", true))
        if (hls) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        return b.build()
    }

    /** The format was not recognised: maybe the server sent HLS where a TS file was expected (or vice versa) */
    fun isFormatProblem(e: androidx.media3.common.PlaybackException) =
        e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
            e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
            e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED

    /** Short, understandable reason (German) */
    fun errorText(e: androidx.media3.common.PlaybackException): String {
        var c: Throwable? = e
        while (c != null) {
            if (c is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                return when (c.responseCode) {
                    401, 403 -> "Zugriff verweigert (HTTP ${c.responseCode}) – Abo abgelaufen oder zu viele Geräte gleichzeitig"
                    404 -> "Sender/Film beim Anbieter nicht gefunden (HTTP 404)"
                    in 500..599 -> "Server des Anbieters hat ein Problem (HTTP ${c.responseCode})"
                    else -> "Server antwortet mit HTTP ${c.responseCode}"
                }
            }
            c = c.cause
        }
        return when (e.errorCode) {
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "Keine Verbindung zum Server"
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Server antwortet nicht (Zeitüberschreitung)"
            androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "Unbekanntes Stream-Format"
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED -> "Bild oder Ton kann auf diesem Gerät nicht dekodiert werden"
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> "Format wird von diesem Gerät nicht unterstützt"
            androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED -> "Tonausgabe fehlgeschlagen"
            else -> "Wiedergabefehler"
        } + " (${e.errorCodeName.removePrefix("ERROR_CODE_")})"
    }
}

/**
 * Automatic frame rate (AFR): switches the TV to the refresh rate of the video (e.g. 50 Hz for European channels),
 * which removes judder. Only used when enabled in the settings.
 */
class Afr(private val act: Activity) : Player.Listener {
    private var applied = 0f

    override fun onTracksChanged(tracks: Tracks) {
        if (!Repo.store.afr) return
        val f: Format = tracks.groups.firstOrNull { it.type == MC.TRACK_TYPE_VIDEO && it.isSelected }
            ?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) } } ?: return
        val fps = f.frameRate
        if (fps <= 0f || abs(fps - applied) < 0.01f) return
        apply(fps)
    }

    private fun apply(fps: Float) {
        if (Build.VERSION.SDK_INT < 23) return
        val display: Display = act.windowManager.defaultDisplay
        val cur = display.mode
        // same resolution, refresh rate that is a whole multiple of the video frame rate (25 -> 50, 23.976 -> 23.976/47.95 ...)
        val best = display.supportedModes
            .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .minByOrNull { m ->
                val ratio = m.refreshRate / fps
                val err = abs(ratio - ratio.roundToInt())
                if (ratio.roundToInt() < 1) 99f else err * 10 + ratio.roundToInt() * 0.01f
            } ?: return
        val ratio = best.refreshRate / fps
        if (abs(ratio - ratio.roundToInt()) > 0.02f) return
        applied = fps
        val lp = act.window.attributes
        if (lp.preferredDisplayModeId != best.modeId) {
            lp.preferredDisplayModeId = best.modeId
            act.window.attributes = lp
        }
    }

    fun reset() {
        if (Build.VERSION.SDK_INT < 23 || applied == 0f) return
        val lp = act.window.attributes
        lp.preferredDisplayModeId = 0
        act.window.attributes = lp
        applied = 0f
    }
}
