package os.cube.atv

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.TimeZone

/**
 * The TV wants a client certificate. Android and the JDK have no public API to *create* one,
 * so this writes a minimal self-signed X.509 v3 (RSA-2048, SHA256withRSA) in DER by hand.
 */
object SelfSignedCert {
    fun create(cn: String = "StonedTV Remote", years: Int = 30): Pair<KeyPair, X509Certificate> {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val name = seq(set(seq(oid(byteArrayOf(0x55, 0x04, 0x03)), utf8(cn))))       // CN=…
        val algo = seq(oid(SHA256_RSA), byteArrayOf(0x05, 0x00))
        val now = System.currentTimeMillis() - 86_400_000L
        val validity = seq(time(Date(now)), time(Date(now + years * 365L * 86_400_000L)))
        val tbs = seq(
            explicit0(der(0x02, byteArrayOf(2))),                                        // v3
            der(0x02, BigInteger.valueOf(now).toByteArray()),                            // serial
            algo, name, validity, name,
            kp.public.encoded,                                                           // SubjectPublicKeyInfo
        )
        val sig = Signature.getInstance("SHA256withRSA").apply { initSign(kp.private); update(tbs) }.sign()
        val cert = seq(tbs, algo, der(0x03, byteArrayOf(0) + sig))
        val x509 = CertificateFactory.getInstance("X.509").generateCertificate(cert.inputStream()) as X509Certificate
        return kp to x509
    }

    fun privateKey(pkcs8: ByteArray) = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
    fun cert(der: ByteArray) = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
    fun rsa(c: java.security.cert.Certificate) = c.publicKey as RSAPublicKey

    private val SHA256_RSA = byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)

    private fun len(n: Int): ByteArray = when {
        n < 0x80 -> byteArrayOf(n.toByte())
        n < 0x100 -> byteArrayOf(0x81.toByte(), n.toByte())
        n < 0x10000 -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
        else -> byteArrayOf(0x83.toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
    }
    private fun der(tag: Int, body: ByteArray) = byteArrayOf(tag.toByte()) + len(body.size) + body
    private fun cat(vararg p: ByteArray) = ByteArrayOutputStream().apply { p.forEach { write(it) } }.toByteArray()
    private fun seq(vararg p: ByteArray) = der(0x30, cat(*p))
    private fun set(vararg p: ByteArray) = der(0x31, cat(*p))
    private fun oid(b: ByteArray) = der(0x06, b)
    private fun utf8(s: String) = der(0x0C, s.toByteArray(Charsets.UTF_8))
    private fun explicit0(b: ByteArray) = der(0xA0, b)
    private fun time(d: Date): ByteArray {
        val f = java.text.SimpleDateFormat("yyyyMMddHHmmss'Z'", java.util.Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return der(0x18, f.format(d).toByteArray(Charsets.US_ASCII))                  // GeneralizedTime
    }
}
