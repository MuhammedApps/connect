package com.muhammedapps.connect.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** Cihaz kimliği: EC P-256 anahtarı ve kendinden imzalı sertifika. */
class Identity private constructor(private val key: PrivateKey, private val cert: X509Certificate) {
    val fingerprint: ByteArray = Protocol.sha256(cert.encoded)

    /**
     * CA doğrulaması bilerek yapılmaz: el sıkışmadan sonra karşı sertifikanın
     * parmak izi eşleşme kaydıyla karşılaştırılır (Session.paired).
     */
    fun sslContext(): SSLContext {
        val store = KeyStore.getInstance("PKCS12")
        store.load(null, null)
        val password = "connect".toCharArray()
        store.setKeyEntry("id", key, password, arrayOf(cert))
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keys.init(store, password)
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                require(chain.isNotEmpty())
            }

            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                require(chain.isNotEmpty())
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        return SSLContext.getInstance("TLS").apply { init(keys.keyManagers, arrayOf(trust), null) }
    }

    companion object {
        /** Anahtar uygulamaya özel dizinde tutulur (yedeklemeye kapalı). */
        fun load(dir: File): Identity {
            val keyFile = File(dir, "key.der")
            val certFile = File(dir, "cert.der")
            if (!keyFile.exists() || !certFile.exists()) create(keyFile, certFile)
            val key = KeyFactory.getInstance("EC")
                .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
            val cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(certFile.readBytes())) as X509Certificate
            return Identity(key, cert)
        }

        private fun create(keyFile: File, certFile: File) {
            val generator = KeyPairGenerator.getInstance("EC")
            generator.initialize(ECGenParameterSpec("secp256r1"))
            val pair = generator.generateKeyPair()
            // ecdsa-with-SHA256
            val algorithm = der(0x30, der(0x06, Protocol.unhex("2a8648ce3d040302")))
            // CN=connect
            val name = der(0x30, der(0x31, der(0x30,
                der(0x06, Protocol.unhex("550403")) + der(0x0c, "connect".toByteArray()))))
            val validity = der(0x30,
                der(0x17, "250101000000Z".toByteArray()) + der(0x18, "20750101000000Z".toByteArray()))
            val serial = ByteArray(8).also { SecureRandom().nextBytes(it) }
            serial[0] = (serial[0].toInt() and 0x3f or 0x40).toByte()
            val tbs = der(0x30, der(0xa0, der(0x02, byteArrayOf(2))) + der(0x02, serial) +
                    algorithm + name + validity + name + pair.public.encoded)
            val signer = Signature.getInstance("SHA256withECDSA")
            signer.initSign(pair.private)
            signer.update(tbs)
            val cert = der(0x30, tbs + algorithm + der(0x03, byteArrayOf(0) + signer.sign()))
            keyFile.writeBytes(pair.private.encoded)
            certFile.writeBytes(cert)
        }

        private fun der(tag: Int, body: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(tag)
            val n = body.size
            when {
                n < 128 -> out.write(n)
                n < 256 -> { out.write(0x81); out.write(n) }
                else -> { out.write(0x82); out.write(n shr 8); out.write(n and 0xff) }
            }
            out.write(body)
            return out.toByteArray()
        }
    }
}
