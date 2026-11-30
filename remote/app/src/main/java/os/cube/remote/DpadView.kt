package os.cube.remote

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import os.cube.design.Faces
import os.cube.design.Tokens
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/**
 * The D-pad, BLOCK / SIGNAL: five separate square blocks on a 3×3 grid (corners empty, the
 * centre column/row 1.15× wider). ▲ ◀ ▶ ▼ sit on PLATE with INK triangles; OK is the screen's
 * signal — ACCENT fill with a display-face "OK" in ON_ACCENT. A pressed block fills INK, its
 * content turns ON_INK. The largest square that fits, at most 340 dp.
 * Tap a block for an arrow, hold to repeat; swipes on the pad also move, one step per ~48 dp.
 * Taps in the empty corners go to the arrow whose direction they lie in.
 */
class DpadView(c: Context, private val onKey: (Int) -> Boolean) : View(c) {
    companion object { const val UP = 19; const val DOWN = 20; const val LEFT = 21; const val RIGHT = 22; const val OK = 23 }

    private val fill = Paint()
    private val tri = Paint(Paint.ANTI_ALIAS_FLAG)
    private val okText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Faces.display; textAlign = Paint.Align.CENTER }
    private val path = Path()
    private val gap = c.dp(6).toFloat()
    private val rects = mapOf(UP to RectF(), DOWN to RectF(), LEFT to RectF(), RIGHT to RectF(), OK to RectF())
    private var pressed = 0
    private var downX = 0f; private var downY = 0f; private var moved = false
    private val step = c.dp(48)
    private var held = false
    // onKey false = not sent (no link): stop repeating, so the error buzzes once per gesture
    private val holdStart = Runnable { held = true; if (onKey(pressed)) { Haptic.tick(this); postDelayed(repeat, 130) } }
    private val repeat = object : Runnable { override fun run() { if (pressed in UP..RIGHT && onKey(pressed)) { Haptic.tick(this@DpadView); postDelayed(this, 130) } } }

    init { contentDescription = "D-pad" }

    override fun onMeasure(w: Int, h: Int) {
        val aw = MeasureSpec.getSize(w)
        val ah = if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else MeasureSpec.getSize(h)
        val s = min(context.dp(340), min(aw, ah)).coerceAtLeast(0)
        setMeasuredDimension(s, s)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val s = min(w, h).toFloat()
        val cell = (s - 2 * gap) / 3.15f; val mid = cell * 1.15f
        val x0 = (w - s) / 2f; val y0 = (h - s) / 2f
        val a = 0f; val b = cell + gap; val cc = cell + gap + mid + gap
        fun r(k: Int, x: Float, y: Float, cw: Float, ch: Float) = rects[k]!!.set(x0 + x, y0 + y, x0 + x + cw, y0 + y + ch)
        r(UP, b, a, mid, cell); r(DOWN, b, cc, mid, cell)
        r(LEFT, a, b, cell, mid); r(RIGHT, cc, b, cell, mid)
        r(OK, b, b, mid, mid)
        okText.textSize = mid * 0.34f
    }

    override fun onDraw(cv: Canvas) {
        if (width <= 0) return
        for ((k, rc) in rects) {
            val down = pressed == k
            fill.color = when { down -> Tokens.INK; k == OK -> Tokens.ACCENT; else -> Tokens.PLATE }
            cv.drawRect(rc, fill)
            val ink = when { down -> Tokens.ON_INK; k == OK -> Tokens.ON_ACCENT; else -> Tokens.INK }
            if (k == OK) {
                okText.color = ink
                cv.drawText("OK", rc.centerX(), rc.centerY() - (okText.ascent() + okText.descent()) / 2f, okText)
            } else {
                tri.color = ink
                arrow(cv, k, rc.centerX(), rc.centerY(), min(rc.width(), rc.height()) * 0.11f)
            }
        }
    }

    /** A solid triangle of half-size [r] pointing in the key's direction. */
    private fun arrow(cv: Canvas, k: Int, cx: Float, cy: Float, r: Float) {
        path.reset()
        when (k) {
            UP -> { path.moveTo(cx, cy - r); path.lineTo(cx + r * 1.15f, cy + r * 0.7f); path.lineTo(cx - r * 1.15f, cy + r * 0.7f) }
            DOWN -> { path.moveTo(cx, cy + r); path.lineTo(cx + r * 1.15f, cy - r * 0.7f); path.lineTo(cx - r * 1.15f, cy - r * 0.7f) }
            LEFT -> { path.moveTo(cx - r, cy); path.lineTo(cx + r * 0.7f, cy - r * 1.15f); path.lineTo(cx + r * 0.7f, cy + r * 1.15f) }
            else -> { path.moveTo(cx + r, cy); path.lineTo(cx - r * 0.7f, cy - r * 1.15f); path.lineTo(cx - r * 0.7f, cy + r * 1.15f) }
        }
        path.close(); cv.drawPath(path, tri)
    }

    private fun zone(x: Float, y: Float): Int {
        if (rects[OK]!!.contains(x, y)) return OK
        val dx = x - width / 2f; val dy = y - height / 2f
        val a = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
        return when { a >= -135 && a < -45 -> UP; a >= -45 && a < 45 -> RIGHT; a >= 45 && a < 135 -> DOWN; else -> LEFT }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = e.x; downY = e.y; moved = false; held = false
                pressed = zone(e.x, e.y); invalidate()
                if (pressed != OK) { Haptic.tick(this); postDelayed(holdStart, 420) }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // a second finger cancels the gesture: index 0 would jump to it and fake a swipe
                removeCallbacks(repeat); removeCallbacks(holdStart)
                moved = true; pressed = 0; invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount > 1 || moved && pressed == 0) return true
                val dx = e.x - downX; val dy = e.y - downY
                if (hypot(dx, dy) > step) {
                    removeCallbacks(repeat); removeCallbacks(holdStart); moved = true
                    val k = if (abs(dx) > abs(dy)) (if (dx > 0) RIGHT else LEFT) else (if (dy > 0) DOWN else UP)
                    onKey(k); Haptic.tick(this); downX = e.x; downY = e.y; pressed = k; invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(repeat); removeCallbacks(holdStart)
                // taps fire on release, so a swipe never sends the key of the sector it started in
                if (e.actionMasked == MotionEvent.ACTION_UP && !moved && !held && pressed != 0) {
                    if (pressed == OK) Haptic.confirm(this)
                    onKey(pressed)
                }
                pressed = 0; invalidate()
            }
        }
        return true
    }
}
