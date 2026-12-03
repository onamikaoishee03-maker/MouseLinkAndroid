package com.tuhinislam.mouselink.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tuhinislam.mouselink.core.data.AppSettings
import com.tuhinislam.mouselink.core.network.LocalInterfaceInfo
import com.tuhinislam.mouselink.ui.theme.LocalMouseLinkPalette
import com.tuhinislam.mouselink.ui.theme.MouseLinkLogoBadge
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: AppSettings,
    deviceUuid: String,
    defaultDeviceName: String,
    fingerprint: String,
    activeInterfaces: List<LocalInterfaceInfo>,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit
) {
    val pal = LocalMouseLinkPalette.current
    val context = LocalContext.current
    var nameInput by remember(settings.deviceName) {
        mutableStateOf(settings.deviceName.ifBlank { defaultDeviceName })
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            onUpdateSettings { it.copy(downloadTreeUri = uri.toString()) }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bg),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Settings", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = pal.text)
            Text("Appearance, Wired LAN, Clipboard, Touch/Trackpad & About", fontSize = 12.sp, color = pal.textSecondary)
        }

        // Theme & Device Name
        item {
            SettingsCard(title = "Appearance & Identity") {
                Text("Theme", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pal.text)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (key, label) ->
                        FilterChip(
                            selected = settings.themeMode == key,
                            onClick = { onUpdateSettings { it.copy(themeMode = key) } },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("Android Device Name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        onUpdateSettings { it.copy(deviceName = nameInput.trim()) }
                    }) {
                        Text("Save")
                    }
                }
            }
        }

        // Connection & Wired LAN
        item {
            SettingsCard(title = "Network & Wired USB-OTG LAN") {
                ToggleRow(
                    title = "Auto-Reconnect Trusted PCs",
                    subtitle = "Automatically restore encrypted sessions with paired PCs",
                    checked = settings.autoReconnect,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(autoReconnect = v) } }
                )
                ToggleRow(
                    title = "Auto-Trust Verified Local Devices",
                    subtitle = "Pair local Mouse Link PCs without a 6-digit PIN prompt",
                    checked = settings.autoTrustLocalApp,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(autoTrustLocalApp = v) } }
                )
                ToggleRow(
                    title = "Direct Wired / USB-Ethernet LAN",
                    subtitle = "Enable direct wired LAN including 169.254.x.x link-local",
                    checked = settings.wiredLanEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(wiredLanEnabled = v) } }
                )
                ToggleRow(
                    title = "Prefer Wired LAN Over Wi-Fi",
                    subtitle = "Route screen cast and file transfers over USB-Ethernet when available",
                    checked = settings.preferWiredLan,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(preferWiredLan = v) } }
                )
                val summary = if (activeInterfaces.isEmpty()) {
                    "No local Wi-Fi or USB-Ethernet adapter active."
                } else {
                    activeInterfaces.joinToString("\n") { "[${it.linkType.uppercase()}] ${it.name}: ${it.ip}/${it.prefixLength}" }
                }
                Text(summary, fontSize = 11.sp, color = pal.textSecondary)
            }
        }

        // Mouse & Cast Controls
        item {
            SettingsCard(title = "Mouse, Touch & Cast Controls") {
                Text(
                    "Trackpad Sensitivity (${String.format(Locale.US, "%.1fx", settings.trackpadSensitivity)})",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = pal.text
                )
                Slider(
                    value = settings.trackpadSensitivity,
                    onValueChange = { v -> onUpdateSettings { it.copy(trackpadSensitivity = v) } },
                    valueRange = 0.5f..2.5f
                )
                ToggleRow(
                    title = "Natural Two-Finger Scrolling",
                    subtitle = "Scroll content in the direction of your fingers",
                    checked = settings.naturalScroll,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(naturalScroll = v) } }
                )
                ToggleRow(
                    title = "Show Direct Touch Offset Loupe",
                    subtitle = "Display crosshair above fingertip for precise small UI clicks",
                    checked = settings.showTouchLoupe,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(showTouchLoupe = v) } }
                )
            }
        }

        // Clipboard & Storage
        item {
            SettingsCard(title = "Clipboard & File Transfer Storage") {
                ToggleRow(
                    title = "Clipboard Sync",
                    subtitle = "Sync copied text and images with paired PCs",
                    checked = settings.clipboardSyncEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(clipboardSyncEnabled = v) } }
                )
                ToggleRow(
                    title = "Sync Clipboard Images (PNG)",
                    subtitle = "Support images up to ${settings.maxClipboardImageMb} MB",
                    checked = settings.clipboardSyncImages,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(clipboardSyncImages = v) } }
                )
                Text(
                    "Max Clipboard Image Size: ${settings.maxClipboardImageMb} MB",
                    fontSize = 12.sp,
                    color = pal.textSecondary
                )
                Slider(
                    value = settings.maxClipboardImageMb.toFloat(),
                    onValueChange = { v -> onUpdateSettings { it.copy(maxClipboardImageMb = v.roundToInt().coerceIn(1, 50)) } },
                    valueRange = 1f..50f
                )
                Spacer(Modifier.height(6.dp))
                Text("Duplicate Files Policy", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pal.text)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("rename" to "Rename", "overwrite" to "Overwrite", "skip" to "Skip").forEach { (key, label) ->
                        FilterChip(
                            selected = settings.duplicateHandling == key,
                            onClick = { onUpdateSettings { it.copy(duplicateHandling = key) } },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (settings.downloadTreeUri.isBlank()) "Download Directory: Downloads/MouseLink (Default)"
                    else "Download Directory: Custom Folder Selected",
                    fontSize = 12.sp,
                    color = pal.textSecondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { folderPicker.launch(null) }) {
                        Text("Choose Folder", fontSize = 12.sp)
                    }
                    if (settings.downloadTreeUri.isNotBlank()) {
                        OutlinedButton(onClick = { onUpdateSettings { it.copy(downloadTreeUri = "") } }) {
                            Text("Reset Default", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // About Mouse Link v2.0
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = pal.surface),
                border = BorderStroke(1.dp, pal.border),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MouseLinkLogoBadge(size = 42.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("Mouse Link v2.0", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = pal.accent)
                            Text("Developed by Tuhin Islam", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pal.text)
                        }
                    }
                    Surface(color = pal.accentSoft, shape = RoundedCornerShape(10.dp)) {
                        Text(
                            text = "Ports: 45355 (UDP Discovery) • 45356 (TLS 1.3 Control & Cast) • 45357 (TLS 1.3 File Transfer)",
                            color = pal.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    Text(
                        text = "Android Companion App 100% wire-compatible with Mouse Link Windows Desktop: " +
                            "RSA-2048 PSS mutual auth, dirty-band 60 FPS screen cast with rotation & Direct Touch/Trackpad control, " +
                            "1 MB chunked SHA-256 transfers, and 50 MB image clipboard sync.",
                        fontSize = 12.sp,
                        color = pal.textSecondary
                    )
                    Text(
                        text = "UUID: $deviceUuid\nFingerprint: $fingerprint",
                        fontSize = 11.sp,
                        color = pal.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    val pal = LocalMouseLinkPalette.current
    Card(
        colors = CardDefaults.cardColors(containerColor = pal.surface),
        border = BorderStroke(1.dp, pal.border),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = pal.accent)
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val pal = LocalMouseLinkPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = pal.text)
            Text(subtitle, fontSize = 11.sp, color = pal.textSecondary)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
