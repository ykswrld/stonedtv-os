package os.cube.design

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.animation.LinearInterpolator

/** 5×7 dot-matrix glyphs. '#' = lit. Cyrillic letters shaped like Latin reuse the Latin glyph. */
object DotFont {
    private val raw = mapOf(
        '0' to ".###.|#...#|#..##|#.#.#|##..#|#...#|.###.",
        '1' to "..#..|.##..|..#..|..#..|..#..|..#..|.###.",
        '2' to ".###.|#...#|....#|...#.|..#..|.#...|#####",
        '3' to "#####|...#.|..#..|...#.|....#|#...#|.###.",
        '4' to "...#.|..##.|.#.#.|#..#.|#####|...#.|...#.",
        '5' to "#####|#....|####.|....#|....#|#...#|.###.",
        '6' to "..##.|.#...|#....|####.|#...#|#...#|.###.",
        '7' to "#####|....#|...#.|..#..|.#...|.#...|.#...",
        '8' to ".###.|#...#|#...#|.###.|#...#|#...#|.###.",
        '9' to ".###.|#...#|#...#|.####|....#|...#.|.##..",
        'A' to ".###.|#...#|#...#|#####|#...#|#...#|#...#",
        'B' to "####.|#...#|#...#|####.|#...#|#...#|####.",
        'C' to ".###.|#...#|#....|#....|#....|#...#|.###.",
        'D' to "###..|#..#.|#...#|#...#|#...#|#..#.|###..",
        'E' to "#####|#....|#....|####.|#....|#....|#####",
        'F' to "#####|#....|#....|####.|#....|#....|#....",
        'G' to ".###.|#...#|#....|#.###|#...#|#...#|.####",
        'H' to "#...#|#...#|#...#|#####|#...#|#...#|#...#",
        'I' to ".###.|..#..|..#..|..#..|..#..|..#..|.###.",
        'J' to "..###|...#.|...#.|...#.|...#.|#..#.|.##..",
        'K' to "#...#|#..#.|#.#..|##...|#.#..|#..#.|#...#",
        'L' to "#....|#....|#....|#....|#....|#....|#####",
        'M' to "#...#|##.##|#.#.#|#.#.#|#...#|#...#|#...#",
        'N' to "#...#|#...#|##..#|#.#.#|#..##|#...#|#...#",
        'O' to ".###.|#...#|#...#|#...#|#...#|#...#|.###.",
        'P' to "####.|#...#|#...#|####.|#....|#....|#....",
        'Q' to ".###.|#...#|#...#|#...#|#.#.#|#..#.|.##.#",
        'R' to "####.|#...#|#...#|####.|#.#..|#..#.|#...#",
        'S' to ".####|#....|#....|.###.|....#|....#|####.",
        'T' to "#####|..#..|..#..|..#..|..#..|..#..|..#..",
        'U' to "#...#|#...#|#...#|#...#|#...#|#...#|.###.",
        'V' to "#...#|#...#|#...#|#...#|#...#|.#.#.|..#..",
        'W' to "#...#|#...#|#...#|#.#.#|#.#.#|#.#.#|.#.#.",
        'X' to "#...#|#...#|.#.#.|..#..|.#.#.|#...#|#...#",
        'Y' to "#...#|#...#|.#.#.|..#..|..#..|..#..|..#..",
        'Z' to "#####|....#|...#.|..#..|.#...|#....|#####",
        'Б' to "#####|#....|#....|####.|#...#|#...#|####.",
        'Г' to "#####|#....|#....|#....|#....|#....|#....",
        'Д' to ".###.|.#.#.|.#.#.|.#.#.|.#.#.|#####|#...#",
        'Ж' to "#.#.#|#.#.#|.###.|..#..|.###.|#.#.#|#.#.#",
        'З' to ".###.|#...#|....#|..##.|....#|#...#|.###.",
        'И' to "#...#|#...#|#..##|#.#.#|##..#|#...#|#...#",
        'Й' to ".#.#.|..#..|#...#|#..##|#.#.#|##..#|#...#",
        'Л' to "..###|.#..#|.#..#|.#..#|.#..#|.#..#|#...#",
        'П' to "#####|#...#|#...#|#...#|#...#|#...#|#...#",
        'У' to "#...#|#...#|#...#|.####|....#|#...#|.###.",
        'Ф' to "..#..|.###.|#.#.#|#.#.#|#.#.#|.###.|..#..",
        'Ц' to "#..#.|#..#.|#..#.|#..#.|#..#.|#####|....#",
        'Ч' to "#...#|#...#|#...#|.####|....#|....#|....#",
        'Ш' to "#.#.#|#.#.#|#.#.#|#.#.#|#.#.#|#.#.#|#####",
        'Щ' to "#.#.#|#.#.#|#.#.#|#.#.#|#.#.#|#####|....#",
        'Ъ' to "##...|.#...|.#...|.###.|.#..#|.#..#|.###.",
        'Ы' to "#...#|#...#|#...#|##..#|#.#.#|#.#.#|##..#",
        'Ь' to "#....|#....|#....|####.|#...#|#...#|####.",
        'Э' to ".###.|#...#|....#|..###|....#|#...#|.###.",
        'Ю' to "#..#.|#.#.#|#.#.#|###.#|#.#.#|#.#.#|#..#.",
        'Я' to ".####|#...#|#...#|.####|..#.#|.#..#|#...#",
        'Ё' to ".#.#.|.....|#####|#....|####.|#....|#####",
        '_' to ".....|.....|.....|.....|.....|.....|#####",
        '-' to ".....|.....|.....|#####|.....|.....|.....",
        ':' to "..|##|##|..|##|##|..",
        '%' to "##..#|##..#|...#.|..#..|.#...|#..##|#..##",
        '!' to "#|#|#|#|#|.|#",
        '›' to "#..|.#.|..#|.#.|#..|...|...",
        '>' to "#..|.#.|..#|.#.|#..|...|...",
        '"' to "#.#|#.#|...|...|...|...|...",
        '.' to ".|.|.|.|.|.|#",
        '°' to ".#.|#.#|.#.|...|...|...|...",
        '(' to ".#|#.|#.|#.|#.|#.|.#",
        ')' to "#.|.#|.#|.#|.#|.#|#.",
        '/' to "....#|...#.|...#.|..#..|.#...|.#...|#....",
        '·' to ".|.|.|#|.|.|.",
        '?' to ".###.|#...#|....#|...#.|..#..|.....|..#..",
        '+' to ".....|..#..|..#..|#####|..#..|..#..|.....",
        ' ' to "...|...|...|...|...|...|...",
    )
    private val alias = mapOf('А' to 'A', 'В' to 'B', 'Е' to 'E', 'К' to 'K', 'М' to 'M', 'Н' to 'H',
        'О' to 'O', 'Р' to 'P', 'С' to 'C', 'Т' to 'T', 'Х' to 'X', '−' to '-')
    private val glyphs: Map<Char, List<String>> = raw.mapValues { it.value.split('|') }

