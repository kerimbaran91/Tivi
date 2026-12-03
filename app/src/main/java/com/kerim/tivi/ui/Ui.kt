package com.kerim.tivi.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.kerim.tivi.data.Playlist
import com.kerim.tivi.data.Repo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Same design language as TiviTV (current TiviMate look: neutral dark grey) */
object C {
    val bg = Color.parseColor("#131619")
    val panel = Color.parseColor("#232629")
    val panel2 = Color.parseColor("#333639")
    val line = Color.parseColor("#313336")
    val cell = Color.parseColor("#1B1E21")
    val txt = Color.parseColor("#FFFFFF")
    val mut = Color.parseColor("#A7A8A9")
    val dim = Color.parseColor("#6F7173")
    val acc = Color.parseColor("#2196F3")
    val focus = Color.parseColor("#E0E2E4")
    val focusTxt = Color.parseColor("#000000")
    val sel = Color.parseColor("#272A2D")
    val navSel = Color.parseColor("#36393B")
    val warn = Color.parseColor("#F0A03C")
    val bad = Color.parseColor("#E5534B")
    val ok = Color.parseColor("#4CAF50")
    val press = Color.parseColor("#33FFFFFF")
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

private val timeFmt = SimpleDateFormat("HH:mm", Locale.GERMANY)
fun hm(t: Long): String = timeFmt.format(Date(t))
private val dateFmt = SimpleDateFormat("dd.MM.yyyy", Locale.GERMANY)
fun dmy(t: Long): String = dateFmt.format(Date(t))

fun round(ctx: Context, color: Int, r: Int = 10): GradientDrawable =
    GradientDrawable().apply { setColor(color); cornerRadius = ctx.dpf(r.toFloat()) }

/** Touch background with ripple (rounded) */
fun ripple(ctx: Context, color: Int = Color.TRANSPARENT, r: Int = 10): Drawable {
    val mask = round(ctx, Color.WHITE, r)
    val content = if (color == Color.TRANSPARENT) null else round(ctx, color, r)
    return RippleDrawable(ColorStateList.valueOf(C.press), content, mask)
}

fun Context.tv(text: String = "", size: Float = 16f, color: Int = C.txt, bold: Boolean = false, lines: Int = 1): TextView =
    TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
    }

fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.progressBar(): ProgressBar =
    ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        progressTintList = ColorStateList.valueOf(C.acc)
        progressBackgroundTintList = ColorStateList.valueOf(C.line)
    }

fun Context.icon(kind: String, sizeDp: Int = 24, color: Int = Color.WHITE): ImageView = ImageView(this).apply {
    setImageDrawable(LineIcon(kind, color))
    layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
}

/** Big full-width button (primary = blue) */
fun Context.bigButton(text: String, iconKind: String?, primary: Boolean, onClick: () -> Unit): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        isClickable = true; isFocusable = true
        background = ripple(this@bigButton, if (primary) C.acc else C.panel2, 10)
        setPadding(dp(16), dp(13), dp(16), dp(13))
        if (iconKind != null) addView(icon(iconKind, 20), LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(10) })
        addView(tv(text, 16f, C.txt, true))
        setOnClickListener { onClick() }
    }

/** Round icon button for top bars */
fun Context.iconButton(kind: String, onClick: () -> Unit): FrameLayout = FrameLayout(this).apply {
    isClickable = true; isFocusable = true
    background = RippleDrawable(ColorStateList.valueOf(C.press), null,
        GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
    val i = ImageView(this@iconButton).apply { setImageDrawable(LineIcon(kind)) }
    addView(i, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
    setOnClickListener { onClick() }
}

/** Top bar: back arrow, title, optional actions on the right */
fun Activity.topBar(title: String, back: Boolean = true): Pair<LinearLayout, TextView> {
    val bar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(6), dp(8), dp(6))
        minimumHeight = dp(56)
    }
    if (back) bar.addView(iconButton("back") { finish() })
    val t = tv(title, 20f, C.txt, true).apply { setPadding(dp(if (back) 6 else 12), 0, 0, 0) }
    bar.addView(t, lp(0, WRAP, 1f))
    return bar to t
}

/** Expiry line of a playlist: text + colour */
fun expiryText(pl: Playlist?): Pair<String, Int> {
    if (pl == null) return "" to C.mut
    if (pl.type != "xtream") return "Ablaufdatum unbekannt" to C.dim
    val exp = Repo.store.accExp(pl.id)
    return when {
        exp < 0 -> "Ablaufdatum wird geladen…" to C.dim
        exp == 0L -> "Gültig: unbegrenzt" to C.mut
        exp < System.currentTimeMillis() -> "Abgelaufen am ${dmy(exp)}" to C.bad
        exp - System.currentTimeMillis() < 14 * 24 * 3600_000L -> "Gültig bis ${dmy(exp)}" to C.warn
        else -> "Gültig bis ${dmy(exp)}" to C.mut
    }
}

fun fmtN(n: Int): String = String.format(Locale.GERMANY, "%,d", n)

fun AppCompatActivity.toast(s: String, long: Boolean = false) =
    android.widget.Toast.makeText(this, s, if (long) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT).show()

/** Tablet = smallest screen side at least 600dp (about 7 inch and more) */
val Context.isTablet: Boolean get() = resources.configuration.smallestScreenWidthDp >= 600
val Context.isLandscape: Boolean get() = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
/** Poster columns: 3 on phones, more on wide screens */
val Context.posterCols: Int get() = if (!isTablet) 3 else (resources.configuration.screenWidthDp / 150).coerceIn(4, 8)
/** Side padding so lists are not stretched over a whole tablet (max ~720dp wide) */
fun Context.sidePad(base: Int = 16): Int {
    val w = resources.displayMetrics.widthPixels
    return maxOf(dp(base), (w - dp(720)) / 2)
}

fun View.gone(g: Boolean) { visibility = if (g) View.GONE else View.VISIBLE }
