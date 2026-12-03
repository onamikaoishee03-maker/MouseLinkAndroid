package com.tuhinislam.mouselink.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tuhinislam.mouselink.core.data.ManagedPeer
import com.tuhinislam.mouselink.ui.theme.LocalMouseLinkPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DevicesScreen(
    peers: List<ManagedPeer>,
    isScanning: Boolean,
    onScanNearby: () -> Unit,
    onConnectByIp: (String) -> Unit,
    onPairPeer: (ManagedPeer) -> Unit,
    onCastScreen: (ManagedPeer) -> Unit,
    onOpenTrackpad: (ManagedPeer) -> Unit,
    onSendFilesTo: (ManagedPeer) -> Unit,
    onSetAutoAcceptFiles: (String, Boolean) -> Unit,
    onRenamePeer: (String, String) -> Unit,
    onDisconnectPeer: (String) -> Unit,
    onRemovePeer: (String) -> Unit
) {
    val pal = LocalMouseLinkPalette.current
    var manualIp by remember { mutableStateOf("") }
    var renamingPeer by remember { mutableStateOf<ManagedPeer?>(null) }
    var renameText by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bg),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Devices", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = pal.text)
                    Text(
                        "Nearby PCs on Wi-Fi or USB-Ethernet appear automatically.",
                        fontSize = 12.sp,
                        color = pal.textSecondary
                    )
                }
                Button(
                    onClick = onScanNearby,
                    enabled = !isScanning,
                    colors = ButtonDefaults.buttonColors(containerColor = pal.accent),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    if (isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = pal.surface,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Scanning…", fontSize = 13.sp)
                    } else {
                        Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Search Nearby", fontSize = 13.sp)
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = pal.surface),
                border = BorderStroke(1.dp, pal.border),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = manualIp,
                        onValueChange = { manualIp = it },
                        placeholder = { Text("Connect by PC IP (e.g. 192.168.1.45)", fontSize = 13.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            onConnectByIp(manualIp)
                        },
                        enabled = manualIp.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = pal.accent),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Connect")
                    }
                }
            }
        }

        if (peers.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = pal.surface),
                    border = BorderStroke(1.dp, pal.border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("No devices discovered yet", fontWeight = FontWeight.SemiBold, color = pal.text)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Tap 'Search Nearby' or enter your PC's local IP address above.",
                            fontSize = 12.sp,
                            color = pal.textSecondary
                        )
                    }
                }
            }
        } else {
            items(peers, key = { it.entity.uuid }) { peer ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = pal.surface),
                    border = BorderStroke(1.dp, pal.border),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = peer.entity.name,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = pal.text
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Surface(
                                        color = if (peer.transportLabel == "Wired LAN") pal.successSoft else pal.accentSoft,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = peer.transportLabel,
                                            color = if (peer.transportLabel == "Wired LAN") pal.success else pal.accent,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "${peer.entity.ipAddress}:${peer.entity.port} • ${peer.entity.osInfo}",
                                    fontSize = 12.sp,
                                    color = pal.textSecondary
                                )
                            }

                            val (badgeBg, badgeFg) = when {
                                peer.isOnline && peer.entity.isTrusted -> pal.successSoft to pal.success
                                peer.isOnline -> pal.accentSoft to pal.accent
                                else -> pal.surfaceAlt to pal.textSecondary
                            }
                            Surface(color = badgeBg, shape = RoundedCornerShape(10.dp)) {
                                Text(
                                    text = peer.statusText,
                                    color = badgeFg,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (!peer.entity.isTrusted) {
                                Button(
                                    onClick = { onPairPeer(peer) },
                                    colors = ButtonDefaults.buttonColors(containerColor = pal.accent),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Connect & Pair", fontSize = 12.sp)
                                }
                            } else {
                                if (peer.isOnline) {
                                    Button(
                                        onClick = { onCastScreen(peer) },
                                        colors = ButtonDefaults.buttonColors(containerColor = pal.accent),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Icon(Icons.Rounded.Cast, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Cast", fontSize = 12.sp)
                                    }
                                    FilledTonalButton(
                                        onClick = { onOpenTrackpad(peer) },
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Icon(Icons.Rounded.TouchApp, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Trackpad", fontSize = 12.sp)
                                    }
                                }
                                FilledTonalButton(
                                    onClick = { onSendFilesTo(peer) },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Send Files", fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = { onDisconnectPeer(peer.entity.uuid) },
                                    border = BorderStroke(1.dp, pal.border),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Rounded.LinkOff, contentDescription = null, tint = pal.danger, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Unpair", color = pal.danger, fontSize = 12.sp)
                                }
                            }

                            IconButton(onClick = {
                                renamingPeer = peer
                                renameText = peer.entity.name
                            }) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Rename", tint = pal.textSecondary)
                            }
                            IconButton(onClick = { onRemovePeer(peer.entity.uuid) }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove", tint = pal.danger)
                            }
                        }

                        if (peer.entity.isTrusted) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Always Accept Files from this PC",
                                    fontSize = 12.sp,
                                    color = pal.textSecondary
                                )
                                Switch(
                                    checked = peer.entity.autoAcceptFiles,
                                    onCheckedChange = { onSetAutoAcceptFiles(peer.entity.uuid, it) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val editing = renamingPeer
    if (editing != null) {
        AlertDialog(
            onDismissRequest = { renamingPeer = null },
            title = { Text("Rename PC") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("Display Name") }
                )
            },
            confirmButton = {
                Button(onClick = {
                    onRenamePeer(editing.entity.uuid, renameText)
                    renamingPeer = null
                }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingPeer = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}
