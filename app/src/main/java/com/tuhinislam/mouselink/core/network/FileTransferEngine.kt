package com.tuhinislam.mouselink.core.network

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.tuhinislam.mouselink.core.crypto.Authenticator
import com.tuhinislam.mouselink.core.crypto.DeviceIdentity
import com.tuhinislam.mouselink.core.data.DeviceRegistry
import com.tuhinislam.mouselink.core.data.ResumeMetadataDao
import com.tuhinislam.mouselink.core.data.ResumeMetadataEntity
import com.tuhinislam.mouselink.core.data.SettingsRepository
import com.tuhinislam.mouselink.core.data.TransferHistoryDao
import com.tuhinislam.mouselink.core.data.TransferHistoryEntity
import com.tuhinislam.mouselink.core.protocol.FileTransferMetadata
import com.tuhinislam.mouselink.core.protocol.ProtocolConstants
import com.tuhinislam.mouselink.core.protocol.StatusReply
import com.tuhinislam.mouselink.core.protocol.WireJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

object TransferStatus {
    const val PENDING = "pending"
    const val WAITING_APPROVAL = "waiting approval"
    const val TRANSFERRING = "transferring"
    const val PAUSED = "paused"
    const val COMPLETED = "completed"
    const val FAILED = "failed"
    const val CANCELLED = "cancelled"
}

data class ActiveTransferItem(
    val transferId: String,
    val peerUuid: String,
    val peerName: String,
    val filename: String,
    val relativePath: String,
    val fileSize: Long,
    val bytesTransferred: Long,
    val direction: String,
    val status: String,
    val speedBytesPerSec: Double = 0.0,
    val etaSeconds: Double = 0.0,
    val errorMessage: String? = null,
    val localPath: String? = null,
    val contentUri: String? = null
)

data class IncomingTransferApproval(
    val batchId: String,
    val sourceUuid: String,
    val sourceName: String,
    val senderIp: String,
    val filename: String,
    val fileSize: Long,
    val batchCount: Int,
    val batchTotalBytes: Long,
    val decision: CompletableDeferred<String> = CompletableDeferred() // "once", "always", "decline"
)

/**
 * Pure stream protocol helper for 1 MB chunked SHA-256 verification and .part offset resume,
 * testable directly on JVM without Android Context.
 */
object ChunkedTransferCodec {
    fun computeSha256(input: InputStream, chunkSize: Int = ProtocolConstants.DEFAULT_CHUNK_SIZE): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(chunkSize)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            digest.update(buf, 0, n)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun skipFully(input: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val skipBuf = ByteArray(65536)
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                val n = input.read(skipBuf, 0, minOf(skipBuf.size.toLong(), remaining).toInt())
                if (n <= 0) break
                remaining -= n
            }
        }
    }

    fun writeMetadataFrame(out: OutputStream, meta: FileTransferMetadata) {
        val jsonBytes = WireJson.encodeToString(meta).toByteArray(StandardCharsets.UTF_8)
        out.write(ByteStreamReader.intToUint32BE(jsonBytes.size))
        out.write(jsonBytes)
        out.flush()
    }

    fun readMetadataFrame(input: InputStream): FileTransferMetadata {
        val lenBytes = ByteStreamReader.readExact(input, 4)
        val len = ByteStreamReader.uint32BE(lenBytes, 0).toInt()
        if (len <= 0 || len > 1024 * 1024) {
            throw IllegalStateException("Invalid metadata frame length: $len")
        }
        val jsonBytes = ByteStreamReader.readExact(input, len)
        return WireJson.decodeFromString(String(jsonBytes, StandardCharsets.UTF_8))
    }

    fun receiveFileToPartWithResume(
        input: InputStream,
        partFile: File,
        totalSize: Long,
        resumeOffset: Long,
        chunkSize: Int = ProtocolConstants.DEFAULT_CHUNK_SIZE,
        expectedSha256: String? = null,
        onChunkWritten: (Long) -> Unit = {}
    ): Boolean {
        partFile.parentFile?.mkdirs()
        val digest = MessageDigest.getInstance("SHA-256")

        if (resumeOffset > 0 && partFile.exists()) {
            FileInputStream(partFile).use { pf ->
                val buf = ByteArray(65536)
                var hashed = 0L
                while (hashed < resumeOffset) {
                    val toRead = minOf(buf.size.toLong(), resumeOffset - hashed).toInt()
                    val n = pf.read(buf, 0, toRead)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                    hashed += n
                }
            }
        }

        val buf = ByteArray(chunkSize.coerceIn(4096, ProtocolConstants.DEFAULT_CHUNK_SIZE))
        var transferred = resumeOffset
        RandomAccessFile(partFile, "rw").use { raf ->
            if (resumeOffset > 0) {
                raf.seek(resumeOffset)
            } else {
                raf.setLength(0L)
            }
            while (transferred < totalSize) {
                val remain = totalSize - transferred
                val toRead = minOf(buf.size.toLong(), remain).toInt()
                ByteStreamReader.readExactInto(input, buf, 0, toRead)
                raf.write(buf, 0, toRead)
                digest.update(buf, 0, toRead)
                transferred += toRead
                onChunkWritten(transferred)
            }
        }

        if (!expectedSha256.isNullOrBlank()) {
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            return actual.equals(expectedSha256, ignoreCase = true)
        }
        return true
    }
}

