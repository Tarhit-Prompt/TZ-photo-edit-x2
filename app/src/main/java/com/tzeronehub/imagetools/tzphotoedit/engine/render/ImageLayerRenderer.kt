package com.tzeronehub.imagetools.tzphotoedit.engine.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
import com.tzeronehub.imagetools.tzphotoedit.engine.BlurEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.RenderCacheManager
import com.tzeronehub.imagetools.tzphotoedit.engine.ShapePathBuilder
import com.tzeronehub.imagetools.tzphotoedit.engine.ThreeDProjectionMath
import com.tzeronehub.imagetools.tzphotoedit.model.DrawPoint
import com.tzeronehub.imagetools.tzphotoedit.model.FillType
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.ThreeDShadowPreset
import com.tzeronehub.imagetools.tzphotoedit.model.ThreeDViewMode
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Modular ImageLayer renderer with adaptive silhouette resolution during 3D/blur/emboss drags,
 * contour Drop Shadow (with Spread + Gradient), contour Inner Shadow (with Choke + Gradient),
 * adaptive 3D extrusion stride, proportional reflection with gradient reverse,
 * PNG alpha cutout 3D shadow presets, and OOM-safe high-res export.
 */
internal object ImageLayerRenderer {

    private fun acquireImageBitmap(
        context: Context,
        layer: ImageLayer,
        overrideBitmap: Bitmap?,
        highResDecode: Boolean,
        ownedBitmaps: MutableList<Bitmap>
    ): Bitmap? {
        if (overrideBitmap != null) return overrideBitmap.takeIf { !it.isRecycled }
        val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
        val screenZoom = RenderPools.effectiveRenderZoom()
        val useHiRes = highResDecode || exportDim > 0
        val decodeCap = if (exportDim > 0) exportDim.coerceIn(2048, 8192) else 4608
        var bmp = if (useHiRes) {
            RenderPools.loadCachedHighResBitmap(context, layer.uriString, decodeCap)
                ?: RenderPools.loadBitmap(context, layer.uriString)
        } else {
            RenderPools.loadBitmap(context, layer.uriString)
        } ?: return null

        val ckWorkDim = when {
            exportDim > 0 -> exportDim.coerceIn(2048, 8192)
            highResDecode -> 2800
            else -> 1600
        }
        if (layer.removeColorEnabled) {
            val ckSuffix = ChromaKeyMath.cacheKeySuffix(
                layer.removeColorTarget,
                layer.removeColorTolerance,
                layer.removeColorSmoothEdges,
                layer.removeColorAdditional
            )
            val key = "${layer.uriString}_${ckSuffix}_w$ckWorkDim"
            val cached = RenderPools.chromaCache.get(key)
            bmp = if (cached != null && !cached.isRecycled) {
                cached
            } else {
                RenderPools.applyChromaKey(
                    bmp,
                    layer.removeColorTarget,
                    layer.removeColorTolerance,
                    layer.removeColorSmoothEdges,
                    layer.removeColorAdditional,
                    maxWorkDim = ckWorkDim
                ).also {
                    RenderPools.chromaCache.put(key, it)
                }
            }
        }
        val imgCachePrefix = "img_${layer.uriString.hashCode()}"
        if (layer.blur.enabled && layer.blur.radius > 0) {
            val blurCap = if (exportDim > 0) {
                exportDim.coerceIn(1200, 8192)
            } else {
                (max(layer.width, layer.height) * screenZoom).roundToInt().coerceIn(1440, 2400)
            }
            bmp = BlurEngine.applyBlurCached(bmp, layer.blur, imgCachePrefix, maxWorkDim = blurCap)
        }
        if (layer.emboss.enabled) {
            val embCap = if (exportDim > 0) {
                exportDim.coerceIn(1440, 8192)
            } else {
                (max(layer.width, layer.height) * screenZoom).roundToInt().coerceIn(1440, 2400)
            }
            bmp = BlurEngine.applyImageEmbossCached(bmp, layer.emboss, imgCachePrefix, maxWorkDim = embCap)
        }
        return bmp
    }

