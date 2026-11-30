package os.cube.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import os.cube.design.Motion
import os.cube.design.Tokens
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** How the contour wraps a focusable (§5.3). */
sealed interface Contour {
    /** Ring at [radius] from the centre (circle radius + 8), [dots] elements (~10 px pitch). */
    data class Circle(val radius: Int, val dots: Int) : Contour
    /** Follows the rectangle at [outset] (6 px for plates and rows), elements every ~[pitch]. */
    data class Rect(val outset: Int, val pitch: Int = Px(10)) : Contour
}

/**
 * One per screen: the static dot contour around the focused element — 4 px INK elements, no
 * red, no sweep. A move redraws it at the new target in one step. The overlay is sized to the
 * contour's bounding box, so a redraw damages only that box.
 *
 *  - [press]: the ring tightens 2 px while OK is held.
 *  - [march]: launching — a 3-element gap steps round, one element per 90 ms, until stopped
 *    (onPause) or 8 s.
 *  - [shake]: "no" — 3 × 6 px over 180 ms, target and ring together.
 */
class FocusContour(c: Context) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = Px(4).toFloat() }
    private val ui = Handler(Looper.getMainLooper())
    private var pts = FloatArray(0)
    private val box = Rect()
    private val tmp = Rect()
    private var target: View? = null
    private var shape: Contour? = null
    private var pressed = false
    private var gap = -1                  // march: index of the gap's first element, -1 = off
    private var marchEnd = 0L
    private var shakeX = 0f
    private var shakeAnim: ValueAnimator? = null
    private var brackets = false
    private val line = Paint().apply { style = Paint.Style.FILL }

    private val step = object : Runnable {
        override fun run() {
            if (gap < 0) return
            if (android.os.SystemClock.uptimeMillis() >= marchEnd || pts.isEmpty()) { march(false); return }
            gap = (gap + 1) % (pts.size / 2)
            invalidate()
            ui.postDelayed(this, Motion.MARCH_STEP)
        }
    }

    init { isFocusable = false; isClickable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun attach(target: View, shape: Contour) {
        this.target = target; this.shape = shape; pressed = false
        rebuild()
    }

    /** Recompute for the current target (after a scroll or a layout change). */
    fun rebuild() {
        val t = target ?: return
        val s = shape ?: return
        val root = parent as? ViewGroup ?: return
        if (!t.isAttachedToWindow || !isDescendant(root, t)) { pts = FloatArray(0); invalidate(); return }
        tmp.set(0, 0, t.width, t.height)
        root.offsetDescendantRectToMyCoords(t, tmp)
        val tight = if (pressed) Px(2) else 0
        val cx = tmp.exactCenterX(); val cy = tmp.exactCenterY()
        pts = when (s) {
            is Contour.Circle -> FloatArray(s.dots * 2).also { a ->
                val r = s.radius - tight
                for (i in 0 until s.dots) {
                    val th = -Math.PI / 2 + 2 * Math.PI * i / s.dots
                    a[2 * i] = (cx + r * cos(th)).roundToInt().toFloat()
                    a[2 * i + 1] = (cy + r * sin(th)).roundToInt().toFloat()
                }
            }
            is Contour.Rect -> {
                // BLOCK / SIGNAL: four corner brackets (a targeting reticle), not a dotted outline
                val o = s.outset - tight
                floatArrayOf(tmp.left - o.toFloat(), tmp.top - o.toFloat(), tmp.right + o.toFloat(), tmp.top - o.toFloat(),
                    tmp.right + o.toFloat(), tmp.bottom + o.toFloat(), tmp.left - o.toFloat(), tmp.bottom + o.toFloat())
            }
        }
        brackets = s is Contour.Rect
        if (gap >= 0 && pts.isNotEmpty()) gap %= pts.size / 2
        computeBox(); fitToBox(); invalidate()
    }

    private fun isDescendant(root: ViewGroup, v: View): Boolean {
        var p = v.parent
        while (p != null) { if (p === root) return true; p = p.parent }
        return false
    }

    fun detach() {
        march(false)
        target = null; shape = null; pts = FloatArray(0); invalidate()
    }

    fun press(on: Boolean) { if (pressed != on) { pressed = on; rebuild() } }

    fun march(on: Boolean) {
        ui.removeCallbacks(step)
        if (!on || pts.isEmpty()) { if (gap >= 0) { gap = -1; invalidate() }; return }
        gap = 0; marchEnd = android.os.SystemClock.uptimeMillis() + Motion.MARCH_MAX
        invalidate()
        ui.postDelayed(step, Motion.MARCH_STEP)
    }

    fun shake() {
        val t = target
        shakeAnim?.cancel()
        val d = Px(6).toFloat()
        shakeAnim = ValueAnimator.ofFloat(0f, -d, d, -d, d, -d, d, 0f).apply {
            duration = Motion.SHAKE; interpolator = LinearInterpolator()
            addUpdateListener {
                shakeX = it.animatedValue as Float
                translationX = box.left + shakeX
                t?.translationX = shakeX
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { shakeX = 0f; translationX = box.left.toFloat(); t?.translationX = 0f }
            })
            start()
        }
    }

    private fun computeBox() {
        if (pts.isEmpty()) { box.setEmpty(); return }
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (i in pts.indices step 2) { l = minOf(l, pts[i]); r = maxOf(r, pts[i]); t = minOf(t, pts[i + 1]); b = maxOf(b, pts[i + 1]) }
        val pad = Px(8)
        box.set(l.toInt() - pad, t.toInt() - pad, r.toInt() + pad, b.toInt() + pad)
    }

    /** Move/resize the view to [box]; relayout only when the box size changes. */
    private fun fitToBox() {
        val lp = layoutParams ?: return
        if (box.isEmpty) return
        if (lp.width != box.width() || lp.height != box.height()) {
            lp.width = box.width(); lp.height = box.height(); layoutParams = lp
        }
        translationX = box.left + shakeX; translationY = box.top.toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        if (pts.isEmpty()) return
        canvas.translate(-box.left.toFloat(), -box.top.toFloat())
        paint.color = Tokens.INK
        if (brackets) {
            line.color = Tokens.INK
            val arm = Px(18).toFloat(); val th = Px(4).toFloat()
            // corners clockwise from top-left; while launching, one corner steps round dark
            val sx = floatArrayOf(1f, -1f, -1f, 1f); val sy = floatArrayOf(1f, 1f, -1f, -1f)
            for (k in 0 until 4) {
                if (gap >= 0 && k == gap % 4) continue
                val x = pts[2 * k]; val y = pts[2 * k + 1]
                val x2 = x + sx[k] * arm; val y2 = y + sy[k] * arm
                val xt = x + sx[k] * th; val yt = y + sy[k] * th
                canvas.drawRect(minOf(x, x2), minOf(y, yt), maxOf(x, x2), maxOf(y, yt), line)
                canvas.drawRect(minOf(x, xt), minOf(y, y2), maxOf(x, xt), maxOf(y, y2), line)
            }
            return
        }
        val n = pts.size / 2
        if (gap >= 0) {
            for (i in 0 until n) { val d = (i - gap + n) % n; if (d >= 3) canvas.drawPoint(pts[2 * i], pts[2 * i + 1], paint) }
            return
        }
        canvas.drawPoints(pts, paint)
    }

    override fun onDetachedFromWindow() { ui.removeCallbacks(step); shakeAnim?.cancel(); super.onDetachedFromWindow() }

    override fun hasOverlappingRendering() = false
}
