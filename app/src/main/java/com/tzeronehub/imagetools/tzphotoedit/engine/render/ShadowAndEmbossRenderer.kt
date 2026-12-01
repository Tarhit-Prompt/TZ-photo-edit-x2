package com.tzeronehub.imagetools.tzphotoedit.engine.render

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import com.tzeronehub.imagetools.tzphotoedit.engine.ContourMaskMath
import com.tzeronehub.imagetools.tzphotoedit.engine.FloorShadowMath
import com.tzeronehub.imagetools.tzphotoedit.engine.RenderCacheManager
import com.tzeronehub.imagetools.tzphotoedit.engine.ShapePathBuilder
import com.tzeronehub.imagetools.tzphotoedit.engine.ThreeDProjectionMath
import com.tzeronehub.imagetools.tzphotoedit.model.GradientFill
import com.tzeronehub.imagetools.tzphotoedit.model.ShadowConfig
import com.tzeronehub.imagetools.tzphotoedit.model.ThreeDShadowConfig
import com.tzeronehub.imagetools.tzphotoedit.model.ThreeDShadowPreset
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shared Photoshop-grade 3D Floor Shadow (2-stage ambient contact core + soft wide penumbra),
 * silhouette Drop Shadow with Spread, Contour Inner Shadow with Gradient & Choke, and Contour Stroke.
 */
internal object ShadowAndEmbossRenderer {

    private data class ExtrudeMaskPick(
        val bmp: Bitmap,
        val ox: Int,
        val oy: Int,
        val ratio: Float
    )

    private fun resolveEffectiveThreeDShadow(
        tdShadow: ThreeDShadowConfig,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?
    ): ThreeDShadowConfig {
        if (!tdShadow.colorAuto) return tdShadow
        return if (autoSeedGradient != null) {
            tdShadow.copy(
                isGradient = true,
                gradient = RenderPools.deriveAutoShadowGradient(autoSeedGradient)
            )
        } else {
            tdShadow.copy(
                isGradient = false,
                color = RenderPools.deriveAutoShadowColor(autoSeedColor)
            )
        }
    }

