package os.cube.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import os.cube.atv.Identity
import os.cube.atv.Pairing
import os.cube.atv.Remote
import java.io.File
import java.util.concurrent.Executors

/**
 * Keeps one live connection to the projector while the app is in front: last IP first, mDNS
 * (_androidtvremote2._tcp) when there is none or it stops answering (DHCP gave a new address),
 * reconnect with back-off, pairing when the TV does not know our certificate.
 * All [Ui] callbacks arrive on the main thread, and only from the current connection.
 */
class Link(private val c: Context, private val ui: Ui) {
    interface Ui {
        fun state(s: State, detail: String = "")
        fun volume(level: Int, max: Int, muted: Boolean) {}
        fun keyboardShown() {}
        /** The TV's foreground app changed (package name). */
        fun app(pkg: String) {}
        fun features(appLinks: Boolean, text: Boolean, voice: Boolean) {}
        fun linkFailed() {}
        fun voiceReady() {}
        fun voiceFailed() {}
    }
    enum class State { SEARCHING, CONNECTING, READY, NEEDS_PAIRING, CODE, OFFLINE }

    companion object { const val APP_LINK = 512; const val IME = 4; const val VOICE = 8; const val LAUNCHER = "os.cube.launcher" }

    private val main = Handler(Looper.getMainLooper())
    private val bg = Executors.newSingleThreadExecutor()
    private val prefs = c.getSharedPreferences("remote", Context.MODE_PRIVATE)
    @Volatile private var id: Identity? = null
    private var remote: Remote? = null
    private var pairing: Pairing? = null
    private var running = false
    private var backoff = 500L
    private var failures = 0
    var host: String? = prefs.getString("host", null); private set
    var name: String = prefs.getString("name", "") ?: ""; private set
    private var nsd: NsdManager? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private var lock: WifiManager.MulticastLock? = null
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var firstApp: String? = null
    private var linkUpDone = false

    fun start() {
        if (running) return
        running = true; backoff = 500L; failures = 0
        // key generation / PKCS12 load is slow: never on the main thread
        onBg {
            if (id == null) id = Identity.loadOrCreate(File(c.filesDir, "identity.p12"), "StonedTV Remote")
            main.post { if (running) { if (host == null) discover() else connect() } }
        }
    }

    fun stop() {
        running = false
        stopDiscovery()
        main.removeCallbacksAndMessages(null)
        remote?.close(); remote = null
        pairing?.let { p -> onBg { p.close() } }; pairing = null
        pendingVoice = false; pairBusy = false
    }

    /** For onDestroy: stops and ends the worker thread (it would leak once per activity). */
    fun destroy() { stop(); bg.shutdown() }

    /** bg work posted after [destroy] is dropped instead of throwing on the main thread. */
    private fun onBg(r: () -> Unit) { runCatching { bg.execute(r) } }

    /** Menu «pair again»: drop the live connection so a successful pairing reconnects. */
    fun repair() {
        remote?.let { r -> onBg { r.close() } }; remote = null
        pendingVoice = false
        ui.state(State.NEEDS_PAIRING)
    }

    fun setHost(h: String) {
        host = h; prefs.edit().putString("host", h).apply()
        remote?.close(); remote = null; failures = 0; backoff = 500L
        if (running) connect()
    }

    // ── commands (false = not connected, nothing sent) ───────────────────
    val ready get() = remote?.ready == true
    fun key(code: Int): Boolean { val r = remote?.takeIf { it.ready } ?: return false; r.key(code); return true }
    fun open(link: String): Boolean { val r = remote?.takeIf { it.ready } ?: return false; r.open(link); return true }
    fun text(t: String): Boolean { val r = remote?.takeIf { it.ready } ?: return false; r.text(t); return true }

    // ── voice ───────────────────────────────────────────────────────────
    private var voiceSession = -1
    private var pendingVoice = false
    /** SEARCH was sent and the TV has not opened a voice session yet. */
    val voicePending get() = pendingVoice
    private val voiceTimeout = Runnable { if (pendingVoice) { pendingVoice = false; ui.voiceFailed() } }

