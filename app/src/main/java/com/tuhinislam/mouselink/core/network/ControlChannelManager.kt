package com.tuhinislam.mouselink.core.network

import com.tuhinislam.mouselink.core.crypto.Authenticator
import com.tuhinislam.mouselink.core.crypto.DeviceIdentity
import com.tuhinislam.mouselink.core.data.DeviceRegistry
import com.tuhinislam.mouselink.core.data.SettingsRepository
import com.tuhinislam.mouselink.core.protocol.AuthRequestMessage
import com.tuhinislam.mouselink.core.protocol.AuthResponseMessage
import com.tuhinislam.mouselink.core.protocol.AuthToken
import com.tuhinislam.mouselink.core.protocol.HelloMessage
import com.tuhinislam.mouselink.core.protocol.InputEventMessage
import com.tuhinislam.mouselink.core.protocol.PairRequestMessage
import com.tuhinislam.mouselink.core.protocol.PairResponseMessage
import com.tuhinislam.mouselink.core.protocol.ProtocolConstants
import com.tuhinislam.mouselink.core.protocol.WireJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

data class PendingPairingRequest(
    val remoteUuid: String,
    val remoteName: String,
    val remoteIp: String,
    val fingerprint: String,
    val publicKeyPem: String,
    val pin: String,
    val decision: CompletableDeferred<Boolean> = CompletableDeferred()
)

