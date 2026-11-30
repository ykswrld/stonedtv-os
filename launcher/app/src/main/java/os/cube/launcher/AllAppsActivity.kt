package os.cube.launcher

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import os.cube.design.DotSize
import os.cube.design.Faces
import os.cube.design.FieldDrawable
import os.cube.design.Motion
import os.cube.design.ReadoutView
import os.cube.design.RedOwner
import os.cube.design.Tokens
import os.cube.design.Type

/**
 * «Ещё» (§4.2): every launchable app not on the home row. SECTION «ЕЩЁ» (the scale shock) with
 * its count, a 6-column grid of Ø96 circles without captions — the focused name goes to the
 * Readout at the bottom. Recents are the first row when there are any. Scrolls by whole rows.
 * Icons: the app's monochrome adaptive layer tinted INK; else a one-colour silhouette of its real
 * logo (MonoIcon); a two-letter DOT S monogram only when the app has no usable icon at all.
 */
class AllAppsActivity : Activity() {
    private class Entry(val pkg: String, val name: String, val mono: Drawable?)

    companion object {
        private const val CIRCLE = 96
        private const val PITCH = 128           // row pitch
        private const val GRID_TOP = 196        // clip top; first row's circles at y208
        private const val VISIBLE_ROWS = 3
        private fun cx(col: Int) = 160 + 192 * col
        /** Apps whose own logo reads as a bare play triangle: a clearer glyph from our set. */
        private val GLYPH_FOR = mapOf(
            "com.android.vending" to os.cube.design.R.drawable.g_store,                  // Google Play: a bag
            "org.liskovsoft.androidtv.rukeyboard" to os.cube.design.R.drawable.g_keyboard, // LeanKeyboard
        )
    }

    /** Our 24-grid glyphs fill their box; monochrome art sits in the inner 2/3: inset to match. */
    private fun glyph(res: Int): Drawable? = getDrawable(res)?.mutate()?.let { android.graphics.drawable.InsetDrawable(it, 0.2f) }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var count: TextView
    private lateinit var readout: ReadoutView
    private lateinit var clip: FrameLayout
    private lateinit var grid: FrameLayout
    private lateinit var contour: FocusContour
    private val rowOf = HashMap<View, Int>()
    private var firstRow = 0
    private var pressed: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        Theme.load(this)
        Px.init(this); Faces.init(this)
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(FieldDrawable())

        root = FrameLayout(this).apply { clipChildren = false }
        fun place(v: View, x: Int, y: Int, w: Int = -2, h: Int = -2) = root.addView(v,
            FrameLayout.LayoutParams(if (w > 0) Px(w) else w, if (h > 0) Px(h) else h).apply { leftMargin = Px(x); topMargin = Px(y) })

        // RAIL + RULE, same as home
        val rail = tv("", Type.MICRO, Tokens.INK).apply { gravity = Gravity.END; isAllCaps = false; text = Status.rail(Status.online(this@AllAppsActivity), Status.btName(this@AllAppsActivity), Status.dns(this@AllAppsActivity)) }
        root.addView(rail, FrameLayout.LayoutParams(-2, Px(24), Gravity.END or Gravity.TOP).apply { topMargin = Px(36); rightMargin = Px(64) })
        place(View(this).apply { setBackgroundColor(Tokens.RULE) }, 64, 68, 1152, 2)