    fun renderThreeDShadowWithPreset(
        canvas: Canvas,
        halfW: Float,
        halfH: Float,
        tdShadow: ThreeDShadowConfig,
        threeDDepth: Int,
        threeDAngle: Int,
        rotXDeg: Float,
        rotYDeg: Float,
        rotZDeg: Float,
        silAlphaBmp: Bitmap?,
        silKey: String,
        silLeft: Float,
        silTop: Float,
        silRight: Float,
        silBottom: Float,
        focalDistance: Float,
        alphaFactor: Float,
        sc: RenderScratch,
        isPerspective: Boolean = true,
        autoSeedColor: Int = Color.parseColor("#252B36"),
        autoSeedGradient: GradientFill? = null
    ) {
        if (!tdShadow.enabled) return
        val op = (tdShadow.opacity.coerceIn(0, 100) / 100f) * alphaFactor
        if (op <= 0.005f) return

        val effShadow = resolveEffectiveThreeDShadow(tdShadow, autoSeedColor, autoSeedGradient)

        when (effShadow.preset) {
            ThreeDShadowPreset.FLOOR_LINE -> {
                val cosZ = abs(kotlin.math.cos(rotZDeg * PI / 180.0)).toFloat()
                val sinZ = abs(sin(rotZDeg * PI / 180.0)).toFloat()
                val effHalfW = (halfW * cosZ + halfH * sinZ).coerceAtLeast(14f)
                val effHalfH = (halfW * sinZ + halfH * cosZ).coerceAtLeast(10f)
                val cosY = abs(kotlin.math.cos(rotYDeg * PI / 180.0)).toFloat()
                val tiltShiftX = -sin(rotYDeg * PI / 180.0).toFloat() * effHalfW * 0.16f
                val floorHalfW = (effHalfW * (0.42f + 0.58f * cosY)).coerceAtLeast(14f)
                canvas.save()
                canvas.translate(effShadow.offsetX + tiltShiftX, 0f)
                renderThreeDShadow(canvas, floorHalfW, effHalfH, effShadow, alphaFactor, sc)
                canvas.restore()
            }

            ThreeDShadowPreset.ATTACHED -> {
                if (silAlphaBmp == null || silAlphaBmp.isRecycled) {
                    canvas.save()
                    canvas.translate(effShadow.offsetX, 0f)
                    renderThreeDShadow(canvas, halfW, halfH, effShadow, alphaFactor, sc)
                    canvas.restore()
                    return
                }
                val spec = ThreeDProjectionMath.computeGroundShadowSpec(
                    halfW = halfW,
                    halfH = halfH,
                    offsetX = effShadow.offsetX,
                    offsetY = effShadow.offsetY,
                    expandPct = effShadow.expand,
                    blur = effShadow.blur,
                    rotXDeg = rotXDeg,
                    rotYDeg = rotYDeg,
                    rotZDeg = rotZDeg,
                    extrudeAngleDeg = threeDAngle,
                    stretchPct = effShadow.stretch
                )
                val worldW = (silRight - silLeft).coerceAtLeast(1f)
                val silScaleX = silAlphaBmp.width / worldW
                val hardNorm = effShadow.hardness.coerceIn(0, 100) / 100f
                val rawBlur = effShadow.blur.coerceAtLeast(0f)
                val blurScaled = if (rawBlur < 0.35f) {
                    0f
                } else {
                    (rawBlur * 0.72f * (1.30f - hardNorm * 0.55f) * silScaleX).coerceIn(0f, 40f)
                }
                val spreadPct = if (blurScaled > 0.5f && effShadow.hardness > 55) {
                    ((effShadow.hardness - 55) * 0.36f).roundToInt().coerceIn(0, 18)
                } else {
                    0
                }
                val (shadowBmp, padPx) = if ((blurScaled > 0.45f || spreadPct > 0) && silKey.isNotEmpty()) {
                    val pad = ceil(blurScaled * 2.4f).toInt().coerceIn(6, 112)
                    val gKey = "$silKey|tda|${(blurScaled * 3f).roundToInt()}|h${effShadow.hardness}"
                    getOrBuildContourShadow(gKey, silAlphaBmp, pad, blurScaled, spreadPct)
                } else if (hardNorm > 0.05f && silKey.isNotEmpty()) {
                    val cKey = "$silKey|tdac|h${effShadow.hardness}"
                    val cachedCrisp = RenderPools.contourMaskCache.get(cKey)?.takeIf { !it.isRecycled }
                    val isExporting = (RenderPools.exportRenderMaxDim.get() ?: 0) > 0
                    val isSmallCrisp = max(silAlphaBmp.width, silAlphaBmp.height) <= 900
                    val bmpCrisp = when {
                        cachedCrisp != null -> cachedCrisp
                        isExporting || isSmallCrisp || RenderCacheManager.isInteractiveDrag -> {
                            val arr = extractSilhouetteAlphaArray(silAlphaBmp)
                            for (i in arr.indices) {
                                val v = arr[i]
                                if (v in 1..254) {
                                    arr[i] = ContourMaskMath.applyCrispShadowEdgeTransfer(v, hardNorm)
                                }
                            }
                            alphaArrayToAlphaBitmap(arr, silAlphaBmp.width, silAlphaBmp.height).also {
                                RenderPools.contourMaskCache.put(cKey, it)
                            }
                        }
                        else -> {
                            RenderPools.usedAsyncFallback.set(true)
                            val asyncTaskKey = "tdac|$cKey"
                            if (!RenderCacheManager.isTaskInFlight(asyncTaskKey)) {
                                val silCopy = runCatching {
                                    silAlphaBmp.copy(silAlphaBmp.config ?: Bitmap.Config.ALPHA_8, false)
                                }.getOrNull()
                                if (silCopy != null) {
                                    RenderCacheManager.submitAsyncTask(asyncTaskKey) {
                                        try {
                                            if (RenderPools.contourMaskCache.get(cKey)?.isRecycled == false) return@submitAsyncTask
                                            val arr = extractSilhouetteAlphaArray(silCopy)
                                            for (i in arr.indices) {
                                                val v = arr[i]
                                                if (v in 1..254) {
                                                    arr[i] = ContourMaskMath.applyCrispShadowEdgeTransfer(v, hardNorm)
                                                }
                                            }
                                            val built = alphaArrayToAlphaBitmap(arr, silCopy.width, silCopy.height)
                                            RenderPools.contourMaskCache.put(cKey, built)
                                        } finally {
                                            if (!silCopy.isRecycled) silCopy.recycle()
                                        }
                                    }
                                }
                            }
                            silAlphaBmp
                        }
                    }
                    bmpCrisp to 0
                } else {
                    silAlphaBmp to 0
                }
                val padWorld = if (padPx > 0) padPx / silScaleX.coerceAtLeast(0.01f) else 0f
                val midX = (silLeft + silRight) * 0.5f
                val midY = (silTop + silBottom) * 0.5f
                val dl = silLeft - midX - padWorld
                val dt = silTop - midY - padWorld
                val dr = silRight - midX + padWorld
                val db = silBottom - midY + padWorld

                // Single cohesive grounded shadow beneath subject base (no duplicate/split shadows)
                val groundedCast = ShadowConfig(
                    enabled = true,
                    color = effShadow.color,
                    isGradient = effShadow.isGradient,
                    gradient = effShadow.gradient,
                    opacity = effShadow.opacity,
                    blur = effShadow.blur,
                    spread = 0
                )
                canvas.save()
                canvas.translate(spec.shiftX, spec.centerY)
                if (spec.syncRotationDeg != 0f) canvas.rotate(spec.syncRotationDeg)
                if (spec.skewX != 0f) canvas.skew(spec.skewX, 0f)
                canvas.scale(spec.scaleX, spec.scaleY)
                drawMaskedDropShadowBitmap(canvas, shadowBmp, groundedCast, alphaFactor, dl, dt, dr, db, sc)
                canvas.restore()
            }

            ThreeDShadowPreset.EXTRUDED_PROJECTION -> {
                if (silAlphaBmp == null || silAlphaBmp.isRecycled) {
                    canvas.save()
                    canvas.translate(effShadow.offsetX, 0f)
                    renderThreeDShadow(canvas, halfW, halfH, effShadow, alphaFactor, sc)
                    canvas.restore()
                    return
                }
                val worldW = (silRight - silLeft).coerceAtLeast(1f)
                val silScaleX = silAlphaBmp.width / worldW
                val (dirWorldX, dirWorldY) = ThreeDProjectionMath.computeExtrudedShadowVector(
                    depth = max(threeDDepth, 8),
                    extrudeAngleDeg = threeDAngle,
                    offsetX = effShadow.offsetX,
                    offsetY = effShadow.offsetY,
                    expandPct = effShadow.expand,
                    rotXDeg = rotXDeg,
                    rotYDeg = rotYDeg,
                    stretchPct = effShadow.stretch
                )
                val rawDxPx = dirWorldX * silScaleX
                val rawDyPx = dirWorldY * silScaleX
                val rawBlurPx = if (effShadow.blur < 0.35f) 0f else (effShadow.blur * 0.55f * silScaleX).coerceIn(0f, 34f)
                val rawEstW = silAlphaBmp.width + abs(rawDxPx)
                val rawEstH = silAlphaBmp.height + abs(rawDyPx)

                fun buildAdaptiveExtrudeKey(capDim: Float): String {
                    val wScale = min(1f, capDim / max(rawEstW, rawEstH).coerceAtLeast(1f))
                    val ww = max(4, (silAlphaBmp.width * wScale).roundToInt())
                    val wh = max(4, (silAlphaBmp.height * wScale).roundToInt())
                    val sx = silScaleX * (ww.toFloat() / silAlphaBmp.width.coerceAtLeast(1))
                    return "$silKey|tdex|${ww}x$wh|${(dirWorldX * sx * 2f).roundToInt()}|${(dirWorldY * sx * 2f).roundToInt()}|${(rawBlurPx * (ww.toFloat() / silAlphaBmp.width.coerceAtLeast(1)) * 3f).roundToInt()}|h${effShadow.hardness}"
                }

                fun computeForCap(capDim: Float): Triple<Bitmap, Int, Int> {
                    val wScale = min(1f, capDim / max(rawEstW, rawEstH).coerceAtLeast(1f))
                    val ww = max(4, (silAlphaBmp.width * wScale).roundToInt())
                    val wh = max(4, (silAlphaBmp.height * wScale).roundToInt())
                    val workBmp = if (ww < silAlphaBmp.width - 1 || wh < silAlphaBmp.height - 1) {
                        Bitmap.createScaledBitmap(silAlphaBmp, ww, wh, true)
                    } else {
                        silAlphaBmp
                    }
                    val ratio = workBmp.width.toFloat() / silAlphaBmp.width.coerceAtLeast(1)
                    val effScaleX = silScaleX * ratio
                    val dxPx = dirWorldX * effScaleX
                    val dyPx = dirWorldY * effScaleX
                    val blurScaled = rawBlurPx * ratio
                    val vecHypot = kotlin.math.hypot(dxPx.toDouble(), dyPx.toDouble()).toFloat()
                    val gaplessSteps = ceil(vecHypot * 1.5f).toInt().coerceIn(24, 1400)
                    val origAlpha = extractSilhouetteAlphaArray(workBmp)
                    if (workBmp !== silAlphaBmp && !workBmp.isRecycled) {
                        workBmp.recycle()
                    }
                    val res = ContourMaskMath.computeExtrudedProjectionAlpha(
                        origAlpha = origAlpha,
                        sw = ww,
                        sh = wh,
                        dx = dxPx,
                        dy = dyPx,
                        blur = blurScaled,
                        hardnessPct = effShadow.hardness,
                        maxSteps = gaplessSteps
                    )
                    val built = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
                    return Triple(built, res.originX, res.originY)
                }

                val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
                val isExporting = exportDim > 0
                val settledCap = if (isExporting) {
                    exportDim.toFloat().coerceIn(1600f, 8192f)
                } else if (rawBlurPx <= 0.6f) {
                    1280f
                } else {
                    960f
                }
                val fastCap = if (RenderCacheManager.isInteractiveDrag) 320f else 440f
                val settledKey = buildAdaptiveExtrudeKey(settledCap)
                val settledInfoKey = "$settledKey|meta"
                val fastKey = buildAdaptiveExtrudeKey(fastCap)
                val fastInfoKey = "$fastKey|meta"

                val cachedSettled = RenderPools.contourMaskCache.get(settledKey)?.takeIf { !it.isRecycled }
                val cachedFast = if (cachedSettled == null && !isExporting) {
                    RenderPools.contourMaskCache.get(fastKey)?.takeIf { !it.isRecycled }
                } else null

                val picked: ExtrudeMaskPick? = when {
                    cachedSettled != null -> {
                        val info = RenderPools.extrudedOriginCache.get(settledInfoKey)
                        val wScale = min(1f, settledCap / max(rawEstW, rawEstH).coerceAtLeast(1f))
                        val ww = max(4, (silAlphaBmp.width * wScale).roundToInt())
                        ExtrudeMaskPick(cachedSettled, info?.first ?: 0, info?.second ?: 0, ww.toFloat() / silAlphaBmp.width.coerceAtLeast(1))
                    }
                    isExporting -> {
                        val wScale = min(1f, settledCap / max(rawEstW, rawEstH).coerceAtLeast(1f))
                        val ww = max(4, (silAlphaBmp.width * wScale).roundToInt())
                        val ratio = ww.toFloat() / silAlphaBmp.width.coerceAtLeast(1)
                        val built = computeForCap(settledCap)
                        RenderPools.contourMaskCache.put(settledKey, built.first)
                        RenderPools.extrudedOriginCache.put(settledInfoKey, built.second to built.third)
                        ExtrudeMaskPick(built.first, built.second, built.third, ratio)
                    }
                    else -> {
                        RenderPools.usedAsyncFallback.set(true)
                        // Schedule high-res settled mask off UI thread
                        if (!RenderCacheManager.isTaskInFlight(settledKey)) {
                            val silCopy = runCatching {
                                silAlphaBmp.copy(silAlphaBmp.config ?: Bitmap.Config.ALPHA_8, false)
                            }.getOrNull()
                            if (silCopy != null) {
                                RenderCacheManager.submitAsyncTask(settledKey) {
                                    try {
                                        if (RenderPools.contourMaskCache.get(settledKey)?.isRecycled == false) return@submitAsyncTask
                                        val wScale = min(1f, settledCap / max(rawEstW, rawEstH).coerceAtLeast(1f))
                                        val ww = max(4, (silCopy.width * wScale).roundToInt())
                                        val wh = max(4, (silCopy.height * wScale).roundToInt())
                                        val workBmp = if (ww < silCopy.width - 1 || wh < silCopy.height - 1) {
                                            Bitmap.createScaledBitmap(silCopy, ww, wh, true)
                                        } else {
                                            silCopy
                                        }
                                        val r = workBmp.width.toFloat() / silCopy.width.coerceAtLeast(1)
                                        val effSx = silScaleX * r
                                        val dxP = dirWorldX * effSx
                                        val dyP = dirWorldY * effSx
                                        val bS = rawBlurPx * r
                                        val vHyp = kotlin.math.hypot(dxP.toDouble(), dyP.toDouble()).toFloat()
                                        val gSteps = ceil(vHyp * 1.5f).toInt().coerceIn(24, 640)
                                        val origA = extractSilhouetteAlphaArray(workBmp)
                                        if (workBmp !== silCopy && !workBmp.isRecycled) workBmp.recycle()
                                        val res = ContourMaskMath.computeExtrudedProjectionAlpha(
                                            origAlpha = origA,
                                            sw = ww,
                                            sh = wh,
                                            dx = dxP,
                                            dy = dyP,
                                            blur = bS,
                                            hardnessPct = effShadow.hardness,
                                            maxSteps = gSteps
                                        )
                                        val fullBmp = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
                                        RenderPools.contourMaskCache.put(settledKey, fullBmp)
                                        RenderPools.extrudedOriginCache.put(settledInfoKey, res.originX to res.originY)
                                    } finally {
                                        if (!silCopy.isRecycled) silCopy.recycle()
                                    }
                                }
                            }
                        }
                        if (cachedFast != null) {
                            val info = RenderPools.extrudedOriginCache.get(fastInfoKey)
                            val wScaleFast = min(1f, fastCap / max(rawEstW, rawEstH).coerceAtLeast(1f))
                            val wwFast = max(4, (silAlphaBmp.width * wScaleFast).roundToInt())
                            ExtrudeMaskPick(cachedFast, info?.first ?: 0, info?.second ?: 0, wwFast.toFloat() / silAlphaBmp.width.coerceAtLeast(1))
                        } else if (RenderCacheManager.isInteractiveDrag) {
                            val wScaleFast = min(1f, fastCap / max(rawEstW, rawEstH).coerceAtLeast(1f))
                            val wwFast = max(4, (silAlphaBmp.width * wScaleFast).roundToInt())
                            val ratioFast = wwFast.toFloat() / silAlphaBmp.width.coerceAtLeast(1)
                            val builtFast = computeForCap(fastCap)
                            RenderPools.contourMaskCache.put(fastKey, builtFast.first)
                            RenderPools.extrudedOriginCache.put(fastInfoKey, builtFast.second to builtFast.third)
                            ExtrudeMaskPick(builtFast.first, builtFast.second, builtFast.third, ratioFast)
                        } else null
                    }
                }

                val has3dTilt = (rotXDeg != 0f || rotYDeg != 0f || rotZDeg != 0f)
                val synth = ShadowConfig(
                    enabled = true,
                    color = effShadow.color,
                    isGradient = effShadow.isGradient,
                    gradient = effShadow.gradient,
                    opacity = effShadow.opacity,
                    blur = 0f,
                    spread = 0
                )
                canvas.save()
                if (has3dTilt) {
                    val matVals = ThreeDProjectionMath.computePerspectiveSliceMatrix(
                        rotXDeg = rotXDeg,
                        rotYDeg = rotYDeg,
                        rotZDeg = rotZDeg,
                        offsetX = 0f,
                        offsetY = 0f,
                        offsetZ = max(threeDDepth, 8) * 1.15f,
                        focalDistance = focalDistance,
                        isPerspective = isPerspective
                    )
                    sc.matrix3D.setValues(matVals)
                    canvas.concat(sc.matrix3D)
                }
                if (picked != null) {
                    val invScale = 1f / (silScaleX * picked.ratio).coerceAtLeast(0.002f)
                    val dl = silLeft - picked.ox * invScale
                    val dt = silTop - picked.oy * invScale
                    val dr = dl + picked.bmp.width * invScale
                    val db = dt + picked.bmp.height * invScale
                    drawMaskedDropShadowBitmap(canvas, picked.bmp, synth, alphaFactor, dl, dt, dr, db, sc)
                } else {
                    // Batched zero-freeze preview stamps until async extruded projection mask finishes (single saveLayer for gradient)
                    val previewSteps = 10
                    val stepWeight = 1f / previewSteps
                    if (synth.isGradient) {
                        val uL = min(silLeft, silLeft + dirWorldX) - 2f
                        val uT = min(silTop, silTop + dirWorldY) - 2f
                        val uR = max(silRight, silRight + dirWorldX) + 2f
                        val uB = max(silBottom, silBottom + dirWorldY) + 2f
                        val shLayer = canvas.saveLayer(uL, uT, uR, uB, null)
                        val sp = sc.bitmapPaint
                        sp.reset()
                        sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                        val baseOp = (synth.opacity.coerceIn(0, 100) / 100f) * alphaFactor
                        for (s in 1..previewSteps) {
                            val t = s.toFloat() / previewSteps
                            val ox = dirWorldX * t
                            val oy = dirWorldY * t
                            val stepA = (255f * baseOp * (1f - t * 0.58f) * (0.42f + stepWeight)).roundToInt().coerceIn(8, 255)
                            sp.color = Color.argb(stepA, 255, 255, 255)
                            sc.auxRectF.set(silLeft + ox, silTop + oy, silRight + ox, silBottom + oy)
                            canvas.drawBitmap(silAlphaBmp, null, sc.auxRectF, sp)
                        }
                        val gp = sc.paint
                        gp.reset()
                        gp.flags = Paint.ANTI_ALIAS_FLAG
                        gp.style = Paint.Style.FILL
                        gp.shader = ShapePathBuilder.createShader(synth.gradient, uL, uT, (uR - uL).coerceAtLeast(1f), (uB - uT).coerceAtLeast(1f))
                        gp.xfermode = sc.srcInXfermode
                        canvas.drawRect(uL, uT, uR, uB, gp)
                        gp.shader = null
                        gp.xfermode = null
                        canvas.restoreToCount(shLayer)
                    } else {
                        val sp = sc.bitmapPaint
                        sp.reset()
                        sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                        for (s in 1..previewSteps) {
                            val t = s.toFloat() / previewSteps
                            val ox = dirWorldX * t
                            val oy = dirWorldY * t
                            val stepAlpha = alphaFactor * (1f - t * 0.58f) * (0.42f + stepWeight)
                            sp.color = RenderPools.shadowPaintColor(synth, stepAlpha.coerceIn(0.05f, 1f))
                            sc.auxRectF.set(silLeft + ox, silTop + oy, silRight + ox, silBottom + oy)
                            canvas.drawBitmap(silAlphaBmp, null, sc.auxRectF, sp)
                        }
                    }
                }
                canvas.restore()
            }
        }
    }