    /** Unknown characters: accents are stripped (É → E); anything else shows as '?', never a silent gap. */
    fun glyph(c: Char): List<String> {
        val u = c.uppercaseChar()
        glyphs[u]?.let { return it }
        alias[u]?.let { a -> glyphs[a]?.let { return it } }
        val base = java.text.Normalizer.normalize(u.toString(), java.text.Normalizer.Form.NFD).firstOrNull() ?: ' '
        if (base != u) glyphs[base]?.let { return it }
        return if (u.isWhitespace()) glyphs[' ']!! else glyphs['?']!!
    }

    fun width(c: Char) = glyph(c)[0].length

    /** Total columns for [s] with one blank column between glyphs. */
    fun cols(s: String) = if (s.isEmpty()) 0 else s.sumOf { width(it) + 1 } - 1

    /** Fit [s] into [max] columns, truncating whole characters and ending with "..". */
    fun fit(s: String, max: Int): String {
        if (cols(s) <= max) return s
        var t = s
        while (t.isNotEmpty() && cols("$t..") > max) t = t.dropLast(1)
        return "${t.trimEnd()}.."
    }
}

/**
 * DOT, the signature voice: text as round dots (5×7 cells). Lit dots only by default;
 * set [off] for meters, where an unlit cell means "not yet".
 *
 * Text as a panel of round dots, like an LED matrix. Every cell of the panel is drawn:
 * unlit cells in [off] (0 = no panel), lit in [on]. The unlit panel never changes, so it is
 * rasterised once into an ALPHA_8 bitmap (one drawBitmap per frame instead of hundreds of
 * anti-aliased points); lit points are precomputed when the text changes. [fixedCols] > 0 keeps the size constant, so
 * text changes never re-layout. Reveal animations draw a prefix of the lit points.
 */
