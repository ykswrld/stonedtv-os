package os.cube.atv

import java.io.File

/** Mac-side test against the real TV:  pair  → prompts for the code;  keys → sends a short D-pad walk. */
fun main(args: Array<String>) {
    val host = args.getOrNull(0) ?: "192.168.1.52"
    val mode = args.getOrNull(1) ?: "status"
    val id = Identity.loadOrCreate(File(System.getProperty("user.home"), ".stonedtv-remote/identity.p12"), "StonedTV Remote (Mac)")
    when (mode) {
        "pair" -> {
            val p = Pairing(id, host, "StonedTV Remote")
            p.start(); println("CODE_SHOWN — type the 6-character code from the TV:")
            while (true) {
                val code = readLine()?.trim() ?: return
                if (runCatching { p.finish(code) }.getOrElse { println("error: ${it.message}"); return }) { println("PAIRED"); return }
                println("code does not match, type again:")
            }
        }
        else -> {
            val done = java.util.concurrent.CountDownLatch(1)
            lateinit var r: Remote
            r = Remote(id, host, object : Remote.Listener {
                override fun onReady(model: String, vendor: String, powered: Boolean) {
                    println("READY model=$model vendor=$vendor powered=$powered features=${r.features}")
                    Thread {
                        if (mode == "keys") { args.drop(2).forEach { k -> r.key(k.toInt()); Thread.sleep(400) } }
                        if (mode == "open") args.getOrNull(2)?.let(r::open)
                        if (mode == "text") { args.drop(2).joinToString(" ").let { t -> for (n in 1..t.length) { r.text(t.take(n)); Thread.sleep(120) } } }
                        if (mode == "voice") { r.startVoice(); Thread.sleep(6000) }
                        Thread.sleep(800); r.close(); done.countDown()
                    }.start()
                }
                override fun onVolume(level: Int, max: Int, muted: Boolean) = println("VOLUME $level/$max muted=$muted")
                override fun onApp(pkg: String) = println("APP $pkg")
                override fun onVoiceReady(session: Int) {
                    println("VOICE session=$session")
                    val pcm = java.io.File(args.getOrNull(2) ?: return).readBytes()
                    // real-time pace: 8000 samples/s * 2 bytes = 16 KB/s
                    Thread {
                        var i = 0
                        while (i < pcm.size) { val e = minOf(pcm.size, i + 8192); r.voiceChunk(session, pcm.copyOfRange(i, e)); i = e; Thread.sleep(512) }
                        r.voiceEnd(session); println("VOICE sent ${pcm.size} bytes")
                    }.start()
                }
                override fun onClosed(needsPairing: Boolean, error: String?) { println("CLOSED needsPairing=$needsPairing err=$error"); done.countDown() }
            })
            Thread { r.run() }.start()
            done.await(25, java.util.concurrent.TimeUnit.SECONDS)
            System.exit(0)
        }
    }
}
