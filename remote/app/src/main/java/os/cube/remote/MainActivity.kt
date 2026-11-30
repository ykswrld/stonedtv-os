package os.cube.remote

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import os.cube.atv.Remote.Key
import os.cube.design.Faces
import os.cube.design.RedOwner
import os.cube.design.RedOwner.Owner
import os.cube.design.Tokens
import os.cube.design.Type
import os.cube.design.phoneUnit
import os.cube.design.text
import java.text.BreakIterator
import java.util.Calendar
import os.cube.design.R as D

/**
 * StonedTV Remote — one screen, BLOCK / SIGNAL (flat graphite panels, one lime signal):
 *   top     header block (ACCENT): connection state · ⋯ menu, the device name, «СЕЙЧАС · APP»;
 *           turns RED while the mic or keyboard is live or the link is lost
 *           app chips (7 home apps + ТЕКСТ), each with its own colour square
 *   middle  the D-pad: five square blocks, OK in ACCENT
 *   bottom  − ГРОМК · volume meter · ГРОМК +, then НАЗАД · ДОМОЙ · ⏯ · ● ГОЛОС
 * Text typed on the phone appears on the projector as you type; the mic streams your voice
 * to the projector's own voice search.
 */
class MainActivity : Activity(), Link.Ui {
    private lateinit var link: Link
    private val prefs by lazy { getSharedPreferences("remote", MODE_PRIVATE) }
    private val imm by lazy { getSystemService(InputMethodManager::class.java) }

    private lateinit var root: FrameLayout
    private lateinit var header: Header
    private lateinit var volMeter: SegMeter
    private lateinit var remotePane: View
    private lateinit var pairPane: LinearLayout
    private lateinit var pairTitle: TextView
    private lateinit var pairHint: TextView
    private lateinit var pairNote: TextView
    private lateinit var pairButton: PressButton
    private lateinit var slots: CodeSlots
    private lateinit var codeBox: EditText
    private lateinit var textBox: EditText
    private lateinit var mic: PressButton
    private lateinit var keyboardButton: View
    private lateinit var sheet: Sheet
    private var built = false

    // state that outlives a theme rebuild
    private var lastState = Link.State.SEARCHING
    private var lastDetail = ""
    private var appLinksOk = true
    private var textOk = true
    private var voiceOk = true
    private var appName = ""
    private var appColor = 0
    private var stateToken = ""
    private var voice: Voice? = null
    private var micLive = false
    @Volatile private var micLevel = 0
    private var kbdLive = false
    private var keepOn = false
    private var lastSent = ""
    private var lastVol: Int? = null
    private var lastSleep = -1

    /** The StonedTV_OS home row: same 8 apps, order and icons as the projector. Opened through the launcher. */
    private val apps = listOf(
        Triple("YouTube", "org.smarttube.stable", "youtube"),
        Triple("Spotify", "com.spotify.tv.android", "spotify"),
        Triple("Кино", "de.benzac.msx", "cinema"),
        Triple("Аниме", "ru.radiationx.anilibria.app.tv", "anime"),
        Triple("Игры", "com.limelight", "games"),
        Triple("Браузер", "com.phlox.tvwebbrowser", "browser"),
        Triple("AirPlay", "io.github.jqssun.airplay", "airplay"),
    )
    private val names = apps.associate { it.second to it.first }

    private val redListener: (Owner) -> Unit = { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        Faces.init(this)
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0; window.navigationBarColor = 0
        link = Link(this, this)
        RedOwner.listen(redListener)
        applyTheme(force = true)
    }

    override fun onStart() { super.onStart(); link.start() }
    override fun onResume() { super.onResume(); applyTheme() }       // auto theme crosses 17:00 / 08:00
    override fun onStop() {
        super.onStop()
        voice?.stop(); stopMic()
        if (kbdLive) showText(false)
        link.stop()
        RedOwner.release(Owner.LIVE_PAIR); RedOwner.release(Owner.LINK_LOST)
    }
    override fun onDestroy() { RedOwner.unlisten(redListener); link.destroy(); super.onDestroy() }

