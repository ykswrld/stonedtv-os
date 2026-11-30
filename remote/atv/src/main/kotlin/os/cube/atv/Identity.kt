package os.cube.atv

import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * Our client identity (RSA key + self-signed certificate), kept in a PKCS12 file. The TV pairs
 * with this certificate: lose it and the phone has to pair again.
 */
class Identity private constructor(val key: PrivateKey, val cert: X509Certificate) {
    companion object {
        private const val ALIAS = "atv"
        private val PWD = "stonedtv-remote".toCharArray()

        fun loadOrCreate(file: File, cn: String = "StonedTV Remote"): Identity {
            if (file.exists()) runCatching {
                val ks = KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, PWD) } }
                return Identity(ks.getKey(ALIAS, PWD) as PrivateKey, ks.getCertificate(ALIAS) as X509Certificate)
            }
            val (kp, cert) = SelfSignedCert.create(cn)
            val ks = KeyStore.getInstance("PKCS12").apply { load(null, null); setKeyEntry(ALIAS, kp.private, PWD, arrayOf(cert)) }
            file.parentFile?.mkdirs()
            file.outputStream().use { ks.store(it, PWD) }
            return Identity(kp.private, cert)
        }
    }

    /** Always offer our certificate (the TV may not list acceptable issuers). */
    private val keyManager = object : X509ExtendedKeyManager() {
        override fun getClientAliases(t: String?, i: Array<out Principal>?) = arrayOf(ALIAS)
        override fun chooseClientAlias(t: Array<out String>?, i: Array<out Principal>?, s: Socket?) = ALIAS
        override fun chooseEngineClientAlias(t: Array<out String>?, i: Array<out Principal>?, e: SSLEngine?) = ALIAS
        override fun getServerAliases(t: String?, i: Array<out Principal>?) = null
        override fun chooseServerAlias(t: String?, i: Array<out Principal>?, s: Socket?) = null
        override fun getCertificateChain(a: String?) = arrayOf(cert)
        override fun getPrivateKey(a: String?) = key
    }

    /** The TV's certificate is self-signed: accept it (pairing is what establishes trust). */
    private val trustAll = object : X509TrustManager {
        override fun checkClientTrusted(c: Array<out X509Certificate>?, a: String?) {}
        override fun checkServerTrusted(c: Array<out X509Certificate>?, a: String?) {}
        override fun getAcceptedIssuers() = arrayOf<X509Certificate>()
    }

    /**
     * [pin] = SHA-256 of the TV's public key (see [spki]) seen on an earlier connection: a
     * different key fails with [SSLPeerUnverifiedException] (trust on first use; null = no check).
     */
    fun connect(host: String, port: Int, tls12: Boolean = false, timeoutMs: Int = 5000, pin: ByteArray? = null): SSLSocket {
        val ctx = SSLContext.getInstance("TLS").apply { init(arrayOf(keyManager), arrayOf(trustAll), SecureRandom()) }
        val raw = Socket().apply { tcpNoDelay = true; connect(InetSocketAddress(host, port), timeoutMs); soTimeout = timeoutMs }
        val s = ctx.socketFactory.createSocket(raw, host, port, true) as SSLSocket
        try {
            if (tls12) s.enabledProtocols = arrayOf("TLSv1.2")
            s.startHandshake()
            if (pin != null && !MessageDigest.isEqual(spki(s), pin)) throw SSLPeerUnverifiedException("TV certificate changed")
        } catch (e: Exception) { runCatching { s.close() }; throw e }
        return s
    }

    /** SHA-256 of the peer's public key (survives a re-issued certificate with the same key). */
    fun spki(s: SSLSocket): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(s.session.peerCertificates[0].publicKey.encoded)
}