class ControlChannelManager(
    private val identity: DeviceIdentity,
    private val authenticator: Authenticator,
    private val deviceRegistry: DeviceRegistry,
    private val settingsRepo: SettingsRepository,
    private val onRemoteTextClipboard: suspend (sourceUuid: String, sourceName: String, text: String) -> Unit,
    private val onRemoteBinaryClipboard: suspend (sourceUuid: String, sourceName: String, sha256: String, width: Int, height: Int, pngBytes: ByteArray) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serverSslCtx: SSLContext = identity.createServerSslContext()

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var senderJob: Job? = null
    private var reconnectJob: Job? = null

    private val peerSockets = ConcurrentHashMap<String, PeerSocketHandle>()
    private val pendingPairings = ConcurrentHashMap<String, PendingPairingRequest>()
    private val lastHeartbeatAttempt = ConcurrentHashMap<String, Long>()

    private val _pendingPairingPrompt = MutableStateFlow<PendingPairingRequest?>(null)
    val pendingPairingPrompt: StateFlow<PendingPairingRequest?> = _pendingPairingPrompt.asStateFlow()

    private val inputQueue = Channel<Pair<String, InputEventMessage>>(capacity = 2048)

    @Volatile
    private var running = false

    private class PeerSocketHandle(
        val socket: SSLSocket,
        val out: BufferedOutputStream
    ) {
        val writeMutex = Mutex()
        fun close() {
            runCatching { out.close() }
            runCatching { socket.close() }
        }
    }

    init {
        deviceRegistry.onRouteChanged = { uuid ->
            dropPeerSocket(uuid)
        }
    }

    fun start() {
        if (running) return
        running = true
        acceptJob = scope.launch { runServerLoop() }
        senderJob = scope.launch { runInputSenderLoop() }
        reconnectJob = scope.launch { runReconnectHeartbeatLoop() }
    }

    fun stop() {
        running = false
        acceptJob?.cancel()
        senderJob?.cancel()
        reconnectJob?.cancel()
        runCatching { serverSocket?.close() }
        serverSocket = null
        peerSockets.values.forEach { it.close() }
        peerSockets.clear()
    }

    fun generatePin(): String {
        val n = 100000 + SecureRandom().nextInt(900000)
        return n.toString()
    }

    fun answerIncomingPairing(remoteUuid: String, approve: Boolean) {
        pendingPairings[remoteUuid]?.decision?.complete(approve)
        if (_pendingPairingPrompt.value?.remoteUuid == remoteUuid) {
            _pendingPairingPrompt.value = null
        }
    }

    fun enqueueInputEvent(targetUuid: String, event: InputEventMessage) {
        inputQueue.trySend(targetUuid to event)
    }

    suspend fun sendInputEventImmediate(targetUuid: String, event: InputEventMessage): Boolean {
        val line = (WireJson.encodeToString(event) + "\n").toByteArray(StandardCharsets.UTF_8)
        return sendRawLineToPeer(targetUuid, line)
    }

    suspend fun sendTextClipboard(targetUuid: String, text: String): Boolean {
        val selfName = settingsRepo.settings.value.deviceName.ifBlank { identity.deviceName }
        val payload = com.tuhinislam.mouselink.core.protocol.ClipboardTextMessage(
            data = text,
            sourceUuid = identity.deviceUuid,
            sourceName = selfName
        )
        val line = (WireJson.encodeToString(payload) + "\n").toByteArray(StandardCharsets.UTF_8)
        return sendRawLineToPeer(targetUuid, line)
    }

    suspend fun sendBinaryClipboard(
        targetUuid: String,
        pngBytes: ByteArray,
        width: Int,
        height: Int,
        sha256: String
    ): Boolean {
        val peer = deviceRegistry.getPeer(targetUuid) ?: return false
        if (!peer.entity.isTrusted || peer.entity.isBlocked) return false
        val selfName = settingsRepo.settings.value.deviceName.ifBlank { identity.deviceName }
        val header = com.tuhinislam.mouselink.core.protocol.ClipboardBinaryHeader(
            byteLength = pngBytes.size,
            width = width,
            height = height,
            sha256 = sha256,
            sourceUuid = identity.deviceUuid,
            sourceName = selfName
        )
        val headerBytes = (WireJson.encodeToString(header) + "\n").toByteArray(StandardCharsets.UTF_8)

        return runCatching {
            val sslSock = openAuthenticatedClientSocket(
                ip = peer.entity.ipAddress,
                port = peer.entity.port,
                targetUuid = targetUuid,
                expectedFingerprint = peer.entity.fingerprint,
                timeoutMs = 30_000
            ) ?: return false
            try {
                val out = BufferedOutputStream(sslSock.outputStream, 65536)
                out.write(headerBytes)
                var offset = 0
                while (offset < pngBytes.size) {
                    val len = minOf(65536, pngBytes.size - offset)
                    out.write(pngBytes, offset, len)
                    offset += len
                }
                out.flush()
                sslSock.soTimeout = 10_000
                val reply = ByteStreamReader.readLineUtf8(sslSock.inputStream) ?: ""
                reply.contains("OK")
            } finally {
                runCatching { sslSock.close() }
            }
        }.getOrDefault(false)
    }

    suspend fun probePeerHello(targetIp: String, targetPort: Int = ProtocolConstants.CONTROL_PORT, timeoutMs: Int = 800): Boolean {
        if (!NetworkUtils.isPrivateLocalIp(targetIp)) return false
        return runCatching {
            val raw = Socket()
            raw.connect(InetSocketAddress(targetIp, targetPort), timeoutMs)
            raw.soTimeout = timeoutMs
            val sslSock = identity.wrapClientSocket(raw, targetIp, targetPort, expectedFingerprint = null)
            try {
                val selfName = settingsRepo.settings.value.deviceName.ifBlank { identity.deviceName }
                val hello = HelloMessage(
                    action = "HELLO",
                    uuid = identity.deviceUuid,
                    name = selfName,
                    fingerprint = identity.fingerprint,
                    controlPort = ProtocolConstants.CONTROL_PORT,
                    filePort = ProtocolConstants.FILE_PORT,
                    os = "Android"
                )
                val out = sslSock.outputStream
                out.write((WireJson.encodeToString(hello) + "\n").toByteArray(StandardCharsets.UTF_8))
                out.flush()

                val replyLine = ByteStreamReader.readLineUtf8(sslSock.inputStream) ?: return@runCatching false
                val ack = WireJson.decodeFromString<HelloMessage>(replyLine)
                if (ack.action == "HELLO_ACK" && ack.uuid.isNotBlank() && ack.uuid != identity.deviceUuid) {
                    deviceRegistry.onDiscovered(
                        uuid = ack.uuid,
                        name = ack.name,
                        ip = targetIp,
                        controlPort = ack.controlPort,
                        filePort = ack.filePort,
                        fingerprint = ack.fingerprint,
                        osInfo = ack.os.ifBlank { "Windows" },
                        transport = if (targetIp.startsWith("169.254.")) "wired" else null
                    )
                    true
                } else {
                    false
                }
            } finally {
                runCatching { sslSock.close() }
                runCatching { raw.close() }
            }
        }.getOrDefault(false)
    }

    suspend fun requestPairing(targetIp: String, targetPort: Int = ProtocolConstants.CONTROL_PORT, pin: String): PairResponseMessage {
        if (!NetworkUtils.isPrivateLocalIp(targetIp)) {
            return PairResponseMessage(status = "REJECTED", reason = "Non-local IP blocked")
        }
        return runCatching {
            val raw = Socket()
            raw.connect(InetSocketAddress(targetIp, targetPort), 5000)
            raw.soTimeout = 45_000
            val sslSock = identity.wrapClientSocket(raw, targetIp, targetPort, expectedFingerprint = null)
            try {
                val selfName = settingsRepo.settings.value.deviceName.ifBlank { identity.deviceName }
                val req = PairRequestMessage(
                    uuid = identity.deviceUuid,
                    name = selfName,
                    fingerprint = identity.fingerprint,
                    publicKeyPem = identity.publicKeyPem,
                    controlPort = ProtocolConstants.CONTROL_PORT,
                    pin = pin
                )
                val out = sslSock.outputStream
                out.write((WireJson.encodeToString(req) + "\n").toByteArray(StandardCharsets.UTF_8))
                out.flush()

                val respLine = ByteStreamReader.readLineUtf8(sslSock.inputStream)
                    ?: return@runCatching PairResponseMessage(status = "REJECTED", reason = "Connection closed")
                val resp = WireJson.decodeFromString<PairResponseMessage>(respLine)
                if (resp.status == "ACCEPTED" && resp.uuid.isNotBlank()) {
                    deviceRegistry.onDiscovered(
                        uuid = resp.uuid,
                        name = resp.name.ifBlank { "Mouse Link PC" },
                        ip = targetIp,
                        controlPort = targetPort,
                        filePort = targetPort + 1,
                        fingerprint = resp.fingerprint,
                        publicKeyPem = resp.publicKeyPem,
                        osInfo = "Windows"
                    )
                    deviceRegistry.setTrusted(resp.uuid, true, publicKeyPem = resp.publicKeyPem)
                }
                resp
            } finally {
                runCatching { sslSock.close() }
                runCatching { raw.close() }
            }
        }.getOrElse { e ->
            PairResponseMessage(status = "REJECTED", reason = e.message ?: "Connection failed")
        }
    }

    suspend fun resetConnections(discoveryEngine: DiscoveryEngine? = null): Int {
        peerSockets.keys.toList().forEach { dropPeerSocket(it) }
        discoveryEngine?.sendBroadcastBurst()
        var reconnected = 0
        for (peer in deviceRegistry.getTrustedPeers()) {
            if (probePeerHello(peer.entity.ipAddress, peer.entity.port, timeoutMs = 1200)) {
                reconnected++
            }
        }
        return reconnected
    }

    fun openAuthenticatedClientSocket(
        ip: String,
        port: Int,
        targetUuid: String,
        expectedFingerprint: String?,
        timeoutMs: Int = 5000,
        rcvBufSize: Int? = null
    ): SSLSocket? {
        if (!NetworkUtils.isPrivateLocalIp(ip)) return null
        val raw = Socket()
        return try {
            raw.tcpNoDelay = true
            if (rcvBufSize != null) {
                runCatching { raw.receiveBufferSize = rcvBufSize }
                runCatching { raw.sendBufferSize = rcvBufSize }
            }
            raw.connect(InetSocketAddress(ip, port), timeoutMs)
            raw.soTimeout = timeoutMs

            val sslSock = identity.wrapClientSocket(raw, ip, port, expectedFingerprint)
            val authReq = AuthRequestMessage(token = authenticator.createAuthToken(targetUuid))
            val out = sslSock.outputStream
            out.write((WireJson.encodeToString(authReq) + "\n").toByteArray(StandardCharsets.UTF_8))
            out.flush()

            val respLine = ByteStreamReader.readLineUtf8(sslSock.inputStream)
                ?: throw IllegalStateException("Closed during AUTH")
            val authResp = WireJson.decodeFromString<AuthResponseMessage>(respLine)
            if (authResp.action != "AUTH_OK") {
                throw SecurityException(authResp.reason ?: "AUTH rejected")
            }
            sslSock
        } catch (_: Exception) {
            runCatching { raw.close() }
            null
        }
    }

    private suspend fun sendRawLineToPeer(targetUuid: String, lineBytes: ByteArray): Boolean {
        for (attempt in 0..1) {
            val handle = getOrCreatePeerSocket(targetUuid, timeoutMs = if (attempt == 0) 2500 else 2000)
                ?: return false
            val ok = handle.writeMutex.withLock {
                runCatching {
                    handle.out.write(lineBytes)
                    handle.out.flush()
                    true
                }.getOrDefault(false)
            }
            if (ok) return true
            dropPeerSocket(targetUuid)
        }
        return false
    }

    private suspend fun getOrCreatePeerSocket(targetUuid: String, timeoutMs: Int): PeerSocketHandle? {
        peerSockets[targetUuid]?.let { existing ->
            if (!existing.socket.isClosed && existing.socket.isConnected) return existing
            dropPeerSocket(targetUuid)
        }
        val peer = deviceRegistry.getPeer(targetUuid) ?: return null
        if (!peer.entity.isTrusted || peer.entity.isBlocked) return null

        val sslSock = openAuthenticatedClientSocket(
            ip = peer.entity.ipAddress,
            port = peer.entity.port,
            targetUuid = targetUuid,
            expectedFingerprint = peer.entity.fingerprint,
            timeoutMs = timeoutMs
        ) ?: return null

        val handle = PeerSocketHandle(sslSock, BufferedOutputStream(sslSock.outputStream, 16384))
        peerSockets[targetUuid] = handle
        return handle
    }

    fun dropPeerSocket(targetUuid: String) {
        peerSockets.remove(targetUuid)?.close()
    }

    private suspend fun runInputSenderLoop() {
        while (running && scope.isActive) {
            val first = inputQueue.receiveCatching().getOrNull() ?: break
            var targetUuid = first.first
            var event = first.second

            // Coalesce back-to-back relative mouse_move deltas for the same target
            if (event.action == "mouse_move") {
                var dx = event.dx ?: 0
                var dy = event.dy ?: 0
                val bufferedOthers = mutableListOf<Pair<String, InputEventMessage>>()
                while (true) {
                    val next = inputQueue.tryReceive().getOrNull() ?: break
                    if (next.first == targetUuid && next.second.action == "mouse_move") {
                        dx += next.second.dx ?: 0
                        dy += next.second.dy ?: 0
                    } else {
                        bufferedOthers.add(next)
                        break
                    }
                }
                if (dx != 0 || dy != 0) {
                    event = InputEventMessage(action = "mouse_move", dx = dx, dy = dy)
                    sendInputEventImmediate(targetUuid, event)
                }
                for (other in bufferedOthers) {
                    sendInputEventImmediate(other.first, other.second)
                }
            } else {
                sendInputEventImmediate(targetUuid, event)
            }
        }
    }

    private suspend fun runReconnectHeartbeatLoop() {
        while (running && scope.isActive) {
            delay(2_500L)
            if (!settingsRepo.settings.value.autoReconnect) continue
            val now = System.currentTimeMillis()
            for (peer in deviceRegistry.getTrustedPeers()) {
                val interval = if (peer.isOnline) 4_000L else 5_000L
                val prev = lastHeartbeatAttempt[peer.entity.uuid] ?: 0L
                if (now - prev >= interval) {
                    lastHeartbeatAttempt[peer.entity.uuid] = now
                    probePeerHello(peer.entity.ipAddress, peer.entity.port, timeoutMs = 1500)
                }
            }
        }
    }

    private suspend fun runServerLoop() {
        val srv = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(ProtocolConstants.CONTROL_PORT))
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
                runCatching { client.tcpNoDelay = true }
                scope.launch { handleIncomingClient(client, senderIp) }
            }
        } finally {
            runCatching { srv.close() }
        }
    }

    private suspend fun handleIncomingClient(rawSocket: Socket, senderIp: String) {
        var tlsSock: SSLSocket? = null
        var authenticatedUuid: String? = null
        try {
            tlsSock = identity.wrapServerSocket(rawSocket, serverSslCtx)
            val input = tlsSock.inputStream
            val out = tlsSock.outputStream

            while (running && !tlsSock.isClosed) {
                val line = ByteStreamReader.readLineUtf8(input) ?: break
                if (line.isBlank()) continue
                val obj = runCatching { WireJson.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
                val action = obj["action"]?.jsonPrimitive?.content
                val msgType = obj["type"]?.jsonPrimitive?.content

                if (action == "HELLO") {
                    val peerUuid = obj["uuid"]?.jsonPrimitive?.content ?: ""
                    if (peerUuid.isNotBlank() && peerUuid != identity.deviceUuid) {
                        deviceRegistry.onDiscovered(
                            uuid = peerUuid,
                            name = obj["name"]?.jsonPrimitive?.content ?: "Mouse Link PC",
                            ip = senderIp,
                            controlPort = obj["control_port"]?.jsonPrimitive?.intOrNull ?: ProtocolConstants.CONTROL_PORT,
                            filePort = obj["file_port"]?.jsonPrimitive?.intOrNull ?: ProtocolConstants.FILE_PORT,
                            fingerprint = obj["fingerprint"]?.jsonPrimitive?.content ?: "",
                            osInfo = obj["os"]?.jsonPrimitive?.content ?: "Windows"
                        )
                    }
                    val selfName = settingsRepo.settings.value.deviceName.ifBlank { identity.deviceName }
                    val reply = HelloMessage(
                        action = "HELLO_ACK",
                        uuid = identity.deviceUuid,
                        name = selfName,
                        fingerprint = identity.fingerprint,
                        controlPort = ProtocolConstants.CONTROL_PORT,
                        filePort = ProtocolConstants.FILE_PORT,
                        os = "Android"
                    )
                    out.write((WireJson.encodeToString(reply) + "\n").toByteArray(StandardCharsets.UTF_8))
                    out.flush()
                    continue
                }

                if (action == "PAIR_REQUEST") {
                    val req = runCatching { WireJson.decodeFromString<PairRequestMessage>(line) }.getOrNull()
                    val reply = if (req != null) {
                        handleIncomingPairRequest(req, senderIp)
                    } else {
                        PairResponseMessage(status = "REJECTED", reason = "Malformed request")
                    }
                    out.write((WireJson.encodeToString(reply) + "\n").toByteArray(StandardCharsets.UTF_8))
                    out.flush()
                    continue
                }

                if (msgType == "ping") {
                    val ts = obj["timestamp"]?.jsonPrimitive?.content ?: "0"
                    out.write("""{"type":"pong","timestamp":$ts}""".plus("\n").toByteArray(StandardCharsets.UTF_8))
                    out.flush()
                    continue
                }

                if (action == "AUTH") {
                    val tokenObj = obj["token"]?.jsonObject
                    val token = tokenObj?.let { runCatching { WireJson.decodeFromJsonElement(AuthToken.serializer(), it) }.getOrNull() }
                    val peer = token?.sourceUuid?.let { deviceRegistry.getPeer(it) }
                    if (token == null || peer == null || !peer.entity.isTrusted || peer.entity.isBlocked || peer.entity.publicKeyPem.isBlank()) {
                        out.write("""{"action":"AUTH_FAILED","reason":"Device not trusted"}""".plus("\n").toByteArray(StandardCharsets.UTF_8))
                        out.flush()
                        return
                    }
                    val result = Authenticator.verifyAuthToken(
                        token = token,
                        expectedTargetUuid = identity.deviceUuid,
                        trustedPubKeyPem = peer.entity.publicKeyPem
                    )
                    if (!result.isValid) {
                        out.write("""{"action":"AUTH_FAILED","reason":"Invalid signature"}""".plus("\n").toByteArray(StandardCharsets.UTF_8))
                        out.flush()
                        return
                    }
                    authenticatedUuid = token.sourceUuid
                    deviceRegistry.markSeen(token.sourceUuid, senderIp)
                    out.write("""{"action":"AUTH_OK"}""".plus("\n").toByteArray(StandardCharsets.UTF_8))
                    out.flush()
                    continue
                }

                if (authenticatedUuid == null) {
                    continue
                }

                if (msgType == "clipboard" && action == "sync_binary") {
                    val byteLen = obj["byte_length"]?.jsonPrimitive?.intOrNull ?: 0
                    if (byteLen in 1..ProtocolConstants.MAX_BINARY_CLIPBOARD_BYTES) {
                        val pngBytes = ByteStreamReader.readExact(input, byteLen)
                        val srcUuid = obj["source_uuid"]?.jsonPrimitive?.content ?: authenticatedUuid
                        val srcName = obj["source_name"]?.jsonPrimitive?.content ?: "Remote PC"
                        val sha = obj["sha256"]?.jsonPrimitive?.content ?: ""
                        val width = obj["width"]?.jsonPrimitive?.intOrNull ?: 0
                        val height = obj["height"]?.jsonPrimitive?.intOrNull ?: 0
                        onRemoteBinaryClipboard(srcUuid, srcName, sha, width, height, pngBytes)
                        out.write("""{"status":"OK"}""".plus("\n").toByteArray(StandardCharsets.UTF_8))
                        out.flush()
                    }
                    continue
                }

                if (msgType == "clipboard" && action == "sync") {
                    val text = obj["data"]?.jsonPrimitive?.content ?: ""
                    val srcUuid = obj["source_uuid"]?.jsonPrimitive?.content ?: authenticatedUuid
                    val srcName = obj["source_name"]?.jsonPrimitive?.content ?: "Remote PC"
                    if (text.isNotEmpty()) {
                        onRemoteTextClipboard(srcUuid, srcName, text)
                    }
                    continue
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { tlsSock?.close() }
            runCatching { rawSocket.close() }
        }
    }

    private suspend fun handleIncomingPairRequest(req: PairRequestMessage, senderIp: String): PairResponseMessage {
        if (req.uuid.isBlank() || req.publicKeyPem.isBlank()) {
            return PairResponseMessage(status = "REJECTED", reason = "Malformed request")
        }

        deviceRegistry.onDiscovered(
            uuid = req.uuid,
            name = req.name.ifBlank { "Mouse Link PC" },
            ip = senderIp,
            controlPort = req.controlPort,
            fingerprint = req.fingerprint,
            publicKeyPem = req.publicKeyPem,
            osInfo = "Windows"
        )

        val selfName = settingsRepo.settings.value.deviceName.ifBlank { identity.deviceName }
        val existing = deviceRegistry.getPeer(req.uuid)?.entity
        if (existing?.isBlocked == true) {
            return PairResponseMessage(status = "REJECTED", reason = "Device is blocked")
        }

        if (existing != null && existing.isTrusted && existing.publicKeyPem == req.publicKeyPem) {
            deviceRegistry.setTrusted(req.uuid, true, req.publicKeyPem)
            return PairResponseMessage(
                status = "ACCEPTED",
                uuid = identity.deviceUuid,
                name = selfName,
                fingerprint = identity.fingerprint,
                publicKeyPem = identity.publicKeyPem
            )
        }

        if (settingsRepo.settings.value.autoTrustLocalApp) {
            deviceRegistry.setTrusted(req.uuid, true, req.publicKeyPem)
            return PairResponseMessage(
                status = "ACCEPTED",
                uuid = identity.deviceUuid,
                name = selfName,
                fingerprint = identity.fingerprint,
                publicKeyPem = identity.publicKeyPem
            )
        }

        val pending = PendingPairingRequest(
            remoteUuid = req.uuid,
            remoteName = req.name.ifBlank { senderIp },
            remoteIp = senderIp,
            fingerprint = req.fingerprint,
            publicKeyPem = req.publicKeyPem,
            pin = req.pin
        )
        pendingPairings[req.uuid] = pending
        _pendingPairingPrompt.value = pending

        val approved = withTimeoutOrNull(45_000L) { pending.decision.await() } ?: false
        pendingPairings.remove(req.uuid)
        if (_pendingPairingPrompt.value?.remoteUuid == req.uuid) {
            _pendingPairingPrompt.value = null
        }

        return if (approved) {
            deviceRegistry.setTrusted(req.uuid, true, req.publicKeyPem)
            PairResponseMessage(
                status = "ACCEPTED",
                uuid = identity.deviceUuid,
                name = selfName,
                fingerprint = identity.fingerprint,
                publicKeyPem = identity.publicKeyPem
            )
        } else {
            PairResponseMessage(status = "REJECTED", reason = "User rejected pairing or timed out")
        }
    }
}
