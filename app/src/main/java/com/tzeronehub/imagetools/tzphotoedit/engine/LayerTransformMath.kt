package com.tzeronehub.imagetools.tzphotoedit.engine

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

object LayerTransformMath {

    enum class AlignTarget {
        LEFT, CENTER_H, RIGHT, TOP, CENTER_V, BOTTOM
    }

    fun rotatedHalfExtents(width: Float, height: Float, rotationDeg: Float): Pair<Float, Float> {
        val rad = Math.toRadians(rotationDeg.toDouble())
        val cosA = abs(cos(rad)).toFloat()
        val sinA = abs(sin(rad)).toFloat()
        val halfW = (abs(width) * cosA + abs(height) * sinA) / 2f
        val halfH = (abs(width) * sinA + abs(height) * cosA) / 2f
        return halfW to halfH
    }

    fun alignLayerToCanvasBounds(
        curX: Float,
        curY: Float,
        width: Float,
        height: Float,
        rotationDeg: Float,
        canvasWidth: Int,
        canvasHeight: Int,
        target: AlignTarget
    ): Pair<Float, Float> {
        val (halfW, halfH) = rotatedHalfExtents(width, height, rotationDeg)
        val cw = canvasWidth.toFloat()
        val ch = canvasHeight.toFloat()
        return when (target) {
            AlignTarget.LEFT -> halfW to curY
            AlignTarget.CENTER_H -> (cw / 2f) to curY
            AlignTarget.RIGHT -> (cw - halfW) to curY
            AlignTarget.TOP -> curX to halfH
            AlignTarget.CENTER_V -> curX to (ch / 2f)
            AlignTarget.BOTTOM -> curX to (ch - halfH)
        }
    }

    data class RelativeSizeResult(
        val widthPx: Float,
        val heightPx: Float,
        val widthPct: Int,
        val heightPct: Int
    )

    fun resizeFromWidthPct(
        widthPct: Int,
        curHeightPx: Float,
        canvasWidth: Int,
        canvasHeight: Int,
        maintainRatio: Boolean,
        lockedAspect: Float,
        maxPct: Int = 300
    ): RelativeSizeResult {
        val cw = canvasWidth.coerceAtLeast(1).toFloat()
        val ch = canvasHeight.coerceAtLeast(1).toFloat()
        val clampedW = widthPct.coerceIn(1, maxPct)
        val newW = (cw * (clampedW / 100f)).coerceAtLeast(1f)
        val newH = if (maintainRatio) {
            (newW / lockedAspect.coerceAtLeast(0.01f)).coerceAtLeast(1f)
        } else {
            curHeightPx.coerceAtLeast(1f)
        }
        val newHPct = ((newH / ch) * 100f).roundToInt().coerceIn(1, maxPct)
        return RelativeSizeResult(newW, newH, clampedW, newHPct)
    }

    fun resizeFromHeightPct(
        heightPct: Int,
        curWidthPx: Float,
        canvasWidth: Int,
        canvasHeight: Int,
        maintainRatio: Boolean,
        lockedAspect: Float,
        maxPct: Int = 300
    ): RelativeSizeResult {
        val cw = canvasWidth.coerceAtLeast(1).toFloat()
        val ch = canvasHeight.coerceAtLeast(1).toFloat()
        val clampedH = heightPct.coerceIn(1, maxPct)
        val newH = (ch * (clampedH / 100f)).coerceAtLeast(1f)
        val newW = if (maintainRatio) {
            (newH * lockedAspect.coerceAtLeast(0.01f)).coerceAtLeast(1f)
        } else {
            curWidthPx.coerceAtLeast(1f)
        }
        val newWPct = ((newW / cw) * 100f).roundToInt().coerceIn(1, maxPct)
        return RelativeSizeResult(newW, newH, newWPct, clampedH)
    }

    val ROTATE_3D_SNAP_TARGETS = floatArrayOf(
        -360f, -315f, -270f, -240f, -225f, -180f, -135f, -120f, -90f, -45f,
        0f,
        45f, 90f, 120f, 135f, 180f, 225f, 240f, 270f, 315f, 360f
    )

    fun snapAngleMagnetic(
        deg: Float,
        targets: FloatArray = ROTATE_3D_SNAP_TARGETS,
        thresholdDeg: Float = 4f
    ): Float {
        var bestTarget = deg
        var bestDist = thresholdDeg
        for (target in targets) {
            val d = abs(deg - target)
            if (d <= bestDist) {
                bestDist = d
                bestTarget = target
            }
        }
        return bestTarget
    }

    enum class StageHandleHit {
        NONE, RESIZE_CORNER, RESIZE_LEFT, RESIZE_RIGHT, RESIZE_TOP, RESIZE_BOTTOM, ROTATE
    }