class DotText(c: Context, private val pitch: Int, dot: Int, private val fixedCols: Int = 0,
                private val alignRight: Boolean = false) : View(c) {
    var on = Tokens.INK; set(v) { field = v; litPaint.color = v; invalidate() }
    var off = 0; set(v) { field = v; offPaint.color = v; invalidate() }   // 0 = panel hidden (kept for later)

    var text = ""
        private set

    private val litPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = dot.toFloat(); color = on }
    private val offPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = dot.toFloat(); color = off }
    private val dotSize = dot.toFloat()
    private var panel: Bitmap? = null        // unlit cells, alpha only; tinted by offPaint
    private var panelCols = -1
    private var litPts = FloatArray(0)   // ordered for the current reveal style
    private var staticCount = 0          // lit points that are always drawn (unchanged glyphs)
    private var shown = 0                // number of lit points drawn
    private var anim: ValueAnimator? = null

    init { isFocusable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    private fun panelCols() = if (fixedCols > 0) fixedCols else DotFont.cols(text)

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(panelCols() * pitch, 7 * pitch)

    /**
     * Set text. [reveal]: "none", "cols" (left→right scan), or "rows" (top→bottom scan of the
     * glyphs that changed). Width-changing text on an auto-width view re-measures.
     */
    fun set(s: String, reveal: String = "none", ms: Long = 120) {
        val t = if (fixedCols > 0) DotFont.fit(s, fixedCols) else s
        if (t == text && litPts.isNotEmpty()) return
        val old = text
        val sizeChanged = fixedCols == 0 && DotFont.cols(t) != DotFont.cols(old)
        text = t
        build(old, reveal)
        if (sizeChanged) requestLayout()
        anim?.cancel()
        val total = litPts.size / 2
        if (reveal == "none" || Motion.fast || total == staticCount) { shown = total; invalidate(); return }
        shown = staticCount
        anim = ValueAnimator.ofInt(staticCount, total).apply {
            duration = ms; interpolator = LinearInterpolator()
            addUpdateListener { shown = it.animatedValue as Int; invalidate() }
            start()
        }
        invalidate()
    }

    private fun build(old: String, reveal: String) {
        val cols = panelCols()
        val textCols = DotFont.cols(text)
        val x0 = if (alignRight) (cols - textCols).coerceAtLeast(0) else 0
        val half = pitch / 2f
        if (off != 0 && (panel == null || panelCols != cols) && cols > 0) {
            panelCols = cols
            panel = Bitmap.createBitmap(cols * pitch, 7 * pitch, Bitmap.Config.ALPHA_8).also { b ->
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = dotSize }
                val a = FloatArray(cols * 7 * 2); var i = 0
                for (r in 0 until 7) for (cc in 0 until cols) { a[i++] = cc * pitch + half; a[i++] = r * pitch + half }
                Canvas(b).drawPoints(a, p)
            }
        }
        // (col, row, changed) for every lit dot
        val pts = ArrayList<IntArray>()
        var cx = x0
        text.forEachIndexed { idx, ch ->
            val g = DotFont.glyph(ch)
            val changed = reveal != "rows" || old.length != text.length || old.getOrNull(idx) != ch
            for (r in 0 until 7) for (cc in g[r].indices) if (g[r][cc] == '#') pts += intArrayOf(cx + cc, r, if (changed) 1 else 0)
            cx += g[0].length + 1
        }
        val fixed = pts.filter { it[2] == 0 }
        val moving = pts.filter { it[2] == 1 }.sortedWith(
            if (reveal == "rows") compareBy({ it[1] }, { it[0] }) else compareBy({ it[0] }, { it[1] }))
        staticCount = fixed.size
        litPts = FloatArray(pts.size * 2).also { a ->
            var i = 0
            for (p in fixed + moving) { a[i++] = p[0] * pitch + half; a[i++] = p[1] * pitch + half }
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (off != 0) panel?.let { canvas.drawBitmap(it, 0f, 0f, offPaint) }
        if (shown > 0) canvas.drawPoints(litPts, 0, shown * 2, litPaint)
    }

    override fun hasOverlappingRendering() = false
}


/** DOT sizes (§3): integer pitch / element, gap ≥ 2 px. TV values in grid px, phone in dp. */
object DotSize {
    class Size(val pitch: Float, val dot: Float)
    val S = Size(6f, 4f); val M = Size(8f, 6f); val L = Size(18f, 14f); val XL = Size(27f, 21f)
    val P_S = Size(4f, 3f); val P_M = Size(5f, 3.5f); val P_L = Size(10f, 7f)
}
