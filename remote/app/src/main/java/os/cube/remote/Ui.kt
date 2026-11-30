package os.cube.remote

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import os.cube.design.DotFont
import os.cube.design.FieldDrawable
import os.cube.design.Motion
import os.cube.design.PlateDrawable
import os.cube.design.Tokens
import os.cube.design.Type
import os.cube.design.phoneUnit
import os.cube.design.text
import kotlin.math.roundToInt

fun Context.dp(v: Number): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).roundToInt()

/** Haptics gated by SDK level (§5.6). The double pulse is reserved for errors. */
object Haptic {
    fun tick(v: View) = v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    fun key(v: View) = v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    fun back(v: View) = v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    fun confirm(v: View) = v.performHapticFeedback(
        if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
    fun reject(v: View) = v.performHapticFeedback(
        if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)
}

/** One round dot per lit cell of [s] (5×7 DOT font), starting at (x, y). */
internal fun dotPoints(s: String, x: Float, y: Float, pitch: Float, out: ArrayList<Float>) {
    var cx = x; val half = pitch / 2
    for (ch in s) {
        val g = DotFont.glyph(ch)
        for (r in 0 until 7) for (c in g[r].indices) if (g[r][c] == '#') { out += cx + c * pitch + half; out += y + r * pitch + half }
        cx += (g[0].length + 1) * pitch
    }
}

/**
 * BLOCK / SIGNAL phone key: a flat rectangle (radius 0). At rest [fill] (PLATE by default) with
 * [ink] content; pressed: INK fill, ON_INK content, scale 0.96. [live] (mic recording): RED fill,
 * ON_RED content. [fill] = 0 draws no plate (keys sitting on the header block).
 */
class PressButton(
    c: Context, glyph: Int?, label: String? = null, desc: String? = null,
    iconDp: Int = 24, private val fill: Int = Tokens.PLATE, private val ink: Int = Tokens.INK,
    private val haptic: (View) -> Boolean = Haptic::key, private val action: () -> Unit,
) : LinearLayout(c) {
    private val restBg = PlateDrawable(fill)
    private val downBg = PlateDrawable(Tokens.INK)
    private val liveBg = PlateDrawable(Tokens.RED)
    private val img = glyph?.let { ImageView(c).apply { setImageResource(it) } }
    private val txt = label?.let { c.text(it, Type.P_LABEL, ink, c.phoneUnit()) }
    private var down = false
    var live = false; set(v) { if (field != v) { field = v; paint() } }
    var dim = false; set(v) { if (field != v) { field = v; paint() } }

    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER
        img?.let { addView(it, LayoutParams(c.dp(iconDp), c.dp(iconDp))) }
        txt?.let { addView(it, LayoutParams(-2, -2).apply { if (img != null) leftMargin = c.dp(8) }) }
        contentDescription = desc ?: label
        isClickable = true
        paint()
    }

    private fun paint() {
        background = when { down -> downBg; live -> liveBg; else -> restBg }
        val c = when { down -> Tokens.ON_INK; live -> Tokens.ON_RED; dim -> Tokens.INK_3; else -> ink }
        img?.setColorFilter(c); txt?.setTextColor(c)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                down = true; paint(); haptic(this)
                animate().scaleX(0.96f).scaleY(0.96f).setDuration(Motion.PRESS_DOWN).setInterpolator(Motion.EASE).start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                down = false; paint()
                animate().scaleX(1f).scaleY(1f).setDuration(Motion.PRESS_UP).setInterpolator(Motion.EASE).start()
                val inside = e.x >= 0 && e.y >= 0 && e.x <= width && e.y <= height
                if (e.actionMasked == MotionEvent.ACTION_UP && inside) action()
            }
        }
        return true
    }

    fun setLabel(s: String) { if (txt != null && txt.text.toString() != s) txt.text = s }

    override fun performClick(): Boolean { super.performClick(); action(); return true }
}

/**
 * App shortcut chip: a PLATE panel with a small square in the app's own colour and a mono caps
 * label. Pressed: the whole chip fills with the app colour, content BLACK. Without [color]
 * (a tool chip such as the keyboard) it shows [glyph] instead and presses to INK / ON_INK.
 */
class AppChip(c: Context, label: String, private val color: Int?, glyph: Int? = null, private val action: () -> Unit) : LinearLayout(c) {
    private val rest = PlateDrawable(Tokens.PLATE)
    private val down = PlateDrawable(color ?: Tokens.INK)
    private val square = View(c)
    private val icon = glyph?.let { ImageView(c).apply { setImageResource(it) } }
    private val txt = c.text(label, Type.P_MICRO, Tokens.INK_2, c.phoneUnit())
    private var pressed = false

    init {
        orientation = VERTICAL; isClickable = true
        val p = c.dp(7); setPadding(p, p, p, p)
        if (icon != null) addView(icon, LayoutParams(c.dp(14), c.dp(14)))
        else addView(square, LayoutParams(c.dp(10), c.dp(10)))
        addView(View(c), LayoutParams(1, 0, 1f))
        addView(txt, LayoutParams(-1, -2))
        contentDescription = label
        paint()
    }

