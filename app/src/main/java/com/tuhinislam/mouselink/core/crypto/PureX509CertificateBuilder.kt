package com.tuhinislam.mouselink.core.crypto

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure RFC-5280 ASN.1 DER X.509 v3 self-signed certificate builder.
 * Eliminates BouncyCastle (~25 MB) and avoids Android's built-in "BC" provider conflicts.
 */
object PureX509CertificateBuilder {

    // 1.2.840.113549.1.1.11 (sha256WithRSAEncryption)
    private val OID_SHA256_WITH_RSA = byteArrayOf(
        0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B
    )

    // 2.5.4.3 (CN), 2.5.4.10 (O), 2.5.4.5 (SERIALNUMBER)
    private val OID_CN = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03)
    private val OID_O = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x0A)
    private val OID_SERIAL = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x05)

    // 2.5.29.19 (BasicConstraints)
    private val OID_BASIC_CONSTRAINTS = byteArrayOf(0x06, 0x03, 0x55, 0x1D, 0x13)

    fun generateSelfSigned(
        uuid: String,
        keyPair: KeyPair,
        serialNumber: BigInteger,
        notBefore: Date,
        notAfter: Date
    ): X509Certificate {
        val sigAlgId = derSeq(OID_SHA256_WITH_RSA + byteArrayOf(0x05, 0x00)) // AlgorithmIdentifier + NULL
        val subjectName = buildX500Name(
            cn = "FLOWLINK-$uuid",
            org = "FLOWLINK Local Network",
            serial = uuid
        )

        val versionExplicit = derTag(0xA0, derInteger(BigInteger.valueOf(2))) // v3 = 2
        val serialDer = derInteger(serialNumber.abs().max(BigInteger.ONE))
        val validityDer = derSeq(derTime(notBefore) + derTime(notAfter))
        val spkiDer = keyPair.public.encoded // Already SubjectPublicKeyInfo DER

        // BasicConstraints extension: CA=FALSE, critical=TRUE
        val basicConstraintsExt = derSeq(
            OID_BASIC_CONSTRAINTS +
                byteArrayOf(0x01, 0x01, 0xFF.toByte()) + // BOOLEAN TRUE (critical)
                derOctetString(derSeq(ByteArray(0)))     // OCTET STRING { SEQUENCE {} }
        )
        val extensionsExplicit = derTag(0xA3, derSeq(basicConstraintsExt))

        val tbsCertificate = derSeq(
            versionExplicit +
                serialDer +
                sigAlgId +
                subjectName +
                validityDer +
                subjectName +
                spkiDer +
                extensionsExplicit
        )

        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(keyPair.private)
        signer.update(tbsCertificate)
        val sigBytes = signer.sign()

        val sigBitString = derBitString(sigBytes)
        val certDer = derSeq(tbsCertificate + sigAlgId + sigBitString)

        val cf = CertificateFactory.getInstance("X.509")
        return cf.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
    }

    fun encodePem(label: String, derBytes: ByteArray): String {
        val b64 = Base64.getMimeEncoder(64, "\n".toByteArray(StandardCharsets.US_ASCII))
            .encodeToString(derBytes)
        return "-----BEGIN $label-----\n$b64\n-----END $label-----\n"
    }

    private fun buildX500Name(cn: String, org: String, serial: String): ByteArray {
        val rdnCn = derSet(derSeq(OID_CN + derUtf8String(cn)))
        val rdnO = derSet(derSeq(OID_O + derUtf8String(org)))
        val rdnSer = derSet(derSeq(OID_SERIAL + derPrintableString(serial)))
        return derSeq(rdnCn + rdnO + rdnSer)
    }

    private fun derTime(date: Date): ByteArray {
        val cal = java.util.Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { time = date }
        val year = cal.get(java.util.Calendar.YEAR)
        return if (year in 1950..2049) {
            val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            derTag(0x17, fmt.format(date).toByteArray(StandardCharsets.US_ASCII))
        } else {
            val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            derTag(0x18, fmt.format(date).toByteArray(StandardCharsets.US_ASCII))
        }
    }

    private fun derInteger(value: BigInteger): ByteArray = derTag(0x02, value.toByteArray())
    private fun derBitString(bytes: ByteArray): ByteArray = derTag(0x03, byteArrayOf(0x00) + bytes)
    private fun derOctetString(bytes: ByteArray): ByteArray = derTag(0x04, bytes)
    private fun derUtf8String(s: String): ByteArray = derTag(0x0C, s.toByteArray(StandardCharsets.UTF_8))
    private fun derPrintableString(s: String): ByteArray = derTag(0x13, s.toByteArray(StandardCharsets.US_ASCII))
    private fun derSeq(content: ByteArray): ByteArray = derTag(0x30, content)
    private fun derSet(content: ByteArray): ByteArray = derTag(0x31, content)

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 6)
        out.write(tag)
        writeLength(out, content.size)
        out.write(content)
        return out.toByteArray()
    }

    private fun writeLength(out: ByteArrayOutputStream, len: Int) {
        if (len < 128) {
            out.write(len)
        } else {
            val bytes = mutableListOf<Byte>()
            var rem = len
            while (rem > 0) {
                bytes.add(0, (rem and 0xFF).toByte())
                rem = rem ushr 8
            }
            out.write(0x80 or bytes.size)
            for (b in bytes) out.write(b.toInt())
        }
    }
}
