package os.cube.atv

import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

/**
 * Command channel on port 6466. The TV leads the handshake (configure → set_active → start);
 * we answer, then keys, app links and text can be sent. Pings are answered at once; 16 s of
 * silence closes the socket. Events arrive on the reader thread via [listener].
 */
class Remote(
    private val id: Identity,
    private val host: String,
    private val listener: Listener,
    /** Expected [Identity.spki] of the TV; a mismatch reports needsPairing. null = accept any (first use). */
    private val pin: ByteArray? = null,
) {
    interface Listener {
        fun onReady(model: String, vendor: String, powered: Boolean) {}
        fun onPower(on: Boolean) {}
        fun onVolume(level: Int, max: Int, muted: Boolean) {}
        fun onApp(pkg: String) {}
        fun onImeShown() {}
        fun onClosed(needsPairing: Boolean, error: String?) {}
        /** The TV rejected a request; [appLink] = it was an app link (app missing / link unknown). */
        fun onError(appLink: Boolean) {}
        /** The TV opened a voice session (after [startVoice]): stream audio with [voiceChunk]. */
        fun onVoiceReady(session: Int) {}
    }

    object Key {
        const val HOME = 3; const val BACK = 4; const val UP = 19; const val DOWN = 20; const val LEFT = 21; const val RIGHT = 22
        const val OK = 23; const val VOL_UP = 24; const val VOL_DOWN = 25; const val POWER = 26; const val ENTER = 66; const val DEL = 67
        const val MENU = 82; const val SEARCH = 84; const val PLAY_PAUSE = 85; const val NEXT = 87; const val PREV = 88
        const val REWIND = 89; const val FFWD = 90; const val MUTE = 164; const val SETTINGS = 176; const val SLEEP = 223
        const val WAKEUP = 224; const val ASSIST = 219
    }
    enum class Dir(val v: Int) { START_LONG(1), END_LONG(2), SHORT(3) }

    @Volatile private var sock: SSLSocket? = null
    /** [Identity.spki] of the TV seen on this connection (set once the handshake is done): store it as the pin. */
    @Volatile var serverPin: ByteArray? = null; private set
    private val writer = Executors.newSingleThreadExecutor()
    private val watchdog = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var lastIo = 0L
    @Volatile var ready = false; private set
    @Volatile private var closed = false
    private var active = 0
    private var model = ""; private var vendor = ""
    @Volatile private var imeCounter = 0; @Volatile private var fieldCounter = 0
    @Volatile private var hasIme = false; @Volatile private var hasField = false
    var features = 0; private set

    /** Blocking connect + reader loop; run on a background thread. */
    fun run() {
        var gotConfigure = false
        try {
            sock = try { id.connect(host, 6466, pin = pin) } catch (e: SSLException) { throw e } catch (e: IOException) {
                if (e.message?.contains("handshake", true) == true) id.connect(host, 6466, tls12 = true, pin = pin) else throw e
            }
            if (closed) { runCatching { sock?.close() }; return }      // closed while connecting
            serverPin = id.spki(sock!!)
            sock!!.soTimeout = 0
            touch()
            watchdog.scheduleWithFixedDelay({ if (System.currentTimeMillis() - lastIo > 16_000) close() }, 4, 4, TimeUnit.SECONDS)
            val input = sock!!.inputStream
            while (!closed) {
                val m = Pb.readFrame(input); touch()
                when {
                    m.has(1) -> { gotConfigure = true; onConfigure(m.msg(1)!!) }
                    m.has(2) -> send(Pb().msg(2, Pb().int(1, active)))
                    m.has(8) -> send(Pb().msg(9, Pb().int(1, (m.msg(8)!!.long(1) ?: 0).toInt())))
                    m.has(40) -> {
                        val on = m.msg(40)!!.long(1) == 1L
                        if (!ready) { ready = true; listener.onReady(model, vendor, on) } else listener.onPower(on)
                    }
                    m.has(50) -> m.msg(50)!!.let { v ->
                        listener.onVolume((v.long(7) ?: 0).toInt(), (v.long(6) ?: 0).toInt(), v.long(8) == 1L)
                    }
                    m.has(20) -> m.msg(20)!!.let { k ->
                        imeCounter = (k.msg(1)?.long(1) ?: 0).toInt(); fieldCounter = (k.msg(2)?.long(1) ?: 0).toInt()
                        hasIme = imeCounter != 0; hasField = fieldCounter != 0
                        k.msg(1)?.string(12)?.let(listener::onApp)
                    }
                    m.has(22) -> { m.msg(22)!!.msg(2)?.let { fieldCounter = (it.long(1) ?: 0).toInt(); hasField = true }; listener.onImeShown() }
                    m.has(3) -> listener.onError(m.msg(3)?.msg(2)?.has(90) == true)
                    m.has(30) -> if (voiceWanted) {
                        voiceWanted = false
                        val sid = (m.msg(30)!!.long(1) ?: 0).toInt()
                        send(Pb().msg(30, Pb().int(1, sid)))                         // echo begin, then audio may flow
                        listener.onVoiceReady(sid)
                    }
                    m.has(21) -> m.msg(21)!!.let { b ->
                        if (!hasIme) imeCounter = (b.long(1) ?: 0).toInt(); if (!hasField) fieldCounter = (b.long(2) ?: 0).toInt()
                    }
                }
            }
            listener.onClosed(false, null)
        } catch (e: SSLException) {
            val ours = closed                                               // our own close() never asks for pairing
            runCatching { sock?.close() }; close()
            listener.onClosed(needsPairing = !gotConfigure && !ours, error = e.message)
        } catch (e: Throwable) {
            val ours = closed
            runCatching { sock?.close() }; close()
            listener.onClosed(false, if (ours) null else e.message)
        }
    }

    private fun onConfigure(c: Msg) {
        val tv = (c.long(1) ?: 0).toInt()
        c.msg(2)?.let { d -> model = d.string(1).orEmpty(); vendor = d.string(2).orEmpty() }
        active = 623 and tv          // PING KEY IME VOICE POWER VOLUME APP_LINK, as far as the TV allows
        features = active
        send(Pb().msg(1, Pb().int(1, active).msg(2,
            Pb().int(3, 1).string(4, "1").string(5, "atvremote").string(6, "1.0.0"))))
    }

    @Volatile private var voiceWanted = false

    /** Presses SEARCH; the TV answers with a voice session → [Listener.onVoiceReady]. */
    fun startVoice() { voiceWanted = true; key(Key.SEARCH) }

    /** 16-bit little-endian PCM, 8 kHz mono. Split to ≤20 KiB, each padded to ≥8 KiB (TVs reject less). */
    fun voiceChunk(session: Int, pcm: ByteArray) {
        var i = 0
        while (i < pcm.size) {
            val end = minOf(pcm.size, i + 20 * 1024)
            var part = pcm.copyOfRange(i, end)
            if (part.size < 8 * 1024) part = part.copyOf(8 * 1024)
            send(Pb().msg(31, Pb().int(1, session).bytes(2, part)))
            i = end
        }
    }

    fun voiceEnd(session: Int) { voiceWanted = false; send(Pb().msg(32, Pb().int(1, session))) }

    fun key(code: Int, dir: Dir = Dir.SHORT) = send(Pb().msg(10, Pb().int(1, code).int(2, dir.v)))

    /** Opens an app (bare package name) or a deep link such as stonedtv://sleep?m=30. */
    fun open(link: String) {
        val l = if (link.contains("://")) link else "market://launch?id=$link"
        send(Pb().msg(90, Pb().string(1, l)))
    }

    /** Sets the focused TV text field to [text] (needs the IME feature). Call on every change: live typing. */
    fun text(text: String) {
        val obj = Pb().int(1, text.length).int(2, text.length).string(3, text)
        send(Pb().msg(21, Pb().int(1, imeCounter).int(2, fieldCounter).msg(3, Pb().int(1, 1).msg(2, obj))))
    }

    private fun send(p: Pb) {
        if (closed) return
        try { writer.execute { runCatching { sock?.let { Pb.writeFrame(it.outputStream, p) } } } }
        catch (_: java.util.concurrent.RejectedExecutionException) {}     // closed meanwhile
    }

    private fun touch() { lastIo = System.currentTimeMillis() }

    fun close() {
        if (closed) return
        closed = true; ready = false
        runCatching { sock?.close() }
        watchdog.shutdownNow(); writer.shutdown()
    }
}
