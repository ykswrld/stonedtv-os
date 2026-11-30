package os.cube.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import os.cube.design.DotSize
import os.cube.design.DotText
import os.cube.design.Motion
import os.cube.design.PlateDrawable
import os.cube.design.Tokens
import os.cube.design.Type
import kotlin.math.roundToInt

/**
 * The Sheet (§4.3): a bitten plate on the right, x 832–1216 × y 36–684, notch 16, over a flat
 * SCRIM (no blur). It covers exactly the plate zone, so the Readout ([keep]) stays clear and
 * never shifts. Header: MICRO INK_2 at y 60, TITLE at y 88. Rows: 64 px, BODY left, value
 * LABEL INK_2 right, 1 px RULE between; the current choice has a 10×10 INK square at x 24.
 * Rows are ordinary focusables (inversion + contour); the activity routes BACK and keeps
 * focus inside while open. [openAbout] is the one wide variant: the wordmark in DOT L.
 */
class ContextSheet(c: Context, private val keep: () -> Rect?) : FrameLayout(c) {
    data class Row(val label: String, val value: String = "", val current: Boolean = false,
                   val enabled: Boolean = true, val action: () -> Unit = {})

    private val panel = FrameLayout(c)
    private val body = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val micro: TextView = c.tv("", Type.MICRO, Tokens.INK_2)
    private val title: TextView = c.tv("", Type.TITLE, Tokens.INK)
    private val rowViews = ArrayList<View>()
    private val scrim = Paint()
    private var scrimF = 0f
    var isOpen = false; private set
    private var anchor: View? = null
    var onClosed: (() -> Unit)? = null

    init {
        visibility = GONE; clipChildren = false; isFocusable = false
        setWillNotDraw(false)
        panel.addView(body, LayoutParams(-1, -1))
        addView(panel, LayoutParams(Px(384), Px(648)).apply { leftMargin = Px(832); topMargin = Px(36) })
    }

    /** [h] 604 for the wide About panel: it ends at y 640, above the Readout. */
    private fun frame(x: Int, w: Int, h: Int = 648) {
        (panel.layoutParams as LayoutParams).apply { leftMargin = Px(x); width = Px(w); height = Px(h) }
        panel.background = PlateDrawable.rest(Px.s, Px(16).toFloat())
        panel.requestLayout()
    }

    private fun header(m: String, t: String) {
        body.removeAllViews(); rowViews.clear()
        micro.text = m; title.text = t
        (micro.parent as? android.view.ViewGroup)?.removeView(micro); (title.parent as? android.view.ViewGroup)?.removeView(title)
        body.addView(micro, LinearLayout.LayoutParams(-2, Px(24)).apply { leftMargin = Px(24); topMargin = Px(18) })
        body.addView(title, LinearLayout.LayoutParams(-1, Px(36)).apply { leftMargin = Px(24); rightMargin = Px(40); topMargin = Px(4) })
        body.addView(View(context), LinearLayout.LayoutParams(1, Px(20)))
    }

    fun open(anchor: View, header: String, heading: String, rows: List<Row>, focusIndex: Int) {
        this.anchor = anchor
        frame(832, 384, 648)
        header(header.uppercase(), heading)
        rows.take(7).forEach { r -> rowViews += row(r).also { body.addView(it, LinearLayout.LayoutParams(-1, Px(64)).apply { leftMargin = Px(16); rightMargin = Px(16) }) } }
        link()
        show(rowViews.getOrNull(focusIndex) ?: rowViews.firstOrNull())
    }