    fun buildImageSilhouette(
        context: Context,
        layer: ImageLayer,
        sc: RenderScratch,
        highRes: Boolean = false
    ): LayerSilhouette? {
        val drawW = layer.width.coerceAtLeast(1f)
        val drawH = layer.height.coerceAtLeast(1f)
        val hw = drawW / 2f
        val hh = drawH / 2f
        val ownedBitmaps = ArrayList<Bitmap>(2)
        try {
            val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
            val useHiRes = highRes || exportDim > 0
            val decodeCap = if (exportDim > 0) exportDim.coerceIn(2048, 8192) else 4608
            var bmp = if (useHiRes) {
                RenderPools.loadCachedHighResBitmap(context, layer.uriString, decodeCap)
                    ?: RenderPools.loadBitmap(context, layer.uriString)
            } else {
                RenderPools.loadBitmap(context, layer.uriString)
            } ?: return null

            if (layer.removeColorEnabled) {
                val ckWorkDim = when {
                    exportDim > 0 -> exportDim.coerceIn(2048, 8192)
                    highRes -> 2800
                    else -> 1600
                }
                val ckSuffix = ChromaKeyMath.cacheKeySuffix(
                    layer.removeColorTarget,
                    layer.removeColorTolerance,
                    layer.removeColorSmoothEdges,
                    layer.removeColorAdditional
                )
                val key = "${layer.uriString}_${ckSuffix}_w$ckWorkDim"
                val cached = RenderPools.chromaCache.get(key)
                bmp = if (cached != null && !cached.isRecycled) {
                    cached
                } else {
                    RenderPools.applyChromaKey(
                        bmp,
                        layer.removeColorTarget,
                        layer.removeColorTolerance,
                        layer.removeColorSmoothEdges,
                        layer.removeColorAdditional,
                        maxWorkDim = ckWorkDim
                    ).also {
                        RenderPools.chromaCache.put(key, it)
                    }
                }
            }
            if (layer.blur.enabled && layer.blur.radius > 0) {
                val blurCap = if (exportDim > 0) exportDim.coerceIn(1200, 8192) else 1600
                bmp = BlurEngine.applyBlurCached(bmp, layer.blur, "img_${layer.uriString.hashCode()}", maxWorkDim = blurCap)
            }

            val maxR = min(drawW, drawH) / 2f
            val r0 = if (layer.cornerEnabled.getOrElse(0) { true }) layer.cornerRadii.getOrElse(0) { 0f }.coerceIn(0f, maxR) else 0f
            val r1 = if (layer.cornerEnabled.getOrElse(1) { true }) layer.cornerRadii.getOrElse(1) { 0f }.coerceIn(0f, maxR) else 0f
            val r2 = if (layer.cornerEnabled.getOrElse(2) { true }) layer.cornerRadii.getOrElse(2) { 0f }.coerceIn(0f, maxR) else 0f
            val r3 = if (layer.cornerEnabled.getOrElse(3) { true }) layer.cornerRadii.getOrElse(3) { 0f }.coerceIn(0f, maxR) else 0f
            val hasCornerRadius = r0 > 0.5f || r1 > 0.5f || r2 > 0.5f || r3 > 0.5f

            val targetZoom = RenderPools.effectiveRenderZoom()
            val silMax = when {
                exportDim > 0 -> exportDim.toFloat().coerceIn(1600f, 8192f)
                else -> 2400f
            }
            val silScale = min(targetZoom, silMax / max(drawW, drawH))
            val silW = (drawW * silScale).roundToInt().coerceIn(8, silMax.roundToInt())
            val silH = (drawH * silScale).roundToInt().coerceIn(8, silMax.roundToInt())
            val silKey = buildImageSilhouetteKey(layer, bmp, hasOverrideBmp = false, hasOverrideSize = false, silW = silW, silH = silH, r0 = r0, r1 = r1, r2 = r2, r3 = r3)
            val silAlphaBmp = getOrBuildImageSilhouette(
                silKey, layer, bmp, drawW, drawH, silW, silH, silScale,
                layer.circularCrop, hasCornerRadius, r0, r1, r2, r3
            )
            val seedColor = if (layer.threeD.colorAuto || (layer.threeDShadow.enabled && layer.threeDShadow.colorAuto)) {
                if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                    layer.colorOverlay
                } else {
                    RenderPools.getOrSampleDominantColor(bmp)
                }
            } else {
                layer.threeD.color
            }
            return LayerSilhouette(
                alphaBmp = silAlphaBmp,
                key = silKey,
                left = -hw,
                top = -hh,
                width = drawW,
                height = drawH,
                halfW = hw,
                halfH = hh,
                defaultSeedColor = seedColor
            )
        } finally {
            for (b in ownedBitmaps) {
                if (!b.isRecycled) b.recycle()
            }
        }
    }

    fun renderImageLayer(
        context: Context,
        canvas: Canvas,
        layer: ImageLayer,
        alphaFactor: Float,
        sc: RenderScratch,
        overrideBitmap: Bitmap? = null,
        overrideSize: Pair<Float, Float>? = null,
        highResDecode: Boolean = false
    ) {
        val drawW = (overrideSize?.first ?: layer.width).coerceAtLeast(1f)
        val drawH = (overrideSize?.second ?: layer.height).coerceAtLeast(1f)
        val hw = drawW / 2f
        val hh = drawH / 2f
        val mainAlpha = (255 * alphaFactor).toInt().coerceIn(0, 255)

        val ownedBitmaps = ArrayList<Bitmap>(2)
        try {
            val bmp = acquireImageBitmap(context, layer, overrideBitmap, highResDecode, ownedBitmaps) ?: return

            val rect = sc.rectF
            rect.set(-hw, -hh, hw, hh)
            val maxR = min(drawW, drawH) / 2f
            val r0 = if (overrideSize == null && layer.cornerEnabled.getOrElse(0) { true }) layer.cornerRadii.getOrElse(0) { 0f }.coerceIn(0f, maxR) else 0f
            val r1 = if (overrideSize == null && layer.cornerEnabled.getOrElse(1) { true }) layer.cornerRadii.getOrElse(1) { 0f }.coerceIn(0f, maxR) else 0f
            val r2 = if (overrideSize == null && layer.cornerEnabled.getOrElse(2) { true }) layer.cornerRadii.getOrElse(2) { 0f }.coerceIn(0f, maxR) else 0f
            val r3 = if (overrideSize == null && layer.cornerEnabled.getOrElse(3) { true }) layer.cornerRadii.getOrElse(3) { 0f }.coerceIn(0f, maxR) else 0f
            val hasCornerRadius = r0 > 0.5f || r1 > 0.5f || r2 > 0.5f || r3 > 0.5f

            val shapePath = sc.path
            shapePath.reset()
            when {
                overrideSize == null && layer.circularCrop -> shapePath.addOval(rect, Path.Direction.CW)
                hasCornerRadius -> {
                    val rad8 = sc.radii8
                    rad8[0] = r0; rad8[1] = r0
                    rad8[2] = r1; rad8[3] = r1
                    rad8[4] = r2; rad8[5] = r2
                    rad8[6] = r3; rad8[7] = r3
                    shapePath.addRoundRect(rect, rad8, Path.Direction.CW)
                }
                else -> shapePath.addRect(rect, Path.Direction.CW)
            }

            val needsContourEffect = layer.shadow.enabled ||
                layer.innerShadow.enabled ||
                (layer.stroke.enabled && layer.stroke.width > 0f) ||
                (layer.threeD.enabled && layer.threeD.depth > 0) ||
                (layer.threeDShadow.enabled && layer.threeDShadow.preset != ThreeDShadowPreset.FLOOR_LINE)
            var silScale = 1f
            var silAlphaBmp: Bitmap? = null
            var silKey = ""
            if (needsContourEffect) {
                val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
                val targetZoom = RenderPools.effectiveRenderZoom()
                val silMax = when {
                    exportDim > 0 -> exportDim.toFloat().coerceIn(1600f, 8192f)
                    else -> 2400f
                }
                silScale = min(targetZoom, silMax / max(drawW, drawH))
                val silW = (drawW * silScale).roundToInt().coerceIn(8, silMax.roundToInt())
                val silH = (drawH * silScale).roundToInt().coerceIn(8, silMax.roundToInt())
                silKey = buildImageSilhouetteKey(layer, bmp, overrideBitmap != null, overrideSize != null, silW, silH, r0, r1, r2, r3)
                silAlphaBmp = getOrBuildImageSilhouette(silKey, layer, bmp, drawW, drawH, silW, silH, silScale, overrideSize == null && layer.circularCrop, hasCornerRadius, r0, r1, r2, r3)
            }

            // 0. 3D Shadow (Preset-aware: 3D Shape, Attached, Floor Line with PNG Alpha Cutout support)
            if (overrideSize == null && layer.threeDShadow.enabled) {
                val focal = ThreeDProjectionMath.recommendedFocalDistance(drawW, drawH, layer.threeD.depth)
                val autoSeedGrad = if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT) {
                    layer.colorOverlayGradient
                } else null
                val autoSeedCol = if (layer.threeDShadow.colorAuto) {
                    if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                        layer.colorOverlay
                    } else {
                        RenderPools.getOrSampleDominantColor(bmp)
                    }
                } else layer.threeDShadow.color
                ShadowAndEmbossRenderer.renderThreeDShadowWithPreset(
                    canvas = canvas,
                    halfW = hw,
                    halfH = hh,
                    tdShadow = layer.threeDShadow,
                    threeDDepth = if (layer.threeD.enabled) layer.threeD.depth else 10,
                    threeDAngle = layer.threeD.angle,
                    rotXDeg = layer.rotX,
                    rotYDeg = layer.rotY,
                    rotZDeg = 0f,
                    silAlphaBmp = silAlphaBmp,
                    silKey = silKey,
                    silLeft = -hw,
                    silTop = -hh,
                    silRight = hw,
                    silBottom = hh,
                    focalDistance = focal,
                    alphaFactor = alphaFactor,
                    sc = sc,
                    isPerspective = (layer.threeD.viewMode == ThreeDViewMode.PERSPECTIVE),
                    autoSeedColor = autoSeedCol,
                    autoSeedGradient = autoSeedGrad
                )
            }

            fun drawStrokeAndForegroundSurface() {
                // Contour-based PNG Stroke (Solid Color or Gradient)
                if (layer.stroke.enabled && layer.stroke.width > 0f && silAlphaBmp != null) {
                    val strokeRadPx = (layer.stroke.width * silScale).coerceAtLeast(0.9f)
                    val pad = ceil(strokeRadPx).toInt().coerceIn(2, 96) + 2
                    val stKey = "$silKey|st|$pad|${(strokeRadPx * 4f).roundToInt()}"
                    val strokeAlphaBmp = ShadowAndEmbossRenderer.getOrBuildContourStroke(stKey, silAlphaBmp, pad, strokeRadPx)
                    val padWorld = pad / silScale
                    sc.auxRectF.set(-hw - padWorld, -hh - padWorld, hw + padWorld, hh + padWorld)
                    val sp = sc.bitmapPaint
                    sp.reset()
                    sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                    if (layer.stroke.fillType == FillType.GRADIENT) {
                        val stAlpha = ((layer.stroke.opacity.coerceIn(0, 100) / 100f) * mainAlpha).roundToInt().coerceIn(0, 255)
                        val stLayer = canvas.saveLayer(sc.auxRectF, null)
                        sp.color = Color.argb(stAlpha, 255, 255, 255)
                        canvas.drawBitmap(strokeAlphaBmp, null, sc.auxRectF, sp)
                        val gp = sc.paint
                        gp.reset()
                        gp.flags = Paint.ANTI_ALIAS_FLAG
                        gp.style = Paint.Style.FILL
                        gp.shader = ShapePathBuilder.createShader(layer.stroke.gradient, -hw, -hh, drawW, drawH)
                        gp.xfermode = sc.srcInXfermode
                        canvas.drawRect(sc.auxRectF, gp)
                        gp.shader = null
                        gp.xfermode = null
                        canvas.restoreToCount(stLayer)
                    } else {
                        sp.color = RenderPools.strokePaintColor(layer.stroke, alphaFactor)
                        canvas.drawBitmap(strokeAlphaBmp, null, sc.auxRectF, sp)
                    }
                }

                // Foreground Bitmap + Color Overlay + Eraser Strokes + 3D Simulate Lighting
                val isGradientTint = layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT
                val has3dFaceLighting = layer.threeD.enabled && layer.threeD.simulateLighting
                val needOffscreen = layer.eraserStrokes.isNotEmpty() || isGradientTint || has3dFaceLighting
                val offscreenSave = if (needOffscreen) {
                    canvas.saveLayer(-hw - 20f, -hh - 20f, hw + 20f, hh + 20f, null)
                } else {
                    canvas.save()
                }

                if ((overrideSize == null && layer.circularCrop) || hasCornerRadius) {
                    canvas.clipPath(shapePath)
                }

                canvas.save()
                canvas.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)

                val paint = sc.bitmapPaint
                paint.reset()
                paint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                paint.alpha = mainAlpha
                paint.colorFilter = if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                    PorterDuffColorFilter(layer.colorOverlay, PorterDuff.Mode.SRC_ATOP)
                } else {
                    RenderPools.buildColorMatrixFilter(layer.brightness, layer.contrast, layer.saturation, layer.hue)
                }
                sc.rectF.set(-hw, -hh, hw, hh)
                canvas.drawBitmap(bmp, null, sc.rectF, paint)
                paint.colorFilter = null
                canvas.restore()

                if (isGradientTint) {
                    val gp = sc.paint
                    gp.reset()
                    gp.flags = Paint.ANTI_ALIAS_FLAG
                    gp.shader = ShapePathBuilder.createShader(layer.colorOverlayGradient, -hw, -hh, drawW, drawH)
                    gp.alpha = mainAlpha
                    gp.xfermode = sc.srcAtopXfermode
                    sc.rectF.set(-hw, -hh, hw, hh)
                    canvas.drawRect(sc.rectF, gp)
                    gp.shader = null
                    gp.xfermode = null
                }

                if (has3dFaceLighting) {
                    val lRad = layer.threeD.lightAngle * PI.toFloat() / 180f
                    val lAmt = (layer.threeD.lightIntensity.coerceIn(0, 100) / 100f)
                    val span = max(hw, hh) * 1.15f
                    val lx = cos(lRad) * span
                    val ly = sin(lRad) * span
                    val hiA = (75f * lAmt).roundToInt().coerceIn(0, 95)
                    val shA = (65f * lAmt).roundToInt().coerceIn(0, 85)
                    val lp = sc.paint
                    lp.reset()
                    lp.flags = Paint.ANTI_ALIAS_FLAG
                    lp.shader = LinearGradient(
                        lx, ly, -lx, -ly,
                        intArrayOf(Color.argb(hiA, 255, 255, 255), Color.TRANSPARENT, Color.argb(shA, 0, 0, 0)),
                        floatArrayOf(0f, 0.5f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    lp.xfermode = sc.srcAtopXfermode
                    sc.rectF.set(-hw, -hh, hw, hh)
                    canvas.drawRect(sc.rectF, lp)
                    lp.shader = null
                    lp.xfermode = null
                }

                if (layer.eraserStrokes.isNotEmpty()) {
                    val eraserScale = drawW / layer.width.coerceAtLeast(1f)
                    val ptsBuf = ArrayList<DrawPoint>(64)
                    for (es in layer.eraserStrokes) {
                        ptsBuf.clear()
                        for (pt in es.points) {
                            ptsBuf.add(DrawPoint((pt.x - 0.5f) * drawW, (pt.y - 0.5f) * drawH))
                        }
                        ShapeAndVectorRenderer.drawStroke(
                            canvas = canvas,
                            stroke = es.copy(
                                points = ptsBuf,
                                width = (es.width * eraserScale).coerceAtLeast(1f),
                                blur = es.blur * eraserScale,
                                eraser = true
                            ),
                            alphaFactor = 1f
                        )
                    }
                }

                // Contour-based PNG Inner Shadow (supports Solid + Gradient + Spread/Choke)
                if (layer.innerShadow.enabled && silAlphaBmp != null) {
                    val blurScaled = (layer.innerShadow.blur * silScale).coerceAtLeast(0f)
                    val dxScaled = layer.innerShadow.offsetX * silScale
                    val dyScaled = layer.innerShadow.offsetY * silScale
                    val ishKey = "$silKey|ish|${(dxScaled * 4f).roundToInt()}|${(dyScaled * 4f).roundToInt()}|${(blurScaled * 4f).roundToInt()}"
                    val ishAlphaBmp = ShadowAndEmbossRenderer.getOrBuildContourInnerShadow(
                        ishKey, silAlphaBmp, dxScaled, dyScaled, blurScaled, layer.innerShadow.spread
                    )
                    ShadowAndEmbossRenderer.drawMaskedInnerShadowBitmap(
                        canvas = canvas,
                        ishAlphaBmp = ishAlphaBmp,
                        shadow = layer.innerShadow,
                        alphaFactor = alphaFactor,
                        drawLeft = -hw,
                        drawTop = -hh,
                        drawRight = hw,
                        drawBottom = hh,
                        sc = sc
                    )
                }

                canvas.restoreToCount(offscreenSave)
            }

            // 0.5. Image Reflection (1:1 non-stretched default, flush at offset=0, gradient & gradientReverse toggle)
            if (layer.reflection.enabled && overrideSize == null) {
                val reflGeom = ThreeDProjectionMath.computeReflectionGeometry(
                    anchorBottomY = hh,
                    contentHeight = drawH,
                    offset = layer.reflection.offset,
                    stretchPct = layer.reflection.stretch
                )
                val profile = ThreeDProjectionMath.computeReflectionGradientProfile(
                    opacityPct = layer.reflection.opacity,
                    gradientPct = layer.reflection.gradient,
                    reverse = layer.reflection.gradientReverse
                )
                val strokePad = if (layer.stroke.enabled) layer.stroke.width + 6f else 6f
                val reflBoxL = -hw - strokePad
                val reflBoxR = hw + strokePad
                val reflBoxT = min(reflGeom.topY, reflGeom.bottomY) - strokePad
                val reflBoxB = max(reflGeom.topY, reflGeom.bottomY) + strokePad

                val reflLayer = canvas.saveLayer(reflBoxL, reflBoxT, reflBoxR, reflBoxB, null)
                canvas.save()
                canvas.translate(0f, reflGeom.topY)
                canvas.scale(1f, reflGeom.scaleY)
                canvas.translate(0f, -hh)
                drawStrokeAndForegroundSurface()
                canvas.restore()

                val gp = sc.paint
                gp.reset()
                gp.flags = Paint.ANTI_ALIAS_FLAG
                gp.style = Paint.Style.FILL
                val gradCols = IntArray(profile.alphas.size) { i ->
                    Color.argb((profile.alphas[i] * 255f).roundToInt().coerceIn(0, 255), 0, 0, 0)
                }
                gp.shader = LinearGradient(
                    0f, reflGeom.topY,
                    0f, max(reflGeom.topY + 1f, reflGeom.bottomY),
                    gradCols,
                    profile.positions,
                    Shader.TileMode.CLAMP
                )
                gp.xfermode = sc.dstInXfermode
                canvas.drawRect(reflBoxL, reflBoxT, reflBoxR, reflBoxB, gp)
                gp.xfermode = null
                gp.shader = null
                canvas.restoreToCount(reflLayer)
            }

            // 1. Contour-based Drop Shadow (supports Solid + Gradient Shadow + Spread)
            if (layer.shadow.enabled && silAlphaBmp != null) {
                val blurScaled = (layer.shadow.blur * silScale).coerceAtLeast(0f)
                val pad = if (blurScaled > 0.5f) ceil(blurScaled * 2.2f).toInt().coerceIn(4, 160) else 2
                val shKey = "$silKey|sh|$pad|${(blurScaled * 4f).roundToInt()}"
                val (shadowAlphaBmp, actualPad) = ShadowAndEmbossRenderer.getOrBuildContourShadow(
                    shKey, silAlphaBmp, pad, blurScaled, layer.shadow.spread
                )
                val padWorld = actualPad / silScale
                ShadowAndEmbossRenderer.drawMaskedDropShadowBitmap(
                    canvas = canvas,
                    shadowAlphaBmp = shadowAlphaBmp,
                    shadow = layer.shadow,
                    alphaFactor = alphaFactor,
                    drawLeft = -hw - padWorld + layer.shadow.offsetX,
                    drawTop = -hh - padWorld + layer.shadow.offsetY,
                    drawRight = hw + padWorld + layer.shadow.offsetX,
                    drawBottom = hh + padWorld + layer.shadow.offsetY,
                    sc = sc
                )
            }

            // 1.5. Image-to-3D Extrusion with Auto/Color/Gradient depth, Perspective/Oblique projection & adaptive drag stride
            if (layer.threeD.enabled && layer.threeD.depth > 0 && silAlphaBmp != null) {
                val autoUseGrad = layer.threeD.colorAuto && layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT
                val manualUseGrad = !layer.threeD.colorAuto && layer.threeD.fillType == FillType.GRADIENT
                val extrudeGrad = if (autoUseGrad) {
                    RenderPools.darkenGradient(layer.colorOverlayGradient, layer.threeD.darken)
                } else if (manualUseGrad) {
                    layer.threeD.gradient
                } else null

                val autoSeed = if (layer.threeD.colorAuto) {
                    if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                        layer.colorOverlay
                    } else {
                        RenderPools.getOrSampleDominantColor(bmp)
                    }
                } else layer.threeD.color
                val baseExtrudeColor = if (layer.threeD.colorAuto) {
                    RenderPools.darkenColor(autoSeed, layer.threeD.darken / 100f)
                } else {
                    layer.threeD.color
                }
                val gradSliceBmp = if (extrudeGrad != null) {
                    val gw = silAlphaBmp.width.coerceAtLeast(1)
                    val gh = silAlphaBmp.height.coerceAtLeast(1)
                    val gKey = "g3d|$silKey|${extrudeGrad.hashCode()}|${gw}x$gh"
                    RenderPools.contourMaskCache.get(gKey)?.takeIf { !it.isRecycled } ?: run {
                        val out = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888)
                        val gc = Canvas(out)
                        val gp = Paint(Paint.ANTI_ALIAS_FLAG)
                        gp.color = Color.WHITE
                        gc.drawBitmap(silAlphaBmp, 0f, 0f, gp)
                        gp.shader = ShapePathBuilder.createShader(extrudeGrad, 0f, 0f, gw.toFloat(), gh.toFloat())
                        gp.xfermode = sc.srcInXfermode
                        gc.drawRect(0f, 0f, gw.toFloat(), gh.toFloat(), gp)
                        RenderPools.contourMaskCache.put(gKey, out)
                        out
                    }
                } else null

                val ep = sc.bitmapPaint
                ep.reset()
                ep.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                val depth = layer.threeD.depth.coerceAtLeast(1)
                val stride = 1
                val isPersp = layer.threeD.viewMode == ThreeDViewMode.PERSPECTIVE
                val focal = ThreeDProjectionMath.recommendedFocalDistance(drawW, drawH, depth)
                val slices = ThreeDProjectionMath.computeExtrusionSlices(
                    depth = depth,
                    angleDeg = layer.threeD.angle,
                    stride = stride,
                    hasTilt3D = false,
                    simulateLighting = layer.threeD.simulateLighting,
                    lightAngleDeg = layer.threeD.lightAngle,
                    lightIntensityPct = layer.threeD.lightIntensity,
                    isPerspective = isPersp,
                    focalDistance = focal
                )
                for (slice in slices) {
                    val shw = hw * slice.scale
                    val shh = hh * slice.scale
                    sc.auxRectF.set(-shw + slice.offsetX, -shh + slice.offsetY, shw + slice.offsetX, shh + slice.offsetY)
                    if (gradSliceBmp != null) {
                        ep.alpha = mainAlpha
                        ep.colorFilter = if (layer.threeD.simulateLighting) {
                            RenderPools.buildColorMatrixFilter(
                                brightness = ((slice.brightnessFactor - 1f) * 100f).roundToInt().coerceIn(-80, 80),
                                contrast = 0,
                                saturation = 0,
                                hue = 0
                            )
                        } else null
                        canvas.drawBitmap(gradSliceBmp, null, sc.auxRectF, ep)
                    } else {
                        ep.colorFilter = null
                        val litCol = if (layer.threeD.simulateLighting) {
                            RenderPools.modulateRgbBrightness(baseExtrudeColor, slice.brightnessFactor)
                        } else {
                            baseExtrudeColor
                        }
                        ep.color = RenderPools.multiplyAlpha(litCol, alphaFactor)
                        canvas.drawBitmap(silAlphaBmp, null, sc.auxRectF, ep)
                    }
                }
                ep.colorFilter = null
            }

            // 2 & 3 & 4. Stroke + Foreground + Inner Shadow
            drawStrokeAndForegroundSurface()
        } finally {
            for (b in ownedBitmaps) {
                if (!b.isRecycled) b.recycle()
            }
        }
    }

    private fun buildImageSilhouetteKey(
        layer: ImageLayer,
        bmp: Bitmap,
        hasOverrideBmp: Boolean,
        hasOverrideSize: Boolean,
        silW: Int,
        silH: Int,
        r0: Float,
        r1: Float,
        r2: Float,
        r3: Float
    ): String {
        val srcId = if (hasOverrideBmp) "ov_${bmp.generationId}" else layer.uriString
        return buildString(96) {
            append(srcId).append('|').append(silW).append('x').append(silH)
            append('|').append(if (layer.flipH) 1 else 0).append(if (layer.flipV) 1 else 0)
            append('|').append(if (!hasOverrideSize && layer.circularCrop) 1 else 0)
            if (!hasOverrideSize) {
                append('|').append(r0.roundToInt()).append(',').append(r1.roundToInt())
                    .append(',').append(r2.roundToInt()).append(',').append(r3.roundToInt())
            }
            if (!hasOverrideBmp && layer.removeColorEnabled) {
                append("|ck:").append(
                    ChromaKeyMath.cacheKeySuffix(
                        layer.removeColorTarget,
                        layer.removeColorTolerance,
                        layer.removeColorSmoothEdges,
                        layer.removeColorAdditional
                    )
                )
            }
            if (!hasOverrideBmp && layer.blur.enabled && layer.blur.radius > 0) {
                append("|bl:").append(layer.blur.mode.name).append(':').append(layer.blur.radius)
                    .append(':').append(layer.blur.intensity).append(':')
                    .append((layer.blur.centerX * 100f).roundToInt()).append(',')
                    .append((layer.blur.centerY * 100f).roundToInt())
            }
            if (layer.eraserStrokes.isNotEmpty()) {
                append("|es:").append(layer.eraserStrokes.size).append(':').append(layer.eraserStrokes.hashCode())
            }
        }
    }

    private fun getOrBuildImageSilhouette(
        silKey: String,
        layer: ImageLayer,
        bmp: Bitmap,
        drawW: Float,
        drawH: Float,
        silW: Int,
        silH: Int,
        silScale: Float,
        circular: Boolean,
        hasCornerRadius: Boolean,
        r0: Float,
        r1: Float,
        r2: Float,
        r3: Float
    ): Bitmap {
        RenderPools.contourMaskCache.get("sil|$silKey")?.takeIf { !it.isRecycled }?.let { return it }

        val argb = Bitmap.createBitmap(silW, silH, Bitmap.Config.ARGB_8888)
        val c = Canvas(argb)
        val clipRect = RectF(0f, 0f, silW.toFloat(), silH.toFloat())
        if (circular) {
            val cp = Path().apply { addOval(clipRect, Path.Direction.CW) }
            c.clipPath(cp)
        } else if (hasCornerRadius) {
            val maxSr = min(silW, silH) * 0.5f
            val rad = floatArrayOf(
                (r0 * silScale).coerceIn(0f, maxSr), (r0 * silScale).coerceIn(0f, maxSr),
                (r1 * silScale).coerceIn(0f, maxSr), (r1 * silScale).coerceIn(0f, maxSr),
                (r2 * silScale).coerceIn(0f, maxSr), (r2 * silScale).coerceIn(0f, maxSr),
                (r3 * silScale).coerceIn(0f, maxSr), (r3 * silScale).coerceIn(0f, maxSr)
            )
            val cp = Path().apply { addRoundRect(clipRect, rad, Path.Direction.CW) }
            c.clipPath(cp)
        }

        c.save()
        c.translate(silW * 0.5f, silH * 0.5f)
        c.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)
        c.translate(-silW * 0.5f, -silH * 0.5f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        c.drawBitmap(bmp, null, clipRect, p)
        c.restore()

        if (layer.eraserStrokes.isNotEmpty()) {
            val eraserSx = silW.toFloat() / drawW.coerceAtLeast(1f)
            val eraserSy = silH.toFloat() / drawH.coerceAtLeast(1f)
            val eraserAvgScale = (eraserSx + eraserSy) * 0.5f
            val ptsBuf = ArrayList<DrawPoint>(64)
            for (es in layer.eraserStrokes) {
                ptsBuf.clear()
                for (pt in es.points) {
                    ptsBuf.add(DrawPoint(pt.x * silW, pt.y * silH))
                }
                ShapeAndVectorRenderer.drawStroke(
                    canvas = c,
                    stroke = es.copy(
                        points = ptsBuf,
                        width = (es.width * eraserAvgScale).coerceAtLeast(1f),
                        blur = es.blur * eraserAvgScale,
                        eraser = true
                    ),
                    alphaFactor = 1f
                )
            }
        }

        val alphaBmp = argb.extractAlpha()
        if (!argb.isRecycled) argb.recycle()
        RenderPools.contourMaskCache.put("sil|$silKey", alphaBmp)
        return alphaBmp
    }

    fun renderImageLayerHighRes(context: Context, layer: ImageLayer): Bitmap? {
        val hasContourOrSurfaceFx = layer.shadow.enabled ||
            layer.innerShadow.enabled ||
            (layer.stroke.enabled && layer.stroke.width > 0f) ||
            (layer.blur.enabled && layer.blur.radius > 0) ||
            layer.emboss.enabled ||
            (layer.threeD.enabled && layer.threeD.depth > 0) ||
            layer.threeDShadow.enabled ||
            layer.reflection.enabled
        val srcBmp = if (!hasContourOrSurfaceFx) RenderPools.loadHighResBitmap(context, layer.uriString, maxDim = 8192) else null
        if (srcBmp == null) return null

        val hasCorner = layer.cornerRadii.any { it > 0.5f }
        val isUnmodified = !layer.flipH && !layer.flipV &&
            !layer.circularCrop && !hasCorner &&
            !layer.colorOverlayEnabled && !layer.removeColorEnabled &&
            layer.brightness == 0 && layer.contrast == 0 &&
            layer.saturation == 0 && layer.hue == 0 &&
            layer.eraserStrokes.isEmpty() && !hasContourOrSurfaceFx &&
            !layer.maskEnabled && !layer.perspectiveEnabled &&
            layer.opacity >= 100
        if (isUnmodified) {
            return srcBmp
        }

        val outScale = min(1f, 8192f / max(srcBmp.width, srcBmp.height).coerceAtLeast(1))
        val outW = (srcBmp.width * outScale).toInt().coerceAtLeast(1)
        val outH = (srcBmp.height * outScale).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val sc = RenderPools.scratch()
        val scaleFromLayer = outW.toFloat() / layer.width.coerceAtLeast(1f)
        val hw = outW / 2f
        val hh = outH / 2f

        var workingBmp = srcBmp
        if (layer.removeColorEnabled) {
            workingBmp = RenderPools.applyChromaKey(
                srcBmp,
                layer.removeColorTarget,
                layer.removeColorTolerance,
                layer.removeColorSmoothEdges,
                layer.removeColorAdditional,
                maxWorkDim = 8192
            )
        }

        canvas.save()
        canvas.translate(hw, hh)

        val rect = sc.rectF
        rect.set(-hw, -hh, hw, hh)
        val maxR = min(outW.toFloat(), outH.toFloat()) / 2f
        val r0 = if (layer.cornerEnabled.getOrElse(0) { true }) (layer.cornerRadii.getOrElse(0) { 0f } * scaleFromLayer).coerceIn(0f, maxR) else 0f
        val r1 = if (layer.cornerEnabled.getOrElse(1) { true }) (layer.cornerRadii.getOrElse(1) { 0f } * scaleFromLayer).coerceIn(0f, maxR) else 0f
        val r2 = if (layer.cornerEnabled.getOrElse(2) { true }) (layer.cornerRadii.getOrElse(2) { 0f } * scaleFromLayer).coerceIn(0f, maxR) else 0f
        val r3 = if (layer.cornerEnabled.getOrElse(3) { true }) (layer.cornerRadii.getOrElse(3) { 0f } * scaleFromLayer).coerceIn(0f, maxR) else 0f
        val hasScaledCorner = r0 > 0.5f || r1 > 0.5f || r2 > 0.5f || r3 > 0.5f

        val shapePath = sc.path
        shapePath.reset()
        when {
            layer.circularCrop -> shapePath.addOval(rect, Path.Direction.CW)
            hasScaledCorner -> {
                val rad8 = sc.radii8
                rad8[0] = r0; rad8[1] = r0
                rad8[2] = r1; rad8[3] = r1
                rad8[4] = r2; rad8[5] = r2
                rad8[6] = r3; rad8[7] = r3
                shapePath.addRoundRect(rect, rad8, Path.Direction.CW)
            }
            else -> shapePath.addRect(rect, Path.Direction.CW)
        }

        if (layer.maskEnabled && layer.maskPoints.size >= 3) {
            val maskPath = sc.auxPath
            maskPath.reset()
            maskPath.moveTo((layer.maskPoints[0].x - 0.5f) * outW, (layer.maskPoints[0].y - 0.5f) * outH)
            for (i in 1 until layer.maskPoints.size) {
                maskPath.lineTo((layer.maskPoints[i].x - 0.5f) * outW, (layer.maskPoints[i].y - 0.5f) * outH)
            }
            maskPath.close()
            if (layer.maskInvert) {
                val outer = Path().apply { addRect(-hw * 2f, -hh * 2f, hw * 2f, hh * 2f, Path.Direction.CW) }
                outer.op(maskPath, Path.Op.DIFFERENCE)
                canvas.clipPath(outer)
            } else {
                canvas.clipPath(maskPath)
            }
        }

        if (layer.circularCrop || hasScaledCorner) {
            canvas.clipPath(shapePath)
        }

        val alphaFactor = (layer.opacity.coerceIn(0, 100) / 100f)
        val mainAlpha = (255 * alphaFactor).toInt().coerceIn(0, 255)
        val isGradientTint = layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT
        val needOffscreen = layer.eraserStrokes.isNotEmpty() || isGradientTint
        val offSave = if (needOffscreen) {
            canvas.saveLayer(-hw, -hh, hw, hh, null)
        } else {
            canvas.save()
        }

        canvas.save()
        canvas.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)
        val paint = sc.bitmapPaint
        paint.reset()
        paint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
        paint.alpha = mainAlpha
        paint.colorFilter = if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
            PorterDuffColorFilter(layer.colorOverlay, PorterDuff.Mode.SRC_ATOP)
        } else {
            RenderPools.buildColorMatrixFilter(layer.brightness, layer.contrast, layer.saturation, layer.hue)
        }
        canvas.drawBitmap(workingBmp, null, rect, paint)
        paint.colorFilter = null
        canvas.restore()

        if (isGradientTint) {
            val gp = sc.paint
            gp.reset()
            gp.flags = Paint.ANTI_ALIAS_FLAG
            gp.shader = ShapePathBuilder.createShader(layer.colorOverlayGradient, -hw, -hh, outW.toFloat(), outH.toFloat())
            gp.alpha = mainAlpha
            gp.xfermode = sc.srcAtopXfermode
            canvas.drawRect(rect, gp)
            gp.shader = null
            gp.xfermode = null
        }

        if (layer.eraserStrokes.isNotEmpty()) {
            val ptsBuf = ArrayList<DrawPoint>(64)
            for (es in layer.eraserStrokes) {
                ptsBuf.clear()
                for (pt in es.points) {
                    ptsBuf.add(DrawPoint((pt.x - 0.5f) * outW, (pt.y - 0.5f) * outH))
                }
                ShapeAndVectorRenderer.drawStroke(
                    canvas = canvas,
                    stroke = es.copy(
                        points = ptsBuf,
                        width = (es.width * scaleFromLayer).coerceAtLeast(1f),
                        blur = es.blur * scaleFromLayer,
                        eraser = true
                    ),
                    alphaFactor = 1f
                )
            }
        }

        canvas.restoreToCount(offSave)
        canvas.restore()

        if (workingBmp !== srcBmp && !workingBmp.isRecycled) workingBmp.recycle()
        if (!srcBmp.isRecycled) srcBmp.recycle()
        return out
    }
}