private class OutgoingTaskControl(
    val transferId: String,
    val uri: Uri,
    val targetUuid: String,
    val targetName: String,
    val targetIp: String,
    val targetPort: Int,
    val relativePath: String,
    val fileSize: Long,
    val batchId: String,
    val batchCount: Int,
    val batchTotalBytes: Long
) {
    val paused = AtomicBoolean(false)
    val cancelled = AtomicBoolean(false)
}

class FileTransferEngine(
    private val context: Context,
    private val identity: DeviceIdentity,
    private val authenticator: Authenticator,
    private val deviceRegistry: DeviceRegistry,
    private val settingsRepo: SettingsRepository,
    private val transferHistoryDao: TransferHistoryDao,
    private val resumeMetadataDao: ResumeMetadataDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serverSslCtx: SSLContext = identity.createServerSslContext()

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val workerJobs = mutableListOf<Job>()
    private val outgoingQueue = Channel<OutgoingTaskControl>(capacity = Channel.UNLIMITED)
    private val outgoingControls = ConcurrentHashMap<String, OutgoingTaskControl>()

    private val batchLock = Any()
    private val batchDecisions = ConcurrentHashMap<String, String>()
    private val pendingApprovals = ConcurrentHashMap<String, IncomingTransferApproval>()

    private val _pendingApprovalPrompt = MutableStateFlow<IncomingTransferApproval?>(null)
    val pendingApprovalPrompt: StateFlow<IncomingTransferApproval?> = _pendingApprovalPrompt.asStateFlow()

    private val _activeTransfers = MutableStateFlow<Map<String, ActiveTransferItem>>(emptyMap())
    val activeTransfers: StateFlow<Map<String, ActiveTransferItem>> = _activeTransfers.asStateFlow()

    @Volatile
    private var running = false

    fun start() {
        if (running) return
        running = true
        acceptJob = scope.launch { runServerLoop() }
        repeat(2) {
            workerJobs.add(scope.launch { runOutgoingWorker() })
        }
    }

    fun stop() {
        running = false
        acceptJob?.cancel()
        workerJobs.forEach { it.cancel() }
        workerJobs.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
        outgoingControls.values.forEach { it.cancelled.set(true) }
    }

    fun answerIncomingApproval(batchId: String, decision: String) {
        val req = synchronized(batchLock) {
            batchDecisions[batchId] = decision
            pendingApprovals[batchId]
        }
        if (decision == "always" && req != null && req.sourceUuid.isNotBlank()) {
            scope.launch { deviceRegistry.setAutoAcceptFiles(req.sourceUuid, true) }
        }
        req?.decision?.complete(decision)
        if (_pendingApprovalPrompt.value?.batchId == batchId) {
            _pendingApprovalPrompt.value = null
        }
    }

    fun pauseTransfer(transferId: String) {
        outgoingControls[transferId]?.paused?.set(true)
        updateActiveItem(transferId) { it.copy(status = TransferStatus.PAUSED) }
    }

    fun resumeTransfer(transferId: String) {
        outgoingControls[transferId]?.paused?.set(false)
        updateActiveItem(transferId) { it.copy(status = TransferStatus.TRANSFERRING) }
    }

    fun cancelTransfer(transferId: String) {
        outgoingControls[transferId]?.let {
            it.cancelled.set(true)
            it.paused.set(false)
        }
        updateActiveItem(transferId) { it.copy(status = TransferStatus.CANCELLED) }
    }

    fun queueFiles(uris: List<Uri>, targetUuid: String) {
        scope.launch {
            val peer = deviceRegistry.getPeer(targetUuid) ?: return@launch
            val items = mutableListOf<Triple<Uri, String, Long>>()
            for (uri in uris) {
                val info = queryUriNameAndSize(uri) ?: continue
                items.add(Triple(uri, NetworkUtils.sanitizeFilename(info.first), info.second))
            }
            enqueuePreparedItems(items, peer.entity.uuid, peer.entity.name, peer.entity.ipAddress, peer.entity.filePort)
        }
    }

    fun queueFolderTree(treeUri: Uri, targetUuid: String) {
        scope.launch {
            val peer = deviceRegistry.getPeer(targetUuid) ?: return@launch
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return@launch
            val rootName = NetworkUtils.sanitizeFilename(rootDoc.name ?: "Folder")
            val collected = mutableListOf<Triple<Uri, String, Long>>()
            collectDocumentTree(rootDoc, rootName, collected)
            enqueuePreparedItems(collected, peer.entity.uuid, peer.entity.name, peer.entity.ipAddress, peer.entity.filePort)
        }
    }

    private fun collectDocumentTree(
        dir: DocumentFile,
        relPrefix: String,
        out: MutableList<Triple<Uri, String, Long>>
    ) {
        for (child in dir.listFiles()) {
            val cleanName = NetworkUtils.sanitizeFilename(child.name ?: "item")
            val relPath = "$relPrefix/$cleanName"
            if (child.isDirectory) {
                collectDocumentTree(child, relPath, out)
            } else if (child.isFile) {
                val sz = child.length().coerceAtLeast(0L)
                out.add(Triple(child.uri, relPath, sz))
            }
        }
    }

    private suspend fun enqueuePreparedItems(
        items: List<Triple<Uri, String, Long>>,
        targetUuid: String,
        targetName: String,
        targetIp: String,
        targetPort: Int
    ) {
        if (items.isEmpty()) return
        val batchId = UUID.randomUUID().toString()
        val batchCount = items.size
        val batchTotalBytes = items.sumOf { it.third }

        for ((uri, relPath, size) in items) {
            val tid = UUID.randomUUID().toString()
            val filename = relPath.substringAfterLast('/')
            val ctrl = OutgoingTaskControl(
                transferId = tid,
                uri = uri,
                targetUuid = targetUuid,
                targetName = targetName,
                targetIp = targetIp,
                targetPort = targetPort,
                relativePath = relPath,
                fileSize = size,
                batchId = batchId,
                batchCount = batchCount,
                batchTotalBytes = batchTotalBytes
            )
            outgoingControls[tid] = ctrl
            val initial = ActiveTransferItem(
                transferId = tid,
                peerUuid = targetUuid,
                peerName = targetName,
                filename = filename,
                relativePath = relPath,
                fileSize = size,
                bytesTransferred = 0L,
                direction = "outgoing",
                status = TransferStatus.PENDING,
                contentUri = uri.toString()
            )
            putActiveItem(initial)
            transferHistoryDao.upsert(
                TransferHistoryEntity(
                    transferId = tid,
                    deviceUuid = targetUuid,
                    deviceName = targetName,
                    filename = filename,
                    fileSize = size,
                    bytesTransferred = 0L,
                    direction = "outgoing",
                    status = TransferStatus.PENDING,
                    contentUri = uri.toString()
                )
            )
            outgoingQueue.trySend(ctrl)
        }
    }

    private suspend fun runOutgoingWorker() {
        while (running && scope.isActive) {
            val task = outgoingQueue.receiveCatching().getOrNull() ?: break
            if (task.cancelled.get()) {
                transferHistoryDao.updateStatus(task.transferId, TransferStatus.CANCELLED, 0L)
                continue
            }
            sendSingleTask(task)
        }
    }

    private suspend fun sendSingleTask(task: OutgoingTaskControl) {
        var rawSock: Socket? = null
        var tlsSock: SSLSocket? = null
        try {
            // Compute SHA-256 over 1 MB chunks BEFORE opening TLS socket so approval timeout isn't consumed
            val sha256 = context.contentResolver.openInputStream(task.uri)?.use { stream ->
                ChunkedTransferCodec.computeSha256(stream, ProtocolConstants.DEFAULT_CHUNK_SIZE)
            } ?: throw IllegalStateException("Cannot open source file")

            if (task.cancelled.get()) {
                updateActiveItem(task.transferId) { it.copy(status = TransferStatus.CANCELLED) }
                transferHistoryDao.updateStatus(task.transferId, TransferStatus.CANCELLED, 0L)
                return
            }

            if (!NetworkUtils.isPrivateLocalIp(task.targetIp)) {
                throw SecurityException("Non-local target IP blocked")
            }

            val peer = deviceRegistry.getPeer(task.targetUuid)
            rawSock = Socket().apply {
                connect(InetSocketAddress(task.targetIp, task.targetPort), 8_000)
                soTimeout = 65_000 // Allow 60s for receiver approval prompt
            }
            tlsSock = identity.wrapClientSocket(
                rawSock,
                task.targetIp,
                task.targetPort,
                expectedFingerprint = peer?.entity?.fingerprint
            )

            val selfName = settingsRepo.settings.value.deviceName.ifBlank { identity.deviceName }
            val meta = FileTransferMetadata(
                transferId = task.transferId,
                batchId = task.batchId,
                batchCount = task.batchCount,
                batchTotalBytes = task.batchTotalBytes,
                sourceUuid = identity.deviceUuid,
                sourceName = selfName,
                relativePath = task.relativePath,
                fileSize = task.fileSize,
                sha256 = sha256,
                chunkSize = ProtocolConstants.DEFAULT_CHUNK_SIZE,
                authToken = authenticator.createAuthToken(task.targetUuid)
            )
            ChunkedTransferCodec.writeMetadataFrame(tlsSock.outputStream, meta)

            updateActiveItem(task.transferId) { it.copy(status = TransferStatus.WAITING_APPROVAL) }
            transferHistoryDao.updateStatus(task.transferId, TransferStatus.WAITING_APPROVAL, 0L)

            val replyLine = ByteStreamReader.readLineUtf8(tlsSock.inputStream)
                ?: throw IllegalStateException("Receiver disconnected")
            val reply = WireJson.decodeFromString<StatusReply>(replyLine)
            if (reply.status != "READY") {
                val msg = reply.message ?: reply.reason ?: "Receiver declined transfer"
                updateActiveItem(task.transferId) { it.copy(status = TransferStatus.FAILED, errorMessage = msg) }
                transferHistoryDao.updateStatus(task.transferId, TransferStatus.FAILED, 0L, msg)
                return
            }

            tlsSock.soTimeout = 30_000
            val resumeOffset = reply.resumeOffset.coerceAtLeast(0L)
            var transferred = resumeOffset
            updateActiveItem(task.transferId) {
                it.copy(status = TransferStatus.TRANSFERRING, bytesTransferred = transferred)
            }
            transferHistoryDao.updateStatus(task.transferId, TransferStatus.TRANSFERRING, transferred)

            val startMs = System.currentTimeMillis()
            var lastUiMs = startMs
            val buf = ByteArray(ProtocolConstants.DEFAULT_CHUNK_SIZE)
            val out = tlsSock.outputStream

            context.contentResolver.openInputStream(task.uri)?.use { inStream ->
                if (resumeOffset > 0) {
                    ChunkedTransferCodec.skipFully(inStream, resumeOffset)
                }
                while (transferred < task.fileSize) {
                    if (task.cancelled.get()) {
                        updateActiveItem(task.transferId) {
                            it.copy(status = TransferStatus.CANCELLED, bytesTransferred = transferred)
                        }
                        transferHistoryDao.updateStatus(task.transferId, TransferStatus.CANCELLED, transferred)
                        return
                    }
                    while (task.paused.get() && !task.cancelled.get()) {
                        kotlinx.coroutines.delay(150)
                    }
                    val remain = task.fileSize - transferred
                    val toRead = minOf(buf.size.toLong(), remain).toInt()
                    val n = inStream.read(buf, 0, toRead)
                    if (n <= 0) break

                    out.write(buf, 0, n)
                    transferred += n

                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastUiMs >= 200L || transferred >= task.fileSize) {
                        val elapsedSec = ((nowMs - startMs).coerceAtLeast(1L)) / 1000.0
                        val speed = (transferred - resumeOffset) / elapsedSec
                        val eta = if (speed > 1.0) (task.fileSize - transferred) / speed else 0.0
                        updateActiveItem(task.transferId) {
                            it.copy(
                                bytesTransferred = transferred,
                                speedBytesPerSec = speed,
                                etaSeconds = eta
                            )
                        }
                        transferHistoryDao.updateStatus(task.transferId, TransferStatus.TRANSFERRING, transferred)
                        lastUiMs = nowMs
                    }
                }
                out.flush()
            } ?: throw IllegalStateException("Lost access to file URI")

            val doneLine = ByteStreamReader.readLineUtf8(tlsSock.inputStream) ?: ""
            val done = runCatching { WireJson.decodeFromString<StatusReply>(doneLine) }.getOrNull()
            if (done != null && done.status != "COMPLETED") {
                val err = done.reason ?: done.message ?: "Transfer verification failed"
                updateActiveItem(task.transferId) { it.copy(status = TransferStatus.FAILED, errorMessage = err) }
                transferHistoryDao.updateStatus(task.transferId, TransferStatus.FAILED, transferred, err)
                return
            }

            updateActiveItem(task.transferId) {
                it.copy(
                    status = TransferStatus.COMPLETED,
                    bytesTransferred = transferred,
                    etaSeconds = 0.0
                )
            }
            transferHistoryDao.updateStatus(
                task.transferId,
                TransferStatus.COMPLETED,
                transferred,
                completedAt = System.currentTimeMillis()
            )
        } catch (e: Exception) {
            val err = e.message ?: "Transfer failed"
            updateActiveItem(task.transferId) { it.copy(status = TransferStatus.FAILED, errorMessage = err) }
            transferHistoryDao.updateStatus(task.transferId, TransferStatus.FAILED, 0L, err)
        } finally {
            runCatching { tlsSock?.close() }
            runCatching { rawSock?.close() }
            outgoingControls.remove(task.transferId)
        }
    }

    private suspend fun runServerLoop() {
        val srv = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(ProtocolConstants.FILE_PORT))
            }
        }.getOrNull() ?: return
        serverSocket = srv

        try {
            while (running && scope.isActive) {
                val client = runCatching { srv.accept() }.getOrNull() ?: break
                val senderIp = client.inetAddress?.hostAddress ?: ""
                if (!NetworkUtils.isPrivateLocalIp(senderIp)) {
                    runCatching { client.close() }
                    continue
                }
                scope.launch { handleIncomingTransfer(client, senderIp) }
            }
        } finally {
            runCatching { srv.close() }
        }
    }

    private suspend fun handleIncomingTransfer(rawSocket: Socket, senderIp: String) {
        var tlsSock: SSLSocket? = null
        try {
            rawSocket.soTimeout = 30_000
            tlsSock = identity.wrapServerSocket(rawSocket, serverSslCtx)
            val input = tlsSock.inputStream
            val out = tlsSock.outputStream

            val meta = ChunkedTransferCodec.readMetadataFrame(input)
            val peer = if (meta.sourceUuid.isNotBlank()) deviceRegistry.getPeer(meta.sourceUuid) else null
            val token = meta.authToken
            if (peer == null || !peer.entity.isTrusted || peer.entity.isBlocked || peer.entity.publicKeyPem.isBlank() || token == null) {
                writeStatusLine(out, StatusReply(status = "REJECTED", message = "Sender device not paired/trusted"))
                return
            }
            val authRes = Authenticator.verifyAuthToken(
                token = token,
                expectedTargetUuid = identity.deviceUuid,
                trustedPubKeyPem = peer.entity.publicKeyPem
            )
            if (!authRes.isValid) {
                writeStatusLine(out, StatusReply(status = "REJECTED", message = "Auth failed: ${authRes.reason}"))
                return
            }
            deviceRegistry.markSeen(meta.sourceUuid, senderIp)

            val (approved, denyReason) = waitForApproval(meta, senderIp, peer.entity.name, peer.entity.autoAcceptFiles)
            if (!approved) {
                writeStatusLine(out, StatusReply(status = "REJECTED", message = denyReason))
                return
            }

            val cleanParts = meta.relativePath
                .replace("\\", "/")
                .split("/")
                .filter { it.isNotBlank() && it != "." && it != ".." }
                .map { NetworkUtils.sanitizeFilename(it) }
                .ifEmpty { listOf("flowlink_file") }

            val relSubPath = cleanParts.joinToString("/")
            val filename = cleanParts.last()
            val stagingRoot = File(context.filesDir, "partial_transfers").apply { mkdirs() }
            val safeStagingTarget = File(stagingRoot, "${meta.transferId}_$filename")
            if (!NetworkUtils.isSafeSubpath(stagingRoot, safeStagingTarget)) {
                writeStatusLine(out, StatusReply(status = "ERROR", message = "Illegal path traversal attempt"))
                return
            }
            val partFile = File(stagingRoot, "${meta.transferId}.part")
            var resumeOffset = 0L
            if (partFile.exists()) {
                val existingSize = partFile.length()
                val resumeMeta = resumeMetadataDao.getById(meta.transferId)
                if (resumeMeta != null && existingSize <= meta.fileSize) {
                    resumeOffset = existingSize
                }
            }

            val needed = (meta.fileSize - resumeOffset).coerceAtLeast(0L)
            if (!hasEnoughSpace(stagingRoot, needed)) {
                writeStatusLine(out, StatusReply(status = "ERROR", message = "Insufficient storage space"))
                return
            }

            writeStatusLine(out, StatusReply(status = "READY", resumeOffset = resumeOffset))

            val senderLabel = peer.entity.name.ifBlank { meta.sourceName.ifBlank { senderIp } }
            putActiveItem(
                ActiveTransferItem(
                    transferId = meta.transferId,
                    peerUuid = meta.sourceUuid,
                    peerName = senderLabel,
                    filename = filename,
                    relativePath = relSubPath,
                    fileSize = meta.fileSize,
                    bytesTransferred = resumeOffset,
                    direction = "incoming",
                    status = TransferStatus.TRANSFERRING
                )
            )
            transferHistoryDao.upsert(
                TransferHistoryEntity(
                    transferId = meta.transferId,
                    deviceUuid = meta.sourceUuid,
                    deviceName = senderLabel,
                    filename = filename,
                    fileSize = meta.fileSize,
                    bytesTransferred = resumeOffset,
                    direction = "incoming",
                    status = TransferStatus.TRANSFERRING,
                    sha256Hash = meta.sha256
                )
            )

            val startMs = System.currentTimeMillis()
            var lastProgressMs = startMs
            val chunkSize = meta.chunkSize.coerceIn(4096, ProtocolConstants.DEFAULT_CHUNK_SIZE)
            val hashOk = ChunkedTransferCodec.receiveFileToPartWithResume(
                input = input,
                partFile = partFile,
                totalSize = meta.fileSize,
                resumeOffset = resumeOffset,
                chunkSize = chunkSize,
                expectedSha256 = meta.sha256
            ) { transferred ->
                val now = System.currentTimeMillis()
                if (now - lastProgressMs >= 200L || transferred >= meta.fileSize) {
                    lastProgressMs = now
                    val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                    val speed = (transferred - resumeOffset) / elapsedSec
                    val eta = if (speed > 1.0) (meta.fileSize - transferred) / speed else 0.0
                    updateActiveItem(meta.transferId) {
                        it.copy(bytesTransferred = transferred, speedBytesPerSec = speed, etaSeconds = eta)
                    }
                    scope.launch {
                        resumeMetadataDao.upsert(
                            ResumeMetadataEntity(
                                transferId = meta.transferId,
                                filePath = partFile.absolutePath,
                                fileSize = meta.fileSize,
                                completedBytes = transferred,
                                chunkSize = chunkSize,
                                sha256Expected = meta.sha256
                            )
                        )
                        transferHistoryDao.updateStatus(meta.transferId, TransferStatus.TRANSFERRING, transferred)
                    }
                }
            }

            if (!hashOk) {
                updateActiveItem(meta.transferId) {
                    it.copy(status = TransferStatus.FAILED, errorMessage = "SHA-256 hash mismatch")
                }
                transferHistoryDao.updateStatus(meta.transferId, TransferStatus.FAILED, meta.fileSize, "SHA-256 hash mismatch")
                writeStatusLine(out, StatusReply(status = "FAILED", reason = "Hash mismatch"))
                return
            }

            val (finalPath, exportedUri) = publishCompletedPart(partFile, cleanParts)
            resumeMetadataDao.deleteById(meta.transferId)
            val historyItem = TransferHistoryEntity(
                transferId = meta.transferId,
                deviceUuid = meta.sourceUuid,
                deviceName = senderLabel,
                filename = filename,
                fileSize = meta.fileSize,
                bytesTransferred = meta.fileSize,
                direction = "incoming",
                status = TransferStatus.COMPLETED,
                sha256Hash = meta.sha256,
                localPath = finalPath,
                contentUri = exportedUri?.toString(),
                completedAtEpoch = System.currentTimeMillis()
            )
            transferHistoryDao.upsert(historyItem)
            updateActiveItem(meta.transferId) {
                it.copy(
                    status = TransferStatus.COMPLETED,
                    bytesTransferred = meta.fileSize,
                    etaSeconds = 0.0,
                    localPath = finalPath,
                    contentUri = exportedUri?.toString()
                )
            }
            writeStatusLine(out, StatusReply(status = "COMPLETED", finalPath = finalPath))
        } catch (e: Exception) {
            runCatching {
                tlsSock?.outputStream?.let {
                    writeStatusLine(it, StatusReply(status = "ERROR", message = e.message ?: "Receive failed"))
                }
            }
        } finally {
            runCatching { tlsSock?.close() }
            runCatching { rawSocket.close() }
        }
    }

    private suspend fun waitForApproval(
        meta: FileTransferMetadata,
        senderIp: String,
        trustedName: String,
        autoAccept: Boolean
    ): Pair<Boolean, String> {
        if (autoAccept) return true to "Always accepted"
        val batchId = meta.batchId.ifBlank { meta.transferId }

        val req = synchronized(batchLock) {
            val prev = batchDecisions[batchId]
            if (prev == "once" || prev == "always") return true to "Batch approved"
            if (prev == "decline") return false to "Declined by receiver"

            pendingApprovals.getOrPut(batchId) {
                IncomingTransferApproval(
                    batchId = batchId,
                    sourceUuid = meta.sourceUuid,
                    sourceName = trustedName.ifBlank { meta.sourceName.ifBlank { senderIp } },
                    senderIp = senderIp,
                    filename = meta.relativePath.substringAfterLast('/'),
                    fileSize = meta.fileSize,
                    batchCount = meta.batchCount,
                    batchTotalBytes = if (meta.batchTotalBytes > 0) meta.batchTotalBytes else meta.fileSize
                )
            }
        }

        _pendingApprovalPrompt.value = req
        val choice = withTimeoutOrNull(60_000L) { req.decision.await() } ?: "decline"
        synchronized(batchLock) {
            pendingApprovals.remove(batchId)
            batchDecisions[batchId] = choice
        }
        if (_pendingApprovalPrompt.value?.batchId == batchId) {
            _pendingApprovalPrompt.value = null
        }

        return if (choice == "once" || choice == "always") {
            true to "Approved"
        } else {
            false to "Transfer declined or timed out"
        }
    }

    private fun publishCompletedPart(partFile: File, pathParts: List<String>): Pair<String, Uri?> {
        val dupPolicy = settingsRepo.settings.value.duplicateHandling
        val customTreeStr = settingsRepo.settings.value.downloadTreeUri
        val filename = pathParts.last()
        val subFolders = if (pathParts.size > 1) pathParts.dropLast(1) else emptyList()

        // 1. Optional custom SAF folder chosen by user in Settings
        if (customTreeStr.isNotBlank()) {
            runCatching {
                var dir = DocumentFile.fromTreeUri(context, Uri.parse(customTreeStr))
                if (dir != null && dir.canWrite()) {
                    for (seg in subFolders) {
                        dir = dir?.findFile(seg)?.takeIf { it.isDirectory } ?: dir?.createDirectory(seg)
                    }
                    val targetDir = dir
                    if (targetDir != null) {
                        val existing = targetDir.findFile(filename)
                        if (existing != null && dupPolicy == "skip") {
                            partFile.delete()
                            return "SAF/${pathParts.joinToString("/")}" to existing.uri
                        }
                        if (existing != null && dupPolicy == "overwrite") {
                            existing.delete()
                        }
                        val outName = if (existing != null && dupPolicy == "rename") {
                            "${filename.substringBeforeLast('.')} (${System.currentTimeMillis() % 10000}).${filename.substringAfterLast('.', "")}".trimEnd('.')
                        } else {
                            filename
                        }
                        val destDoc = targetDir.createFile("application/octet-stream", outName)
                        if (destDoc != null) {
                            context.contentResolver.openOutputStream(destDoc.uri)?.use { out ->
                                FileInputStream(partFile).use { it.copyTo(out, 262_144) }
                            }
                            partFile.delete()
                            return "SAF/${subFolders.joinToString("/")}/$outName" to destDoc.uri
                        }
                    }
                }
            }
        }

        // 2. Default: MediaStore Downloads/MouseLink/... (Android 10-15 Scoped Storage native)
        val relMediaDir = buildString {
            append(Environment.DIRECTORY_DOWNLOADS)
            append("/MouseLink")
            if (subFolders.isNotEmpty()) {
                append("/")
                append(subFolders.joinToString("/"))
            }
        }
        val exportedUri = runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.RELATIVE_PATH, relMediaDir)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (itemUri != null) {
                resolver.openOutputStream(itemUri)?.use { out ->
                    FileInputStream(partFile).use { it.copyTo(out, 262_144) }
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
                partFile.delete()
            }
            itemUri
        }.getOrNull()

        if (exportedUri != null) {
            return "$relMediaDir/$filename" to exportedUri
        }

        // 3. Fallback: app-external Downloads/MouseLink with FileProvider URI
        val extRoot = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "MouseLink")
        var dir = extRoot
        for (seg in subFolders) dir = File(dir, seg)
        dir.mkdirs()
        val finalFile = NetworkUtils.resolveDuplicateFile(File(dir, filename), dupPolicy)
        return if (finalFile == null) {
            partFile.delete()
            File(dir, filename).absolutePath to null
        } else {
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                FileInputStream(partFile).use { inp ->
                    FileOutputStream(finalFile).use { out -> inp.copyTo(out, 262_144) }
                }
                partFile.delete()
            }
            val uri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", finalFile)
            }.getOrNull()
            finalFile.absolutePath to uri
        }
    }

    private fun hasEnoughSpace(dir: File, neededBytes: Long): Boolean {
        return runCatching {
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes > neededBytes + 50L * 1024L * 1024L
        }.getOrDefault(true)
    }

    private fun queryUriNameAndSize(uri: Uri): Pair<String, Long>? {
        return runCatching {
            var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
            var size = 0L
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                    if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
                }
            }
            if (size <= 0L) {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0) size = afd.length
                }
            }
            name to size.coerceAtLeast(0L)
        }.getOrNull()
    }

    private fun writeStatusLine(out: OutputStream, reply: StatusReply) {
        out.write((WireJson.encodeToString(reply) + "\n").toByteArray(StandardCharsets.UTF_8))
        out.flush()
    }

    private fun putActiveItem(item: ActiveTransferItem) {
        _activeTransfers.value = _activeTransfers.value.toMutableMap().apply {
            put(item.transferId, item)
        }
    }

    private fun updateActiveItem(transferId: String, transform: (ActiveTransferItem) -> ActiveTransferItem) {
        val current = _activeTransfers.value[transferId] ?: return
        putActiveItem(transform(current))
    }
}
