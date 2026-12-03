package com.tuhinislam.mouselink.core.crypto

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.tuhinislam.mouselink.core.protocol.ProtocolConstants
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Date
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class DeviceIdentity private constructor(
    val deviceUuid: String,
    val deviceName: String,
    val privateKey: PrivateKey,
    val publicKey: PublicKey,
    val certificate: X509Certificate,
    val publicKeyPem: String,
    val fingerprint: String
) {
    fun createServerSslContext(): SSLContext {
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry(
                "mouselink",
                privateKey,
                charArrayOf(),
                arrayOf(certificate)
            )
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, charArrayOf())
        }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(kmf.keyManagers, arrayOf<TrustManager>(PermissiveTrustManager), SecureRandom())
        return ctx
    }

    fun createClientSslContext(): SSLContext {
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(PermissiveTrustManager), SecureRandom())
        return ctx
    }

    fun wrapClientSocket(
        rawSocket: Socket,
        host: String,
        port: Int,
        expectedFingerprint: String? = null
    ): SSLSocket {
        val ctx = createClientSslContext()
        val sslSocket = ctx.socketFactory.createSocket(rawSocket, host, port, true) as SSLSocket
        if (ProtocolConstants.TLS_PROTOCOL in sslSocket.supportedProtocols) {
            sslSocket.enabledProtocols = arrayOf(ProtocolConstants.TLS_PROTOCOL)
        }
        sslSocket.useClientMode = true
        sslSocket.startHandshake()

        if (!expectedFingerprint.isNullOrBlank()) {
            val peerFp = getPeerCertFingerprint(sslSocket)
            if (!peerFp.isNullOrBlank() && !peerFp.equals(expectedFingerprint, ignoreCase = true)) {
                runCatching { sslSocket.close() }
                throw SecurityException("TLS certificate fingerprint mismatch: expected $expectedFingerprint, got $peerFp")
            }
        }
        return sslSocket
    }

    fun wrapServerSocket(rawSocket: Socket, serverSslContext: SSLContext): SSLSocket {
        val sslSocket = serverSslContext.socketFactory.createSocket(
            rawSocket,
            rawSocket.inetAddress.hostAddress,
            rawSocket.port,
            true
        ) as SSLSocket
        if (ProtocolConstants.TLS_PROTOCOL in sslSocket.supportedProtocols) {
            sslSocket.enabledProtocols = arrayOf(ProtocolConstants.TLS_PROTOCOL)
        }
        sslSocket.useClientMode = false
        sslSocket.needClientAuth = false
        sslSocket.startHandshake()
        return sslSocket
    }

    companion object {
        private const val PREFS_NAME = "mouselink_identity_v2"
        private const val KEYSTORE_ALIAS = "mouselink_priv_wrap_v2"
        private const val KEY_UUID = "device_uuid"
        private const val KEY_PRIV_WRAPPED = "private_key_wrapped"
        private const val KEY_PRIV_IV = "private_key_iv"
        private const val KEY_PRIV_PLAIN = "private_key_pkcs8_b64"
        private const val KEY_CERT_PEM = "certificate_pem"

        fun loadOrCreate(context: Context, customName: String? = null): DeviceIdentity {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val existingUuid = prefs.getString(KEY_UUID, null)?.takeIf { it.isNotBlank() }
            val existingCertPem = prefs.getString(KEY_CERT_PEM, null)?.takeIf { it.isNotBlank() }
            val defaultName = customName?.takeIf { it.isNotBlank() }
                ?: "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}".trim()

            if (existingUuid != null && existingCertPem != null) {
                val privBytes = loadStoredPrivateKeyBytes(prefs)
                if (privBytes != null) {
                    runCatching {
                        val privateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(privBytes))
                        val cert = parseCertificatePem(existingCertPem)
                        val publicKey = cert.publicKey
                        return DeviceIdentity(
                            deviceUuid = existingUuid,
                            deviceName = defaultName,
                            privateKey = privateKey,
                            publicKey = publicKey,
                            certificate = cert,
                            publicKeyPem = encodePublicKeyPem(publicKey),
                            fingerprint = calculateFingerprint(cert)
                        )
                    }
                }
            }

            val created = createEphemeral(defaultName)
            saveIdentity(prefs, created)
            return created
        }

        private fun saveIdentity(prefs: android.content.SharedPreferences, id: DeviceIdentity) {
            val pkcs8 = id.privateKey.encoded
            val certPem = encodeCertificatePem(id.certificate)
            val wrapped = runCatching { encryptWithAndroidKeystore(pkcs8) }.getOrNull()

            prefs.edit().apply {
                putString(KEY_UUID, id.deviceUuid)
                putString(KEY_CERT_PEM, certPem)
                if (wrapped != null) {
                    putString(KEY_PRIV_WRAPPED, Base64.getEncoder().encodeToString(wrapped.first))
                    putString(KEY_PRIV_IV, Base64.getEncoder().encodeToString(wrapped.second))
                    remove(KEY_PRIV_PLAIN)
                } else {
                    putString(KEY_PRIV_PLAIN, Base64.getEncoder().encodeToString(pkcs8))
                }
                apply()
            }
        }

        private fun loadStoredPrivateKeyBytes(prefs: android.content.SharedPreferences): ByteArray? {
            val wrappedB64 = prefs.getString(KEY_PRIV_WRAPPED, null)
            val ivB64 = prefs.getString(KEY_PRIV_IV, null)
            if (!wrappedB64.isNullOrBlank() && !ivB64.isNullOrBlank()) {
                val decoded = runCatching {
                    decryptWithAndroidKeystore(
                        Base64.getDecoder().decode(wrappedB64),
                        Base64.getDecoder().decode(ivB64)
                    )
                }.getOrNull()
                if (decoded != null) return decoded
            }
            val plainB64 = prefs.getString(KEY_PRIV_PLAIN, null) ?: return null
            return runCatching { Base64.getDecoder().decode(plainB64) }.getOrNull()
        }

        private fun getOrCreateWrapKey(): SecretKey {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return it }
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            gen.init(
                KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            return gen.generateKey()
        }

        private fun encryptWithAndroidKeystore(plain: ByteArray): Pair<ByteArray, ByteArray> {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateWrapKey())
            return cipher.doFinal(plain) to cipher.iv
        }

        private fun decryptWithAndroidKeystore(ciphertext: ByteArray, iv: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateWrapKey(), GCMParameterSpec(128, iv))
            return cipher.doFinal(ciphertext)
        }

        /** Pure-JVM constructor used for testing and headless crypto validation. */
        fun createEphemeral(deviceName: String = "Mouse Link Android", fixedUuid: String? = null): DeviceIdentity {
            val uuid = fixedUuid ?: UUID.randomUUID().toString()
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(ProtocolConstants.RSA_KEY_BITS, SecureRandom())
            val keyPair: KeyPair = kpg.generateKeyPair()

            val nowMs = System.currentTimeMillis()
            val cert = PureX509CertificateBuilder.generateSelfSigned(
                uuid = uuid,
                keyPair = keyPair,
                serialNumber = BigInteger(128, SecureRandom()),
                notBefore = Date(nowMs - 86_400_000L),
                notAfter = Date(nowMs + 3650L * 86_400_000L)
            )
            val pubPem = encodePublicKeyPem(keyPair.public)
            val fp = calculateFingerprint(cert)

            return DeviceIdentity(
                deviceUuid = uuid,
                deviceName = deviceName,
                privateKey = keyPair.private,
                publicKey = keyPair.public,
                certificate = cert,
                publicKeyPem = pubPem,
                fingerprint = fp
            )
        }

        fun encodePublicKeyPem(publicKey: PublicKey): String {
            return PureX509CertificateBuilder.encodePem("PUBLIC KEY", publicKey.encoded)
        }

        fun encodeCertificatePem(cert: X509Certificate): String {
            return PureX509CertificateBuilder.encodePem("CERTIFICATE", cert.encoded)
        }

        fun parseCertificatePem(pem: String): X509Certificate {
            val factory = CertificateFactory.getInstance("X.509")
            return factory.generateCertificate(ByteArrayInputStream(pem.toByteArray(Charsets.UTF_8))) as X509Certificate
        }

        fun parsePublicKeyPem(pem: String): PublicKey {
            val cleaned = pem
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replace("\\s".toRegex(), "")
            val der = Base64.getDecoder().decode(cleaned)
            return KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(der))
        }

        fun calculateFingerprint(cert: X509Certificate): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            return digest.joinToString(":") { "%02X".format(it) }
        }

        fun getPeerCertFingerprint(sslSocket: SSLSocket): String? {
            return try {
                val certs = sslSocket.session?.peerCertificates ?: return null
                val first = certs.firstOrNull() ?: return null
                val digest = MessageDigest.getInstance("SHA-256").digest(first.encoded)
                digest.joinToString(":") { "%02X".format(it) }
            } catch (_: Exception) {
                null
            }
        }
    }

    private object PermissiveTrustManager : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
