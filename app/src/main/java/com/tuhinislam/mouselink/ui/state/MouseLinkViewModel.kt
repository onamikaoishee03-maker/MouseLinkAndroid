package com.tuhinislam.mouselink.ui.state

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tuhinislam.mouselink.MouseLinkApplication
import com.tuhinislam.mouselink.core.data.AppSettings
import com.tuhinislam.mouselink.core.data.ClipboardHistoryEntity
import com.tuhinislam.mouselink.core.data.ManagedPeer
import com.tuhinislam.mouselink.core.data.TransferHistoryEntity
import com.tuhinislam.mouselink.core.input.CastOrientationMode
import com.tuhinislam.mouselink.core.input.CastScaleMode
import com.tuhinislam.mouselink.core.input.PointerControlMode
import com.tuhinislam.mouselink.core.network.ActiveTransferItem
import com.tuhinislam.mouselink.core.network.IncomingTransferApproval
import com.tuhinislam.mouselink.core.network.LocalInterfaceInfo
import com.tuhinislam.mouselink.core.network.PendingPairingRequest
import com.tuhinislam.mouselink.core.network.ScreenStreamUiState
import com.tuhinislam.mouselink.core.protocol.InputEventMessage
import com.tuhinislam.mouselink.core.protocol.ProtocolConstants
import com.tuhinislam.mouselink.core.service.MouseLinkEngine
import com.tuhinislam.mouselink.core.service.MouseLinkForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ActiveCastSession(
    val peer: ManagedPeer,
    val videoEnabled: Boolean,
    val pointerMode: PointerControlMode,
    val orientationMode: CastOrientationMode = CastOrientationMode.AUTO,
    val scaleMode: CastScaleMode = CastScaleMode.FIT_SCREEN,
    val qualityPresetIndex: Int = 0
)

data class OutgoingPairFeedback(
    val title: String,
    val message: String,
    val isInProgress: Boolean = false
)

class MouseLinkViewModel(application: Application) : AndroidViewModel(application) {
    val engine: MouseLinkEngine = (application as MouseLinkApplication).engine

    val peers: StateFlow<List<ManagedPeer>> = engine.deviceRegistry.peers
    val settings: StateFlow<AppSettings> = engine.settingsRepo.settings
    val activeInterfaces: StateFlow<List<LocalInterfaceInfo>> = engine.discoveryEngine.activeInterfaces
    val isScanning: StateFlow<Boolean> = engine.discoveryEngine.isScanning
    val activeTransfers: StateFlow<Map<String, ActiveTransferItem>> = engine.fileTransfer.activeTransfers
    val streamState: StateFlow<ScreenStreamUiState> = engine.screenStreamClient.uiState
    val pendingPairingPrompt: StateFlow<PendingPairingRequest?> = engine.controlChannel.pendingPairingPrompt
    val pendingApprovalPrompt: StateFlow<IncomingTransferApproval?> = engine.fileTransfer.pendingApprovalPrompt
    val clipboardBanner: StateFlow<String?> = engine.clipboardSync.statusBanner

    val transferHistory: StateFlow<List<TransferHistoryEntity>> = engine.database.transferHistoryDao()
        .observeHistory()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val clipboardHistory: StateFlow<List<ClipboardHistoryEntity>> = engine.database.clipboardHistoryDao()
        .observeHistory()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private val _activeCast = MutableStateFlow<ActiveCastSession?>(null)
    val activeCast: StateFlow<ActiveCastSession?> = _activeCast.asStateFlow()

    private val _selectedTargetUuid = MutableStateFlow<String?>(null)
    val selectedTargetUuid: StateFlow<String?> = _selectedTargetUuid.asStateFlow()

    private val _pairFeedback = MutableStateFlow<OutgoingPairFeedback?>(null)
    val pairFeedback: StateFlow<OutgoingPairFeedback?> = _pairFeedback.asStateFlow()

    private val _pendingShareUris = MutableStateFlow<List<Uri>>(emptyList())
    val pendingShareUris: StateFlow<List<Uri>> = _pendingShareUris.asStateFlow()

    init {
        MouseLinkForegroundService.start(application)
    }

    fun selectTargetPeer(uuid: String) {
        _selectedTargetUuid.value = uuid
    }

