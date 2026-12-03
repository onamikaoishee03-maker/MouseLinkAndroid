package com.tuhinislam.mouselink.core.service

import android.content.Context
import com.tuhinislam.mouselink.core.crypto.Authenticator
import com.tuhinislam.mouselink.core.crypto.DeviceIdentity
import com.tuhinislam.mouselink.core.data.DeviceRegistry
import com.tuhinislam.mouselink.core.data.MouseLinkDatabase
import com.tuhinislam.mouselink.core.data.SettingsRepository
import com.tuhinislam.mouselink.core.network.ClipboardSyncEngine
import com.tuhinislam.mouselink.core.network.ControlChannelManager
import com.tuhinislam.mouselink.core.network.DiscoveryEngine
import com.tuhinislam.mouselink.core.network.FileTransferEngine
import com.tuhinislam.mouselink.core.network.ScreenStreamClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MouseLinkEngine(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: MouseLinkDatabase = MouseLinkDatabase.getInstance(appContext)
    val settingsRepo: SettingsRepository = SettingsRepository(database.settingDao())
    val identity: DeviceIdentity by lazy { DeviceIdentity.loadOrCreate(appContext) }
    val authenticator: Authenticator by lazy {
        Authenticator(identity.privateKey, identity.publicKeyPem, identity.deviceUuid)
    }
    val deviceRegistry: DeviceRegistry by lazy {
        DeviceRegistry(database.deviceDao(), settingsRepo, identity.deviceUuid)
    }

    val clipboardSync: ClipboardSyncEngine by lazy {
        ClipboardSyncEngine(
            context = appContext,
            identity = identity,
            deviceRegistry = deviceRegistry,
            settingsRepo = settingsRepo,
            clipboardHistoryDao = database.clipboardHistoryDao()
        )
    }

    val controlChannel: ControlChannelManager by lazy {
        ControlChannelManager(
            identity = identity,
            authenticator = authenticator,
            deviceRegistry = deviceRegistry,
            settingsRepo = settingsRepo,
            onRemoteTextClipboard = { srcUuid, srcName, text ->
                clipboardSync.handleRemoteText(srcUuid, srcName, text)
            },
            onRemoteBinaryClipboard = { srcUuid, srcName, sha, w, h, bytes ->
                clipboardSync.handleRemoteBinaryImage(srcUuid, srcName, sha, w, h, bytes)
            }
        ).also {
            clipboardSync.controlChannel = it
        }
    }

    val screenStreamClient: ScreenStreamClient by lazy { ScreenStreamClient(controlChannel) }

    val fileTransfer: FileTransferEngine by lazy {
        FileTransferEngine(
            context = appContext,
            identity = identity,
            authenticator = authenticator,
            deviceRegistry = deviceRegistry,
            settingsRepo = settingsRepo,
            transferHistoryDao = database.transferHistoryDao(),
            resumeMetadataDao = database.resumeMetadataDao()
        )
    }

    val discoveryEngine: DiscoveryEngine by lazy {
        DiscoveryEngine(
            context = appContext,
            identity = identity,
            deviceRegistry = deviceRegistry,
            settingsRepo = settingsRepo,
            probeHelloCallback = { ip, port -> controlChannel.probePeerHello(ip, port) }
        )
    }

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    @Volatile
    private var startRequested = false

    fun ensureStartedAsync() {
        if (startRequested) return
        synchronized(this) {
            if (startRequested) return
            startRequested = true
        }
        scope.launch {
            runCatching {
                settingsRepo.load()
                // Force identity + lazy components initialization on IO thread off UI thread
                identity
                deviceRegistry.initialize()
                clipboardSync
                _isReady.value = true
                _isRunning.value = true
                runCatching { fileTransfer.start() }
                runCatching { controlChannel.start() }
                runCatching { discoveryEngine.start() }
                runCatching { discoveryEngine.scanNearbyActive() }
            }
        }
    }

    fun stopAll() {
        startRequested = false
        _isRunning.value = false
        if (_isReady.value) {
            runCatching { screenStreamClient.stopStream() }
            runCatching { discoveryEngine.stop() }
            runCatching { controlChannel.stop() }
            runCatching { fileTransfer.stop() }
        }
    }

    fun resetConnections() {
        scope.launch {
            if (!_isReady.value) {
                ensureStartedAsync()
                return@launch
            }
            runCatching { screenStreamClient.stopStream() }
            runCatching { controlChannel.resetConnections(discoveryEngine) }
            runCatching { discoveryEngine.refreshInterfacesSnapshot() }
        }
    }
}
