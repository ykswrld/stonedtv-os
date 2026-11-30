package os.cube.design

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The Readout (§5.4): the one place names live. Fixed geometry — everything is drawn in
 * [onDraw] of this one fixed-size view, so a text change never re-lays out anything.
 *
 *   [ NAME  DOT, INK, left ]                         [ STATE  LABEL INK_2, right ]
 *
 * LIVE / ERROR: the whole zone becomes a RED bitten plate (notch = one DOT pitch of the text it
 * carries) with ON_RED text. Live contents are kept per [RedOwner.Owner]; the highest in
 * [priority] that this view holds is shown, and its claim is made through [RedOwner].
 *
 * @param unit   grid unit → px (TV: Px.s, phone: density)
 * @param size   DOT size of the name (TV: DotSize.M, phone: DotSize.P_M)
 * @param label  style of the right slot
 * @param notch  notch of the live plate, in units (TV 16, phone 8)
 * @param inset  horizontal text inset while live, in units
 */
class ReadoutView(
    c: Context,
    private val unit: Float,
    size: DotSize.Size = DotSize.M,
    private val label: TextStyle = Type.LABEL,
    notch: Float = 16f,
    private val inset: Float = 16f,
) : View(c) {
    class Live(val name: String, val right: String)

    /** TV steal order (§2): ERROR > SLEEP > LINK > BOOT. The phone may pass its own. */
    var priority: List<RedOwner.Owner> = listOf(RedOwner.Owner.ERROR, RedOwner.Owner.LINK_LOST, RedOwner.Owner.LIVE_MIC,
        RedOwner.Owner.LIVE_KBD, RedOwner.Owner.LIVE_PAIR, RedOwner.Owner.SLEEP, RedOwner.Owner.LINK, RedOwner.Owner.BOOT)

    private val pitch = max(2, (size.pitch * unit).roundToInt())
    private val ui = Handler(Looper.getMainLooper())
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = label.face(); textSize = label.size * unit; letterSpacing = label.tracking; fontFeatureSettings = "tnum"
    }
    private val livePlate = PlateDrawable.live(notch * unit)
    /** The name: Sofia Sans Extra Condensed 900, caps (BLOCK / SIGNAL — was the DOT font). */
    private val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Faces.display; textSize = 7 * pitch * 0.82f; letterSpacing = 0.01f
    }
    /** Half of (ascent + descent) of each paint: fixed, since face and size never change. */
    private val nameMid: Float
    private val rightMid: Float
    private var drawnName = ""

    // resting content
    private var name = ""
    private var dim = false
    private var right = ""
    private var rightColor = Tokens.INK_2
    // what the right slot reverts to after a status token
    private var restingRight = ""
    private var restingColor = Tokens.INK_2
    private var restingName = ""
    private var restingDim = false
    private var statusOn = false
    private var nameFlash = false

    private val lives = HashMap<RedOwner.Owner, Live>()
    private val liveTimers = HashMap<RedOwner.Owner, Runnable>()

    // geometry of the drawn text (rebuilt when content or size changes)
    private var drawnRight = ""
    private var nameY = 0f
    private var rightX = 0f
    private var rightY = 0f
    private var dirty = true

    private val revert = Runnable { statusOn = false; setRightNow(restingRight, restingColor) }
    private val revertName = Runnable { nameFlash = false; name = restingName; dim = restingDim; dirty = true; invalidate() }

    init {
        isFocusable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val fm = Paint.FontMetrics()
        namePaint.getFontMetrics(fm); nameMid = (fm.ascent + fm.descent) / 2f
        textPaint.getFontMetrics(fm); rightMid = (fm.ascent + fm.descent) / 2f
    }

    /** The focused thing. [reveal] is kept for source compatibility; the column reveal is gone. */
    @Suppress("UNUSED_PARAMETER")
    fun show(name: String, right: String = "", dim: Boolean = false, rightColor: Int = Tokens.INK_2, reveal: Boolean = false) {
        ui.removeCallbacks(revertName); ui.removeCallbacks(revert)
        statusOn = false; nameFlash = false
        val n = name.uppercase()
        if (n != this.name || dim != this.dim) { this.name = n; this.dim = dim; dirty = true }
        restingName = n; restingDim = dim
        restingRight = right; restingColor = rightColor
        setRightNow(right, rightColor)
        invalidate()
    }

    /** Temporarily replace the right slot with a token (replaces every Toast), then revert. */
    fun status(token: String, ms: Long = 2400, color: Int = Tokens.INK_2) {
        ui.removeCallbacks(revert)
        statusOn = true
        setRightNow(token, color)
        ui.postDelayed(revert, ms)
    }

    /** End a running status token now and show the resting right slot. */
    fun clearStatus() { ui.removeCallbacks(revert); statusOn = false; setRightNow(restingRight, restingColor) }

    /** New resting value for the right slot; a running status keeps showing until it expires. */
    fun refreshRight(text: String, color: Int = Tokens.INK_2) {
        restingRight = text; restingColor = color
        if (!statusOn) setRightNow(text, color)
    }

    /** Temporarily replace the name (e.g. "СОН 30"), then go back to the focused name. */
    fun flash(name: String, ms: Long = 2400) {
        ui.removeCallbacks(revertName)
        nameFlash = true
        this.name = name.uppercase(); this.dim = false; dirty = true
        ui.postDelayed(revertName, ms)
        invalidate()
    }

    /** Live / error: the zone turns into the red bitten plate. [ms] > 0 clears it by itself. */
    fun live(owner: RedOwner.Owner, name: String, right: String = "", ms: Long = 0) {
        val prev = lives[owner]
        lives[owner] = Live(name.uppercase(), right)
        liveTimers.remove(owner)?.let(ui::removeCallbacks)
        if (ms > 0) Runnable { clearLive(owner) }.also { liveTimers[owner] = it; ui.postDelayed(it, ms) }
        if (prev == null) RedOwner.claim(owner)
        dirty = true; invalidate()
    }

    fun clearLive(owner: RedOwner.Owner) {
        liveTimers.remove(owner)?.let(ui::removeCallbacks)
        if (lives.remove(owner) != null) { RedOwner.release(owner); dirty = true; invalidate() }
    }

    private fun shownLive(): Live? = priority.firstOrNull { lives.containsKey(it) }?.let { lives[it] }

    private fun setRightNow(t: String, color: Int) {
        val u = t.uppercase()
        if (u != right || color != rightColor) { right = u; rightColor = color; dirty = true; invalidate() }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        livePlate.setBounds(0, 0, w, h); dirty = true
    }

    /** Lay out the name to the room the right slot leaves: whole characters, ".." when cut. */
    private fun rebuild(live: Live?) {
        dirty = false
        val pad = if (live != null) inset * unit else 0f
        val r = live?.right?.uppercase() ?: right
        val gap = 24f * unit
        val maxRight = width * 0.5f
        drawnRight = if (r.isEmpty()) "" else TextUtils.ellipsize(r, textPaint, maxRight, TextUtils.TruncateAt.END).toString()
        val rightW = if (drawnRight.isEmpty()) 0f else textPaint.measureText(drawnRight)
        val rw = if (drawnRight.isEmpty()) 0f else rightW + gap
        val room = max(0f, width - 2 * pad - rw)
        drawnName = TextUtils.ellipsize(live?.name ?: name, namePaint, room, TextUtils.TruncateAt.END).toString()
        nameY = height / 2f - nameMid
        rightY = height / 2f - rightMid
        rightX = width - pad - rightW
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0) return
        val live = shownLive()
        if (dirty) rebuild(live)
        if (live != null) livePlate.draw(canvas)
        if (drawnName.isNotEmpty()) {
            namePaint.color = when { live != null -> Tokens.ON_RED; dim -> Tokens.INK_3; else -> Tokens.INK }
            canvas.drawText(drawnName, if (live != null) inset * unit else 0f, nameY, namePaint)
        }
        if (drawnRight.isNotEmpty()) {
            textPaint.color = if (live != null) Tokens.ON_RED else rightColor
            canvas.drawText(drawnRight, rightX, rightY, textPaint)
        }
    }

    override fun onDetachedFromWindow() {
        ui.removeCallbacksAndMessages(null)
        lives.keys.toList().forEach { RedOwner.release(it) }
        lives.clear(); liveTimers.clear()
        super.onDetachedFromWindow()
    }

    override fun hasOverlappingRendering() = false
}
