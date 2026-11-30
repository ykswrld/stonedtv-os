package os.cube.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import os.cube.design.DotFont
import os.cube.design.DotSize

/**
 * Icons: the owner's solid vector glyphs (os.cube.design res/drawable/g_*.xml) for the home
 * circles and plates; DOT S monograms for «Ещё» apps without a monochrome icon; DOT S weather
 * pictograms. '#' = lit.
 */
object Glyphs {
    private val res = mapOf(
        "youtube" to os.cube.design.R.drawable.g_youtube, "spotify" to os.cube.design.R.drawable.g_spotify,
        "browser" to os.cube.design.R.drawable.g_browser, "torrent" to os.cube.design.R.drawable.g_torrent,
        "games" to os.cube.design.R.drawable.g_games, "anime" to os.cube.design.R.drawable.g_anime,
        "cinema" to os.cube.design.R.drawable.g_cinema, "airplay" to os.cube.design.R.drawable.g_airplay,
        "projector" to os.cube.design.R.drawable.g_projector, "sound" to os.cube.design.R.drawable.g_sound,
        "wifi" to os.cube.design.R.drawable.g_wifi, "sleep" to os.cube.design.R.drawable.g_sleep,
        "theme" to os.cube.design.R.drawable.g_theme, "more" to os.cube.design.R.drawable.g_more,
        "settings" to os.cube.design.R.drawable.g_settings,
    )

    fun drawable(c: Context, key: String): Drawable = c.getDrawable(res[key] ?: os.cube.design.R.drawable.g_more)!!.mutate()

    /** Two-letter DOT monogram for «Ещё» apps without a monochrome icon. */
    fun monogram(label: String): List<String> {
        val letters = label.filter { it.isLetterOrDigit() }.take(2).uppercase().ifEmpty { "?" }
        val gl = letters.map { DotFont.glyph(it) }
        return (0 until 7).map { r -> gl.joinToString(".") { it[r] } }
    }

    /** DOT S drawable of [rows] (monograms, pictograms). */
    fun dotS(rows: List<String>) = DotGlyphDrawable(rows, Px(DotSize.S.pitch), Px(DotSize.S.dot).toFloat())
}

/** 7×7 weather pictograms, drawn in DOT S (cap 42 px) left of the СЕГОДНЯ line. */
object Pictograms {
    private val map = mapOf(
        "sun" to listOf("#..#..#", ".#...#.", "..###..", "#.###.#", "..###..", ".#...#.", "#..#..#"),
        "cloud" to listOf(".......", ".......", "...##..", ".######", "#######", "#######", ".#####."),
        "rain" to listOf("...##..", ".######", "#######", ".#####.", ".......", "#.#.#..", ".#.#.#."),
        "snow" to listOf("...##..", ".######", "#######", ".#####.", ".......", "#..#..#", ".#..#.."),
        "storm" to listOf("...##..", ".######", "#######", ".#####.", "...#...", "..##...", "...#..."),
        "fog" to listOf(".......", "######.", ".......", ".######", ".......", "#####..", "......."),
    )

    fun get(key: String): List<String>? = map[key]
}

/** Draws a dot bitmap; tint with setColorFilter. */
class DotGlyphDrawable(rows: List<String>, private val pitch: Int, dot: Float) : Drawable() {
    private val cols = rows.maxOf { it.length }
    private val nRows = rows.size
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = dot; color = 0xFF000000.toInt() }
    private val pts: FloatArray = run {
        val l = ArrayList<Float>(); val h = pitch / 2f
        rows.forEachIndexed { r, row -> row.forEachIndexed { c, ch -> if (ch == '#') { l += c * pitch + h; l += r * pitch + h } } }
        l.toFloatArray()
    }

    override fun getIntrinsicWidth() = cols * pitch
    override fun getIntrinsicHeight() = nRows * pitch

    override fun draw(canvas: Canvas) {
        val b = bounds
        canvas.save(); canvas.translate(b.left.toFloat(), b.top.toFloat())
        canvas.drawPoints(pts, paint)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf; invalidateSelf() }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