    fun resolveSelectionHandleHit(
        @Suppress("UNUSED_PARAMETER") isTextLayer: Boolean,
        localX: Float,
        localY: Float,
        layerWidth: Float,
        layerHeight: Float,
        baseScale: Float,
        densityScale: Float = 1f
    ): StageHandleHit {
        val safeScale = baseScale.coerceAtLeast(0.05f)
        val invScale = (1f / safeScale) * densityScale.coerceAtLeast(0.5f)
        val hw = layerWidth / 2f
        val hh = layerHeight / 2f

        val cornerHitR = 44f * invScale
        val edgeHitR = 40f * invScale
        val rotateHitR = 46f * invScale

        // Protect interior center drag even on thin, small, or zoomed-out layers
        val insideCenter = abs(localX) <= hw * 0.60f && abs(localY) <= hh * 0.60f
        val insideBox = abs(localX) <= hw && abs(localY) <= hh
        val minHalf = minOf(hw, hh).coerceAtLeast(1f)
        val effCornerR = if (insideBox) {
            minOf(cornerHitR, minHalf * 0.30f, 18f * invScale)
        } else {
            cornerHitR
        }
        val effEdgeR = if (insideBox) {
            minOf(edgeHitR, minHalf * 0.25f, 14f * invScale)
        } else {
            edgeHitR
        }
        val effRotateR = if (insideBox) {
            minOf(rotateHitR, minHalf * 0.22f, 20f * invScale)
        } else {
            rotateHitR
        }

        if (!insideCenter) {
            var bestHandle = StageHandleHit.NONE
            var bestDist = Float.MAX_VALUE

            // Bottom-left curved rotation arc around (-hw - 16*invScale, hh + 16*invScale)
            val rotX = -hw - 16f * invScale
            val rotY = hh + 16f * invScale
            val rotDist = hypot(localX - rotX, localY - rotY)
            if (rotDist <= effRotateR) {
                bestDist = rotDist
                bestHandle = StageHandleHit.ROTATE
            }

            // Bottom-right circular corner resize dot at (hw, hh)
            val cornerDist = hypot(localX - hw, localY - hh)
            if (cornerDist <= effCornerR && cornerDist < bestDist) {
                bestDist = cornerDist
                bestHandle = StageHandleHit.RESIZE_CORNER
            }

            // 4 cardinal edge midpoint resize pill handles
            val edgeCandidates = arrayOf(
                StageHandleHit.RESIZE_RIGHT to hypot(localX - hw, localY),
                StageHandleHit.RESIZE_LEFT to hypot(localX + hw, localY),
                StageHandleHit.RESIZE_TOP to hypot(localX, localY + hh),
                StageHandleHit.RESIZE_BOTTOM to hypot(localX, localY - hh)
            )
            for ((handle, dist) in edgeCandidates) {
                if (dist <= effEdgeR && dist < bestDist) {
                    bestDist = dist
                    bestHandle = handle
                }
            }
            if (bestHandle != StageHandleHit.NONE) return bestHandle
        }
        return StageHandleHit.NONE
    }

    fun computeSlopBoundaryViewPoint(
        startX: Float,
        startY: Float,
        curX: Float,
        curY: Float,
        slopPx: Float
    ): Pair<Float, Float> {
        val dx = curX - startX
        val dy = curY - startY
        val dist = hypot(dx, dy)
        if (dist <= 0.0001f || slopPx <= 0f) return curX to curY
        val clampDist = minOf(slopPx, dist)
        val ratio = clampDist / dist
        return (startX + dx * ratio) to (startY + dy * ratio)
    }

    fun isLayerSelectableOnArtboard(hidden: Boolean, locked: Boolean): Boolean = !hidden && !locked

    fun shouldShowArtboardSelection(hidden: Boolean, locked: Boolean): Boolean = !hidden && !locked

    data class AxisSnapResult(
        val snappedCenter: Float,
        val guideCoord: Float?
    )

    fun snapAxisCrisp(
        center: Float,
        halfExtent: Float,
        total: Float,
        snapEnabled: Boolean,
        gridEnabled: Boolean,
        showGuides: Boolean,
        guidesNorm: List<Float>,
        showPixelGrid: Boolean,
        gridStep: Int,
        baseScale: Float,
        magneticFieldPx: Int
    ): AxisSnapResult {
        if (!snapEnabled) return AxisSnapResult(center, null)
        val safeScale = baseScale.coerceAtLeast(0.05f)
        val thresholdProj = if (gridEnabled) {
            (magneticFieldPx.coerceIn(4, 36).toFloat() * 0.6f) / safeScale
        } else {
            6.5f / safeScale
        }

        var bestDist = thresholdProj
        var bestDelta = 0f
        var bestTarget: Float? = null

        fun considerAnchorTarget(anchorVal: Float, targetVal: Float) {
            val d = targetVal - anchorVal
            val ad = abs(d)
            if (ad < bestDist) {
                bestDist = ad
                bestDelta = d
                bestTarget = targetVal
            }
        }

        fun checkTarget(t: Float) {
            considerAnchorTarget(center - halfExtent, t)
            considerAnchorTarget(center, t)
            considerAnchorTarget(center + halfExtent, t)
        }

        val mid = total * 0.5f
        if (!gridEnabled) {
            // When grid overlay is off, only crisp-snap center alignment to keep moving super smooth
            considerAnchorTarget(center, mid)
        } else {
            checkTarget(0f)
            checkTarget(mid)
            checkTarget(total)

            if (showGuides) {
                for (i in guidesNorm.indices) {
                    checkTarget(guidesNorm[i] * total)
                }
            }

            if (showPixelGrid) {
                val aligned = SnapEngine.computeAlignedAxisLines(
                    total,
                    SnapEngine.computeEffectiveStep(gridStep, baseScale)
                )
                for (i in 1 until aligned.lastIndex) {
                    checkTarget(aligned[i])
                }
            }
        }

        return if (bestTarget != null) {
            AxisSnapResult(center + bestDelta, bestTarget)
        } else {
            AxisSnapResult(center, null)
        }
    }

    data class LayerBounds(
        val id: String,
        val left: Float,
        val centerX: Float,
        val right: Float,
        val top: Float,
        val centerY: Float,
        val bottom: Float
    )

    data class SmartGuideLine(
        val isHorizontal: Boolean,
        val coord: Float,
        val startSpan: Float,
        val endSpan: Float,
        val isCanvasOrCenter: Boolean = false
    )

    data class MoveSnapResult(
        val snappedX: Float,
        val snappedY: Float,
        val guides: List<SmartGuideLine>
    )

