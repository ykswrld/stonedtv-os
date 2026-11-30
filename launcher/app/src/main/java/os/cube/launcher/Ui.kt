package os.cube.launcher

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.TextView
import os.cube.design.Motion
import os.cube.design.TextStyle
import os.cube.design.Tokens
import os.cube.design.text
import kotlin.math.roundToInt

/** Layout is specified in px of a 1280×720 output; scale for other outputs. */
object Px {
    var s = 1f
    fun init(c: Context) { s = c.resources.displayMetrics.widthPixels / 1280f }
    operator fun invoke(v: Number) = (v.toFloat() * s).roundToInt()
}

/** A single-line TV text view in a §3 style (sizes in grid px). */
fun Context.tv(s: String, style: TextStyle, color: Int): TextView = text(s, style, color, Px.s)

private val argb = ArgbEvaluator()
fun lerpColor(a: Int, b: Int, f: Float): Int = if (f <= 0f) a else if (f >= 1f) b else argb.evaluate(f, a, b) as Int

/**
 * What the activity needs to know about a focusable: contour shape and Readout content.
 * [name] null = leave the Readout alone (sheet rows). [reveal]: app and plate names only.
 */
class FocusInfo(
    val contour: Contour,
    var name: String?,
    var right: () -> String = { "" },
    var dim: Boolean = false,
    val reveal: Boolean = true,
)

fun View.focusInfo(): FocusInfo? = getTag(R.id.focus_info) as? FocusInfo

/**
 * Focus = inversion + the dot contour (§5.3). [paint] receives the inversion amount 0…1, which
 * cross-fades in FOCUS_FADE with EASE, or jumps while a key repeats. Never scales on focus.
 */
fun View.makeFocusable(info: FocusInfo, paint: (Float) -> Unit) {
    isFocusable = true; isClickable = true
    isFocusableInTouchMode = false
    defaultFocusHighlightEnabled = false
    stateListAnimator = null
    elevation = 0f
    setTag(R.id.focus_info, info)
    var f = 0f
    var anim: ValueAnimator? = null
    paint(0f)
    setOnFocusChangeListener { _, has ->
        anim?.cancel()
        val to = if (has) 1f else 0f
        if (Motion.fast || !isAttachedToWindow) { f = to; paint(f); return@setOnFocusChangeListener }
        anim = ValueAnimator.ofFloat(f, to).apply {
            duration = Motion.FOCUS_FADE; interpolator = Motion.EASE
            addUpdateListener { f = it.animatedValue as Float; paint(f) }
            start()
        }
    }
}

/** Status rail (§5.5): MICRO "KEY VALUE · KEY VALUE", keys INK_2, values INK. Real values only. */
object Status {
    fun online(c: Context): Boolean = runCatching {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(true)

    fun btName(c: Context): String? {
        val am = c.getSystemService(AudioManager::class.java) ?: return null
        val dev = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || (Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
        } ?: return null
        return dev.productName?.toString()?.trim().orEmpty().ifBlank { "ЕСТЬ" }.uppercase().take(12)
    }

    /** Private DNS: "ADGUARD", "ВКЛ" or null when off. */
    fun dns(c: Context): String? {
        if (Settings.Global.getString(c.contentResolver, "private_dns_mode") != "hostname") return null
        val spec = Settings.Global.getString(c.contentResolver, "private_dns_specifier").orEmpty()
        return if (spec.contains("adguard", ignoreCase = true)) "ADGUARD" else "ВКЛ"
    }

    fun rail(online: Boolean, bt: String?, dns: String?): CharSequence {
        val b = SpannableStringBuilder()
        fun item(k: String, v: String) {
            if (b.isNotEmpty()) b.append("  ·  ").also { b.setSpan(ForegroundColorSpan(Tokens.INK_3), b.length - 5, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            b.append(k).also { b.setSpan(ForegroundColorSpan(Tokens.INK_2), b.length - k.length, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            b.append(" ").append(v).also { b.setSpan(ForegroundColorSpan(Tokens.INK), b.length - v.length, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        }
        item("СЕТЬ", if (online) "ЕСТЬ" else "—")
        if (bt != null) item("BT", bt)
        if (dns != null) item("DNS", dns)
        return b
    }
}
