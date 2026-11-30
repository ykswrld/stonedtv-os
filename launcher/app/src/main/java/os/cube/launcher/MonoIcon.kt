package os.cube.launcher

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A Nothing-style one-colour icon made from an app's real icon, for apps that ship no
 * monochrome layer (most TV apps). The icon is rendered once, its background colour is found
 * from a ring of pixels inside the shape, and every pixel that differs from that background
 * becomes ink: the logo's own silhouette, holes and all. Icons on a transparent ground use their
 * alpha. The result is an ALPHA_8 mask, cropped to the logo and centred, so the circle's tint
 * (SRC_IN) colours it like the other glyphs. Runs on the «Ещё» loader thread, cached per app.
 */
object MonoIcon {
    private const val N = 160            // render size
    private const val OUT = 128          // mask size
    private const val FILL = 0.62f       // logo box inside the mask (drawn at 0.86 of the circle)

    fun of(res: Resources, icon: Drawable): Drawable? = runCatching { build(res, icon) }.getOrNull()

    private fun build(res: Resources, icon: Drawable): Drawable? {
        val src = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888)
        val c = Canvas(src)
        val old = Rect(icon.bounds)
        icon.setBounds(0, 0, N, N); icon.draw(c); icon.bounds = old
        val px = IntArray(N * N); src.getPixels(px, 0, N, 0, 0, N, N); src.recycle()

        // background: the most common opaque colour on a ring at 40 % of the radius from the edge
        // (inside any adaptive mask's rounded corners); a mostly transparent ring = alpha mode
        val counts = HashMap<Int, Int>(); var transparent = 0; var ring = 0
        val r = N * 0.38f; val cx = N / 2f
        for (k in 0 until 96) {
            val t = 2 * Math.PI * k / 96
            val x = (cx + r * Math.cos(t)).toInt().coerceIn(0, N - 1); val y = (cx + r * Math.sin(t)).toInt().coerceIn(0, N - 1)
            val p = px[y * N + x]; ring++
            if (Color.alpha(p) < 128) transparent++ else counts.merge(quant(p), 1, Int::plus)
        }
        val alphaMode = transparent > ring / 2
        val bgQ = counts.maxByOrNull { it.value }?.key
        val bg = if (alphaMode || bgQ == null) 0 else averageOf(px, bgQ)

        val mask = ByteArray(N * N)
        var minX = N; var minY = N; var maxX = -1; var maxY = -1; var ink = 0
        for (i in px.indices) {
            val p = px[i]; val a = Color.alpha(p)
            val v = if (alphaMode) a else if (a < 128) 0 else (255 * ((dist(p, bg) - 40f) / 70f).coerceIn(0f, 1f)).roundToInt()
            if (v > 24) {
                mask[i] = v.toByte(); ink++
                val x = i % N; val y = i / N
                minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y)
            }
        }
        // nothing found, or the "logo" is the whole tile (a photo-like icon): no silhouette
        if (maxX < 0 || ink < N * N / 200 || ink > N * N * 0.8) return null

        val m = Bitmap.createBitmap(N, N, Bitmap.Config.ALPHA_8)
        val alphaPx = IntArray(N * N) { (mask[it].toInt() and 0xFF) shl 24 }
        m.setPixels(alphaPx, 0, N, 0, 0, N, N)
        val out = Bitmap.createBitmap(OUT, OUT, Bitmap.Config.ALPHA_8)
        val w = (maxX - minX + 1).toFloat(); val h = (maxY - minY + 1).toFloat()
        val s = OUT * FILL / max(w, h)
        val dw = w * s; val dh = h * s
        Canvas(out).drawBitmap(m, Rect(minX, minY, maxX + 1, maxY + 1),
            RectF((OUT - dw) / 2, (OUT - dh) / 2, (OUT + dw) / 2, (OUT + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
        m.recycle()
        return BitmapDrawable(res, out)
    }

    private fun quant(p: Int) = (Color.red(p) shr 4 shl 8) or (Color.green(p) shr 4 shl 4) or (Color.blue(p) shr 4)

    private fun averageOf(px: IntArray, q: Int): Int {
        var r = 0L; var g = 0L; var b = 0L; var n = 0L
        for (p in px) if (Color.alpha(p) >= 128 && quant(p) == q) { r += Color.red(p); g += Color.green(p); b += Color.blue(p); n++ }
        return if (n == 0L) 0 else Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    private fun dist(a: Int, b: Int) =
        (abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b))).toFloat()
}