    data class EdgeSnapResult(
        val snappedCoord: Float,
        val snapped: Boolean,
        val guides: List<SmartGuideLine>
    )

    private data class SnapCandidate(
        val coord: Float,
        val spanStart: Float,
        val spanEnd: Float,
        val isCanvasOrGrid: Boolean
    )

    data class SizeSnapResult(
        val snappedW: Float,
        val snappedH: Float,
        val matchedWidth: Boolean,
        val matchedHeight: Boolean,
        val matchedWidthBounds: LayerBounds? = null,
        val matchedHeightBounds: LayerBounds? = null
    )

    private fun computeSnapThreshold(gridEnabled: Boolean, baseScale: Float, magneticFieldPx: Int): Float {
        val safeScale = baseScale.coerceAtLeast(0.05f)
        return if (gridEnabled) {
            (magneticFieldPx.coerceIn(4, 36).toFloat() * 0.65f) / safeScale
        } else {
            maxOf(10.5f, magneticFieldPx.coerceIn(4, 36).toFloat() * 0.55f) / safeScale
        }
    }

    private fun perpendicularSpanGap(aStart: Float, aEnd: Float, bStart: Float, bEnd: Float): Float {
        if (aEnd >= bStart && bEnd >= aStart) return 0f
        return minOf(abs(aStart - bEnd), abs(bStart - aEnd))
    }

    private fun buildAxisSnapCandidates(
        isHorizontalAxis: Boolean,
        canvasTotal: Float,
        crossTotal: Float,
        otherBounds: List<LayerBounds>,
        gridEnabled: Boolean,
        showGuides: Boolean,
        guidesNorm: List<Float>,
        showPixelGrid: Boolean,
        gridStep: Int,
        baseScale: Float = 1f,
        includeArtboardLines: Boolean = true
    ): List<SnapCandidate> {
        val alignedGrid = if (gridEnabled && showPixelGrid && canvasTotal > 0f) {
            SnapEngine.computeAlignedAxisLines(
                canvasTotal,
                SnapEngine.computeEffectiveStep(gridStep, baseScale)
            )
        } else null
        val out = ArrayList<SnapCandidate>(12 + otherBounds.size * 3 + guidesNorm.size + (alignedGrid?.size ?: 0))
        if (includeArtboardLines) {
            val mid = canvasTotal * 0.5f
            out.add(SnapCandidate(0f, 0f, crossTotal, true))
            out.add(SnapCandidate(mid, 0f, crossTotal, true))
            out.add(SnapCandidate(canvasTotal, 0f, crossTotal, true))
        }

        for (i in otherBounds.indices) {
            val b = otherBounds[i]
            val s0 = if (isHorizontalAxis) b.top else b.left
            val s1 = if (isHorizontalAxis) b.bottom else b.right
            if (isHorizontalAxis) {
                out.add(SnapCandidate(b.left, s0, s1, false))
                out.add(SnapCandidate(b.centerX, s0, s1, false))
                out.add(SnapCandidate(b.right, s0, s1, false))
            } else {
                out.add(SnapCandidate(b.top, s0, s1, false))
                out.add(SnapCandidate(b.centerY, s0, s1, false))
                out.add(SnapCandidate(b.bottom, s0, s1, false))
            }
        }

        if (gridEnabled && showGuides) {
            for (i in guidesNorm.indices) {
                out.add(SnapCandidate(guidesNorm[i] * canvasTotal, 0f, crossTotal, true))
            }
        }

        if (alignedGrid != null) {
            for (i in 1 until alignedGrid.lastIndex) {
                out.add(SnapCandidate(alignedGrid[i], 0f, crossTotal, true))
            }
        }
        return out
    }

    private fun collectMatchedGuidesForAxis(
        isHorizontalLine: Boolean,
        snappedAnchors: FloatArray,
        movingCrossStart: Float,
        movingCrossEnd: Float,
        crossTotal: Float,
        candidates: List<SnapCandidate>,
        outGuides: MutableList<SmartGuideLine>
    ) {
        val tol = 0.65f
        // Group matched candidates by rounded coordinate so coincident edges/centers merge cleanly into one crisp extension line
        val matchedCoords = ArrayList<Float>(4)
        val matchedSpansStart = ArrayList<Float>(4)
        val matchedSpansEnd = ArrayList<Float>(4)
        val matchedCanvasFlags = ArrayList<Boolean>(4)

        for (cand in candidates) {
            var hit = false
            for (av in snappedAnchors) {
                if (abs(av - cand.coord) <= tol) {
                    hit = true
                    break
                }
            }
            if (!hit) continue

            val spanS = if (cand.isCanvasOrGrid) 0f else minOf(movingCrossStart, cand.spanStart)
            val spanE = if (cand.isCanvasOrGrid) crossTotal else maxOf(movingCrossEnd, cand.spanEnd)

            var merged = false
            for (j in matchedCoords.indices) {
                if (abs(matchedCoords[j] - cand.coord) <= tol) {
                    matchedSpansStart[j] = minOf(matchedSpansStart[j], spanS)
                    matchedSpansEnd[j] = maxOf(matchedSpansEnd[j], spanE)
                    matchedCanvasFlags[j] = matchedCanvasFlags[j] || cand.isCanvasOrGrid
                    merged = true
                    break
                }
            }
            if (!merged) {
                matchedCoords.add(cand.coord)
                matchedSpansStart.add(spanS)
                matchedSpansEnd.add(spanE)
                matchedCanvasFlags.add(cand.isCanvasOrGrid)
            }
        }

        for (j in matchedCoords.indices) {
            outGuides.add(
                SmartGuideLine(
                    isHorizontal = isHorizontalLine,
                    coord = matchedCoords[j],
                    startSpan = matchedSpansStart[j],
                    endSpan = matchedSpansEnd[j],
                    isCanvasOrCenter = matchedCanvasFlags[j]
                )
            )
        }
    }

