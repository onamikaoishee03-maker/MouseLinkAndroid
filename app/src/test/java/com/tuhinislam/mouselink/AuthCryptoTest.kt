package com.tuhinislam.mouselink

import com.tuhinislam.mouselink.core.crypto.Authenticator
import com.tuhinislam.mouselink.core.crypto.DeviceIdentity
import com.tuhinislam.mouselink.core.crypto.NonceReplayCache
import com.tuhinislam.mouselink.core.network.NetworkUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthCryptoTest {

    @Test
    fun `identity generates valid RSA-2048 X509 cert and SHA-256 fingerprint`() {
        val identity = DeviceIdentity.createEphemeral("TestPhone", "11111111-1111-4111-8111-111111111111")
        assertTrue(identity.publicKeyPem.contains("BEGIN PUBLIC KEY"))
        assertTrue(identity.publicKeyPem.contains("END PUBLIC KEY"))

        val fpPattern = Regex("^([0-9A-F]{2}:){31}[0-9A-F]{2}$")
        assertTrue("Fingerprint format mismatch: ${identity.fingerprint}", fpPattern.matches(identity.fingerprint))
        assertEquals(222, Authenticator.maxPssSaltLengthBytes(2048))

        // Verify self-signed X.509 certificate created by PureX509CertificateBuilder
        identity.certificate.checkValidity()
        identity.certificate.verify(identity.publicKey)
        assertEquals(-1, identity.certificate.basicConstraints)
        assertTrue(identity.certificate.subjectX500Principal.name.contains("FLOWLINK-11111111-1111-4111-8111-111111111111"))

        // Verify TLS server & client SSLContext build cleanly
        val serverCtx = identity.createServerSslContext()
        val clientCtx = identity.createClientSslContext()
        assertTrue(serverCtx.protocol.startsWith("TLS"))
        assertTrue(clientCtx.protocol.startsWith("TLS"))
    }

    @Test
    fun `RSA-PSS saltLength 222 token passes verification and rejects replay and expiry`() {
        val phone = DeviceIdentity.createEphemeral("Phone", "uuid-phone-1")
        val pcUuid = "uuid-pc-1"
        val auth = Authenticator(phone.privateKey, phone.publicKeyPem, phone.deviceUuid)
        val cache = NonceReplayCache()

        val fixedNow = 1733200000.123
        val token = auth.createAuthToken(targetUuid = pcUuid, timestampSecondsOverride = fixedNow)
        assertEquals(32, token.nonce.length)

        val ok = Authenticator.verifyAuthToken(
            token = token,
            expectedTargetUuid = pcUuid,
            trustedPubKeyPem = phone.publicKeyPem,
            nowSecondsProvider = { fixedNow + 1.0 },
            replayCache = cache
        )
        assertTrue(ok.reason, ok.isValid)

        // Replay with identical nonce must fail
        val replay = Authenticator.verifyAuthToken(
            token = token,
            expectedTargetUuid = pcUuid,
            trustedPubKeyPem = phone.publicKeyPem,
            nowSecondsProvider = { fixedNow + 2.0 },
            replayCache = cache
        )
        assertFalse(replay.isValid)
        assertTrue(replay.reason.contains("replay", ignoreCase = true))

        // Expired timestamp (> 30s skew) must fail
        val expiredToken = auth.createAuthToken(targetUuid = pcUuid, timestampSecondsOverride = fixedNow - 45.0)
        val expired = Authenticator.verifyAuthToken(
            token = expiredToken,
            expectedTargetUuid = pcUuid,
            trustedPubKeyPem = phone.publicKeyPem,
            nowSecondsProvider = { fixedNow },
            replayCache = cache
        )
        assertFalse(expired.isValid)

        // Wrong target UUID must fail
        val wrongTarget = Authenticator.verifyAuthToken(
            token = auth.createAuthToken(targetUuid = pcUuid, timestampSecondsOverride = fixedNow),
            expectedTargetUuid = "other-pc",
            trustedPubKeyPem = phone.publicKeyPem,
            nowSecondsProvider = { fixedNow },
            replayCache = cache
        )
        assertFalse(wrongTarget.isValid)
    }

    @Test
    fun `private and link-local IP filter blocks public IPs`() {
        assertTrue(NetworkUtils.isPrivateLocalIp("192.168.1.45"))
        assertTrue(NetworkUtils.isPrivateLocalIp("10.0.0.12"))
        assertTrue(NetworkUtils.isPrivateLocalIp("172.16.5.9"))
        assertTrue(NetworkUtils.isPrivateLocalIp("169.254.14.88"))
        assertTrue(NetworkUtils.isPrivateLocalIp("127.0.0.1"))

        assertFalse(NetworkUtils.isPrivateLocalIp("8.8.8.8"))
        assertFalse(NetworkUtils.isPrivateLocalIp("1.1.1.1"))
        assertFalse(NetworkUtils.isPrivateLocalIp("142.250.190.78"))
        assertFalse(NetworkUtils.isPrivateLocalIp(""))
    }
}
