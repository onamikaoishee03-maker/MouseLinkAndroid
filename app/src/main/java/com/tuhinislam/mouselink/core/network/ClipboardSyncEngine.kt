package com.tuhinislam.mouselink.core.network

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import com.tuhinislam.mouselink.core.crypto.DeviceIdentity
import com.tuhinislam.mouselink.core.data.ClipboardHistoryDao
import com.tuhinislam.mouselink.core.data.ClipboardHistoryEntity
import com.tuhinislam.mouselink.core.data.DeviceRegistry
import com.tuhinislam.mouselink.core.data.SettingsRepository
import com.tuhinislam.mouselink.core.protocol.ClipboardBinaryHeader
import com.tuhinislam.mouselink.core.protocol.WireJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Pure framing helper for 50 MB binary clipboard sync, testable directly on JVM.
 */
object ClipboardBinaryCodec {
    fun buildFrame(
        pngBytes: ByteArray,
        width: Int,
        height: Int,
        sourceUuid: String,
        sourceName: String
    ): ByteArray {
        val sha = NetworkUtils.sha256Hex(pngBytes)
        val header = ClipboardBinaryHeader(
            byteLength = pngBytes.size,
            width = width,
            height = height,
            sha256 = sha,
            sourceUuid = sourceUuid,
            sourceName = sourceName
        )
        val hdrBytes = (WireJson.encodeToString(header) + "\n").toByteArray(StandardCharsets.UTF_8)
        return hdrBytes + pngBytes
    }

    fun readFrame(input: InputStream, maxBytes: Int): Pair<ClipboardBinaryHeader, ByteArray> {
        val line = ByteStreamReader.readLineUtf8(input)
            ?: throw IllegalStateException("Missing clipboard header")
        val hdr = WireJson.decodeFromString<ClipboardBinaryHeader>(line)
        if (hdr.byteLength <= 0 || hdr.byteLength > maxBytes) {
            throw IllegalStateException("Clipboard image byteLength ${hdr.byteLength} out of range (max $maxBytes)")
        }
        val payload = ByteStreamReader.readExact(input, hdr.byteLength)
        val actualSha = NetworkUtils.sha256Hex(payload)
        if (hdr.sha256.isNotBlank() && !hdr.sha256.equals(actualSha, ignoreCase = true)) {
            throw SecurityException("Clipboard image SHA-256 mismatch")
        }
        return hdr to payload
    }
}