    fun snapMoveWithSmartGuides(
        centerX: Float,
        centerY: Float,
        halfW: Float,
        halfH: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        otherBounds: List<LayerBounds>,
        snapEnabled: Boolean,
        gridEnabled: Boolean,
        showGuides: Boolean,
        vGuidesNorm: List<Float>,
        hGuidesNorm: List<Float>,
        showPixelGrid: Boolean,
        gridStep: Int,
        baseScale: Float,
        magneticFieldPx: Int,
        includeArtboardLines: Boolean = true
    ): MoveSnapResult {
        if (!snapEnabled) return MoveSnapResult(centerX, centerY, emptyList())
        val threshold = computeSnapThreshold(gridEnabled, baseScale, magneticFieldPx)

        val xAnchors = floatArrayOf(centerX - halfW, centerX, centerX + halfW)
        val xCandidates = buildAxisSnapCandidates(
            isHorizontalAxis = true,
            canvasTotal = canvasWidth,
            crossTotal = canvasHeight,
            otherBounds = otherBounds,
            gridEnabled = gridEnabled,
            showGuides = showGuides,
            guidesNorm = vGuidesNorm,
            showPixelGrid = showPixelGrid,
            gridStep = gridStep,
            baseScale = baseScale,
            includeArtboardLines = includeArtboardLines
        )
        val movingCrossY0 = centerY - halfH
        val movingCrossY1 = centerY + halfH
        var bestScoreX = Float.MAX_VALUE
        var bestDeltaX = 0f
        var bestWasCanvasX = true
        var snappedXHit = false
        for (cand in xCandidates) {
            val crossPenalty = if (cand.isCanvasOrGrid) 0f else {
                minOf(perpendicularSpanGap(movingCrossY0, movingCrossY1, cand.spanStart, cand.spanEnd) * 0.012f, 4.5f)
            }
            for (anchor in xAnchors) {
                val d = cand.coord - anchor
                val ad = abs(d)
                if (ad > threshold) continue
                val score = ad + crossPenalty
                if (score < bestScoreX - 0.01f || (abs(score - bestScoreX) <= 0.01f && bestWasCanvasX && !cand.isCanvasOrGrid)) {
                    bestScoreX = score
                    bestDeltaX = d
                    bestWasCanvasX = cand.isCanvasOrGrid
                    snappedXHit = true
                }
            }
        }

        val yAnchors = floatArrayOf(centerY - halfH, centerY, centerY + halfH)
        val yCandidates = buildAxisSnapCandidates(
            isHorizontalAxis = false,
            canvasTotal = canvasHeight,
            crossTotal = canvasWidth,
            otherBounds = otherBounds,
            gridEnabled = gridEnabled,
            showGuides = showGuides,
            guidesNorm = hGuidesNorm,
            showPixelGrid = showPixelGrid,
            gridStep = gridStep,
            baseScale = baseScale,
            includeArtboardLines = includeArtboardLines
        )
        val movingCrossX0 = centerX - halfW
        val movingCrossX1 = centerX + halfW
        var bestScoreY = Float.MAX_VALUE
        var bestDeltaY = 0f
        var bestWasCanvasY = true
        var snappedYHit = false
        for (cand in yCandidates) {
            val crossPenalty = if (cand.isCanvasOrGrid) 0f else {
                minOf(perpendicularSpanGap(movingCrossX0, movingCrossX1, cand.spanStart, cand.spanEnd) * 0.012f, 4.5f)
            }
            for (anchor in yAnchors) {
                val d = cand.coord - anchor
                val ad = abs(d)
                if (ad > threshold) continue
                val score = ad + crossPenalty
                if (score < bestScoreY - 0.01f || (abs(score - bestScoreY) <= 0.01f && bestWasCanvasY && !cand.isCanvasOrGrid)) {
                    bestScoreY = score
                    bestDeltaY = d
                    bestWasCanvasY = cand.isCanvasOrGrid
                    snappedYHit = true
                }
            }
        }

        val fx = if (snappedXHit) centerX + bestDeltaX else centerX
        val fy = if (snappedYHit) centerY + bestDeltaY else centerY
        val guides = ArrayList<SmartGuideLine>(4)
        if (snappedXHit) {
            collectMatchedGuidesForAxis(
                isHorizontalLine = false,
                snappedAnchors = floatArrayOf(fx - halfW, fx, fx + halfW),
                movingCrossStart = fy - halfH,
                movingCrossEnd = fy + halfH,
                crossTotal = canvasHeight,
                candidates = xCandidates,
                outGuides = guides
            )
        }
        if (snappedYHit) {
            collectMatchedGuidesForAxis(
                isHorizontalLine = true,
                snappedAnchors = floatArrayOf(fy - halfH, fy, fy + halfH),
                movingCrossStart = fx - halfW,
                movingCrossEnd = fx + halfW,
                crossTotal = canvasWidth,
                candidates = yCandidates,
                outGuides = guides
            )
        }
        return MoveSnapResult(fx, fy, guides)
    }