    fun renderThreeDShadow(
        canvas: Canvas,
        halfW: Float,
        halfH: Float,
        tdShadow: ThreeDShadowConfig,
        alphaFactor: Float,
        sc: RenderScratch
    ) {
        if (!tdShadow.enabled) return
        val op = (tdShadow.opacity.coerceIn(0, 100) / 100f) * alphaFactor
        if (op <= 0.005f) return

        val spec = FloorShadowMath.computeSpec(
            halfW = halfW,
            expandPct = tdShadow.expand,
            stretchPct = tdShadow.stretch,
            hardnessPct = tdShadow.hardness,
            blurRadius = tdShadow.blur
        )
        val cy = halfH + tdShadow.offsetY

        val p = sc.paint
        p.reset()
        p.flags = Paint.ANTI_ALIAS_FLAG
        p.style = Paint.Style.FILL
        p.maskFilter = null

        // Crisp unblurred fill when Blur Radius is 0
        if (spec.rawBlur <= 0.01f) {
            val effOp = (op * spec.centerAlphaScale).coerceIn(0f, 1f)
            sc.auxRectF.set(-spec.baseRx, cy - spec.baseRy, spec.baseRx, cy + spec.baseRy)
            if (tdShadow.isGradient) {
                p.shader = ShapePathBuilder.createShader(
                    tdShadow.gradient,
                    -spec.baseRx,
                    cy - spec.baseRy,
                    spec.baseRx * 2f,
                    spec.baseRy * 2f
                )
                p.alpha = (255f * effOp).roundToInt().coerceIn(0, 255)
            } else {
                p.shader = null
                p.color = RenderPools.multiplyAlpha(tdShadow.color, effOp)
            }
            canvas.drawOval(sc.auxRectF, p)
            p.shader = null
            return
        }

        val table = FloorShadowMath.buildGradientStopTable(spec, transitionSteps = 11)
        val outerRx = spec.outerRx
        val outerRy = spec.outerRy
        sc.auxRectF.set(-outerRx, cy - outerRy, outerRx, cy + outerRy)

        if (tdShadow.isGradient) {
            val pad = 4f
            val saved = canvas.saveLayer(
                -outerRx - pad,
                cy - outerRy - pad,
                outerRx + pad,
                cy + outerRy + pad,
                null
            )
            p.shader = ShapePathBuilder.createShader(
                tdShadow.gradient,
                -outerRx,
                cy - outerRy,
                outerRx * 2f,
                outerRy * 2f
            )
            p.alpha = (255f * op).roundToInt().coerceIn(0, 255)
            canvas.drawOval(sc.auxRectF, p)

            val maskColors = IntArray(table.alphaScales.size) { idx ->
                val a = (255f * table.alphaScales[idx]).roundToInt().coerceIn(0, 255)
                Color.argb(a, 0, 0, 0)
            }
            val maskGrad = RadialGradient(
                0f,
                0f,
                1f,
                maskColors,
                table.positions,
                Shader.TileMode.CLAMP
            )
            sc.matrixShader.reset()
            sc.matrixShader.setScale(outerRx, outerRy)
            sc.matrixShader.postTranslate(0f, cy)
            maskGrad.setLocalMatrix(sc.matrixShader)
            p.shader = maskGrad
            p.alpha = 255
            p.xfermode = sc.dstInXfermode
            canvas.drawOval(sc.auxRectF, p)
            p.xfermode = null
            p.shader = null
            canvas.restoreToCount(saved)
        } else {
            val gradColors = IntArray(table.alphaScales.size) { idx ->
                RenderPools.multiplyAlpha(tdShadow.color, op * table.alphaScales[idx])
            }
            val falloffGrad = RadialGradient(
                0f,
                0f,
                1f,
                gradColors,
                table.positions,
                Shader.TileMode.CLAMP
            )
            sc.matrixShader.reset()
            sc.matrixShader.setScale(outerRx, outerRy)
            sc.matrixShader.postTranslate(0f, cy)
            falloffGrad.setLocalMatrix(sc.matrixShader)
            p.shader = falloffGrad
            canvas.drawOval(sc.auxRectF, p)
            p.shader = null
        }
    }

