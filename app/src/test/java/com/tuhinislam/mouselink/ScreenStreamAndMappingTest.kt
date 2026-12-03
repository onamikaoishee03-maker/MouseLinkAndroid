package com.tuhinislam.mouselink

import com.tuhinislam.mouselink.core.input.CastCoordinateMapper
import com.tuhinislam.mouselink.core.input.CastScaleMode
import com.tuhinislam.mouselink.core.network.ByteStreamReader
import com.tuhinislam.mouselink.core.network.ParsedStreamFrame
import com.tuhinislam.mouselink.core.network.ScreenStreamFrameParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ScreenStreamAndMappingTest {

    @Test
    fun `SCREEN_STREAM_OPEN_V2 parser handles keepalive and dirty bands`() {
        val baos = ByteArrayOutputStream()
        // 1. Keepalive packet (count == 0)
        baos.write(ByteStreamReader.intToUint32BE(1920))
        baos.write(ByteStreamReader.intToUint32BE(1080))
        baos.write(byteArrayOf(0x00, 0x00))

        // 2. Dirty frame with 2 changed bands
        val band0 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())
        val band2 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x0A, 0x0B, 0x0C, 0xFF.toByte(), 0xD9.toByte())
        baos.write(ByteStreamReader.intToUint32BE(1920))
        baos.write(ByteStreamReader.intToUint32BE(1080))
        baos.write(byteArrayOf(0x00, 0x02))

        // Band 0 at y0=0, bh=270
        baos.write(ByteStreamReader.intToUint32BE(0))
        baos.write(ByteStreamReader.intToUint32BE(270))
        baos.write(ByteStreamReader.intToUint32BE(band0.size))
        baos.write(band0)

        // Band 2 at y0=540, bh=270
        baos.write(ByteStreamReader.intToUint32BE(540))
        baos.write(ByteStreamReader.intToUint32BE(270))
        baos.write(ByteStreamReader.intToUint32BE(band2.size))
        baos.write(band2)

        val input = ByteArrayInputStream(baos.toByteArray())
        val first = ScreenStreamFrameParser.readV2Frame(input)
        assertTrue(first is ParsedStreamFrame.Keepalive)

        val second = ScreenStreamFrameParser.readV2Frame(input) as ParsedStreamFrame.DirtyBands
        assertEquals(1920, second.totalWidth)
        assertEquals(1080, second.totalHeight)
        assertEquals(2, second.bands.size)
        assertEquals(0, second.bands[0].y0)
        assertEquals(270, second.bands[0].height)
        assertArrayEquals(band0, second.bands[0].jpegBytes)
        assertEquals(540, second.bands[1].y0)
        assertArrayEquals(band2, second.bands[1].jpegBytes)
    }

    @Test
    fun `SCREEN_STREAM_OPEN V1 parser decodes full frame header`() {
        val jpg = byteArrayOf(1, 2, 3, 4, 5)
        val baos = ByteArrayOutputStream().apply {
            write(ByteStreamReader.intToUint32BE(jpg.size))
            write(ByteStreamReader.intToUint32BE(1280))
            write(ByteStreamReader.intToUint32BE(720))
            write(jpg)
        }
        val frame = ScreenStreamFrameParser.readV1Frame(ByteArrayInputStream(baos.toByteArray())) as ParsedStreamFrame.DirtyBands
        assertEquals(1280, frame.totalWidth)
        assertEquals(720, frame.totalHeight)
        assertEquals(1, frame.bands.size)
        assertArrayEquals(jpg, frame.bands[0].jpegBytes)
    }

    @Test
    fun `coordinate mapping handles portrait letterbox, landscape pillarbox, and 2x zoom`() {
        // Portrait phone 1080x2400 viewing 1920x1080 PC (Fit Screen)
        // drawW = 1080, drawH = 607.5, top = (2400 - 607.5)/2 = 896.25
        val centerPortrait = CastCoordinateMapper.mapTouchToNormalized(
            touchX = 540f, touchY = 1200f,
            viewportW = 1080f, viewportH = 2400f,
            remoteW = 1920, remoteH = 1080,
            scaleMode = CastScaleMode.FIT_SCREEN
        )
        assertEquals(0.5, centerPortrait.first, 0.002)
        assertEquals(0.5, centerPortrait.second, 0.002)

        // Top edge of letterboxed PC screen in Portrait (y = 896.25) -> normY ~ 0.0
        val topLeftPortrait = CastCoordinateMapper.mapTouchToNormalized(
            touchX = 0f, touchY = 896.25f,
            viewportW = 1080f, viewportH = 2400f,
            remoteW = 1920, remoteH = 1080,
            scaleMode = CastScaleMode.FIT_SCREEN
        )
        assertEquals(0.0, topLeftPortrait.first, 0.002)
        assertEquals(0.0, topLeftPortrait.second, 0.002)

        // Landscape phone 2400x1080 viewing 1920x1080 PC (Fit Screen -> drawH=1080, drawW=1920, left=240)
        val leftEdgeLandscape = CastCoordinateMapper.mapTouchToNormalized(
            touchX = 240f, touchY = 540f,
            viewportW = 2400f, viewportH = 1080f,
            remoteW = 1920, remoteH = 1080,
            scaleMode = CastScaleMode.FIT_SCREEN
        )
        assertEquals(0.0, leftEdgeLandscape.first, 0.002)
        assertEquals(0.5, leftEdgeLandscape.second, 0.002)

        // 2x Zoom centered at (0.5, 0.5), touching quarter width right from center maps to 0.625 instead of 0.75
        val zoomed = CastCoordinateMapper.mapTouchToNormalized(
            touchX = 2400f * 0.5f + 1920f * 0.25f, touchY = 540f,
            viewportW = 2400f, viewportH = 1080f,
            remoteW = 1920, remoteH = 1080,
            scaleMode = CastScaleMode.FIT_SCREEN,
            zoom = 2.0f, panX = 0f, panY = 0f
        )
        assertEquals(0.625, zoomed.first, 0.005)
    }
}
