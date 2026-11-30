package os.cube.design

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.widget.TextView

/**
 * BLOCK / SIGNAL type: Sofia Sans Extra Condensed (900/700) for names, titles and the clock;
 * Geist for running text; Geist Mono caps for labels, numbers and states. Sizes are given in the caller's unit (TV grid px through Px, phone dp) and set in
 * pixels, so the system font scale never breaks fixed boxes (the phone clamps it ×1.15).
 */
object Faces {
    private lateinit var app: Context

    /** Remember the application context; each face is decoded on first use only. */
    fun init(c: Context) { if (!::app.isInitialized) app = c.applicationContext }

    private fun f(id: Int) = runCatching { app.resources.getFont(id) }.getOrDefault(Typeface.DEFAULT)

    val geist: Typeface by lazy { f(R.font.geist_regular) }
    val mono: Typeface by lazy { f(R.font.geistmono_regular) }
    val monoMedium: Typeface by lazy { f(R.font.geistmono_medium) }
    val display: Typeface by lazy { f(R.font.sofia_black) }
}

/** One text style: face, size and line height in units, tracking in em, caps. */
data class TextStyle(val face: () -> Typeface, val size: Float, val line: Float, val tracking: Float, val caps: Boolean)

object Type {
    // TV, grid px (§3)
    val MICRO = TextStyle({ Faces.monoMedium }, 18f, 24f, 0.06f, true)
    val LABEL = TextStyle({ Faces.monoMedium }, 22f, 28f, 0.04f, true)
    val BODY = TextStyle({ Faces.geist }, 24f, 32f, 0f, false)
    val TITLE = TextStyle({ Faces.display }, 38f, 38f, 0.005f, true)
    val SECTION = TextStyle({ Faces.display }, 96f, 88f, 0f, true)
    /** App block name, mini-row title. */
    val NAME = TextStyle({ Faces.display }, 32f, 32f, 0.01f, true)
    /** «Продолжить» headline. */
    val HEAD = TextStyle({ Faces.display }, 58f, 54f, 0f, true)
    /** The home clock. */
    val CLOCK = TextStyle({ Faces.display }, 190f, 166f, -0.01f, false)
    val P_NAME = NAME.copy(size = 18f, line = 18f)
    val P_HEAD = HEAD.copy(size = 34f, line = 32f)
    // phone, dp (§3)
    val P_MICRO = MICRO.copy(size = 12f, line = 16f)
    val P_LABEL = LABEL.copy(size = 14f, line = 18f)
    val P_BODY = BODY.copy(size = 16f, line = 22f)
    val P_TITLE = TITLE.copy(size = 24f, line = 24f)
    val P_SECTION = SECTION.copy(size = 48f, line = 46f)
}

/**
 * A single-line TextView in [style]. [unit] converts the style's numbers to pixels
 * (TV: Px.s, phone: density × min(fontScale, 1.15)).
 */
fun Context.text(s: String, style: TextStyle, color: Int, unit: Float): TextView = TextView(this).apply {
    typeface = style.face()
    setTextSize(TypedValue.COMPLEX_UNIT_PX, style.size * unit)
    letterSpacing = style.tracking
    setTextColor(color)
    includeFontPadding = false
    isSingleLine = true
    ellipsize = TextUtils.TruncateAt.END
    if (style.caps) isAllCaps = true
    fontFeatureSettings = "tnum"
    text = s
}

/** Phone text unit: density, with the user's font scale honoured up to ×1.15. */
fun Context.phoneUnit() = resources.displayMetrics.density * minOf(resources.configuration.fontScale, 1.15f)