    @Suppress("DEPRECATION")
    fun drawPathInnerShadow(
        canvas: Canvas,
        path: Path,
        shadow: ShadowConfig,
        alphaFactor: Float,
        sc: RenderScratch
    ) {
        val bounds = sc.auxRectF
        path.computeBounds(bounds, true)
        if (bounds.isEmpty) return

        val opFactor = (shadow.opacity.coerceIn(0, 100) / 100f) * alphaFactor
        val opAlpha = (255f * opFactor).roundToInt().coerceIn(0, 255)
        if (opAlpha <= 0) return

        val pad = 4f
        val layerLeft = bounds.left - pad
        val layerTop = bounds.top - pad
        val layerRight = bounds.right + pad
        val layerBottom = bounds.bottom + pad
        val blurRadius = if (shadow.blur > 0.35f) shadow.blur.coerceAtLeast(0.8f) else 0f
        val spreadNorm = shadow.spread.coerceIn(0, 50) / 50f

        // Smooth glitch-free vector Inner Shadow via DST_OUT cutout compositing (never Path.Op.DIFFERENCE)
        val saved = canvas.saveLayer(layerLeft, layerTop, layerRight, layerBottom, null)
        canvas.clipPath(path)

        val isp = sc.paint
        if (spreadNorm > 0.001f || shadow.isGradient) {
            // Optional choke contrast filter when spread > 0
            val chokePaint = if (spreadNorm > 0.001f) {
                val scale = 1f + spreadNorm * 2.4f
                val cm = ColorMatrix(
                    floatArrayOf(
                        1f, 0f, 0f, 0f, 0f,
                        0f, 1f, 0f, 0f, 0f,
                        0f, 0f, 1f, 0f, 0f,
                        0f, 0f, 0f, scale, 0f
                    )
                )
                sc.auxPaint.apply {
                    reset()
                    colorFilter = ColorMatrixColorFilter(cm)
                }
            } else null

            val maskSave = if (chokePaint != null) {
                canvas.saveLayer(layerLeft, layerTop, layerRight, layerBottom, chokePaint)
            } else -1

            isp.reset()
            isp.flags = Paint.ANTI_ALIAS_FLAG
            isp.style = Paint.Style.FILL
            if (shadow.isGradient) {
                isp.color = Color.argb(opAlpha, 255, 255, 255)
            } else {
                isp.color = RenderPools.shadowPaintColor(shadow, alphaFactor)
            }
            canvas.drawRect(layerLeft, layerTop, layerRight, layerBottom, isp)

            isp.reset()
            isp.flags = Paint.ANTI_ALIAS_FLAG
            isp.style = Paint.Style.FILL
            isp.color = Color.BLACK
            isp.xfermode = sc.dstOutXfermode
            if (blurRadius > 0f) {
                isp.maskFilter = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
            }
            canvas.save()
            canvas.translate(shadow.offsetX, shadow.offsetY)
            canvas.drawPath(path, isp)
            canvas.restore()
            isp.xfermode = null
            isp.maskFilter = null

            if (maskSave >= 0) {
                canvas.restoreToCount(maskSave)
                chokePaint?.colorFilter = null
            }

            if (shadow.isGradient) {
                val gp = sc.auxPaint
                gp.reset()
                gp.flags = Paint.ANTI_ALIAS_FLAG
                gp.style = Paint.Style.FILL
                gp.shader = ShapePathBuilder.createShader(
                    shadow.gradient,
                    bounds.left,
                    bounds.top,
                    bounds.width(),
                    bounds.height()
                )
                gp.alpha = opAlpha
                gp.xfermode = sc.srcInXfermode
                canvas.drawRect(layerLeft, layerTop, layerRight, layerBottom, gp)
                gp.shader = null
                gp.xfermode = null
            }
        } else {
            isp.reset()
            isp.flags = Paint.ANTI_ALIAS_FLAG
            isp.style = Paint.Style.FILL
            isp.color = RenderPools.shadowPaintColor(shadow, alphaFactor)
            canvas.drawRect(layerLeft, layerTop, layerRight, layerBottom, isp)

            isp.reset()
            isp.flags = Paint.ANTI_ALIAS_FLAG
            isp.style = Paint.Style.FILL
            isp.color = Color.BLACK
            isp.xfermode = sc.dstOutXfermode
            if (blurRadius > 0f) {
                isp.maskFilter = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
            }
            canvas.save()
            canvas.translate(shadow.offsetX, shadow.offsetY)
            canvas.drawPath(path, isp)
            canvas.restore()
            isp.xfermode = null
            isp.maskFilter = null
        }

        canvas.restoreToCount(saved)
    }