    fun snapEdgeCoordinate(
        rawCoord: Float,
        draggedCrossStart: Float,
        draggedCrossEnd: Float,
        isHorizontalAxisCoord: Boolean,
        canvasWidth: Float,
        canvasHeight: Float,
        otherBounds: List<LayerBounds>,
        snapEnabled: Boolean,
        gridEnabled: Boolean,
        showGuides: Boolean,
        guidesNorm: List<Float>,
        showPixelGrid: Boolean,
        gridStep: Int,
        baseScale: Float,
        magneticFieldPx: Int,
        includeArtboardLines: Boolean = true
    ): EdgeSnapResult {
        if (!snapEnabled) return EdgeSnapResult(rawCoord, false, emptyList())
        val threshold = computeSnapThreshold(gridEnabled, baseScale, magneticFieldPx)
        val canvasTotal = if (isHorizontalAxisCoord) canvasWidth else canvasHeight
        val crossTotal = if (isHorizontalAxisCoord) canvasHeight else canvasWidth
        val candidates = buildAxisSnapCandidates(
            isHorizontalAxis = isHorizontalAxisCoord,
            canvasTotal = canvasTotal,
            crossTotal = crossTotal,
            otherBounds = otherBounds,
            gridEnabled = gridEnabled,
            showGuides = showGuides,
            guidesNorm = guidesNorm,
            showPixelGrid = showPixelGrid,
            gridStep = gridStep,
            baseScale = baseScale,
            includeArtboardLines = includeArtboardLines
        )
        var bestScore = Float.MAX_VALUE
        var bestCoord = rawCoord
        var bestWasCanvas = true
        var hit = false
        for (cand in candidates) {
            val ad = abs(cand.coord - rawCoord)
            if (ad > threshold) continue
            val crossPenalty = if (cand.isCanvasOrGrid) 0f else {
                minOf(perpendicularSpanGap(draggedCrossStart, draggedCrossEnd, cand.spanStart, cand.spanEnd) * 0.012f, 4.5f)
            }
            val score = ad + crossPenalty
            if (score < bestScore - 0.01f || (abs(score - bestScore) <= 0.01f && bestWasCanvas && !cand.isCanvasOrGrid)) {
                bestScore = score
                bestCoord = cand.coord
                bestWasCanvas = cand.isCanvasOrGrid
                hit = true
            }
        }
        if (!hit) return EdgeSnapResult(rawCoord, false, emptyList())
        val guides = ArrayList<SmartGuideLine>(2)
        collectMatchedGuidesForAxis(
            isHorizontalLine = !isHorizontalAxisCoord,
            snappedAnchors = floatArrayOf(bestCoord),
            movingCrossStart = draggedCrossStart,
            movingCrossEnd = draggedCrossEnd,
            crossTotal = crossTotal,
            candidates = candidates,
            outGuides = guides
        )
        return EdgeSnapResult(bestCoord, true, guides)
    }

    /**
     * Snaps resized width/height cleanly to the nearest neighboring object's dimensions
     * without locking free resizing when outside threshold.
     */
    fun snapResizeDimensions(
        rawW: Float,
        rawH: Float,
        centerX: Float,
        centerY: Float,
        otherBounds: List<LayerBounds>,
        snapEnabled: Boolean,
        gridEnabled: Boolean,
        baseScale: Float,
        magneticFieldPx: Int,
        snapW: Boolean = true,
        snapH: Boolean = true
    ): SizeSnapResult {
        if (!snapEnabled || otherBounds.isEmpty()) {
            return SizeSnapResult(rawW, rawH, matchedWidth = false, matchedHeight = false)
        }
        val safeScale = baseScale.coerceAtLeast(0.15f)
        val threshold = minOf(
            computeSnapThreshold(gridEnabled, baseScale, magneticFieldPx) * 0.85f,
            14f / safeScale
        )
        var outW = rawW
        var outH = rawH
        var bestWScore = Float.MAX_VALUE
        var bestHScore = Float.MAX_VALUE
        var matchedWB: LayerBounds? = null
        var matchedHB: LayerBounds? = null

        for (b in otherBounds) {
            val bw = b.right - b.left
            val bh = b.bottom - b.top
            val distPenalty = minOf(hypot(centerX - b.centerX, centerY - b.centerY) * 0.008f, 3.5f)
            if (snapW && bw >= 16f) {
                val dw = abs(bw - rawW)
                if (dw <= threshold) {
                    val sc = dw + distPenalty
                    if (sc < bestWScore) {
                        bestWScore = sc
                        outW = bw
                        matchedWB = b
                    }
                }
            }
            if (snapH && bh >= 16f) {
                val dh = abs(bh - rawH)
                if (dh <= threshold) {
                    val sc = dh + distPenalty
                    if (sc < bestHScore) {
                        bestHScore = sc
                        outH = bh
                        matchedHB = b
                    }
                }
            }
        }
        return SizeSnapResult(
            snappedW = outW,
            snappedH = outH,
            matchedWidth = matchedWB != null,
            matchedHeight = matchedHB != null,
            matchedWidthBounds = matchedWB,
            matchedHeightBounds = matchedHB
        )
    }

