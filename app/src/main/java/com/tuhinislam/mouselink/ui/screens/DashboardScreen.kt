package com.tuhinislam.mouselink.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LaptopWindows
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.Cable
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tuhinislam.mouselink.core.data.ManagedPeer
import com.tuhinislam.mouselink.core.network.ActiveTransferItem
import com.tuhinislam.mouselink.core.network.LocalInterfaceInfo
import com.tuhinislam.mouselink.ui.theme.LocalMouseLinkPalette
import com.tuhinislam.mouselink.ui.theme.MouseLinkLogoBadge

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    deviceName: String,
    deviceUuid: String,
    fingerprint: String,
    peers: List<ManagedPeer>,
    activeInterfaces: List<LocalInterfaceInfo>,
    activeTransfers: Map<String, ActiveTransferItem>,
    onCastScreen: (ManagedPeer) -> Unit,
    onOpenTrackpad: (ManagedPeer) -> Unit,
    onSendFilesTo: (ManagedPeer) -> Unit,
    onPushClipboard: () -> Unit,
    onResetConnections: () -> Unit,
    onScanNearby: () -> Unit,
    onGoToDevices: () -> Unit
) {
    val pal = LocalMouseLinkPalette.current
    val onlineTrusted = peers.filter { it.isOnline && it.entity.isTrusted && !it.entity.isBlocked }
    val primaryIface = activeInterfaces.firstOrNull()
    val runningTransfers = activeTransfers.values.count {
        it.status == "transferring" || it.status == "waiting approval"
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bg),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = pal.surface),
                border = BorderStroke(1.dp, pal.border),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MouseLinkLogoBadge(size = 46.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Mouse Link",
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = pal.text
                            )
                            Text(
                                text = "$deviceName • ID ${deviceUuid.take(8)}…",
                                fontSize = 12.sp,
                                color = pal.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TransportPill(primaryIface)
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Key: ${fingerprint.take(23)}… • TLS 1.3 + RSA-2048 PSS",
                        fontSize = 11.sp,
                        color = pal.textSecondary
                    )
                    Spacer(Modifier.height(14.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onPushClipboard,
                            colors = ButtonDefaults.buttonColors(containerColor = pal.accent),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.ContentPasteGo, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Send Clipboard", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onResetConnections,
                            border = BorderStroke(1.dp, pal.border),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = pal.text, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Reset", color = pal.text, fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                StatCard(
                    title = "Connected PCs",
                    value = onlineTrusted.size.toString(),
                    accent = pal.success,
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    title = "Paired Total",
                    value = peers.count { it.entity.isTrusted }.toString(),
                    accent = pal.accent,
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    title = "Active Transfers",
                    value = runningTransfers.toString(),
                    accent = pal.text,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Connected PCs",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = pal.text
                )
                FilledTonalButton(onClick = onScanNearby) {
                    Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Scan Nearby", fontSize = 12.sp)
                }
            }
        }

        if (onlineTrusted.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = pal.surface),
                    border = BorderStroke(1.dp, pal.border),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Rounded.LaptopWindows,
                            contentDescription = null,
                            tint = pal.accent,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "No Connected PCs Yet",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp,
                            color = pal.text
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Ensure Mouse Link is open on your Windows PC over the same Wi-Fi or USB-Ethernet LAN, then pair it in Devices.",
                            fontSize = 13.sp,
                            color = pal.textSecondary
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = onGoToDevices,
                            colors = ButtonDefaults.buttonColors(containerColor = pal.accent),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Open Devices & Pair")
                        }
                    }
                }
            }
        } else {
            items(onlineTrusted, key = { it.entity.uuid }) { peer ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = pal.surface),
                    border = BorderStroke(1.dp, pal.border),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(pal.success)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = peer.entity.name,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = pal.text
                                )
                                Text(
                                    text = "${peer.entity.ipAddress} • ${peer.transportLabel}",
                                    fontSize = 12.sp,
                                    color = pal.textSecondary
                                )
                            }
                            Surface(
                                color = pal.successSoft,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    text = "Connected",
                                    color = pal.success,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onCastScreen(peer) },
                                colors = ButtonDefaults.buttonColors(containerColor = pal.accent),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Rounded.Cast, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Cast Screen", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            FilledTonalButton(
                                onClick = { onOpenTrackpad(peer) },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Rounded.TouchApp, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Trackpad", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = { onSendFilesTo(peer) },
                                border = BorderStroke(1.dp, pal.border),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = pal.text, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Send Files", color = pal.text, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TransportPill(iface: LocalInterfaceInfo?) {
    val pal = LocalMouseLinkPalette.current
    val isWired = iface?.linkType == "wired"
    val bg = if (isWired) pal.successSoft else pal.accentSoft
    val fg = if (isWired) pal.success else pal.accent
    val label = when {
        iface == null -> "No LAN"
        isWired -> "Wired LAN"
        else -> "Wi-Fi"
    }
    Surface(color = bg, shape = RoundedCornerShape(10.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isWired) Icons.Rounded.Cable else Icons.Rounded.Wifi,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun StatCard(title: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    val pal = LocalMouseLinkPalette.current
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = pal.surface),
        border = BorderStroke(1.dp, pal.border),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = accent)
            Spacer(Modifier.height(2.dp))
            Text(title, fontSize = 11.sp, color = pal.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
