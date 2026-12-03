package com.tuhinislam.mouselink.core.network

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import com.tuhinislam.mouselink.core.data.ManagedPeer
import com.tuhinislam.mouselink.core.protocol.ScreenStreamOpenV1Request
import com.tuhinislam.mouselink.core.protocol.ScreenStreamOpenV2Request
import com.tuhinislam.mouselink.core.protocol.WireJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.io.BufferedInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import javax.net.ssl.SSLSocket

data class StreamQualityPreset(
    val id: String,
    val label: String,
    val quality: Int,
    val fps: Int,
    val maxWidth: Int
)

object StreamQualityPresets {
    val ALL = listOf(
        StreamQualityPreset("fast", "Real-Time Fast • 60fps", quality = 74, fps = 60, maxWidth = 1920),
        StreamQualityPreset("crisp", "Crisp Full HD • 45fps", quality = 84, fps = 45, maxWidth = 1920),
        StreamQualityPreset("native", "Native Full Res • 30fps", quality = 90, fps = 30, maxWidth = 3840),
        StreamQualityPreset("saver", "Battery / Wi-Fi Saver • 24fps", quality = 62, fps = 24, maxWidth = 1280)
    )
}

data class EncodedBand(
    val y0: Int,
    val height: Int,
    val jpegBytes: ByteArray
)

sealed class ParsedStreamFrame {
    data object Keepalive : ParsedStreamFrame()
    data class DirtyBands(
        val totalWidth: Int,
        val totalHeight: Int,
        val bands: List<EncodedBand>
    ) : ParsedStreamFrame()
}

/**
 * Pure binary frame parser for SCREEN_STREAM_OPEN_V2 & V1 fallback,
 * testable directly on JVM without Android Bitmap dependencies.
 */
object ScreenStreamFrameParser {
    private const val MAX_JPEG_BYTES = 20 * 1024 * 1024

    fun readV2Frame(input: InputStream): ParsedStreamFrame {
        val hdr = ByteStreamReader.readExact(input, 10)
        val totalW = ByteStreamReader.uint32BE(hdr, 0).toInt().coerceAtLeast(1)
        val totalH = ByteStreamReader.uint32BE(hdr, 4).toInt().coerceAtLeast(1)
        val count = ByteStreamReader.uint16BE(hdr, 8)
        if (count == 0) return ParsedStreamFrame.Keepalive

        val bands = ArrayList<EncodedBand>(count)
        for (i in 0 until count) {
            val bhdr = ByteStreamReader.readExact(input, 12)
            val y0 = ByteStreamReader.uint32BE(bhdr, 0).toInt().coerceAtLeast(0)
            val bh = ByteStreamReader.uint32BE(bhdr, 4).toInt().coerceAtLeast(1)
            val jpgLen = ByteStreamReader.uint32BE(bhdr, 8).toInt()
            if (jpgLen <= 0 || jpgLen > MAX_JPEG_BYTES) {
                if (jpgLen > MAX_JPEG_BYTES) {
                    throw IllegalStateException("Corrupt band JPEG length: $jpgLen")
                }
                continue
            }
            val jpgBytes = ByteStreamReader.readExact(input, jpgLen)
            bands.add(EncodedBand(y0 = y0, height = bh, jpegBytes = jpgBytes))
        }
        return ParsedStreamFrame.DirtyBands(totalW, totalH, bands)
    }

    fun readV1Frame(input: InputStream): ParsedStreamFrame {
        val hdr = ByteStreamReader.readExact(input, 12)
        val frameLen = ByteStreamReader.uint32BE(hdr, 0).toInt()
        val w = ByteStreamReader.uint32BE(hdr, 4).toInt().coerceAtLeast(1)
        val h = ByteStreamReader.uint32BE(hdr, 8).toInt().coerceAtLeast(1)
        if (frameLen <= 0 || frameLen > MAX_JPEG_BYTES) {
            throw IllegalStateException("Invalid V1 frame length: $frameLen")
        }
        val jpgBytes = ByteStreamReader.readExact(input, frameLen)
        return ParsedStreamFrame.DirtyBands(
            totalWidth = w,
            totalHeight = h,
            bands = listOf(EncodedBand(y0 = 0, height = h, jpegBytes = jpgBytes))
        )
    }
}

data class ScreenStreamUiState(
    val isConnecting: Boolean = false,
    val isStreaming: Boolean = false,
    val remoteWidth: Int = 1920,
    val remoteHeight: Int = 1080,
    val currentFps: Int = 0,
    val frameTick: Long = 0L,
    val statusMessage: String = "Idle",
    val presetIndex: Int = 0
)

