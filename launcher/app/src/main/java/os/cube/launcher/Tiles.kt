package os.cube.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.view.View
import os.cube.design.PlateDrawable
import os.cube.design.Tokens
import kotlin.math.roundToInt

/** Icon tint that only allocates when the colour actually changes. */
private class Tint {
    private var color = 0
    private var filter: PorterDuffColorFilter? = null
    fun of(c: Int): PorterDuffColorFilter {
        if (filter == null || c != color) { color = c; filter = PorterDuffColorFilter(c, PorterDuff.Mode.SRC_IN) }
        return filter!!
    }
}

/**
 * App circle (§5.1) — goes *into* the TV. Rest: PLATE disc (light theme: 2 px RULE outline),
 * icon INK. Focus: INK disc, icon ON_INK (cross-faded). Only installed apps get a circle («Ещё»).
 * Drawn in one view: no children, no layout on focus.
 *
 * @param iconPx vector icon size in px (48 home, 40 «Ещё»); dot glyphs keep their exact size
 */
class AppCircle(c: Context, icon: Drawable, private val iconPx: Int, info: FocusInfo) : View(c) {
    private val icon = icon
    private val rest: Drawable = PlateDrawable.circleRest(Px.s)
    private val focus = PlateDrawable.circleFocus()
    private val tint = Tint()
    private var f = 0f

    init { makeFocusable(info) { f = it; invalidate() } }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        rest.setBounds(0, 0, w, h); focus.setBounds(0, 0, w, h)
        val iw = if (icon is DotGlyphDrawable) icon.intrinsicWidth else iconPx
        val ih = if (icon is DotGlyphDrawable) icon.intrinsicHeight else iconPx
        icon.setBounds((w - iw) / 2, (h - ih) / 2, (w - iw) / 2 + iw, (h - ih) / 2 + ih)
    }

    override fun onDraw(canvas: Canvas) {
        if (f < 1f) rest.draw(canvas)
        if (f > 0f) { focus.alpha = (255 * f).roundToInt(); focus.draw(canvas) }
        icon.colorFilter = tint.of(lerpColor(Tokens.INK, Tokens.ON_ACCENT, f))
        icon.draw(canvas)
    }

    override fun hasOverlappingRendering() = false
}

/**
 * System plate (BLOCK / SIGNAL footer): icon 24 + mono caps label on a PLATE_2 plate. Focus
 * fills SIGNAL. State lives on the plate: [sleepLit] 0…12 = a lane of cells along the bottom (one
 * goes out per 1/12 of the time; -1 = timer off), [bt] = a 6×6 square top-right (BT speaker).
 */
class SystemPlate(c: Context, private val icon: Drawable, label: String, info: FocusInfo) : View(c) {
    var sleepLit = -1; set(v) { if (field != v) { field = v; invalidate() } }
    var bt = false; set(v) { if (field != v) { field = v; invalidate() } }
    private val tint = Tint()
    private val fill = Paint()
    private val text = monoPaint(12)
    private var f = 0f
    private val labelUp = label.uppercase()
    private var textW = -1
    private var labelFit = ""

    init { makeFocusable(info) { f = it; invalidate() } }

    override fun onDraw(canvas: Canvas) {
        if (width != textW) { textW = width; labelFit = ellip(labelUp, text, (width - Px(12) - Px(22) - Px(20)).toFloat()) }
        val w = width.toFloat(); val h = height.toFloat()
        fill.color = lerpColor(Tokens.PLATE_2, Tokens.ACCENT, f)
        canvas.drawRect(0f, 0f, w, h, fill)
        val ink = lerpColor(Tokens.INK, Tokens.ON_ACCENT, f)
        val s = Px(22); val x = Px(12); val y = (height - s) / 2
        icon.setBounds(x, y, x + s, y + s)
        icon.colorFilter = tint.of(ink)
        icon.draw(canvas)
        text.color = ink
        canvas.drawText(labelFit, (x + s + Px(10)).toFloat(), h / 2 - (text.ascent() + text.descent()) / 2, text)
        if (sleepLit > 0) {
            fill.color = ink
            val cw = Px(6).toFloat(); val gap = Px(2).toFloat()
            for (i in 0 until sleepLit) { val cx = Px(12) + i * (cw + gap); canvas.drawRect(cx, h - Px(6), cx + cw, h - Px(3), fill) }
        }
        if (bt) { fill.color = ink; canvas.drawRect(w - Px(14), Px(8).toFloat(), w - Px(8), Px(14).toFloat(), fill) }
    }

    override fun hasOverlappingRendering() = false
}