        // SECTION «ЕЩЁ» + "( 23 )" on its baseline
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = true }
        head.addView(tv("ЕЩЁ", Type.SECTION, Tokens.INK).apply { isSingleLine = true })
        count = tv("( .. )", Type.MICRO, Tokens.INK_2)
        head.addView(count, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = Px(24) })
        place(head, 64, 92)

        // grid: a clipped window of 3 rows; scrolling moves it by whole rows
        clip = FrameLayout(this).apply { clipChildren = true; clipToPadding = true }
        grid = FrameLayout(this).apply { clipChildren = false }
        clip.addView(grid, FrameLayout.LayoutParams(-1, -2))
        place(clip, 0, GRID_TOP, 1280, PITCH * VISIBLE_ROWS + 4)

        readout = ReadoutView(this, Px.s, DotSize.M)
        place(readout, 64, 600, 1152, 64)

        contour = FocusContour(this)
        root.addView(contour, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            val info = now?.focusInfo() ?: return@addOnGlobalFocusChangeListener
            reveal(now)
            now.post { if (now.isAttachedToWindow && now.isFocused) contour.attach(now, info.contour) }
            info.name?.let { readout.show(it, info.right(), reveal = info.reveal) }
        }

        Thread { val e = load(); ui.post { if (!isDestroyed) show(e) } }.start()
    }

    /**
     * Labels and monochrome icons survive between «Ещё» opens: an app is reloaded only when it is
     * new or its lastUpdateTime moved, so an open does not inflate every app's adaptive icon again.
     */
    private object AppIndex {
        class Item(val stamp: Long, val name: String, val mono: Drawable.ConstantState?, val hasMono: Boolean)
        val byPkg = HashMap<String, Item>()
    }

    private fun load(): List<Entry> {
        val pm = packageManager
        // exclude only the package that won each home circle; installed alternates stay reachable here
        fun on(p: String) = runCatching { pm.getApplicationInfo(p, 0).enabled }.getOrDefault(false)
        val homePkgs = Apps.home.mapNotNull { t -> t.packages.firstOrNull(::on) }.toSet() + packageName
        val found = (pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0) +
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0))
            .distinctBy { it.activityInfo.packageName }
            .filter { it.activityInfo.packageName !in homePkgs }
        return synchronized(AppIndex) {
            val seen = HashSet<String>()
            val out = found.map { ri ->
                val pkg = ri.activityInfo.packageName
                seen += pkg
                val stamp = runCatching { pm.getPackageInfo(pkg, 0).lastUpdateTime }.getOrDefault(0L)
                val hit = AppIndex.byPkg[pkg]?.takeIf { it.stamp == stamp && stamp != 0L && (it.mono != null || !it.hasMono) }
                if (hit != null) Entry(pkg, hit.name, hit.mono?.newDrawable())
                else {
                    val raw = runCatching { ri.loadIcon(pm) }.getOrNull()
                    val mono = (if (Build.VERSION.SDK_INT >= 33 && raw is AdaptiveIconDrawable) raw.monochrome else null)
                        ?: raw?.let { MonoIcon.of(resources, it) }
                    val name = ri.loadLabel(pm).toString()
                    AppIndex.byPkg[pkg] = AppIndex.Item(stamp, name, mono?.constantState, mono != null)
                    Entry(pkg, name, mono)
                }
            }
            AppIndex.byPkg.keys.retainAll(seen)
            out
        }.sortedBy { it.name.lowercase() }
    }

    private fun show(list: List<Entry>) {
        count.text = "( ${list.size} )"
        if (list.isEmpty()) {
            grid.addView(tv("Нет других приложений", Type.BODY, Tokens.INK_2), FrameLayout.LayoutParams(-2, -2).apply { leftMargin = Px(64); topMargin = Px(24) })
            readout.show("ПУСТО", "ВСЁ НА ГЛАВНОМ")
            return
        }
        // recents: the first row only, then everything A–Я
        val byPkg = list.associateBy { it.pkg }
        val recent = Recents.top(this, 6).mapNotNull { byPkg[it] }
        val rows = (if (recent.isNotEmpty()) listOf(recent) else emptyList()) + list.chunked(6)
        val views = ArrayList<List<View>>()
        rows.forEachIndexed { r, chunk ->
            val row = chunk.mapIndexed { col, e ->
                val info = FocusInfo(Contour.Circle(Px(CIRCLE / 2 + 8), 36), e.name, { if (recent.isNotEmpty() && r == 0) "НЕДАВНЕЕ" else "[ OK — ОТКРЫТЬ ]" })
                val icon: Drawable = GLYPH_FOR[e.pkg]?.let { glyph(it) } ?: e.mono?.mutate() ?: Glyphs.dotS(Glyphs.monogram(e.name))
                // the monochrome layer keeps its art in the inner 2/3 of a 108 dp canvas: draw it large
                val tile = AppCircle(this, icon, Px(CIRCLE * 0.86f), info).apply {
                    id = View.generateViewId()
                    setOnClickListener { launch(e) }
                }
                grid.addView(tile, FrameLayout.LayoutParams(Px(CIRCLE), Px(CIRCLE)).apply {
                    leftMargin = Px(cx(col) - CIRCLE / 2); topMargin = Px(12 + r * PITCH)
                })
                rowOf[tile] = r
                tile
            }
            views += row
        }
        // explicit height: the clip draws (and quick-rejects) the grid by its real bounds when scrolled
        grid.layoutParams = grid.layoutParams.apply { height = Px(12 + rows.size * PITCH) }
        // D-pad: no wrap at row ends; up/down to the same column (or the last one) of the next row
        views.forEachIndexed { r, row ->
            row.forEachIndexed { c, v ->
                v.nextFocusLeftId = (if (c == 0) v else row[c - 1]).id
                v.nextFocusRightId = (if (c == row.lastIndex) v else row[c + 1]).id
                v.nextFocusUpId = (views.getOrNull(r - 1)?.let { it[minOf(c, it.lastIndex)] } ?: v).id
                v.nextFocusDownId = (views.getOrNull(r + 1)?.let { it[minOf(c, it.lastIndex)] } ?: v).id
            }
        }
        views.first().first().requestFocus()
    }

    /** Keep the focused row inside the 3-row window, moving by whole rows (no smooth scroll). */
    private fun reveal(v: View) {
        val r = rowOf[v] ?: return
        val first = when {
            r < firstRow -> r
            r >= firstRow + VISIBLE_ROWS -> r - VISIBLE_ROWS + 1
            else -> firstRow
        }
        if (first != firstRow) { firstRow = first; clip.scrollTo(0, Px(first * PITCH)) }
    }

    private fun launch(e: Entry) {
        val li = packageManager.getLeanbackLaunchIntentForPackage(e.pkg) ?: packageManager.getLaunchIntentForPackage(e.pkg)
        val ok = li != null && runCatching { startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (ok) Recents.note(this, e.pkg)
        else { contour.shake(); readout.live(RedOwner.Owner.ERROR, "НЕ ОТКРЫЛОСЬ", "", 2400) }
    }

    /** Same OK feedback as home: press-in on DOWN, click on UP. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val isDpad = e.keyCode == KeyEvent.KEYCODE_DPAD_UP || e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
            e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        if (isDpad) Motion.fast = e.repeatCount > 0
        else if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) Motion.fast = false
        val isOk = e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER
        val v = currentFocus; val info = v?.focusInfo()
        if (isOk && v != null && info != null) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
                pressed = v
                v.animate().cancel(); v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(Motion.PRESS_DOWN).setInterpolator(Motion.EASE).start()
                contour.press(true)
            } else if (e.action == KeyEvent.ACTION_UP) {
                v.animate().cancel(); v.animate().scaleX(1f).scaleY(1f).setDuration(Motion.PRESS_UP).setInterpolator(Motion.EASE).start()
                contour.press(false)
                if (!e.isCanceled && pressed === v) v.performClick()
                pressed = null
            }
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION") overridePendingTransition(R.anim.fade_in, R.anim.fade_out)
    }
}