    fun drawMaskedInnerShadowBitmap(
        canvas: Canvas,
        ishAlphaBmp: Bitmap,
        shadow: ShadowConfig,
        alphaFactor: Float,
        drawLeft: Float,
        drawTop: Float,
        drawRight: Float,
        drawBottom: Float,
        sc: RenderScratch
    ) {
        sc.rectF.set(drawLeft, drawTop, drawRight, drawBottom)
        if (shadow.isGradient) {
            val saved = canvas.saveLayer(sc.rectF, null)
            val isp = sc.bitmapPaint
            isp.reset()
            isp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
            val opAlpha = ((shadow.opacity.coerceIn(0, 100) / 100f) * alphaFactor * 255f).roundToInt().coerceIn(0, 255)
            isp.color = Color.argb(opAlpha, 255, 255, 255)
            canvas.drawBitmap(ishAlphaBmp, null, sc.rectF, isp)

            val gp = sc.paint
            gp.reset()
            gp.flags = Paint.ANTI_ALIAS_FLAG
            gp.style = Paint.Style.FILL
            gp.shader = ShapePathBuilder.createShader(
                shadow.gradient,
                sc.rectF.left,
                sc.rectF.top,
                sc.rectF.width(),
                sc.rectF.height()
            )
            gp.xfermode = sc.srcInXfermode
            canvas.drawRect(sc.rectF, gp)
            gp.shader = null
            gp.xfermode = null
            canvas.restoreToCount(saved)
        } else {
            val isp = sc.bitmapPaint
            isp.reset()
            isp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
            isp.color = RenderPools.shadowPaintColor(shadow, alphaFactor)
            canvas.drawBitmap(ishAlphaBmp, null, sc.rectF, isp)
        }
    }

