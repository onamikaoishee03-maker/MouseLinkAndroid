package com.tuhinislam.mouselink.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Upload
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
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilesScreen(
    peers: List<ManagedPeer>,
    selectedTargetUuid: String?,
    activeTransfers: Map<String, ActiveTransferItem>,
    history: List<TransferHistoryEntity>,
    onSelectTargetPeer: (String) -> Unit,
    onSendFiles: (List<Uri>, String) -> Unit,
    onSendFolder: (Uri, String) -> Unit,
    onPauseTransfer: (String) -> Unit,
    onResumeTransfer: (String) -> Unit,
    onCancelTransfer: (String) -> Unit,
    onDeleteHistoryIds: (List<String>) -> Unit,
    onClearAllHistory: () -> Unit
) {
    val pal = LocalMouseLinkPalette.current
    val context = LocalContext.current
    val trustedPeers = peers.filter { it.entity.isTrusted && !it.entity.isBlocked }
    val activeTargetUuid = selectedTargetUuid?.takeIf { uid -> trustedPeers.any { it.entity.uuid == uid } }
        ?: trustedPeers.firstOrNull { it.isOnline }?.entity?.uuid
        ?: trustedPeers.firstOrNull()?.entity?.uuid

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
                "Unlimited local Wi-Fi & Wired LAN streaming (1 MB chunks, SHA-256 verified).",
                fontSize = 12.sp,
                color = pal.textSecondary
            )
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = pal.surface),
                border = BorderStroke(1.dp, pal.border),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Send To PC", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pal.text)
                    Spacer(Modifier.height(8.dp))
                    if (trustedPeers.isEmpty()) {
                        Text(
                            "Pair a PC in the Devices tab before sending files.",
                            fontSize = 12.sp,
                            color = pal.textSecondary
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            trustedPeers.forEach { peer ->
                                FilterChip(
                                    selected = peer.entity.uuid == activeTargetUuid,
                                    onClick = { onSelectTargetPeer(peer.entity.uuid) },
                                    label = {
                                        Text(
                                            text = if (peer.isOnline) "${peer.entity.name} ●" else peer.entity.name,
                                            fontSize = 12.sp
                                        )
                                    }
                                )
                            }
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
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Send Files", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            FilledTonalButton(
                                onClick = { folderPicker.launch(null) },
                                enabled = activeTargetUuid != null,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Send Folder", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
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
                        label = { Text("Sending", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = filterTab == "incoming",
                        onClick = { filterTab = "incoming" },
                        label = { Text("Received", fontSize = 12.sp) }
                    )
                }

                Row {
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
                        Icon(Icons.Rounded.DeleteSweep, null, tint = pal.danger, modifier = Modifier.size(16.dp))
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
                Card(
                    colors = CardDefaults.cardColors(containerColor = pal.surface),
                    border = BorderStroke(1.dp, pal.border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (tx.direction == "outgoing") Icons.Rounded.Upload else Icons.Rounded.Download,
                                contentDescription = null,
                                tint = pal.accent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tx.filename, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = pal.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${tx.peerName} • ${formatBytes(tx.bytesTransferred)} / ${formatBytes(tx.fileSize)} • ${String.format(Locale.US, "%.1f MB/s", mbSec)}",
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
                                        imageVector = if (tx.status == TransferStatus.PAUSED) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                        contentDescription = "Pause or Resume"
                                    )
                                }
                                IconButton(onClick = { onCancelTransfer(tx.transferId) }) {
                                    Icon(Icons.Rounded.Cancel, contentDescription = "Cancel", tint = pal.danger)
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
                                imageVector = if (item.direction == "outgoing") Icons.Rounded.Upload else Icons.Rounded.Download,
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
                                text = "${item.deviceName.ifBlank { item.direction }} • ${formatBytes(item.fileSize)} • ${item.status}",
                                fontSize = 11.sp,
                                color = if (item.status == TransferStatus.FAILED) pal.danger else pal.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (!selectionMode && item.direction == "incoming" && item.status == TransferStatus.COMPLETED && !item.contentUri.isNullOrBlank()) {
                            IconButton(onClick = {
                                runCatching {
                                    val uri = Uri.parse(item.contentUri)
                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(uri, context.contentResolver.getType(uri) ?: "*/*")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(intent, "Open File"))
                                }.onFailure {
                                    Toast.makeText(context, "Saved in Downloads/MouseLink", Toast.LENGTH_SHORT).show()
                                }
                            }) {
                                Icon(Icons.Rounded.OpenInNew, contentDescription = "Open", tint = pal.accent)
                            }
                            IconButton(onClick = {
                                runCatching {
                                    val uri = Uri.parse(item.contentUri)
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = context.contentResolver.getType(uri) ?: "*/*"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(intent, "Share File"))
                                }
                            }) {
                                Icon(Icons.Rounded.Share, contentDescription = "Share", tint = pal.textSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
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
