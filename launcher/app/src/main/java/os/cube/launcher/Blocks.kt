package os.cube.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import os.cube.design.Faces
import os.cube.design.Tokens
import kotlin.math.roundToInt

/** Shared text painters for the BLOCK / SIGNAL widgets (sizes in grid px). */
internal fun displayPaint(size: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Faces.display; textSize = Px(size).toFloat(); letterSpacing = 0.01f }
internal fun monoPaint(size: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = Faces.monoMedium; textSize = Px(size).toFloat(); letterSpacing = 0.08f; fontFeatureSettings = "tnum"
}

/** [s] cut to [w] px with an ellipsis ("" when nothing fits). Colours do not change the result. */
internal fun ellip(s: String, p: TextPaint, w: Float): String =
    if (w <= 0f || s.isEmpty()) "" else TextUtils.ellipsize(s, p, w, TextUtils.TruncateAt.END).toString()

private class Tinter {
    private var c = 0; private var f: PorterDuffColorFilter? = null
    fun of(color: Int) = f.takeIf { color == c } ?: PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN).also { c = color; f = it }
}

/**
 * App block — the home row. At rest: PLATE panel, the app's colour only as a 22 px square,
 * index top-right, icon, NAME and a mono sub line. Focus: the whole block floods with the app's
 * colour, content turns black, and the block grows [LIFT] px upwards (the view is LIFT taller
 * than the resting panel, so nothing relayouts). The brackets come from FocusContour.
 */
class AppBlock(
    c: Context, private val icon: Drawable, private val title: String, private val sub: String,
    private val color: Int, private val index: Int, val installed: Boolean, info: FocusInfo,
) : View(c) {
    companion object { const val LIFT = 12 }
    private val fill = Paint()
    private val mark = Paint()
    private val name = displayPaint(28)
    private val micro = monoPaint(11)
    private val tint = Tinter()
    private var f = 0f
    // text is shaped once per size, not per focus-fade frame
    private val indexText = "%02d".format(index)
    private val titleUp = title.uppercase()
    private val subText = if (installed) sub else "НЕ УСТАНОВЛЕНО"
    private var textW = -1
    private var indexFit = ""; private var indexW = 0f
    private var subFit = ""; private var nameFit = ""

    init { makeFocusable(info) { f = it; invalidate() } }

    private fun shapeText(w: Int) {
        textW = w
        val pad = Px(14).toFloat()
        indexFit = ellip(indexText, micro, w.toFloat()); indexW = micro.measureText(indexFit)
        subFit = ellip(subText, micro, w - 2 * pad)
        nameFit = ellip(titleUp, name, w - 2 * pad)
    }

    override fun onDraw(canvas: Canvas) {
        if (width != textW) shapeText(width)
        val w = width.toFloat(); val h = height.toFloat()
        val top = Px(LIFT) * (1f - f)
        fill.color = lerpColor(Tokens.PLATE, if (installed) color else Tokens.PLATE_2, f)
        canvas.drawRect(0f, top, w, h, fill)
        val ink = lerpColor(if (installed) Tokens.INK else Tokens.INK_3, Tokens.BLACK, if (installed) f else 0f)
        val ink2 = lerpColor(Tokens.INK_2, Tokens.BLACK, if (installed) f else 0f)
        val pad = Px(14).toFloat()
        // colour square (outlined when the app is missing)
        val s = Px(20).toFloat()
        mark.color = if (installed) lerpColor(color, Tokens.BLACK, f) else Tokens.INK_3
        mark.style = if (installed) Paint.Style.FILL else Paint.Style.STROKE; mark.strokeWidth = Px(2).toFloat()
        canvas.drawRect(pad, top + pad, pad + s, top + pad + s, mark)
        micro.color = ink2
        canvas.drawText(indexFit, w - pad - indexW, top + pad + micro.textSize * 0.9f, micro)
        // icon
        val ic = Px(42)
        val iy = (top + Px(50)).roundToInt()
        icon.setBounds(pad.roundToInt(), iy, pad.roundToInt() + ic, iy + ic)
        icon.colorFilter = tint.of(ink)
        icon.draw(canvas)
        // name + sub, bottom-anchored
        micro.color = ink2
        val subY = h - pad
        canvas.drawText(subFit, pad, subY, micro)
        name.color = ink
        canvas.drawText(nameFit, pad, subY - micro.textSize - Px(8), name)
    }

    override fun hasOverlappingRendering() = false
}

/** What a «Продолжить» card shows (already formatted by the activity). */
class ContinueData(
    val title: String, val sub: String, val app: String, var time: String, var lit: Int, val playing: Boolean,
    val color: Int, val art: Bitmap?, val icon: Drawable?,
)

