package com.tuhinislam.mouselink.core.network

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.charset.StandardCharsets

/**
 * Exact byte-oriented stream reader for mixed newline-JSON + raw binary frames
 * (SCREEN_STREAM_OPEN_V2, sync_binary clipboard PNGs, and chunked file streams).
 * Never over-reads past '\n' into a character buffer.
 */
object ByteStreamReader {

    fun readLineUtf8(input: InputStream, maxLineBytes: Int = 1024 * 1024): String? {
        val out = ByteArrayOutputStream(256)
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else out.toString(StandardCharsets.UTF_8.name()).trim()
            }
            if (b == '\n'.code) {
                return out.toString(StandardCharsets.UTF_8.name()).trim()
            }
            if (b != '\r'.code) {
                out.write(b)
                if (out.size() > maxLineBytes) {
                    throw IllegalStateException("Line exceeded maximum length ($maxLineBytes bytes)")
                }
            }
        }
    }

    fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        readExactInto(input, buf, 0, count)
        return buf
    }

    fun readExactInto(input: InputStream, dst: ByteArray, offset: Int, count: Int) {
        var readTotal = 0
        while (readTotal < count) {
            val n = input.read(dst, offset + readTotal, count - readTotal)
            if (n <= 0) {
                throw EOFException("Stream ended after $readTotal / $count bytes")
            }
            readTotal += n
        }
    }

    fun uint32BE(bytes: ByteArray, offset: Int = 0): Long {
        return ((bytes[offset].toLong() and 0xFFL) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 8) or
            (bytes[offset + 3].toLong() and 0xFFL)
    }

    fun uint16BE(bytes: ByteArray, offset: Int = 0): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 8) or
            (bytes[offset + 1].toInt() and 0xFF)
    }

    fun intToUint32BE(value: Int): ByteArray {
        return byteArrayOf(
            ((value ushr 24) and 0xFF).toByte(),
            ((value ushr 16) and 0xFF).toByte(),
            ((value ushr 8) and 0xFF).toByte(),
            (value and 0xFF).toByte()
        )
    }
}