    /** Phone volume keys drive the projector while the app is open. */
    override fun onKeyDown(code: Int, e: KeyEvent): Boolean = when (code) {
        KeyEvent.KEYCODE_VOLUME_UP -> { send(Key.VOL_UP); true }
        KeyEvent.KEYCODE_VOLUME_DOWN -> { send(Key.VOL_DOWN); true }
        else -> super.onKeyDown(code, e)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            sheet.open -> sheet.dismiss()
            kbdLive -> showText(false)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ── theme (§9.6): resolveDark 17–8 h, overridden by the last mode sent to the TV ──

    private fun themeMode() = prefs.getInt("theme_mode", 0)
    private fun resolveDark() = when (themeMode()) {
        1 -> false; 2 -> true
        else -> Calendar.getInstance().get(Calendar.HOUR_OF_DAY).let { it >= 17 || it < 8 }
    }

    private fun applyTheme(force: Boolean = false) {
        val dark = resolveDark()
        if (!force && built && dark == Tokens.dark) return
        if (built) { if (kbdLive) showText(false); sheet.dismiss() }
        Tokens.load(dark)
        window.setBackgroundDrawable(PhoneField(this, ""))
        window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        setContentView(build()); built = true
        state(lastState, lastDetail)
        features(appLinksOk, textOk, voiceOk)
        showVolume()
        render()
    }

    // ── layout ───────────────────────────────────────────────────────────

    private fun lp(w: Int, h: Int, weight: Float = 0f, top: Int = 0, left: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = top; leftMargin = left }

    private fun build(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(16)) }

        header = Header(this, D.drawable.g_more) { menu() }.apply { setOnClickListener { if (kbdLive) showText(false) } }
        col.addView(header, lp(-1, -2))

        val content = FrameLayout(this)
        remotePane = buildRemotePane()
        pairPane = buildPairPane().apply { visibility = View.GONE }
        content.addView(remotePane, FrameLayout.LayoutParams(-1, -1))
        content.addView(pairPane, FrameLayout.LayoutParams(-1, -1))
        col.addView(content, lp(-1, 0, 1f, top = dp(10)))

