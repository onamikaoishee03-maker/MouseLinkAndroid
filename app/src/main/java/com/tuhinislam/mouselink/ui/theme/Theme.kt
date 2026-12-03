package com.tuhinislam.mouselink.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class MouseLinkPalette(
    val isDark: Boolean,
    val bg: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val border: Color,
    val text: Color,
    val textSecondary: Color,
    val accent: Color,
    val accentSoft: Color,
    val success: Color,
    val successSoft: Color,
    val danger: Color,
    val dangerSoft: Color
)

val LightPalette = MouseLinkPalette(
    isDark = false,
    bg = Color(0xFFF5F5F7),
    surface = Color(0xFFFFFFFF),
    surfaceAlt = Color(0xFFF2F2F7),
    border = Color(0xFFE5E5EA),
    text = Color(0xFF1D1D1F),
    textSecondary = Color(0xFF6E6E73),
    accent = Color(0xFF007AFF),
    accentSoft = Color(0x1C007AFF),
    success = Color(0xFF248A3D),
    successSoft = Color(0x2434C759),
    danger = Color(0xFFD70015),
    dangerSoft = Color(0x1FFF3B30)
)

val DarkPalette = MouseLinkPalette(
    isDark = true,
    bg = Color(0xFF121214),
    surface = Color(0xFF1C1C1E),
    surfaceAlt = Color(0xFF2C2C2E),
    border = Color(0xFF2C2C2E),
    text = Color(0xFFF5F5F7),
    textSecondary = Color(0xFF98989D),
    accent = Color(0xFF0A84FF),
    accentSoft = Color(0x2E0A84FF),
    success = Color(0xFF30D158),
    successSoft = Color(0x2930D158),
    danger = Color(0xFFFF453A),
    dangerSoft = Color(0x29FF453A)
)

val LocalMouseLinkPalette = staticCompositionLocalOf { LightPalette }

@Composable
fun MouseLinkTheme(
    themeMode: String = "system",
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val palette = if (useDark) DarkPalette else LightPalette
    val colorScheme = if (useDark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            background = palette.bg,
            onBackground = palette.text,
            surface = palette.surface,
            onSurface = palette.text,
            surfaceVariant = palette.surfaceAlt,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            error = palette.danger
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            background = palette.bg,
            onBackground = palette.text,
            surface = palette.surface,
            onSurface = palette.text,
            surfaceVariant = palette.surfaceAlt,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            error = palette.danger
        )
    }

    CompositionLocalProvider(LocalMouseLinkPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}

@Composable
fun MouseLinkLogoBadge(size: Dp = 44.dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.26f))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF7CE0FF),
                        Color(0xFF38B6FF),
                        Color(0xFF007AFF)
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val s = this.size.minDimension
            val mw = s * 0.40f
            val mh = s * 0.58f
            val mx = (s - mw) * 0.5f
            val my = (s - mh) * 0.50f

            // Subtle shadow under mouse
            drawRoundRect(
                color = Color(0x26004096),
                topLeft = Offset(mx, my + s * 0.025f),
                size = Size(mw, mh),
                cornerRadius = CornerRadius(mw * 0.5f, mw * 0.5f)
            )
            // White mouse silhouette
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(mx, my),
                size = Size(mw, mh),
                cornerRadius = CornerRadius(mw * 0.5f, mw * 0.5f)
            )
            // Subtle top divider
            val divY = my + mh * 0.42f
            drawLine(
                color = Color(0x55249CFF),
                start = Offset(mx + mw * 0.16f, divY),
                end = Offset(mx + mw * 0.84f, divY),
                strokeWidth = (s * 0.02f).coerceAtLeast(1.2f)
            )
            // Scroll wheel pill
            val sw = (s * 0.068f).coerceAtLeast(2.2f)
            val sh = (s * 0.14f).coerceAtLeast(4f)
            drawRoundRect(
                color = Color(0xFF249CFF),
                topLeft = Offset((s - sw) * 0.5f, my + mh * 0.17f),
                size = Size(sw, sh),
                cornerRadius = CornerRadius(sw * 0.5f, sw * 0.5f)
            )
            // Hairline inner border highlight
            drawRoundRect(
                color = Color(0x45FFFFFF),
                topLeft = Offset(s * 0.015f, s * 0.015f),
                size = Size(s * 0.97f, s * 0.97f),
                cornerRadius = CornerRadius(s * 0.25f, s * 0.25f),
                style = Stroke(width = 1.5f)
            )
        }
    }
}
