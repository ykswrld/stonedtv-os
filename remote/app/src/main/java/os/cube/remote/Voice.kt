package os.cube.remote

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.sqrt

/**
 * Microphone → TV voice search. Records 16-bit PCM at 8 kHz mono (what the TV's remote
 * service expects) and hands it over in 8 KiB pieces (half a second each; smaller pieces
 * would be padded with silence). Stops by itself after ~1.2 s of quiet following speech,
 * or after 8 s, or when [stop] is called.
 */
class Voice(private val onChunk: (ByteArray) -> Unit, private val onLevel: (Float) -> Unit, private val onDone: (sent: Boolean) -> Unit) {
    @Volatile private var running = false

    /** [onDone] gets false when nothing was recorded (mic busy or failed to start). */
    @SuppressLint("MissingPermission")    // checked by the caller
    fun start() {
        if (running) return
        running = true
        Thread({
            val rate = 8000
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = runCatching {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192) * 2)
            }.getOrNull()
            if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) { rec?.release(); running = false; onDone(false); return@Thread }
            val chunk = ByteArray(8192); var fill = 0
            val buf = ByteArray(1600)                       // 100 ms
            var heard = false; var quietMs = 0; var totalMs = 0
            var sent = false
            try {
                runCatching { rec.startRecording() }
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    while (running && totalMs < 8000) {
                        val n = rec.read(buf, 0, buf.size)
                        if (n < 0) break                                        // dead or invalid recorder: never spin
                        if (n == 0) { totalMs += 100; continue }
                        totalMs += n * 1000 / (rate * 2)
                        // loudness for the UI and for end-of-speech detection
                        var sum = 0.0
                        for (i in 0 until n - 1 step 2) { val s = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toDouble(); sum += s * s }
                        val rms = sqrt(sum / (n / 2)) / 32768.0
                        onLevel(rms.toFloat())
                        if (rms > 0.04) { heard = true; quietMs = 0 } else if (heard) quietMs += n * 1000 / (rate * 2)
                        var off = 0
                        while (off < n) {
                            val c = minOf(n - off, chunk.size - fill)
                            System.arraycopy(buf, off, chunk, fill, c); fill += c; off += c
                            if (fill == chunk.size) { onChunk(chunk.copyOf()); sent = true; fill = 0 }
                        }
                        if (heard && quietMs >= 1200) break
                    }
                    if (fill > 0) { onChunk(chunk.copyOf(fill)); sent = true }
                }
            } finally {
                runCatching { rec.stop() }; rec.release()
                running = false; onDone(sent)
            }
        }, "voice").start()
    }

    fun stop() { running = false }
    val active get() = running
}
