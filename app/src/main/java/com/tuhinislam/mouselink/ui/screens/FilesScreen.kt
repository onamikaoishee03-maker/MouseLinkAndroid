package com.tuhinislam.mouselink.ui.screens

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tuhinislam.mouselink.core.data.ManagedPeer
import com.tuhinislam.mouselink.core.data.TransferHistoryEntity
import com.tuhinislam.mouselink.core.network.ActiveTransferItem
import com.tuhinislam.mouselink.core.network.TransferStatus
import com.tuhinislam.mouselink.ui.theme.LocalMouseLinkPalette
import com.tuhinislam.mouselink.ui.theme.MouseLinkIcons
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilesScreen(
    peers: List<ManagedPeer>,
    selectedTargetUuid: String?,
    downloadTreeUri: String,
    activeTransfers: Map<String, ActiveTransferItem>,
    history: List<TransferHistoryEntity>,
    onSelectTargetPeer: (String) -> Unit,
    onSendFiles: (List<Uri>, String) -> Unit,
    onSendFolder: (Uri, String) -> Unit,
    onPauseTransfer: (String) -> Unit,
    onResumeTransfer: (String) -> Unit,
    onCancelTransfer: (String) -> Unit,
    onDeleteHistoryIds: (List<String>) -> Unit,
    onClearAllHistory: () -> Unit,
    onGoToDevices: () -> Unit
) {
    val pal = LocalMouseLinkPalette.current
    val context = LocalContext.current
    val trustedPeers = peers.filter { it.entity.isTrusted && !it.entity.isBlocked }
    val selectedPeer = trustedPeers.firstOrNull { it.entity.uuid == selectedTargetUuid }
        ?: trustedPeers.firstOrNull { it.isOnline }
        ?: trustedPeers.firstOrNull()
    val activeTargetUuid = selectedPeer?.entity?.uuid

    var filterTab by remember { mutableStateOf("all") } // "all", "outgoing", "incoming"
    var selectionMode by remember { mutableStateOf(false) }
    val selectedIds = remember { mutableStateListOf<String>() }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty() && activeTargetUuid != null) {
            onSendFiles(uris, activeTargetUuid)
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri != null && activeTargetUuid != null) {
            onSendFolder(treeUri, activeTargetUuid)
        }
    }

    val liveList = activeTransfers.values
        .filter { it.status != TransferStatus.COMPLETED }
        .filter { filterTab == "all" || it.direction == filterTab }

    val filteredHistory = history
        .filter { filterTab == "all" || it.direction == filterTab }

    val saveLocationLabel = if (downloadTreeUri.isBlank()) {
        "Internal Storage / Download / MouseLink"
    } else {
        Uri.parse(downloadTreeUri).lastPathSegment?.replace(":", " / ") ?: "Custom Download Folder"
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bg),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Files & History", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = pal.text)
            Text(
                "Choose target PC, stream unlimited files/folders, and open received folder.",
                fontSize = 12.sp,
                color = pal.textSecondary
            )
        }

        // Destination PC Selection Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = pal.surface),
                border = BorderStroke(1.dp, pal.border),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Destination PC (Send To):", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = pal.text)
                        if (selectedPeer != null) {
                            Surface(
                                color = if (selectedPeer.isOnline) pal.successSoft else pal.surfaceAlt,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "${selectedPeer.entity.name} • ${if (selectedPeer.isOnline) selectedPeer.transportLabel else "Offline"}",
                                    color = if (selectedPeer.isOnline) pal.success else pal.textSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    if (trustedPeers.isEmpty()) {
                        Text(
                            "No paired PCs yet. Pair a PC in Devices to choose where files go.",
                            fontSize = 12.sp,
                            color = pal.textSecondary
                        )
                        Spacer(Modifier.height(8.dp))
                        FilledTonalButton(onClick = onGoToDevices) {
                            Text("Pair a PC Now", fontSize = 12.sp)
                        }
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            trustedPeers.forEach { peer ->
                                val isSelected = peer.entity.uuid == activeTargetUuid
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { onSelectTargetPeer(peer.entity.uuid) },
                                    label = {
                                        Text(
                                            text = if (peer.isOnline) "${peer.entity.name} (${peer.transportLabel})" else "${peer.entity.name} (Offline)",
                                            fontSize = 12.sp
                                        )
                                    }
                                )
                            }
                        }

                        if (selectedPeer != null) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Target IP: ${selectedPeer.entity.ipAddress}:${selectedPeer.entity.filePort}",
                                fontSize = 11.sp,
                                color = pal.textSecondary
                            )
                        }

                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { filePicker.launch(arrayOf("*/*")) },
                                enabled = activeTargetUuid != null,
                                colors = ButtonDefaults.buttonColors(containerColor = pal.accent),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(MouseLinkIcons.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Send Files", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            FilledTonalButton(
                                onClick = { folderPicker.launch(null) },
                                enabled = activeTargetUuid != null,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(MouseLinkIcons.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Send Folder", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        // Received Folder Location & Open Folder Button
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = pal.surface),
                border = BorderStroke(1.dp, pal.border),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("Received Files Folder", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = pal.text)
                        Text(
                            text = saveLocationLabel,
                            fontSize = 11.sp,
                            color = pal.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    FilledTonalButton(
                        onClick = { openMouseLinkFolder(context, downloadTreeUri) },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(MouseLinkIcons.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open Folder", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = filterTab == "all",
                        onClick = { filterTab = "all" },
                        label = { Text("All", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = filterTab == "outgoing",
                        onClick = { filterTab = "outgoing" },
                        label = { Text("Sent", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = filterTab == "incoming",
                        onClick = { filterTab = "incoming" },
                        label = { Text("Received", fontSize = 12.sp) }
                    )
                }

                if (filteredHistory.isNotEmpty()) {
                    TextButton(onClick = {
                        selectionMode = !selectionMode
                        if (!selectionMode) selectedIds.clear()
                    }) {
                        Text(if (selectionMode) "Done" else "Mark", fontSize = 12.sp)
                    }
                }
            }
        }

        if (selectionMode) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onDeleteHistoryIds(selectedIds.toList())
                            selectedIds.clear()
                            selectionMode = false
                        },
                        enabled = selectedIds.isNotEmpty(),
                        border = BorderStroke(1.dp, pal.danger)
                    ) {
                        Text("Delete Marked (${selectedIds.size})", color = pal.danger, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            onClearAllHistory()
                            selectedIds.clear()
                            selectionMode = false
                        },
                        border = BorderStroke(1.dp, pal.border)
                    ) {
                        Icon(MouseLinkIcons.DeleteSweep, null, tint = pal.danger, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Delete All", color = pal.danger, fontSize = 12.sp)
                    }
                }
            }
        }

        if (liveList.isNotEmpty()) {
            item {
                Text("Active Queue", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = pal.text)
            }
            items(liveList, key = { it.transferId }) { tx ->
                val progress = if (tx.fileSize > 0) (tx.bytesTransferred.toFloat() / tx.fileSize.toFloat()).coerceIn(0f, 1f) else 0f
                val mbSec = tx.speedBytesPerSec / (1024.0 * 1024.0)
                val dirLabel = if (tx.direction == "outgoing") "Sending → ${tx.peerName}" else "Receiving ← ${tx.peerName}"
                Card(
                    colors = CardDefaults.cardColors(containerColor = pal.surface),
                    border = BorderStroke(1.dp, pal.border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (tx.direction == "outgoing") MouseLinkIcons.Upload else MouseLinkIcons.Download,
                                contentDescription = null,
                                tint = pal.accent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tx.filename, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = pal.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "$dirLabel • ${formatBytes(tx.bytesTransferred)} / ${formatBytes(tx.fileSize)} • ${String.format(Locale.US, "%.1f MB/s", mbSec)}",
                                    fontSize = 11.sp,
                                    color = pal.textSecondary
                                )
                            }
                            if (tx.direction == "outgoing" && tx.status != TransferStatus.FAILED && tx.status != TransferStatus.CANCELLED) {
                                IconButton(onClick = {
                                    if (tx.status == TransferStatus.PAUSED) onResumeTransfer(tx.transferId)
                                    else onPauseTransfer(tx.transferId)
                                }) {
                                    Icon(
                                        imageVector = if (tx.status == TransferStatus.PAUSED) MouseLinkIcons.PlayArrow else MouseLinkIcons.Pause,
                                        contentDescription = "Pause or Resume"
                                    )
                                }
                                IconButton(onClick = { onCancelTransfer(tx.transferId) }) {
                                    Icon(MouseLinkIcons.Cancel, contentDescription = "Cancel", tint = pal.danger)
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = if (tx.status == TransferStatus.FAILED) pal.danger else pal.accent,
                            trackColor = pal.surfaceAlt
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(tx.errorMessage ?: tx.status.uppercase(), fontSize = 10.sp, color = if (tx.status == TransferStatus.FAILED) pal.danger else pal.textSecondary)
                            Text("${(progress * 100).toInt()}% • ETA ${tx.etaSeconds.toInt()}s", fontSize = 10.sp, color = pal.textSecondary)
                        }
                    }
                }
            }
        }

        item {
            Text("Transfer History", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = pal.text)
        }

        if (filteredHistory.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = pal.surface),
                    border = BorderStroke(1.dp, pal.border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        "No file transfers recorded yet.",
                        color = pal.textSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
        } else {
            items(filteredHistory, key = { it.transferId }) { item ->
                val isMarked = item.transferId in selectedIds
                val peerDisplay = item.deviceName.ifBlank { "PC" }
                val directionSubtitle = if (item.direction == "outgoing") {
                    "Sent → $peerDisplay"
                } else {
                    "Received ← $peerDisplay"
                }
                val locationInfo = when {
                    item.direction == "incoming" && !item.localPath.isNullOrBlank() -> "Saved: ${item.localPath}"
                    item.direction == "incoming" -> "Saved: Download/MouseLink"
                    else -> "Sent from Phone"
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = pal.surface),
                    border = BorderStroke(1.dp, pal.border),
                    shape = RoundedCornerShape(14.dp),
                    modifier = if (selectionMode) {
                        Modifier.clickable {
                            if (isMarked) selectedIds.remove(item.transferId)
                            else selectedIds.add(item.transferId)
                        }
                    } else {
                        Modifier
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (selectionMode) {
                            Checkbox(
                                checked = isMarked,
                                onCheckedChange = { checked ->
                                    if (checked) selectedIds.add(item.transferId)
                                    else selectedIds.remove(item.transferId)
                                }
                            )
                        } else {
                            Icon(
                                imageVector = if (item.direction == "outgoing") MouseLinkIcons.Upload else MouseLinkIcons.Download,
                                contentDescription = null,
                                tint = if (item.status == TransferStatus.COMPLETED) pal.success else pal.accent,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.filename,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = pal.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "$directionSubtitle • ${formatBytes(item.fileSize)} • ${item.status}",
                                fontSize = 11.sp,
                                color = if (item.status == TransferStatus.FAILED) pal.danger else pal.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = locationInfo,
                                fontSize = 10.sp,
                                color = pal.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (!selectionMode && item.status == TransferStatus.COMPLETED) {
                            if (!item.contentUri.isNullOrBlank()) {
                                IconButton(onClick = {
                                    openSingleUri(context, item.contentUri)
                                }) {
                                    Icon(MouseLinkIcons.OpenInNew, contentDescription = "Open File", tint = pal.accent)
                                }
                            }
                            if (item.direction == "incoming") {
                                IconButton(onClick = {
                                    openMouseLinkFolder(context, downloadTreeUri)
                                }) {
                                    Icon(MouseLinkIcons.FolderOpen, contentDescription = "Open Folder", tint = pal.textSecondary)
                                }
                            }
                            if (!item.contentUri.isNullOrBlank()) {
                                IconButton(onClick = {
                                    shareSingleUri(context, item.contentUri)
                                }) {
                                    Icon(MouseLinkIcons.Share, contentDescription = "Share File", tint = pal.textSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun openSingleUri(context: Context, uriStr: String) {
    runCatching {
        val uri = Uri.parse(uriStr)
        val mime = context.contentResolver.getType(uri) ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Open File"))
    }.onFailure {
        Toast.makeText(context, "Cannot open file directly; check Downloads/MouseLink", Toast.LENGTH_SHORT).show()
    }
}

private fun shareSingleUri(context: Context, uriStr: String) {
    runCatching {
        val uri = Uri.parse(uriStr)
        val mime = context.contentResolver.getType(uri) ?: "*/*"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share File"))
    }
}

fun openMouseLinkFolder(context: Context, customTreeUri: String) {
    val attempts = mutableListOf<Intent>()
    if (customTreeUri.isNotBlank()) {
        runCatching {
            val tree = Uri.parse(customTreeUri)
            val docId = DocumentsContract.getTreeDocumentId(tree)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
            attempts.add(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(docUri, DocumentsContract.Document.MIME_TYPE_DIR)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            )
        }
    }
    // Deep link to Internal Storage / Download / MouseLink in Android Files app
    val downloadMouseLinkUri = Uri.parse(
        "content://com.android.externalstorage.documents/document/primary%3ADownload%2FMouseLink"
    )
    attempts.add(
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(downloadMouseLinkUri, DocumentsContract.Document.MIME_TYPE_DIR)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    )
    // Fallback to Android Downloads app
    attempts.add(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
    // Fallback to Downloads documents root
    attempts.add(
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload"),
                DocumentsContract.Document.MIME_TYPE_DIR
            )
        }
    )

    for (intent in attempts) {
        val opened = runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        if (opened) return
    }
    Toast.makeText(
        context,
        "Files saved in Internal Storage > Download > MouseLink",
        Toast.LENGTH_LONG
    ).show()
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
}
