package os.cube.launcher

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import os.cube.design.DotFont
import os.cube.design.DotSize
import os.cube.design.DotText
import os.cube.design.Faces
import os.cube.design.FieldDrawable
import os.cube.design.Motion
import os.cube.design.ReadoutView
import os.cube.design.RedOwner
import os.cube.design.Tokens
import os.cube.design.Type
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.random.Random

/**
 * StonedTV_OS home (§4.1). Absolute layout on a 1280×720 px grid (content x 64–1216):
 *
 *   RAIL   y36–60   status, right-aligned; RULE 2 px at y68
 *   HERO   y112–238 clock DOT L · date · two weather lines right-aligned
 *   APPS   7 circles Ø112, cy 400 (MODE B: shelf rows at y300, circles at cy 456)
 *   BAR    Readout x64–792 · plates ЕЩЁ ЗВУК СОН НАСТРОЙКИ at x832/932/1032/1132
 *
 * Focus = inversion + a static dot contour; names live in the Readout. Idle is colourless and
 * still: one clock update per minute (system TIME_TICK). After 3 min without input the screen
 * goes ambient — a DOT XL clock bottom-left on black.
 */
class MainActivity : Activity() {
    companion object {
        private var booted = false
        /** One background thread for all IO (weather, package scans). */
        private val io = Executors.newSingleThreadExecutor()
        /** Keys that still do their job in ambient (media, voice search, volume) while also waking it. */
        private val PASS_KEYS = setOf(
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
        )
        private const val AMBIENT_MS = 3 * 60_000L
        private const val REFOCUS_AFTER = 15 * 60_000L
        /** App blocks: 156 wide, 8 apart, centred whatever their number; panel y416–612. */
        private const val BLOCK_W = 148
        private const val BLOCK_H = 168
        private const val BLOCK_Y = 436
        private const val BLOCK_GAP = 18
        private fun tileX(i: Int) = Math.round(640 - (Apps.home.size * (BLOCK_W + BLOCK_GAP) - BLOCK_GAP) / 2f + i * (BLOCK_W + BLOCK_GAP))
        private fun tileCx(i: Int) = tileX(i) + BLOCK_W / 2
        /** Footer plates, right-aligned to x1216. */
        private const val PLATE_W = 136
        private val PLATE_X = IntArray(4) { 1216 - (4 - it) * PLATE_W - (3 - it) * 8 }
        private const val FOOT_Y = 640
        /** «Продолжить»: the big block, then two mini rows under it. */
        private const val CONT_X = 664
        private const val CONT_Y = 112
        private const val CONT_W = 552
        private const val CONT_H = 188
        private val MINI_X = intArrayOf(664, 948)
        private const val MINI_Y = 316
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var rail: LinearLayout
    private lateinit var codeLine: TextView
    private lateinit var emptyCont: EmptyContinue
    private lateinit var clock: TextView
    private lateinit var date: TextView
    private lateinit var wxPict: ImageView
    private lateinit var wxToday: TextView
    private lateinit var wxTomorrow: TextView
    private lateinit var readout: ReadoutView
    private lateinit var veil: View
    private lateinit var ambientLayer: FrameLayout
    private lateinit var ambClock: TextView
    private lateinit var ambDate: TextView
    private lateinit var sheet: ContextSheet
    private lateinit var contour: FocusContour
    private var boot: View? = null
    private val tiles = ArrayList<AppBlock>()
    private val plates = ArrayList<SystemPlate>()
    private val shelfRows = ArrayList<View>()
    /** The entries the shelf rows show (same order), and which of them were live when built. */
    private var shelfEntries: List<WatchHistory.Entry> = emptyList()
    private var shelfLive: List<Boolean> = emptyList()
    /** The «Продолжить» art: one file per pkg + title, never rewritten, so its path is the key. */
    private var artKey: String? = null
    private var artBmp: android.graphics.Bitmap? = null
    /** App labels for shelf tags (other apps' Resources are costly to open); cleared on package events. */
    private val appTags = HashMap<String, String>()
    private val keepRect = Rect()
    private var tileSignature = ""
    private var shelfMode = false
    private var allAppsCount = 0
    private var builtDark = false
    private var pressed: View? = null
    private var longPressed = false
    private var shelfSig: String? = null
    private var resumed = false
    private var pausedAt = 0L
    private var appsDirty = true
    private var idleShown = false
    private var ambient = false
    private var themeFlipDue = false
    private var flipping = false
    private var weatherInFlight = false
    private var online = true
    private var btName: String? = null
    private var launching: View? = null
    private var launchAt = 0L
    private var offlineTap: Pair<View, Long>? = null
    private var dpadRepeat = false
    private var booting = false
    private var vertical: Triple<View, View, Int>? = null   // from, to, keyCode: makes up/down reversible

    private var timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private var dateFmt = SimpleDateFormat("EE d MMM", Locale("ru"))

    private val timeReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action != Intent.ACTION_TIME_TICK) {
                val tz = TimeZone.getDefault()
                timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault()).apply { timeZone = tz }
                dateFmt = SimpleDateFormat("EE d MMM", Locale("ru")).apply { timeZone = tz }
            }
            onMinute(tick = i.action == Intent.ACTION_TIME_TICK)
        }
    }
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // an update is REMOVED(replacing) + ADDED + REPLACED: skip the first, fold the rest into one pass
            if (i.action == Intent.ACTION_PACKAGE_REMOVED && i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            appsDirty = true
            ui.removeCallbacks(pkgRefresh); ui.postDelayed(pkgRefresh, 500)
        }
    }
    private val pkgRefresh = Runnable { appTags.clear(); fillApps(); refreshAppCount(); refreshShelf() }
    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) =
            setOnline(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
        override fun onLost(n: Network) = setOnline(false)
    }
    private val audioCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = updateBt(announce = true)
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = updateBt(announce = false)
    }
    private var receiversOn = false

    private val idle = Runnable { showIdle() }
    private val ambientIn = Runnable { enterAmbient() }
    private val sleepTick = Runnable { updateSleepLive() }
    private val launchTimeout = Runnable {
        if (launching == null) return@Runnable
        launching = null
        contour.march(false); contour.shake()
        readout.live(RedOwner.Owner.ERROR, "НЕ ОТКРЫЛОСЬ", "", 3000)
    }
    private val linkListener: () -> Unit = { ui.post { if (!isDestroyed && LinkSignal.consume()) linkFlash() } }

    // ── lifecycle ────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        Theme.load(this)
        builtDark = Theme.dark
        Px.init(this); Faces.init(this)
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(FieldDrawable())
        setContentView(build())
        // after a theme flip the new home starts under an opaque veil: no frame of content before it
        if (savedInstanceState?.getBoolean("veil") == true) {
            veil.background = ColorDrawable(Tokens.BG); veil.alpha = 1f; veil.visibility = View.VISIBLE; veil.bringToFront()
        }
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, now -> onFocus(now) }
        val first = !booted && savedInstanceState == null
        booted = true
        restoreShelfCache()
        fillApps()
        preferredTile()?.isFocusedByDefault = true
        LinkSignal.listener = linkListener
        val restore = savedInstanceState?.getString("focus")
        when {
            first -> bootSequence()
            else -> root.post {
                onMinute(tick = false)
                (restore?.let(::viewForKey) ?: preferredTile())?.requestFocus()
                currentFocus?.let(::onFocus)
                if (savedInstanceState?.getBoolean("veil") == true) liftVeil(Tokens.BG, Motion.VEIL_OUT)
            }
        }
    }

    override fun onDestroy() {
        if (LinkSignal.listener === linkListener) LinkSignal.listener = null
        super.onDestroy()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        currentFocus?.let(::keyForView)?.let { out.putString("focus", it) }
        out.putBoolean("veil", flipping)
    }

    private fun keyForView(v: View): String? = when {
        tiles.indexOf(v) >= 0 -> "t${tiles.indexOf(v)}"
        plates.indexOf(v) >= 0 -> "p${plates.indexOf(v)}"
        shelfRows.indexOf(v) >= 0 -> "s${shelfRows.indexOf(v)}"
        else -> null
    }

    private fun viewForKey(k: String): View? {
        val i = k.drop(1).toIntOrNull() ?: return null
        return when (k[0]) { 't' -> tiles.getOrNull(i); 'p' -> plates.getOrNull(i); 's' -> shelfRows.getOrNull(i); else -> null }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        Theme.load(this)
        if (Theme.dark != builtDark) { Tokens.load(builtDark); flipTheme(); return }
        SleepTimer.restore(this)
        registerReceivers()
        fillApps()
        watchPrefs.registerOnSharedPreferenceChangeListener(watchChanged)
        refreshShelf()
        refreshWeather()
        renderStatus()
        onMinute(tick = false)
        armIdle()
        if (appsDirty) refreshAppCount()
        if (pausedAt != 0L && SystemClock.elapsedRealtime() - pausedAt > REFOCUS_AFTER && !sheet.isOpen) preferredTile()?.requestFocus()
        if (!online) readout.live(RedOwner.Owner.ERROR, "НЕТ СЕТИ", "", 2400)
        if (LinkSignal.consume()) linkFlash()
        reattach()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        pausedAt = SystemClock.elapsedRealtime()
        appsDirty = true   // package events are not received while away: recount on the next resume
        watchPrefs.unregisterOnSharedPreferenceChangeListener(watchChanged)
        ui.removeCallbacks(launchTimeout); ui.removeCallbacks(sleepTick); ui.removeCallbacks(pkgRefresh)
        launching = null; contour.march(false); readout.clearStatus()
        if (sheet.isOpen) sheet.close()
        exitAmbient(animate = false)
        finishBoot()
        // last: exitAmbient and finishBoot reach onFocus → armIdle, which would post these again
        ui.removeCallbacks(idle); ui.removeCallbacks(ambientIn)
        unregisterReceivers()
    }

    private fun registerReceivers() {
        if (receiversOn) return
        receiversOn = true
        val time = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK); addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        val pkg = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED); addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(timeReceiver, time, Context.RECEIVER_NOT_EXPORTED)
            registerReceiver(packageReceiver, pkg, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(timeReceiver, time)
            @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(packageReceiver, pkg)
        }
        online = Status.online(this)
        runCatching { getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(netCallback, ui) }
        runCatching { getSystemService(AudioManager::class.java).registerAudioDeviceCallback(audioCallback, ui) }
    }

    private fun unregisterReceivers() {
        if (!receiversOn) return
        receiversOn = false
        runCatching { unregisterReceiver(timeReceiver) }; runCatching { unregisterReceiver(packageReceiver) }
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(netCallback) }
        runCatching { getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(audioCallback) }
    }

    @Deprecated("Home must not close on Back")
    override fun onBackPressed() { if (sheet.isOpen) sheet.close() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // HOME while already on home: back to the last-used app's circle. Coming back from an app keeps focus.
        if (Intent.ACTION_MAIN == intent.action && resumed) {
            if (sheet.isOpen) sheet.close()
            exitAmbient(animate = true); preferredTile()?.requestFocus()
        }
    }

    // ── layout ───────────────────────────────────────────────────────────

    private fun FrameLayout.place(v: View, x: Int, y: Int, w: Int = -2, h: Int = -2, at: Int = -1): View {
        val lp = FrameLayout.LayoutParams(if (w > 0) Px(w) else w, if (h > 0) Px(h) else h).apply { leftMargin = Px(x); topMargin = Px(y) }
        if (at >= 0) addView(v, at, lp) else addView(v, lp)
        return v
    }

    private fun build(): View {
        root = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }

        // TOP BAR: wordmark + unit tag left, status chips right
        val mark = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        mark.addView(tv("STONEDTV_OS", Type.NAME, Tokens.INK).apply { setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Px(28).toFloat()) })
        mark.addView(chip("UNIT 01", Tokens.CHIP, Tokens.ON_CHIP), LinearLayout.LayoutParams(-2, Px(26)).apply { marginStart = Px(12) })
        root.place(mark, 64, 36, -2, 32)
        rail = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        root.addView(rail, FrameLayout.LayoutParams(-2, Px(32), Gravity.END or Gravity.TOP).apply { topMargin = Px(36); rightMargin = Px(64) })

        // HERO: the clock in Sofia 900, date + today's weather, tomorrow, the machine line
        clock = tv("", Type.CLOCK, Tokens.INK).apply { isAllCaps = false }
        root.place(clock, 58, 92, 560, 240)
        clock.gravity = Gravity.TOP
        val line1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        date = tv("", Type.LABEL, Tokens.INK)
        wxPict = ImageView(this).apply { visibility = View.GONE }
        wxToday = tv("", Type.LABEL, Tokens.INK_2)
        line1.addView(date)
        line1.addView(wxPict, LinearLayout.LayoutParams(-2, -2).apply { marginStart = Px(24); marginEnd = Px(10) })
        line1.addView(wxToday)
        root.place(line1, 64, 296, 580, 30)
        wxTomorrow = tv("", Type.LABEL, Tokens.INK_3)
        line1.addView(wxTomorrow, LinearLayout.LayoutParams(-2, -2).apply { marginStart = Px(14) })
        val code = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        code.addView(Barcode(this), LinearLayout.LayoutParams(Px(64), Px(16)))
        codeLine = tv("", Type.MICRO, Tokens.INK_2)
        code.addView(codeLine, LinearLayout.LayoutParams(-2, -2).apply { marginStart = Px(12) })
        root.place(code, 64, 346, 560, 24)

        // «Продолжить» placeholder (the real blocks come from the watch history)
        emptyCont = EmptyContinue(this)
        root.place(emptyCont, CONT_X, CONT_Y, CONT_W, CONT_H)

        // FOOTER: one PLATE band to the bottom edge; Readout left, four system plates right
        root.place(View(this).apply { setBackgroundColor(Tokens.PLATE) }, 0, FOOT_Y, 1280, 80)
        root.place(View(this).apply { setBackgroundColor(Tokens.RULE) }, 0, FOOT_Y, 1280, 1)
        readout = ReadoutView(this, Px.s, DotSize.M)
        root.place(readout, 64, FOOT_Y + 12, PLATE_X[0] - 64 - 24, 52)
        Apps.quick.forEachIndexed { k, q ->
            val info = FocusInfo(Contour.Rect(Px(6)), q.title, { quickRight(q) })
            val plate = SystemPlate(this, Glyphs.drawable(this, q.glyph), q.title, info).apply {
                id = View.generateViewId()
                setOnClickListener { onQuick(q, this) }
            }
            plates += plate
            root.place(plate, PLATE_X[k], FOOT_Y + 16, PLATE_W, 44)
        }

        sheet = ContextSheet(this) { keepRect.apply { set(readout.left, readout.top, readout.right, readout.bottom) } }
        sheet.onClosed = { if (resumed) armIdle() }   // a theme flip held by the open sheet runs 8 s later
        root.addView(sheet, FrameLayout.LayoutParams(-1, -1))
        contour = FocusContour(this)
        root.addView(contour, FrameLayout.LayoutParams(-1, -1))

        // AMBIENT: a DOT XL clock hard left, bottom-anchored at y684, date above it, on black
        ambientLayer = FrameLayout(this).apply { visibility = View.GONE; setBackgroundColor(0xFF000000.toInt()) }
        ambClock = tv("", Type.CLOCK, Tokens.AMBIENT).apply { isAllCaps = false; setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Px(300).toFloat()) }
        ambDate = tv("", Type.LABEL, Tokens.AMBIENT)
        ambientLayer.place(ambDate, 64, 684 - 250 - 16 - 28)
        ambientLayer.place(ambClock, 52, 684 - 262, 760, 270)
        root.addView(ambientLayer, FrameLayout.LayoutParams(-1, -1))

        // veil: the theme flip's cross-fade layer
        veil = View(this).apply { visibility = View.GONE }
        root.addView(veil, FrameLayout.LayoutParams(-1, -1))
        // the contour follows layout: a focus set before the first pass, or a mode flip while
        // stopped, is re-fitted here (rebuild is idempotent; fitToBox only relayouts on a size change)
        root.viewTreeObserver.addOnGlobalLayoutListener { if (!ambient && !booting) contour.rebuild() }
        return root
    }

    // ── status rail: СЕТЬ · BT · DNS ─────────────────────────────────────

    private fun setOnline(v: Boolean) { ui.post {
        if (v == online) return@post
        online = v; renderStatus()
        if (!v && resumed && !ambient) readout.live(RedOwner.Owner.ERROR, "НЕТ СЕТИ", "", 2400)
        if (v) readout.clearLive(RedOwner.Owner.ERROR)
        currentFocus?.focusInfo()?.let { readout.refreshRight(it.right()) }
    } }

    private fun updateBt(announce: Boolean) {
        val name = Status.btName(this)
        plates.getOrNull(Apps.quick.indexOfFirst { it.glyph == "sound" })?.bt = name != null
        if (name == btName) return
        val appeared = btName == null && name != null
        btName = name
        drawStatus()
        if (announce && appeared && resumed) readout.status("ЗВУК ▸ $name")
    }

    private fun renderStatus() { if (receiversOn) updateBt(false); drawStatus() }

    private fun drawStatus() {
        updateCodeLine()   // free memory / IP move on even when no chip changes (setIfChanged: no redundant setText)
        val dns = Status.dns(this)
        val sleep = SleepTimer.minutesLeft(this)
        val items = listOfNotNull(
            if (online) "СЕТЬ" to 0 else "НЕТ СЕТИ" to 2,
            btName?.let { "КОЛОНКИ · $it" to 0 },
            dns?.let { "DNS · $it" to 0 },
            if (sleep > 0) "СОН · ${sleep / 60}:${"%02d".format(sleep % 60)}" to 1 else null,
        )
        val sig = items.joinToString("|") { it.first }
        if (rail.tag == sig) return   // no relayout of home when nothing changed
        rail.tag = sig
        rail.removeAllViews()
        items.forEach { (t, kind) ->
            val (bg, fg) = when (kind) { 1 -> Tokens.CHIP to Tokens.ON_CHIP; 2 -> Tokens.RED to Tokens.ON_RED; else -> Tokens.PLATE_2 to Tokens.INK }
            rail.addView(chip(t, bg, fg, square = kind == 0), LinearLayout.LayoutParams(-2, Px(26)).apply { marginStart = Px(8) })
        }
    }

    // ── apps row ─────────────────────────────────────────────────────────

    private fun installedPkg(t: AppTile) = t.packages.firstOrNull(::installed)

    /** The circle of the app opened last, else the first. */
    private fun preferredTile(): View? {
        val last = Recents.last(this)
        val i = Apps.home.indexOfFirst { last != null && installedPkg(it) == last }
        return tiles.getOrNull(i) ?: tiles.firstOrNull()
    }

    /** Rebuild circles only when which apps are installed actually changed. */
    private fun fillApps() {
        val sig = Apps.home.joinToString("|") { installedPkg(it) ?: "-" }
        if (sig == tileSignature) return
        tileSignature = sig
        val focusedIdx = tiles.indexOfFirst { it.isFocused }
        tiles.forEach { root.removeView(it) }
        tiles.clear()
        Apps.home.forEachIndexed { i, t ->
            val pkg = installedPkg(t)
            val info = FocusInfo(Contour.Rect(Px(8)), t.title, right = { tileRight(t, pkg != null) }, dim = pkg == null)
            val tile = AppBlock(this, Glyphs.drawable(this, t.glyph), t.title, t.sub, Tokens.app(t.glyph), i + 1, pkg != null, info).apply {
                id = View.generateViewId()
                setOnClickListener { onTile(t, installedPkg(t), this) }
            }
            tiles += tile
            root.place(tile, tileX(i), BLOCK_Y - AppBlock.LIFT, BLOCK_W, BLOCK_H + AppBlock.LIFT, root.indexOfChild(sheet))
        }
        applyMode(animate = false)
        if (focusedIdx >= 0) tiles.getOrNull(focusedIdx)?.requestFocus()
        updateCodeLine()   // "N ПРИЛ"
    }

    /** Apps that need the internet; games (Moonlight) and AirPlay work on the LAN. */
    private fun netBound(t: AppTile) = t.glyph != "games" && t.glyph != "airplay"

    private fun tileRight(t: AppTile, installed: Boolean): String = when {
        !installed -> "НЕ УСТАНОВЛЕНО"
        !online && netBound(t) -> "НЕТ СЕТИ"
        else -> t.sub
    }

    private fun onTile(t: AppTile, pkg: String?, v: View) {
        val offline = !online && netBound(t)
        val tap = offlineTap
        when {
            pkg == null && t.onPlay && start(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${t.packages.first()}"))) -> Unit
            pkg == null -> { contour.shake(); readout.status("ДЕРЖИ OK") }
            offline && (tap == null || tap.first !== v || SystemClock.uptimeMillis() - tap.second > 3000) -> {
                offlineTap = v to SystemClock.uptimeMillis()
                contour.shake(); readout.live(RedOwner.Owner.ERROR, "НЕТ СЕТИ", "OK — WI-FI", 3000)
            }
            offline -> { offlineTap = null; readout.clearLive(RedOwner.Owner.ERROR); start(Intent(Settings.ACTION_WIFI_SETTINGS)) }
            else -> launchPackage(pkg)
        }
    }

    private fun quickRight(q: QuickTile): String = when (val a = q.action) {
        QuickAction.SleepTimer -> SleepTimer.minutesLeft(this).let {
            if (!SleepTimer.canSleep(this)) "НЕДОСТУПЕН"
            else if (it == 0) "[ OK — 30 МИН ]" else "$it МИН ▸ ${timeFmt.format(Date(System.currentTimeMillis() + it * 60_000L))}"
        }
        QuickAction.AllApps -> "( $allAppsCount )"
        QuickAction.Settings -> "[ OK — МЕНЮ ]"
        is QuickAction.Open -> if (a.intents === Apps.soundSettings) btName?.let { "BT $it" } ?: "BLUETOOTH" else ""
    }

    /** With history the «Продолжить» blocks show; without it, the quiet placeholder. Nothing moves. */
    private fun applyMode(animate: Boolean) {
        emptyCont.visibility = if (shelfMode) View.GONE else View.VISIBLE
        shelfRows.forEach { r ->
            r.animate().cancel()
            if (shelfMode && animate && !Motion.fast) { r.visibility = View.VISIBLE; r.alpha = 0f; r.animate().alpha(1f).setDuration(160).start() }
            else { r.alpha = 1f; r.visibility = if (shelfMode) View.VISIBLE else View.GONE }
        }
        linkFocus()
        reattach()
    }

    private fun reattach() { root.post { if (!ambient) contour.rebuild() } }

    /**
     * D-pad map (§4.1). LEFT/RIGHT never wrap. Down from a circle → the plate nearest by x (circles
     * left of the plates → ЕЩЁ); up from a plate → the nearest circle; up from a circle → the
     * nearest shelf row (MODE B). The Readout is never focusable. [vertical] makes a move
     * straight back return to where it came from.
     */
    private fun linkFocus() {
        fun row(list: List<View>) = list.forEachIndexed { i, v ->
            v.nextFocusLeftId = (if (i == 0) v else list[i - 1]).id
            v.nextFocusRightId = (if (i == list.lastIndex) v else list[i + 1]).id
        }
        fun nearest(x: Int, xs: List<Int>) = xs.indices.minByOrNull { abs(xs[it] - x) } ?: 0
        row(tiles); row(plates)
        val big = shelfRows.firstOrNull(); val minis = shelfRows.drop(1)
        row(minis)
        if (tiles.isEmpty()) return
        val tileXs = tiles.indices.map(::tileCx)
        val plateXs = PLATE_X.map { it + PLATE_W / 2 }
        val miniXs = minis.indices.map { MINI_X[it] + 134 }
        tiles.forEachIndexed { i, t ->
            val cx = tileCx(i)
            t.nextFocusDownId = plates[if (cx < PLATE_X[0]) 0 else nearest(cx, plateXs)].id
            t.nextFocusUpId = when {
                !shelfMode || big == null -> t.id
                minis.isNotEmpty() -> minis[nearest(cx, miniXs)].id
                else -> big.id
            }
        }
        plates.forEachIndexed { k, p -> p.nextFocusUpId = tiles[nearest(plateXs[k], tileXs)].id; p.nextFocusDownId = p.id }
        big?.let { b ->
            b.nextFocusLeftId = b.id; b.nextFocusRightId = b.id; b.nextFocusUpId = b.id
            b.nextFocusDownId = (minis.firstOrNull() ?: tiles[nearest(CONT_X + CONT_W / 2, tileXs)]).id
        }
        minis.forEachIndexed { j, r -> r.nextFocusDownId = tiles[nearest(miniXs[j], tileXs)].id; r.nextFocusUpId = big?.id ?: r.id }
    }

    // ── focus → contour + readout ────────────────────────────────────────

    private fun onFocus(v: View?) {
        val info = v?.focusInfo() ?: return
        if (booting || ambient) return
        armIdle()
        v.post { if (v.isAttachedToWindow && v.isFocused) contour.attach(v, info.contour) }
        val name = info.name ?: return
        readout.show(name, info.right(), info.dim, reveal = info.reveal)
    }

    private fun armIdle() {
        idleShown = false
        ui.removeCallbacks(idle); ui.postDelayed(idle, 8000)
        ui.removeCallbacks(ambientIn); if (resumed) ui.postDelayed(ambientIn, AMBIENT_MS)
    }

    private fun showIdle() {
        if (!resumed) return
        idleShown = true
        if (sheet.isOpen || launching != null) return
        // the flip may no longer be due (e.g. the theme was picked by hand meanwhile)
        if (themeFlipDue) { themeFlipDue = false; if (Theme.resolveDark() != builtDark) flipTheme() }
    }

    // ── light changes: theme, ambient, boot ──────────────────────────────

    private fun liftVeil(color: Int, ms: Long) {
        veil.background = ColorDrawable(color); veil.visibility = View.VISIBLE; veil.alpha = 1f
        veil.bringToFront()
        veil.animate().cancel()
        veil.animate().alpha(0f).setDuration(ms).setInterpolator(Motion.EASE).withEndAction { veil.visibility = View.GONE }.start()
    }

    /** Fade to the next theme's background, then recreate (focus survives). Only at idle. */
    private fun flipTheme() {
        if (flipping) return
        flipping = true
        veil.bringToFront()
        veil.background = ColorDrawable(Theme.nextBg()); veil.visibility = View.VISIBLE; veil.alpha = 0f
        veil.animate().cancel()
        veil.animate().alpha(1f).setDuration(Motion.VEIL_IN).setInterpolator(Motion.EASE).withEndAction { recreate() }.start()
    }

    private val night get() = Calendar.getInstance().get(Calendar.HOUR_OF_DAY).let { it >= 23 || it < 6 }

    /** Ambient = AOD: a DOT XL clock bottom-left on black. Everything else stops. */
    private fun enterAmbient() {
        if (ambient || !resumed) return
        ambient = true
        if (sheet.isOpen) sheet.close()
        contour.detach()
        ui.removeCallbacks(sleepTick); ui.removeCallbacks(idle)
        readout.clearLive(RedOwner.Owner.SLEEP)
        updateAmbient(drift = false)
        ambientLayer.animate().cancel()
        ambientLayer.bringToFront()
        ambientLayer.visibility = View.VISIBLE
        ambientLayer.alpha = 0f; ambientLayer.animate().alpha(1f).setDuration(Motion.VEIL_IN).setInterpolator(Motion.EASE).start()
    }

    private fun updateAmbient(drift: Boolean) {
        val now = Date()
        ambClock.text = timeFmt.format(now)
        ambDate.text = dateFmt.format(now).uppercase().replace(".", "")
        val c = if (night) Tokens.AMBIENT_NIGHT else Tokens.AMBIENT
        ambClock.setTextColor(c); ambDate.setTextColor(c)
        ambDate.visibility = if (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 1..5) View.INVISIBLE else View.VISIBLE
        if (drift) {
            // a few px every 10 minutes, so nothing burns into a panel; no animation
            val jx = Random.nextInt(0, Px(16) + 1).toFloat(); val jy = Random.nextInt(-Px(8), 1).toFloat()
            listOf<View>(ambClock, ambDate).forEach { it.translationX = jx; it.translationY = jy }
        }
    }

    private fun exitAmbient(animate: Boolean) {
        if (!ambient) return
        ambient = false
        ambientLayer.animate().cancel()
        if (animate) ambientLayer.animate().alpha(0f).setDuration(Motion.VEIL_OUT).setInterpolator(Motion.EASE)
            .withEndAction { if (!ambient) ambientLayer.visibility = View.GONE }.start()
        else { ambientLayer.alpha = 0f; ambientLayer.visibility = View.GONE }
        onMinute(tick = false)
        currentFocus?.let(::onFocus)
    }

    // ── keys ─────────────────────────────────────────────────────────────

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val code = e.keyCode
        val isDpad = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN ||
            code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
        if (isDpad) Motion.fast = e.repeatCount > 0
        else if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) Motion.fast = false
        // ambient: the first key wakes the screen; media, voice search and volume also do their job
        if (ambient) {
            if (e.action == KeyEvent.ACTION_DOWN) { exitAmbient(animate = true); armIdle() }
            return if (code in PASS_KEYS) super.dispatchKeyEvent(e) else true
        }
        if (e.action == KeyEvent.ACTION_DOWN) armIdle()
        if (booting && e.action == KeyEvent.ACTION_DOWN) { finishBoot(); return true }

        // after a held arrow lands, show the name where focus stopped
        if (isDpad && e.action == KeyEvent.ACTION_DOWN) dpadRepeat = e.repeatCount > 0
        if (isDpad && e.action == KeyEvent.ACTION_UP && dpadRepeat) {
            dpadRepeat = false; Motion.fast = false
            currentFocus?.let { f -> f.focusInfo()?.let { onFocus(f) } }
        }

        if (sheet.isOpen) {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU) { if (e.action == KeyEvent.ACTION_UP) sheet.close(); return true }
            if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) return true
        } else if (code == KeyEvent.KEYCODE_MENU) {
            if (e.action == KeyEvent.ACTION_UP) currentFocus?.let(::openSheetFor)
            return true
        }

        if (!sheet.isOpen && e.action == KeyEvent.ACTION_DOWN && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN)) {
            val cur = currentFocus
            val opposite = if (code == KeyEvent.KEYCODE_DPAD_UP) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
            val back = vertical
            if (cur != null && back != null && back.second === cur && back.third == opposite && back.first.isAttachedToWindow && back.first.visibility == View.VISIBLE) {
                vertical = null; back.first.requestFocus(); return true
            }
            if (cur != null) {
                val nextId = if (code == KeyEvent.KEYCODE_DPAD_UP) cur.nextFocusUpId else cur.nextFocusDownId
                val next = if (nextId != View.NO_ID) root.findViewById<View>(nextId) else null
                if (next != null && next !== cur) { vertical = Triple(cur, next, code); next.requestFocus(); return true }
                if (next === cur) return true
            }
        } else if (e.action == KeyEvent.ACTION_DOWN && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            vertical = null
        }

        val isOk = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
        val v = currentFocus
        val info = v?.focusInfo()
        if (isOk && v != null && info != null) {
            // an app is starting: a second OK would land inside it
            if (launching != null && SystemClock.uptimeMillis() - launchAt < 1500) return true
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
                pressed = v; longPressed = false
                pressIn(v, true)
            } else if (e.action == KeyEvent.ACTION_DOWN && e.isLongPress && pressed === v && !sheet.contains(v)) {
                longPressed = true; pressed = null
                pressIn(v, false)
                openSheetFor(v)
            } else if (e.action == KeyEvent.ACTION_UP) {
                if (!longPressed) {
                    pressIn(v, false)
                    if (!e.isCanceled && pressed === v) v.performClick()
                }
                pressed = null; longPressed = false
            }
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    /** PRESS: scale 0.96 on key down (80 ms), back on up (120 ms); the ring tightens 2 px. */
    private fun pressIn(v: View, down: Boolean) {
        v.animate().cancel()
        val s = if (down) 0.96f else 1f
        v.animate().scaleX(s).scaleY(s).setDuration(if (down) Motion.PRESS_DOWN else Motion.PRESS_UP).setInterpolator(Motion.EASE).start()
        contour.press(down)
    }

    // ── sheets ───────────────────────────────────────────────────────────

    private fun openSheetFor(v: View) {
        val ti = tiles.indexOf(v)
        if (ti >= 0) { tileSheet(Apps.home[ti], v); return }
        val pi = plates.indexOf(v)
        if (pi < 0) { contour.shake(); return }
        val q = Apps.quick[pi]
        when {
            q.action == QuickAction.SleepTimer -> sleepSheet(v)
            q.action == QuickAction.Settings -> settingsSheet(v)
            q.glyph == "sound" -> soundSheet(v)
            else -> contour.shake()
        }
    }

    private fun tileSheet(t: AppTile, v: View) {
        val pkg = installedPkg(t)
        val rows = if (pkg != null) listOf(
            ContextSheet.Row("Открыть") { launchPackage(pkg) },
            ContextSheet.Row("О приложении") { start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))) },
        ) else listOfNotNull(
            ContextSheet.Row("Ставится через install.sh", enabled = false),
            if (t.onPlay) ContextSheet.Row("Google Play") { start(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${t.packages.first()}"))) } else null,
        )
        sheet.open(v, "Приложение", t.title, rows, 0)
    }

    private fun sleepSheet(v: View) {
        if (!SleepTimer.canSleep(this)) {
            sheet.open(v, "Сон", "Таймер сна", listOf(ContextSheet.Row("Нужен install.sh", enabled = false)), 0); return
        }
        val now = SleepTimer.minutesLeft(this)
        val total = SleepTimer.totalMinutes(this)
        val steps = SleepTimer.steps
        val rows = steps.map { m ->
            val cur = if (m == 0) now == 0 else now > 0 && total == m
            val until = if (m == 0) "" else "ДО ${timeFmt.format(Date(System.currentTimeMillis() + m * 60_000L))}"
            ContextSheet.Row(if (m == 0) "Выкл" else "$m мин", until, current = cur) {
                SleepTimer.set(this, m)
                onMinute(tick = false)
                drawStatus()   // the СОН chip now, not at the next TIME_TICK
                readout.flash(if (m == 0) "СОН ВЫКЛ" else "СОН $m")
                v.focusInfo()?.let { readout.refreshRight(it.right()) }
            }
        }
        val next = if (now == 0) steps.indexOf(30) else steps.indexOfFirst { it == total }.coerceAtLeast(0)
        sheet.open(v, "Сон", "Таймер сна", rows, next)
    }

    private fun settingsSheet(v: View) {
        val dns = Status.dns(this)
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        sheet.open(v, "Настройки", "Проектор и система", listOf(
            ContextSheet.Row("Проектор", "КАРТИНКА") { open(Apps.projectorSettings) },
            ContextSheet.Row("Wi-Fi", if (online) "ЕСТЬ" else "НЕТ СЕТИ") { open(Apps.wifiSettings) },
            ContextSheet.Row("Звук · вывод", btName?.let { "BT $it" } ?: "") { open(Apps.soundOutput) },
            ContextSheet.Row("DNS", dns ?: "ВЫКЛ") { readout.status(if (dns != null) "DNS $dns" else "DNS ВЫКЛ") },
            ContextSheet.Row("Тема", Theme.modeName) { themeSheet(v) },
            ContextSheet.Row("Система") { open(Apps.systemSettings) },
            ContextSheet.Row("О системе", if (version.isNotEmpty()) "v$version" else "") { aboutSheet(v, version) },
        ), 0)
    }

    private fun themeSheet(v: View) {
        val rows = listOf(0 to "Авто", 1 to "Светлая", 2 to "Тёмная").map { (m, label) ->
            val value = if (m == 0) "${Theme.DARK_FROM}–${String.format(Locale.US, "%02d", Theme.DARK_TO)}" else ""
            ContextSheet.Row(label, value, current = Theme.mode == m) {
                Theme.set(this, m)
                if (Theme.resolveDark() != builtDark) flipTheme()
                else readout.status("ТЕМА ${Theme.modeName}")
            }
        }
        sheet.open(v, "Тема", "Оформление", rows, Theme.mode)
    }

    private fun aboutSheet(v: View, version: String) {
        sheet.openAbout(v, if (version.isNotEmpty()) "ВЕРСИЯ $version" else "", emptyList())
    }

    private fun soundSheet(v: View) {
        sheet.open(v, "Звук", "Куда выводить", listOf(
            ContextSheet.Row("Bluetooth-колонка", btName ?: "") { open(Apps.soundSettings) },
            ContextSheet.Row("Настройки звука") { open(Apps.soundOutput) },
        ), 0)
    }

    private fun open(intents: List<Intent>) { if (intents.none(::start)) failLaunch() }

    // ── clock, date, sleep ───────────────────────────────────────────────

    private fun onMinute(tick: Boolean) {
        val now = Date()
        setIfChanged(clock, timeFmt.format(now))
        val d = dateFmt.format(now).uppercase().replace(".", "")
        if (date.text.toString() != d) date.text = d
        // the sleep Glyph on the СОН plate: one dot goes out per 1/12 of the set time
        val total = SleepTimer.totalMinutes(this)
        plates.getOrNull(Apps.quick.indexOfFirst { it.action == QuickAction.SleepTimer })?.sleepLit =
            if (total <= 0) -1 else ceil(12f * SleepTimer.fraction(this)).toInt().coerceIn(1, 12)
        if (ambient) {
            if (tick) updateAmbient(drift = Calendar.getInstance().get(Calendar.MINUTE) % 10 == 0)
            return
        }
        updateSleepLive()
        tickShelf()
        if (tick) {
            drawStatus()
            if (Theme.mode == 0 && Theme.resolveDark() != builtDark) { if (idleShown && !sheet.isOpen && launching == null) flipTheme() else themeFlipDue = true }
            if (!Weather.isFresh(this)) refreshWeather()
        }
    }

    /** SLEEP ≤ 5 min: the Readout becomes the red plate "СОН 04:59", one redraw per second. */
    private fun updateSleepLive() {
        ui.removeCallbacks(sleepTick)
        val ms = SleepTimer.msLeft(this)
        if (ms in 1..5 * 60_000L && resumed && !ambient) {
            val s = ((ms + 999) / 1000).toInt()
            readout.live(RedOwner.Owner.SLEEP, String.format(Locale.US, "СОН %02d:%02d", s / 60, s % 60), "ПРОЕКТОР УСНЁТ")
            ui.postDelayed(sleepTick, 1000)
        } else readout.clearLive(RedOwner.Owner.SLEEP)
    }

    /** Phone connected (stonedtv://link?state=up): red plate ТЕЛЕФОН ▸ СВЯЗЬ for 1.2 s. */
    private fun linkFlash() { if (!ambient) readout.live(RedOwner.Owner.LINK, "ТЕЛЕФОН", "▸ СВЯЗЬ", 1200) }

    // ── boot: wordmark row by row, the red _ blinks twice, home fades in ──

    private fun bootSequence() {
        onMinute(tick = false)
        booting = true
        val mark = BootMark(this)
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Tokens.BG)
            addView(mark, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        boot = overlay
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        RedOwner.claim(RedOwner.Owner.BOOT)
        for (r in 1..7) ui.postDelayed({ mark.rows = r }, 40L * r)
        // _ visible from the last row; blink twice: off/on, off/on (2 × 400 ms)
        val blinkStart = 280L
        listOf(0L, 200L, 400L, 600L).forEachIndexed { k, t -> ui.postDelayed({ mark.underscore = k % 2 == 1 }, blinkStart + t) }
        ui.postDelayed({
            if (boot !== overlay) return@postDelayed
            RedOwner.release(RedOwner.Owner.BOOT)
            booting = false
            overlay.animate().alpha(0f).setDuration(200).setInterpolator(Motion.EASE).withEndAction { finishBoot() }.start()
            focusAfterBoot()
        }, blinkStart + 800)
    }

    private fun focusAfterBoot() {
        val t = preferredTile() ?: return
        if (!t.isFocused) t.requestFocus() else onFocus(t)
    }

    private fun finishBoot() {
        val b = boot ?: return
        boot = null
        val wasBooting = booting
        booting = false
        b.animate().cancel()
        root.removeView(b)
        RedOwner.release(RedOwner.Owner.BOOT)
        if (wasBooting) focusAfterBoot()
    }

    /** The DOT L wordmark STONEDTV_OS, revealed row by row; its _ is the brand's red. */
    private class BootMark(c: Context) : View(c) {
        private val text = "STONEDTV_OS"
        private val pitch = Px(DotSize.L.pitch)
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = Px(DotSize.L.dot).toFloat(); color = Tokens.INK }
        private val red = Paint(ink).apply { color = Tokens.RED }
        private val rowsPts: Array<FloatArray>
        private val under: FloatArray
        var rows = 0; set(v) { field = v; invalidate() }
        var underscore = true; set(v) { field = v; invalidate() }

        init {
            val rl = Array(7) { ArrayList<Float>() }; val ul = ArrayList<Float>()
            var x = 0; val h = pitch / 2f
            text.forEach { ch ->
                val g = DotFont.glyph(ch)
                for (r in 0 until 7) for (cc in g[r].indices) if (g[r][cc] == '#') {
                    val dst = if (ch == '_') ul else rl[r]
                    dst += (x + cc) * pitch + h; dst += r * pitch + h
                }
                x += g[0].length + 1
            }
            rowsPts = Array(7) { rl[it].toFloatArray() }; under = ul.toFloatArray()
        }

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(DotFont.cols(text) * pitch, 7 * pitch)

        override fun onDraw(canvas: Canvas) {
            for (r in 0 until rows) if (rowsPts[r].isNotEmpty()) canvas.drawPoints(rowsPts[r], ink)
            if (rows >= 7 && underscore) canvas.drawPoints(under, red)
        }
    }

    // ── weather: two fixed-order lines, СЕГОДНЯ then ЗАВТРА ──────────────

    private fun refreshWeather() {
        val cached = Weather.cached(this)
        if (cached != null) showWeather(cached, stale = Weather.ageMinutes(this) > 180)
        else showWeatherEmpty()
        if (Weather.isFresh(this) || !Weather.mayTry(this) || weatherInFlight) return
        weatherInFlight = true
        val app = applicationContext
        io.execute {
            val w = Weather.fetch(app)
            ui.post {
                weatherInFlight = false
                if (isDestroyed) return@post
                if (w != null) showWeather(w, stale = false)
            }
        }
    }

    private fun showWeather(w: Weather.Now, stale: Boolean) {
        val rows = Pictograms.get(Weather.describe(w.code).first)
        val color = if (stale) Tokens.INK_2 else Tokens.INK
        if (rows != null) {
            wxPict.setImageDrawable(Glyphs.dotS(rows)); wxPict.setColorFilter(color); wxPict.visibility = View.VISIBLE
        } else wxPict.visibility = View.GONE
        val (today, tomorrow) = Weather.lines(w)
        setIfChanged(wxToday, today)
        wxToday.setTextColor(color)
        setIfChanged(wxTomorrow, tomorrow)
    }

    private fun showWeatherEmpty() {
        wxPict.visibility = View.GONE
        setIfChanged(wxToday, "ПОГОДА —"); wxToday.setTextColor(Tokens.INK_2)
        setIfChanged(wxTomorrow, "")
    }

    private fun setIfChanged(tv: TextView, s: String) { if (tv.text.toString() != s) tv.text = s }

    // ── «Продолжить» shelf (MODE B): last title per app, from MediaWatch ─────

    private fun sigOf(items: List<WatchHistory.Entry>) = items.joinToString("|") {
        // a live entry's time moves in place ([updateShelfTimes]); art presence makes late art show up
        "${it.pkg}:${it.title}:${it.sub}:${it.dur}:${if (it.live) "on" else it.posNow() / 60_000}:${WatchHistory.hasArt(this, it)}"
    }

    /** Start in the right layout mode from the stored history, so returning home never jumps. */
    private fun restoreShelfCache() {
        val items = shelfItems()
        if (items.isEmpty()) return
        buildRows(items)
        shelfSig = sigOf(items)
        shelfMode = true
    }

    /** Only apps still installed, nothing older than two weeks, nothing watched to the end. */
    private fun shelfItems(): List<WatchHistory.Entry> {
        val now = System.currentTimeMillis()
        return WatchHistory.list(this).filter { e ->
            installed(e.pkg) && now - e.at < 14L * 24 * 3600_000 &&
                !(e.dur > 0 && !e.live && e.dur - e.pos < 15_000 && e.dur > 5 * 60_000)
        }.take(3)
    }

    private val watchPrefs by lazy { WatchHistory.prefs(this) }
    private val watchChanged = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        if (resumed) refreshShelf()
    }

    private fun refreshShelf() {
        val items = shelfItems()
        val sig = sigOf(items)
        if (sig == shelfSig) { shelfEntries = items; updateShelfTimes(); return }
        shelfSig = sig
        val focusedRow = shelfRows.indexOfFirst { it.isFocused }
        val was = shelfMode
        shelfMode = items.isNotEmpty()
        buildRows(items, focusedRow)
        if (was != shelfMode) applyMode(animate = resumed) else linkFocus()
    }

    /** Once a minute: a playing title's time and lane move on in place; one that went stale rebuilds. */
    private fun tickShelf() {
        if (shelfLive.none { it }) return
        if (shelfEntries.map { it.live } != shelfLive) { refreshShelf(); return }
        updateShelfTimes()
    }

    private fun updateShelfTimes() {
        shelfEntries.forEachIndexed { j, e ->
            val pos = e.posNow(); val time = timeOf(e, pos)
            when (val v = shelfRows.getOrNull(j)) {
                is ContinueBlock -> v.update(time, litOf(e, pos))
                is MiniRow -> v.update(miniLine(e, time))
            }
        }
    }

    private fun appTag(pkg: String): String = appTags.getOrPut(pkg) {
        Apps.home.firstOrNull { pkg in it.packages }?.title?.uppercase()
            ?: try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString().uppercase() }
               catch (_: Exception) { pkg.substringAfterLast('.').uppercase() }
    }

    private fun hms(ms: Long): String {
        val s = ms / 1000; val h = s / 3600; val m = s / 60 % 60; val ss = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, ss) else "%d:%02d".format(m, ss)
    }

    private fun timeOf(e: WatchHistory.Entry, pos: Long) = if (e.dur > 0) "${hms(pos)} / ${hms(e.dur)}" else e.sub.uppercase().take(24)
    private fun litOf(e: WatchHistory.Entry, pos: Long) = if (e.dur > 0) Math.round(24f * pos / e.dur).coerceIn(0, 24) else -1
    private fun miniLine(e: WatchHistory.Entry, time: String) =
        listOf(appTag(e.pkg), if (e.live) "СЕЙЧАС" else "", time).filter { it.isNotEmpty() }.joinToString(" · ")

    /** The art for the big block: decoded once per file, reused by every rebuild after that. */
    private fun artFor(e: WatchHistory.Entry): android.graphics.Bitmap? {
        if (!WatchHistory.hasArt(this, e)) return null
        val key = WatchHistory.artPath(this, e)
        if (key == artKey) return artBmp
        return WatchHistory.art(this, e)?.also { artKey = key; artBmp = it }
    }

    /**
     * [focusRow]: the old row that had focus. The new rows go in before the old ones come out,
     * so focus moves straight to the new counterpart (removing a focused view would hand focus
     * to a tile for a frame: flood, lift and a Readout flash).
     */
    private fun buildRows(items: List<WatchHistory.Entry>, focusRow: Int = -1) {
        val old = ArrayList(shelfRows)
        shelfRows.clear()
        shelfEntries = items; shelfLive = items.map { it.live }
        items.forEachIndexed { j, e ->
            val pos = e.posNow()
            val time = timeOf(e, pos)
            val lit = litOf(e, pos)
            val live = e.live
            val info = FocusInfo(Contour.Rect(Px(8)), if (live) "ИГРАЕТ" else "ПРОДОЛЖИТЬ",
                { if (live) "[ OK — ОТКРЫТЬ ]" else "[ OK — СМОТРЕТЬ ]" })
            val color = Tokens.appOfPackage(e.pkg)
            val v: View = if (j == 0) {
                val glyph = Apps.home.firstOrNull { e.pkg in it.packages }?.glyph
                ContinueBlock(this, ContinueData(e.title, e.sub, appTag(e.pkg), time, lit, live, color,
                    artFor(e), glyph?.let { Glyphs.drawable(this, it) }), info)
            } else {
                MiniRow(this, e.title, miniLine(e, time), color, info)
            }
            v.id = View.generateViewId(); v.setOnClickListener { resume(e) }
            v.visibility = if (shelfMode) View.VISIBLE else View.GONE
            shelfRows += v
            if (j == 0) root.place(v, CONT_X, CONT_Y, CONT_W, CONT_H, root.indexOfChild(sheet))
            else root.place(v, MINI_X[j - 1], MINI_Y, 268, 52, root.indexOfChild(sheet))
        }
        if (focusRow >= 0) (shelfRows.getOrNull(minOf(focusRow, shelfRows.lastIndex)) ?: preferredTile())?.requestFocus()
        old.forEach { root.removeView(it) }
    }

    /** Bring the app forward; if its session is still alive, press play on the same title. */
    private fun resume(e: WatchHistory.Entry) {
        val ctl = try {
            getSystemService(android.media.session.MediaSessionManager::class.java)
                ?.getActiveSessions(android.content.ComponentName(this, MediaWatch::class.java))
                ?.firstOrNull { it.packageName == e.pkg }
        } catch (_: SecurityException) { null }
        // no play() under a "НЕ ОТКРЫЛОСЬ": a failed launch must not start background audio
        if (launchPackage(e.pkg) && ctl != null && !e.live) ui.postDelayed({ try { ctl.transportControls.play() } catch (_: Exception) { } }, 700)
    }

    // ── system plates ────────────────────────────────────────────────────

    private fun onQuick(q: QuickTile, v: View) {
        when (val a = q.action) {
            is QuickAction.Open -> open(a.intents)
            QuickAction.AllApps -> {
                start(Intent(this, AllAppsActivity::class.java))
                @Suppress("DEPRECATION") overridePendingTransition(R.anim.fade_in, R.anim.fade_out)
            }
            QuickAction.SleepTimer -> sleepSheet(v)
            QuickAction.Settings -> settingsSheet(v)
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private fun refreshAppCount() {
        appsDirty = false
        io.execute {
            val n = countOtherApps()
            ui.post {
                allAppsCount = n
                val f = currentFocus
                if (f != null && plates.indexOf(f) == Apps.quick.indexOfFirst { it.action == QuickAction.AllApps }) f.focusInfo()?.let { readout.refreshRight(it.right()) }
            }
        }
    }

    /** Apps not on the home row; only the package that actually won a circle is excluded. */
    private fun countOtherApps(): Int {
        val home = Apps.home.mapNotNull(::installedPkg).toSet() + packageName
        return (packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0) +
            packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0))
            .map { it.activityInfo.packageName }.distinct().count { it !in home }
    }

    private fun installed(pkg: String) = try {
        packageManager.getApplicationInfo(pkg, 0).enabled
    } catch (_: PackageManager.NameNotFoundException) { false }

    /** Launching: the ring marches until onPause or 8 s; Readout right slot ОТКРЫВАЮ. */
    private fun beginLaunch() {
        launching = currentFocus; launchAt = SystemClock.uptimeMillis()
        currentFocus?.focusInfo()?.let { readout.refreshRight(it.right()) }
        readout.status("ОТКРЫВАЮ", Motion.MARCH_MAX, Tokens.INK)
        contour.march(true)
        ui.removeCallbacks(launchTimeout); ui.postDelayed(launchTimeout, Motion.MARCH_MAX)
    }

    private fun failLaunch() {
        launching = null; ui.removeCallbacks(launchTimeout)
        contour.march(false); contour.shake()
        currentFocus?.focusInfo()?.let { readout.refreshRight(it.right()) }
        readout.clearStatus()
        readout.live(RedOwner.Owner.ERROR, "НЕ ОТКРЫЛОСЬ", "", 2400)
    }

    /** False when the app could not be started (the Readout then says НЕ ОТКРЫЛОСЬ). */
    private fun launchPackage(pkg: String): Boolean {
        if (pkg == AniWatch.PKG) AniGuard.ensure(this)   // HOME cleared it; the reader must be on before the player
        val i = packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: packageManager.getLaunchIntentForPackage(pkg)
        beginLaunch()
        if (i == null || !start(i)) { failLaunch(); return false }
        Recents.note(this, pkg)
        return true
    }

    private fun start(i: Intent): Boolean = try {
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }

    // ── BLOCK / SIGNAL helpers ───────────────────────────────────────────

    /** A Marathon-style tag: flat plate, mono caps; [square] adds a small status square. */
    private fun chip(t: String, bg: Int, fg: Int, square: Boolean = false): View {
        val v = tv(t, Type.MICRO, fg).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Px(13).toFloat())
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Px(if (square) 24 else 10), 0, Px(10), 0)
        }
        v.background = object : android.graphics.drawable.ColorDrawable(bg) {
            val p = Paint().apply { color = fg }
            override fun draw(canvas: Canvas) {
                super.draw(canvas)
                if (square) { val b = bounds; val s = Px(8); val y = b.centerY() - s / 2; canvas.drawRect(Px(9).toFloat(), y.toFloat(), (Px(9) + s).toFloat(), (y + s).toFloat(), p) }
            }
        }
        return v
    }

    /** The machine line under the clock: address · apps · free memory (real values only). */
    private fun updateCodeLine() {
        if (!::codeLine.isInitialized) return
        val ip = runCatching {
            val cm = getSystemService(ConnectivityManager::class.java)
            cm.getLinkProperties(cm.activeNetwork)?.linkAddresses?.firstOrNull { it.address is java.net.Inet4Address }?.address?.hostAddress
        }.getOrNull()
        val mi = android.app.ActivityManager.MemoryInfo()
        runCatching { getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(mi) }
        val apps = tiles.count { it.installed }
        val parts = listOfNotNull(ip, "$apps ПРИЛ", if (mi.availMem > 0) "${mi.availMem / (1024 * 1024)} МБ СВОБОДНО" else null)
        setIfChanged(codeLine, parts.joinToString(" · "))
    }

    /** A short fixed barcode: decoration that reads as a machine label, drawn once. */
    private class Barcode(c: Context) : View(c) {
        private val p = Paint().apply { color = Tokens.INK }
        private val bars = intArrayOf(3, 1, 5, 1, 2, 6, 1, 3, 1, 4, 1, 2, 3, 1, 2)
        override fun onDraw(canvas: Canvas) {
            var x = 0f; val u = Px(1.4f).coerceAtLeast(1).toFloat()
            bars.forEachIndexed { i, w -> if (i % 2 == 0) canvas.drawRect(x, 0f, x + w * u, height.toFloat(), p); x += w * u + u }
        }
    }
}
