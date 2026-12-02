package com.kerim.tivi.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import kotlin.math.cos
import kotlin.math.sin

/** Simple white line icons, drawn in code so they always look identical and crisp */
class LineIcon(private val kind: String, private val color: Int = Color.WHITE) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun draw(c: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()).toFloat()
        val ox = b.left + (b.width() - s) / 2f
        val oy = b.top + (b.height() - s) / 2f
        val col = tint?.getColorForState(state, color) ?: color
        p.color = col; fill.color = col
        p.strokeWidth = s * 0.08f
        fun x(v: Float) = ox + v * s
        fun y(v: Float) = oy + v * s
        when (kind) {
            "search" -> {
                c.drawCircle(x(0.42f), y(0.42f), s * 0.24f, p)
                c.drawLine(x(0.60f), y(0.60f), x(0.84f), y(0.84f), p)
            }
            "tv" -> {
                c.drawRoundRect(RectF(x(0.10f), y(0.20f), x(0.90f), y(0.72f)), s * 0.07f, s * 0.07f, p)
                c.drawLine(x(0.34f), y(0.86f), x(0.66f), y(0.86f), p)
            }
            "movie" -> {
                c.drawRoundRect(RectF(x(0.12f), y(0.34f), x(0.88f), y(0.86f)), s * 0.05f, s * 0.05f, p)
                val path = Path().apply { moveTo(x(0.12f), y(0.34f)); lineTo(x(0.84f), y(0.14f)) }
                c.drawPath(path, p)
                c.drawLine(x(0.36f), y(0.28f), x(0.30f), y(0.16f) + s * 0.08f, p)
                c.drawLine(x(0.60f), y(0.21f), x(0.54f), y(0.10f) + s * 0.08f, p)
            }
            "series" -> {
                c.drawRoundRect(RectF(x(0.10f), y(0.30f), x(0.78f), y(0.86f)), s * 0.05f, s * 0.05f, p)
                c.drawLine(x(0.24f), y(0.16f), x(0.90f), y(0.16f), p)
                c.drawLine(x(0.90f), y(0.16f), x(0.90f), y(0.70f), p)
                val t = Path().apply { moveTo(x(0.36f), y(0.45f)); lineTo(x(0.36f), y(0.71f)); lineTo(x(0.57f), y(0.58f)); close() }
                c.drawPath(t, fill)
            }
            "continue" -> {
                c.drawCircle(x(0.5f), y(0.5f), s * 0.38f, p)
                val t = Path().apply { moveTo(x(0.42f), y(0.34f)); lineTo(x(0.42f), y(0.66f)); lineTo(x(0.68f), y(0.5f)); close() }
                c.drawPath(t, fill)
            }
            "settings" -> {
                c.drawCircle(x(0.5f), y(0.5f), s * 0.14f, p)
                c.drawCircle(x(0.5f), y(0.5f), s * 0.28f, p)
                for (i in 0 until 8) {
                    val a = Math.PI * 2 * i / 8
                    c.drawLine(x(0.5f + 0.30f * cos(a).toFloat()), y(0.5f + 0.30f * sin(a).toFloat()),
                        x(0.5f + 0.40f * cos(a).toFloat()), y(0.5f + 0.40f * sin(a).toFloat()), p)
                }
            }
            "star" -> {
                val path = Path()
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) 0.40f else 0.17f
                    val a = -Math.PI / 2 + Math.PI * i / 5
                    val px = x(0.5f + r * cos(a).toFloat()); val py = y(0.53f + r * sin(a).toFloat())
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close(); c.drawPath(path, p)
            }
            "starFilled" -> {
                val path = Path()
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) 0.40f else 0.17f
                    val a = -Math.PI / 2 + Math.PI * i / 5
                    val px = x(0.5f + r * cos(a).toFloat()); val py = y(0.53f + r * sin(a).toFloat())
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close(); c.drawPath(path, fill)
            }
            "play" -> {
                val t = Path().apply { moveTo(x(0.30f), y(0.20f)); lineTo(x(0.30f), y(0.80f)); lineTo(x(0.80f), y(0.5f)); close() }
                c.drawPath(t, fill)
            }
            "bookmark" -> {
                val path = Path().apply {
                    moveTo(x(0.26f), y(0.12f)); lineTo(x(0.74f), y(0.12f)); lineTo(x(0.74f), y(0.88f))
                    lineTo(x(0.5f), y(0.68f)); lineTo(x(0.26f), y(0.88f)); close()
                }
                c.drawPath(path, p)
            }
            "list" -> {
                for (k in 0..2) {
                    val yy = 0.28f + k * 0.22f
                    c.drawCircle(x(0.18f), y(yy), s * 0.04f, fill)
                    c.drawLine(x(0.32f), y(yy), x(0.86f), y(yy), p)
                }
            }
            "guide" -> {
                c.drawRoundRect(RectF(x(0.12f), y(0.18f), x(0.88f), y(0.84f)), s * 0.06f, s * 0.06f, p)
                c.drawLine(x(0.12f), y(0.38f), x(0.88f), y(0.38f), p)
                c.drawLine(x(0.40f), y(0.38f), x(0.40f), y(0.84f), p)
                c.drawLine(x(0.40f), y(0.61f), x(0.88f), y(0.61f), p)
            }
            "eye" -> {
                c.drawOval(RectF(x(0.08f), y(0.28f), x(0.92f), y(0.72f)), p)
                c.drawCircle(x(0.5f), y(0.5f), s * 0.12f, fill)
            }
            "remote" -> {
                c.drawRoundRect(RectF(x(0.30f), y(0.08f), x(0.70f), y(0.92f)), s * 0.12f, s * 0.12f, p)
                c.drawCircle(x(0.5f), y(0.30f), s * 0.08f, p)
                c.drawCircle(x(0.42f), y(0.55f), s * 0.03f, fill); c.drawCircle(x(0.58f), y(0.55f), s * 0.03f, fill)
                c.drawCircle(x(0.42f), y(0.70f), s * 0.03f, fill); c.drawCircle(x(0.58f), y(0.70f), s * 0.03f, fill)
            }
            "more" -> {
                for (k in 0..2) c.drawCircle(x(0.22f + k * 0.28f), y(0.5f), s * 0.07f, fill)
            }
            "info" -> {
                c.drawCircle(x(0.5f), y(0.5f), s * 0.38f, p)
                c.drawLine(x(0.5f), y(0.46f), x(0.5f), y(0.70f), p)
                c.drawCircle(x(0.5f), y(0.32f), s * 0.04f, fill)
            }
            "check" -> {
                val path = Path().apply { moveTo(x(0.18f), y(0.52f)); lineTo(x(0.42f), y(0.74f)); lineTo(x(0.84f), y(0.28f)) }
                c.drawPath(path, p)
            }
            "rew", "ff" -> {
                val dir = if (kind == "ff") 1f else -1f
                for (k in 0..1) {
                    val cx = 0.5f + dir * (k * 0.24f - 0.12f)
                    val t = Path().apply {
                        moveTo(x(cx - dir * 0.14f), y(0.28f)); lineTo(x(cx - dir * 0.14f), y(0.72f)); lineTo(x(cx + dir * 0.14f), y(0.5f)); close()
                    }
                    c.drawPath(t, fill)
                }
            }
            "pause" -> {
                c.drawRoundRect(RectF(x(0.28f), y(0.22f), x(0.42f), y(0.78f)), s * 0.03f, s * 0.03f, fill)
                c.drawRoundRect(RectF(x(0.58f), y(0.22f), x(0.72f), y(0.78f)), s * 0.03f, s * 0.03f, fill)
            }
            "restart" -> {
                c.drawArc(RectF(x(0.18f), y(0.18f), x(0.82f), y(0.82f)), -60f, 300f, false, p)
                val t = Path().apply { moveTo(x(0.62f), y(0.08f)); lineTo(x(0.80f), y(0.24f)); lineTo(x(0.58f), y(0.32f)); close() }
                c.drawPath(t, fill)
            }
            "down" -> {
                val path = Path().apply { moveTo(x(0.25f), y(0.38f)); lineTo(x(0.5f), y(0.62f)); lineTo(x(0.75f), y(0.38f)) }
                c.drawPath(path, p)
            }
            "lock" -> {
                c.drawRoundRect(RectF(x(0.20f), y(0.44f), x(0.80f), y(0.88f)), s * 0.06f, s * 0.06f, p)
                c.drawArc(RectF(x(0.32f), y(0.14f), x(0.68f), y(0.62f)), 180f, 180f, false, p)
            }
            "rec" -> {
                c.drawRoundRect(RectF(x(0.08f), y(0.24f), x(0.92f), y(0.76f)), s * 0.08f, s * 0.08f, p)
                c.drawCircle(x(0.5f), y(0.5f), s * 0.11f, fill)
            }
            "grid" -> {
                c.drawRoundRect(RectF(x(0.12f), y(0.12f), x(0.46f), y(0.46f)), s * 0.05f, s * 0.05f, p)
                c.drawRoundRect(RectF(x(0.54f), y(0.12f), x(0.88f), y(0.46f)), s * 0.05f, s * 0.05f, p)
                c.drawRoundRect(RectF(x(0.12f), y(0.54f), x(0.46f), y(0.88f)), s * 0.05f, s * 0.05f, p)
                c.drawRoundRect(RectF(x(0.54f), y(0.54f), x(0.88f), y(0.88f)), s * 0.05f, s * 0.05f, p)
            }
            "video" -> {
                c.drawRoundRect(RectF(x(0.08f), y(0.28f), x(0.66f), y(0.72f)), s * 0.06f, s * 0.06f, p)
                val t = Path().apply { moveTo(x(0.70f), y(0.44f)); lineTo(x(0.92f), y(0.30f)); lineTo(x(0.92f), y(0.70f)); lineTo(x(0.70f), y(0.56f)); close() }
                c.drawPath(t, p)
            }
            "audio" -> {
                val t = Path().apply { moveTo(x(0.12f), y(0.40f)); lineTo(x(0.28f), y(0.40f)); lineTo(x(0.48f), y(0.22f)); lineTo(x(0.48f), y(0.78f)); lineTo(x(0.28f), y(0.60f)); lineTo(x(0.12f), y(0.60f)); close() }
                c.drawPath(t, p)
                c.drawArc(RectF(x(0.46f), y(0.32f), x(0.70f), y(0.68f)), -50f, 100f, false, p)
                c.drawArc(RectF(x(0.46f), y(0.18f), x(0.88f), y(0.82f)), -50f, 100f, false, p)
            }
            "subs" -> {
                c.drawRoundRect(RectF(x(0.08f), y(0.22f), x(0.92f), y(0.78f)), s * 0.08f, s * 0.08f, p)
                c.drawLine(x(0.22f), y(0.52f), x(0.44f), y(0.52f), p); c.drawLine(x(0.54f), y(0.52f), x(0.78f), y(0.52f), p)
                c.drawLine(x(0.22f), y(0.65f), x(0.62f), y(0.65f), p)
            }
            "aspect" -> {
                c.drawRoundRect(RectF(x(0.08f), y(0.22f), x(0.92f), y(0.78f)), s * 0.06f, s * 0.06f, p)
                c.drawLine(x(0.22f), y(0.36f), x(0.22f), y(0.46f), p); c.drawLine(x(0.22f), y(0.36f), x(0.32f), y(0.36f), p)
                c.drawLine(x(0.78f), y(0.64f), x(0.78f), y(0.54f), p); c.drawLine(x(0.78f), y(0.64f), x(0.68f), y(0.64f), p)
            }
            "external" -> {
                c.drawRoundRect(RectF(x(0.12f), y(0.22f), x(0.78f), y(0.88f)), s * 0.06f, s * 0.06f, p)
                c.drawLine(x(0.50f), y(0.50f), x(0.88f), y(0.12f), p)
                c.drawLine(x(0.62f), y(0.12f), x(0.88f), y(0.12f), p); c.drawLine(x(0.88f), y(0.12f), x(0.88f), y(0.38f), p)
            }
            "trailer" -> {
                c.drawRoundRect(RectF(x(0.10f), y(0.20f), x(0.90f), y(0.80f)), s * 0.08f, s * 0.08f, p)
                val t = Path().apply { moveTo(x(0.42f), y(0.36f)); lineTo(x(0.42f), y(0.64f)); lineTo(x(0.64f), y(0.5f)); close() }
                c.drawPath(t, fill)
            }
            "radio", "radioOn" -> {
                c.drawCircle(x(0.5f), y(0.5f), s * 0.38f, p)
                if (kind == "radioOn") c.drawCircle(x(0.5f), y(0.5f), s * 0.20f, fill)
            }
            "history" -> {
                c.drawArc(RectF(x(0.14f), y(0.14f), x(0.86f), y(0.86f)), 200f, 300f, false, p)
                val t = Path().apply { moveTo(x(0.06f), y(0.36f)); lineTo(x(0.30f), y(0.36f)); lineTo(x(0.16f), y(0.56f)); close() }
                c.drawPath(t, fill)
                c.drawLine(x(0.5f), y(0.32f), x(0.5f), y(0.52f), p); c.drawLine(x(0.5f), y(0.52f), x(0.64f), y(0.62f), p)
            }
            "sync" -> {
                // ◂ • ▸ : audio delay
                c.drawPath(Path().apply { moveTo(x(0.08f), y(0.5f)); lineTo(x(0.30f), y(0.32f)); lineTo(x(0.30f), y(0.68f)); close() }, fill)
                c.drawPath(Path().apply { moveTo(x(0.92f), y(0.5f)); lineTo(x(0.70f), y(0.32f)); lineTo(x(0.70f), y(0.68f)); close() }, fill)
                c.drawCircle(x(0.5f), y(0.5f), s * 0.09f, fill)
            }
            "timer" -> {
                // stopwatch, crossed out: sleep timer
                c.drawCircle(x(0.5f), y(0.56f), s * 0.32f, p)
                c.drawLine(x(0.42f), y(0.12f), x(0.58f), y(0.12f), p)
                c.drawLine(x(0.5f), y(0.12f), x(0.5f), y(0.24f), p)
                c.drawLine(x(0.5f), y(0.56f), x(0.5f), y(0.38f), p)
                c.drawLine(x(0.16f), y(0.18f), x(0.84f), y(0.90f), p)
            }
            "mic" -> {
                c.drawRoundRect(RectF(x(0.38f), y(0.12f), x(0.62f), y(0.58f)), s * 0.12f, s * 0.12f, fill)
                c.drawArc(RectF(x(0.26f), y(0.30f), x(0.74f), y(0.70f)), 0f, 180f, false, p)
                c.drawLine(x(0.5f), y(0.70f), x(0.5f), y(0.86f), p)
            }
            "trash" -> {
                c.drawRect(RectF(x(0.26f), y(0.30f), x(0.74f), y(0.88f)), fill)
                c.drawRect(RectF(x(0.20f), y(0.18f), x(0.80f), y(0.26f)), fill)
                c.drawRect(RectF(x(0.40f), y(0.10f), x(0.60f), y(0.18f)), fill)
            }
            "plus" -> {
                c.drawLine(x(0.5f), y(0.16f), x(0.5f), y(0.84f), p); c.drawLine(x(0.16f), y(0.5f), x(0.84f), y(0.5f), p)
            }
            "back" -> {
                c.drawLine(x(0.18f), y(0.5f), x(0.84f), y(0.5f), p)
                c.drawLine(x(0.18f), y(0.5f), x(0.44f), y(0.24f), p)
                c.drawLine(x(0.18f), y(0.5f), x(0.44f), y(0.76f), p)
            }
            "close" -> {
                c.drawLine(x(0.22f), y(0.22f), x(0.78f), y(0.78f), p); c.drawLine(x(0.78f), y(0.22f), x(0.22f), y(0.78f), p)
            }
            "chevron" -> {
                c.drawLine(x(0.38f), y(0.2f), x(0.66f), y(0.5f), p); c.drawLine(x(0.66f), y(0.5f), x(0.38f), y(0.8f), p)
            }
            "dropdown" -> {
                c.drawLine(x(0.24f), y(0.38f), x(0.5f), y(0.64f), p); c.drawLine(x(0.5f), y(0.64f), x(0.76f), y(0.38f), p)
            }
            "next" -> {
                val t = Path().apply { moveTo(x(0.2f), y(0.24f)); lineTo(x(0.2f), y(0.76f)); lineTo(x(0.62f), y(0.5f)); close() }
                c.drawPath(t, fill)
                c.drawLine(x(0.76f), y(0.24f), x(0.76f), y(0.76f), p)
            }
            "fullscreen" -> {
                c.drawLine(x(0.16f), y(0.16f), x(0.4f), y(0.16f), p); c.drawLine(x(0.16f), y(0.16f), x(0.16f), y(0.4f), p)
                c.drawLine(x(0.84f), y(0.16f), x(0.6f), y(0.16f), p); c.drawLine(x(0.84f), y(0.16f), x(0.84f), y(0.4f), p)
                c.drawLine(x(0.16f), y(0.84f), x(0.4f), y(0.84f), p); c.drawLine(x(0.16f), y(0.84f), x(0.16f), y(0.6f), p)
                c.drawLine(x(0.84f), y(0.84f), x(0.6f), y(0.84f), p); c.drawLine(x(0.84f), y(0.84f), x(0.84f), y(0.6f), p)
            }
        }
    }

    private var tint: android.content.res.ColorStateList? = null
    override fun setTintList(t: android.content.res.ColorStateList?) { tint = t; invalidateSelf() }
    override fun isStateful(): Boolean = tint?.isStateful == true
    override fun onStateChange(state: IntArray): Boolean { invalidateSelf(); return true }

    override fun setAlpha(alpha: Int) { p.alpha = alpha; fill.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { p.colorFilter = colorFilter; fill.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}


/** Small on/off switch like on Android TV: track with a round knob */
class SwitchDrawable(ctx: android.content.Context, private val on: Boolean) : android.graphics.drawable.Drawable() {
    private val d = ctx.resources.displayMetrics.density
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: android.graphics.Canvas) {
        val b = bounds
        val h = b.height().toFloat(); val w = b.width().toFloat()
        val th = h * 0.55f; val top = b.top + (h - th) / 2
        paint.color = if (on) android.graphics.Color.parseColor("#802196F3") else android.graphics.Color.parseColor("#5A6266")
        c.drawRoundRect(b.left + h * 0.2f, top, b.left + w - h * 0.2f, top + th, th / 2, th / 2, paint)
        val r = h / 2 - d
        val cx = if (on) b.left + w - r - d else b.left + r + d
        paint.color = if (on) android.graphics.Color.parseColor("#2196F3") else android.graphics.Color.parseColor("#BDBDBD")
        c.drawCircle(cx, b.top + h / 2, r, paint)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
