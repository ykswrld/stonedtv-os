package os.cube.design

import android.view.animation.PathInterpolator

/** Shared motion tokens (§7). No parallax, bounce, glitch or idle loops. */
object Motion {
    val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)
    const val FOCUS_FADE = 120L
    const val PRESS_DOWN = 80L
    const val PRESS_UP = 120L
    const val SHEET_IN = 160L
    const val SHEET_OUT = 120L
    const val SCRIM = 120L
    const val SHAKE = 180L
    const val MARCH_STEP = 90L
    const val MARCH_MAX = 8000L
    const val METER_STEP = 80L
    const val VEIL_IN = 600L
    const val VEIL_OUT = 320L
    /** True while a key auto-repeats: jump to end states, animate nothing. */
    @JvmStatic var fast = false
    /** Stepped progress: floor(t·n)/n — for dot reveals and meters. */
    fun step(t: Float, n: Int) = kotlin.math.floor(t * n) / n
}