    /**
     * Computes a tight world bounding box [left, top, width, height] around painted brush strokes,
     * expanding only by each stroke's actual radius, blur, and neon glow.
     */
    fun computeTightStrokeBounds(
        strokes: List<com.tzeronehub.imagetools.tzphotoedit.model.DrawingStroke>,
        minBoxSize: Float = 24f
    ): FloatArray {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var anyNonEraser = false

        fun includeStroke(st: com.tzeronehub.imagetools.tzphotoedit.model.DrawingStroke) {
            if (st.points.isEmpty()) return
            val blurPad = if (st.blur > 0.5f) st.blur * 1.4f else 0f
            val neonPad = if (st.neon) maxOf(10f, st.blur + 8f) else 0f
            val pad = maxOf(4f, st.width * 0.5f + blurPad + neonPad + 2f)
            for (pt in st.points) {
                minX = minOf(minX, pt.x - pad)
                maxX = maxOf(maxX, pt.x + pad)
                minY = minOf(minY, pt.y - pad)
                maxY = maxOf(maxY, pt.y + pad)
            }
        }

        for (st in strokes) {
            if (!st.eraser && st.points.isNotEmpty()) {
                anyNonEraser = true
                includeStroke(st)
            }
        }
        if (!anyNonEraser) {
            for (st in strokes) {
                includeStroke(st)
            }
        }
        if (minX == Float.MAX_VALUE) {
            return floatArrayOf(0f, 0f, minBoxSize, minBoxSize)
        }
        var w = maxX - minX
        var h = maxY - minY
        if (w < minBoxSize) {
            val extra = (minBoxSize - w) * 0.5f
            minX -= extra
            w = minBoxSize
        }
        if (h < minBoxSize) {
            val extra = (minBoxSize - h) * 0.5f
            minY -= extra
            h = minBoxSize
        }
        return floatArrayOf(minX, minY, w, h)
    }

    /**
     * Maps trimmed bitmap pixel bounds [trimMinX..trimMaxX, trimMinY..trimMaxY] inside an unrotated
     * world rect (worldLeft, worldTop, worldW, worldH) back into rotated world coordinates
     * returning [newCenterX, newCenterY, tightW, tightH].
     */
    fun computeTrimmedWorldBounds(
        layerX: Float,
        layerY: Float,
        rotationDeg: Float,
        worldLeft: Float,
        worldTop: Float,
        worldW: Float,
        worldH: Float,
        bmpW: Int,
        bmpH: Int,
        trimMinX: Int,
        trimMinY: Int,
        trimMaxX: Int,
        trimMaxY: Int
    ): FloatArray {
        val bw = bmpW.coerceAtLeast(1).toFloat()
        val bh = bmpH.coerceAtLeast(1).toFloat()
        val u0 = (trimMinX.coerceIn(0, bmpW - 1)) / bw
        val u1 = ((trimMaxX + 1).coerceIn(1, bmpW)) / bw
        val v0 = (trimMinY.coerceIn(0, bmpH - 1)) / bh
        val v1 = ((trimMaxY + 1).coerceIn(1, bmpH)) / bh

        val localL = worldLeft + u0 * worldW
        val localR = worldLeft + u1 * worldW
        val localT = worldTop + v0 * worldH
        val localB = worldTop + v1 * worldH

        val tightW = (localR - localL).coerceAtLeast(8f)
        val tightH = (localB - localT).coerceAtLeast(8f)
        val localCx = (localL + localR) * 0.5f
        val localCy = (localT + localB) * 0.5f

        val rad = Math.toRadians(rotationDeg.toDouble())
        val cosR = cos(rad).toFloat()
        val sinR = sin(rad).toFloat()
        val newX = layerX + (localCx * cosR - localCy * sinR)
        val newY = layerY + (localCx * sinR + localCy * cosR)
        return floatArrayOf(newX, newY, tightW, tightH)
    }

    fun isPointInExpandedQuad(px: Float, py: Float, quadXY: FloatArray, margin: Float): Boolean {
        if (quadXY.size < 8) return false
        var inside = false
        var j = 3
        for (i in 0 until 4) {
            val xi = quadXY[i * 2]
            val yi = quadXY[i * 2 + 1]
            val xj = quadXY[j * 2]
            val yj = quadXY[j * 2 + 1]
            val intersects = ((yi > py) != (yj > py)) &&
                (px < (xj - xi) * (py - yi) / ((yj - yi).let { if (abs(it) < 1e-5f) 1e-5f else it }) + xi)
            if (intersects) inside = !inside
            j = i
        }
        if (inside) return true
        val marginSq = margin.coerceAtLeast(0f).let { it * it }
        for (i in 0 until 4) {
            val next = (i + 1) % 4
            if (distPointToSegmentSq(
                    px, py,
                    quadXY[i * 2], quadXY[i * 2 + 1],
                    quadXY[next * 2], quadXY[next * 2 + 1]
                ) <= marginSq
            ) {
                return true
            }
        }
        return false
    }

    private fun distPointToSegmentSq(
        px: Float, py: Float,
        ax: Float, ay: Float,
        bx: Float, by: Float
    ): Float {
        val abx = bx - ax
        val aby = by - ay
        val lenSq = abx * abx + aby * aby
        if (lenSq <= 1e-5f) {
            val dx = px - ax
            val dy = py - ay
            return dx * dx + dy * dy
        }
        val t = (((px - ax) * abx + (py - ay) * aby) / lenSq).coerceIn(0f, 1f)
        val cx = ax + t * abx
        val cy = ay + t * aby
        val dx = px - cx
        val dy = py - cy
        return dx * dx + dy * dy
    }

    private fun hypot(dx: Float, dy: Float): Float =
        kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()

    data class MultiMoveSnapResult(
        val snappedDx: Float,
        val snappedDy: Float,
        val guides: List<SmartGuideLine>,
        val advGuideX: Float? = null,
        val advGuideY: Float? = null
    )

