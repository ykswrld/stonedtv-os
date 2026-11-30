package os.cube.atv

import java.math.BigInteger
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.SSLSocket

/**
 * Pairing on port 6467 (polo protocol). [start] makes the TV show a 6-character hex code;
 * [finish] sends the hash built from both public keys and that code.
 */
class Pairing(private val id: Identity, private val host: String, private val clientName: String) {
    class PairingException(msg: String) : Exception(msg)

    private var sock: SSLSocket? = null

    private fun header() = Pb().int(1, 2).int(2, 200)                    // protocol_version=2, status=OK

    private fun send(p: Pb) = Pb.writeFrame(sock!!.outputStream, p)

    private fun expect(field: Int): Msg {
        val m = Pb.readFrame(sock!!.inputStream)
        val status = m.long(2)?.toInt() ?: 0
        if (status != 200) throw PairingException(if (status == 402) "BAD_SECRET" else "status $status")
        if (!m.has(field)) throw PairingException("expected field $field, got $m")
        return m
    }

    /** Steps 1–6. Returns when the code is on the TV screen; keep this object for [finish]. */
    fun start() {
        close()
        sock = id.connect(host, 6467).apply { soTimeout = 10_000 }
        send(header().msg(10, Pb().string(1, "atvremote").string(2, clientName)))
        expect(11)
        val enc = Pb().int(1, 3).int(2, 6)                                // HEXADECIMAL, 6 symbols
        send(header().msg(20, Pb().msg(1, enc).int(3, 1)))                 // input_encodings, preferred_role=INPUT
        expect(20)
        send(header().msg(30, Pb().msg(1, Pb().int(1, 3).int(2, 6)).int(2, 1)))
        expect(31)
        sock!!.soTimeout = 0                                               // the user is reading the code
    }

    /** false = the code does not match (typo): ask again, the socket stays open. */
    fun finish(code: String): Boolean {
        val c = code.trim().uppercase()
        require(c.length == 6 && c.all { it in "0123456789ABCDEF" }) { "code must be 6 hex characters" }
        val server = sock!!.session.peerCertificates[0].publicKey as RSAPublicKey
        val client = id.cert.publicKey as RSAPublicKey
        val md = MessageDigest.getInstance("SHA-256")
        md.update(unsigned(client.modulus)); md.update(unsigned(client.publicExponent))
        md.update(unsigned(server.modulus)); md.update(unsigned(server.publicExponent))
        md.update(hex(c.substring(2)))
        val digest = md.digest()
        if ((digest[0].toInt() and 0xFF) != c.substring(0, 2).toInt(16)) return false
        sock!!.soTimeout = 10_000
        send(header().msg(40, Pb().bytes(1, digest)))
        expect(41)
        close()
        return true
    }

    fun close() { runCatching { sock?.close() }; sock = null }

    private fun unsigned(b: BigInteger): ByteArray {
        val a = b.toByteArray(); var i = 0
        while (i < a.size - 1 && a[i] == 0.toByte()) i++
        return a.copyOfRange(i, a.size)
    }

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
