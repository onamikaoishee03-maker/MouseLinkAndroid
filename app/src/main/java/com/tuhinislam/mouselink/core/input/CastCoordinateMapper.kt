package com.tuhinislam.mouselink.core.input

import kotlin.math.max
import kotlin.math.min

enum class CastScaleMode {
    FIT_SCREEN,
    FILL_ZOOM
}

enum class CastOrientationMode(val label: String) {
    AUTO("Auto-Rotate"),
    LANDSCAPE("Landscape"),
    PORTRAIT("Portrait");

    fun next(): CastOrientationMode = when (this) {
        AUTO -> LANDSCAPE
        LANDSCAPE -> PORTRAIT
        PORTRAIT -> AUTO
    }
}

data class ViewportRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
)

object CastCoordinateMapper {

    fun computeBaseRect(
        viewportW: Float,
        viewportH: Float,
        remoteW: Int,
        remoteH: Int,
        scaleMode: CastScaleMode
    ): ViewportRect {
        if (viewportW <= 0f || viewportH <= 0f || remoteW <= 0 || remoteH <= 0) {
            return ViewportRect(0f, 0f, max(1f, viewportW), max(1f, viewportH))
        }
        val vpAspect = viewportW / viewportH
        val remAspect = remoteW.toFloat() / remoteH.toFloat()

        val useWidthFit = when (scaleMode) {
            CastScaleMode.FIT_SCREEN -> remAspect > vpAspect
            CastScaleMode.FILL_ZOOM -> remAspect < vpAspect
        }

        val drawW: Float
        val drawH: Float
        if (useWidthFit) {
            drawW = viewportW
            drawH = viewportW / remAspect
        } else {
            drawH = viewportH
            drawW = viewportH * remAspect
        }

        val left = (viewportW - drawW) * 0.5f
        val top = (viewportH - drawH) * 0.5f
        return ViewportRect(left, top, drawW, drawH)
    }

    fun computeTransformedRect(
        viewportW: Float,
        viewportH: Float,
        remoteW: Int,
        remoteH: Int,
        scaleMode: CastScaleMode,
        zoom: Float,
        panX: Float,
        panY: Float
    ): ViewportRect {
        val base = computeBaseRect(viewportW, viewportH, remoteW, remoteH, scaleMode)
        val clampedZoom = zoom.coerceIn(1f, 4f)
        val scaledW = base.width * clampedZoom
        val scaledH = base.height * clampedZoom
        val cx = viewportW * 0.5f + panX
        val cy = viewportH * 0.5f + panY
        return ViewportRect(
            left = cx - scaledW * 0.5f,
            top = cy - scaledH * 0.5f,
            width = scaledW,
            height = scaledH
        )
    }

    fun clampPan(
        viewportW: Float,
        viewportH: Float,
        remoteW: Int,
        remoteH: Int,
        scaleMode: CastScaleMode,
        zoom: Float,
        panX: Float,
        panY: Float
    ): Pair<Float, Float> {
        val base = computeBaseRect(viewportW, viewportH, remoteW, remoteH, scaleMode)
        val clampedZoom = zoom.coerceIn(1f, 4f)
        val scaledW = base.width * clampedZoom
        val scaledH = base.height * clampedZoom
        val maxPanX = max(0f, (scaledW - viewportW) * 0.5f)
        val maxPanY = max(0f, (scaledH - viewportH) * 0.5f)
        return panX.coerceIn(-maxPanX, maxPanX) to panY.coerceIn(-maxPanY, maxPanY)
    }

    fun mapTouchToNormalized(
        touchX: Float,
        touchY: Float,
        viewportW: Float,
        viewportH: Float,
        remoteW: Int,
        remoteH: Int,
        scaleMode: CastScaleMode,
        zoom: Float = 1f,
        panX: Float = 0f,
        panY: Float = 0f
    ): Pair<Double, Double> {
        val rect = computeTransformedRect(
            viewportW = viewportW,
            viewportH = viewportH,
            remoteW = remoteW,
            remoteH = remoteH,
            scaleMode = scaleMode,
            zoom = zoom,
            panX = panX,
            panY = panY
        )
        if (rect.width <= 0f || rect.height <= 0f) return 0.5 to 0.5
        val nx = ((touchX - rect.left) / rect.width).toDouble().coerceIn(0.0, 1.0)
        val ny = ((touchY - rect.top) / rect.height).toDouble().coerceIn(0.0, 1.0)
        return nx to ny
    }

    fun normalizedToTouch(
        normX: Double,
        normY: Double,
        viewportW: Float,
        viewportH: Float,
        remoteW: Int,
        remoteH: Int,
        scaleMode: CastScaleMode,
        zoom: Float = 1f,
        panX: Float = 0f,
        panY: Float = 0f
    ): Pair<Float, Float> {
        val rect = computeTransformedRect(viewportW, viewportH, remoteW, remoteH, scaleMode, zoom, panX, panY)
        val x = rect.left + normX.toFloat().coerceIn(0f, 1f) * rect.width
        val y = rect.top + normY.toFloat().coerceIn(0f, 1f) * rect.height
        return min(viewportW, max(0f, x)) to min(viewportH, max(0f, y))
    }
}