    /**
     * Computes snapped translation deltas `(snappedDx, snappedDy)` when moving multiple selected
     * objects together, matching single-object smart-guide, grid, and artboard snapping.
     */
    fun snapMultiSelectMove(
        unionLeft: Float,
        unionTop: Float,
        unionRight: Float,
        unionBottom: Float,
        rawDx: Float,
        rawDy: Float,
        artboardX: Float,
        artboardY: Float,
        artboardWidth: Float,
        artboardHeight: Float,
        otherBounds: List<LayerBounds>,
        advancedGridTool: Boolean,
        snapEnabled: Boolean,
        artboardSnap: Boolean,
        gridEnabled: Boolean,
        gridSize: Int,
        showGuides: Boolean,
        vGuidesNorm: List<Float>,
        hGuidesNorm: List<Float>,
        showPixelGrid: Boolean,
        baseScale: Float,
        magneticFieldPx: Int,
        snapStrengthPct: Int
    ): MultiMoveSnapResult {
        if (!snapEnabled && !artboardSnap) {
            return MultiMoveSnapResult(rawDx, rawDy, emptyList(), null, null)
        }
        val movedCenterX = (unionLeft + unionRight) * 0.5f + rawDx
        val movedCenterY = (unionTop + unionBottom) * 0.5f + rawDy
        val halfW = ((unionRight - unionLeft) * 0.5f).coerceAtLeast(0.5f)
        val halfH = ((unionBottom - unionTop) * 0.5f).coerceAtLeast(0.5f)

        if (advancedGridTool) {
            val sd = SnapEngine.snapDelta(
                left = movedCenterX - halfW - artboardX,
                centerX = movedCenterX - artboardX,
                right = movedCenterX + halfW - artboardX,
                top = movedCenterY - halfH - artboardY,
                centerY = movedCenterY - artboardY,
                bottom = movedCenterY + halfH - artboardY,
                canvasWidth = artboardWidth,
                canvasHeight = artboardHeight,
                gridEnabled = gridEnabled && snapEnabled,
                gridSize = gridSize,
                zoom = baseScale,
                magneticFieldPx = magneticFieldPx,
                snapStrengthPct = snapStrengthPct,
                showGuides = showGuides,
                vGuidesNorm = vGuidesNorm,
                hGuidesNorm = hGuidesNorm
            )
            return MultiMoveSnapResult(
                snappedDx = rawDx + sd.dx,
                snappedDy = rawDy + sd.dy,
                guides = emptyList(),
                advGuideX = sd.guideX,
                advGuideY = sd.guideY
            )
        }

        val relBounds = otherBounds.map {
            it.copy(
                left = it.left - artboardX,
                centerX = it.centerX - artboardX,
                right = it.right - artboardX,
                top = it.top - artboardY,
                centerY = it.centerY - artboardY,
                bottom = it.bottom - artboardY
            )
        }
        val res = snapMoveWithSmartGuides(
            centerX = movedCenterX - artboardX,
            centerY = movedCenterY - artboardY,
            halfW = halfW,
            halfH = halfH,
            canvasWidth = artboardWidth,
            canvasHeight = artboardHeight,
            otherBounds = relBounds,
            snapEnabled = snapEnabled || artboardSnap,
            gridEnabled = gridEnabled,
            showGuides = showGuides,
            vGuidesNorm = vGuidesNorm,
            hGuidesNorm = hGuidesNorm,
            showPixelGrid = showPixelGrid && snapEnabled,
            gridStep = gridSize,
            baseScale = baseScale,
            magneticFieldPx = magneticFieldPx,
            includeArtboardLines = artboardSnap
        )
        val snappedDx = (res.snappedX + artboardX) - ((unionLeft + unionRight) * 0.5f)
        val snappedDy = (res.snappedY + artboardY) - ((unionTop + unionBottom) * 0.5f)
        val worldGuides = res.guides.map { g ->
            SmartGuideLine(
                isHorizontal = g.isHorizontal,
                coord = g.coord + if (g.isHorizontal) artboardY else artboardX,
                startSpan = g.startSpan + if (g.isHorizontal) artboardX else artboardY,
                endSpan = g.endSpan + if (g.isHorizontal) artboardX else artboardY,
                isCanvasOrCenter = g.isCanvasOrCenter
            )
        }
        return MultiMoveSnapResult(snappedDx, snappedDy, worldGuides, null, null)
    }

    data class CornerResizeSnapResult(
        val width: Float,
        val height: Float,
        val edgeSnapped: Boolean,
        val guides: List<SmartGuideLine>
    )