    /** Asks the TV for a voice session; [Ui.voiceReady] or [Ui.voiceFailed] follows within 2.5 s. */
    fun startVoice(): Boolean {
        val r = remote?.takeIf { it.ready } ?: return false
        voiceSession = -1; pendingVoice = true; r.startVoice()
        main.removeCallbacks(voiceTimeout); main.postDelayed(voiceTimeout, 2500)
        return true
    }
    fun voiceChunk(pcm: ByteArray) { val s = voiceSession; if (s >= 0) remote?.voiceChunk(s, pcm) }
    fun voiceEnd() { val s = voiceSession; voiceSession = -1; pendingVoice = false; main.removeCallbacks(voiceTimeout); if (s >= 0) remote?.voiceEnd(s) }

    // ── pairing ─────────────────────────────────────────────────────────
    private var pairBusy = false

    fun pair() {
        val h = host ?: return
        val ident = id ?: return
        if (pairBusy) return
        pairBusy = true
        // stay on the pairing screen while the code is requested
        ui.state(State.NEEDS_PAIRING, "ЗАПРОС КОДА…")
        onBg {
            val p = Pairing(ident, h, "StonedTV Remote · " + android.os.Build.MODEL)
            runCatching { p.start() }.onSuccess {
                main.post {
                    pairBusy = false
                    if (!running) { onBg { p.close() }; return@post }
                    pairing?.takeIf { it !== p }?.let { o -> onBg { o.close() } }
                    pairing = p; ui.state(State.CODE)
                }
            }.onFailure {
                p.close()
                main.post { pairBusy = false; if (running) ui.state(State.NEEDS_PAIRING, it.message ?: "ОШИБКА") }
            }
        }
    }

    /** done(true) paired; done(false) wrong code, the TV still shows it — type again. */
    fun code(code: String, done: (Boolean) -> Unit) {
        val p = pairing ?: return
        onBg {
            val ok = runCatching { p.finish(code) }
            main.post {
                if (!running) { onBg { p.close() }; return@post }
                when {
                    ok.isFailure -> { onBg { p.close() }; pairing = null; ui.state(State.NEEDS_PAIRING, "КОД НЕ ПОДОШЁЛ"); done(false) }
                    ok.getOrNull() == false -> done(false)
                    // reconnect even if an old connection is still up (re-pair from the menu): fresh features
                    else -> { pairing = null; savePin(null); done(true); remote?.let { r -> onBg { r.close() } }; remote = null; connect() }
                }
            }
        }
    }

    // ── connection ──────────────────────────────────────────────────────
    /**
     * The TV's public-key hash, pinned on the first good connection after pairing (trust on first
     * use; pairing itself checks the TV key through the code). A different key → NEEDS_PAIRING.
     */
    private fun storedPin(): ByteArray? = prefs.getString("tv_pin", null)
        ?.let { runCatching { android.util.Base64.decode(it, android.util.Base64.NO_WRAP) }.getOrNull() }
    private fun savePin(p: ByteArray?) {
        if (p == null) prefs.edit().remove("tv_pin").apply()
        else prefs.edit().putString("tv_pin", android.util.Base64.encodeToString(p, android.util.Base64.NO_WRAP)).apply()
    }

    private fun connect() {
        val h = host ?: return discover()
        val ident = id ?: return
        if (!running || remote != null) return
        ui.state(State.CONNECTING, name.ifEmpty { h })
        firstApp = null; linkUpDone = false
        lateinit var r: Remote
        r = Remote(ident, h, object : Remote.Listener {
            private fun ui(block: () -> Unit) { main.post { if (remote === r) block() } }
            override fun onReady(model: String, vendor: String, powered: Boolean) = ui {
                backoff = 500L; failures = 0; stopDiscovery()
                if (storedPin() == null) savePin(r.serverPin)
                ui.state(State.READY, name.ifEmpty { model.ifEmpty { h } })
                ui.features((r.features and APP_LINK) != 0, (r.features and IME) != 0, (r.features and VOICE) != 0)
                linkUp(r)
            }
            override fun onApp(pkg: String) = ui {
                if (firstApp == null) { firstApp = pkg; linkUp(r) }
                ui.app(pkg)
            }
            override fun onVolume(level: Int, max: Int, muted: Boolean) = ui { ui.volume(level, max, muted) }
            override fun onImeShown() = ui { ui.keyboardShown() }
            override fun onError(appLink: Boolean) = ui { if (appLink) ui.linkFailed() }
            override fun onVoiceReady(session: Int) = ui {
                // too late: the user was already told the TV did not answer — close it on the TV
                if (!pendingVoice) { r.voiceEnd(session); return@ui }
                pendingVoice = false; voiceSession = session; main.removeCallbacks(voiceTimeout); ui.voiceReady()
            }
            override fun onClosed(needsPairing: Boolean, error: String?) = ui {
                remote = null
                if (!running) return@ui
                if (needsPairing) { ui.state(State.NEEDS_PAIRING); return@ui }
                ui.state(State.OFFLINE, h)
                // the projector may have a new address: look for it while retrying the old one
                if (++failures >= 3) discover()
                main.postDelayed({ connect() }, backoff); backoff = (backoff * 2).coerceAtMost(15_000)
            }
        }, storedPin())
        remote = r
        Thread({ r.run() }, "atv-remote").start()
    }