    fun drawMaskedDropShadowBitmap(
        canvas: Canvas,
        shadowAlphaBmp: Bitmap,
        shadow: ShadowConfig,
        alphaFactor: Float,
        drawLeft: Float,
        drawTop: Float,
        drawRight: Float,
        drawBottom: Float,
        sc: RenderScratch
    ) {
        sc.auxRectF.set(drawLeft, drawTop, drawRight, drawBottom)
        val mainAlpha = (255 * alphaFactor).roundToInt().coerceIn(0, 255)
        if (shadow.isGradient) {
            val shLayer = canvas.saveLayer(sc.auxRectF, null)
            val sp = sc.bitmapPaint
            sp.reset()
            sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
            sp.color = Color.argb(((shadow.opacity.coerceIn(0, 100) / 100f) * mainAlpha).roundToInt().coerceIn(0, 255), 255, 255, 255)
            canvas.drawBitmap(shadowAlphaBmp, null, sc.auxRectF, sp)
            val gp = sc.paint
            gp.reset()
            gp.flags = Paint.ANTI_ALIAS_FLAG
            gp.style = Paint.Style.FILL
            gp.shader = ShapePathBuilder.createShader(
                shadow.gradient,
                sc.auxRectF.left,
                sc.auxRectF.top,
                sc.auxRectF.width(),
                sc.auxRectF.height()
            )
            gp.xfermode = sc.srcInXfermode
            canvas.drawRect(sc.auxRectF, gp)
            gp.shader = null
            gp.xfermode = null
            canvas.restoreToCount(shLayer)
        } else {
            val sp = sc.bitmapPaint
            sp.reset()
            sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
            sp.color = RenderPools.shadowPaintColor(shadow, alphaFactor)
            canvas.drawBitmap(shadowAlphaBmp, null, sc.auxRectF, sp)
        }
    }

