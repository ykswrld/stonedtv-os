package os.cube.atv

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/** Minimal protobuf: just varints, length-delimited fields and nested messages. */
class Pb {
    private val out = ByteArrayOutputStream()

    fun varint(field: Int, v: Long): Pb { tag(field, 0); writeVarint(out, v); return this }
    fun int(field: Int, v: Int) = varint(field, v.toLong() and 0xFFFFFFFFL)
    fun bool(field: Int, v: Boolean) = varint(field, if (v) 1 else 0)
    fun bytes(field: Int, b: ByteArray): Pb { tag(field, 2); writeVarint(out, b.size.toLong()); out.write(b); return this }
    fun string(field: Int, s: String) = bytes(field, s.toByteArray(Charsets.UTF_8))
    fun msg(field: Int, m: Pb) = bytes(field, m.toByteArray())

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun tag(field: Int, wire: Int) = writeVarint(out, ((field shl 3) or wire).toLong())

    companion object {
        fun writeVarint(o: OutputStream, value: Long) {
            var v = value
            while (true) {
                if (v and 0x7FL.inv() == 0L) { o.write(v.toInt()); return }
                o.write(((v and 0x7F) or 0x80).toInt()); v = v ushr 7
            }
        }

        fun readVarint(i: InputStream): Long {
            var shift = 0; var r = 0L
            while (true) {
                val b = i.read(); if (b < 0) throw java.io.EOFException()
                r = r or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return r
                shift += 7; if (shift > 63) throw java.io.IOException("varint too long")
            }
        }

        /** Each message on the wire: varint length, then the message bytes. */
        fun writeFrame(o: OutputStream, m: Pb) {
            // One write call = one TLS record: length and body must not go out separately.
            val b = m.toByteArray(); val f = ByteArrayOutputStream(b.size + 5)
            writeVarint(f, b.size.toLong()); f.write(b); o.write(f.toByteArray()); o.flush()
        }

        fun readFrame(i: InputStream): Msg {
            val len = readVarint(i)
            if (len < 0 || len > 1 shl 20) throw java.io.IOException("bad frame length $len")
            val n = len.toInt()
            val b = ByteArray(n); var off = 0
            while (off < n) { val r = i.read(b, off, n - off); if (r < 0) throw java.io.EOFException(); off += r }
            return Msg(b)
        }
    }
}

/** Decoded message: field number → list of raw values (Long for varints, ByteArray for length-delimited). */
class Msg(val raw: ByteArray) {
    val fields: Map<Int, List<Any>> = parse(raw)

    fun has(f: Int) = fields.containsKey(f)
    fun long(f: Int): Long? = fields[f]?.firstOrNull() as? Long
    fun bytes(f: Int): ByteArray? = fields[f]?.firstOrNull() as? ByteArray
    fun msg(f: Int): Msg? = bytes(f)?.let(::Msg)
    fun string(f: Int): String? = bytes(f)?.toString(Charsets.UTF_8)

    override fun toString() = fields.entries.joinToString(", ", "{", "}") { (k, v) ->
        "$k=" + v.joinToString("|") { x -> if (x is ByteArray) "bytes(${x.size})" else x.toString() }
    }

    private companion object {
        fun parse(b: ByteArray): Map<Int, List<Any>> {
            val m = LinkedHashMap<Int, MutableList<Any>>()
            val i = b.inputStream()
            while (i.available() > 0) {
                val tag = Pb.readVarint(i); val f = (tag ushr 3).toInt(); val w = (tag and 7).toInt()
                val v: Any = when (w) {
                    0 -> Pb.readVarint(i)
                    2 -> {
                        val n = Pb.readVarint(i)
                        if (n < 0 || n > i.available()) throw java.io.IOException("bad field length $n")
                        full(i, ByteArray(n.toInt()))
                    }
                    1 -> full(i, ByteArray(8))
                    5 -> full(i, ByteArray(4))
                    else -> throw java.io.IOException("wire type $w")
                }
                m.getOrPut(f) { ArrayList() }.add(v)
            }
            return m
        }

        /** Reads exactly b.size bytes (a ByteArrayInputStream reads all that is left in one call). */
        fun full(i: java.io.InputStream, b: ByteArray): ByteArray {
            if (b.isNotEmpty() && i.read(b) != b.size) throw java.io.EOFException()
            return b
        }
    }
}
