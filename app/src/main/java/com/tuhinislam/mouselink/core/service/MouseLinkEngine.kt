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
import kotlinx.coroutines.runBlocking

class MouseLinkEngine(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: MouseLinkDatabase = MouseLinkDatabase.getInstance(appContext)
    val settingsRepo: SettingsRepository = SettingsRepository(database.settingDao())
    val identity: DeviceIdentity = DeviceIdentity.loadOrCreate(appContext)
    val authenticator: Authenticator = Authenticator(identity.privateKey, identity.publicKeyPem, identity.deviceUuid)
    val deviceRegistry: DeviceRegistry = DeviceRegistry(database.deviceDao(), settingsRepo, identity.deviceUuid)

    val clipboardSync: ClipboardSyncEngine = ClipboardSyncEngine(
        context = appContext,
        identity = identity,
        deviceRegistry = deviceRegistry,
        settingsRepo = settingsRepo,
        clipboardHistoryDao = database.clipboardHistoryDao()
    )

    val controlChannel: ControlChannelManager = ControlChannelManager(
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

    val screenStreamClient: ScreenStreamClient = ScreenStreamClient(controlChannel)

    val fileTransfer: FileTransferEngine = FileTransferEngine(
        context = appContext,
        identity = identity,
        authenticator = authenticator,
        deviceRegistry = deviceRegistry,
        settingsRepo = settingsRepo,
        transferHistoryDao = database.transferHistoryDao(),
        resumeMetadataDao = database.resumeMetadataDao()
    )

    val discoveryEngine: DiscoveryEngine = DiscoveryEngine(
        context = appContext,
        identity = identity,
        deviceRegistry = deviceRegistry,
        settingsRepo = settingsRepo,
        probeHelloCallback = { ip, port -> controlChannel.probePeerHello(ip, port) }
    )

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    @Volatile
    private var initialized = false

    fun ensureStarted() {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    runBlocking(Dispatchers.IO) {
                        settingsRepo.load()
                        deviceRegistry.initialize()
                    }
                    initialized = true
                }
            }
        }
        if (_isRunning.value) return
        _isRunning.value = true
        fileTransfer.start()
        controlChannel.start()
        discoveryEngine.start()
        scope.launch {
            discoveryEngine.scanNearbyActive()
        }
    }

    fun stopAll() {
        _isRunning.value = false
        screenStreamClient.stopStream()
        discoveryEngine.stop()
        controlChannel.stop()
        fileTransfer.stop()
    }

    fun resetConnections() {
        scope.launch {
            screenStreamClient.stopStream()
            controlChannel.resetConnections(discoveryEngine)
            discoveryEngine.refreshInterfacesSnapshot()
        }
    }
}
