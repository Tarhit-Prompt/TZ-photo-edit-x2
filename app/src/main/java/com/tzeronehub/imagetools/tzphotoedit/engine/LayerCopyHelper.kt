package com.tzeronehub.imagetools.tzphotoedit.engine

import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer

object LayerCopyHelper {

    fun duplicateAsUnlocked(
        source: CanvasLayer,
        newId: String,
        offsetX: Float,
        offsetY: Float,
        maxCenterX: Float? = null,
        maxCenterY: Float? = null
    ): CanvasLayer {
        val rawX = source.x + offsetX
        val rawY = source.y + offsetY
        val nextX = if (maxCenterX != null) rawX.coerceAtMost(maxCenterX) else rawX
        val nextY = if (maxCenterY != null) rawY.coerceAtMost(maxCenterY) else rawY
        return source.copyBase(
            id = newId,
            name = "${source.name} Copy",
            x = nextX,
            y = nextY,
            locked = false
        )
    }
}