/**
 * The big «Продолжить» block: SIGNAL half (micro row, two-line headline, 24-cell lane) and a
 * square art half (the session's artwork, else the app's colour with its icon). A square
 * bridge with a play mark sits on the seam — the system's one call to action.
 */
class ContinueBlock(c: Context, private val d: ContinueData, info: FocusInfo) : View(c) {
    private val fill = Paint()
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val head = displayPaint(50)
    private val micro = monoPaint(12)
    private val tag = monoPaint(11)
    private val tint = Tinter()
    private val path = Path()
    private val src = Rect(); private val dst = RectF()
    private var layout: StaticLayout? = null
    // text is shaped once per size (and per [update]), never per frame
    private val titleUp = d.title.uppercase()
    private val subUp = d.sub.uppercase()
    private val label = if (d.playing) "● ИГРАЕТ" else "▮ ПРОДОЛЖИТЬ"
    private val labelW = micro.measureText(label)
    private var textW = -1; private var textH = -1
    private var labelFit = ""; private var metaFit = ""; private var metaW = 0f
    private var subFit = ""; private var showSub = false
    private var appFit = ""; private var appW = 0f

    // focus is shown by the brackets only: nothing here depends on it, so no redraw per fade frame
    init { makeFocusable(info) {} }

    /** A playing title's position moves on: new time + lane, redrawn in place (no rebuild). */
    fun update(time: String, lit: Int) {
        if (time == d.time && lit == d.lit) return
        d.time = time; d.lit = lit
        textW = -1
        invalidate()
    }

    private fun headline(w: Int): StaticLayout =
        StaticLayout.Builder.obtain(titleUp, 0, titleUp.length, head, w)
            .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(0f, 0.86f).setIncludePad(false)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).build()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { layout = null; textW = -1 }

    private fun shapeText(w: Int, h: Int, l: StaticLayout) {
        textW = w; textH = h
        val lw = (w - h).toFloat(); val pad = Px(20).toFloat()
        labelFit = ellip(label, micro, lw)
        val room = lw - 2 * pad - Px(18) - labelW - Px(16)
        metaFit = ellip(listOf(d.app, d.time).filter { it.isNotEmpty() }.joinToString(" · "), micro, room)
        metaW = micro.measureText(metaFit)
        // a one-line title leaves room for the artist / channel under it
        showSub = l.lineCount == 1 && subUp.isNotEmpty() && !d.time.contains(subUp.take(24))
        subFit = if (showSub) ellip(subUp, micro, lw - 2 * pad - Px(18)) else ""
        // the app tag stays inside the art half
        appFit = ellip(d.app, tag, (h - Px(40)).toFloat())
        appW = tag.measureText(appFit) + Px(16)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val art = h                       // the art half is square
        val lw = w - art
        val pad = Px(20).toFloat()
        val l = layout ?: headline((lw - 2 * pad - Px(18)).roundToInt()).also { layout = it; textW = -1 }
        if (width != textW || height != textH) shapeText(width, height, l)
        // signal half (focus is shown by the brackets: the block is already the loudest thing)
        fill.color = Tokens.ACCENT
        canvas.drawRect(0f, 0f, lw, h, fill)
        val on = Tokens.ON_ACCENT
        micro.color = on
        val my = pad + micro.textSize * 0.8f
        canvas.drawText(labelFit, pad, my, micro)
        canvas.drawText(metaFit, lw - pad - Px(18) - metaW, my, micro)
        head.color = on
        canvas.save(); canvas.translate(pad, Px(52).toFloat()); l.draw(canvas); canvas.restore()
        if (showSub) canvas.drawText(subFit, pad, Px(52) + l.height + Px(26).toFloat(), micro)
        // 24-cell lane
        if (d.lit >= 0) {
            val gap = Px(3).toFloat(); val cell = (lw - 2 * pad - Px(18) - 23 * gap) / 24f
            val y = h - pad - Px(10)
            for (i in 0 until 24) {
                fill.color = if (i < d.lit) on else (on and 0x00FFFFFF) or (0x38 shl 24)
                val x = pad + i * (cell + gap)
                canvas.drawRect(x, y, x + cell, y + Px(10), fill)
            }
        }
        // art half
        val bmp = d.art
        if (bmp != null) {
            val side = minOf(bmp.width, bmp.height)
            src.set((bmp.width - side) / 2, (bmp.height - side) / 2, (bmp.width + side) / 2, (bmp.height + side) / 2)
            dst.set(lw, 0f, w, h)
            canvas.drawBitmap(bmp, src, dst, bmpPaint)
        } else {
            fill.color = d.color; canvas.drawRect(lw, 0f, w, h, fill)
            d.icon?.let { ic ->
                val s = Px(88); val x = (lw + (art - s) / 2).roundToInt(); val y = ((h - s) / 2).roundToInt()
                ic.setBounds(x, y, x + s, y + s); ic.colorFilter = tint.of(Tokens.BLACK); ic.draw(canvas)
            }
        }
        // app tag on the art
        fill.color = Tokens.CHIP
        canvas.drawRect(lw + Px(12), h - Px(12) - Px(24), lw + Px(12) + appW, h - Px(12), fill)
        tag.color = Tokens.ON_CHIP
        canvas.drawText(appFit, lw + Px(20), h - Px(12) - Px(7), tag)
        // the bridge on the seam: a square in ON_ACCENT with a play mark in ACCENT
        val b = Px(36).toFloat(); val cx = lw; val cy = h / 2
        fill.color = on
        canvas.drawRect(cx - b / 2, cy - b / 2, cx + b / 2, cy + b / 2, fill)
        fill.color = Tokens.ACCENT
        path.reset(); path.moveTo(cx - Px(5), cy - Px(8)); path.lineTo(cx + Px(8), cy); path.lineTo(cx - Px(5), cy + Px(8)); path.close()
        canvas.drawPath(path, fill)
    }

    override fun hasOverlappingRendering() = false
}

