package com.tzeronehub.imagetools.tzphotoedit.engine

import com.tzeronehub.imagetools.tzphotoedit.model.ArtboardState
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.LayerGroup
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure JVM-testable geometric and state helpers for:
 * - Drag-to-Select marquee intersection with rotated canvas layers
 * - Multi-artboard workspace bounds, layout placement, hit-testing, and contained-layer motion
 * - Compact normalized SVG-like path command encoding/parsing for custom boolean vector shapes
 */
object MultiSelectAndArtboardMath {

    data class BoundsRect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val width: Float get() = (right - left).coerceAtLeast(0f)
        val height: Float get() = (bottom - top).coerceAtLeast(0f)
        val centerX: Float get() = (left + right) / 2f
        val centerY: Float get() = (top + bottom) / 2f

        fun intersects(other: BoundsRect): Boolean {
            return left <= other.right && right >= other.left &&
                top <= other.bottom && bottom >= other.top
        }

        fun containsPoint(px: Float, py: Float): Boolean {
            return px in left..right && py in top..bottom
        }
    }

    sealed class PathToken {
        data class MoveTo(val x: Float, val y: Float) : PathToken()
        data class LineTo(val x: Float, val y: Float) : PathToken()
        data class QuadTo(val cx: Float, val cy: Float, val x: Float, val y: Float) : PathToken()
        data class CubicTo(val c1x: Float, val c1y: Float, val c2x: Float, val c2y: Float, val x: Float, val y: Float) : PathToken()
        object Close : PathToken()
    }

    fun computeLayerAabb(layer: CanvasLayer): BoundsRect {
        val hw = max(layer.width, 1f) / 2f
        val hh = max(layer.height, 1f) / 2f
        val rad = layer.rotation * (PI.toFloat() / 180f)
        val c = abs(cos(rad))
        val s = abs(sin(rad))
        val ex = hw * c + hh * s
        val ey = hw * s + hh * c
        return BoundsRect(
            left = layer.x - ex,
            top = layer.y - ey,
            right = layer.x + ex,
            bottom = layer.y + ey
        )
    }

    fun selectIntersectingLayers(
        layers: List<CanvasLayer>,
        marqueeLeft: Float,
        marqueeTop: Float,
        marqueeRight: Float,
        marqueeBottom: Float
    ): LinkedHashSet<String> {
        val norm = BoundsRect(
            left = min(marqueeLeft, marqueeRight),
            top = min(marqueeTop, marqueeBottom),
            right = max(marqueeLeft, marqueeRight),
            bottom = max(marqueeTop, marqueeBottom)
        )
        val hit = LinkedHashSet<String>()
        for (layer in layers) {
            if (layer.hidden || layer.locked) continue
            if (computeLayerAabb(layer).intersects(norm)) {
                hit.add(layer.id)
            }
        }
        return hit
    }

    fun computeLayersUnionBounds(layers: List<CanvasLayer>): BoundsRect? {
        if (layers.isEmpty()) return null
        var minL = Float.POSITIVE_INFINITY
        var minT = Float.POSITIVE_INFINITY
        var maxR = Float.NEGATIVE_INFINITY
        var maxB = Float.NEGATIVE_INFINITY
        for (l in layers) {
            val b = computeLayerAabb(l)
            if (b.left < minL) minL = b.left
            if (b.top < minT) minT = b.top
            if (b.right > maxR) maxR = b.right
            if (b.bottom > maxB) maxB = b.bottom
        }
        return BoundsRect(minL, minT, maxR, maxB)
    }

    fun computeNextArtboardOrigin(
        existing: List<ArtboardState>,
        newWidth: Int,
        newHeight: Int,
        gap: Float = 120f
    ): Pair<Float, Float> {
        if (existing.isEmpty()) return 0f to 0f
        // Place neatly to the right of the rightmost artboard aligned with its top, or wrap every 4 artboards
        val cols = 4
        if (existing.size % cols == 0) {
            val minX = existing.minOf { it.x }
            val maxBottom = existing.maxOf { it.y + it.height }
            return minX to (maxBottom + gap)
        }
        val rowStartIdx = (existing.size / cols) * cols
        val rowItems = existing.subList(rowStartIdx, existing.size)
        val rightEdge = rowItems.maxOf { it.x + it.width }
        val baseY = rowItems.first().y
        return (rightEdge + gap) to baseY
    }

    fun findArtboardAt(artboards: List<ArtboardState>, worldX: Float, worldY: Float): ArtboardState? {
        // Iterate from last to first so newer/top artboards win if overlapping
        for (i in artboards.indices.reversed()) {
            val ab = artboards[i]
            if (worldX >= ab.x && worldX <= ab.x + ab.width &&
                worldY >= ab.y && worldY <= ab.y + ab.height
            ) {
                return ab
            }
        }
        return null
    }

    fun findArtboardTitleAt(
        titleRects: List<Pair<String, BoundsRect>>,
        x: Float,
        y: Float,
        padPx: Float = 0f
    ): String? {
        for (i in titleRects.indices.reversed()) {
            val (id, r) = titleRects[i]
            if (x >= r.left - padPx && x <= r.right + padPx &&
                y >= r.top - padPx && y <= r.bottom + padPx
            ) {
                return id
            }
        }
        return null
    }

    data class PopupOffset(val x: Float, val y: Float)

    /**
     * Positions a floating action bar (Copy / Delete) horizontally centered over the selected
     * element's top edge, clamping cleanly within the viewport and falling back below the element
     * only if placing it above would clip off the top edge.
     */
    fun computeAboveElementPopupPosition(
        elementBounds: BoundsRect,
        popupWidth: Float,
        popupHeight: Float,
        viewportWidth: Float,
        viewportHeight: Float,
        gapPx: Float,
        edgeMarginPx: Float
    ): PopupOffset {
        val maxX = max(edgeMarginPx, viewportWidth - popupWidth - edgeMarginPx)
        val x = (elementBounds.centerX - popupWidth * 0.5f).coerceIn(edgeMarginPx, maxX)
        val aboveY = elementBounds.top - popupHeight - gapPx
        val belowY = elementBounds.bottom + gapPx
        val maxY = max(edgeMarginPx, viewportHeight - popupHeight - edgeMarginPx)
        val y = when {
            aboveY >= edgeMarginPx -> aboveY.coerceAtMost(maxY)
            belowY + popupHeight <= viewportHeight - edgeMarginPx -> belowY.coerceAtLeast(edgeMarginPx)
            else -> edgeMarginPx
        }
        return PopupOffset(x = x, y = y)
    }

    enum class ArtboardResizeCorner {
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_LEFT,
        BOTTOM_RIGHT,
        LEFT,
        TOP,
        RIGHT,
        BOTTOM
    }

    data class ArtboardBoundsResult(
        val x: Float,
        val y: Float,
        val width: Int,
        val height: Int
    )

    fun hitTestArtboardCorner(
        artboard: ArtboardState,
        worldX: Float,
        worldY: Float,
        hitRadius: Float
    ): ArtboardResizeCorner? {
        val left = artboard.x
        val top = artboard.y
        val right = artboard.x + artboard.width
        val bottom = artboard.y + artboard.height
        val midX = (left + right) * 0.5f
        val midY = (top + bottom) * 0.5f
        val corners = arrayOf(
            ArtboardResizeCorner.TOP_LEFT to (left to top),
            ArtboardResizeCorner.TOP_RIGHT to (right to top),
            ArtboardResizeCorner.BOTTOM_LEFT to (left to bottom),
            ArtboardResizeCorner.BOTTOM_RIGHT to (right to bottom)
        )
        var bestCorner: ArtboardResizeCorner? = null
        var bestDistSq = hitRadius * hitRadius
        for ((corner, pt) in corners) {
            val dx = worldX - pt.first
            val dy = worldY - pt.second
            val dSq = dx * dx + dy * dy
            if (dSq <= bestDistSq) {
                bestDistSq = dSq
                bestCorner = corner
            }
        }
        if (bestCorner != null) return bestCorner

        val pillHalfLen = hitRadius * 1.45f
        var bestEdge: ArtboardResizeCorner? = null
        var bestEdgeDistSq = Float.POSITIVE_INFINITY
        val edgeChecks = arrayOf(
            Triple(ArtboardResizeCorner.TOP, midX to top, true),
            Triple(ArtboardResizeCorner.BOTTOM, midX to bottom, true),
            Triple(ArtboardResizeCorner.LEFT, left to midY, false),
            Triple(ArtboardResizeCorner.RIGHT, right to midY, false)
        )
        for ((edge, pt, horizontal) in edgeChecks) {
            val dx = kotlin.math.abs(worldX - pt.first)
            val dy = kotlin.math.abs(worldY - pt.second)
            val hit = if (horizontal) {
                dx <= pillHalfLen && dy <= hitRadius
            } else {
                dx <= hitRadius && dy <= pillHalfLen
            }
            if (hit) {
                val dSq = dx * dx + dy * dy
                if (dSq < bestEdgeDistSq) {
                    bestEdgeDistSq = dSq
                    bestEdge = edge
                }
            }
        }
        return bestEdge
    }

    fun resizeArtboardBounds(
        origX: Float,
        origY: Float,
        origW: Int,
        origH: Int,
        corner: ArtboardResizeCorner,
        worldX: Float,
        worldY: Float,
        minSize: Int = 64,
        maxSize: Int = 8192
    ): ArtboardBoundsResult {
        val origRight = origX + origW
        val origBottom = origY + origH
        val minF = minSize.toFloat()
        val maxF = maxSize.toFloat()
        val left: Float
        val top: Float
        val right: Float
        val bottom: Float
        when (corner) {
            ArtboardResizeCorner.TOP_LEFT -> {
                right = origRight
                bottom = origBottom
                left = worldX.coerceIn(origRight - maxF, origRight - minF)
                top = worldY.coerceIn(origBottom - maxF, origBottom - minF)
            }
            ArtboardResizeCorner.TOP_RIGHT -> {
                left = origX
                bottom = origBottom
                right = worldX.coerceIn(origX + minF, origX + maxF)
                top = worldY.coerceIn(origBottom - maxF, origBottom - minF)
            }
            ArtboardResizeCorner.BOTTOM_LEFT -> {
                right = origRight
                top = origY
                left = worldX.coerceIn(origRight - maxF, origRight - minF)
                bottom = worldY.coerceIn(origY + minF, origY + maxF)
            }
            ArtboardResizeCorner.BOTTOM_RIGHT -> {
                left = origX
                top = origY
                right = worldX.coerceIn(origX + minF, origX + maxF)
                bottom = worldY.coerceIn(origY + minF, origY + maxF)
            }
            ArtboardResizeCorner.LEFT -> {
                right = origRight
                top = origY
                bottom = origBottom
                left = worldX.coerceIn(origRight - maxF, origRight - minF)
            }
            ArtboardResizeCorner.RIGHT -> {
                left = origX
                top = origY
                bottom = origBottom
                right = worldX.coerceIn(origX + minF, origX + maxF)
            }
            ArtboardResizeCorner.TOP -> {
                left = origX
                right = origRight
                bottom = origBottom
                top = worldY.coerceIn(origBottom - maxF, origBottom - minF)
            }
            ArtboardResizeCorner.BOTTOM -> {
                left = origX
                right = origRight
                top = origY
                bottom = worldY.coerceIn(origY + minF, origY + maxF)
            }
        }
        val newW = kotlin.math.round(right - left).toInt().coerceIn(minSize, maxSize)
        val newH = kotlin.math.round(bottom - top).toInt().coerceIn(minSize, maxSize)
        val finalX = when (corner) {
            ArtboardResizeCorner.TOP_LEFT,
            ArtboardResizeCorner.BOTTOM_LEFT,
            ArtboardResizeCorner.LEFT -> origRight - newW
            else -> origX
        }
        val finalY = when (corner) {
            ArtboardResizeCorner.TOP_LEFT,
            ArtboardResizeCorner.TOP_RIGHT,
            ArtboardResizeCorner.TOP -> origBottom - newH
            else -> origY
        }
        return ArtboardBoundsResult(x = finalX, y = finalY, width = newW, height = newH)
    }

    fun findContainedLayerIds(artboard: ArtboardState, layers: List<CanvasLayer>): Set<String> {
        val abRect = BoundsRect(
            artboard.x,
            artboard.y,
            artboard.x + artboard.width,
            artboard.y + artboard.height
        )
        val ids = HashSet<String>()
        for (layer in layers) {
            if (abRect.containsPoint(layer.x, layer.y)) {
                ids.add(layer.id)
            }
        }
        return ids
    }

    fun formatPathCommands(tokens: List<PathToken>): String {
        val sb = StringBuilder(tokens.size * 18)
        for (i in tokens.indices) {
            if (i > 0) sb.append(' ')
            when (val t = tokens[i]) {
                is PathToken.MoveTo -> sb.append("M ").append(fmt(t.x)).append(' ').append(fmt(t.y))
                is PathToken.LineTo -> sb.append("L ").append(fmt(t.x)).append(' ').append(fmt(t.y))
                is PathToken.QuadTo -> sb.append("Q ")
                    .append(fmt(t.cx)).append(' ').append(fmt(t.cy)).append(' ')
                    .append(fmt(t.x)).append(' ').append(fmt(t.y))
                is PathToken.CubicTo -> sb.append("C ")
                    .append(fmt(t.c1x)).append(' ').append(fmt(t.c1y)).append(' ')
                    .append(fmt(t.c2x)).append(' ').append(fmt(t.c2y)).append(' ')
                    .append(fmt(t.x)).append(' ').append(fmt(t.y))
                PathToken.Close -> sb.append('Z')
            }
        }
        return sb.toString()
    }

    fun parsePathCommands(commands: String): List<PathToken> {
        if (commands.isBlank()) return emptyList()
        val parts = commands.trim().split(Regex("\\s+"))
        val out = ArrayList<PathToken>(parts.size / 3)
        var i = 0
        while (i < parts.size) {
            when (parts[i]) {
                "M" -> if (i + 2 < parts.size) {
                    val x = parts[i + 1].toFloatOrNull()
                    val y = parts[i + 2].toFloatOrNull()
                    if (x != null && y != null) out.add(PathToken.MoveTo(x, y))
                    i += 3
                } else i++
                "L" -> if (i + 2 < parts.size) {
                    val x = parts[i + 1].toFloatOrNull()
                    val y = parts[i + 2].toFloatOrNull()
                    if (x != null && y != null) out.add(PathToken.LineTo(x, y))
                    i += 3
                } else i++
                "Q" -> if (i + 4 < parts.size) {
                    val cx = parts[i + 1].toFloatOrNull()
                    val cy = parts[i + 2].toFloatOrNull()
                    val x = parts[i + 3].toFloatOrNull()
                    val y = parts[i + 4].toFloatOrNull()
                    if (cx != null && cy != null && x != null && y != null) {
                        out.add(PathToken.QuadTo(cx, cy, x, y))
                    }
                    i += 5
                } else i++
                "C" -> if (i + 6 < parts.size) {
                    val c1x = parts[i + 1].toFloatOrNull()
                    val c1y = parts[i + 2].toFloatOrNull()
                    val c2x = parts[i + 3].toFloatOrNull()
                    val c2y = parts[i + 4].toFloatOrNull()
                    val x = parts[i + 5].toFloatOrNull()
                    val y = parts[i + 6].toFloatOrNull()
                    if (c1x != null && c1y != null && c2x != null && c2y != null && x != null && y != null) {
                        out.add(PathToken.CubicTo(c1x, c1y, c2x, c2y, x, y))
                    }
                    i += 7
                } else i++
                "Z" -> {
                    out.add(PathToken.Close)
                    i++
                }
                else -> i++
            }
        }
        return out
    }

    private fun fmt(v: Float): String {
        val rounded = (v * 100000f).toInt() / 100000f
        return rounded.toString()
    }

    fun computeWorkspaceBounds(project: ProjectState): BoundsRect {
        val absList = project.effectiveArtboards()
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (ab in absList) {
            if (ab.x < minX) minX = ab.x
            if (ab.y < minY) minY = ab.y
            if (ab.x + ab.width > maxX) maxX = ab.x + ab.width
            if (ab.y + ab.height > maxY) maxY = ab.y + ab.height
        }
        if (!minX.isFinite()) return BoundsRect(0f, 0f, project.width.toFloat(), project.height.toFloat())
        return BoundsRect(minX, minY, maxX, maxY)
    }

    // =========================================================================
    // Photoshop-Style Multi-Selection Group Scale (Fixed Aspect) & Rotation
    // =========================================================================

    data class LayerOriginSnapshot(
        val id: String,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val rotation: Float,
        val fontSize: Float
    )

    data class GroupScaledPose(
        val id: String,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val fontSize: Float
    )

    data class GroupRotatedPose(
        val id: String,
        val x: Float,
        val y: Float,
        val rotation: Float
    )

    fun computeGroupScaleTransform(
        origins: List<LayerOriginSnapshot>,
        anchorX: Float,
        anchorY: Float,
        scaleFactor: Float
    ): Map<String, GroupScaledPose> =
        computeGroupAxisScaleTransform(origins, anchorX, anchorY, scaleFactor, scaleFactor)

    fun computeGroupAxisScaleTransform(
        origins: List<LayerOriginSnapshot>,
        anchorX: Float,
        anchorY: Float,
        scaleX: Float,
        scaleY: Float
    ): Map<String, GroupScaledPose> {
        val sx = scaleX.coerceIn(0.12f, 10f)
        val sy = scaleY.coerceIn(0.12f, 10f)
        val uniformScale = abs(sx - sy) <= 0.0005f
        val out = LinkedHashMap<String, GroupScaledPose>(origins.size)
        for (orig in origins) {
            val nx = anchorX + (orig.x - anchorX) * sx
            val ny = anchorY + (orig.y - anchorY) * sy
            val nw = (orig.width * sx).coerceAtLeast(16f)
            val nh = (orig.height * sy).coerceAtLeast(16f)
            val nfs = if (orig.fontSize > 0f && uniformScale) {
                (orig.fontSize * sx).coerceIn(10f, 520f)
            } else {
                orig.fontSize
            }
            out[orig.id] = GroupScaledPose(orig.id, nx, ny, nw, nh, nfs)
        }
        return out
    }

    fun computeGroupRotateTransform(
        origins: List<LayerOriginSnapshot>,
        pivotX: Float,
        pivotY: Float,
        deltaDeg: Float
    ): Map<String, GroupRotatedPose> {
        val rad = deltaDeg * PI / 180.0
        val cs = cos(rad).toFloat()
        val sn = sin(rad).toFloat()
        val out = LinkedHashMap<String, GroupRotatedPose>(origins.size)
        for (orig in origins) {
            val dx = orig.x - pivotX
            val dy = orig.y - pivotY
            val nx = pivotX + dx * cs - dy * sn
            val ny = pivotY + dx * sn + dy * cs
            var rot = orig.rotation + deltaDeg
            while (rot > 180f) rot -= 360f
            while (rot < -180f) rot += 360f
            out[orig.id] = GroupRotatedPose(orig.id, nx, ny, rot)
        }
        return out
    }

    // =========================================================================
    // Artboard Snap & Figma-Style Layout Frames
    // =========================================================================

    data class ArtboardSnapResult(
        val snappedX: Float,
        val snappedY: Float,
        val guideX: Float?,
        val guideY: Float?
    )

    fun computeArtboardSnapDelta(
        draggedId: String,
        rawX: Float,
        rawY: Float,
        draggedW: Int,
        draggedH: Int,
        allArtboards: List<ArtboardState>,
        thresholdWorld: Float = 24f
    ): ArtboardSnapResult {
        val w = draggedW.toFloat()
        val h = draggedH.toFloat()
        val rawCx = rawX + w * 0.5f
        val rawR = rawX + w
        val rawCy = rawY + h * 0.5f
        val rawB = rawY + h

        var bestDx = 0f
        var bestDistX = thresholdWorld
        var guideX: Float? = null

        var bestDy = 0f
        var bestDistY = thresholdWorld
        var guideY: Float? = null

        for (other in allArtboards) {
            if (other.id == draggedId) continue
            val oL = other.x
            val oCx = other.x + other.width * 0.5f
            val oR = other.x + other.width
            val oT = other.y
            val oCy = other.y + other.height * 0.5f
            val oB = other.y + other.height

            val candXTargets = floatArrayOf(oL, oCx, oR)
            val candXSrcs = floatArrayOf(rawX, rawCx, rawR)
            for (t in candXTargets) {
                for (s in candXSrcs) {
                    val d = t - s
                    if (abs(d) < abs(bestDistX)) {
                        bestDistX = abs(d)
                        bestDx = d
                        guideX = t
                    }
                }
            }

            val candYTargets = floatArrayOf(oT, oCy, oB)
            val candYSrcs = floatArrayOf(rawY, rawCy, rawB)
            for (t in candYTargets) {
                for (s in candYSrcs) {
                    val d = t - s
                    if (abs(d) < abs(bestDistY)) {
                        bestDistY = abs(d)
                        bestDy = d
                        guideY = t
                    }
                }
            }
        }
        return ArtboardSnapResult(
            snappedX = rawX + bestDx,
            snappedY = rawY + bestDy,
            guideX = guideX,
            guideY = guideY
        )
    }

    data class ArtboardResizeSnapResult(
        val x: Float,
        val y: Float,
        val width: Int,
        val height: Int,
        val guideX: Float?,
        val guideY: Float?,
        val matchedWidth: Boolean,
        val matchedHeight: Boolean
    )

    /**
     * Snaps an active artboard corner resize against sibling artboard edges/centers AND sibling
     * artboard dimensions (width/height matching), working identically when growing or shrinking.
     */
    fun computeArtboardResizeSnap(
        resizedId: String,
        origX: Float,
        origY: Float,
        origW: Int,
        origH: Int,
        corner: ArtboardResizeCorner,
        worldX: Float,
        worldY: Float,
        allArtboards: List<ArtboardState>,
        thresholdWorld: Float = 24f,
        minSize: Int = 64
    ): ArtboardResizeSnapResult {
        val raw = resizeArtboardBounds(origX, origY, origW, origH, corner, worldX, worldY, minSize)
        if (allArtboards.size <= 1) {
            return ArtboardResizeSnapResult(raw.x, raw.y, raw.width, raw.height, null, null, false, false)
        }

        val anchorLeft = origX
        val anchorTop = origY
        val anchorRight = origX + origW.toFloat()
        val anchorBottom = origY + origH.toFloat()

        val resizeX = corner != ArtboardResizeCorner.TOP && corner != ArtboardResizeCorner.BOTTOM
        val resizeY = corner != ArtboardResizeCorner.LEFT && corner != ArtboardResizeCorner.RIGHT
        val dragLeftSide = corner == ArtboardResizeCorner.TOP_LEFT ||
            corner == ArtboardResizeCorner.BOTTOM_LEFT ||
            corner == ArtboardResizeCorner.LEFT
        val dragTopSide = corner == ArtboardResizeCorner.TOP_LEFT ||
            corner == ArtboardResizeCorner.TOP_RIGHT ||
            corner == ArtboardResizeCorner.TOP

        val rawEdgeX = if (dragLeftSide) raw.x else (raw.x + raw.width.toFloat())
        val rawEdgeY = if (dragTopSide) raw.y else (raw.y + raw.height.toFloat())

        var bestEdgeX = rawEdgeX
        var bestDistX = thresholdWorld
        var guideX: Float? = null
        var matchedW = false

        var bestEdgeY = rawEdgeY
        var bestDistY = thresholdWorld
        var guideY: Float? = null
        var matchedH = false

        for (other in allArtboards) {
            if (other.id == resizedId) continue
            val oL = other.x
            val oCx = other.x + other.width * 0.5f
            val oR = other.x + other.width
            val oT = other.y
            val oCy = other.y + other.height * 0.5f
            val oB = other.y + other.height

            if (resizeX) {
                // Edge/center X alignment
                for (tx in floatArrayOf(oL, oCx, oR)) {
                    val candW = if (dragLeftSide) (anchorRight - tx) else (tx - anchorLeft)
                    if (candW < minSize || candW > 8192f) continue
                    val d = abs(tx - rawEdgeX)
                    if (d < bestDistX) {
                        bestDistX = d
                        bestEdgeX = tx
                        guideX = tx
                        matchedW = false
                    }
                }
                // Sibling width matching (growing or shrinking)
                val widthMatchEdgeX = if (dragLeftSide) (anchorRight - other.width) else (anchorLeft + other.width)
                val widthMatchDist = abs(widthMatchEdgeX - rawEdgeX)
                if (other.width in minSize..8192 && widthMatchDist <= bestDistX) {
                    bestDistX = widthMatchDist
                    bestEdgeX = widthMatchEdgeX
                    guideX = widthMatchEdgeX
                    matchedW = true
                }
            }

            if (resizeY) {
                // Edge/center Y alignment
                for (ty in floatArrayOf(oT, oCy, oB)) {
                    val candH = if (dragTopSide) (anchorBottom - ty) else (ty - anchorTop)
                    if (candH < minSize || candH > 8192f) continue
                    val d = abs(ty - rawEdgeY)
                    if (d < bestDistY) {
                        bestDistY = d
                        bestEdgeY = ty
                        guideY = ty
                        matchedH = false
                    }
                }
                // Sibling height matching (growing or shrinking)
                val heightMatchEdgeY = if (dragTopSide) (anchorBottom - other.height) else (anchorTop + other.height)
                val heightMatchDist = abs(heightMatchEdgeY - rawEdgeY)
                if (other.height in minSize..8192 && heightMatchDist <= bestDistY) {
                    bestDistY = heightMatchDist
                    bestEdgeY = heightMatchEdgeY
                    guideY = heightMatchEdgeY
                    matchedH = true
                }
            }
        }

        val finalW = if (!resizeX) {
            origW
        } else if (dragLeftSide) {
            (anchorRight - bestEdgeX).roundToInt().coerceIn(minSize, 8192)
        } else {
            (bestEdgeX - anchorLeft).roundToInt().coerceIn(minSize, 8192)
        }
        val finalH = if (!resizeY) {
            origH
        } else if (dragTopSide) {
            (anchorBottom - bestEdgeY).roundToInt().coerceIn(minSize, 8192)
        } else {
            (bestEdgeY - anchorTop).roundToInt().coerceIn(minSize, 8192)
        }
        val finalX = if (resizeX && dragLeftSide) anchorRight - finalW.toFloat() else anchorLeft
        val finalY = if (resizeY && dragTopSide) anchorBottom - finalH.toFloat() else anchorTop

        return ArtboardResizeSnapResult(
            x = finalX,
            y = finalY,
            width = finalW,
            height = finalH,
            guideX = guideX,
            guideY = guideY,
            matchedWidth = matchedW,
            matchedHeight = matchedH
        )
    }

    // =========================================================================
    // Photoshop / Illustrator-Style Layer Grouping, Folders & Hierarchy Helpers
    // =========================================================================

    enum class GroupTreePos {
        NONE,
        SINGLE,
        TOP,
        MIDDLE,
        BOTTOM
    }

    sealed class LayerDrawerNode {
        abstract val rowId: String
        abstract val depth: Int

        data class GroupNode(
            val group: LayerGroup,
            override val depth: Int,
            val layerCount: Int,
            val effectivelyHidden: Boolean,
            val effectivelyLocked: Boolean,
            val hasChildren: Boolean
        ) : LayerDrawerNode() {
            override val rowId: String = "grp:${group.id}"
        }

        data class LayerNode(
            val layer: CanvasLayer,
            override val depth: Int,
            val effectivelyHidden: Boolean,
            val effectivelyLocked: Boolean,
            val visualGroupId: String? = null,
            val visualGroupName: String? = null,
            val groupLinkPos: GroupTreePos = GroupTreePos.NONE,
            val groupDepth: Int = 0,
            val groupMemberCount: Int = 0
        ) : LayerDrawerNode() {
            override val rowId: String = "lyr:${layer.id}"
        }
    }

    /**
     * Removes any Folder or Group container that contains no layers (and no non-empty child containers),
     * and cleans up dangling `groupId` / `parentGroupId` references.
     */
    fun pruneEmptyFolders(project: ProjectState): ProjectState {
        if (project.layerGroups.isEmpty()) {
            val cleanLayers = if (project.layers.any { it.groupId != null }) {
                project.layers.map { if (it.groupId != null) it.copyBase(groupId = null) else it }
            } else {
                project.layers
            }
            return if (cleanLayers === project.layers) project else project.copy(layers = cleanLayers)
        }

        val remainingGroups = project.layerGroups.toMutableList()
        var changed = true
        while (changed) {
            changed = false
            val validIds = remainingGroups.mapTo(HashSet()) { it.id }
            val nonEmpty = HashSet<String>()
            for (l in project.layers) {
                val gid = l.groupId
                if (gid != null && gid in validIds) {
                    nonEmpty.add(gid)
                }
            }
            for (g in remainingGroups) {
                val pid = g.parentGroupId
                if (pid != null && pid in validIds && pid != g.id) {
                    nonEmpty.add(pid)
                }
            }
            val iter = remainingGroups.iterator()
            while (iter.hasNext()) {
                val g = iter.next()
                if (g.id !in nonEmpty) {
                    iter.remove()
                    changed = true
                }
            }
        }

        val survivingIds = remainingGroups.mapTo(HashSet()) { it.id }
        val normalizedGroups = remainingGroups.map { g ->
            val cleanParent = g.parentGroupId?.takeIf { it in survivingIds && it != g.id }
            if (cleanParent == g.parentGroupId) g else g.copy(parentGroupId = cleanParent)
        }
        val normalizedLayers = project.layers.map { l ->
            val cleanGid = l.groupId?.takeIf { it in survivingIds }
            if (cleanGid == l.groupId) l else l.copyBase(groupId = cleanGid)
        }
        return if (normalizedGroups == project.layerGroups && normalizedLayers == project.layers) {
            project
        } else {
            project.copy(layers = normalizedLayers, layerGroups = normalizedGroups)
        }
    }

    /**
     * Builds the top-to-bottom (front-to-back) flat list for the Layers Drawer:
     * - `LayerContainerKind.FOLDER`: collapsible parent-child folder header rows (`GroupNode`) with indented children.
     * - `LayerContainerKind.GROUP`: NO folder header row; layers link cleanly inline via tree connectors (`groupLinkPos`).
     */
    fun buildLayerDrawerNodes(project: ProjectState): List<LayerDrawerNode> {
        val gMap = project.groupMap()
        if (project.layerGroups.isEmpty()) {
            return project.layers.asReversed().map { layer ->
                LayerDrawerNode.LayerNode(
                    layer = layer,
                    depth = 0,
                    effectivelyHidden = layer.hidden,
                    effectivelyLocked = layer.locked
                )
            }
        }

        val zIndexByLayer = HashMap<String, Int>(project.layers.size)
        project.layers.forEachIndexed { idx, l -> zIndexByLayer[l.id] = idx }

        val validGroupIds = gMap.keys
        val childGroupsByParent = HashMap<String?, MutableList<LayerGroup>>()
        for (g in project.layerGroups) {
            val parentKey = g.parentGroupId?.takeIf { it in validGroupIds && it != g.id }
            childGroupsByParent.getOrPut(parentKey) { ArrayList() }.add(g)
        }
        val childLayersByParent = HashMap<String?, MutableList<CanvasLayer>>()
        for (l in project.layers) {
            val gKey = l.groupId?.takeIf { it in validGroupIds }
            childLayersByParent.getOrPut(gKey) { ArrayList() }.add(l)
        }

        val maxZCache = HashMap<String, Int>()
        val countCache = HashMap<String, Int>()
        fun computeGroupStats(groupId: String, visiting: MutableSet<String>): Pair<Int, Int> {
            maxZCache[groupId]?.let { mz ->
                return mz to (countCache[groupId] ?: 0)
            }
            if (!visiting.add(groupId)) return -1 to 0
            var maxZ = -1
            var count = 0
            for (l in childLayersByParent[groupId].orEmpty()) {
                val z = zIndexByLayer[l.id] ?: -1
                if (z > maxZ) maxZ = z
                count++
            }
            for (cg in childGroupsByParent[groupId].orEmpty()) {
                val (cz, cc) = computeGroupStats(cg.id, visiting)
                if (cz > maxZ) maxZ = cz
                count += cc
            }
            visiting.remove(groupId)
            val resolvedZ = if (maxZ < 0) -1 else maxZ
            maxZCache[groupId] = resolvedZ
            countCache[groupId] = count
            return resolvedZ to count
        }

        for (g in project.layerGroups) {
            computeGroupStats(g.id, HashSet())
        }

        val rawOut = ArrayList<LayerDrawerNode>(project.layers.size + project.layerGroups.size)

        fun collectInlineGroupMembers(
            groupId: String,
            folderDepth: Int,
            activeVisualGroup: LayerGroup,
            groupDepth: Int,
            visitedGroups: MutableSet<String>,
            collector: MutableList<LayerDrawerNode.LayerNode>
        ) {
            if (!visitedGroups.add(groupId)) return
            val subGroups = childGroupsByParent[groupId].orEmpty()
            val subLayers = childLayersByParent[groupId].orEmpty()
            val entries = ArrayList<Pair<Int, Any>>(subGroups.size + subLayers.size)
            for (g in subGroups) {
                entries.add((maxZCache[g.id] ?: -1) to g)
            }
            for (l in subLayers) {
                entries.add((zIndexByLayer[l.id] ?: 0) to l)
            }
            entries.sortByDescending { it.first }

            for ((_, item) in entries) {
                when (item) {
                    is LayerGroup -> {
                        if (item.kind == com.tzeronehub.imagetools.tzphotoedit.model.LayerContainerKind.FOLDER) {
                            // A folder nested directly inside a group still renders as a folder subtree
                            val count = countCache[item.id] ?: 0
                            if (count > 0) {
                                // Emit any accumulated inline siblings before nested folder if needed
                                rawOut.addAll(collector)
                                collector.clear()
                                val hasChildren = !childGroupsByParent[item.id].isNullOrEmpty() ||
                                    !childLayersByParent[item.id].isNullOrEmpty()
                                rawOut.add(
                                    LayerDrawerNode.GroupNode(
                                        group = item,
                                        depth = folderDepth,
                                        layerCount = count,
                                        effectivelyHidden = project.isGroupEffectivelyHidden(item.id, gMap),
                                        effectivelyLocked = project.isGroupEffectivelyLocked(item.id, gMap),
                                        hasChildren = hasChildren
                                    )
                                )
                                if (item.expanded) {
                                    // Recurse as folder
                                    fun emitFolderChild(pid: String, fDepth: Int) {
                                        val cgs = childGroupsByParent[pid].orEmpty()
                                        val cls = childLayersByParent[pid].orEmpty()
                                        val es = ArrayList<Pair<Int, Any>>(cgs.size + cls.size)
                                        for (cg in cgs) es.add((maxZCache[cg.id] ?: -1) to cg)
                                        for (cl in cls) es.add((zIndexByLayer[cl.id] ?: 0) to cl)
                                        es.sortByDescending { it.first }
                                        for ((_, sub) in es) {
                                            when (sub) {
                                                is LayerGroup -> if (sub.kind == com.tzeronehub.imagetools.tzphotoedit.model.LayerContainerKind.GROUP) {
                                                    val subCol = ArrayList<LayerDrawerNode.LayerNode>()
                                                    collectInlineGroupMembers(sub.id, fDepth, sub, 1, visitedGroups, subCol)
                                                    rawOut.addAll(subCol)
                                                } else if (visitedGroups.add(sub.id)) {
                                                    val scnt = countCache[sub.id] ?: 0
                                                    if (scnt > 0) {
                                                        rawOut.add(
                                                            LayerDrawerNode.GroupNode(
                                                                group = sub,
                                                                depth = fDepth,
                                                                layerCount = scnt,
                                                                effectivelyHidden = project.isGroupEffectivelyHidden(sub.id, gMap),
                                                                effectivelyLocked = project.isGroupEffectivelyLocked(sub.id, gMap),
                                                                hasChildren = true
                                                            )
                                                        )
                                                        if (sub.expanded) emitFolderChild(sub.id, fDepth + 1)
                                                    }
                                                }
                                                is CanvasLayer -> rawOut.add(
                                                    LayerDrawerNode.LayerNode(
                                                        layer = sub,
                                                        depth = fDepth,
                                                        effectivelyHidden = project.isLayerEffectivelyHidden(sub, gMap),
                                                        effectivelyLocked = project.isLayerEffectivelyLocked(sub, gMap)
                                                    )
                                                )
                                            }
                                        }
                                    }
                                    emitFolderChild(item.id, folderDepth + 1)
                                }
                            }
                        } else {
                            collectInlineGroupMembers(item.id, folderDepth, item, groupDepth + 1, visitedGroups, collector)
                        }
                    }
                    is CanvasLayer -> {
                        collector.add(
                            LayerDrawerNode.LayerNode(
                                layer = item,
                                depth = folderDepth,
                                effectivelyHidden = project.isLayerEffectivelyHidden(item, gMap),
                                effectivelyLocked = project.isLayerEffectivelyLocked(item, gMap),
                                visualGroupId = activeVisualGroup.id,
                                visualGroupName = activeVisualGroup.name,
                                groupDepth = groupDepth
                            )
                        )
                    }
                }
            }
        }

        fun emitChildren(parentId: String?, depth: Int, visitedGroups: MutableSet<String>) {
            val subGroups = childGroupsByParent[parentId].orEmpty()
            val subLayers = childLayersByParent[parentId].orEmpty()
            val entries = ArrayList<Pair<Int, Any>>(subGroups.size + subLayers.size)
            for (g in subGroups) {
                entries.add((maxZCache[g.id] ?: -1) to g)
            }
            for (l in subLayers) {
                entries.add((zIndexByLayer[l.id] ?: 0) to l)
            }
            entries.sortByDescending { it.first }

            for ((_, item) in entries) {
                when (item) {
                    is LayerGroup -> {
                        if (item.kind == com.tzeronehub.imagetools.tzphotoedit.model.LayerContainerKind.GROUP) {
                            val groupMembers = ArrayList<LayerDrawerNode.LayerNode>()
                            collectInlineGroupMembers(
                                groupId = item.id,
                                folderDepth = depth,
                                activeVisualGroup = item,
                                groupDepth = 1,
                                visitedGroups = visitedGroups,
                                collector = groupMembers
                            )
                            rawOut.addAll(groupMembers)
                        } else {
                            if (!visitedGroups.add(item.id)) continue
                            val count = countCache[item.id] ?: 0
                            if (count <= 0) continue
                            val hasChildren = !childGroupsByParent[item.id].isNullOrEmpty() ||
                                !childLayersByParent[item.id].isNullOrEmpty()
                            rawOut.add(
                                LayerDrawerNode.GroupNode(
                                    group = item,
                                    depth = depth,
                                    layerCount = count,
                                    effectivelyHidden = project.isGroupEffectivelyHidden(item.id, gMap),
                                    effectivelyLocked = project.isGroupEffectivelyLocked(item.id, gMap),
                                    hasChildren = hasChildren
                                )
                            )
                            if (item.expanded) {
                                emitChildren(item.id, depth + 1, visitedGroups)
                            }
                        }
                    }
                    is CanvasLayer -> {
                        rawOut.add(
                            LayerDrawerNode.LayerNode(
                                layer = item,
                                depth = depth,
                                effectivelyHidden = project.isLayerEffectivelyHidden(item, gMap),
                                effectivelyLocked = project.isLayerEffectivelyLocked(item, gMap)
                            )
                        )
                    }
                }
            }
        }

        emitChildren(parentId = null, depth = 0, visitedGroups = HashSet())

        // Compute inline TOP / MIDDLE / BOTTOM / SINGLE tree links for consecutive visualGroupId runs
        // Top ancestor visual group id determines cohesive outer connector bracket for sub-grouped words/sentences
        val out = ArrayList<LayerDrawerNode>(rawOut.size)
        var i = 0
        while (i < rawOut.size) {
            val node = rawOut[i]
            if (node !is LayerDrawerNode.LayerNode || node.visualGroupId == null) {
                out.add(node)
                i++
                continue
            }
            val runGroupId = node.visualGroupId
            var j = i + 1
            while (j < rawOut.size) {
                val next = rawOut[j]
                if (next is LayerDrawerNode.LayerNode && next.visualGroupId != null &&
                    isSameVisualCluster(runGroupId, next.visualGroupId, gMap)
                ) {
                    j++
                } else {
                    break
                }
            }
            val runLen = j - i
            for (k in i until j) {
                val m = rawOut[k] as LayerDrawerNode.LayerNode
                val linkPos = when {
                    runLen <= 1 -> GroupTreePos.SINGLE
                    k == i -> GroupTreePos.TOP
                    k == j - 1 -> GroupTreePos.BOTTOM
                    else -> GroupTreePos.MIDDLE
                }
                out.add(m.copy(groupLinkPos = linkPos, groupMemberCount = runLen))
            }
            i = j
        }
        return out
    }

    private fun isSameVisualCluster(
        groupA: String,
        groupB: String,
        gMap: Map<String, LayerGroup>
    ): Boolean {
        if (groupA == groupB) return true
        fun topVisualGroup(gid: String): String {
            var cur = gid
            val seen = HashSet<String>()
            while (seen.add(cur)) {
                val g = gMap[cur] ?: break
                val pid = g.parentGroupId ?: break
                val pg = gMap[pid] ?: break
                if (pg.kind != com.tzeronehub.imagetools.tzphotoedit.model.LayerContainerKind.GROUP) break
                cur = pid
            }
            return cur
        }
        return topVisualGroup(groupA) == topVisualGroup(groupB)
    }

    fun createEmptyFolder(
        project: ProjectState,
        groupId: String,
        groupName: String,
        parentGroupId: String? = null,
        kind: com.tzeronehub.imagetools.tzphotoedit.model.LayerContainerKind =
            com.tzeronehub.imagetools.tzphotoedit.model.LayerContainerKind.FOLDER
    ): ProjectState {
        val cleanParent = parentGroupId?.takeIf { pid -> project.layerGroups.any { it.id == pid } }
        val grp = LayerGroup(
            id = groupId,
            name = groupName.ifBlank { if (kind == com.tzeronehub.imagetools.tzphotoedit.model.LayerContainerKind.GROUP) "Group" else "Folder" },
            parentGroupId = cleanParent,
            expanded = true,
            kind = kind
        )
        return project.copy(layerGroups = project.layerGroups + grp)
    }

    fun groupLayers(
        project: ProjectState,
        layerIds: Set<String>,
        groupId: String,
        groupName: String,
        parentGroupId: String? = null,
        kind: com.tzeronehub.imagetools.tzphotoedit.model.LayerContainerKind =
            com.tzeronehub.imagetools.tzphotoedit.model.LayerContainerKind.FOLDER
    ): ProjectState {
        if (layerIds.isEmpty()) return project
        val targetIndices = project.layers.mapIndexedNotNull { idx, l -> if (l.id in layerIds) idx else null }
        if (targetIndices.isEmpty()) return project
        val cleanParent = parentGroupId?.takeIf { pid -> project.layerGroups.any { it.id == pid } }
        val newGroup = LayerGroup(
            id = groupId,
            name = groupName.ifBlank { if (kind == com.tzeronehub.imagetools.tzphotoedit.model.LayerContainerKind.GROUP) "Group" else "Folder" },
            parentGroupId = cleanParent,
            expanded = true,
            kind = kind
        )

        val topIdx = targetIndices.max()
        val beforeTopCount = project.layers.subList(0, topIdx + 1).count { it.id !in layerIds }
        val groupedMoved = project.layers.filter { it.id in layerIds }.map { it.copyBase(groupId = groupId) }
        val remaining = project.layers.filterNot { it.id in layerIds }.toMutableList()
        remaining.addAll(beforeTopCount.coerceIn(0, remaining.size), groupedMoved)
        return pruneEmptyFolders(
            project.copy(
                layers = remaining,
                layerGroups = project.layerGroups + newGroup
            )
        )
    }

    fun ungroupFolder(project: ProjectState, groupId: String): ProjectState {
        val target = project.layerGroups.firstOrNull { it.id == groupId } ?: return project
        val parentId = target.parentGroupId?.takeIf { pid -> pid != groupId && project.layerGroups.any { it.id == pid } }
        val nextLayers = project.layers.map { l ->
            if (l.groupId == groupId) l.copyBase(groupId = parentId) else l
        }
        val nextGroups = project.layerGroups.filterNot { it.id == groupId }.map { g ->
            if (g.parentGroupId == groupId) g.copy(parentGroupId = parentId) else g
        }
        return pruneEmptyFolders(project.copy(layers = nextLayers, layerGroups = nextGroups))
    }

    fun moveLayersToGroup(
        project: ProjectState,
        layerIds: Set<String>,
        targetGroupId: String?
    ): ProjectState {
        if (layerIds.isEmpty()) return project
        val resolvedTarget = targetGroupId?.takeIf { tid -> project.layerGroups.any { it.id == tid } }
        val updated = project.layers.map { l ->
            if (l.id in layerIds) l.copyBase(groupId = resolvedTarget) else l
        }
        return pruneEmptyFolders(project.copy(layers = updated))
    }

    fun moveGroupToParent(
        project: ProjectState,
        groupId: String,
        targetParentGroupId: String?
    ): ProjectState {
        if (project.layerGroups.none { it.id == groupId }) return project
        val cleanParent = targetParentGroupId?.takeIf { pid -> project.layerGroups.any { it.id == pid } }
        if (cleanParent == groupId) return project
        if (cleanParent != null && cleanParent in project.descendantGroupIds(groupId)) return project
        return pruneEmptyFolders(
            project.copy(
                layerGroups = project.layerGroups.map { g ->
                    if (g.id == groupId) g.copy(parentGroupId = cleanParent) else g
                }
            )
        )
    }

    fun deleteGroup(project: ProjectState, groupId: String, deleteContents: Boolean): ProjectState {
        if (project.layerGroups.none { it.id == groupId }) return project
        if (!deleteContents) return ungroupFolder(project, groupId)
        val dropGroupIds = project.descendantGroupIds(groupId)
        return pruneEmptyFolders(
            project.copy(
                layers = project.layers.filterNot { it.groupId != null && it.groupId in dropGroupIds },
                layerGroups = project.layerGroups.filterNot { it.id in dropGroupIds }
            )
        )
    }

    /**
     * Photoshop-style canvas tap resolution for grouped layers:
     * - If the tapped layer is ungrouped, selects it cleanly as a single layer.
     * - If the tapped layer belongs to a group tree and we haven't entered its group via double-tap/drawer,
     *   selects all unlocked visible layers of its top ancestor group so the whole group moves/transforms together.
     * - If we have entered [activeEnteredGroupId] containing the layer, selects the child layer (or immediate sub-group).
     */
    fun resolveCanvasTapSelection(
        project: ProjectState,
        tappedLayerId: String,
        activeEnteredGroupId: String?
    ): Pair<Set<String>, String?> {
        val layer = project.layers.firstOrNull { it.id == tappedLayerId } ?: return emptySet<String>() to null
        val gMap = project.groupMap()
        val rawGroupId = layer.groupId?.takeIf { it in gMap } ?: return emptySet<String>() to tappedLayerId
        val topGroupId = project.topAncestorGroupId(rawGroupId, gMap) ?: return emptySet<String>() to tappedLayerId

        if (activeEnteredGroupId != null && activeEnteredGroupId in gMap) {
            val enteredDescendants = project.descendantGroupIds(activeEnteredGroupId)
            if (rawGroupId in enteredDescendants) {
                if (rawGroupId == activeEnteredGroupId) {
                    return emptySet<String>() to tappedLayerId
                }
                // Find the immediate child group under activeEnteredGroupId containing this layer
                var sub = rawGroupId
                val seen = HashSet<String>()
                while (seen.add(sub)) {
                    val g = gMap[sub] ?: break
                    if (g.parentGroupId == activeEnteredGroupId) break
                    sub = g.parentGroupId ?: break
                }
                val subIds = project.collectLayerIdsInGroup(sub)
                    .filterTo(LinkedHashSet()) { lid ->
                        val l = project.layers.firstOrNull { it.id == lid }
                        l != null && !project.isLayerEffectivelyHidden(l, gMap) && !project.isLayerEffectivelyLocked(l, gMap)
                    }
                return if (subIds.size >= 2) subIds to null else emptySet<String>() to tappedLayerId
            }
        }

        val groupIds = project.collectLayerIdsInGroup(topGroupId)
            .filterTo(LinkedHashSet()) { lid ->
                val l = project.layers.firstOrNull { it.id == lid }
                l != null && !project.isLayerEffectivelyHidden(l, gMap) && !project.isLayerEffectivelyLocked(l, gMap)
            }
        return if (groupIds.size >= 2) {
            groupIds to null
        } else {
            emptySet<String>() to tappedLayerId
        }
    }

    enum class FigmaLayoutCategory(val label: String) {
        PHONE("Phones"),
        TABLET("Tablets"),
        DESKTOP("Desktop / PC"),
        SOCIAL_APP("Social & App"),
        MULTI_FRAME("Multi-Frame Packs")
    }

    data class FrameSpec(
        val name: String,
        val width: Int,
        val height: Int
    )

    data class FigmaLayoutPreset(
        val id: String,
        val category: FigmaLayoutCategory,
        val title: String,
        val subtitle: String,
        val frames: List<FrameSpec>
    )

    val figmaLayoutPresets: List<FigmaLayoutPreset> = listOf(
        // Phones
        FigmaLayoutPreset("ph_ip16p", FigmaLayoutCategory.PHONE, "iPhone 16 Pro", "1206 × 2622 • 9:19.5", listOf(FrameSpec("iPhone 16 Pro", 1206, 2622))),
        FigmaLayoutPreset("ph_ip16pm", FigmaLayoutCategory.PHONE, "iPhone 16 Pro Max", "1320 × 2868 • Large", listOf(FrameSpec("iPhone 16 Pro Max", 1320, 2868))),
        FigmaLayoutPreset("ph_android", FigmaLayoutCategory.PHONE, "Android / Pixel 9", "1080 × 2424 • Material 3", listOf(FrameSpec("Android Pixel 9", 1080, 2424))),
        FigmaLayoutPreset("ph_compact", FigmaLayoutCategory.PHONE, "Mobile Compact", "1080 × 1920 • 9:16", listOf(FrameSpec("Mobile HD", 1080, 1920))),
        FigmaLayoutPreset("ph_fold", FigmaLayoutCategory.PHONE, "Foldable Cover / Inner", "1812 × 2176 • Split", listOf(FrameSpec("Foldable Unfolded", 1812, 2176))),
        // Tablets
        FigmaLayoutPreset("tb_ipad11", FigmaLayoutCategory.TABLET, "iPad Pro 11\"", "1668 × 2388 • Portrait", listOf(FrameSpec("iPad Pro 11", 1668, 2388))),
        FigmaLayoutPreset("tb_ipad13", FigmaLayoutCategory.TABLET, "iPad Pro 13\"", "2064 × 2752 • Studio", listOf(FrameSpec("iPad Pro 13", 2064, 2752))),
        FigmaLayoutPreset("tb_android_land", FigmaLayoutCategory.TABLET, "Android Tablet Landscape", "2560 × 1600 • 16:10", listOf(FrameSpec("Tablet Landscape", 2560, 1600))),
        FigmaLayoutPreset("tb_mini", FigmaLayoutCategory.TABLET, "iPad Mini", "1488 × 2266 • Compact", listOf(FrameSpec("iPad Mini", 1488, 2266))),
        // Desktop / PC Screens
        FigmaLayoutPreset("dk_1440", FigmaLayoutCategory.DESKTOP, "Desktop 1440", "1440 × 900 • Standard", listOf(FrameSpec("Desktop 1440", 1440, 900))),
        FigmaLayoutPreset("dk_mbp16", FigmaLayoutCategory.DESKTOP, "MacBook Pro 16\"", "1728 × 1117 • Retina", listOf(FrameSpec("MacBook Pro 16", 1728, 1117))),
        FigmaLayoutPreset("dk_fhd", FigmaLayoutCategory.DESKTOP, "PC Monitor Full HD", "1920 × 1080 • 16:9", listOf(FrameSpec("Desktop 1080p", 1920, 1080))),
        FigmaLayoutPreset("dk_2k", FigmaLayoutCategory.DESKTOP, "PC Display 2K QHD", "2560 × 1440 • 16:9", listOf(FrameSpec("Display 2K QHD", 2560, 1440))),
        FigmaLayoutPreset("dk_ultrawide", FigmaLayoutCategory.DESKTOP, "Ultrawide Monitor", "3440 × 1440 • 21:9", listOf(FrameSpec("Ultrawide 21:9", 3440, 1440))),
        // Social & App Layouts
        FigmaLayoutPreset("sc_ig_post", FigmaLayoutCategory.SOCIAL_APP, "Instagram Post", "1080 × 1080 • 1:1", listOf(FrameSpec("IG Post", 1080, 1080))),
        FigmaLayoutPreset("sc_ig_portrait", FigmaLayoutCategory.SOCIAL_APP, "Instagram Portrait", "1080 × 1350 • 4:5", listOf(FrameSpec("IG Portrait", 1080, 1350))),
        FigmaLayoutPreset("sc_story", FigmaLayoutCategory.SOCIAL_APP, "Story / Reels / TikTok", "1080 × 1920 • 9:16", listOf(FrameSpec("Vertical Story", 1080, 1920))),
        FigmaLayoutPreset("sc_yt", FigmaLayoutCategory.SOCIAL_APP, "YouTube Thumbnail", "1280 × 720 • 16:9", listOf(FrameSpec("YouTube Thumb", 1280, 720))),
        FigmaLayoutPreset("sc_app_icon", FigmaLayoutCategory.SOCIAL_APP, "App Store Icon Sheet", "1024 × 1024 • Square", listOf(FrameSpec("App Icon", 1024, 1024))),
        // Multi-Frame Responsive Packs
        FigmaLayoutPreset(
            "mf_responsive_trio",
            FigmaLayoutCategory.MULTI_FRAME,
            "Responsive Web Trio",
            "Desktop + Tablet + Phone frames",
            listOf(
                FrameSpec("Desktop 1440", 1440, 900),
                FrameSpec("Tablet 1024", 1024, 1366),
                FrameSpec("Mobile 720", 720, 1560)
            )
        ),
        FigmaLayoutPreset(
            "mf_social_kit",
            FigmaLayoutCategory.MULTI_FRAME,
            "Social Campaign Kit",
            "Post 1:1 + Story 9:16 + Banner 16:9",
            listOf(
                FrameSpec("Square Post", 1080, 1080),
                FrameSpec("Vertical Story", 1080, 1920),
                FrameSpec("Hero Banner", 1920, 1080)
            )
        ),
        FigmaLayoutPreset(
            "mf_dual_mobile",
            FigmaLayoutCategory.MULTI_FRAME,
            "Dual Phone UI Flow",
            "iPhone + Android side by side",
            listOf(
                FrameSpec("iOS Screen", 1206, 2622),
                FrameSpec("Android Screen", 1080, 2424)
            )
        ),
        FigmaLayoutPreset(
            "mf_desktop_mobile",
            FigmaLayoutCategory.MULTI_FRAME,
            "Web Landing + Mobile",
            "Desktop HD + Companion Mobile",
            listOf(
                FrameSpec("Landing Desktop", 1920, 1080),
                FrameSpec("Companion Mobile", 1080, 2340)
            )
        )
    )

    data class LayoutPreviewBox(
        val widthDp: Float,
        val heightDp: Float
    )

    /**
     * Scales single or multi-frame layout wireframes proportionally so the full combined pack
     * fits comfortably inside [maxTotalWidthDp] × [maxTotalHeightDp] without clipping any frame.
     */
    fun computeLayoutPreviewBoxes(
        frames: List<FrameSpec>,
        maxTotalWidthDp: Float = 48f,
        maxTotalHeightDp: Float = 36f,
        gapDp: Float = 3f,
        minSideDp: Float = 5f
    ): List<LayoutPreviewBox> {
        if (frames.isEmpty()) return emptyList()
        val rawBoxes = frames.map { fs ->
            val w = fs.width.coerceAtLeast(1).toFloat()
            val h = fs.height.coerceAtLeast(1).toFloat()
            val m = max(w, h)
            (w / m) * 28f to (h / m) * 28f
        }
        val gapsTotal = gapDp * max(0, rawBoxes.size - 1)
        val availW = max(8f, maxTotalWidthDp - gapsTotal)
        val rawTotalW = rawBoxes.sumOf { it.first.toDouble() }.toFloat().coerceAtLeast(1f)
        val rawMaxH = rawBoxes.maxOf { it.second }.coerceAtLeast(1f)
        val fitScale = if (rawBoxes.size == 1) {
            min(maxTotalWidthDp / rawTotalW, maxTotalHeightDp / rawMaxH)
        } else {
            min(1f, min(availW / rawTotalW, maxTotalHeightDp / rawMaxH))
        }
        return rawBoxes.map { (rw, rh) ->
            LayoutPreviewBox(
                widthDp = (rw * fitScale).coerceIn(minSideDp, maxTotalWidthDp),
                heightDp = (rh * fitScale).coerceIn(minSideDp, maxTotalHeightDp)
            )
        }
    }

    /**
     * Computes output dimensions for a target quality preset (e.g. 2K=2048, 4K=3840, 8K=7680)
     * preserving the artboard aspect ratio without exceeding [maxDim].
     */
    fun computePresetExportDimensions(
        abW: Int,
        abH: Int,
        targetBase: Int,
        maxDim: Int = 8192
    ): Pair<Int, Int> {
        val safeW = abW.coerceAtLeast(1)
        val safeH = abH.coerceAtLeast(1)
        val asp = safeW.toFloat() / safeH.toFloat()
        return if (safeW >= safeH) {
            val w = targetBase.coerceIn(64, maxDim)
            val h = (w / asp).roundToInt().coerceIn(64, maxDim)
            w to h
        } else {
            val rawH = (targetBase / asp).roundToInt()
            if (rawH <= maxDim) {
                targetBase.coerceIn(64, maxDim) to rawH.coerceIn(64, maxDim)
            } else {
                val h = maxDim.coerceAtLeast(64)
                val w = (h * asp).roundToInt().coerceIn(64, maxDim)
                w to h
            }
        }
    }

    /**
     * Resolves "Original" export dimensions so background photos or imported image layers
     * export at their true source resolution without downscaling or distortion.
     */
    fun computeOriginalExportDimensions(
        abW: Int,
        abH: Int,
        bgImageW: Int = 0,
        bgImageH: Int = 0,
        bgRotationDeg: Int = 0,
        primaryImgW: Int = 0,
        primaryImgH: Int = 0,
        maxDim: Int = 8192
    ): Pair<Int, Int> {
        val safeAbW = abW.coerceIn(64, maxDim)
        val safeAbH = abH.coerceIn(64, maxDim)
        val abAspect = safeAbW.toFloat() / safeAbH.toFloat()

        fun scaleDimToAspect(targetLongEdge: Int): Pair<Int, Int> {
            val clampedLong = targetLongEdge.coerceIn(64, maxDim)
            return if (safeAbW >= safeAbH) {
                val outW = clampedLong
                val outH = (outW / abAspect).roundToInt().coerceIn(64, maxDim)
                outW to outH
            } else {
                val outH = clampedLong
                val outW = (outH * abAspect).roundToInt().coerceIn(64, maxDim)
                outW to outH
            }
        }

        if (bgImageW > 0 && bgImageH > 0) {
            val normRot = ((bgRotationDeg % 360) + 360) % 360
            val swapped = normRot in 45..134 || normRot in 225..314
            val effBgW = if (swapped) bgImageH else bgImageW
            val effBgH = if (swapped) bgImageW else bgImageH
            val bgAspect = effBgW.toFloat() / effBgH.toFloat().coerceAtLeast(1f)
            val aspectMatches = abs(bgAspect - abAspect) <= 0.02f * max(bgAspect, abAspect)
            return if (aspectMatches) {
                if (effBgW <= maxDim && effBgH <= maxDim) {
                    effBgW.coerceAtLeast(64) to effBgH.coerceAtLeast(64)
                } else {
                    val downScale = min(maxDim.toFloat() / effBgW, maxDim.toFloat() / effBgH)
                    (effBgW * downScale).roundToInt().coerceIn(64, maxDim) to
                        (effBgH * downScale).roundToInt().coerceIn(64, maxDim)
                }
            } else {
                scaleDimToAspect(max(effBgW, effBgH))
            }
        }

        if (primaryImgW > 0 && primaryImgH > 0) {
            val imgAspect = primaryImgW.toFloat() / primaryImgH.toFloat().coerceAtLeast(1f)
            val aspectMatches = abs(imgAspect - abAspect) <= 0.02f * max(imgAspect, abAspect)
            if (aspectMatches && primaryImgW >= safeAbW && primaryImgH >= safeAbH) {
                return if (primaryImgW <= maxDim && primaryImgH <= maxDim) {
                    primaryImgW to primaryImgH
                } else {
                    val downScale = min(maxDim.toFloat() / primaryImgW, maxDim.toFloat() / primaryImgH)
                    (primaryImgW * downScale).roundToInt().coerceIn(64, maxDim) to
                        (primaryImgH * downScale).roundToInt().coerceIn(64, maxDim)
                }
            }
            val targetLong = max(max(safeAbW, safeAbH), max(primaryImgW, primaryImgH))
            return scaleDimToAspect(targetLong)
        }

        return safeAbW to safeAbH
    }

    /**
     * Computes power-of-2 BitmapFactory.Options.inSampleSize so decoded images retain
     * at least [maxDim] pixels along the sampled edge without unnecessary downscaling.
     */
    fun calculateInSampleSize(rawW: Int, rawH: Int, maxDim: Int = 2048): Int {
        if (maxDim <= 0) return 1
        var sample = 1
        var w = rawW
        var h = rawH
        while (w / 2 >= maxDim || h / 2 >= maxDim) {
            w /= 2
            h /= 2
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }
}
