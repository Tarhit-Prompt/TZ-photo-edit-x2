package com.tzeronehub.imagetools.tzphotoedit.engine

import com.tzeronehub.imagetools.tzphotoedit.model.ArrowLayer
import com.tzeronehub.imagetools.tzphotoedit.model.BackgroundState
import com.tzeronehub.imagetools.tzphotoedit.model.BackgroundType
import com.tzeronehub.imagetools.tzphotoedit.model.BezierLayer
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.FillType
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.ShapeLayer
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer

/**
 * Pure state-transition helpers for Eyedropper & color toggle commit/disable consistency
 * across Text, Image, Background, Shape, Arrow, and Bezier targets.
 */
object EyedropperStateLogic {

    fun isTargetColorEnabled(
        isBackground: Boolean,
        background: BackgroundState,
        layer: CanvasLayer?
    ): Boolean {
        if (isBackground) {
            return background.type == BackgroundType.COLOR || background.type == BackgroundType.GRADIENT
        }
        return when (layer) {
            is TextLayer -> layer.colorEnabled
            is ImageLayer -> layer.colorOverlayEnabled
            is ShapeLayer -> layer.colorEnabled
            is ArrowLayer -> ((layer.color ushr 24) and 0xFF) > 0
            is BezierLayer -> ((layer.color ushr 24) and 0xFF) > 0
            else -> false
        }
    }

    fun initialTargetColor(
        isBackground: Boolean,
        background: BackgroundState,
        layer: CanvasLayer?,
        fallbackColor: Int
    ): Int {
        if (isBackground) {
            return if (background.type == BackgroundType.COLOR) background.color else fallbackColor
        }
        return when (layer) {
            is TextLayer -> if (layer.colorEnabled) layer.effectiveFillColor() else fallbackColor
            is ImageLayer -> if (layer.colorOverlayEnabled) layer.colorOverlay else fallbackColor
            is ShapeLayer -> if (layer.colorEnabled) layer.effectiveFillColor() else fallbackColor
            is ArrowLayer -> if (((layer.color ushr 24) and 0xFF) > 0) layer.color else fallbackColor
            is BezierLayer -> if (((layer.color ushr 24) and 0xFF) > 0) layer.color else fallbackColor
            else -> fallbackColor
        }
    }

    fun applyPickedColorToBackground(background: BackgroundState, pickedColor: Int): BackgroundState {
        return background.copy(type = BackgroundType.COLOR, color = pickedColor)
    }

    fun disableBackgroundColor(background: BackgroundState): BackgroundState {
        return background.copy(type = BackgroundType.TRANSPARENT)
    }

    fun applyPickedColorToLayer(layer: CanvasLayer, pickedColor: Int): CanvasLayer {
        return when (layer) {
            is TextLayer -> layer.copy(
                colorEnabled = true,
                fillType = FillType.COLOR,
                color = pickedColor
            )
            is ImageLayer -> layer.copy(
                colorOverlayEnabled = true,
                colorOverlayFillType = FillType.COLOR,
                colorOverlay = pickedColor
            )
            is ShapeLayer -> layer.copy(
                colorEnabled = true,
                fillType = FillType.COLOR,
                color = pickedColor,
                fillOpacity = if (layer.fillOpacity <= 0) 100 else layer.fillOpacity
            )
            is ArrowLayer -> layer.copy(
                fillType = FillType.COLOR,
                color = pickedColor
            )
            is BezierLayer -> layer.copy(
                fillType = FillType.COLOR,
                color = pickedColor,
                stroke = layer.stroke.copy(color = pickedColor)
            )
            else -> layer
        }
    }

    fun disableLayerColor(layer: CanvasLayer): CanvasLayer {
        return when (layer) {
            is TextLayer -> layer.copy(colorEnabled = false)
            is ImageLayer -> layer.copy(colorOverlayEnabled = false)
            is ShapeLayer -> layer.copy(colorEnabled = false)
            is ArrowLayer -> layer.copy(color = 0)
            is BezierLayer -> layer.copy(color = 0)
            else -> layer
        }
    }

    fun commitDialogChoice(
        isEnabled: Boolean,
        sampledColor: Int,
        onApplyColor: (Int) -> Unit,
        onDisable: (() -> Unit)?
    ) {
        if (isEnabled) {
            onApplyColor(sampledColor)
        } else {
            onDisable?.invoke()
        }
    }
}