    private fun paint() {
        background = if (pressed) down else rest
        val on = if (color != null) Tokens.BLACK else Tokens.ON_INK
        square.setBackgroundColor(if (pressed) on else (color ?: Tokens.INK_2))
        icon?.setColorFilter(if (pressed) on else Tokens.INK_2)
        txt.setTextColor(if (pressed) on else Tokens.INK_2)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressed = true; paint(); Haptic.key(this) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pressed = false; paint()
                val inside = e.x >= 0 && e.y >= 0 && e.x <= width && e.y <= height
                if (e.actionMasked == MotionEvent.ACTION_UP && inside) action()
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); action(); return true }
}

/** A row of flat segments: [lit] of [count] in [on], the rest in [off]. Centred band of [barDp]. */
class SegMeter(c: Context, private val count: Int, private val barDp: Int, private val insetDp: Int = 0) : View(c) {
    var lit = 0; set(v) { if (field != v) { field = v; invalidate() } }
    var on = Tokens.INK; set(v) { if (field != v) { field = v; invalidate() } }
    var off = Tokens.PLATE_2; set(v) { if (field != v) { field = v; invalidate() } }
    /** false: draw nothing (the value is not known yet). */
    var known = true; set(v) { if (field != v) { field = v; invalidate() } }
    private val p = Paint()
    private val gap = c.dp(3).toFloat()

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(
        MeasureSpec.getSize(w), if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else context.dp(barDp))

    override fun onDraw(cv: Canvas) {
        if (!known) return
        val inset = context.dp(insetDp).toFloat()
        val w = (width - 2 * inset - (count - 1) * gap) / count
        if (w <= 0f) return
        val bh = context.dp(barDp).toFloat().coerceAtMost(height.toFloat())
        val top = (height - bh) / 2f
        for (i in 0 until count) {
            p.color = if (i < lit) on else off
            val x = inset + i * (w + gap)
            cv.drawRect(x, top, x + w, top + bh, p)
        }
    }
}

/**
 * The header block: the screen's SIGNAL (ACCENT fill, ON_ACCENT content). A mono micro line
 * (connection state), the device name in the display face, and a mono «СЕЙЧАС · APP» line with
 * the app's colour square. While something is live (mic, keyboard, link lost) the block turns
 * RED with ON_RED content. [flash] writes the bottom line for 2.4 s.
 */
class Header(c: Context, menu: Int, onMenu: () -> Unit) : LinearLayout(c) {
    private val u = c.phoneUnit()
    private val topLine = c.text("", Type.P_MICRO, Tokens.ON_ACCENT, u)
    private val name = c.text("", Type.P_HEAD, Tokens.ON_ACCENT, u).apply { isSingleLine = false; maxLines = 2 }
    private val nowSquare = View(c)
    private val now = c.text("", Type.P_MICRO, Tokens.ON_ACCENT, u)
    private val level = SegMeter(c, 5, 8)
    private val nowRow = LinearLayout(c).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val menuButton = PressButton(c, menu, desc = "Меню", iconDp = 22, fill = 0, ink = Tokens.ON_ACCENT, action = onMenu)
    private var flashTok: String? = null
    private val unflash = Runnable { flashTok = null; apply() }

    private var sTop = ""; private var sName = ""; private var sNow = ""; private var sColor = 0
    private var sLive = false; private var sEcho = false; private var sMeter = -1
    private var appliedEcho: Boolean? = null