    fun clearPairFeedback() {
        _pairFeedback.value = null
    }

    fun clearClipboardBanner() {
        engine.clipboardSync.clearStatusBanner()
    }

    fun scanNearby() {
        viewModelScope.launch(Dispatchers.IO) {
            engine.discoveryEngine.scanNearbyActive()
        }
    }

    fun resetConnections() {
        engine.resetConnections()
    }

    fun connectByIp(rawIp: String) {
        val ip = rawIp.trim()
        if (ip.isEmpty()) return
        val pin = engine.controlChannel.generatePin()
        _pairFeedback.value = OutgoingPairFeedback(
            title = "Pairing with $ip",
            message = "Verification PIN: [ $pin ]\n\nClick 'Approve & Trust' on the PC prompt.",
            isInProgress = true
        )
        viewModelScope.launch(Dispatchers.IO) {
            engine.controlChannel.probePeerHello(ip, ProtocolConstants.CONTROL_PORT, timeoutMs = 2000)
            val resp = engine.controlChannel.requestPairing(ip, ProtocolConstants.CONTROL_PORT, pin)
            _pairFeedback.value = if (resp.status == "ACCEPTED") {
                OutgoingPairFeedback("Connected", "Paired with ${resp.name.ifBlank { ip }}!")
            } else {
                OutgoingPairFeedback("Pairing Notice", resp.reason ?: "Pairing rejected or timed out.")
            }
        }
    }

    fun pairPeer(peer: ManagedPeer) {
        val pin = engine.controlChannel.generatePin()
        _pairFeedback.value = OutgoingPairFeedback(
            title = "Pairing with ${peer.entity.name}",
            message = "Verification PIN: [ $pin ]\n\nClick 'Approve & Trust' on ${peer.entity.name}.",
            isInProgress = true
        )
        viewModelScope.launch(Dispatchers.IO) {
            val resp = engine.controlChannel.requestPairing(peer.entity.ipAddress, peer.entity.port, pin)
            _pairFeedback.value = if (resp.status == "ACCEPTED") {
                OutgoingPairFeedback("Connected", "Paired with ${peer.entity.name}!")
            } else {
                OutgoingPairFeedback("Pairing Notice", resp.reason ?: "Pairing rejected.")
            }
        }
    }

    fun answerIncomingPairing(uuid: String, approve: Boolean) {
        engine.controlChannel.answerIncomingPairing(uuid, approve)
    }

    fun answerIncomingFileApproval(batchId: String, decision: String) {
        engine.fileTransfer.answerIncomingApproval(batchId, decision)
    }

