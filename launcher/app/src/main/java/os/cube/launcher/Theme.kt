package os.cube.launcher

import android.content.Context
import os.cube.design.Tokens
import java.util.Calendar

/**
 * Theme mode only — colours live in os.cube.design.Tokens. Mode: 0 auto (dark DARK_FROM–DARK_TO),
 * 1 light, 2 dark. [dark] is resolved once per activity creation and loaded into Tokens;
 * [resolveDark] tells whether a flip is due.
 */
object Theme {
    const val DARK_FROM = 17
    const val DARK_TO = 8
    var mode = 0
        private set
    var dark = false
        private set

    private fun prefs(c: Context) = c.getSharedPreferences("cube", Context.MODE_PRIVATE)

    fun load(c: Context) {
        val p = prefs(c)
        if (!p.contains("theme") && p.contains("dark")) {            // migrate old boolean
            p.edit().putInt("theme", if (p.getBoolean("dark", false)) 2 else 1).remove("dark").apply()
        }
        mode = p.getInt("theme", 0)
        dark = resolveDark()
        Tokens.load(dark)
    }

    fun resolveDark(): Boolean = when (mode) {
        1 -> false
        2 -> true
        else -> Calendar.getInstance().get(Calendar.HOUR_OF_DAY).let { it >= DARK_FROM || it < DARK_TO }
    }

    fun set(c: Context, m: Int) { mode = m; prefs(c).edit().putInt("theme", mode).apply() }

    val modeName get() = when (mode) { 1 -> "СВЕТЛАЯ"; 2 -> "ТЁМНАЯ"; else -> "АВТО" }

    /** BG of the theme that [resolveDark] would pick now (the veil colour before a flip). */
    fun nextBg(): Int = if (resolveDark()) 0xFF000000.toInt() else 0xFFD9D4CC.toInt()
}