    /** О системе: the only place the wordmark, ATARAXIA · UNIT 01 and the version appear. */
    fun openAbout(anchor: View, version: String, lines: List<String>) {
        this.anchor = anchor
        frame(40, 1200, 604)
        header("О СИСТЕМЕ", "")
        body.removeView(title)
        val mark = DotText(context, Px(DotSize.L.pitch), Px(DotSize.L.dot)).apply { on = Tokens.INK; set("STONEDTV_OS") }
        body.addView(mark, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = Px(96) })
        body.addView(context.tv("ATARAXIA · UNIT 01", Type.LABEL, Tokens.INK), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Px(24); topMargin = Px(56) })
        body.addView(context.tv(version, Type.LABEL, Tokens.INK_2), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Px(24); topMargin = Px(8) })
        lines.forEach { body.addView(context.tv(it, Type.MICRO, Tokens.INK_2), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Px(24); topMargin = Px(8) }) }
        body.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
        val done = row(Row("Готово"))
        rowViews += done
        body.addView(done, LinearLayout.LayoutParams(Px(352), Px(64)).apply { leftMargin = Px(16); bottomMargin = Px(16) })
        link()
        show(done)
    }

    private fun link() {
        rowViews.forEach { it.id = View.generateViewId() }
        rowViews.forEachIndexed { i, v ->
            v.nextFocusUpId = rowViews[maxOf(0, i - 1)].id; v.nextFocusDownId = rowViews[minOf(rowViews.lastIndex, i + 1)].id
            v.nextFocusLeftId = v.id; v.nextFocusRightId = v.id
        }
    }

    private fun show(target: View?) {
        visibility = VISIBLE; isOpen = true
        panel.animate().cancel(); animate().cancel()
        val fast = Motion.fast
        panel.alpha = if (fast) 1f else 0f
        panel.translationX = if (fast) 0f else Px(24).toFloat()
        // withLayer: the rows are rasterised once and only composited while the alpha fades
        panel.animate().alpha(1f).translationX(0f).setDuration(if (fast) 0 else Motion.SHEET_IN).setInterpolator(Motion.EASE).withLayer().start()
        fadeScrim(1f, Motion.SCRIM)
        panel.post { target?.requestFocus() }   // after layout, so the contour lands on the row
    }

    private var scrimAnim: android.animation.ValueAnimator? = null
    private fun fadeScrim(to: Float, ms: Long) {
        scrimAnim?.cancel()
        scrimAnim = android.animation.ValueAnimator.ofFloat(scrimF, to).apply {
            duration = if (Motion.fast) 0 else ms
            addUpdateListener { scrimF = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        panel.animate().cancel()
        panel.animate().alpha(0f).setDuration(Motion.SHEET_OUT).withLayer().withEndAction { if (!isOpen) visibility = GONE }.start()
        fadeScrim(0f, Motion.SHEET_OUT)
        anchor?.takeIf { it.isAttachedToWindow }?.requestFocus()
        onClosed?.invoke()
    }

    fun contains(v: View?): Boolean = v != null && rowViews.contains(v)

    override fun onDraw(canvas: Canvas) {
        if (scrimF <= 0f) return
        canvas.save()
        keep()?.let { canvas.clipOutRect(it) }
        val c = Tokens.SCRIM
        scrim.color = c; scrim.alpha = ((c ushr 24) * scrimF).roundToInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)
        canvas.restore()
    }

    private fun row(r: Row): View {
        val label = context.tv(r.label, Type.BODY, if (r.enabled) Tokens.INK else Tokens.INK_2)
        val value = context.tv(r.value, Type.LABEL, Tokens.INK_2)
        val box = object : FrameLayout(context) {
            val rule = Paint().apply { color = Tokens.RULE }
            val fill = Paint().apply { color = Tokens.ACCENT }
            val mark = Paint()
            var f = 0f
            init { setWillNotDraw(false) }
            override fun onDraw(canvas: Canvas) {
                if (f > 0f) { fill.alpha = (255 * f).roundToInt(); canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill) }
                canvas.drawRect(0f, height - 1f, width.toFloat(), height.toFloat(), rule)
                if (r.current) {
                    mark.color = lerpColor(Tokens.INK, Tokens.ON_ACCENT, f)
                    val s = Px(10).toFloat(); val x = Px(8).toFloat(); val y = (height - s) / 2f
                    canvas.drawRect(x, y, x + s, y + s, mark)
                }
            }
        }
        box.addView(label, LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL).apply { leftMargin = Px(32) })
        box.addView(value, LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = Px(16) })
        val info = FocusInfo(Contour.Rect(Px(6)), null, reveal = false)
        box.makeFocusable(info) { f ->
            box.f = f; box.invalidate()
            label.setTextColor(lerpColor(if (r.enabled) Tokens.INK else Tokens.INK_2, Tokens.ON_ACCENT, f))
            value.setTextColor(lerpColor(Tokens.INK_2, Tokens.ON_ACCENT, f))
        }
        // close first: an action may open the next sheet or start an app from the anchor
        box.setOnClickListener { close(); if (r.enabled) r.action() }
        return box
    }
}