/** A small «Продолжить» row: colour bar, NAME title, mono line. Focus floods the app colour. */
class MiniRow(c: Context, title: String, line: String, private val color: Int, info: FocusInfo) : View(c) {
    private val fill = Paint()
    private val name = displayPaint(22)
    private val micro = monoPaint(11)
    private var f = 0f
    private val titleUp = title.uppercase()
    private var lineUp = line.uppercase()
    private var textW = -1
    private var titleFit = ""; private var lineFit = ""

    init { makeFocusable(info) { f = it; invalidate() } }

    /** A playing title's line (app · СЕЙЧАС · time) moves on: redrawn in place. */
    fun update(line: String) {
        val up = line.uppercase()
        if (up == lineUp) return
        lineUp = up; textW = -1; invalidate()
    }

    private fun shapeText(w: Int) {
        textW = w
        val tw = w - Px(38) - Px(12).toFloat()
        titleFit = ellip(titleUp, name, tw); lineFit = ellip(lineUp, micro, tw)
    }

    override fun onDraw(canvas: Canvas) {
        if (width != textW) shapeText(width)
        val w = width.toFloat(); val h = height.toFloat()
        fill.color = lerpColor(Tokens.PLATE, color, f)
        canvas.drawRect(0f, 0f, w, h, fill)
        fill.color = lerpColor(color, Tokens.BLACK, f)
        canvas.drawRect(Px(14).toFloat(), (h - Px(28)) / 2, Px(24).toFloat(), (h + Px(28)) / 2, fill)
        val x = Px(38).toFloat()
        name.color = lerpColor(Tokens.INK, Tokens.BLACK, f)
        canvas.drawText(titleFit, x, h / 2 - Px(2), name)
        micro.color = lerpColor(Tokens.INK_2, Tokens.BLACK, f)
        canvas.drawText(lineFit, x, h / 2 + Px(16), micro)
    }

    override fun hasOverlappingRendering() = false
}

/** «Продолжить» with nothing to continue: a quiet panel that says what will appear here. */
class EmptyContinue(c: Context) : View(c) {
    private val fill = Paint()
    private val head = displayPaint(40)
    private val micro = monoPaint(12)
    private var textW = -1
    private val lines = arrayOf("", "", "", "")
    init { isFocusable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    private fun shapeText(w: Int) {
        textW = w
        val tw = w - 2 * Px(20).toFloat()
        lines[0] = ellip("▮ ПРОДОЛЖИТЬ", micro, tw)
        lines[1] = ellip("ЗДЕСЬ БУДЕТ ТО,", head, tw)
        lines[2] = ellip("ЧТО ТЫ СМОТРЕЛ", head, tw)
        lines[3] = ellip("YOUTUBE · SPOTIFY · VLC · ANILIBERTY", micro, tw)
    }

    override fun onDraw(canvas: Canvas) {
        if (width != textW) shapeText(width)
        val w = width.toFloat(); val pad = Px(20).toFloat()
        fill.color = Tokens.PLATE; canvas.drawRect(0f, 0f, w, height.toFloat(), fill)
        micro.color = Tokens.INK_2
        canvas.drawText(lines[0], pad, pad + micro.textSize * 0.8f, micro)
        head.color = Tokens.INK_2
        canvas.drawText(lines[1], pad, Px(98).toFloat(), head)
        canvas.drawText(lines[2], pad, Px(138).toFloat(), head)
        canvas.drawText(lines[3], pad, height - pad, micro)
    }
}