    /**
     * Once per connect: tell the launcher the phone is here (it flashes the link plate), but only
     * if the first app the TV reports is the launcher itself, so playback is never interrupted.
     */
    private fun linkUp(r: Remote) {
        val first = firstApp ?: return
        if (linkUpDone || !r.ready) return
        linkUpDone = true
        if (first == LAUNCHER && (r.features and APP_LINK) != 0) r.open("stonedtv://link?state=up")
    }

    private fun discover() {
        if (discovery != null || !running) return
        if (host == null) ui.state(State.SEARCHING)
        runCatching { lock?.release() }
        lock = (c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createMulticastLock("stonedtv").apply { setReferenceCounted(false); acquire() }
        nsd = c.getSystemService(NsdManager::class.java)
        val l = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) { main.post { resolveQueue.addLast(s); nextResolve() } }
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) {
                main.post {
                    if (discovery !== this) return@post
                    stopDiscovery(); if (host == null) ui.state(State.OFFLINE, "ПОИСК НЕ ЗАПУСТИЛСЯ"); retryDiscover()
                }
            }
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
        }
        discovery = l
        runCatching { nsd?.discoverServices("_androidtvremote2._tcp", NsdManager.PROTOCOL_DNS_SD, l) }.onFailure {
            stopDiscovery(); if (host == null) ui.state(State.OFFLINE, "ПОИСК НЕ ЗАПУСТИЛСЯ"); retryDiscover()
        }
    }

    /** stop() drops it with the other main-queue callbacks. */
    private fun retryDiscover() { main.postDelayed({ if (!ready) discover() }, 5000) }

    /** One resolve at a time (older Android rejects parallel resolves with FAILURE_ALREADY_ACTIVE). */
    private fun nextResolve(retry: Int = 0) {
        if (resolving || discovery == null) return
        val s = resolveQueue.removeFirstOrNull() ?: return
        // with a saved name, ignore other TVs on the network
        if (name.isNotEmpty() && s.serviceName != name) { nextResolve(); return }
        resolving = true
        @Suppress("DEPRECATION")
        nsd?.resolveService(s, object : NsdManager.ResolveListener {
            override fun onResolveFailed(si: NsdServiceInfo, err: Int) = main.post {
                if (discovery == null || !running) return@post
                resolving = false
                if (err == NsdManager.FAILURE_ALREADY_ACTIVE || retry < 1) resolveQueue.addFirst(s)
                main.postDelayed({ nextResolve(retry + 1) }, 300)
            }.let {}
            override fun onServiceResolved(si: NsdServiceInfo) = main.post {
                if (discovery == null || !running) return@post
                resolving = false
                @Suppress("DEPRECATION") val ip = si.host?.hostAddress
                if (ip == null || ip.contains(':')) { nextResolve(); return@post }      // prefer IPv4
                name = si.serviceName; prefs.edit().putString("name", name).apply()
                stopDiscovery()
                if (ip != host || remote == null) setHost(ip)
            }.let {}
        }) ?: run { resolving = false }
    }

    private fun stopDiscovery() {
        discovery?.let { d -> runCatching { nsd?.stopServiceDiscovery(d) } }
        discovery = null; resolveQueue.clear(); resolving = false
        runCatching { lock?.release() }; lock = null
    }
}
