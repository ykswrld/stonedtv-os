package os.cube.remote

import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import os.cube.design.Motion
import os.cube.design.PlateDrawable
import os.cube.design.Tokens
import os.cube.design.Type
import os.cube.design.phoneUnit
import os.cube.design.text

/**
 * The Sheet (§4.3/§4.4), phone edition: a bottom sheet — a flat PLATE (radius 0), flat SCRIM
 * over the rest (no blur). Rows are text + a 1 dp RULE; the selected row carries a 10×10 INK
 * square; a pressed row inverts. Replaces every AlertDialog.
 */
class Sheet(private val host: FrameLayout) {
    class Row(val title: String, val value: String = "", val selected: Boolean = false, val action: () -> Unit)

    private val c = host.context
    private val u = c.phoneUnit()
    private var root: FrameLayout? = null
    private var panel: LinearLayout? = null
    val open get() = root != null

    fun show(header: String, rows: List<Row>, extra: View? = null) {
        val p = panel ?: create()
        p.removeAllViews()
        p.addView(c.text(header, Type.P_MICRO, Tokens.INK_2, u), LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = c.dp(24); rightMargin = c.dp(32); topMargin = c.dp(20); bottomMargin = c.dp(8)
        })
        extra?.let { p.addView(it, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = c.dp(24); rightMargin = c.dp(24); bottomMargin = c.dp(8) }) }
        rows.forEachIndexed { i, r ->
            if (i > 0 || extra != null) p.addView(View(c).apply { setBackgroundColor(Tokens.RULE) }, LinearLayout.LayoutParams(-1, c.dp(1)))
            p.addView(row(r), LinearLayout.LayoutParams(-1, c.dp(56)))
        }
    }

    private fun pressable(rest: Int, down: Int) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(down)); addState(intArrayOf(), ColorDrawable(rest))
    }
    private fun inks(rest: Int) = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()), intArrayOf(Tokens.ON_INK, rest))

    private fun row(r: Row) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = pressable(0, Tokens.INK); isClickable = true
        // a row of a sheet that is fading out must not act again (a double tap = POWER twice)
        val owner = root
        setOnClickListener { if (root !== owner) return@setOnClickListener; Haptic.key(this); r.action() }
        contentDescription = listOf(r.title, r.value).filter { it.isNotEmpty() }.joinToString(", ")
        addView(View(c).apply {
            background = pressable(Tokens.INK, Tokens.ON_INK); isDuplicateParentStateEnabled = true
            visibility = if (r.selected) View.VISIBLE else View.INVISIBLE
        }, LinearLayout.LayoutParams(c.dp(10), c.dp(10)).apply { leftMargin = c.dp(24) })
        addView(c.text(r.title, Type.P_BODY, Tokens.INK, u).apply { setTextColor(inks(Tokens.INK)); isDuplicateParentStateEnabled = true },
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = c.dp(14) })
        if (r.value.isNotEmpty()) addView(c.text(r.value, Type.P_LABEL, Tokens.INK_2, u).apply { setTextColor(inks(Tokens.INK_2)); isDuplicateParentStateEnabled = true },
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = c.dp(12); rightMargin = c.dp(24) })
    }

    private fun create(): LinearLayout {
        val scrim = View(c).apply { setBackgroundColor(Tokens.SCRIM); isClickable = true; setOnClickListener { v -> if (v.parent === root) dismiss() } }
        val p = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = PlateDrawable(Tokens.PLATE)
            setPadding(0, 0, 0, c.dp(24)); isClickable = true
        }
        val r = FrameLayout(c).apply {
            addView(scrim, FrameLayout.LayoutParams(-1, -1))
            addView(p, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        host.addView(r, FrameLayout.LayoutParams(-1, -1))
        root = r; panel = p
        if (!Motion.fast) {
            scrim.alpha = 0f; scrim.animate().alpha(1f).setDuration(Motion.SCRIM).start()
            p.alpha = 0f; p.translationY = c.dp(24).toFloat()
            p.animate().alpha(1f).translationY(0f).setDuration(Motion.SHEET_IN).setInterpolator(Motion.EASE).start()
        }
        return p
    }

    fun dismiss() {
        val r = root ?: return
        root = null; panel = null
        c.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(r.windowToken, 0)
        r.isEnabled = false
        r.animate().alpha(0f).setDuration(Motion.SHEET_OUT).withEndAction { host.removeView(r) }.start()
    }
}
