package os.cube.design

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * The background field, after Marathon's menus: a calm flat chassis with one oversized ghost
 * figure cropped by the frame, and a halftone band at the bottom (the tDR / print lineage).
 * Built from our own primitive only — the ghost is a 5×7 DOT glyph at giant scale, the band
 * a 4×4 ordered dither — so nothing is borrowed artwork. Static: drawn once by the window,
 * no animation, no per-frame cost.
 *
 * @param ghost one character drawn huge, anchored bottom-right and cropped (e.g. "S", "+")
 * @param band  height of the dither band as a fraction of the height (0 = none)
 * @param cell  size of one dither pixel in px (visible halftone, not a smooth gradient)
 */
class FieldDrawable(
    private val ghost: String = "",
    private val band: Float = 0f,
    private val cell: Float = 3f,
    /** Registration crosses (BLOCK / SIGNAL): one in each top corner, in px of a 1280-wide frame. */
    private val crosses: Boolean = true,
) : Drawable() {
    private val crossPaint = Paint().apply { color = Tokens.GHOST }
    private val bg = Tokens.BG
    private val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Tokens.GHOST; strokeCap = Paint.Cap.ROUND }
    /** Only built when [band] > 0 — no caller draws the band today. */
    private val ditherPaints by lazy(LazyThreadSafetyMode.NONE) { Array(17) { Paint().apply { color = Tokens.DITHER } } }
    private var ghostPts = FloatArray(0)

    companion object {
        private val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
        /** 4×4 alpha tiles: level k lights k of 16 cells in Bayer order. */
        private val tiles: Array<Bitmap> by lazy {
            Array(17) { k -> Bitmap.createBitmap(4, 4, Bitmap.Config.ALPHA_8).also { b ->
                for (i in 0 until 16) if (BAYER[i] < k) b.setPixel(i % 4, i / 4, 0xFF000000.toInt())
            } }
        }
    }

    override fun onBoundsChange(b: Rect) {
        val w = b.width().toFloat(); val h = b.height().toFloat()
        // ghost: one glyph, ~1.15 screen heights tall, bleeding off the bottom-right corner
        if (ghost.isEmpty()) { ghostPts = FloatArray(0) } else {
        val rows = DotFont.glyph(ghost.first())
        val pitch = h * 0.165f
        ghostPaint.strokeWidth = pitch * 0.62f
        val x0 = w - pitch * (rows[0].length - 0.6f); val y0 = h - pitch * 5.4f
        val l = ArrayList<Float>()
        rows.forEachIndexed { r, row -> row.forEachIndexed { c, ch -> if (ch == '#') { l += x0 + c * pitch + pitch / 2; l += y0 + r * pitch + pitch / 2 } } }
        ghostPts = l.toFloatArray()
        }
        if (band > 0f) {
            val m = Matrix().apply { setScale(cell, cell) }
            ditherPaints.forEachIndexed { k, p ->
                p.shader = BitmapShader(tiles[k], Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply { setLocalMatrix(m) }
            }
        }
    }

    override fun draw(c: Canvas) {
        val b = bounds
        c.drawColor(bg)
        if (ghostPts.isNotEmpty()) c.drawPoints(ghostPts, ghostPaint)
        if (crosses) {
            val u = b.width() / 1280f
            val arm = 7f * u; val th = maxOf(1f, 1.5f * u)
            for (x in floatArrayOf(28f * u, b.width() - 28f * u)) {
                val y = 22f * u
                c.drawRect(x - arm, y - th / 2, x + arm, y + th / 2, crossPaint)
                c.drawRect(x - th / 2, y - arm, x + th / 2, y + arm, crossPaint)
            }
        }
        if (band > 0f) {
            // the band darkens towards the bottom in 16 stepped levels — a printed halftone ramp
            val top = b.bottom - b.height() * band
            val step = (b.bottom - top) / 16f
            // soft: the ramp only reaches half density at the very bottom
            for (k in 1..16) {
                val y = top + (k - 1) * step
                c.drawRect(b.left.toFloat(), y, b.right.toFloat(), y + step + 1, ditherPaints[(k + 1) / 2])
            }
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(cf: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
}
