package com.tuhinislam.mouselink.core.crypto

import android.content.Context
import android.os.Build
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.tuhinislam.mouselink.core.protocol.ProtocolConstants
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter
import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.io.StringWriter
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
import java.security.Security
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Date
import java.util.UUID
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
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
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
        val ctx = SSLContext.getInstance(ProtocolConstants.TLS_PROTOCOL)
        ctx.init(kmf.keyManagers, arrayOf<TrustManager>(PermissiveTrustManager), SecureRandom())
        return ctx
    }

    fun createClientSslContext(): SSLContext {
        val ctx = SSLContext.getInstance(ProtocolConstants.TLS_PROTOCOL)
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
        sslSocket.enabledProtocols = arrayOf(ProtocolConstants.TLS_PROTOCOL)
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
        sslSocket.enabledProtocols = arrayOf(ProtocolConstants.TLS_PROTOCOL)
        sslSocket.useClientMode = false
        sslSocket.needClientAuth = false
        sslSocket.startHandshake()
        return sslSocket
    }

    companion object {
        private const val PREFS_NAME = "mouselink_identity_secure"
        private const val KEY_UUID = "device_uuid"
        private const val KEY_PRIV_PKCS8 = "private_key_pkcs8_b64"
        private const val KEY_CERT_PEM = "certificate_pem"

        init {
            ensureProvider()
        }

        fun ensureProvider() {
            if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
                Security.addProvider(BouncyCastleProvider())
            }
        }

        fun loadOrCreate(context: Context, customName: String? = null): DeviceIdentity {
            ensureProvider()
            val prefs = try {
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    context,
                    PREFS_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (_: Exception) {
                context.getSharedPreferences(PREFS_NAME + "_fallback", Context.MODE_PRIVATE)
            }

            val existingUuid = prefs.getString(KEY_UUID, null)?.takeIf { it.isNotBlank() }
            val existingPrivB64 = prefs.getString(KEY_PRIV_PKCS8, null)?.takeIf { it.isNotBlank() }
            val existingCertPem = prefs.getString(KEY_CERT_PEM, null)?.takeIf { it.isNotBlank() }

            val defaultName = customName?.takeIf { it.isNotBlank() }
                ?: "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}".trim()

            if (existingUuid != null && existingPrivB64 != null && existingCertPem != null) {
                runCatching {
                    val privBytes = Base64.getDecoder().decode(existingPrivB64)
                    val privateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(privBytes))
                    val cert = parseCertificatePem(existingCertPem)
                    val publicKey = cert.publicKey
                    val publicKeyPem = encodePublicKeyPem(publicKey)
                    val fp = calculateFingerprint(cert)
                    return DeviceIdentity(
                        deviceUuid = existingUuid,
                        deviceName = defaultName,
                        privateKey = privateKey,
                        publicKey = publicKey,
                        certificate = cert,
                        publicKeyPem = publicKeyPem,
                        fingerprint = fp
                    )
                }
            }

            val created = createEphemeral(defaultName)
            prefs.edit()
                .putString(KEY_UUID, created.deviceUuid)
                .putString(KEY_PRIV_PKCS8, Base64.getEncoder().encodeToString(created.privateKey.encoded))
                .putString(KEY_CERT_PEM, encodeCertificatePem(created.certificate))
                .apply()
            return created
        }

        /** Pure-JVM constructor used for testing and headless crypto validation. */
        fun createEphemeral(deviceName: String = "Mouse Link Android", fixedUuid: String? = null): DeviceIdentity {
            ensureProvider()
            val uuid = fixedUuid ?: UUID.randomUUID().toString()
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(ProtocolConstants.RSA_KEY_BITS, SecureRandom())
            val keyPair: KeyPair = kpg.generateKeyPair()

            val cert = generateSelfSignedCertificate(uuid, keyPair)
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

        private fun generateSelfSignedCertificate(uuid: String, keyPair: KeyPair): X509Certificate {
            val nowMs = System.currentTimeMillis()
            val notBefore = Date(nowMs - 86_400_000L) // -1 day
            val notAfter = Date(nowMs + 3650L * 86_400_000L) // +10 years
            val subject = X500Name("CN=FLOWLINK-$uuid, O=FLOWLINK Local Network, SERIALNUMBER=$uuid")
            val serial = BigInteger(128, SecureRandom()).abs().max(BigInteger.ONE)

            val builder = JcaX509v3CertificateBuilder(
                subject,
                serial,
                notBefore,
                notAfter,
                subject,
                keyPair.public
            )
            builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))

            val signer = JcaContentSignerBuilder("SHA256withRSA")
                .setProvider(BouncyCastleProvider.PROVIDER_NAME)
                .build(keyPair.private)
            val holder = builder.build(signer)
            return JcaX509CertificateConverter()
                .setProvider(BouncyCastleProvider.PROVIDER_NAME)
                .getCertificate(holder)
        }

        fun encodePublicKeyPem(publicKey: PublicKey): String {
            val sw = StringWriter()
            JcaPEMWriter(sw).use { writer ->
                writer.writeObject(publicKey)
            }
            return sw.toString()
        }

        fun encodeCertificatePem(cert: X509Certificate): String {
            val sw = StringWriter()
            JcaPEMWriter(sw).use { writer ->
                writer.writeObject(cert)
            }
            return sw.toString()
        }

        fun parseCertificatePem(pem: String): X509Certificate {
            val factory = CertificateFactory.getInstance("X.509")
            return factory.generateCertificate(ByteArrayInputStream(pem.toByteArray(Charsets.UTF_8))) as X509Certificate
        }

        fun parsePublicKeyPem(pem: String): PublicKey {
            ensureProvider()
            PEMParser(StringReader(pem)).use { parser ->
                val obj = parser.readObject()
                if (obj is SubjectPublicKeyInfo) {
                    return JcaPEMKeyConverter()
                        .setProvider(BouncyCastleProvider.PROVIDER_NAME)
                        .getPublicKey(obj)
                }
            }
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