    fun getOrBuildContourShadow(
        key: String,
        silAlphaBmp: Bitmap,
        pad: Int,
        blurScaled: Float,
        spreadPct: Int = 0
    ): Pair<Bitmap, Int> {
        val fullKey = "$key|sp$spreadPct"
        RenderPools.contourMaskCache.get(fullKey)?.takeIf { !it.isRecycled }?.let { cached ->
            val inferredPad = ((cached.width - silAlphaBmp.width) / 2).coerceAtLeast(pad)
            return cached to inferredPad
        }
        val isExporting = (RenderPools.exportRenderMaxDim.get() ?: 0) > 0
        if (spreadPct > 0) {
            val silMax = max(silAlphaBmp.width, silAlphaBmp.height)
            if (isExporting || silMax <= 340) {
                val origAlpha = extractSilhouetteAlphaArray(silAlphaBmp)
                val res = ContourMaskMath.computeContourDropShadowAlpha(
                    origAlpha = origAlpha,
                    sw = silAlphaBmp.width,
                    sh = silAlphaBmp.height,
                    blur = blurScaled,
                    spreadPct = spreadPct
                )
                val outAlpha = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
                RenderPools.contourMaskCache.put(fullKey, outAlpha)
                return outAlpha to res.pad
            } else {
                RenderPools.usedAsyncFallback.set(true)
                val taskKey = "cspread|$fullKey"
                if (!RenderCacheManager.isTaskInFlight(taskKey)) {
                    val silCopy = runCatching {
                        silAlphaBmp.copy(silAlphaBmp.config ?: Bitmap.Config.ALPHA_8, false)
                    }.getOrNull()
                    if (silCopy != null) {
                        RenderCacheManager.submitAsyncTask(taskKey) {
                            try {
                                if (RenderPools.contourMaskCache.get(fullKey)?.isRecycled == false) return@submitAsyncTask
                                val origAlpha = extractSilhouetteAlphaArray(silCopy)
                                val res = ContourMaskMath.computeContourDropShadowAlpha(
                                    origAlpha = origAlpha,
                                    sw = silCopy.width,
                                    sh = silCopy.height,
                                    blur = blurScaled,
                                    spreadPct = spreadPct
                                )
                                val outAlpha = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
                                RenderPools.contourMaskCache.put(fullKey, outAlpha)
                            } finally {
                                if (!silCopy.isRecycled) silCopy.recycle()
                            }
                        }
                    }
                }
                if (RenderCacheManager.isInteractiveDrag) {
                    val fastKey = "$fullKey|fast300"
                    RenderPools.contourMaskCache.get(fastKey)?.takeIf { !it.isRecycled }?.let { cached ->
                        val inferredPad = ((cached.width - silAlphaBmp.width) / 2).coerceAtLeast(pad)
                        return cached to inferredPad
                    }
                    val ratio = min(1f, 300f / silMax.toFloat())
                    val fw = max(4, (silAlphaBmp.width * ratio).roundToInt())
                    val fh = max(4, (silAlphaBmp.height * ratio).roundToInt())
                    val smallBmp = Bitmap.createScaledBitmap(silAlphaBmp, fw, fh, true)
                    val origAlpha = extractSilhouetteAlphaArray(smallBmp)
                    if (smallBmp !== silAlphaBmp && !smallBmp.isRecycled) smallBmp.recycle()
                    val res = ContourMaskMath.computeContourDropShadowAlpha(
                        origAlpha = origAlpha,
                        sw = fw,
                        sh = fh,
                        blur = blurScaled * ratio,
                        spreadPct = spreadPct
                    )
                    val smallOut = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
                    val targetPad = (res.pad / ratio).roundToInt().coerceAtLeast(2)
                    val upscaledOut = Bitmap.createScaledBitmap(
                        smallOut,
                        silAlphaBmp.width + targetPad * 2,
                        silAlphaBmp.height + targetPad * 2,
                        true
                    )
                    if (upscaledOut !== smallOut && !smallOut.isRecycled) smallOut.recycle()
                    RenderPools.contourMaskCache.put(fastKey, upscaledOut)
                    return upscaledOut to targetPad
                }
                val fallbackKey = "$key|sp0_fallback"
                RenderPools.contourMaskCache.get(fallbackKey)?.takeIf { !it.isRecycled }?.let { cached ->
                    return cached to pad
                }
                val w = silAlphaBmp.width + pad * 2
                val h = silAlphaBmp.height + pad * 2
                val padded = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val c = Canvas(padded)
                val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    color = Color.WHITE
                    if (blurScaled > 0.5f) {
                        maskFilter = BlurMaskFilter(blurScaled.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
                    }
                }
                c.drawBitmap(silAlphaBmp, pad.toFloat(), pad.toFloat(), p)
                val out = padded.extractAlpha()
                if (!padded.isRecycled) padded.recycle()
                RenderPools.contourMaskCache.put(fallbackKey, out)
                return out to pad
            }
        }
        val w = silAlphaBmp.width + pad * 2
        val h = silAlphaBmp.height + pad * 2
        val padded = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(padded)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            color = Color.WHITE
            if (blurScaled > 0.5f) {
                maskFilter = BlurMaskFilter(blurScaled.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
        }
        c.drawBitmap(silAlphaBmp, pad.toFloat(), pad.toFloat(), p)
        val out = padded.extractAlpha()
        if (!padded.isRecycled) padded.recycle()
        RenderPools.contourMaskCache.put(fullKey, out)
        return out to pad
    }

    fun extractSilhouetteAlphaArray(silAlphaBmp: Bitmap): IntArray {
        val sw = silAlphaBmp.width
        val sh = silAlphaBmp.height
        if (silAlphaBmp.config == Bitmap.Config.ALPHA_8 && silAlphaBmp.rowBytes == sw) {
            val buf = ByteBuffer.allocate(sw * sh)
            silAlphaBmp.copyPixelsToBuffer(buf)
            val bytes = buf.array()
            val out = IntArray(sw * sh)
            for (i in out.indices) {
                out[i] = bytes[i].toInt() and 0xFF
            }
            return out
        }
        val argb = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        Canvas(argb).drawBitmap(silAlphaBmp, 0f, 0f, Paint().apply { color = Color.WHITE })
        val px = IntArray(sw * sh)
        argb.getPixels(px, 0, sw, 0, 0, sw, sh)
        if (!argb.isRecycled) argb.recycle()
        for (i in px.indices) {
            px[i] = (px[i] ushr 24) and 0xFF
        }
        return px
    }

    fun alphaArrayToAlphaBitmap(alpha: IntArray, w: Int, h: Int): Bitmap {
        val alphaBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        if (alphaBmp.config == Bitmap.Config.ALPHA_8 && alphaBmp.rowBytes == w) {
            val bytes = ByteArray(w * h)
            for (i in bytes.indices) {
                bytes[i] = alpha[i].coerceIn(0, 255).toByte()
            }
            alphaBmp.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
            return alphaBmp
        }
        if (!alphaBmp.isRecycled) alphaBmp.recycle()
        val px = IntArray(alpha.size)
        for (i in alpha.indices) {
            px[i] = (alpha[i].coerceIn(0, 255) shl 24) or 0x00FFFFFF
        }
        val argb = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        argb.setPixels(px, 0, w, 0, 0, w, h)
        val outAlpha = argb.extractAlpha()
        if (!argb.isRecycled) argb.recycle()
        return outAlpha
    }

    fun getOrBuildContourStroke(
        key: String,
        silAlphaBmp: Bitmap,
        pad: Int,
        radiusPx: Float
    ): Bitmap {
        RenderPools.contourMaskCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }
        val origAlpha = extractSilhouetteAlphaArray(silAlphaBmp)
        val res = ContourMaskMath.computeContourStrokeAlpha(
            origAlpha = origAlpha,
            sw = silAlphaBmp.width,
            sh = silAlphaBmp.height,
            pad = pad,
            radiusPx = radiusPx
        )
        val outAlpha = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
        RenderPools.contourMaskCache.put(key, outAlpha)
        return outAlpha
    }

    fun getOrBuildContourInnerShadow(
        key: String,
        silAlphaBmp: Bitmap,
        dxScaled: Float,
        dyScaled: Float,
        blurScaled: Float,
        spreadPct: Int = 0
    ): Bitmap {
        val fullKey = "$key|sp$spreadPct"
        RenderPools.contourMaskCache.get(fullKey)?.takeIf { !it.isRecycled }?.let { return it }
        val origAlpha = extractSilhouetteAlphaArray(silAlphaBmp)
        val res = ContourMaskMath.computeContourInnerShadowAlpha(
            origAlpha = origAlpha,
            sw = silAlphaBmp.width,
            sh = silAlphaBmp.height,
            dx = dxScaled,
            dy = dyScaled,
            blur = blurScaled,
            spreadPct = spreadPct
        )
        val outAlpha = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
        RenderPools.contourMaskCache.put(fullKey, outAlpha)
        return outAlpha
    }
}