    /**
     * Resolves magnetic corner resize snapping against artboard edges, aligned grid lines,
     * guides, and neighboring objects while permitting resizing outside the artboard.
     * For [isShapeLayer], when both axes snap independently to grid/artboard lines, both
     * dimensions snap cleanly to the grid intersection with zero mismatch.
     */
    fun snapCornerResize(
        rawW: Float,
        rawH: Float,
        origAspect: Float,
        isShapeLayer: Boolean,
        isHorizRot: Boolean,
        isVertRot: Boolean,
        anchorCanvasX: Float,
        anchorCanvasY: Float,
        rawCornerCanvasX: Float,
        rawCornerCanvasY: Float,
        artboardX: Float,
        artboardY: Float,
        artboardWidth: Float,
        artboardHeight: Float,
        otherBounds: List<LayerBounds>,
        snapEnabled: Boolean,
        artboardSnap: Boolean,
        gridEnabled: Boolean,
        showGuides: Boolean,
        vGuidesNorm: List<Float>,
        hGuidesNorm: List<Float>,
        showPixelGrid: Boolean,
        gridStep: Int,
        baseScale: Float,
        magneticFieldPx: Int,
        minW: Float,
        minH: Float
    ): CornerResizeSnapResult {
        if ((!snapEnabled && !artboardSnap) || (!isHorizRot && !isVertRot)) {
            return CornerResizeSnapResult(rawW, rawH, edgeSnapped = false, guides = emptyList())
        }
        val relAnchorX = anchorCanvasX - artboardX
        val relAnchorY = anchorCanvasY - artboardY
        val relCornerX = rawCornerCanvasX - artboardX
        val relCornerY = rawCornerCanvasY - artboardY
        val crossMinX = minOf(relAnchorX, relCornerX)
        val crossMaxX = maxOf(relAnchorX, relCornerX)
        val crossMinY = minOf(relAnchorY, relCornerY)
        val crossMaxY = maxOf(relAnchorY, relCornerY)
        val relOthers = if (snapEnabled) {
            otherBounds.map {
                it.copy(
                    left = it.left - artboardX,
                    centerX = it.centerX - artboardX,
                    right = it.right - artboardX,
                    top = it.top - artboardY,
                    centerY = it.centerY - artboardY,
                    bottom = it.bottom - artboardY
                )
            }
        } else {
            emptyList()
        }
        val effShowGrid = snapEnabled && gridEnabled && showPixelGrid
        val snapX = snapEdgeCoordinate(
            rawCoord = relCornerX,
            draggedCrossStart = crossMinY,
            draggedCrossEnd = crossMaxY,
            isHorizontalAxisCoord = true,
            canvasWidth = artboardWidth,
            canvasHeight = artboardHeight,
            otherBounds = relOthers,
            snapEnabled = true,
            gridEnabled = gridEnabled,
            showGuides = snapEnabled && showGuides,
            guidesNorm = vGuidesNorm,
            showPixelGrid = effShowGrid,
            gridStep = gridStep,
            baseScale = baseScale,
            magneticFieldPx = magneticFieldPx,
            includeArtboardLines = artboardSnap
        )
        val snapY = snapEdgeCoordinate(
            rawCoord = relCornerY,
            draggedCrossStart = crossMinX,
            draggedCrossEnd = crossMaxX,
            isHorizontalAxisCoord = false,
            canvasWidth = artboardWidth,
            canvasHeight = artboardHeight,
            otherBounds = relOthers,
            snapEnabled = true,
            gridEnabled = gridEnabled,
            showGuides = snapEnabled && showGuides,
            guidesNorm = hGuidesNorm,
            showPixelGrid = effShowGrid,
            gridStep = gridStep,
            baseScale = baseScale,
            magneticFieldPx = magneticFieldPx,
            includeArtboardLines = artboardSnap
        )

        val spanAbsX = abs(snapX.snappedCoord - relAnchorX)
        val spanAbsY = abs(snapY.snappedCoord - relAnchorY)

        fun toWorldGuides(list: List<SmartGuideLine>): List<SmartGuideLine> = list.map { g ->
            SmartGuideLine(
                isHorizontal = g.isHorizontal,
                coord = g.coord + if (g.isHorizontal) artboardY else artboardX,
                startSpan = g.startSpan + if (g.isHorizontal) artboardX else artboardY,
                endSpan = g.endSpan + if (g.isHorizontal) artboardX else artboardY,
                isCanvasOrCenter = g.isCanvasOrCenter
            )
        }

        val safeAspect = origAspect.coerceAtLeast(0.05f)
        val validX = snapX.snapped && (if (isHorizRot) spanAbsX >= minW else spanAbsX >= minH)
        val validY = snapY.snapped && (if (isHorizRot) spanAbsY >= minH else spanAbsY >= minW)

        // When resizing a shape and both grid/artboard axes snap cleanly, align both dimensions
        if (isShapeLayer && validX && validY) {
            val nextW = (if (isHorizRot) spanAbsX else spanAbsY).coerceAtLeast(minW)
            val nextH = (if (isHorizRot) spanAbsY else spanAbsX).coerceAtLeast(minH)
            return CornerResizeSnapResult(
                width = nextW,
                height = nextH,
                edgeSnapped = true,
                guides = toWorldGuides(snapX.guides + snapY.guides)
            )
        }

        val candWFromX = if (isHorizRot) spanAbsX else (spanAbsX * safeAspect)
        val candWFromY = if (isHorizRot) (spanAbsY * safeAspect) else spanAbsY
        val distX = if (validX && candWFromX >= minW) abs(snapX.snappedCoord - relCornerX) else Float.MAX_VALUE
        val distY = if (validY && candWFromY >= minW) abs(snapY.snappedCoord - relCornerY) else Float.MAX_VALUE

        if (distX < Float.MAX_VALUE && distX <= distY) {
            val nw = candWFromX.coerceAtLeast(minW)
            val nh = (nw / safeAspect).coerceAtLeast(minH)
            val resultingCornerRelY = if (isHorizRot) {
                relAnchorY + (if (relCornerY >= relAnchorY) nh else -nh)
            } else {
                relAnchorY + (if (relCornerY >= relAnchorY) nw else -nw)
            }
            val guides = if (validY && abs(resultingCornerRelY - snapY.snappedCoord) <= 1.2f) {
                snapX.guides + snapY.guides
            } else {
                snapX.guides
            }
            return CornerResizeSnapResult(nw, nh, edgeSnapped = true, guides = toWorldGuides(guides))
        }
        if (distY < Float.MAX_VALUE) {
            val nw = candWFromY.coerceAtLeast(minW)
            val nh = (nw / safeAspect).coerceAtLeast(minH)
            val resultingCornerRelX = if (isHorizRot) {
                relAnchorX + (if (relCornerX >= relAnchorX) nw else -nw)
            } else {
                relAnchorX + (if (relCornerX >= relAnchorX) nh else -nh)
            }
            val guides = if (validX && abs(resultingCornerRelX - snapX.snappedCoord) <= 1.2f) {
                snapY.guides + snapX.guides
            } else {
                snapY.guides
            }
            return CornerResizeSnapResult(nw, nh, edgeSnapped = true, guides = toWorldGuides(guides))
        }
        return CornerResizeSnapResult(rawW, rawH, edgeSnapped = false, guides = emptyList())
    }
}