        root = FrameLayout(this)
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        textBox = buildTextBox()
        root.addView(textBox, FrameLayout.LayoutParams(dp(1), dp(1)))
        sheet = Sheet(root)
        return root
    }

    private fun buildRemotePane(): View {
        val g = dp(6)
        val pane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // app chips: 4×2 — the 7 home apps in their own colours, then ТЕКСТ (the phone keyboard)
        keyboardButton = AppChip(this, "Текст", null, D.drawable.g_keyboard) { showText(!kbdLive) }
        val chips = apps.map { (title, pkg, glyph) -> AppChip(this, title, Tokens.app(glyph)) { openLink("stonedtv://open?pkg=$pkg") } } + keyboardButton
        for (r in 0..1) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chips.subList(r * 4, r * 4 + 4).forEachIndexed { i, chip -> row.addView(chip, lp(0, dp(52), 1f, left = if (i > 0) g else 0)) }
            pane.addView(row, lp(-1, -2, top = if (r > 0) g else 0))
        }

        // the D-pad takes all the height that is left, centred
        val pad = DpadView(this) { k -> send(k) }
        pane.addView(FrameLayout(this).apply {
            addView(pad, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }, lp(-1, 0, 1f, top = dp(10)))

        // volume: − ГРОМК · meter (blank until the projector reports a level) · ГРОМК +
        volMeter = SegMeter(this, 16, 10, insetDp = 10)
        val vol = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(PressButton(context, null, "− громк", desc = "Тише", ink = Tokens.INK_2, haptic = Haptic::tick) { send(Key.VOL_DOWN) }, lp(0, -1, 1f))
            addView(FrameLayout(context).apply {
                setBackgroundColor(Tokens.PLATE)
                addView(volMeter, FrameLayout.LayoutParams(-1, -1))
            }, lp(0, -1, 1f, left = g))
            addView(PressButton(context, null, "громк +", desc = "Громче", ink = Tokens.INK_2, haptic = Haptic::tick) { send(Key.VOL_UP) }, lp(0, -1, 1f, left = g))
        }
        pane.addView(vol, lp(-1, dp(44), top = dp(10)))

        // bar: НАЗАД · ДОМОЙ · ⏯ · ● ГОЛОС (YouTube's colour: voice search almost always goes there)
        mic = PressButton(this, null, "● голос", desc = "Голос", fill = Tokens.app("youtube"), ink = Tokens.BLACK) { toggleVoice() }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(PressButton(context, null, "назад", fill = Tokens.PLATE_2, haptic = Haptic::back) { send(Key.BACK) }, lp(0, -1, 1f))
            addView(PressButton(context, null, "домой", fill = Tokens.PLATE_2) { send(Key.HOME) }, lp(0, -1, 1f, left = g))
            addView(PressButton(context, D.drawable.g_play_pause, desc = "Пауза", iconDp = 22, fill = Tokens.PLATE_2) { send(Key.PLAY_PAUSE) }, lp(0, -1, 0.7f, left = g))
            addView(mic, lp(0, -1, 1.4f, left = g))
        }
        pane.addView(bar, lp(-1, dp(52), top = g))
        return pane
    }

    /** Invisible field that receives the phone keyboard; what is typed is echoed in the header. */
    private fun buildTextBox() = object : EditText(this) {
        override fun onKeyPreIme(code: Int, e: KeyEvent): Boolean {
            if (code == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP && kbdLive) { showText(false); return true }
            return super.onKeyPreIme(code, e)
        }
    }.apply {
        alpha = 0f; background = null; isCursorVisible = false; isLongClickable = false
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI; isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        // key-event Enter calls this on down and up: act once; send the pending text before ENTER
        setOnEditorActionListener { _, _, ev -> if (ev == null || ev.action == KeyEvent.ACTION_DOWN) { flushText(); send(Key.ENTER) }; true }
        // backspace on an empty phone field erases on the projector
        setOnKeyListener { _, k, ev -> if (k == KeyEvent.KEYCODE_DEL && ev.action == KeyEvent.ACTION_DOWN && text.isEmpty()) { send(Key.DEL); true } else false }
        addTextChangedListener(watcher { pushText(); render() })
    }

    private fun watcher(after: (Editable) -> Unit) = object : TextWatcher {
        override fun afterTextChanged(e: Editable) = after(e)
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    }

    /** §5.8: 6 bitten slots, the red underscore cursor, hex only. */
    private fun buildPairPane() = LinearLayout(this).apply {
        val u = phoneUnit()
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(40), 0, 0)
        pairTitle = text("", Type.P_TITLE, Tokens.INK, u).apply { gravity = Gravity.CENTER_HORIZONTAL }
        addView(pairTitle, lp(-1, -2))
        slots = CodeSlots(context).apply {
            isClickable = true; contentDescription = "Код"
            setOnClickListener { codeBox.requestFocus(); imm.showSoftInput(codeBox, InputMethodManager.SHOW_IMPLICIT) }
        }
        addView(slots, lp(-1, -2, top = dp(28)))
        pairNote = text("6 СИМВОЛОВ · 0–9 A–F", Type.P_MICRO, Tokens.INK_2, u).apply { gravity = Gravity.CENTER_HORIZONTAL }
        addView(pairNote, lp(-1, -2, top = dp(16)))
        pairHint = text("", Type.P_BODY, Tokens.INK_2, u).apply { isSingleLine = false; maxLines = 6; gravity = Gravity.CENTER_HORIZONTAL }
        addView(pairHint, lp(-1, -2, top = dp(16)))
        pairButton = PressButton(context, null, "ПОКАЗАТЬ КОД") { link.pair() }
        addView(pairButton, lp(-1, dp(56), top = dp(32)))
        codeBox = EditText(context).apply {
            alpha = 0f; background = null; isCursorVisible = false; isLongClickable = false
            val hexOnly = InputFilter { src, st, en, _, _, _ -> src.subSequence(st, en).filter { it.uppercaseChar() in "0123456789ABCDEF" } }
            filters = arrayOf(hexOnly, InputFilter.AllCaps(), InputFilter.LengthFilter(6))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addTextChangedListener(watcher { e ->
                val t = e.toString(); slots.code = t
                if (t.length == 6) submitCode(t)
            })
        }
        addView(codeBox, lp(dp(1), dp(1)))
    }

    // ── the header and red ownership ─────────────────────────────────────

    private fun deviceName() = (if (lastState == Link.State.READY) lastDetail else link.name).ifEmpty { "StonedTV" }

    /** One place decides what the header says and who is red (phone steal order §2). */
    private fun render() {
        if (!built) return
        val owner = RedOwner.current
        val name = deviceName().uppercase()
        when {
            owner == Owner.LINK_LOST -> header.show(stateToken, name, "ПОВТОРЯЮ", 0, true)
            owner == Owner.LIVE_MIC && micLive -> header.show("ГОЛОС", "ГОВОРИТЕ", "", 0, true, meter = micLevel)
            owner == Owner.LIVE_KBD && kbdLive -> header.show("ВВОД ТЕКСТА", Header.ECHO + textBox.text.toString() + "_", "", 0, true, echo = true)
            else -> header.show(stateToken, name, if (appName.isEmpty()) "" else "СЕЙЧАС · " + appName.uppercase(), appColor, false)
        }
        mic.live = owner == Owner.LIVE_MIC && micLive
        mic.setLabel(if (micLive) "■ стоп" else "● голос")
        slots.red = owner == Owner.LIVE_PAIR
        val on = micLive || kbdLive
        if (on != keepOn) {   // setFlags relayouts the window; only touch it on a change
            keepOn = on
            if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun flash(token: String) { if (built) header.flash(token) }
    private fun fail(token: String) { flash(token); if (built) Haptic.reject(header) }

    // ── actions (the phone never echoes button names; only results and errors) ──

    private fun send(code: Int): Boolean = link.key(code).also { if (!it) fail("НЕТ СВЯЗИ") }
    private fun openLink(l: String): Boolean = link.open(l).also { if (!it) fail("НЕТ СВЯЗИ") }

    private fun themeName(m: Int) = when (m) { 1 -> "СВЕТЛАЯ"; 2 -> "ТЁМНАЯ"; else -> "АВТО" }
    private fun sleepName(m: Int) = when (m) { -1 -> ""; 0 -> "ВЫКЛ"; else -> "$m МИН" }

    private fun menu() {
        if (kbdLive) showText(false)   // the sheet sits at the bottom; never under the soft keyboard
        showMenu()
    }

    private fun showMenu() = sheet.show("МЕНЮ", listOf(
        Sheet.Row("Питание") { sheet.dismiss(); send(Key.POWER) },
        Sheet.Row("Сон", sleepName(lastSleep)) { sleepSheet() },
        Sheet.Row("Тема", themeName(themeMode())) { themeSheet() },
        Sheet.Row("IP проектора", link.host ?: "—") { ipSheet() },
        Sheet.Row("Сопрячь заново") { sheet.dismiss(); link.repair() },
    ))

    private fun sleepSheet() = sheet.show("СОН", listOf(15, 30, 60, 90, 0).map { m ->
        Sheet.Row(if (m == 0) "Выключить" else "$m мин", selected = m == lastSleep) {
            sheet.dismiss()
            if (openLink("stonedtv://sleep?m=$m")) { lastSleep = m; flash("СОН " + sleepName(m)) }
        }
    })

    private fun themeSheet() = sheet.show("ТЕМА", listOf("Авто", "Светлая", "Тёмная").mapIndexed { m, title ->
        Sheet.Row(title, selected = m == themeMode()) {
            sheet.dismiss()
            if (openLink("stonedtv://theme?m=$m")) { prefs.edit().putInt("theme_mode", m).apply(); applyTheme(); flash("ТЕМА " + themeName(m)) }
        }
    })

    private fun ipSheet() {
        val e = EditText(this).apply {
            typeface = Faces.mono; setTextColor(Tokens.INK); setHintTextColor(Tokens.INK_3); textSize = Type.P_BODY.size
            setText(link.host ?: "192.168.1."); hint = "192.168.1.20"; inputType = InputType.TYPE_CLASS_PHONE; isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            background = null; setPadding(0, dp(12), 0, dp(12))
        }
        val connect = { e.text.toString().trim().takeIf { it.isNotEmpty() }?.let(link::setHost); sheet.dismiss() }
        e.setOnEditorActionListener { _, _, ev -> if (ev == null || ev.action == KeyEvent.ACTION_DOWN) connect(); true }
        sheet.show("IP ПРОЕКТОРА", listOf(Sheet.Row("Подключить") { connect() }, Sheet.Row("Отмена") { sheet.dismiss() }), extra = e)
        e.requestFocus(); e.setSelection(e.text.length)
        e.post { imm.showSoftInput(e, InputMethodManager.SHOW_IMPLICIT) }
    }

    // ── text: live typing ────────────────────────────────────────────────

    private fun showText(show: Boolean) {
        if (show == kbdLive) return
        kbdLive = show
        if (show) {
            if (sheet.open) sheet.dismiss()
            // the keyboard overlays the bottom half; the header at the top shows what is sent
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
            textBox.setText(""); lastSent = ""
            textBox.requestFocus(); textBox.post { imm.showSoftInput(textBox, InputMethodManager.SHOW_IMPLICIT) }
            RedOwner.claim(Owner.LIVE_KBD)
        } else {
            flushText()     // what was typed in the last 90 ms still reaches the projector
            imm.hideSoftInputFromWindow(textBox.windowToken, 0); textBox.clearFocus()
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            RedOwner.release(Owner.LIVE_KBD)
        }
        render()
    }

    /**
     * The TV treats every IME edit as text *inserted at its cursor*, so sending the whole field
     * on each change duplicated letters ("п", "пр" → "ппр"). Send only the difference: the new
     * tail as an insert, removed characters as DEL presses.
     */
    private val textPush = Runnable {
        val t = textBox.text.toString()
        if (t == lastSent || !link.ready) return@Runnable
        var common = t.commonPrefixWith(lastSent).length
        // the TV's backspace erases a whole character (emoji, surrogate pair): diff and count in
        // graphemes of what was sent, never from the middle of one
        var dels = 0
        if (common < lastSent.length) {
            val bi = BreakIterator.getCharacterInstance().apply { setText(lastSent) }
            if (!bi.isBoundary(common)) common = bi.preceding(common).coerceAtLeast(0)
            var b = common
            while (true) { b = bi.following(b); if (b == BreakIterator.DONE) break; dels++ }
        }
        repeat(dels) { link.key(Key.DEL) }
        val tail = t.substring(common)
        if (tail.isNotEmpty()) link.text(tail)
        lastSent = t
    }

    private fun flushText() { textBox.removeCallbacks(textPush); textPush.run() }

    private fun pushText() {
        if (!kbdLive) return
        textBox.removeCallbacks(textPush); textBox.postDelayed(textPush, 90)
    }

    // ── voice ────────────────────────────────────────────────────────────

    private fun toggleVoice() {
        voice?.let { if (it.active) { it.stop(); return } }
        if (link.voicePending) { flash("ЖДУ ПРОЕКТОР"); return }     // a second SEARCH would close the TV's voice UI
        if (!voiceOk) { fail("ГОЛОС НЕДОСТУПЕН"); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7); return
        }
        if (!link.startVoice()) { fail("НЕТ СВЯЗИ"); return }
        flash("ЖДУ ПРОЕКТОР")
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        if (rc == 7 && r.firstOrNull() == PackageManager.PERMISSION_GRANTED) toggleVoice() else if (rc == 7) fail("НЕТ ДОСТУПА К МИКРОФОНУ")
    }

    override fun voiceReady() {
        micLive = true; micLevel = 0
        RedOwner.claim(Owner.LIVE_MIC); render()
        voice = Voice(onChunk = { link.voiceChunk(it) }, onLevel = { lvl ->
            // 5-cell meter; redraw only when a cell changes (≤ 10 fps)
            val cells = (lvl / 0.12f * 5f).toInt().coerceIn(0, 5)
            if (cells != micLevel) { micLevel = cells; runOnUiThread { render() } }
        }, onDone = { ok ->
            runOnUiThread { link.voiceEnd(); if (micLive) { stopMic(); if (ok) flash("ИЩУ") else fail("МИКРОФОН ЗАНЯТ") } }
        }).also { it.start() }
    }

    private fun stopMic() {
        if (!micLive) return
        micLive = false; RedOwner.release(Owner.LIVE_MIC); render()
    }

    override fun voiceFailed() { stopMic(); fail("ГОЛОС НЕ ОТВЕТИЛ") }

    private fun submitCode(c: String) {
        link.code(c) { ok ->
            codeBox.setText("")
            if (ok) { imm.hideSoftInputFromWindow(codeBox.windowToken, 0); flash("ГОТОВО") }
            else fail("НЕ ТО")
        }
    }

    // ── Link.Ui ──────────────────────────────────────────────────────────

    override fun state(s: Link.State, detail: String) {
        lastState = s; lastDetail = detail
        if (s == Link.State.OFFLINE) RedOwner.claim(Owner.LINK_LOST)
        else if (s != Link.State.CONNECTING) RedOwner.release(Owner.LINK_LOST)
        if (s == Link.State.CODE) RedOwner.claim(Owner.LIVE_PAIR) else RedOwner.release(Owner.LIVE_PAIR)
        if (s != Link.State.READY) { appName = "" }
        stateToken = when (s) {
            Link.State.SEARCHING -> "ПОИСК ПРОЕКТОРА"
            Link.State.CONNECTING -> "ПОДКЛЮЧАЮСЬ · $detail"
            Link.State.READY -> "ПОДКЛЮЧЕНО" + (link.host?.let { " · $it" } ?: "")
            Link.State.NEEDS_PAIRING -> "НУЖНО СОПРЯЖЕНИЕ"
            Link.State.CODE -> "ВВОД КОДА"
            Link.State.OFFLINE -> "НЕТ СВЯЗИ" + (if (detail.isNotEmpty()) " · $detail" else "")
        }.uppercase()
        if (s != Link.State.READY) { lastVol = null; showVolume() }
        if (!built) return
        val pairing = s == Link.State.NEEDS_PAIRING || s == Link.State.CODE
        remotePane.visibility = if (pairing) View.GONE else View.VISIBLE
        pairPane.visibility = if (pairing) View.VISIBLE else View.GONE
        if (pairing) {
            if (kbdLive) showText(false)
            if (sheet.open) sheet.dismiss()
            val code = s == Link.State.CODE
            pairTitle.text = if (code) "Код на экране проектора" else "Нужно сопряжение"
            pairHint.text = if (code) "" else "Телефон ещё не сопряжён с проектором. Нажмите кнопку — на экране проектора появится код." +
                (if (detail.isNotEmpty()) "\n\n${detail.uppercase()}" else "")
            slots.visibility = if (code) View.VISIBLE else View.GONE
            pairNote.visibility = slots.visibility
            pairHint.visibility = if (code) View.GONE else View.VISIBLE
            pairButton.visibility = if (code) View.GONE else View.VISIBLE
            if (code) {
                codeBox.setText(""); slots.code = ""; codeBox.requestFocus()
                codeBox.post { imm.showSoftInput(codeBox, InputMethodManager.SHOW_IMPLICIT) }
            }
        } else if (::codeBox.isInitialized && codeBox.hasFocus()) {
            imm.hideSoftInputFromWindow(codeBox.windowToken, 0); codeBox.clearFocus()
        }
        if (s != Link.State.READY && micLive) { voice?.stop(); stopMic() }
        if (s == Link.State.READY && kbdLive) pushText()     // text typed while the link was down
        render()
    }

    override fun app(pkg: String) {
        val glyph = apps.firstOrNull { it.second == pkg }?.third
        appName = names[pkg] ?: if (pkg == Link.LAUNCHER) "Главный экран" else ""
        appColor = if (glyph != null) Tokens.app(glyph) else 0
        render()
    }

    override fun volume(level: Int, max: Int, muted: Boolean) {
        lastVol = if (muted || max <= 0) 0 else (level * 16 + max / 2) / max
        showVolume()
    }

    /** The volume panel: 16 segments once the projector has reported a level, blank before. */
    private fun showVolume() {
        if (!built) return
        val v = lastVol
        volMeter.known = v != null; volMeter.lit = v ?: 0
        volMeter.on = Tokens.INK; volMeter.off = Tokens.PLATE_2
        (volMeter.parent as? View)?.contentDescription = if (v == null) null else "Громкость ${v * 100 / 16} %"
    }

    /** The projector opened a text field (search box, login…): bring up the phone keyboard. */
    override fun keyboardShown() { if (textOk && !kbdLive && lastState == Link.State.READY) showText(true) }

    override fun features(appLinks: Boolean, text: Boolean, voice: Boolean) {
        val changed = appLinks != appLinksOk
        appLinksOk = appLinks; textOk = text; voiceOk = voice
        if (!built) return
        keyboardButton.visibility = if (text) View.VISIBLE else View.INVISIBLE
        mic.dim = !voice
        if (!appLinks && changed) flash("ПРИЛОЖЕНИЯ НЕДОСТУПНЫ")
    }

    override fun linkFailed() = fail("НЕ ОТКРЫЛОСЬ")
}
