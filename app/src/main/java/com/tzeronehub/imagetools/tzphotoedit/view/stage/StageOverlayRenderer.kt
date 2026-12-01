package com.tzeronehub.imagetools.tzphotoedit.view.stage

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.tzeronehub.imagetools.tzphotoedit.engine.BrushEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.CutoutEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.LayerTransformMath.SmartGuideLine
import com.tzeronehub.imagetools.tzphotoedit.engine.LayerTransformMath.StageHandleHit
import com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzeronehub.imagetools.tzphotoedit.engine.ShapeBuilderMode
import com.tzeronehub.imagetools.tzphotoedit.engine.SnapEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.VectorBooleanEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.WarpEngine
import com.tzeronehub.imagetools.tzphotoedit.model.ArtboardState
import com.tzeronehub.imagetools.tzphotoedit.model.BezierLayer
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.DrawPoint
import com.tzeronehub.imagetools.tzphotoedit.model.GridState
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.ShapeLayer
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer
import com.tzeronehub.imagetools.tzphotoedit.view.CanvasStageView
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal class StageOverlayRenderer {

    private val tempArcRect = RectF()
    private val tempPath = Path()
    private val tempStageRect = RectF()
    private val tempBoxRect = RectF()
    private val tempPerspPts = FloatArray(8)
    private val tempDash2 = FloatArray(2)
    private val tempCutoutDash2 = FloatArray(2)
    private val tempArtboardRadii8 = FloatArray(8)

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.argb(190, 56, 189, 248)
        pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
    }
    private val selShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.2f
        color = Color.argb(95, 0, 0, 0)
    }
    private val selStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        color = Color.WHITE
    }
    private val rotArcShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(130, 0, 0, 0)
    }
    private val rotArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val overlayWirePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.parseColor("#2F6BFF")
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val handleBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.argb(130, 0, 0, 0)
    }
    private val activeHandleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#2F6BFF")
    }
    private val activeHandleRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f
        color = Color.WHITE
    }
    private val activeRotArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#2F6BFF")
    }
    private val handleWarnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        color = Color.parseColor("#2F6BFF")
    }
    private val bezierCtrlStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
        color = Color.parseColor("#2F6BFF")
    }
    private val bezierCloseAnchorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        color = Color.parseColor("#2F6BFF")
    }
    private val cropMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#88000000")
    }
    private val cropBorderShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        color = Color.argb(120, 0, 0, 0)
    }
    private val cropBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.WHITE
    }
    private val manualCropFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(46, 47, 107, 255)
    }
    private val manualCropBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
        color = Color.parseColor("#2F6BFF")
    }
    private val cropGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = Color.argb(145, 255, 255, 255)
    }
    private val gridEditHandleSelStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2F6BFF")
    }
    private val cutoutDarkUnderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(190, 0, 0, 0)
    }
    private val cutoutLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val cutoutFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(45, 47, 107, 255)
    }
    private val warpMeshLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2F6BFF")
    }
    private val brushGlowShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            Color.argb(110, 47, 107, 255),
            Color.argb(42, 47, 107, 255),
            Color.argb(12, 255, 255, 255)
        ),
        floatArrayOf(0f, 0.55f, 1f),
        Shader.TileMode.CLAMP
    )
    private val brushGlowMatrix = Matrix()
    private val brushGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        shader = brushGlowShader
    }
    private val brushBackingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(64, 128, 128, 128)
    }
    private val brushTipPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val brushDarkRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(166, 0, 0, 0)
    }
    private val brushLightRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(242, 255, 255, 255)
    }
    private val brushInnerDarkDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(150, 0, 0, 0)
    }
    private val brushInnerLightDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(225, 255, 255, 255)
    }
    private val brushDotFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val brushDotStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(200, 0, 0, 0)
    }
    private val brushLabelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val brushLabelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 16, 16, 20)
    }
    private val smartGuideSolidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2F6BFF")
    }
    private val smartGuideDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2F6BFF")
    }
    private val retouchFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(38, 47, 107, 255)
    }
    private val marqueeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(36, 47, 107, 255)
    }
    private val marqueeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2F6BFF")
    }
    private val multiSelItemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2F6BFF")
    }
    private val multiSelGroupPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2F6BFF")
    }
    private val multiSelBoxOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val tempMultiSelectedLayers = ArrayList<CanvasLayer>(16)
    private val sbCellFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val sbCellStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val sbTrailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val artboardFramePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val artboardScreenBadgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val artboardScreenBadgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val artboardScreenBadgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private var cachedSmartDashInvScale = -1f
    private val tempSmartDash2 = FloatArray(2)
    private var cachedBrushHardnessInvScale = -1f
    private var cachedBrushHardnessEffect: DashPathEffect? = null
    private var cachedCutoutInvScale = -1f
    private var cachedCutoutPhase = -1f
    private var cachedCutoutEffect: DashPathEffect? = null
    private val tempWarpCorner = FloatArray(8)

    private fun getCachedBrushHardnessDash(invScale: Float): DashPathEffect {
        val existing = cachedBrushHardnessEffect
        if (existing != null && kotlin.math.abs(invScale - cachedBrushHardnessInvScale) <= 0.002f) {
            return existing
        }
        cachedBrushHardnessInvScale = invScale
        tempDash2[0] = 4f * invScale
        tempDash2[1] = 3f * invScale
        return DashPathEffect(tempDash2, 0f).also { cachedBrushHardnessEffect = it }
    }

    private fun getCachedCutoutDash(invScale: Float, phasePx: Float = 0f): DashPathEffect {
        val phase = phasePx * invScale
        val existing = cachedCutoutEffect
        if (existing != null && kotlin.math.abs(invScale - cachedCutoutInvScale) <= 0.002f && kotlin.math.abs(phase - cachedCutoutPhase) <= 0.25f) {
            return existing
        }
        cachedCutoutInvScale = invScale
        cachedCutoutPhase = phase
        tempCutoutDash2[0] = 8f * invScale
        tempCutoutDash2[1] = 6f * invScale
        return DashPathEffect(tempCutoutDash2, phase).also { cachedCutoutEffect = it }
    }

    fun drawCropOverlay(
        canvas: Canvas,
        cropRect: RectF,
        imgW: Float,
        imgH: Float,
        invScale: Float,
        manualMode: Boolean = false,
        hasManualSelection: Boolean = false
    ) {
        tempPath.reset()
        tempPath.fillType = Path.FillType.EVEN_ODD
        tempPath.addRect(0f, 0f, imgW, imgH, Path.Direction.CW)
        tempPath.addRect(cropRect, Path.Direction.CW)
        canvas.drawPath(tempPath, cropMaskPaint)
        tempPath.fillType = Path.FillType.WINDING

        if (manualMode && hasManualSelection) {
            canvas.drawRect(cropRect, manualCropFillPaint)
        }

        cropBorderShadowPaint.strokeWidth = 3.5f * invScale
        cropBorderPaint.strokeWidth = 2f * invScale
        manualCropBorderPaint.strokeWidth = 2.2f * invScale
        cropGridPaint.strokeWidth = 1f * invScale
        handleBorderPaint.strokeWidth = 1.8f * invScale

        canvas.drawRect(cropRect, cropBorderShadowPaint)
        canvas.drawRect(cropRect, if (manualMode) manualCropBorderPaint else cropBorderPaint)

        val rw = cropRect.width()
        val rh = cropRect.height()
        for (i in 1..2) {
            val gx = cropRect.left + rw * i / 3f
            val gy = cropRect.top + rh * i / 3f
            canvas.drawLine(gx, cropRect.top, gx, cropRect.bottom, cropGridPaint)
            canvas.drawLine(cropRect.left, gy, cropRect.right, gy, cropGridPaint)
        }

        val cx = cropRect.centerX()
        val cy = cropRect.centerY()
        val hr = 11f * invScale
        drawCropHandleCircle(canvas, cropRect.left, cropRect.top, hr)
        drawCropHandleCircle(canvas, cropRect.right, cropRect.top, hr)
        drawCropHandleCircle(canvas, cropRect.left, cropRect.bottom, hr)
        drawCropHandleCircle(canvas, cropRect.right, cropRect.bottom, hr)
        drawCropHandleCircle(canvas, cx, cropRect.top, hr)
        drawCropHandleCircle(canvas, cx, cropRect.bottom, hr)
        drawCropHandleCircle(canvas, cropRect.left, cy, hr)
        drawCropHandleCircle(canvas, cropRect.right, cy, hr)
    }

    private fun drawCropHandleCircle(canvas: Canvas, hx: Float, hy: Float, hr: Float) {
        canvas.drawCircle(hx, hy, hr, handleFillPaint)
        canvas.drawCircle(hx, hy, hr, handleBorderPaint)
    }

    fun drawSelectionOverlay(
        canvas: Canvas,
        layer: CanvasLayer,
        invScale: Float,
        activeHandle: StageHandleHit = StageHandleHit.NONE
    ) {
        canvas.save()
        canvas.translate(layer.x, layer.y)
        canvas.rotate(layer.rotation)
        val hw = layer.width / 2f
        val hh = layer.height / 2f

        selShadowPaint.strokeWidth = 3.2f * invScale
        selStrokePaint.strokeWidth = 1.8f * invScale
        handleBorderPaint.strokeWidth = 1.8f * invScale
        activeHandleRingPaint.strokeWidth = 2.4f * invScale
        rotArcShadowPaint.strokeWidth = 5.8f * invScale
        rotArcPaint.strokeWidth = 3.4f * invScale
        activeRotArcPaint.strokeWidth = 4.2f * invScale

        canvas.drawRect(-hw, -hh, hw, hh, selShadowPaint)
        canvas.drawRect(-hw, -hh, hw, hh, selStrokePaint)

        fun drawEdgePill(cx: Float, cy: Float, horizontal: Boolean, active: Boolean) {
            val halfLen = 17f * invScale * if (active) 1.12f else 1f
            val halfThick = 5f * invScale * if (active) 1.12f else 1f
            if (horizontal) {
                tempStageRect.set(cx - halfLen, cy - halfThick, cx + halfLen, cy + halfThick)
            } else {
                tempStageRect.set(cx - halfThick, cy - halfLen, cx + halfThick, cy + halfLen)
            }
            if (active) {
                canvas.drawRoundRect(tempStageRect, halfThick, halfThick, activeHandleFillPaint)
                canvas.drawRoundRect(tempStageRect, halfThick, halfThick, activeHandleRingPaint)
            } else {
                canvas.drawRoundRect(tempStageRect, halfThick, halfThick, handleFillPaint)
                canvas.drawRoundRect(tempStageRect, halfThick, halfThick, handleBorderPaint)
            }
        }

        // 4 cardinal edge resize pill handles
        drawEdgePill(0f, -hh, horizontal = true, active = activeHandle == StageHandleHit.RESIZE_TOP)
        drawEdgePill(0f, hh, horizontal = true, active = activeHandle == StageHandleHit.RESIZE_BOTTOM)
        drawEdgePill(-hw, 0f, horizontal = false, active = activeHandle == StageHandleHit.RESIZE_LEFT)
        drawEdgePill(hw, 0f, horizontal = false, active = activeHandle == StageHandleHit.RESIZE_RIGHT)

        // Bottom-right circular corner resize handle
        val cornerR = 14f * invScale
        if (activeHandle == StageHandleHit.RESIZE_CORNER) {
            val ar = cornerR * 1.12f
            canvas.drawCircle(hw, hh, ar, activeHandleFillPaint)
            canvas.drawCircle(hw, hh, ar, activeHandleRingPaint)
        } else {
            canvas.drawCircle(hw, hh, cornerR, handleFillPaint)
            canvas.drawCircle(hw, hh, cornerR, handleBorderPaint)
        }

        // Bottom-left curved rotation arc
        val arcR = 23f * invScale
        tempArcRect.set(-hw - arcR, hh - arcR, -hw + arcR, hh + arcR)
        canvas.drawArc(tempArcRect, 102f, 66f, false, rotArcShadowPaint)
        canvas.drawArc(
            tempArcRect,
            102f,
            66f,
            false,
            if (activeHandle == StageHandleHit.ROTATE) activeRotArcPaint else rotArcPaint
        )

        canvas.restore()
    }

    fun drawPerspectiveOverlay(canvas: Canvas, layer: CanvasLayer, invScale: Float) {
        val pts = when (layer) {
            is TextLayer -> layer.perspectivePoints
            is ShapeLayer -> layer.perspectivePoints
            is ImageLayer -> layer.perspectivePoints
            else -> return
        }
        if (pts.size != 4) return
        canvas.save()
        canvas.translate(layer.x, layer.y)
        canvas.rotate(layer.rotation)
        overlayWirePaint.strokeWidth = 3f * invScale
        handleWarnPaint.strokeWidth = 3.5f * invScale

        for (i in 0..3) {
            tempPerspPts[i * 2] = (pts[i].x - 0.5f) * layer.width
            tempPerspPts[i * 2 + 1] = (pts[i].y - 0.5f) * layer.height
        }
        tempPath.reset()
        tempPath.moveTo(tempPerspPts[0], tempPerspPts[1])
        for (i in 1..3) tempPath.lineTo(tempPerspPts[i * 2], tempPerspPts[i * 2 + 1])
        tempPath.close()
        canvas.drawPath(tempPath, overlayWirePaint)

        val hr = 16f * invScale
        for (i in 0..3) {
            val cx = tempPerspPts[i * 2]
            val cy = tempPerspPts[i * 2 + 1]
            canvas.drawCircle(cx, cy, hr, handleFillPaint)
            canvas.drawCircle(cx, cy, hr, handleWarnPaint)
        }
        canvas.restore()
    }

    fun drawMaskOverlay(canvas: Canvas, layer: CanvasLayer, invScale: Float) {
        val pts = when (layer) {
            is TextLayer -> layer.maskPoints
            is ShapeLayer -> layer.maskPoints
            is ImageLayer -> layer.maskPoints
            else -> return
        }
        canvas.save()
        canvas.translate(layer.x, layer.y)
        canvas.rotate(layer.rotation)
        overlayWirePaint.strokeWidth = 3f * invScale
        handleWarnPaint.strokeWidth = 3f * invScale
        if (pts.size >= 2) {
            tempPath.reset()
            tempPath.moveTo((pts[0].x - 0.5f) * layer.width, (pts[0].y - 0.5f) * layer.height)
            for (i in 1 until pts.size) {
                tempPath.lineTo((pts[i].x - 0.5f) * layer.width, (pts[i].y - 0.5f) * layer.height)
            }
            if (pts.size >= 3) tempPath.close()
            canvas.drawPath(tempPath, overlayWirePaint)
        }
        val hr = 14f * invScale
        for (pt in pts) {
            val lx = (pt.x - 0.5f) * layer.width
            val ly = (pt.y - 0.5f) * layer.height
            canvas.drawCircle(lx, ly, hr, handleFillPaint)
            canvas.drawCircle(lx, ly, hr, handleWarnPaint)
        }
        canvas.restore()
    }

    fun drawBezierOverlay(
        canvas: Canvas,
        layer: BezierLayer,
        activeVertexIndex: Int,
        bezierActionMode: Int,
        invScale: Float
    ) {
        canvas.save()
        canvas.translate(layer.x, layer.y)
        canvas.rotate(layer.rotation)
        overlayWirePaint.strokeWidth = 2.5f * invScale
        handleWarnPaint.strokeWidth = 3f * invScale
        bezierCtrlStrokePaint.strokeWidth = 2.2f * invScale
        bezierCloseAnchorPaint.strokeWidth = 3.2f * invScale
        val hr = 14f * invScale
        for ((idx, anc) in layer.anchors.withIndex()) {
            val ax = (anc.x - 0.5f) * layer.width
            val ay = (anc.y - 0.5f) * layer.height
            val ix = (anc.ctrlInX - 0.5f) * layer.width
            val iy = (anc.ctrlInY - 0.5f) * layer.height
            val ox = (anc.ctrlOutX - 0.5f) * layer.width
            val oy = (anc.ctrlOutY - 0.5f) * layer.height
            canvas.drawLine(ix, iy, ax, ay, overlayWirePaint)
            canvas.drawLine(ax, ay, ox, oy, overlayWirePaint)
            canvas.drawCircle(ix, iy, hr * 0.65f, handleFillPaint)
            canvas.drawCircle(ix, iy, hr * 0.65f, bezierCtrlStrokePaint)
            canvas.drawCircle(ox, oy, hr * 0.65f, handleFillPaint)
            canvas.drawCircle(ox, oy, hr * 0.65f, bezierCtrlStrokePaint)
            val isSel = idx == activeVertexIndex
            val isCloseTarget = idx == 0 && !layer.closed && layer.anchors.size >= 3 && bezierActionMode == 0
            val r = if (isSel || isCloseTarget) hr * 1.15f else hr
            canvas.drawCircle(ax, ay, r, handleFillPaint)
            canvas.drawCircle(ax, ay, r, if (isCloseTarget) bezierCloseAnchorPaint else handleWarnPaint)
        }
        canvas.restore()
    }

    fun drawMixedGridOverlay(
        canvas: Canvas,
        grid: GridState,
        gridEditMode: Boolean,
        selectedGuideIsHorizontal: Boolean,
        selectedGuideIndex: Int,
        pw: Float,
        ph: Float,
        baseScale: Float,
        invScale: Float,
        drawLines: Boolean = true
    ) {
        if (drawLines) {
            val baseAlpha = ((grid.opacity.coerceIn(5, 100) / 100f) * 255f).roundToInt().coerceIn(8, 255)
            val rC = Color.red(grid.color)
            val gC = Color.green(grid.color)
            val bC = Color.blue(grid.color)

            canvas.save()
            canvas.clipRect(0f, 0f, pw, ph)
            if (grid.showPixelGrid) {
                var step = grid.size.coerceIn(8, 400).toFloat()
                while (step * baseScale < 8f) step *= 2f
                val subAlpha = if (grid.showGuides) (baseAlpha * 0.5f).roundToInt().coerceIn(8, 255) else baseAlpha
                gridPaint.color = Color.argb(subAlpha, rC, gC, bC)
                gridPaint.pathEffect = null
                gridPaint.strokeWidth = 1f * invScale
                val xLines = SnapEngine.computeAlignedAxisLines(pw, step)
                for (i in 1 until xLines.lastIndex) {
                    val gx = xLines[i]
                    canvas.drawLine(gx, 0f, gx, ph, gridPaint)
                }
                val yLines = SnapEngine.computeAlignedAxisLines(ph, step)
                for (j in 1 until yLines.lastIndex) {
                    val gy = yLines[j]
                    canvas.drawLine(0f, gy, pw, gy, gridPaint)
                }
                canvas.drawRect(0f, 0f, pw, ph, gridPaint)
            }

            if (grid.showGuides) {
                val activeGuideColor = Color.parseColor("#2F6BFF")
                for (i in grid.vGuides.indices) {
                    val gx = grid.vGuides[i] * pw
                    val isSel = gridEditMode && !selectedGuideIsHorizontal && selectedGuideIndex == i
                    gridPaint.color = if (isSel) activeGuideColor else Color.argb(baseAlpha, rC, gC, bC)
                    gridPaint.pathEffect = null
                    gridPaint.strokeWidth = (if (isSel) 2.2f else 1.25f) * invScale
                    canvas.drawLine(gx, 0f, gx, ph, gridPaint)
                }
                for (i in grid.hGuides.indices) {
                    val gy = grid.hGuides[i] * ph
                    val isSel = gridEditMode && selectedGuideIsHorizontal && selectedGuideIndex == i
                    gridPaint.color = if (isSel) activeGuideColor else Color.argb(baseAlpha, rC, gC, bC)
                    gridPaint.pathEffect = null
                    gridPaint.strokeWidth = (if (isSel) 2.2f else 1.25f) * invScale
                    canvas.drawLine(0f, gy, pw, gy, gridPaint)
                }
            }
            canvas.restore()
        }

        if (gridEditMode && grid.showGuides) {
            val hr = 9f * invScale
            gridEditHandleSelStrokePaint.strokeWidth = 2f * invScale
            handleBorderPaint.strokeWidth = 1.6f * invScale
            val denseMode = (grid.hGuides.size + grid.vGuides.size) > 40
            for (i in grid.vGuides.indices) {
                val isSel = !selectedGuideIsHorizontal && selectedGuideIndex == i
                if (denseMode && !isSel) continue
                val gx = grid.vGuides[i] * pw
                val strokeP = if (isSel) gridEditHandleSelStrokePaint else handleBorderPaint
                canvas.drawCircle(gx, 0f, hr, handleFillPaint)
                canvas.drawCircle(gx, 0f, hr, strokeP)
                canvas.drawCircle(gx, ph, hr, handleFillPaint)
                canvas.drawCircle(gx, ph, hr, strokeP)
            }
            for (i in grid.hGuides.indices) {
                val isSel = selectedGuideIsHorizontal && selectedGuideIndex == i
                if (denseMode && !isSel) continue
                val gy = grid.hGuides[i] * ph
                val strokeP = if (isSel) gridEditHandleSelStrokePaint else handleBorderPaint
                canvas.drawCircle(0f, gy, hr, handleFillPaint)
                canvas.drawCircle(0f, gy, hr, strokeP)
                canvas.drawCircle(pw, gy, hr, handleFillPaint)
                canvas.drawCircle(pw, gy, hr, strokeP)
            }
        }
    }

    fun drawBrushIndicatorOverlay(
        canvas: Canvas,
        pt: DrawPoint,
        toolMode: CanvasStageView.StageToolMode,
        warpSize: Float,
        retouchSize: Float,
        cutoutBrushRadius: Float,
        brushConfig: CanvasStageView.BrushConfig,
        brushPinLabel: String?,
        density: Float,
        invScale: Float
    ) {
        val diameter = when (toolMode) {
            CanvasStageView.StageToolMode.WARP -> warpSize
            CanvasStageView.StageToolMode.RETOUCH -> retouchSize
            CanvasStageView.StageToolMode.CUTOUT -> cutoutBrushRadius * 2f
            else -> brushConfig.width
        }
        val r = max(1f, diameter * 0.5f)
        val strokeThin = 1.5f * invScale
        brushDarkRingPaint.strokeWidth = strokeThin
        brushLightRingPaint.strokeWidth = strokeThin
        brushDotStrokePaint.strokeWidth = 1.2f * invScale

        val isPaintOrBitmapEraser =
            toolMode == CanvasStageView.StageToolMode.DRAW ||
            toolMode == CanvasStageView.StageToolMode.BITMAP_ERASER
        if (isPaintOrBitmapEraser) {
            canvas.drawCircle(pt.x, pt.y, r, brushBackingPaint)
            val preset = BrushEngine.presetOf(brushConfig.presetId)
            val previewColor = if (brushConfig.eraser) Color.WHITE else brushConfig.color
            val tipBmp = BrushEngine.getTintedTip(preset, diameter.coerceAtLeast(2f), brushConfig.hardness, previewColor, brushConfig.eraser)
            val alpha01 = BrushEngine.computePreviewAlpha01(brushConfig.opacity, brushConfig.flow)
            brushTipPaint.alpha = (alpha01 * 255f).roundToInt().coerceIn(3, 255)
            tempBoxRect.set(pt.x - r, pt.y - r, pt.x + r, pt.y + r)
            if (!tipBmp.isRecycled) {
                canvas.drawBitmap(tipBmp, null, tempBoxRect, brushTipPaint)
            }
            brushTipPaint.alpha = 255
        } else {
            brushGlowMatrix.reset()
            brushGlowMatrix.setScale(r, r)
            brushGlowMatrix.postTranslate(pt.x, pt.y)
            brushGlowShader.setLocalMatrix(brushGlowMatrix)
            brushGlowPaint.alpha = 255
            canvas.drawCircle(pt.x, pt.y, r, brushGlowPaint)
        }

        canvas.drawCircle(pt.x, pt.y, r + 1f * invScale, brushDarkRingPaint)
        canvas.drawCircle(pt.x, pt.y, r, brushLightRingPaint)

        if (isPaintOrBitmapEraser && BrushEngine.shouldDrawHardnessRing(brushConfig.hardness, isWarp = false)) {
            val hr = (r * (brushConfig.hardness.coerceIn(0, 100) / 100f)).coerceAtLeast(1.2f)
            val dashEffect = getCachedBrushHardnessDash(invScale)
            brushInnerDarkDashPaint.strokeWidth = 1.2f * invScale
            brushInnerDarkDashPaint.pathEffect = dashEffect
            brushInnerLightDashPaint.strokeWidth = 1.2f * invScale
            brushInnerLightDashPaint.pathEffect = dashEffect
            canvas.drawCircle(pt.x, pt.y, hr + 0.8f * invScale, brushInnerDarkDashPaint)
            canvas.drawCircle(pt.x, pt.y, hr, brushInnerLightDashPaint)
        }

        canvas.drawCircle(pt.x, pt.y, 2.5f * invScale, brushDotFillPaint)
        canvas.drawCircle(pt.x, pt.y, 2.5f * invScale, brushDotStrokePaint)

        if (!brushPinLabel.isNullOrEmpty()) {
            brushLabelTextPaint.textSize = 12f * invScale * density
            val tw = brushLabelTextPaint.measureText(brushPinLabel) + 14f * invScale * density
            val th = 22f * invScale * density
            val ty = pt.y + r + 10f * invScale * density
            tempBoxRect.set(pt.x - tw * 0.5f, ty, pt.x + tw * 0.5f, ty + th)
            val corner = 6f * invScale * density
            canvas.drawRoundRect(tempBoxRect, corner, corner, brushLabelBgPaint)
            canvas.drawText(brushPinLabel, pt.x, ty + th * 0.72f, brushLabelTextPaint)
        }
    }

    fun drawSmartGuidesOverlay(
        canvas: Canvas,
        guides: List<SmartGuideLine>,
        invScale: Float
    ) {
        if (guides.isEmpty()) return
        smartGuideSolidPaint.strokeWidth = 1.6f * invScale
        smartGuideDashPaint.strokeWidth = 1.5f * invScale
        if (kotlin.math.abs(invScale - cachedSmartDashInvScale) > 0.002f) {
            cachedSmartDashInvScale = invScale
            tempSmartDash2[0] = 9f * invScale
            tempSmartDash2[1] = 7f * invScale
            smartGuideDashPaint.pathEffect = DashPathEffect(tempSmartDash2, 0f)
        }
        val tick = 4.5f * invScale
        for (i in guides.indices) {
            val g = guides[i]
            val p = if (g.isCanvasOrCenter) smartGuideDashPaint else smartGuideSolidPaint
            if (g.isHorizontal) {
                canvas.drawLine(g.startSpan, g.coord, g.endSpan, g.coord, p)
                if (!g.isCanvasOrCenter) {
                    canvas.drawLine(g.startSpan, g.coord - tick, g.startSpan, g.coord + tick, smartGuideSolidPaint)
                    canvas.drawLine(g.endSpan, g.coord - tick, g.endSpan, g.coord + tick, smartGuideSolidPaint)
                }
            } else {
                canvas.drawLine(g.coord, g.startSpan, g.coord, g.endSpan, p)
                if (!g.isCanvasOrCenter) {
                    canvas.drawLine(g.coord - tick, g.startSpan, g.coord + tick, g.startSpan, smartGuideSolidPaint)
                    canvas.drawLine(g.coord - tick, g.endSpan, g.coord + tick, g.endSpan, smartGuideSolidPaint)
                }
            }
        }
    }

    fun drawSizeSnapOverlay(
        canvas: Canvas,
        activeLayer: CanvasLayer,
        matchedW: Boolean,
        matchedH: Boolean,
        refWBounds: com.tzeronehub.imagetools.tzphotoedit.engine.LayerTransformMath.LayerBounds?,
        refHBounds: com.tzeronehub.imagetools.tzphotoedit.engine.LayerTransformMath.LayerBounds?,
        invScale: Float
    ) {
        if (!matchedW && !matchedH) return
        smartGuideSolidPaint.strokeWidth = 1.5f * invScale
        val tick = 5f * invScale
        val gap = 10f * invScale

        fun drawWidthDimension(left: Float, right: Float, y: Float, label: String) {
            canvas.drawLine(left, y, right, y, smartGuideSolidPaint)
            canvas.drawLine(left, y - tick, left, y + tick, smartGuideSolidPaint)
            canvas.drawLine(right, y - tick, right, y + tick, smartGuideSolidPaint)
            if (label.isNotEmpty()) {
                brushLabelTextPaint.textSize = 10.5f * invScale
                val tw = brushLabelTextPaint.measureText(label) + 10f * invScale
                val th = 16f * invScale
                val mx = (left + right) * 0.5f
                tempBoxRect.set(mx - tw * 0.5f, y - th - 3f * invScale, mx + tw * 0.5f, y - 3f * invScale)
                brushLabelBgPaint.color = Color.argb(215, 47, 107, 255)
                canvas.drawRoundRect(tempBoxRect, 4f * invScale, 4f * invScale, brushLabelBgPaint)
                brushLabelBgPaint.color = Color.argb(190, 16, 16, 20)
                canvas.drawText(label, mx, y - 6.5f * invScale, brushLabelTextPaint)
            }
        }

        fun drawHeightDimension(top: Float, bottom: Float, x: Float, label: String) {
            canvas.drawLine(x, top, x, bottom, smartGuideSolidPaint)
            canvas.drawLine(x - tick, top, x + tick, top, smartGuideSolidPaint)
            canvas.drawLine(x - tick, bottom, x + tick, bottom, smartGuideSolidPaint)
            if (label.isNotEmpty()) {
                brushLabelTextPaint.textSize = 10.5f * invScale
                val tw = brushLabelTextPaint.measureText(label) + 10f * invScale
                val th = 16f * invScale
                val my = (top + bottom) * 0.5f
                tempBoxRect.set(x + 4f * invScale, my - th * 0.5f, x + 4f * invScale + tw, my + th * 0.5f)
                brushLabelBgPaint.color = Color.argb(215, 47, 107, 255)
                canvas.drawRoundRect(tempBoxRect, 4f * invScale, 4f * invScale, brushLabelBgPaint)
                brushLabelBgPaint.color = Color.argb(190, 16, 16, 20)
                canvas.drawText(label, tempBoxRect.centerX(), my + 3.5f * invScale, brushLabelTextPaint)
            }
        }

        val (hw, hh) = com.tzeronehub.imagetools.tzphotoedit.engine.LayerTransformMath.rotatedHalfExtents(
            activeLayer.width,
            activeLayer.height,
            activeLayer.rotation
        )
        if (matchedW && refWBounds != null) {
            val wPx = "${activeLayer.width.roundToInt()}"
            drawWidthDimension(activeLayer.x - hw, activeLayer.x + hw, activeLayer.y + hh + gap, "W $wPx")
            drawWidthDimension(refWBounds.left, refWBounds.right, refWBounds.bottom + gap, "")
        }
        if (matchedH && refHBounds != null) {
            val hPx = "${activeLayer.height.roundToInt()}"
            drawHeightDimension(activeLayer.y - hh, activeLayer.y + hh, activeLayer.x + hw + gap, "H $hPx")
            drawHeightDimension(refHBounds.top, refHBounds.bottom, refHBounds.right + gap, "")
        }
    }

    private fun expandedWarpBmpToCanvas(layer: ImageLayer, session: WarpEngine.WarpSession, bx: Float, by: Float): Pair<Float, Float> {
        val bw = session.workBmp.width.coerceAtLeast(1).toFloat()
        val bh = session.workBmp.height.coerceAtLeast(1).toFloat()
        val u = bx / bw
        val v = by / bh
        val lx = ((if (layer.flipH) 1f - u else u) - 0.5f) * session.paddedCanvasW
        val ly = ((if (layer.flipV) 1f - v else v) - 0.5f) * session.paddedCanvasH
        val rad = layer.rotation * PI / 180.0
        val cx = layer.x + (lx * cos(rad) - ly * sin(rad)).toFloat()
        val cy = layer.y + (lx * sin(rad) + ly * cos(rad)).toFloat()
        return cx to cy
    }

    private fun expandedWarpBmpToCanvas(layer: ImageLayer, session: WarpEngine.WarpSession, p: PointF): Pair<Float, Float> =
        expandedWarpBmpToCanvas(layer, session, p.x, p.y)

    private fun drawLayerSelectionOutline(canvas: Canvas, layer: ImageLayer, invScale: Float) {
        cutoutDarkUnderPaint.strokeWidth = 2.6f * invScale
        cutoutLinePaint.strokeWidth = 1.9f * invScale
        cutoutLinePaint.pathEffect = getCachedCutoutDash(invScale, 0f)

        canvas.save()
        canvas.translate(layer.x, layer.y)
        if (layer.rotation != 0f) canvas.rotate(layer.rotation)
        canvas.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)
        tempStageRect.set(-layer.width * 0.5f, -layer.height * 0.5f, layer.width * 0.5f, layer.height * 0.5f)
        canvas.drawRect(tempStageRect, cutoutDarkUnderPaint)
        canvas.drawRect(tempStageRect, cutoutLinePaint)
        canvas.restore()
    }

    fun drawWarpOverlay(
        canvas: Canvas,
        layer: ImageLayer,
        warpSession: WarpEngine.WarpSession?,
        warpMode: WarpEngine.WarpMode,
        invScale: Float,
        visible: Boolean = true
    ) {
        val sess = warpSession ?: return
        if (warpMode != WarpEngine.WarpMode.PAPER || sess.gridPts.size != WarpEngine.GRID_N * WarpEngine.GRID_N) {
            if (!visible) return
            val r = sess.imgRectInBmp
            if (r.width() > 1f && r.height() > 1f) {
                val c0 = expandedWarpBmpToCanvas(layer, sess, r.left, r.top)
                val c1 = expandedWarpBmpToCanvas(layer, sess, r.right, r.top)
                val c2 = expandedWarpBmpToCanvas(layer, sess, r.right, r.bottom)
                val c3 = expandedWarpBmpToCanvas(layer, sess, r.left, r.bottom)
                tempPath.reset()
                tempPath.moveTo(c0.first, c0.second)
                tempPath.lineTo(c1.first, c1.second)
                tempPath.lineTo(c2.first, c2.second)
                tempPath.lineTo(c3.first, c3.second)
                tempPath.close()
                cutoutDarkUnderPaint.strokeWidth = 2.6f * invScale
                cutoutLinePaint.strokeWidth = 1.9f * invScale
                cutoutLinePaint.pathEffect = getCachedCutoutDash(invScale, 0f)
                canvas.drawPath(tempPath, cutoutDarkUnderPaint)
                canvas.drawPath(tempPath, cutoutLinePaint)
            }
            return
        }

        if (visible) {
            val r = sess.imgRectInBmp
            if (r.width() > 1f && r.height() > 1f) {
                val c0 = expandedWarpBmpToCanvas(layer, sess, r.left, r.top)
                val c1 = expandedWarpBmpToCanvas(layer, sess, r.right, r.top)
                val c2 = expandedWarpBmpToCanvas(layer, sess, r.right, r.bottom)
                val c3 = expandedWarpBmpToCanvas(layer, sess, r.left, r.bottom)
                tempPath.reset()
                tempPath.moveTo(c0.first, c0.second)
                tempPath.lineTo(c1.first, c1.second)
                tempPath.lineTo(c2.first, c2.second)
                tempPath.lineTo(c3.first, c3.second)
                tempPath.close()
                cutoutDarkUnderPaint.strokeWidth = 2.6f * invScale
                cutoutLinePaint.strokeWidth = 1.9f * invScale
                cutoutLinePaint.pathEffect = getCachedCutoutDash(invScale, 0f)
                canvas.drawPath(tempPath, cutoutDarkUnderPaint)
                canvas.drawPath(tempPath, cutoutLinePaint)
            }
        }

        // Paper 4x4 mesh grid remains visible even when the outer subject selection outline is hidden
        val pts = sess.gridPts
        warpMeshLinePaint.strokeWidth = 1.8f * invScale
        val n = WarpEngine.GRID_N
        for (r in 0 until n) {
            tempPath.reset()
            for (c in 0 until n) {
                val (cx, cy) = expandedWarpBmpToCanvas(layer, sess, pts[r * n + c])
                if (c == 0) tempPath.moveTo(cx, cy) else tempPath.lineTo(cx, cy)
            }
            canvas.drawPath(tempPath, warpMeshLinePaint)
        }
        for (c in 0 until n) {
            tempPath.reset()
            for (r in 0 until n) {
                val (cx, cy) = expandedWarpBmpToCanvas(layer, sess, pts[r * n + c])
                if (r == 0) tempPath.moveTo(cx, cy) else tempPath.lineTo(cx, cy)
            }
            canvas.drawPath(tempPath, warpMeshLinePaint)
        }
        val hr = 10f * invScale
        for (p in pts) {
            val (cx, cy) = expandedWarpBmpToCanvas(layer, sess, p)
            canvas.drawCircle(cx, cy, hr, handleFillPaint)
            canvas.drawCircle(cx, cy, hr, warpMeshLinePaint)
        }
    }

    private fun layerBmpToCanvas(layer: ImageLayer, bw: Float, bh: Float, bx: Float, by: Float): Pair<Float, Float> {
        val u = bx / bw.coerceAtLeast(1f)
        val v = by / bh.coerceAtLeast(1f)
        val lx = ((if (layer.flipH) 1f - u else u) - 0.5f) * layer.width
        val ly = ((if (layer.flipV) 1f - v else v) - 0.5f) * layer.height
        val rad = layer.rotation * PI / 180.0
        val cx = layer.x + (lx * cos(rad) - ly * sin(rad)).toFloat()
        val cy = layer.y + (lx * sin(rad) + ly * cos(rad)).toFloat()
        return cx to cy
    }

    fun drawCutoutOverlay(
        canvas: Canvas,
        layer: ImageLayer,
        cutoutSession: CutoutEngine.CutoutSession?,
        cutoutMode: CutoutEngine.CutoutMode,
        cutoutPolyPts: List<PointF>,
        cutoutDragStartBmp: PointF?,
        cutoutDragCurBmp: PointF?,
        invScale: Float,
        visible: Boolean = true,
        antsPhase: Float = 0f,
        highContrastAnts: Boolean = true
    ) {
        cutoutDarkUnderPaint.alpha = if (highContrastAnts) 205 else 90
        cutoutLinePaint.alpha = if (highContrastAnts) 255 else 195
        if (visible) {
            drawLayerSelectionOutline(canvas, layer, invScale)
        }
        val sess = cutoutSession ?: return
        if (sess.hasMask && !sess.overlayBmp.isRecycled) {
            canvas.save()
            canvas.translate(layer.x, layer.y)
            if (layer.rotation != 0f) canvas.rotate(layer.rotation)
            canvas.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)
            tempStageRect.set(-layer.width * 0.5f, -layer.height * 0.5f, layer.width * 0.5f, layer.height * 0.5f)
            canvas.drawBitmap(sess.overlayBmp, null, tempStageRect, null)
            canvas.restore()
        }

        val bw = sess.w.toFloat().coerceAtLeast(1f)
        val bh = sess.h.toFloat().coerceAtLeast(1f)
        cutoutDarkUnderPaint.strokeWidth = (if (highContrastAnts) 2.8f else 1.8f) * invScale
        cutoutLinePaint.strokeWidth = 2f * invScale
        cutoutLinePaint.pathEffect = getCachedCutoutDash(invScale, antsPhase)

        if (cutoutPolyPts.isNotEmpty()) {
            tempPath.reset()
            cutoutPolyPts.forEachIndexed { idx, pt ->
                val (cx, cy) = layerBmpToCanvas(layer, bw, bh, pt.x, pt.y)
                if (idx == 0) tempPath.moveTo(cx, cy) else tempPath.lineTo(cx, cy)
            }
            canvas.drawPath(tempPath, cutoutDarkUnderPaint)
            canvas.drawPath(tempPath, cutoutLinePaint)
            if (cutoutMode == CutoutEngine.CutoutMode.POLYGON) {
                val p0 = layerBmpToCanvas(layer, bw, bh, cutoutPolyPts[0].x, cutoutPolyPts[0].y)
                canvas.drawCircle(p0.first, p0.second, 9f * invScale, handleFillPaint)
                canvas.drawCircle(p0.first, p0.second, 9f * invScale, cutoutLinePaint)
                for (i in 1 until cutoutPolyPts.size) {
                    val pi = layerBmpToCanvas(layer, bw, bh, cutoutPolyPts[i].x, cutoutPolyPts[i].y)
                    canvas.drawCircle(pi.first, pi.second, 5f * invScale, handleFillPaint)
                }
            }
        }

        if (cutoutDragStartBmp != null && cutoutDragCurBmp != null) {
            val minX = min(cutoutDragStartBmp.x, cutoutDragCurBmp.x)
            val minY = min(cutoutDragStartBmp.y, cutoutDragCurBmp.y)
            val maxX = max(cutoutDragStartBmp.x, cutoutDragCurBmp.x)
            val maxY = max(cutoutDragStartBmp.y, cutoutDragCurBmp.y)
            canvas.save()
            canvas.translate(layer.x, layer.y)
            if (layer.rotation != 0f) canvas.rotate(layer.rotation)
            canvas.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)
            tempBoxRect.set(
                (minX / bw - 0.5f) * layer.width,
                (minY / bh - 0.5f) * layer.height,
                (maxX / bw - 0.5f) * layer.width,
                (maxY / bh - 0.5f) * layer.height
            )
            if (cutoutMode == CutoutEngine.CutoutMode.RECT) {
                canvas.drawRect(tempBoxRect, cutoutFillPaint)
                canvas.drawRect(tempBoxRect, cutoutDarkUnderPaint)
                canvas.drawRect(tempBoxRect, cutoutLinePaint)
            } else if (cutoutMode == CutoutEngine.CutoutMode.ELLIPSE) {
                canvas.drawOval(tempBoxRect, cutoutFillPaint)
                canvas.drawOval(tempBoxRect, cutoutDarkUnderPaint)
                canvas.drawOval(tempBoxRect, cutoutLinePaint)
            }
            canvas.restore()
        }
    }

    fun drawRetouchOverlay(
        canvas: Canvas,
        layer: ImageLayer,
        dirtyBmpRect: RectF?,
        bmpW: Int,
        bmpH: Int,
        visible: Boolean,
        invScale: Float
    ) {
        val bw = bmpW.coerceAtLeast(1).toFloat()
        val bh = bmpH.coerceAtLeast(1).toFloat()
        cutoutDarkUnderPaint.strokeWidth = 2.6f * invScale
        cutoutLinePaint.strokeWidth = 1.9f * invScale
        cutoutLinePaint.pathEffect = getCachedCutoutDash(invScale, 0f)

        canvas.save()
        canvas.translate(layer.x, layer.y)
        if (layer.rotation != 0f) canvas.rotate(layer.rotation)
        canvas.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)

        if (visible) {
            tempStageRect.set(-layer.width * 0.5f, -layer.height * 0.5f, layer.width * 0.5f, layer.height * 0.5f)
            canvas.drawRect(tempStageRect, cutoutDarkUnderPaint)
            canvas.drawRect(tempStageRect, cutoutLinePaint)
        }

        if (dirtyBmpRect != null && !dirtyBmpRect.isEmpty) {
            tempBoxRect.set(
                (dirtyBmpRect.left / bw - 0.5f) * layer.width,
                (dirtyBmpRect.top / bh - 0.5f) * layer.height,
                (dirtyBmpRect.right / bw - 0.5f) * layer.width,
                (dirtyBmpRect.bottom / bh - 0.5f) * layer.height
            )
            canvas.drawRect(tempBoxRect, retouchFillPaint)
            canvas.drawRect(tempBoxRect, cutoutDarkUnderPaint)
            canvas.drawRect(tempBoxRect, cutoutLinePaint)
        }
        canvas.restore()
    }

    fun drawMultiSelectionOverlay(
        canvas: Canvas,
        layers: List<CanvasLayer>,
        selectedIds: Set<String>,
        invScale: Float,
        previewRotationDeg: Float = 0f,
        previewCenterX: Float = Float.NaN,
        previewCenterY: Float = Float.NaN,
        previewWidth: Float = 0f,
        previewHeight: Float = 0f,
        activeHandle: StageHandleHit = StageHandleHit.NONE,
        effectivelyHiddenIds: Set<String> = emptySet()
    ) {
        if (selectedIds.size < 2) return
        tempMultiSelectedLayers.clear()
        for (layer in layers) {
            if (layer.id in selectedIds && !layer.hidden && layer.id !in effectivelyHiddenIds) {
                tempMultiSelectedLayers.add(layer)
            }
        }
        if (tempMultiSelectedLayers.isEmpty()) return

        selShadowPaint.strokeWidth = 2.8f * invScale
        selStrokePaint.strokeWidth = 1.6f * invScale
        for (layer in tempMultiSelectedLayers) {
            canvas.save()
            canvas.translate(layer.x, layer.y)
            canvas.rotate(layer.rotation)
            val hw = layer.width * 0.5f
            val hh = layer.height * 0.5f
            canvas.drawRect(-hw, -hh, hw, hh, selShadowPaint)
            canvas.drawRect(-hw, -hh, hw, hh, selStrokePaint)
            canvas.restore()
        }

        val pad = 0f
        val boxCx: Float
        val boxCy: Float
        val boxHw: Float
        val boxHh: Float
        val rotDeg: Float
        if (previewWidth > 0f && previewHeight > 0f && !previewCenterX.isNaN() && !previewCenterY.isNaN()) {
            boxCx = previewCenterX
            boxCy = previewCenterY
            boxHw = previewWidth * 0.5f + pad
            boxHh = previewHeight * 0.5f + pad
            rotDeg = previewRotationDeg
        } else {
            val union = MultiSelectAndArtboardMath.computeLayersUnionBounds(tempMultiSelectedLayers) ?: return
            boxCx = union.centerX
            boxCy = union.centerY
            boxHw = union.width * 0.5f + pad
            boxHh = union.height * 0.5f + pad
            rotDeg = 0f
        }

        canvas.save()
        canvas.translate(boxCx, boxCy)
        if (rotDeg != 0f) canvas.rotate(rotDeg)

        selShadowPaint.strokeWidth = 3.2f * invScale
        selStrokePaint.strokeWidth = 1.8f * invScale
        handleBorderPaint.strokeWidth = 1.8f * invScale
        activeHandleRingPaint.strokeWidth = 2.4f * invScale
        rotArcShadowPaint.strokeWidth = 5.8f * invScale
        rotArcPaint.strokeWidth = 3.4f * invScale
        activeRotArcPaint.strokeWidth = 4.2f * invScale

        tempBoxRect.set(-boxHw, -boxHh, boxHw, boxHh)
        canvas.drawRect(tempBoxRect, selShadowPaint)
        canvas.drawRect(tempBoxRect, selStrokePaint)

        fun drawEdgePill(cx: Float, cy: Float, horizontal: Boolean, active: Boolean) {
            val halfLen = 17f * invScale * if (active) 1.12f else 1f
            val halfThick = 5f * invScale * if (active) 1.12f else 1f
            if (horizontal) {
                tempStageRect.set(cx - halfLen, cy - halfThick, cx + halfLen, cy + halfThick)
            } else {
                tempStageRect.set(cx - halfThick, cy - halfLen, cx + halfThick, cy + halfLen)
            }
            if (active) {
                canvas.drawRoundRect(tempStageRect, halfThick, halfThick, activeHandleFillPaint)
                canvas.drawRoundRect(tempStageRect, halfThick, halfThick, activeHandleRingPaint)
            } else {
                canvas.drawRoundRect(tempStageRect, halfThick, halfThick, handleFillPaint)
                canvas.drawRoundRect(tempStageRect, halfThick, halfThick, handleBorderPaint)
            }
        }

        // 4 cardinal edge resize pill handles matching single-select
        drawEdgePill(0f, -boxHh, horizontal = true, active = activeHandle == StageHandleHit.RESIZE_TOP)
        drawEdgePill(0f, boxHh, horizontal = true, active = activeHandle == StageHandleHit.RESIZE_BOTTOM)
        drawEdgePill(-boxHw, 0f, horizontal = false, active = activeHandle == StageHandleHit.RESIZE_LEFT)
        drawEdgePill(boxHw, 0f, horizontal = false, active = activeHandle == StageHandleHit.RESIZE_RIGHT)

        // Bottom-right circular corner resize handle matching single-select
        val cornerR = 14f * invScale
        if (activeHandle == StageHandleHit.RESIZE_CORNER) {
            val ar = cornerR * 1.12f
            canvas.drawCircle(boxHw, boxHh, ar, activeHandleFillPaint)
            canvas.drawCircle(boxHw, boxHh, ar, activeHandleRingPaint)
        } else {
            canvas.drawCircle(boxHw, boxHh, cornerR, handleFillPaint)
            canvas.drawCircle(boxHw, boxHh, cornerR, handleBorderPaint)
        }

        // Bottom-left curved rotation arc matching single-select
        val arcR = 23f * invScale
        tempArcRect.set(-boxHw - arcR, boxHh - arcR, -boxHw + arcR, boxHh + arcR)
        canvas.drawArc(tempArcRect, 102f, 66f, false, rotArcShadowPaint)
        canvas.drawArc(
            tempArcRect,
            102f,
            66f,
            false,
            if (activeHandle == StageHandleHit.ROTATE) activeRotArcPaint else rotArcPaint
        )

        canvas.restore()
    }

    fun drawMarqueeOverlay(canvas: Canvas, rect: RectF, invScale: Float) {
        val left = min(rect.left, rect.right)
        val top = min(rect.top, rect.bottom)
        val right = max(rect.left, rect.right)
        val bottom = max(rect.top, rect.bottom)
        tempBoxRect.set(left, top, right, bottom)
        canvas.drawRect(tempBoxRect, marqueeFillPaint)
        selShadowPaint.strokeWidth = 2.6f * invScale
        marqueeStrokePaint.strokeWidth = 1.8f * invScale
        marqueeStrokePaint.pathEffect = getCachedCutoutDash(invScale, 0f)
        canvas.drawRect(tempBoxRect, selShadowPaint)
        canvas.drawRect(tempBoxRect, marqueeStrokePaint)
        marqueeStrokePaint.pathEffect = null
    }

    fun drawShapeBuilderOverlay(
        canvas: Canvas,
        session: VectorBooleanEngine.ShapeBuilderSession,
        invScale: Float
    ) {
        val isSubtract = session.mode == ShapeBuilderMode.SUBTRACT
        val accent = if (isSubtract) Color.parseColor("#EF4444") else Color.parseColor("#2F6BFF")
        for (cell in session.cells) {
            if (cell.deleted) continue
            val isHi = cell.id in session.highlightedCellIds
            if (isHi) {
                sbCellFillPaint.color = Color.argb(125, Color.red(accent), Color.green(accent), Color.blue(accent))
                sbCellStrokePaint.color = accent
                sbCellStrokePaint.strokeWidth = 2.8f * invScale
                sbCellStrokePaint.pathEffect = null
            } else {
                sbCellFillPaint.color = Color.argb(72, Color.red(cell.previewColor), Color.green(cell.previewColor), Color.blue(cell.previewColor))
                sbCellStrokePaint.color = Color.argb(215, 47, 107, 255)
                sbCellStrokePaint.strokeWidth = 1.6f * invScale
                sbCellStrokePaint.pathEffect = getCachedCutoutDash(invScale, 0f)
            }
            canvas.drawPath(cell.path, sbCellFillPaint)
            selShadowPaint.strokeWidth = 2.2f * invScale
            canvas.drawPath(cell.path, selShadowPaint)
            canvas.drawPath(cell.path, sbCellStrokePaint)
        }
        sbCellStrokePaint.pathEffect = null

        val trail = session.dragTrailPoints
        if (trail.size >= 2) {
            tempPath.reset()
            tempPath.moveTo(trail[0].first, trail[0].second)
            for (i in 1 until trail.size) {
                tempPath.lineTo(trail[i].first, trail[i].second)
            }
            sbTrailPaint.color = Color.argb(170, 255, 255, 255)
            sbTrailPaint.strokeWidth = 7f * invScale
            canvas.drawPath(tempPath, sbTrailPaint)
            sbTrailPaint.color = accent
            sbTrailPaint.strokeWidth = 4f * invScale
            canvas.drawPath(tempPath, sbTrailPaint)
        }
    }

    fun drawArtboardFrames(
        canvas: Canvas,
        artboards: List<ArtboardState>,
        activeArtboardId: String,
        selectArtboardMode: Boolean,
        artboardTransformUnlocked: Boolean = false,
        invScale: Float,
        activeArtboardCorner: MultiSelectAndArtboardMath.ArtboardResizeCorner? = null
    ) {
        artboardFramePaint.color = Color.argb(185, 148, 163, 184)
        artboardFramePaint.strokeWidth = 1.25f * invScale
        for (ab in artboards) {
            val isActive = ab.id == activeArtboardId
            val left = ab.x
            val top = ab.y
            val right = ab.x + ab.width
            val bottom = ab.y + ab.height
            tempBoxRect.set(left, top, right, bottom)
            val isShapedAb = ab.background.circular ||
                com.tzeronehub.imagetools.tzphotoedit.engine.PixelLabRenderer.hasBgCornerRadius(
                    ab.background,
                    ab.width.toFloat(),
                    ab.height.toFloat()
                )
            if (!isShapedAb) {
                canvas.drawRect(tempBoxRect, artboardFramePaint)
            }

            if (selectArtboardMode && isActive) {
                selShadowPaint.strokeWidth = 3.2f * invScale
                selStrokePaint.strokeWidth = 1.8f * invScale
                if (isShapedAb && !artboardTransformUnlocked) {
                    if (com.tzeronehub.imagetools.tzphotoedit.engine.PixelLabRenderer.buildArtboardClipPath(
                            ab.background,
                            ab.width.toFloat(),
                            ab.height.toFloat(),
                            tempPath,
                            tempStageRect,
                            tempArtboardRadii8
                        )
                    ) {
                        canvas.save()
                        canvas.translate(left, top)
                        canvas.drawPath(tempPath, selShadowPaint)
                        canvas.drawPath(tempPath, selStrokePaint)
                        canvas.restore()
                    } else {
                        canvas.drawRect(tempBoxRect, selShadowPaint)
                        canvas.drawRect(tempBoxRect, selStrokePaint)
                    }
                } else {
                    canvas.drawRect(tempBoxRect, selShadowPaint)
                    canvas.drawRect(tempBoxRect, selStrokePaint)
                }
            }

            if (selectArtboardMode && isActive && artboardTransformUnlocked) {
                handleBorderPaint.strokeWidth = 1.8f * invScale
                activeHandleRingPaint.strokeWidth = 2.4f * invScale
                val cornerR = 13.5f * invScale
                val midX = (left + right) * 0.5f
                val midY = (top + bottom) * 0.5f

                fun drawArtboardCornerCircle(
                    hx: Float,
                    hy: Float,
                    corner: MultiSelectAndArtboardMath.ArtboardResizeCorner
                ) {
                    if (activeArtboardCorner == corner) {
                        val ar = cornerR * 1.12f
                        canvas.drawCircle(hx, hy, ar, activeHandleFillPaint)
                        canvas.drawCircle(hx, hy, ar, activeHandleRingPaint)
                    } else {
                        canvas.drawCircle(hx, hy, cornerR, handleFillPaint)
                        canvas.drawCircle(hx, hy, cornerR, handleBorderPaint)
                    }
                }

                fun drawArtboardEdgePill(
                    cx: Float,
                    cy: Float,
                    horizontal: Boolean,
                    corner: MultiSelectAndArtboardMath.ArtboardResizeCorner
                ) {
                    val active = activeArtboardCorner == corner
                    val halfLen = 17f * invScale * if (active) 1.12f else 1f
                    val halfThick = 5f * invScale * if (active) 1.12f else 1f
                    if (horizontal) {
                        tempStageRect.set(cx - halfLen, cy - halfThick, cx + halfLen, cy + halfThick)
                    } else {
                        tempStageRect.set(cx - halfThick, cy - halfLen, cx + halfThick, cy + halfLen)
                    }
                    if (active) {
                        canvas.drawRoundRect(tempStageRect, halfThick, halfThick, activeHandleFillPaint)
                        canvas.drawRoundRect(tempStageRect, halfThick, halfThick, activeHandleRingPaint)
                    } else {
                        canvas.drawRoundRect(tempStageRect, halfThick, halfThick, handleFillPaint)
                        canvas.drawRoundRect(tempStageRect, halfThick, halfThick, handleBorderPaint)
                    }
                }

                // 4 corner circular handles
                drawArtboardCornerCircle(left, top, MultiSelectAndArtboardMath.ArtboardResizeCorner.TOP_LEFT)
                drawArtboardCornerCircle(right, top, MultiSelectAndArtboardMath.ArtboardResizeCorner.TOP_RIGHT)
                drawArtboardCornerCircle(left, bottom, MultiSelectAndArtboardMath.ArtboardResizeCorner.BOTTOM_LEFT)
                drawArtboardCornerCircle(right, bottom, MultiSelectAndArtboardMath.ArtboardResizeCorner.BOTTOM_RIGHT)

                // 4 cardinal side pill handles matching text/element bounding boxes
                drawArtboardEdgePill(midX, top, horizontal = true, corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.TOP)
                drawArtboardEdgePill(midX, bottom, horizontal = true, corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.BOTTOM)
                drawArtboardEdgePill(left, midY, horizontal = false, corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.LEFT)
                drawArtboardEdgePill(right, midY, horizontal = false, corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.RIGHT)
            }
        }
    }

    fun drawArtboardTitlesScreenSpace(
        canvas: Canvas,
        artboards: List<ArtboardState>,
        activeArtboardId: String,
        stageLeft: Float,
        stageTop: Float,
        baseScale: Float,
        viewWidth: Float,
        viewHeight: Float,
        density: Float,
        isDarkTheme: Boolean,
        outTitleHitRects: MutableList<Pair<String, RectF>>? = null
    ) {
        outTitleHitRects?.clear()
        if (artboards.size < 2) return
        val margin = 8f * density
        val padH = 8f * density
        val pillH = 20f * density
        val cornerR = 6f * density
        artboardScreenBadgeTextPaint.textSize = 11f * density
        artboardScreenBadgeTextPaint.letterSpacing = 0.02f
        artboardScreenBadgeStrokePaint.strokeWidth = 1f * density

        val fm = artboardScreenBadgeTextPaint.fontMetrics
        val textBaselineOffset = (pillH - (fm.descent - fm.ascent)) * 0.5f - fm.ascent

        for (ab in artboards) {
            val left = stageLeft + ab.x * baseScale
            val top = stageTop + ab.y * baseScale
            val right = stageLeft + (ab.x + ab.width) * baseScale
            val bottom = stageTop + (ab.y + ab.height) * baseScale
            if (right < -margin || left > viewWidth + margin || bottom < -pillH - margin || top > viewHeight + margin) {
                continue
            }

            val label = "${ab.name}  ·  ${ab.width}×${ab.height}"
            val tw = artboardScreenBadgeTextPaint.measureText(label) + padH * 2f

            var bx = left
            if (bx < margin && right > margin * 2f) {
                bx = min(margin, max(left, right - tw))
            }
            if (bx + tw > viewWidth - margin && left < viewWidth - margin * 2f) {
                bx = max(left, viewWidth - tw - margin)
            }

            var by = top - pillH - 6f * density
            if (by < margin && bottom > pillH + margin * 2f) {
                by = min(bottom - pillH - margin, margin)
            } else if (by > viewHeight - pillH - margin && top < viewHeight - margin) {
                by = max(top, viewHeight - pillH - margin)
            }

            val isSelected = ab.id == activeArtboardId
            artboardScreenBadgeBgPaint.color = if (isSelected) {
                Color.parseColor("#2563EB")
            } else if (isDarkTheme) {
                Color.argb(232, 30, 34, 42)
            } else {
                Color.argb(236, 30, 41, 59)
            }
            artboardScreenBadgeStrokePaint.color = if (isSelected) {
                Color.parseColor("#60A5FA")
            } else {
                Color.argb(150, 148, 163, 184)
            }

            tempStageRect.set(bx, by, bx + tw, by + pillH)
            canvas.drawRoundRect(tempStageRect, cornerR, cornerR, artboardScreenBadgeBgPaint)
            canvas.drawRoundRect(tempStageRect, cornerR, cornerR, artboardScreenBadgeStrokePaint)
            canvas.drawText(label, bx + padH, by + textBaselineOffset, artboardScreenBadgeTextPaint)
            outTitleHitRects?.add(ab.id to RectF(tempStageRect))
        }
    }
}
