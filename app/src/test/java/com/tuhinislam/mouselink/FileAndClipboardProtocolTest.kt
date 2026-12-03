package com.tuhinislam.mouselink

import com.tuhinislam.mouselink.core.network.ChunkedTransferCodec
import com.tuhinislam.mouselink.core.network.ClipboardBinaryCodec
import com.tuhinislam.mouselink.core.network.NetworkUtils
import com.tuhinislam.mouselink.core.protocol.FileTransferMetadata
import com.tuhinislam.mouselink.core.protocol.ProtocolConstants
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class FileAndClipboardProtocolTest {

    @Test
    fun `chunked 1MB transfer metadata, resume from part offset, and SHA-256 verification`() {
        val totalBytes = 2_300_000 // > 2 chunks of 1 MB
        val payload = ByteArray(totalBytes) { i -> ((i * 31 + 7) and 0xFF).toByte() }
        val expectedSha = ChunkedTransferCodec.computeSha256(ByteArrayInputStream(payload))

        // Metadata round-trip
        val meta = FileTransferMetadata(
            transferId = "tx-1",
            batchId = "batch-1",
            batchCount = 1,
            batchTotalBytes = totalBytes.toLong(),
            sourceUuid = "phone-1",
            sourceName = "Pixel",
            relativePath = "Vacation/photo.raw",
            fileSize = totalBytes.toLong(),
            sha256 = expectedSha
        )
        val metaBuf = ByteArrayOutputStream()
        ChunkedTransferCodec.writeMetadataFrame(metaBuf, meta)
        val decodedMeta = ChunkedTransferCodec.readMetadataFrame(ByteArrayInputStream(metaBuf.toByteArray()))
        assertEquals("Vacation/photo.raw", decodedMeta.relativePath)
        assertEquals(expectedSha, decodedMeta.sha256)

        // Simulate partial transfer of first 1,048,576 bytes followed by resume of remaining bytes
        val tempDir = Files.createTempDirectory("mouselink_test_").toFile()
        try {
            val partFile = File(tempDir, "tx-1.part")
            val splitOffset = ProtocolConstants.DEFAULT_CHUNK_SIZE
            partFile.writeBytes(payload.copyOfRange(0, splitOffset))

            val remainingStream = ByteArrayInputStream(payload.copyOfRange(splitOffset, totalBytes))
            val verified = ChunkedTransferCodec.receiveFileToPartWithResume(
                input = remainingStream,
                partFile = partFile,
                totalSize = totalBytes.toLong(),
                resumeOffset = splitOffset.toLong(),
                chunkSize = ProtocolConstants.DEFAULT_CHUNK_SIZE,
                expectedSha256 = expectedSha
            )
            assertTrue(verified)
            assertArrayEquals(payload, partFile.readBytes())

            // Corrupt hash must fail verification
            val badVerified = ChunkedTransferCodec.receiveFileToPartWithResume(
                input = ByteArrayInputStream(payload),
                partFile = File(tempDir, "tx-bad.part"),
                totalSize = totalBytes.toLong(),
                resumeOffset = 0L,
                expectedSha256 = "0".repeat(64)
            )
            assertFalse(badVerified)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `path traversal and filename sanitization protect storage root`() {
        assertEquals("secret.txt", NetworkUtils.sanitizeFilename("../../secret.txt"))
        assertEquals("_CON.txt", NetworkUtils.sanitizeFilename("CON.txt"))
        val base = File("/tmp/mouselink_dl")
        assertTrue(NetworkUtils.isSafeSubpath(base, File(base, "Vacation/IMG.jpg")))
        assertFalse(NetworkUtils.isSafeSubpath(base, File(base, "../outside.txt")))
    }

    @Test
    fun `binary clipboard image framing round-trips and enforces 50 MB limit`() {
        val fakePng = ByteArray(4096) { i -> (i % 251).toByte() }
        val wireFrame = ClipboardBinaryCodec.buildFrame(
            pngBytes = fakePng,
            width = 1920,
            height = 1080,
            sourceUuid = "phone-uuid",
            sourceName = "My Phone"
        )
        val (hdr, receivedBytes) = ClipboardBinaryCodec.readFrame(
            ByteArrayInputStream(wireFrame),
            maxBytes = ProtocolConstants.MAX_BINARY_CLIPBOARD_BYTES
        )
        assertEquals("sync_binary", hdr.action)
        assertEquals(1920, hdr.width)
        assertEquals(1080, hdr.height)
        assertArrayEquals(fakePng, receivedBytes)

        var threwOnLimit = false
        try {
            ClipboardBinaryCodec.readFrame(ByteArrayInputStream(wireFrame), maxBytes = 1024)
        } catch (_: IllegalStateException) {
            threwOnLimit = true
        }
        assertTrue(threwOnLimit)
    }
}