    init {
        orientation = VERTICAL
        setPadding(c.dp(12), c.dp(6), c.dp(6), c.dp(12))
        addView(LinearLayout(c).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(topLine, LayoutParams(0, -2, 1f))
            addView(menuButton, LayoutParams(c.dp(40), c.dp(40)))
        }, LayoutParams(-1, -2))
        addView(name, LayoutParams(-1, -2).apply { topMargin = c.dp(2); rightMargin = c.dp(6) })
        nowRow.addView(nowSquare, LayoutParams(c.dp(8), c.dp(8)).apply { rightMargin = c.dp(8) })
        nowRow.addView(now, LayoutParams(0, -2, 1f))
        nowRow.addView(level, LayoutParams(c.dp(96), c.dp(10)))
        addView(nowRow, LayoutParams(-1, c.dp(16)).apply { topMargin = c.dp(12); rightMargin = c.dp(6) })
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        apply()
    }

    /** [nowColor] 0 = no square; [meter] ≥ 0 draws a 5-segment level instead of the bottom text. */
    fun show(top: String, name: String, now: String, nowColor: Int, live: Boolean, echo: Boolean = false, meter: Int = -1) {
        if (top == sTop && name == sName && now == sNow && nowColor == sColor && live == sLive && echo == sEcho && meter == sMeter) return
        sTop = top; sName = name; sNow = now; sColor = nowColor; sLive = live; sEcho = echo; sMeter = meter
        apply()
    }

    fun flash(token: String) { flashTok = token; removeCallbacks(unflash); postDelayed(unflash, 2400); apply() }

    override fun onDetachedFromWindow() { removeCallbacks(unflash); super.onDetachedFromWindow() }

    private fun apply() {
        val ink = if (sLive) Tokens.ON_RED else Tokens.ON_ACCENT
        setBackgroundColor(if (sLive) Tokens.RED else Tokens.ACCENT)
        topLine.text = sTop; topLine.setTextColor(ink)
        name.text = sName; name.setTextColor(ink)
        // the typing echo keeps its tail on one line; a device name may wrap to two
        // (setSingleLine always relayouts: only touch it when the mode flips)
        if (sEcho != appliedEcho) {
            appliedEcho = sEcho
            if (sEcho) { name.isSingleLine = true; name.ellipsize = TextUtils.TruncateAt.START }
            else { name.isSingleLine = false; name.maxLines = 2; name.ellipsize = TextUtils.TruncateAt.END }
        }
        val f = if (sLive) null else flashTok
        val bottom = f ?: sNow
        now.text = bottom; now.setTextColor(ink)
        nowSquare.setBackgroundColor(sColor)
        nowSquare.visibility = if (f == null && sColor != 0 && bottom.isNotEmpty()) VISIBLE else GONE
        level.visibility = if (sMeter >= 0) VISIBLE else GONE
        level.lit = sMeter.coerceAtLeast(0); level.on = ink; level.off = (ink and 0x00FFFFFF) or (0x40 shl 24)
        nowRow.visibility = if (bottom.isNotEmpty() || sMeter >= 0) VISIBLE else INVISIBLE
        menuButton.visibility = if (sLive) INVISIBLE else VISIBLE
        contentDescription = listOf(sTop, sName, bottom).filter { it.isNotBlank() }.joinToString(" · ")
    }

    companion object { const val ECHO = "› " }
}

/**
 * Pairing slots (§5.8): 6 flat plates (44×64 dp), the code in DOT, and the brand's red
 * underscore as the cursor in the active slot ([red] = this screen owns red).
 */
class CodeSlots(c: Context) : View(c) {
    var code = ""; set(v) { field = v; invalidate() }
    var red = true; set(v) { field = v; invalidate() }
    private val gap = c.dp(8)
    private val plates = Array(6) { PlateDrawable(Tokens.PLATE) }
    private val dots = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val bar = Paint()
    private var slotW = 0; private var slotH = 0; private var x0 = 0; private var pitch = 0f

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        slotW = minOf(context.dp(44), (width - 5 * gap) / 6)
        slotH = slotW * 64 / 44
        setMeasuredDimension(width, slotH)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        x0 = (w - (6 * slotW + 5 * gap)) / 2
        // DOT L on the phone is 10 dp; it is scaled to fit the 44 dp slot (7 dp pitch at full size)
        pitch = (slotW * 7f / 44f).roundToInt().toFloat().coerceAtLeast(3f)
        dots.strokeWidth = minOf((pitch * 5f / 7f).roundToInt().toFloat(), pitch - 2f)
        plates.forEachIndexed { i, p -> val l = x0 + i * (slotW + gap); p.setBounds(l, 0, l + slotW, slotH) }
    }

    override fun onDraw(cv: Canvas) {
        dots.color = Tokens.INK
        val l = ArrayList<Float>(64)
        for (i in 0 until 6) {
            plates[i].draw(cv)
            val left = x0 + i * (slotW + gap)
            code.getOrNull(i)?.let { ch ->
                l.clear()
                dotPoints(ch.toString(), left + (slotW - 5 * pitch) / 2f, (slotH - 7 * pitch) / 2f - context.dp(2), pitch, l)
                cv.drawPoints(l.toFloatArray(), dots)
            }
            if (i == code.length) {
                bar.color = if (red) Tokens.RED else Tokens.INK
                val bw = context.dp(24).coerceAtMost(slotW - 8); val bx = left + (slotW - bw) / 2f
                cv.drawRect(bx, slotH - context.dp(7f).toFloat(), bx + bw, slotH - context.dp(3f).toFloat(), bar)
            }
        }
    }
}

/**
 * The phone background: the shared field — flat graphite BG with two small registration crosses
 * in the top corners (no ghost glyph, no dither band), laid out on a box about as tall as the
 * screen is wide and anchored to the top.
 */
class PhoneField(c: Context, ghost: String) : Drawable() {
    private val inner = FieldDrawable(ghost, band = 0f, cell = c.dp(2).toFloat())

    override fun onBoundsChange(b: Rect) {
        inner.setBounds(0, 0, b.width(), minOf(b.height(), (b.width() * 1.3f).roundToInt()))
    }

    override fun draw(cv: Canvas) {
        cv.drawColor(Tokens.BG)
        cv.save(); cv.translate(bounds.left.toFloat(), bounds.top.toFloat()); inner.draw(cv); cv.restore()
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(cf: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
}
