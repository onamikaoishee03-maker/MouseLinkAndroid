package com.tuhinislam.mouselink

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.tuhinislam.mouselink.core.service.SendClipboardTileService
import com.tuhinislam.mouselink.ui.screens.CastAndTrackpadScreen
import com.tuhinislam.mouselink.ui.screens.ClipboardScreen
import com.tuhinislam.mouselink.ui.screens.DashboardScreen
import com.tuhinislam.mouselink.ui.screens.DevicesScreen
import com.tuhinislam.mouselink.ui.screens.FilesScreen
import com.tuhinislam.mouselink.ui.screens.SettingsScreen
import com.tuhinislam.mouselink.ui.screens.formatBytes
import com.tuhinislam.mouselink.ui.state.MouseLinkViewModel
import com.tuhinislam.mouselink.ui.theme.LocalMouseLinkPalette
import com.tuhinislam.mouselink.ui.theme.MouseLinkTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MouseLinkViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            val settings by viewModel.settings.collectAsState()
            MouseLinkTheme(themeMode = settings.themeMode) {
                MouseLinkRoot(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            SendClipboardTileService.ACTION_PUSH_CLIPBOARD_FROM_TILE -> {
                window.decorView.postDelayed({
                    viewModel.syncClipboardNow(force = true)
                }, 250)
            }
            Intent.ACTION_PROCESS_TEXT -> {
                val selected = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                if (!selected.isNullOrBlank()) {
                    viewModel.sendTextToClipboard(selected)
                }
            }
            Intent.ACTION_SEND -> {
                val streamUri = getParcelableUriExtra(intent, Intent.EXTRA_STREAM)
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (streamUri != null) {
                    viewModel.setPendingShareUris(listOf(streamUri))
                } else if (!sharedText.isNullOrBlank()) {
                    viewModel.sendTextToClipboard(sharedText)
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = getParcelableUriListExtra(intent, Intent.EXTRA_STREAM)
                if (uris.isNotEmpty()) {
                    viewModel.setPendingShareUris(uris)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUriExtra(intent: Intent, key: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Uri::class.java)
        } else {
            intent.getParcelableExtra(key)
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUriListExtra(intent: Intent, key: String): List<Uri> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(key, Uri::class.java) ?: emptyList()
        } else {
            intent.getParcelableArrayListExtra<Uri>(key) ?: emptyList()
        }
    }
}

@Composable
private fun MouseLinkRoot(viewModel: MouseLinkViewModel) {
    val context = LocalContext.current
    val pal = LocalMouseLinkPalette.current

    val peers by viewModel.peers.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val activeInterfaces by viewModel.activeInterfaces.collectAsState()
    val isScanning by viewModel.isScanning.collectAsState()
    val activeTransfers by viewModel.activeTransfers.collectAsState()
    val transferHistory by viewModel.transferHistory.collectAsState()
    val clipboardHistory by viewModel.clipboardHistory.collectAsState()
    val activeCast by viewModel.activeCast.collectAsState()
    val streamState by viewModel.streamState.collectAsState()
    val selectedTargetUuid by viewModel.selectedTargetUuid.collectAsState()
    val pendingPairing by viewModel.pendingPairingPrompt.collectAsState()
    val pendingFileApproval by viewModel.pendingApprovalPrompt.collectAsState()
    val pairFeedback by viewModel.pairFeedback.collectAsState()
    val clipboardBanner by viewModel.clipboardBanner.collectAsState()
    val pendingShareUris by viewModel.pendingShareUris.collectAsState()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // Android 10+ allows clipboard reads while app has window focus
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.syncClipboardNow(force = false)
    }

    LaunchedEffect(clipboardBanner) {
        val msg = clipboardBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearClipboardBanner()
        }
    }

    val castSession = activeCast
    if (castSession != null) {
        BackHandler {
            viewModel.closeCastSession()
        }
        CastAndTrackpadScreen(
            session = castSession,
            streamState = streamState,
            screenStreamClient = viewModel.engine.screenStreamClient,
            settings = settings,
            onSendInput = viewModel::sendInputEvent,
            onTogglePointerMode = viewModel::togglePointerMode,
            onToggleVideo = viewModel::toggleCastVideo,
            onCycleOrientation = viewModel::cycleOrientationMode,
            onToggleScaleMode = viewModel::toggleScaleMode,
            onSelectQuality = viewModel::selectStreamQuality,
            onUpdateSensitivity = { sens ->
                viewModel.updateSettings { it.copy(trackpadSensitivity = sens) }
            },
            onClose = viewModel::closeCastSession
        )
    } else {
        Scaffold(
            containerColor = pal.bg,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                NavigationBar(containerColor = pal.surface) {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Icon(Icons.Rounded.Dashboard, contentDescription = "Dashboard") },
                        label = { Text("Home", fontSize = 11.sp) }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Icon(Icons.Rounded.Devices, contentDescription = "Devices") },
                        label = { Text("Devices", fontSize = 11.sp) }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = { Icon(Icons.Rounded.Folder, contentDescription = "Files") },
                        label = { Text("Files", fontSize = 11.sp) }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        icon = { Icon(Icons.Rounded.ContentPaste, contentDescription = "Clipboard") },
                        label = { Text("Clipboard", fontSize = 11.sp) }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 4,
                        onClick = { selectedTab = 4 },
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = "Settings") },
                        label = { Text("Settings", fontSize = 11.sp) }
                    )
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (selectedTab) {
                    0 -> DashboardScreen(
                        deviceName = settings.deviceName.ifBlank { viewModel.engine.identity.deviceName },
                        deviceUuid = viewModel.engine.identity.deviceUuid,
                        fingerprint = viewModel.engine.identity.fingerprint,
                        peers = peers,
                        activeInterfaces = activeInterfaces,
                        activeTransfers = activeTransfers,
                        onCastScreen = { peer -> viewModel.openCastSession(peer, withVideo = true) },
                        onOpenTrackpad = { peer -> viewModel.openCastSession(peer, withVideo = false) },
                        onSendFilesTo = { peer ->
                            viewModel.selectTargetPeer(peer.entity.uuid)
                            selectedTab = 2
                        },
                        onPushClipboard = { viewModel.syncClipboardNow(force = true) },
                        onResetConnections = viewModel::resetConnections,
                        onScanNearby = viewModel::scanNearby,
                        onGoToDevices = { selectedTab = 1 }
                    )
                    1 -> DevicesScreen(
                        peers = peers,
                        isScanning = isScanning,
                        onScanNearby = viewModel::scanNearby,
                        onConnectByIp = viewModel::connectByIp,
                        onPairPeer = viewModel::pairPeer,
                        onCastScreen = { peer -> viewModel.openCastSession(peer, withVideo = true) },
                        onOpenTrackpad = { peer -> viewModel.openCastSession(peer, withVideo = false) },
                        onSendFilesTo = { peer ->
                            viewModel.selectTargetPeer(peer.entity.uuid)
                            selectedTab = 2
                        },
                        onSetAutoAcceptFiles = viewModel::setAutoAcceptFiles,
                        onRenamePeer = viewModel::renamePeer,
                        onDisconnectPeer = viewModel::disconnectPeer,
                        onRemovePeer = viewModel::removePeer
                    )
                    2 -> FilesScreen(
                        peers = peers,
                        selectedTargetUuid = selectedTargetUuid,
                        activeTransfers = activeTransfers,
                        history = transferHistory,
                        onSelectTargetPeer = viewModel::selectTargetPeer,
                        onSendFiles = viewModel::sendFiles,
                        onSendFolder = viewModel::sendFolder,
                        onPauseTransfer = viewModel::pauseTransfer,
                        onResumeTransfer = viewModel::resumeTransfer,
                        onCancelTransfer = viewModel::cancelTransfer,
                        onDeleteHistoryIds = viewModel::deleteTransferHistory,
                        onClearAllHistory = viewModel::clearAllTransferHistory
                    )
                    3 -> ClipboardScreen(
                        history = clipboardHistory,
                        onSyncClipboardNow = { viewModel.syncClipboardNow(force = true) },
                        onSendCustomText = viewModel::sendTextToClipboard,
                        onCopyItem = viewModel::copyHistoryItem,
                        onClearHistory = viewModel::clearClipboardHistory
                    )
                    4 -> SettingsScreen(
                        settings = settings,
                        deviceUuid = viewModel.engine.identity.deviceUuid,
                        defaultDeviceName = viewModel.engine.identity.deviceName,
                        fingerprint = viewModel.engine.identity.fingerprint,
                        activeInterfaces = activeInterfaces,
                        onUpdateSettings = viewModel::updateSettings
                    )
                }
            }
        }
    }

    // Incoming Pairing PIN Dialog
    val pairReq = pendingPairing
    if (pairReq != null) {
        AlertDialog(
            onDismissRequest = { viewModel.answerIncomingPairing(pairReq.remoteUuid, false) },
            title = { Text("Pairing Request") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${pairReq.remoteName} (${pairReq.remoteIp}) wants to pair with this device.")
                    Surface(color = pal.accentSoft, shape = RoundedCornerShape(10.dp)) {
                        Text(
                            text = "PIN: ${pairReq.pin}",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = pal.accent,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                    Text("Fingerprint: ${pairReq.fingerprint.take(24)}…", fontSize = 11.sp, color = pal.textSecondary)
                }
            },
            confirmButton = {
                Button(onClick = { viewModel.answerIncomingPairing(pairReq.remoteUuid, true) }) {
                    Text("Approve & Trust")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.answerIncomingPairing(pairReq.remoteUuid, false) }) {
                    Text("Reject")
                }
            }
        )
    }

    // Outgoing Pairing Feedback Dialog
    val feedback = pairFeedback
    if (feedback != null) {
        AlertDialog(
            onDismissRequest = { if (!feedback.isInProgress) viewModel.clearPairFeedback() },
            title = { Text(feedback.title) },
            text = { Text(feedback.message) },
            confirmButton = {
                Button(onClick = { viewModel.clearPairFeedback() }) {
                    Text(if (feedback.isInProgress) "Hide" else "OK")
                }
            }
        )
    }

    // Incoming File Approval Dialog (Accept Once / Always Accept / Decline)
    val fileReq = pendingFileApproval
    if (fileReq != null) {
        AlertDialog(
            onDismissRequest = { viewModel.answerIncomingFileApproval(fileReq.batchId, "decline") },
            title = { Text("Incoming File Transfer") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "${fileReq.sourceName} (${fileReq.senderIp}) wants to send:",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (fileReq.batchCount > 1) {
                            "${fileReq.batchCount} files (${formatBytes(fileReq.batchTotalBytes)} total)\nStarting with: ${fileReq.filename}"
                        } else {
                            "${fileReq.filename} (${formatBytes(fileReq.fileSize)})"
                        },
                        fontSize = 13.sp
                    )
                }
            },
            confirmButton = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { viewModel.answerIncomingFileApproval(fileReq.batchId, "once") },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Accept Once", fontSize = 12.sp)
                        }
                        Button(
                            onClick = { viewModel.answerIncomingFileApproval(fileReq.batchId, "always") },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Always Accept", fontSize = 12.sp)
                        }
                    }
                    OutlinedButton(
                        onClick = { viewModel.answerIncomingFileApproval(fileReq.batchId, "decline") },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Decline")
                    }
                }
            }
        )
    }

    // Android Share Sheet target PC chooser
    if (pendingShareUris.isNotEmpty()) {
        val onlineTrusted = peers.filter { it.entity.isTrusted && !it.entity.isBlocked }
        AlertDialog(
            onDismissRequest = viewModel::clearPendingShareUris,
            title = { Text("Send ${pendingShareUris.size} Shared Item(s)") },
            text = {
                if (onlineTrusted.isEmpty()) {
                    Text("No paired PCs available. Pair a PC in Devices first.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Choose destination PC:", fontSize = 13.sp)
                        onlineTrusted.forEach { peer ->
                            Button(
                                onClick = {
                                    viewModel.sendFiles(pendingShareUris, peer.entity.uuid)
                                    viewModel.clearPendingShareUris()
                                    selectedTab = 2
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("${peer.entity.name} (${peer.transportLabel})")
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::clearPendingShareUris) {
                    Text("Cancel")
                }
            }
        )
    }
}
