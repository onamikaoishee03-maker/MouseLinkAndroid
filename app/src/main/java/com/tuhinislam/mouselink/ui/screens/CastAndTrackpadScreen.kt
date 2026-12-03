package com.tuhinislam.mouselink.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Paint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tuhinislam.mouselink.core.data.AppSettings
import com.tuhinislam.mouselink.core.input.CastCoordinateMapper
import com.tuhinislam.mouselink.core.input.CastOrientationMode
import com.tuhinislam.mouselink.core.input.CastScaleMode
import com.tuhinislam.mouselink.core.input.ImeTextTranslator
import com.tuhinislam.mouselink.core.input.InputGestureTranslator
import com.tuhinislam.mouselink.core.input.PointerControlMode
import com.tuhinislam.mouselink.core.input.TrackpadAcceleration
import com.tuhinislam.mouselink.core.input.WindowsVirtualKeys
import com.tuhinislam.mouselink.core.network.ScreenStreamClient
import com.tuhinislam.mouselink.core.network.ScreenStreamUiState
import com.tuhinislam.mouselink.core.network.StreamQualityPresets
import com.tuhinislam.mouselink.core.protocol.InputEventMessage
import com.tuhinislam.mouselink.ui.state.ActiveCastSession
import com.tuhinislam.mouselink.ui.theme.LocalMouseLinkPalette
import com.tuhinislam.mouselink.ui.theme.MouseLinkIcons
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun CastAndTrackpadScreen(
    session: ActiveCastSession,
    streamState: ScreenStreamUiState,
    screenStreamClient: ScreenStreamClient,
    settings: AppSettings,
    onSendInput: (String, InputEventMessage) -> Unit,
    onTogglePointerMode: () -> Unit,
    onToggleVideo: () -> Unit,
    onCycleOrientation: () -> Unit,
    onToggleScaleMode: () -> Unit,
    onSelectQuality: (Int) -> Unit,
    onUpdateSensitivity: (Float) -> Unit,
    onClose: () -> Unit
) {
    val pal = LocalMouseLinkPalette.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val targetUuid = session.peer.entity.uuid

    // Apply orientation mode without dropping or recreating the stream
    val activity = remember(context) { context.findActivity() }
    LaunchedEffect(session.orientationMode, activity) {
        activity?.requestedOrientation = when (session.orientationMode) {
            CastOrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            CastOrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            CastOrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }
    DisposableEffect(activity) {
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            onSendInput(targetUuid, InputEventMessage(action = "release_modifiers"))
        }
    }

    val translator = remember(targetUuid) {
        InputGestureTranslator(TrackpadAcceleration()) { msg ->
            onSendInput(targetUuid, msg)
        }
    }

    var toolbarExpanded by remember { mutableStateOf(true) }
    var showKeyboardDrawer by remember { mutableStateOf(false) }
    var keyboardDrawerTab by remember { mutableIntStateOf(0) } // 0=Keys, 1=Win+ & Shortcuts, 2=F1-F12/Nav, 3=PIN Pad
    var touchDragToggle by remember { mutableStateOf(false) }
    var qualityMenuOpen by remember { mutableStateOf(false) }

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }

    // Sticky Windows modifier keys
    var ctrlHeld by remember { mutableStateOf(false) }
    var altHeld by remember { mutableStateOf(false) }
    var shiftHeld by remember { mutableStateOf(false) }
    var winHeld by remember { mutableStateOf(false) }

    val activeModifiers = buildSet {
        if (ctrlHeld) add(WindowsVirtualKeys.VK_LCONTROL)
        if (altHeld) add(WindowsVirtualKeys.VK_LMENU)
        if (shiftHeld) add(WindowsVirtualKeys.VK_LSHIFT)
        if (winHeld) add(WindowsVirtualKeys.VK_LWIN)
    }

    fun releaseStickyModifiers() {
        if (ctrlHeld) {
            onSendInput(targetUuid, InputEventMessage(action = "key", vk = WindowsVirtualKeys.VK_LCONTROL, down = false, extended = false))
            ctrlHeld = false
        }
        if (altHeld) {
            onSendInput(targetUuid, InputEventMessage(action = "key", vk = WindowsVirtualKeys.VK_LMENU, down = false, extended = false))
            altHeld = false
        }
        if (shiftHeld) {
            onSendInput(targetUuid, InputEventMessage(action = "key", vk = WindowsVirtualKeys.VK_LSHIFT, down = false, extended = false))
            shiftHeld = false
        }
        if (winHeld) {
            onSendInput(targetUuid, InputEventMessage(action = "key", vk = WindowsVirtualKeys.VK_LWIN, down = false, extended = true))
            winHeld = false
        }
        translator.releaseModifiers()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0D12))
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Main workspace: Cast viewport + optional split Trackpad
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                val isLandscapeLayout = maxWidth > maxHeight
                if (session.videoEnabled && session.pointerMode == PointerControlMode.DIRECT_TOUCH) {
                    DirectTouchCastCanvas(
                        streamState = streamState,
                        screenStreamClient = screenStreamClient,
                        scaleMode = session.scaleMode,
                        zoomScale = zoomScale,
                        panX = panX,
                        panY = panY,
                        dragLockEnabled = touchDragToggle,
                        showTouchLoupe = settings.showTouchLoupe,
                        naturalScroll = settings.naturalScroll,
                        translator = translator,
                        onZoomPanChange = { z, px, py ->
                            zoomScale = z
                            panX = px
                            panY = py
                        },
                        onRightClickHaptic = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (session.videoEnabled && session.pointerMode == PointerControlMode.TRACKPAD) {
                    if (isLandscapeLayout) {
                        Row(modifier = Modifier.fillMaxSize()) {
                            CastPreviewOnlyCanvas(
                                streamState = streamState,
                                screenStreamClient = screenStreamClient,
                                scaleMode = session.scaleMode,
                                modifier = Modifier
                                    .weight(0.58f)
                                    .fillMaxHeight()
                            )
                            PrecisionTrackpadPane(
                                peerName = session.peer.entity.name,
                                sensitivity = settings.trackpadSensitivity,
                                naturalScroll = settings.naturalScroll,
                                translator = translator,
                                onUpdateSensitivity = onUpdateSensitivity,
                                onRightClickHaptic = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                                modifier = Modifier
                                    .weight(0.42f)
                                    .fillMaxHeight()
                                    .padding(6.dp)
                            )
                        }
                    } else {
                        Column(modifier = Modifier.fillMaxSize()) {
                            CastPreviewOnlyCanvas(
                                streamState = streamState,
                                screenStreamClient = screenStreamClient,
                                scaleMode = session.scaleMode,
                                modifier = Modifier
                                    .weight(0.52f)
                                    .fillMaxWidth()
                            )
                            PrecisionTrackpadPane(
                                peerName = session.peer.entity.name,
                                sensitivity = settings.trackpadSensitivity,
                                naturalScroll = settings.naturalScroll,
                                translator = translator,
                                onUpdateSensitivity = onUpdateSensitivity,
                                onRightClickHaptic = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                                modifier = Modifier
                                    .weight(0.48f)
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                } else {
                    // Standalone Battery-Saving Wireless Trackpad (video off)
                    PrecisionTrackpadPane(
                        peerName = session.peer.entity.name,
                        sensitivity = settings.trackpadSensitivity,
                        naturalScroll = settings.naturalScroll,
                        translator = translator,
                        onUpdateSensitivity = onUpdateSensitivity,
                        onRightClickHaptic = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .padding(start = 12.dp, end = 12.dp, top = 64.dp, bottom = 12.dp)
                    )
                }
            }

            // Collapsible Keyboard / Win+R Shortcuts / F1-F12 / Windows PIN Pad Drawer
            AnimatedVisibility(visible = showKeyboardDrawer) {
                KeyboardAndPinDrawer(
                    drawerTab = keyboardDrawerTab,
                    onSelectTab = { keyboardDrawerTab = it },
                    ctrlHeld = ctrlHeld,
                    altHeld = altHeld,
                    shiftHeld = shiftHeld,
                    winHeld = winHeld,
                    onToggleModifier = { mod ->
                        when (mod) {
                            WindowsVirtualKeys.VK_LCONTROL -> {
                                ctrlHeld = !ctrlHeld
                                onSendInput(targetUuid, InputEventMessage(action = "key", vk = mod, down = ctrlHeld, extended = false))
                            }
                            WindowsVirtualKeys.VK_LMENU -> {
                                altHeld = !altHeld
                                onSendInput(targetUuid, InputEventMessage(action = "key", vk = mod, down = altHeld, extended = false))
                            }
                            WindowsVirtualKeys.VK_LSHIFT -> {
                                shiftHeld = !shiftHeld
                                onSendInput(targetUuid, InputEventMessage(action = "key", vk = mod, down = shiftHeld, extended = false))
                            }
                            WindowsVirtualKeys.VK_LWIN -> {
                                winHeld = !winHeld
                                onSendInput(targetUuid, InputEventMessage(action = "key", vk = mod, down = winHeld, extended = true))
                            }
                        }
                    },
                    activeModifiers = activeModifiers,
                    onSendEvents = { events ->
                        events.forEach { onSendInput(targetUuid, it) }
                    },
                    onReleaseAll = { releaseStickyModifiers() }
                )
            }
        }

        // Floating Translucent Collapsible Pill Toolbar
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            if (!toolbarExpanded) {
                Surface(
                    color = Color(0xCC1C1C1E),
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, Color(0x44FFFFFF)),
                    modifier = Modifier.clickable { toolbarExpanded = true }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (streamState.isStreaming) Color(0xFF34C759) else Color(0xFF0A84FF))
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (session.videoEnabled) "${streamState.currentFps}fps" else "Trackpad",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(MouseLinkIcons.ExpandMore, contentDescription = "Expand toolbar", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
            } else {
                Surface(
                    color = Color(0xD81C1C1E),
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, Color(0x3DFFFFFF))
                ) {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Status pill
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            !session.videoEnabled -> Color(0xFF0A84FF)
                                            streamState.isStreaming -> Color(0xFF34C759)
                                            else -> Color(0xFFFF9F0A)
                                        }
                                    )
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (session.videoEnabled) {
                                    if (streamState.isStreaming) "${streamState.currentFps}fps" else "…"
                                } else {
                                    "Trackpad"
                                },
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        // Rotate / Lock Orientation button
                        PillActionButton(
                            icon = MouseLinkIcons.ScreenRotation,
                            label = session.orientationMode.label,
                            highlighted = session.orientationMode != CastOrientationMode.AUTO,
                            onClick = onCycleOrientation
                        )

                        // Direct Touch <-> Trackpad switcher
                        PillActionButton(
                            icon = if (session.pointerMode == PointerControlMode.DIRECT_TOUCH) MouseLinkIcons.TouchApp else MouseLinkIcons.Mouse,
                            label = if (session.pointerMode == PointerControlMode.DIRECT_TOUCH) "Touch" else "Trackpad",
                            highlighted = true,
                            onClick = onTogglePointerMode
                        )

                        // Touch Drag Toggle when in Direct Touch Mode
                        if (session.videoEnabled && session.pointerMode == PointerControlMode.DIRECT_TOUCH) {
                            PillActionButton(
                                icon = MouseLinkIcons.PanTool,
                                label = if (touchDragToggle) "Drag ON" else "Tap",
                                highlighted = touchDragToggle,
                                onClick = { touchDragToggle = !touchDragToggle }
                            )
                            PillActionButton(
                                icon = MouseLinkIcons.AspectRatio,
                                label = if (session.scaleMode == CastScaleMode.FIT_SCREEN) "Fit" else "Fill",
                                highlighted = session.scaleMode == CastScaleMode.FILL_ZOOM,
                                onClick = {
                                    zoomScale = 1f
                                    panX = 0f
                                    panY = 0f
                                    onToggleScaleMode()
                                }
                            )
                            if (zoomScale > 1.05f) {
                                PillActionButton(
                                    icon = MouseLinkIcons.ZoomOutMap,
                                    label = "${String.format(Locale.US, "%.1f", zoomScale)}x",
                                    highlighted = true,
                                    onClick = {
                                        zoomScale = 1f
                                        panX = 0f
                                        panY = 0f
                                    }
                                )
                            }
                        }

                        // Quality Preset selector
                        if (session.videoEnabled) {
                            Box {
                                val curPreset = StreamQualityPresets.ALL.getOrElse(session.qualityPresetIndex) {
                                    StreamQualityPresets.ALL.first()
                                }
                                PillActionButton(
                                    icon = MouseLinkIcons.SettingsEthernet,
                                    label = "${curPreset.fps}p",
                                    highlighted = false,
                                    onClick = { qualityMenuOpen = true }
                                )
                                DropdownMenu(
                                    expanded = qualityMenuOpen,
                                    onDismissRequest = { qualityMenuOpen = false }
                                ) {
                                    StreamQualityPresets.ALL.forEachIndexed { idx, preset ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = preset.label,
                                                    fontWeight = if (idx == session.qualityPresetIndex) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (idx == session.qualityPresetIndex) pal.accent else Color.Unspecified
                                                )
                                            },
                                            onClick = {
                                                qualityMenuOpen = false
                                                onSelectQuality(idx)
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        // Video Stream ON/OFF (switch to battery-saving standalone trackpad)
                        PillActionButton(
                            icon = if (session.videoEnabled) MouseLinkIcons.Videocam else MouseLinkIcons.VideocamOff,
                            label = if (session.videoEnabled) "Cast" else "No Video",
                            highlighted = session.videoEnabled,
                            onClick = onToggleVideo
                        )

                        // Wake / Lock-screen PIN button
                        PillActionButton(
                            icon = MouseLinkIcons.LockOpen,
                            label = "Wake/PIN",
                            highlighted = false,
                            onClick = {
                                translator.wakeWindowsLockScreen()
                                showKeyboardDrawer = true
                                keyboardDrawerTab = 3
                            }
                        )

                        // Keyboard Drawer toggle
                        PillActionButton(
                            icon = MouseLinkIcons.Keyboard,
                            label = "Keys",
                            highlighted = showKeyboardDrawer,
                            onClick = { showKeyboardDrawer = !showKeyboardDrawer }
                        )

                        // Collapse floating toolbar
                        IconButton(
                            onClick = { toolbarExpanded = false },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(MouseLinkIcons.ExpandLess, contentDescription = "Collapse", tint = Color.White, modifier = Modifier.size(18.dp))
                        }

                        // Close Cast
                        Surface(
                            color = Color(0xFFFF3B30),
                            shape = CircleShape,
                            modifier = Modifier
                                .size(28.dp)
                                .clickable {
                                    releaseStickyModifiers()
                                    onClose()
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(MouseLinkIcons.Close, contentDescription = "Close Cast", tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PillActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = if (highlighted) Color(0xFF0A84FF) else Color(0x33FFFFFF),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun CastPreviewOnlyCanvas(
    streamState: ScreenStreamUiState,
    screenStreamClient: ScreenStreamClient,
    scaleMode: CastScaleMode,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(Color(0xFF0B0D12))
    ) {
        val tick = streamState.frameTick
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Read tick so Compose redraws on new dirty bands
            @Suppress("UNUSED_VARIABLE")
            val frameVersion = tick
            val drew = screenStreamClient.drawCurrentFrame { bmp ->
                val rect = CastCoordinateMapper.computeBaseRect(
                    viewportW = size.width,
                    viewportH = size.height,
                    remoteW = bmp.width,
                    remoteH = bmp.height,
                    scaleMode = scaleMode
                )
                val imgBmp: ImageBitmap = bmp.asImageBitmap()
                drawImage(
                    image = imgBmp,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(bmp.width, bmp.height),
                    dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
                    dstSize = IntSize(rect.width.roundToInt().coerceAtLeast(1), rect.height.roundToInt().coerceAtLeast(1))
                )
            }
            if (!drew) {
                drawContext.canvas.nativeCanvas.drawText(
                    streamState.statusMessage,
                    size.width * 0.5f,
                    size.height * 0.5f,
                    Paint().apply {
                        color = android.graphics.Color.LTGRAY
                        textSize = 34f
                        textAlign = Paint.Align.CENTER
                    }
                )
            }
        }
    }
}

@Composable
private fun DirectTouchCastCanvas(
    streamState: ScreenStreamUiState,
    screenStreamClient: ScreenStreamClient,
    scaleMode: CastScaleMode,
    zoomScale: Float,
    panX: Float,
    panY: Float,
    dragLockEnabled: Boolean,
    showTouchLoupe: Boolean,
    naturalScroll: Boolean,
    translator: InputGestureTranslator,
    onZoomPanChange: (Float, Float, Float) -> Unit,
    onRightClickHaptic: () -> Unit,
    modifier: Modifier = Modifier
) {
    var viewportW by remember { mutableFloatStateOf(1f) }
    var viewportH by remember { mutableFloatStateOf(1f) }
    var ripplePos by remember { mutableStateOf<Offset?>(null) }
    var activeLoupePos by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(ripplePos) {
        if (ripplePos != null) {
            delay(280)
            ripplePos = null
        }
    }

    Box(
        modifier = modifier
            .background(Color(0xFF0B0D12))
            .onSizeChanged {
                viewportW = it.width.toFloat()
                viewportH = it.height.toFloat()
            }
            .pointerInput(scaleMode, dragLockEnabled, naturalScroll, streamState.remoteWidth, streamState.remoteHeight) {
                awaitPointerEventScope {
                    var lastTapTime = 0L
                    var lastTapPos = Offset.Zero
                    while (true) {
                        val firstDownEvent = awaitPointerEvent(PointerEventPass.Main)
                        val downChange = firstDownEvent.changes.firstOrNull { it.pressed } ?: continue
                        val startTime = System.currentTimeMillis()
                        val startPos = downChange.position
                        var moved = false
                        var multiTouchEntered = false
                        var isDragging = dragLockEnabled
                        var longPressTriggered = false

                        val isDoubleTapHold = (startTime - lastTapTime) < 250L &&
                            hypot((startPos.x - lastTapPos.x).toDouble(), (startPos.y - lastTapPos.y).toDouble()) < 48.0

                        if (isDoubleTapHold) {
                            isDragging = true
                        }

                        if (isDragging) {
                            val (nx, ny) = CastCoordinateMapper.mapTouchToNormalized(
                                startPos.x, startPos.y, viewportW, viewportH,
                                streamState.remoteWidth, streamState.remoteHeight,
                                scaleMode, zoomScale, panX, panY
                            )
                            translator.touchDragStart(nx, ny)
                        }

                        var prevSpan = 0f
                        var prevCentroid = Offset.Zero
                        var pinchUsed = false
                        var curZoom = zoomScale
                        var curPanX = panX
                        var curPanY = panY
                        var lastPos = startPos

                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.isEmpty()) {
                                ev.changes.firstOrNull()?.let { lastPos = it.position }
                                break
                            }

                            if (pressed.size >= 2) {
                                if (!multiTouchEntered) {
                                    multiTouchEntered = true
                                    if (isDragging) {
                                        val (nx, ny) = CastCoordinateMapper.mapTouchToNormalized(
                                            startPos.x, startPos.y, viewportW, viewportH,
                                            streamState.remoteWidth, streamState.remoteHeight,
                                            scaleMode, curZoom, curPanX, curPanY
                                        )
                                        translator.touchDragEnd(nx, ny)
                                        isDragging = false
                                    }
                                    val p0 = pressed[0].position
                                    val p1 = pressed[1].position
                                    prevSpan = hypot((p1.x - p0.x).toDouble(), (p1.y - p0.y).toDouble()).toFloat()
                                    prevCentroid = Offset((p0.x + p1.x) * 0.5f, (p0.y + p1.y) * 0.5f)
                                } else {
                                    val p0 = pressed[0].position
                                    val p1 = pressed[1].position
                                    val span = hypot((p1.x - p0.x).toDouble(), (p1.y - p0.y).toDouble()).toFloat()
                                    val centroid = Offset((p0.x + p1.x) * 0.5f, (p0.y + p1.y) * 0.5f)
                                    val dcx = centroid.x - prevCentroid.x
                                    val dcy = centroid.y - prevCentroid.y
                                    val factor = if (prevSpan > 10f) span / prevSpan else 1f

                                    if (abs(factor - 1f) > 0.025f || curZoom > 1.05f) {
                                        if (abs(factor - 1f) > 0.025f) pinchUsed = true
                                        curZoom = (curZoom * factor).coerceIn(1f, 4f)
                                        val (clampedX, clampedY) = CastCoordinateMapper.clampPan(
                                            viewportW, viewportH,
                                            streamState.remoteWidth, streamState.remoteHeight,
                                            scaleMode, curZoom, curPanX + dcx, curPanY + dcy
                                        )
                                        curPanX = clampedX
                                        curPanY = clampedY
                                        onZoomPanChange(curZoom, curPanX, curPanY)
                                    } else if (hypot(dcx.toDouble(), dcy.toDouble()) > 2.0) {
                                        pinchUsed = true
                                        translator.scroll(dcx, dcy, naturalScroll)
                                    }
                                    prevSpan = span
                                    prevCentroid = centroid
                                }
                                pressed.forEach { it.consume() }
                                continue
                            }

                            if (!multiTouchEntered) {
                                val p = pressed.first().position
                                lastPos = p
                                activeLoupePos = if (showTouchLoupe) p else null
                                val dist = hypot((p.x - startPos.x).toDouble(), (p.y - startPos.y).toDouble())
                                if (dist > 14.0) moved = true

                                if (isDragging && moved) {
                                    val (nx, ny) = CastCoordinateMapper.mapTouchToNormalized(
                                        p.x, p.y, viewportW, viewportH,
                                        streamState.remoteWidth, streamState.remoteHeight,
                                        scaleMode, curZoom, curPanX, curPanY
                                    )
                                    translator.touchDragMove(nx, ny)
                                } else if (!moved && !isDragging && !longPressTriggered &&
                                    (System.currentTimeMillis() - startTime) > 480L
                                ) {
                                    longPressTriggered = true
                                    val (nx, ny) = CastCoordinateMapper.mapTouchToNormalized(
                                        startPos.x, startPos.y, viewportW, viewportH,
                                        streamState.remoteWidth, streamState.remoteHeight,
                                        scaleMode, curZoom, curPanX, curPanY
                                    )
                                    translator.touchRightClick(nx, ny)
                                    ripplePos = startPos
                                    onRightClickHaptic()
                                }
                                pressed.forEach { it.consume() }
                            }
                        }

                        activeLoupePos = null
                        if (isDragging) {
                            val (nx, ny) = CastCoordinateMapper.mapTouchToNormalized(
                                lastPos.x, lastPos.y, viewportW, viewportH,
                                streamState.remoteWidth, streamState.remoteHeight,
                                scaleMode, curZoom, curPanX, curPanY
                            )
                            translator.touchDragEnd(nx, ny)
                        } else if (multiTouchEntered && !pinchUsed && (System.currentTimeMillis() - startTime) < 350L) {
                            // Clean 2-finger tap -> Right Click
                            val (nx, ny) = CastCoordinateMapper.mapTouchToNormalized(
                                startPos.x, startPos.y, viewportW, viewportH,
                                streamState.remoteWidth, streamState.remoteHeight,
                                scaleMode, curZoom, curPanX, curPanY
                            )
                            translator.touchRightClick(nx, ny)
                            ripplePos = startPos
                            onRightClickHaptic()
                        } else if (!multiTouchEntered && !moved && !longPressTriggered) {
                            val (nx, ny) = CastCoordinateMapper.mapTouchToNormalized(
                                startPos.x, startPos.y, viewportW, viewportH,
                                streamState.remoteWidth, streamState.remoteHeight,
                                scaleMode, curZoom, curPanX, curPanY
                            )
                            translator.touchTap(nx, ny)
                            ripplePos = startPos
                            lastTapTime = System.currentTimeMillis()
                            lastTapPos = startPos
                        }
                    }
                }
            }
    ) {
        val tick = streamState.frameTick
        Canvas(modifier = Modifier.fillMaxSize()) {
            @Suppress("UNUSED_VARIABLE")
            val frameVersion = tick
            val drew = screenStreamClient.drawCurrentFrame { bmp ->
                val rect = CastCoordinateMapper.computeTransformedRect(
                    viewportW = size.width,
                    viewportH = size.height,
                    remoteW = bmp.width,
                    remoteH = bmp.height,
                    scaleMode = scaleMode,
                    zoom = zoomScale,
                    panX = panX,
                    panY = panY
                )
                drawImage(
                    image = bmp.asImageBitmap(),
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(bmp.width, bmp.height),
                    dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
                    dstSize = IntSize(rect.width.roundToInt().coerceAtLeast(1), rect.height.roundToInt().coerceAtLeast(1))
                )
            }
            if (!drew) {
                drawContext.canvas.nativeCanvas.drawText(
                    streamState.statusMessage,
                    size.width * 0.5f,
                    size.height * 0.5f,
                    Paint().apply {
                        color = android.graphics.Color.LTGRAY
                        textSize = 36f
                        textAlign = Paint.Align.CENTER
                    }
                )
            }

            ripplePos?.let { rp ->
                drawCircle(
                    color = Color(0x660A84FF),
                    radius = 28f,
                    center = rp
                )
                drawCircle(
                    color = Color(0xFF0A84FF),
                    radius = 28f,
                    center = rp,
                    style = Stroke(width = 3f)
                )
            }

            activeLoupePos?.let { lp ->
                val target = Offset(lp.x, (lp.y - 42f).coerceAtLeast(12f))
                drawCircle(
                    color = Color(0x440A84FF),
                    radius = 24f,
                    center = target
                )
                drawCircle(
                    color = Color.White,
                    radius = 24f,
                    center = target,
                    style = Stroke(width = 2.5f)
                )
                drawCircle(
                    color = Color(0xFF0A84FF),
                    radius = 4f,
                    center = target
                )
            }
        }
    }
}

@Composable
private fun PrecisionTrackpadPane(
    peerName: String,
    sensitivity: Float,
    naturalScroll: Boolean,
    translator: InputGestureTranslator,
    onUpdateSensitivity: (Float) -> Unit,
    onRightClickHaptic: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showSensSlider by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier,
        color = Color(0xFF18191D),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, Color(0xFF2D2F36))
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(10.dp)) {
            // Subtle Trackpad header + Sensitivity slider toggle
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Trackpad • $peerName",
                    color = Color(0xFF98989D),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Speed ${String.format(Locale.US, "%.1fx", sensitivity)}",
                    color = Color(0xFF0A84FF),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { showSensSlider = !showSensSlider }
                )
            }

            AnimatedVisibility(visible = showSensSlider) {
                Slider(
                    value = sensitivity,
                    onValueChange = onUpdateSensitivity,
                    valueRange = 0.5f..2.5f,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }

            Spacer(Modifier.height(6.dp))

            // Main touch surface + Dedicated Right-Side Edge Scroll Strip
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF22242A))
                        .border(1.dp, Color(0xFF343740), RoundedCornerShape(16.dp))
                        .pointerInput(sensitivity, naturalScroll) {
                            awaitPointerEventScope {
                                var lastTapTime = 0L
                                while (true) {
                                    val firstEv = awaitPointerEvent(PointerEventPass.Main)
                                    val first = firstEv.changes.firstOrNull { it.pressed } ?: continue
                                    val downTime = System.currentTimeMillis()
                                    val startPos = first.position
                                    var prevPos = startPos
                                    var prevTime = downTime
                                    var moved = false
                                    var twoFinger = false
                                    var prevCentroid = Offset.Zero

                                    val dragHold = (downTime - lastTapTime) < 250L
                                    if (dragHold) {
                                        translator.mouseButton("left", true)
                                    }

                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Main)
                                        val pressed = ev.changes.filter { it.pressed }
                                        if (pressed.isEmpty()) break

                                        if (pressed.size >= 2) {
                                            val c = Offset(
                                                (pressed[0].position.x + pressed[1].position.x) * 0.5f,
                                                (pressed[0].position.y + pressed[1].position.y) * 0.5f
                                            )
                                            if (!twoFinger) {
                                                twoFinger = true
                                                prevCentroid = c
                                            } else {
                                                val dcx = c.x - prevCentroid.x
                                                val dcy = c.y - prevCentroid.y
                                                if (hypot(dcx.toDouble(), dcy.toDouble()) > 2.0) {
                                                    moved = true
                                                    translator.scroll(dcx, dcy, naturalScroll)
                                                }
                                                prevCentroid = c
                                            }
                                            pressed.forEach { it.consume() }
                                        } else if (!twoFinger) {
                                            val cur = pressed.first()
                                            val p = cur.position
                                            val now = System.currentTimeMillis()
                                            val dx = p.x - prevPos.x
                                            val dy = p.y - prevPos.y
                                            if (hypot((p.x - startPos.x).toDouble(), (p.y - startPos.y).toDouble()) > 8.0) {
                                                moved = true
                                            }
                                            if (abs(dx) > 0.1f || abs(dy) > 0.1f) {
                                                translator.trackpadMove(dx, dy, now - prevTime, sensitivity)
                                            }
                                            prevPos = p
                                            prevTime = now
                                            cur.consume()
                                        }
                                    }

                                    val elapsed = System.currentTimeMillis() - downTime
                                    if (dragHold) {
                                        translator.mouseButton("left", false)
                                    } else if (twoFinger && !moved && elapsed < 350L) {
                                        translator.trackpadRightClick()
                                        onRightClickHaptic()
                                    } else if (!twoFinger && !moved && elapsed < 260L) {
                                        translator.trackpadLeftClick()
                                        lastTapTime = System.currentTimeMillis()
                                    }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Slide to move • Tap = Click • 2-Finger = Right/Scroll • Double-Tap & Slide = Drag",
                        color = Color(0xFF636366),
                        fontSize = 11.sp,
                        modifier = Modifier.padding(16.dp)
                    )
                }

                // Dedicated Right-Side Edge Scroll Strip (for effortless 1-handed thumb scrolling)
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF282B33))
                        .border(1.dp, Color(0xFF3A3D47), RoundedCornerShape(14.dp))
                        .pointerInput(naturalScroll) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                translator.scroll(0f, dragAmount.y, naturalScroll)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("▲", color = Color(0xFF8E8E93), fontSize = 10.sp)
                        Icon(MouseLinkIcons.DragIndicator, contentDescription = "Scroll strip", tint = Color(0xFF8E8E93), modifier = Modifier.size(16.dp))
                        Text("▼", color = Color(0xFF8E8E93), fontSize = 10.sp)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Tactile Left / Middle / Right mouse buttons
            Row(
                modifier = Modifier.fillMaxWidth().height(42.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TrackpadClickButton("Left Click", Modifier.weight(1.3f)) { down ->
                    translator.mouseButton("left", down)
                }
                TrackpadClickButton("Middle", Modifier.weight(0.7f)) { down ->
                    translator.mouseButton("middle", down)
                }
                TrackpadClickButton("Right Click", Modifier.weight(1.1f)) { down ->
                    translator.mouseButton("right", down)
                }
            }
        }
    }
}

