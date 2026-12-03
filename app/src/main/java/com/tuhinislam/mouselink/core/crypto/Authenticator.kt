package com.tuhinislam.mouselink.core.crypto

import com.tuhinislam.mouselink.core.protocol.AuthToken
import com.tuhinislam.mouselink.core.protocol.ProtocolConstants
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

data class AuthVerifyResult(
    val isValid: Boolean,
    val reason: String
)

class NonceReplayCache {
    private val seenNonces = ConcurrentHashMap<String, Double>()
    private val lock = Any()

    fun checkAndRecord(key: String, nowSeconds: Double, maxAgeSeconds: Double): Boolean {
        synchronized(lock) {
            if (seenNonces.size > 1000) {
                val cutoff = nowSeconds - maxAgeSeconds - 5.0
                val iter = seenNonces.entries.iterator()
                while (iter.hasNext()) {
                    if (iter.next().value < cutoff) {
                        iter.remove()
                    }
                }
            }
            if (seenNonces.containsKey(key)) {
                return false
            }
            seenNonces[key] = nowSeconds
            return true
        }
    }

    fun clear() {
        seenNonces.clear()
    }
}

class Authenticator(
    private val privateKey: PrivateKey,
    private val publicKeyPem: String,
    private val selfUuid: String
) {
    private val secureRandom = SecureRandom()

    fun createAuthToken(
        targetUuid: String,
        timestampSecondsOverride: Double? = null,
        nonceOverride: String? = null
    ): AuthToken {
        val rawTs = timestampSecondsOverride ?: (System.currentTimeMillis() / 1000.0)
        val tsStr = String.format(Locale.US, "%.3f", rawTs)
        val tsDouble = tsStr.toDouble()
        val canonicalTs = String.format(Locale.US, "%.3f", tsDouble)

        val nonce = nonceOverride ?: generate32HexNonce()
        val payloadStr = "$selfUuid:$targetUuid:$canonicalTs:$nonce"
        val signatureBytes = signPssSha256(payloadStr.toByteArray(Charsets.UTF_8), privateKey)
        val sigB64 = Base64.getEncoder().encodeToString(signatureBytes)

        return AuthToken(
            sourceUuid = selfUuid,
            targetUuid = targetUuid,
            timestamp = tsDouble,
            nonce = nonce,
            signature = sigB64,
            publicKeyPem = publicKeyPem
        )
    }

    private fun generate32HexNonce(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private val defaultReplayCache = NonceReplayCache()

        init {
            DeviceIdentity.ensureProvider()
        }

        fun maxPssSaltLengthBytes(modulusBits: Int, hashDigestLenBytes: Int = 32): Int {
            val emLen = ((modulusBits - 1) + 7) / 8
            return (emLen - hashDigestLenBytes - 2).coerceAtLeast(0)
        }

        fun signPssSha256(data: ByteArray, privateKey: PrivateKey): ByteArray {
            val modBits = (privateKey as? RSAPrivateKey)?.modulus?.bitLength() ?: ProtocolConstants.RSA_KEY_BITS
            val saltLen = maxPssSaltLengthBytes(modBits)
            val sig = createPssSignatureInstance()
            sig.setParameter(PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, saltLen, 1))
            sig.initSign(privateKey)
            sig.update(data)
            return sig.sign()
        }

        fun verifyPssSha256(data: ByteArray, signatureBytes: ByteArray, publicKey: PublicKey): Boolean {
            val modBits = (publicKey as? RSAPublicKey)?.modulus?.bitLength() ?: ProtocolConstants.RSA_KEY_BITS
            val saltLen = maxPssSaltLengthBytes(modBits)
            val sig = createPssSignatureInstance()
            sig.setParameter(PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, saltLen, 1))
            sig.initVerify(publicKey)
            sig.update(data)
            return sig.verify(signatureBytes)
        }

        private fun createPssSignatureInstance(): Signature {
            return try {
                Signature.getInstance("SHA256withRSA/PSS")
            } catch (_: Exception) {
                Signature.getInstance("SHA256withRSA/PSS", BouncyCastleProvider.PROVIDER_NAME)
            }
        }

        fun verifyAuthToken(
            token: AuthToken,
            expectedTargetUuid: String,
            trustedPubKeyPem: String? = null,
            maxAgeSeconds: Double = ProtocolConstants.MAX_AUTH_AGE_SECONDS,
            nowSecondsProvider: () -> Double = { System.currentTimeMillis() / 1000.0 },
            replayCache: NonceReplayCache = defaultReplayCache
        ): AuthVerifyResult {
            val pubPem = trustedPubKeyPem?.takeIf { it.isNotBlank() } ?: token.publicKeyPem
            if (token.sourceUuid.isBlank() || token.targetUuid.isBlank() || token.signature.isBlank() || pubPem.isBlank()) {
                return AuthVerifyResult(false, "Missing required token fields")
            }
            if (token.targetUuid != expectedTargetUuid) {
                return AuthVerifyResult(
                    false,
                    "Token target ${token.targetUuid} does not match local $expectedTargetUuid"
                )
            }

            val now = nowSecondsProvider()
            if (abs(now - token.timestamp) > maxAgeSeconds) {
                return AuthVerifyResult(false, "Authentication token expired (potential replay)")
            }

            val canonicalTs = String.format(Locale.US, "%.3f", token.timestamp)
            val payloadStr = if (token.nonce.isNotBlank()) {
                if (!replayCache.checkAndRecord("${token.sourceUuid}:${token.nonce}", now, maxAgeSeconds)) {
                    return AuthVerifyResult(false, "Nonce already used (replay blocked)")
                }
                "${token.sourceUuid}:${token.targetUuid}:$canonicalTs:${token.nonce}"
            } else {
                "${token.sourceUuid}:${token.targetUuid}:$canonicalTs"
            }

            return try {
                val pubKey = DeviceIdentity.parsePublicKeyPem(pubPem)
                val sigBytes = Base64.getDecoder().decode(token.signature)
                if (verifyPssSha256(payloadStr.toByteArray(Charsets.UTF_8), sigBytes, pubKey)) {
                    AuthVerifyResult(true, "Valid")
                } else {
                    AuthVerifyResult(false, "Signature verification failed")
                }
            } catch (e: Exception) {
                AuthVerifyResult(false, "Signature verification failed: ${e.message}")
            }
        }
    }
}