class ScreenStreamClient(
    private val controlChannel: ControlChannelManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var streamJob: Job? = null
    private var activeSocket: SSLSocket? = null

    private val bitmapLock = Any()
    private var framebuffer: Bitmap? = null
    private var canvas: Canvas? = null

    private val _uiState = MutableStateFlow(ScreenStreamUiState())
    val uiState: StateFlow<ScreenStreamUiState> = _uiState.asStateFlow()

    @Volatile
    private var activeTargetUuid: String? = null

    fun startStream(peer: ManagedPeer, presetIndex: Int, useV2: Boolean = true) {
        stopStream()
        val preset = StreamQualityPresets.ALL.getOrElse(presetIndex) { StreamQualityPresets.ALL.first() }
        activeTargetUuid = peer.entity.uuid
        _uiState.value = ScreenStreamUiState(
            isConnecting = true,
            isStreaming = false,
            statusMessage = "Connecting encrypted ${preset.fps}fps stream...",
            presetIndex = presetIndex
        )

        streamJob = scope.launch {
            var sslSock: SSLSocket? = null
            var reason = "Stream closed"
            try {
                sslSock = controlChannel.openAuthenticatedClientSocket(
                    ip = peer.entity.ipAddress,
                    port = peer.entity.port,
                    targetUuid = peer.entity.uuid,
                    expectedFingerprint = peer.entity.fingerprint,
                    timeoutMs = 10_000,
                    rcvBufSize = 262_144
                ) ?: throw IllegalStateException("Could not authenticate TLS stream")

                activeSocket = sslSock
                sslSock.soTimeout = 10_000

                val openJson = if (useV2) {
                    WireJson.encodeToString(
                        ScreenStreamOpenV2Request(
                            quality = preset.quality,
                            fps = preset.fps,
                            maxWidth = preset.maxWidth,
                            bands = 4
                        )
                    )
                } else {
                    WireJson.encodeToString(
                        ScreenStreamOpenV1Request(
                            quality = preset.quality,
                            fps = preset.fps,
                            maxWidth = preset.maxWidth
                        )
                    )
                }
                val out = sslSock.outputStream
                out.write((openJson + "\n").toByteArray(StandardCharsets.UTF_8))
                out.flush()

                val input = BufferedInputStream(sslSock.inputStream, 262_144)
                var framesInWindow = 0
                var fpsWindowStart = System.currentTimeMillis()
                var lastFps = 0
                var tick = 0L

                while (isActive && activeTargetUuid == peer.entity.uuid) {
                    val parsed = if (useV2) {
                        ScreenStreamFrameParser.readV2Frame(input)
                    } else {
                        ScreenStreamFrameParser.readV1Frame(input)
                    }
                    when (parsed) {
                        is ParsedStreamFrame.Keepalive -> continue
                        is ParsedStreamFrame.DirtyBands -> {
                            val decoded = ArrayList<Pair<Int, Bitmap>>(parsed.bands.size)
                            for (band in parsed.bands) {
                                val bmp = BitmapFactory.decodeByteArray(band.jpegBytes, 0, band.jpegBytes.size)
                                if (bmp != null) {
                                    decoded.add(band.y0 to bmp)
                                }
                            }
                            if (decoded.isNotEmpty()) {
                                compositeBands(parsed.totalWidth, parsed.totalHeight, decoded)
                                decoded.forEach { it.second.recycle() }

                                tick++
                                framesInWindow++
                                val now = System.currentTimeMillis()
                                val elapsed = now - fpsWindowStart
                                if (elapsed >= 700L) {
                                    lastFps = ((framesInWindow * 1000.0) / elapsed).toInt()
                                    framesInWindow = 0
                                    fpsWindowStart = now
                                }
                                _uiState.value = _uiState.value.copy(
                                    isConnecting = false,
                                    isStreaming = true,
                                    remoteWidth = parsed.totalWidth,
                                    remoteHeight = parsed.totalHeight,
                                    currentFps = lastFps,
                                    frameTick = tick,
                                    statusMessage = "${parsed.totalWidth}×${parsed.totalHeight} • ${lastFps}fps • TLS 1.3"
                                )
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                reason = e.message ?: "Stream disconnected"
            } finally {
                runCatching { sslSock?.close() }
                if (activeSocket === sslSock) activeSocket = null
                _uiState.value = _uiState.value.copy(
                    isConnecting = false,
                    isStreaming = false,
                    statusMessage = reason
                )
            }
        }
    }

    private fun compositeBands(totalW: Int, totalH: Int, bands: List<Pair<Int, Bitmap>>) {
        synchronized(bitmapLock) {
            val cur = framebuffer
            if (cur == null || cur.isRecycled || cur.width != totalW || cur.height != totalH) {
                cur?.recycle()
                val next = Bitmap.createBitmap(totalW, totalH, Bitmap.Config.ARGB_8888)
                next.eraseColor(Color.parseColor("#0B0D12"))
                framebuffer = next
                canvas = Canvas(next)
            }
            val c = canvas ?: return
            for ((y0, bmp) in bands) {
                c.drawBitmap(bmp, 0f, y0.toFloat(), null)
            }
        }
    }

    fun drawCurrentFrame(block: (Bitmap) -> Unit): Boolean {
        synchronized(bitmapLock) {
            val bmp = framebuffer ?: return false
            if (bmp.isRecycled) return false
            block(bmp)
            return true
        }
    }

    fun stopStream() {
        val prevTarget = activeTargetUuid
        activeTargetUuid = null
        streamJob?.cancel()
        streamJob = null
        runCatching { activeSocket?.close() }
        activeSocket = null
        if (prevTarget != null) {
            controlChannel.enqueueInputEvent(
                prevTarget,
                com.tuhinislam.mouselink.core.protocol.InputEventMessage(action = "release_modifiers")
            )
        }
        _uiState.value = ScreenStreamUiState()
    }
}