@Composable
private fun TrackpadClickButton(
    label: String,
    modifier: Modifier = Modifier,
    onStateChange: (Boolean) -> Unit
) {
    var pressedState by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier
            .fillMaxHeight()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        val anyDown = ev.changes.any { it.pressed }
                        if (anyDown && !pressedState) {
                            pressedState = true
                            onStateChange(true)
                        } else if (!anyDown && pressedState) {
                            pressedState = false
                            onStateChange(false)
                        }
                    }
                }
            },
        color = if (pressedState) Color(0xFF0A84FF) else Color(0xFF282A30),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, Color(0xFF3A3C44))
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeyboardAndPinDrawer(
    drawerTab: Int, // 0=Keys, 1=Win+R & Combos, 2=F1-F12 & Nav, 3=PIN Pad
    onSelectTab: (Int) -> Unit,
    ctrlHeld: Boolean,
    altHeld: Boolean,
    shiftHeld: Boolean,
    winHeld: Boolean,
    onToggleModifier: (Int) -> Unit,
    activeModifiers: Set<Int>,
    onSendEvents: (List<InputEventMessage>) -> Unit,
    onReleaseAll: () -> Unit
) {
    val imeTranslator = remember { ImeTextTranslator() }
    var imeBuffer by remember { mutableStateOf(" ") }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(drawerTab) {
        if (drawerTab == 0) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    fun sendWithStickyRelease(vk: Int, ext: Boolean = false, scan: Int = 0) {
        onSendEvents(WindowsVirtualKeys.tapKey(vk, scan, ext))
        if (activeModifiers.isNotEmpty()) {
            onReleaseAll()
        }
    }

    Surface(
        color = Color(0xFF1C1C1E),
        border = BorderStroke(1.dp, Color(0xFF2C2C2E)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            // Drawer Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = drawerTab == 0,
                    onClick = { onSelectTab(0) },
                    label = { Text("Keys", fontSize = 11.sp) },
                    leadingIcon = { Icon(MouseLinkIcons.Keyboard, null, Modifier.size(14.dp)) }
                )
                FilterChip(
                    selected = drawerTab == 1,
                    onClick = { onSelectTab(1) },
                    label = { Text("Win+R / Combos", fontSize = 11.sp) }
                )
                FilterChip(
                    selected = drawerTab == 2,
                    onClick = { onSelectTab(2) },
                    label = { Text("F1–F12 / Nav", fontSize = 11.sp) }
                )
                FilterChip(
                    selected = drawerTab == 3,
                    onClick = { onSelectTab(3) },
                    label = { Text("PIN Pad", fontSize = 11.sp) },
                    leadingIcon = { Icon(MouseLinkIcons.Dialpad, null, Modifier.size(14.dp)) }
                )
            }

            Spacer(Modifier.height(6.dp))

            // Persistent Modifier & Quick Strip (works across all tabs!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ModifierChip("Ctrl", ctrlHeld) { onToggleModifier(WindowsVirtualKeys.VK_LCONTROL) }
                ModifierChip("Alt", altHeld) { onToggleModifier(WindowsVirtualKeys.VK_LMENU) }
                ModifierChip("Shift", shiftHeld) { onToggleModifier(WindowsVirtualKeys.VK_LSHIFT) }
                ModifierChip("Win", winHeld) { onToggleModifier(WindowsVirtualKeys.VK_LWIN) }
                QuickKeyChip("Win+R") { onSendEvents(WindowsVirtualKeys.winKeyCombo('R'.code)) }
                QuickKeyChip("Esc") { sendWithStickyRelease(WindowsVirtualKeys.VK_ESCAPE, scan = 0x01) }
                QuickKeyChip("Tab") { sendWithStickyRelease(WindowsVirtualKeys.VK_TAB, scan = 0x0F) }
                QuickKeyChip("Del") { sendWithStickyRelease(WindowsVirtualKeys.VK_DELETE, ext = true, scan = 0x53) }
                QuickKeyChip("▲") { sendWithStickyRelease(WindowsVirtualKeys.VK_UP, ext = true) }
                QuickKeyChip("▼") { sendWithStickyRelease(WindowsVirtualKeys.VK_DOWN, ext = true) }
                QuickKeyChip("◀") { sendWithStickyRelease(WindowsVirtualKeys.VK_LEFT, ext = true) }
                QuickKeyChip("▶") { sendWithStickyRelease(WindowsVirtualKeys.VK_RIGHT, ext = true) }
                if (activeModifiers.isNotEmpty()) {
                    QuickKeyChip("Release Mod") { onReleaseAll() }
                }
            }

            Spacer(Modifier.height(8.dp))

            when (drawerTab) {
                0 -> {
                    // Non-buffered ASCII Soft Keyboard Bridge (works cleanly with Win/Ctrl/Alt too)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = Color(0xFF2C2C2E),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            BasicTextField(
                                value = imeBuffer,
                                onValueChange = { nextVal ->
                                    val cleanNext = if (nextVal.isEmpty()) " " else nextVal
                                    val prevForDiff = if (imeBuffer.startsWith(" ")) imeBuffer else " $imeBuffer"
                                    val nextForDiff = if (nextVal.isEmpty()) "" else cleanNext
                                    val events = imeTranslator.computeEvents(prevForDiff, nextForDiff, activeModifiers)
                                    if (events.isNotEmpty()) {
                                        onSendEvents(events)
                                        if (activeModifiers.isNotEmpty()) onReleaseAll()
                                    }
                                    imeBuffer = if (cleanNext.length > 40) " " else cleanNext
                                },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Ascii,
                                    autoCorrectEnabled = false
                                ),
                                textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                                cursorBrush = SolidColor(Color(0xFF0A84FF)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .focusRequester(focusRequester),
                                decorationBox = { inner ->
                                    Box {
                                        if (imeBuffer.trim().isEmpty()) {
                                            Text(
                                                if (activeModifiers.isNotEmpty()) "Mod held — tap any key (or use Win+R tab)…"
                                                else "Tap here & type on Android keyboard…",
                                                color = Color(0xFF8E8E93),
                                                fontSize = 12.sp
                                            )
                                        }
                                        inner()
                                    }
                                }
                            )
                        }
                        QuickKeyChip("⌫") { onSendEvents(WindowsVirtualKeys.tapKey(WindowsVirtualKeys.VK_BACK, 0x0E)) }
                        QuickKeyChip("↵ Enter") { sendWithStickyRelease(WindowsVirtualKeys.VK_RETURN, scan = 0x1C) }
                    }
                }

                1 -> {
                    // Preset Windows Shortcuts + Custom A-Z Combo Key Pad (e.g. toggle Win + tap R!)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            QuickKeyChip("Win+R (Run)") { onSendEvents(WindowsVirtualKeys.winKeyCombo('R'.code)) }
                            QuickKeyChip("Win+E (Files)") { onSendEvents(WindowsVirtualKeys.winKeyCombo('E'.code)) }
                            QuickKeyChip("Win+D (Desktop)") { onSendEvents(WindowsVirtualKeys.winKeyCombo('D'.code)) }
                            QuickKeyChip("Win+Tab") { onSendEvents(WindowsVirtualKeys.winKeyCombo(WindowsVirtualKeys.VK_TAB)) }
                            QuickKeyChip("Win+S (Search)") { onSendEvents(WindowsVirtualKeys.winKeyCombo('S'.code)) }
                            QuickKeyChip("Win+I (Settings)") { onSendEvents(WindowsVirtualKeys.winKeyCombo('I'.code)) }
                            QuickKeyChip("Win+V (Clip)") { onSendEvents(WindowsVirtualKeys.winKeyCombo('V'.code)) }
                            QuickKeyChip("Win+L (Lock)") { onSendEvents(WindowsVirtualKeys.winKeyCombo('L'.code)) }
                            QuickKeyChip("Win+Shift+S") {
                                onSendEvents(
                                    WindowsVirtualKeys.multiCombo(
                                        listOf(WindowsVirtualKeys.VK_LWIN to true, WindowsVirtualKeys.VK_LSHIFT to false),
                                        'S'.code
                                    )
                                )
                            }
                            QuickKeyChip("Alt+F4") {
                                onSendEvents(WindowsVirtualKeys.combo(WindowsVirtualKeys.VK_LMENU, false, WindowsVirtualKeys.VK_F4))
                            }
                            QuickKeyChip("Alt+Tab") {
                                onSendEvents(WindowsVirtualKeys.combo(WindowsVirtualKeys.VK_LMENU, false, WindowsVirtualKeys.VK_TAB))
                            }
                            QuickKeyChip("Ctrl+Shift+Esc") {
                                onSendEvents(
                                    WindowsVirtualKeys.multiCombo(
                                        listOf(WindowsVirtualKeys.VK_LCONTROL to false, WindowsVirtualKeys.VK_LSHIFT to false),
                                        WindowsVirtualKeys.VK_ESCAPE
                                    )
                                )
                            }
                            QuickKeyChip("Ctrl+C") { onSendEvents(WindowsVirtualKeys.combo(WindowsVirtualKeys.VK_LCONTROL, false, 'C'.code)) }
                            QuickKeyChip("Ctrl+V") { onSendEvents(WindowsVirtualKeys.combo(WindowsVirtualKeys.VK_LCONTROL, false, 'V'.code)) }
                            QuickKeyChip("Ctrl+X") { onSendEvents(WindowsVirtualKeys.combo(WindowsVirtualKeys.VK_LCONTROL, false, 'X'.code)) }
                            QuickKeyChip("Ctrl+Z") { onSendEvents(WindowsVirtualKeys.combo(WindowsVirtualKeys.VK_LCONTROL, false, 'Z'.code)) }
                            QuickKeyChip("Ctrl+A") { onSendEvents(WindowsVirtualKeys.combo(WindowsVirtualKeys.VK_LCONTROL, false, 'A'.code)) }
                            QuickKeyChip("Ctrl+S") { onSendEvents(WindowsVirtualKeys.combo(WindowsVirtualKeys.VK_LCONTROL, false, 'S'.code)) }
                        }

                        Text(
                            text = if (activeModifiers.isEmpty()) "Custom Key Tap (toggle Ctrl / Alt / Shift / Win above, then tap letter):"
                            else "Modifier Active — tap letter/number to fire combo:",
                            color = Color(0xFF98989D),
                            fontSize = 10.sp
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            ('A'..'Z').forEach { ch ->
                                QuickKeyChip(ch.toString()) {
                                    sendWithStickyRelease(ch.code)
                                }
                            }
                            ('0'..'9').forEach { ch ->
                                QuickKeyChip(ch.toString()) {
                                    sendWithStickyRelease(ch.code)
                                }
                            }
                        }
                    }
                }

                2 -> {
                    // Full F1-F12 Function Keys & Navigation Pad
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            (1..12).forEach { n ->
                                QuickKeyChip("F$n") {
                                    sendWithStickyRelease(WindowsVirtualKeys.functionKeyVk(n))
                                }
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            QuickKeyChip("Home") { sendWithStickyRelease(WindowsVirtualKeys.VK_HOME, ext = true) }
                            QuickKeyChip("End") { sendWithStickyRelease(WindowsVirtualKeys.VK_END, ext = true) }
                            QuickKeyChip("PgUp") { sendWithStickyRelease(WindowsVirtualKeys.VK_PRIOR, ext = true) }
                            QuickKeyChip("PgDn") { sendWithStickyRelease(WindowsVirtualKeys.VK_NEXT, ext = true) }
                            QuickKeyChip("Ins") { sendWithStickyRelease(WindowsVirtualKeys.VK_INSERT, ext = true) }
                            QuickKeyChip("PrtSc") { sendWithStickyRelease(WindowsVirtualKeys.VK_SNAPSHOT, ext = true) }
                            QuickKeyChip("Caps") { sendWithStickyRelease(WindowsVirtualKeys.VK_CAPITAL) }
                            QuickKeyChip("Space") { sendWithStickyRelease(WindowsVirtualKeys.VK_SPACE, scan = 0x39) }
                            QuickKeyChip("↵ Enter") { sendWithStickyRelease(WindowsVirtualKeys.VK_RETURN, scan = 0x1C) }
                        }
                    }
                }

                else -> {
                    // Numeric Windows Sign-In PIN Pad
                    val rows = listOf(
                        listOf("1", "2", "3"),
                        listOf("4", "5", "6"),
                        listOf("7", "8", "9"),
                        listOf("⌫", "0", "Unlock ↵")
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (row in rows) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                for (key in row) {
                                    Surface(
                                        color = if (key.startsWith("Unlock")) Color(0xFF0A84FF) else Color(0xFF2C2C2E),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(42.dp)
                                            .clickable {
                                                when (key) {
                                                    "⌫" -> onSendEvents(WindowsVirtualKeys.tapKey(WindowsVirtualKeys.VK_BACK, 0x0E))
                                                    "Unlock ↵" -> onSendEvents(WindowsVirtualKeys.tapKey(WindowsVirtualKeys.VK_RETURN, 0x1C))
                                                    else -> onSendEvents(WindowsVirtualKeys.toInputEventsForChar(key[0], activeModifiers))
                                                }
                                            }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(key, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModifierChip(label: String, active: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (active) Color(0xFF0A84FF) else Color(0xFF2C2C2E),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun QuickKeyChip(label: String, onClick: () -> Unit) {
    Surface(
        color = Color(0xFF2C2C2E),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            color = Color(0xFFF5F5F7),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}