class ClipboardSyncEngine(
    private val context: Context,
    private val identity: DeviceIdentity,
    private val deviceRegistry: DeviceRegistry,
    private val settingsRepo: SettingsRepository,
    private val clipboardHistoryDao: ClipboardHistoryDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cacheDir = File(context.filesDir, "clipboard_cache").apply { mkdirs() }

    @Volatile
    private var lastContentHash: String = ""

    @Volatile
    private var lastRemoteHash: String = ""

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    lateinit var controlChannel: ControlChannelManager

    // Acquire ClipboardManager strictly on Main thread to avoid Handler Looper crashes on older ROMs
    private fun getSystemClipboard(): ClipboardManager? =
        runCatching { context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager }.getOrNull()

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    suspend fun syncCurrentClipboardToOnlinePeers(forceSend: Boolean = false): Int {
        val cfg = settingsRepo.settings.value
        if (!cfg.clipboardSyncEnabled) return 0

        val clipSnapshot = withContext(Dispatchers.Main) {
            readSystemClipboardSnapshot()
        } ?: return 0

        val (text, imageUri) = clipSnapshot
        if (!text.isNullOrBlank()) {
            val hash = NetworkUtils.sha256Hex(text.toByteArray(StandardCharsets.UTF_8))
            if (!forceSend && (hash == lastRemoteHash || hash == lastContentHash)) {
                return 0
            }
            lastContentHash = hash
            val preview = if (text.length > 100) text.take(100) + "..." else text
            clipboardHistoryDao.insert(
                ClipboardHistoryEntity(
                    contentType = "text",
                    textContent = text,
                    preview = preview,
                    sourceDeviceUuid = identity.deviceUuid,
                    sourceDeviceName = "This Phone"
                )
            )
            return broadcastTextToOnlinePeers(text)
        }

        if (imageUri != null && cfg.clipboardSyncImages) {
            return sendImageUriToOnlinePeers(imageUri)
        }
        return 0
    }

    suspend fun sendTextToPeers(text: String): Int {
        if (text.isBlank()) return 0
        val hash = NetworkUtils.sha256Hex(text.toByteArray(StandardCharsets.UTF_8))
        lastContentHash = hash
        val preview = if (text.length > 100) text.take(100) + "..." else text
        clipboardHistoryDao.insert(
            ClipboardHistoryEntity(
                contentType = "text",
                textContent = text,
                preview = preview,
                sourceDeviceUuid = identity.deviceUuid,
                sourceDeviceName = "This Phone"
            )
        )
        return broadcastTextToOnlinePeers(text)
    }

    suspend fun sendImageUriToOnlinePeers(uri: Uri): Int {
        val cfg = settingsRepo.settings.value
        if (!cfg.clipboardSyncImages) return 0
        val maxBytes = cfg.maxClipboardImageMb.coerceIn(1, 50) * 1024 * 1024

        val encoded = withContext(Dispatchers.IO) {
            val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                ?: return@withContext null
            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
            val pngBytes = baos.toByteArray()
            val w = bmp.width
            val h = bmp.height
            bmp.recycle()
            if (pngBytes.size > maxBytes) return@withContext null
            Triple(pngBytes, w, h)
        } ?: return 0

        val (pngBytes, width, height) = encoded
        val sha = NetworkUtils.sha256Hex(pngBytes)
        if (sha == lastRemoteHash || sha == lastContentHash) return 0
        lastContentHash = sha

        val imgFile = saveImageToCache(pngBytes, sha)
        val sizeMb = String.format(Locale.US, "%.2f", pngBytes.size / (1024.0 * 1024.0))
        clipboardHistoryDao.insert(
            ClipboardHistoryEntity(
                contentType = "image",
                preview = "Image ${width}×${height} ($sizeMb MB)",
                sourceDeviceUuid = identity.deviceUuid,
                sourceDeviceName = "This Phone",
                imagePath = imgFile.absolutePath
            )
        )
        var sent = 0
        for (peer in deviceRegistry.getOnlineTrustedPeers()) {
            if (controlChannel.sendBinaryClipboard(peer.entity.uuid, pngBytes, width, height, sha)) {
                sent++
            }
        }
        _statusBanner.value = if (sent > 0) "Sent clipboard image to $sent PC(s)" else "No online paired PCs"
        return sent
    }

    suspend fun handleRemoteText(sourceUuid: String, sourceName: String, text: String) {
        if (!settingsRepo.settings.value.clipboardSyncEnabled || text.isEmpty()) return
        val hash = NetworkUtils.sha256Hex(text.toByteArray(StandardCharsets.UTF_8))
        lastRemoteHash = hash
        lastContentHash = hash

        withContext(Dispatchers.Main) {
            runCatching {
                getSystemClipboard()?.setPrimaryClip(ClipData.newPlainText("Mouse Link", text))
            }
        }

        val preview = if (text.length > 100) text.take(100) + "..." else text
        clipboardHistoryDao.insert(
            ClipboardHistoryEntity(
                contentType = "text",
                textContent = text,
                preview = preview,
                sourceDeviceUuid = sourceUuid,
                sourceDeviceName = sourceName
            )
        )
        _statusBanner.value = "Clipboard synced from $sourceName"
    }

    suspend fun handleRemoteBinaryImage(
        sourceUuid: String,
        sourceName: String,
        expectedSha256: String,
        width: Int,
        height: Int,
        pngBytes: ByteArray
    ) {
        val cfg = settingsRepo.settings.value
        if (!cfg.clipboardSyncEnabled || !cfg.clipboardSyncImages) return
        val maxBytes = cfg.maxClipboardImageMb.coerceIn(1, 50) * 1024 * 1024
        if (pngBytes.size > maxBytes) return

        val actualHash = NetworkUtils.sha256Hex(pngBytes)
        if (expectedSha256.isNotBlank() && !expectedSha256.equals(actualHash, ignoreCase = true)) {
            return
        }

        lastRemoteHash = actualHash
        lastContentHash = actualHash
        val cachedFile = saveImageToCache(pngBytes, actualHash)

        withContext(Dispatchers.Main) {
            runCatching {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", cachedFile)
                getSystemClipboard()?.setPrimaryClip(ClipData.newUri(context.contentResolver, "Mouse Link Image", uri))
            }
        }

        val sizeMb = String.format(Locale.US, "%.2f", pngBytes.size / (1024.0 * 1024.0))
        clipboardHistoryDao.insert(
            ClipboardHistoryEntity(
                contentType = "image",
                preview = "Image ${width}×${height} ($sizeMb MB)",
                sourceDeviceUuid = sourceUuid,
                sourceDeviceName = sourceName,
                imagePath = cachedFile.absolutePath
            )
        )
        _statusBanner.value = "Image clipboard (${sizeMb} MB) synced from $sourceName"
    }

    fun copyHistoryItemToLocalClipboard(item: ClipboardHistoryEntity) {
        scope.launch(Dispatchers.Main) {
            if (item.contentType == "text" && !item.textContent.isNullOrBlank()) {
                getSystemClipboard()?.setPrimaryClip(ClipData.newPlainText("Mouse Link", item.textContent))
                _statusBanner.value = "Copied to phone clipboard"
            } else if (item.contentType == "image" && !item.imagePath.isNullOrBlank()) {
                val file = File(item.imagePath)
                if (file.exists()) {
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    getSystemClipboard()?.setPrimaryClip(ClipData.newUri(context.contentResolver, "Mouse Link Image", uri))
                    _statusBanner.value = "Copied image to phone clipboard"
                }
            }
        }
    }

    private suspend fun broadcastTextToOnlinePeers(text: String): Int {
        var sent = 0
        for (peer in deviceRegistry.getOnlineTrustedPeers()) {
            if (controlChannel.sendTextClipboard(peer.entity.uuid, text)) {
                sent++
            }
        }
        _statusBanner.value = if (sent > 0) "Sent clipboard to $sent PC(s)" else "No online paired PCs"
        return sent
    }

    private fun readSystemClipboardSnapshot(): Pair<String?, Uri?>? {
        val clip = runCatching { getSystemClipboard()?.primaryClip }.getOrNull() ?: return null
        if (clip.itemCount <= 0) return null
        val item = clip.getItemAt(0)
        val txt = item.text?.toString()
        if (!txt.isNullOrBlank()) return txt to null
        val uri = item.uri
        if (uri != null) return null to uri
        return null
    }

    private fun saveImageToCache(pngBytes: ByteArray, sha256: String): File {
        val f = File(cacheDir, "${sha256.take(16)}.png")
        if (!f.exists()) {
            FileOutputStream(f).use { it.write(pngBytes) }
        }
        return f
    }
}
