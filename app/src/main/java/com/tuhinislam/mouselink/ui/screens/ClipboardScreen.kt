package com.tuhinislam.mouselink.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tuhinislam.mouselink.core.data.ClipboardHistoryEntity
import com.tuhinislam.mouselink.ui.theme.LocalMouseLinkPalette
import java.io.File

@Composable
fun ClipboardScreen(
    history: List<ClipboardHistoryEntity>,
    onSyncClipboardNow: () -> Unit,
    onSendCustomText: (String) -> Unit,
    onCopyItem: (ClipboardHistoryEntity) -> Unit,
    onClearHistory: () -> Unit
) {
    val pal = LocalMouseLinkPalette.current
    var searchQuery by remember { mutableStateOf("") }
    var draftText by remember { mutableStateOf("") }

    val filtered = remember(history, searchQuery) {
        if (searchQuery.isBlank()) history
        else history.filter {
            it.preview.contains(searchQuery, ignoreCase = true) ||
                (it.textContent?.contains(searchQuery, ignoreCase = true) == true) ||
                it.sourceDeviceName.contains(searchQuery, ignoreCase = true)
        }
    }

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
                    Text("Clipboard Sync", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = pal.text)
                    Text(
                        "Bidirectional text & PNG images up to 50 MB over TLS 1.3.",
                        fontSize = 12.sp,
                        color = pal.textSecondary
                    )
                }
                if (history.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onClearHistory,
                        border = BorderStroke(1.dp, pal.border),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = pal.danger, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear", color = pal.danger, fontSize = 12.sp)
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
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onSyncClipboardNow,
                        colors = ButtonDefaults.buttonColors(containerColor = pal.accent),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.ContentPasteGo, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Send Phone Clipboard to PC", fontWeight = FontWeight.SemiBold)
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = draftText,
                            onValueChange = { draftText = it },
                            placeholder = { Text("Or type text to beam straight to PC…", fontSize = 13.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                if (draftText.isNotBlank()) {
                                    onSendCustomText(draftText)
                                    draftText = ""
                                }
                            },
                            enabled = draftText.isNotBlank(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.Send, contentDescription = "Send", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                placeholder = { Text("Search clipboard history…", fontSize = 13.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (filtered.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = pal.surface),
                    border = BorderStroke(1.dp, pal.border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        "No clipboard history yet. Copy text or an image on your PC or Phone.",
                        color = pal.textSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
        } else {
            items(filtered, key = { it.id }) { item ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = pal.surface),
                    border = BorderStroke(1.dp, pal.border),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${item.sourceDeviceName} • ${item.contentType.uppercase()}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = pal.accent
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = item.textContent ?: item.preview,
                                    fontSize = 13.sp,
                                    color = pal.text,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = { onCopyItem(item) }) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy", tint = pal.accent)
                            }
                            if (item.contentType == "text" && !item.textContent.isNullOrBlank()) {
                                IconButton(onClick = { onSendCustomText(item.textContent) }) {
                                    Icon(Icons.Rounded.Send, contentDescription = "Send to PC", tint = pal.textSecondary)
                                }
                            }
                        }

                        if (item.contentType == "image" && !item.imagePath.isNullOrBlank()) {
                            val previewBmp = remember(item.imagePath) {
                                runCatching {
                                    val f = File(item.imagePath)
                                    if (f.exists()) {
                                        val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                                        BitmapFactory.decodeFile(f.absolutePath, opts)?.asImageBitmap()
                                    } else null
                                }.getOrNull()
                            }
                            if (previewBmp != null) {
                                Spacer(Modifier.height(8.dp))
                                Image(
                                    bitmap = previewBmp,
                                    contentDescription = item.preview,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(140.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