    fun setAutoAcceptFiles(uuid: String, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            engine.deviceRegistry.setAutoAcceptFiles(uuid, enabled)
        }
    }

    fun renamePeer(uuid: String, newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            engine.deviceRegistry.renamePeer(uuid, newName)
        }
    }

    fun disconnectPeer(uuid: String) {
        viewModelScope.launch(Dispatchers.IO) {
            engine.deviceRegistry.setTrusted(uuid, false)
            engine.controlChannel.dropPeerSocket(uuid)
        }
    }

    fun removePeer(uuid: String) {
        viewModelScope.launch(Dispatchers.IO) {
            engine.controlChannel.dropPeerSocket(uuid)
            engine.deviceRegistry.removePeer(uuid)
        }
    }

    fun openCastSession(peer: ManagedPeer, withVideo: Boolean) {
        val defaultPreset = settings.value.defaultQualityPresetIndex
        val mode = if (withVideo) PointerControlMode.DIRECT_TOUCH else PointerControlMode.TRACKPAD
        _activeCast.value = ActiveCastSession(
            peer = peer,
            videoEnabled = withVideo,
            pointerMode = mode,
            orientationMode = if (withVideo) CastOrientationMode.AUTO else CastOrientationMode.PORTRAIT,
            qualityPresetIndex = defaultPreset
        )
        if (withVideo) {
            engine.screenStreamClient.startStream(peer, defaultPreset)
        } else {
            engine.screenStreamClient.stopStream()
        }
    }

    fun closeCastSession() {
        val current = _activeCast.value
        if (current != null) {
            engine.controlChannel.enqueueInputEvent(
                current.peer.entity.uuid,
                InputEventMessage(action = "release_modifiers")
            )
        }
        engine.screenStreamClient.stopStream()
        _activeCast.value = null
    }

    fun togglePointerMode() {
        val cur = _activeCast.value ?: return
        val next = if (cur.pointerMode == PointerControlMode.DIRECT_TOUCH) {
            PointerControlMode.TRACKPAD
        } else {
            PointerControlMode.DIRECT_TOUCH
        }
        _activeCast.value = cur.copy(pointerMode = next)
    }

    fun toggleCastVideo() {
        val cur = _activeCast.value ?: return
        val nextVideo = !cur.videoEnabled
        _activeCast.value = cur.copy(
            videoEnabled = nextVideo,
            pointerMode = if (!nextVideo) PointerControlMode.TRACKPAD else cur.pointerMode
        )
        if (nextVideo) {
            engine.screenStreamClient.startStream(cur.peer, cur.qualityPresetIndex)
        } else {
            engine.screenStreamClient.stopStream()
        }
    }

    fun cycleOrientationMode() {
        val cur = _activeCast.value ?: return
        _activeCast.value = cur.copy(orientationMode = cur.orientationMode.next())
    }

    fun toggleScaleMode() {
        val cur = _activeCast.value ?: return
        val next = if (cur.scaleMode == CastScaleMode.FIT_SCREEN) {
            CastScaleMode.FILL_ZOOM
        } else {
            CastScaleMode.FIT_SCREEN
        }
        _activeCast.value = cur.copy(scaleMode = next)
    }

    fun selectStreamQuality(index: Int) {
        val cur = _activeCast.value ?: return
        _activeCast.value = cur.copy(qualityPresetIndex = index)
        if (cur.videoEnabled) {
            engine.screenStreamClient.startStream(cur.peer, index)
        }
    }

    fun sendInputEvent(targetUuid: String, event: InputEventMessage) {
        engine.controlChannel.enqueueInputEvent(targetUuid, event)
    }

    fun sendFiles(uris: List<Uri>, targetUuid: String) {
        if (uris.isEmpty()) return
        engine.fileTransfer.queueFiles(uris, targetUuid)
    }

    fun sendFolder(treeUri: Uri, targetUuid: String) {
        engine.fileTransfer.queueFolderTree(treeUri, targetUuid)
    }

    fun setPendingShareUris(uris: List<Uri>) {
        _pendingShareUris.value = uris
    }

    fun clearPendingShareUris() {
        _pendingShareUris.value = emptyList()
    }

    fun pauseTransfer(transferId: String) = engine.fileTransfer.pauseTransfer(transferId)
    fun resumeTransfer(transferId: String) = engine.fileTransfer.resumeTransfer(transferId)
    fun cancelTransfer(transferId: String) = engine.fileTransfer.cancelTransfer(transferId)

    fun deleteTransferHistory(ids: List<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            engine.database.transferHistoryDao().deleteByIds(ids)
            engine.database.resumeMetadataDao().deleteByIds(ids)
        }
    }

    fun clearAllTransferHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            engine.database.transferHistoryDao().deleteAll()
        }
    }

    fun syncClipboardNow(force: Boolean = true) {
        viewModelScope.launch(Dispatchers.IO) {
            engine.clipboardSync.syncCurrentClipboardToOnlinePeers(forceSend = force)
        }
    }

    fun sendTextToClipboard(text: String) {
        viewModelScope.launch(Dispatchers.IO) {
            engine.clipboardSync.sendTextToPeers(text)
        }
    }

    fun copyHistoryItem(item: ClipboardHistoryEntity) {
        engine.clipboardSync.copyHistoryItemToLocalClipboard(item)
    }

    fun clearClipboardHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            engine.database.clipboardHistoryDao().clearAll()
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch(Dispatchers.IO) {
            val prev = settings.value
            engine.settingsRepo.update(transform)
            val next = settings.value
            if (prev.wiredLanEnabled != next.wiredLanEnabled || prev.preferWiredLan != next.preferWiredLan) {
                engine.deviceRegistry.refreshTransportPreferences()
                engine.discoveryEngine.refreshInterfacesSnapshot()
                engine.discoveryEngine.sendBroadcastBurst()
            }
        }
    }
}
