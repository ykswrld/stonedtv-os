package os.cube.design

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable

/**
 * The shape grammar (§1): plates are hard rectangles (radius 0); a *bitten* plate — the system
 * speaking — has one square notch cut from its top-right corner, the size of one dot pitch.
 * Circles go into the TV (apps, voice, OK). No other radii exist.
 */
class PlateDrawable(
    private val fill: Int,
    private val outline: Int = 0,
    private val outlineWidth: Float = 0f,
    private val notch: Float = 0f,
    private val circle: Boolean = false,
) : Drawable() {
    private val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill; style = Paint.Style.FILL }
    private val o = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = outline; style = Paint.Style.STROKE; strokeWidth = outlineWidth }
    private val path = Path()

    override fun onBoundsChange(b: Rect) {
        path.reset()
        val i = if (outline != 0) outlineWidth / 2 else 0f
        val l = b.left + i; val t = b.top + i; val r = b.right - i; val btm = b.bottom - i
        if (circle) { path.addOval(l, t, r, btm, Path.Direction.CW); return }
        if (notch > 0f) {
            path.moveTo(l, t); path.lineTo(r - notch, t); path.lineTo(r - notch, t + notch); path.lineTo(r, t + notch)
            path.lineTo(r, btm); path.lineTo(l, btm); path.close()
        } else path.addRect(l, t, r, btm, Path.Direction.CW)
    }

    override fun draw(c: Canvas) {
        if (fill != 0) c.drawPath(path, f)
        if (outline != 0 && outlineWidth > 0f) c.drawPath(path, o)
    }

    override fun setAlpha(alpha: Int) { f.alpha = alpha; o.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        /** Resting plate: PLATE fill, light theme adds a RULE outline. */
        fun rest(unit: Float, notch: Float = 0f) = PlateDrawable(Tokens.PLATE, notch = notch)
        fun focus(notch: Float = 0f) = PlateDrawable(Tokens.ACCENT, notch = notch)
        fun live(notch: Float) = PlateDrawable(Tokens.RED, notch = notch)
        fun circleRest(unit: Float) = PlateDrawable(Tokens.PLATE, circle = true)
        fun circleFocus() = PlateDrawable(Tokens.ACCENT, circle = true)
        fun circleLive() = PlateDrawable(Tokens.RED, circle = true)
    }
}
