package com.tzeronehub.imagetools.tzphotoedit.engine.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import com.tzeronehub.imagetools.tzphotoedit.engine.BlurEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.RenderCacheManager
import com.tzeronehub.imagetools.tzphotoedit.engine.ShapePathBuilder
import com.tzeronehub.imagetools.tzphotoedit.engine.TextVectorRunSplitter
import com.tzeronehub.imagetools.tzphotoedit.engine.ThreeDProjectionMath
import com.tzeronehub.imagetools.tzphotoedit.model.AssetRepository
import com.tzeronehub.imagetools.tzphotoedit.model.FillType
import com.tzeronehub.imagetools.tzphotoedit.model.GradientFill
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer
import com.tzeronehub.imagetools.tzphotoedit.model.ThreeDShadowPreset
import com.tzeronehub.imagetools.tzphotoedit.model.ThreeDViewMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Modular TextLayer measurement & renderer using vector glyph outlines (Adobe Illustrator-style
 * Create Outlines via Paint.getTextPath) for razor-sharp rendering at any zoom level,
 * with emoji fallback preservation, adaptive 3D extrusion, vector Spread/Inner Shadow, and Emboss.
 */
internal object TextLayerRenderer {

    fun resolveTextLines(layer: TextLayer, paint: Paint, wrapWidth: Float? = null): List<String> {
        val paragraphs = layer.text.split("\n").ifEmpty { listOf(" ") }
        val maxW = wrapWidth?.takeIf { it > 20f && layer.curve == 0 } ?: return paragraphs
        val out = mutableListOf<String>()
        for (para in paragraphs) {
            if (para.isEmpty()) {
                out.add(" ")
                continue
            }
            if (paint.measureText(para) <= maxW) {
                out.add(para)
                continue
            }
            val words = para.split(" ")
            var line = StringBuilder()
            for (word in words) {
                val candidate = if (line.isEmpty()) word else "$line $word"
                if (paint.measureText(candidate) <= maxW) {
                    line = StringBuilder(candidate)
                } else {
                    if (line.isNotEmpty()) {
                        out.add(line.toString())
                        line = StringBuilder()
                    }
                    if (paint.measureText(word) <= maxW) {
                        line.append(word)
                    } else {
                        var chunk = StringBuilder()
                        for (ch in word) {
                            val next = chunk.toString() + ch
                            if (chunk.isNotEmpty() && paint.measureText(next) > maxW) {
                                out.add(chunk.toString())
                                chunk = StringBuilder(ch.toString())
                            } else {
                                chunk.append(ch)
                            }
                        }
                        line = chunk
                    }
                }
            }
            if (line.isNotEmpty()) out.add(line.toString())
        }
        return out.ifEmpty { listOf(" ") }
    }

    fun measureTextBounds(layer: TextLayer, context: Context? = null): Pair<Float, Float> {
        val paint = RenderPools.scratch().auxTextPaint
        configureTextPaint(paint, context, layer, alphaOverride = 255)
        val lines = layer.text.split("\n").ifEmpty { listOf(" ") }
        var maxW = 0f
        for (line in lines) {
            maxW = max(maxW, paint.measureText(line.ifEmpty { " " }))
        }
        val fm = paint.fontMetrics
        val lineH = (fm.descent - fm.ascent) * layer.lineSpacing
        val totalH = lineH * lines.size + 4f
        val totalW = maxW + layer.paddingLeft + layer.paddingRight
        return Pair(totalW.coerceAtLeast(60f), totalH.coerceAtLeast(48f))
    }

    fun measureWrappedTextBounds(layer: TextLayer, targetBoxW: Float, context: Context? = null): Pair<Float, Float> {
        val paint = RenderPools.scratch().auxTextPaint
        configureTextPaint(paint, context, layer, alphaOverride = 255)
        val padAndMargin = layer.paddingLeft + layer.paddingRight
        val availTextW = (targetBoxW - padAndMargin).coerceAtLeast(paint.measureText("W"))
        val lines = resolveTextLines(layer, paint, availTextW)
        var maxW = 0f
        for (line in lines) {
            maxW = max(maxW, paint.measureText(line.ifEmpty { " " }))
        }
        val fm = paint.fontMetrics
        val lineH = (fm.descent - fm.ascent) * layer.lineSpacing
        val totalH = lineH * lines.size + 4f
        val finalW = max(targetBoxW, maxW + padAndMargin).coerceAtLeast(60f)
        return Pair(finalW, totalH.coerceAtLeast(48f))
    }

    fun configureTextPaint(paint: TextPaint, context: Context?, layer: TextLayer, alphaOverride: Int) {
        val styleBits = when {
            layer.bold && layer.italic -> Typeface.BOLD_ITALIC
            layer.bold -> Typeface.BOLD
            layer.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        paint.reset()
        paint.flags = Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG
        paint.hinting = Paint.HINTING_OFF
        paint.typeface = AssetRepository.resolveTypeface(context, layer.fontName, styleBits)
        paint.textSize = layer.fontSize
        paint.isUnderlineText = layer.underline
        paint.isStrikeThruText = layer.strikethrough
        paint.letterSpacing = layer.letterSpacing
        paint.color = layer.effectiveFillColor()
        paint.alpha = alphaOverride
    }

    private fun applyTextFill(
        context: Context,
        paint: Paint,
        layer: TextLayer,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        alphaOverride: Int,
        sc: RenderScratch
    ) {
        val texBmp = layer.textureUri?.let { RenderPools.loadBitmap(context, it) }
        if (texBmp != null) {
            paint.shader = RenderPools.shaderForTexture(sc, texBmp)
            paint.alpha = alphaOverride
        } else if (layer.effectiveFillType() == FillType.GRADIENT) {
            paint.shader = ShapePathBuilder.createShader(layer.gradient, left, top, w, h)
            paint.alpha = alphaOverride
        } else {
            paint.shader = null
            paint.color = layer.effectiveFillColor()
            paint.alpha = alphaOverride
        }
    }

    private data class TextLayoutInfo(
        val lines: List<String>,
        val flatText: String,
        val curvePath: Path?,
        val effLeft: Float,
        val effTop: Float,
        val effW: Float,
        val effH: Float,
        val maxLineW: Float,
        val lineHeight: Float,
        val totalTextH: Float,
        val startY: Float,
        val padCenterShiftX: Float,
        val inkTop: Float,
        val inkBottom: Float
    )

    private fun computeTextLayout(layer: TextLayer, basePaint: TextPaint, sc: RenderScratch): TextLayoutInfo {
        val padAndMargin = layer.paddingLeft + layer.paddingRight
        val availTextW = (layer.width - padAndMargin).coerceAtLeast(basePaint.measureText("W"))
        val rawParagraphs = layer.text.split("\n").ifEmpty { listOf(" ") }
        var rawMaxW = 0f
        for (para in rawParagraphs) {
            rawMaxW = max(rawMaxW, basePaint.measureText(para.ifEmpty { " " }))
        }
        val lines = if (layer.curve == 0 && availTextW < rawMaxW - 2f) {
            resolveTextLines(layer, basePaint, availTextW)
        } else {
            rawParagraphs
        }
        val fm = basePaint.fontMetrics
        val lineHeight = (fm.descent - fm.ascent) * layer.lineSpacing
        val totalTextH = lineHeight * lines.size
        var maxLineW = 0f
        for (l in lines) {
            maxLineW = max(maxLineW, basePaint.measureText(l.ifEmpty { " " }))
        }
        val padCenterShiftX = (layer.paddingLeft - layer.paddingRight) * 0.5f
        val startY = -totalTextH / 2f - fm.ascent

        val isCurved = layer.curve != 0
        val flatText = if (isCurved) layer.text.replace("\n", " ") else ""
        val curvePath: Path?
        val effLeft: Float
        val effTop: Float
        val effW: Float
        val effH: Float
        val inkTop: Float
        val inkBottom: Float

        if (isCurved) {
            val radius = (1800f / abs(layer.curve).coerceAtLeast(1)).coerceIn(80f, 1800f)
            val path = sc.path
            path.reset()
            val arcRect = sc.rectF
            if (layer.curve > 0) {
                arcRect.set(-radius, -radius * 0.1f, radius, radius * 1.9f)
            } else {
                arcRect.set(-radius, -radius * 1.9f, radius, radius * 0.1f)
            }
            val sweep = if (layer.curve > 0) 170f else -170f
            val start = if (layer.curve > 0) -90f - sweep / 2f else 90f - sweep / 2f
            path.addArc(arcRect, start, sweep)
            curvePath = path

            val flatLen = basePaint.measureText(flatText.ifEmpty { " " })
            val halfTheta = min(PI.toFloat() * 0.47f, (flatLen * 0.55f) / radius)
            val spanX = radius * sin(halfTheta) + layer.fontSize * 0.65f
            val arcTop: Float
            val arcBot: Float
            if (layer.curve > 0) {
                arcTop = -radius * 0.1f + fm.ascent
                arcBot = radius * 0.9f - radius * cos(halfTheta) + fm.descent
            } else {
                arcTop = -radius * 0.9f + radius * cos(halfTheta) + fm.ascent
                arcBot = radius * 0.1f + fm.descent
            }
            effLeft = padCenterShiftX - max(spanX, maxLineW * 0.5f)
            effTop = arcTop
            effW = max(spanX * 2f, maxLineW).coerceAtLeast(16f)
            effH = max(arcBot - arcTop, lineHeight).coerceAtLeast(16f)
            inkTop = effTop
            inkBottom = effTop + effH
        } else {
            curvePath = null
            effLeft = -maxLineW * 0.5f + padCenterShiftX
            effTop = -totalTextH * 0.5f
            effW = max(maxLineW, 8f)
            effH = max(totalTextH, 8f)

            val firstIdx = lines.indexOfFirst { it.isNotBlank() }.takeIf { it >= 0 } ?: 0
            val lastIdx = lines.indexOfLast { it.isNotBlank() }.takeIf { it >= 0 } ?: lines.lastIndex
            val firstTxt = lines[firstIdx].trim().ifEmpty { "H" }
            val lastTxt = lines[lastIdx].trim().ifEmpty { "H" }

            basePaint.getTextBounds(firstTxt, 0, firstTxt.length, sc.rect)
            val measuredTop = if (!sc.rect.isEmpty) {
                startY + firstIdx * lineHeight + sc.rect.top.toFloat()
            } else {
                startY + firstIdx * lineHeight + fm.ascent
            }
            basePaint.getTextBounds(lastTxt, 0, lastTxt.length, sc.rect)
            val measuredBottom = if (!sc.rect.isEmpty) {
                startY + lastIdx * lineHeight + sc.rect.bottom.toFloat()
            } else {
                startY + lastIdx * lineHeight + fm.descent
            }
            inkTop = measuredTop
            inkBottom = max(measuredTop + 6f, measuredBottom)
        }

        return TextLayoutInfo(
            lines = lines,
            flatText = flatText,
            curvePath = curvePath,
            effLeft = effLeft,
            effTop = effTop,
            effW = effW,
            effH = effH,
            maxLineW = maxLineW,
            lineHeight = lineHeight,
            totalTextH = totalTextH,
            startY = startY,
            padCenterShiftX = padCenterShiftX,
            inkTop = inkTop,
            inkBottom = inkBottom
        )
    }

    private fun getOrBuildTextVectorGeometry(
        layer: TextLayer,
        info: TextLayoutInfo,
        basePaint: TextPaint,
        sc: RenderScratch
    ): TextVectorGeometry {
        val key = buildString(112) {
            append("tvec|").append(layer.text.hashCode()).append('|').append(layer.text.length)
            append('|').append(layer.fontName)
            append('|').append((layer.fontSize * 100f).roundToInt())
            append('|').append(if (layer.bold) 1 else 0)
            append(if (layer.italic) 1 else 0)
            append(if (layer.underline) 1 else 0)
            append(if (layer.strikethrough) 1 else 0)
            append('|').append((layer.letterSpacing * 1000f).roundToInt())
            append('|').append((layer.lineSpacing * 1000f).roundToInt())
            append('|').append(layer.align)
            append('|').append((layer.paddingLeft * 10f).roundToInt())
            append('|').append((layer.paddingRight * 10f).roundToInt())
            append('|').append((layer.width * 10f).roundToInt())
        }
        RenderPools.vectorTextCache.get(key)?.let { return it }

        val fullPath = Path().apply { fillType = Path.FillType.WINDING }
        val fallbackRuns = ArrayList<TextFallbackRun>()
        val probePaint = TextPaint(basePaint).apply {
            textAlign = Paint.Align.LEFT
            style = Paint.Style.FILL
            shader = null
            maskFilter = null
            isUnderlineText = false
            isStrikeThruText = false
            hinting = Paint.HINTING_OFF
            flags = Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG
        }
        val fm = probePaint.fontMetrics
        val strokeThickness = max(1f, probePaint.textSize * 0.068f)
        val runPath = sc.tempVectorRunPath

        for (idx in info.lines.indices) {
            val line = info.lines[idx]
            if (line.isBlank()) continue
            val lineW = probePaint.measureText(line)
            val lineLeftX = when (layer.align) {
                0 -> -info.maxLineW * 0.5f + info.padCenterShiftX
                2 -> info.maxLineW * 0.5f - lineW + info.padCenterShiftX
                else -> -lineW * 0.5f + info.padCenterShiftX
            }
            val baselineY = info.startY + idx * info.lineHeight

            val segments = TextVectorRunSplitter.splitLineSegments(line)
            var curX = lineLeftX
            for (seg in segments) {
                val segText = seg.text
                val segW = probePaint.measureText(segText)
                if (seg.isPotentialEmoji && TextVectorRunSplitter.containsForcedColorEmoji(segText)) {
                    fallbackRuns.add(TextFallbackRun(segText, curX, baselineY))
                } else {
                    runPath.reset()
                    probePaint.getTextPath(segText, 0, segText.length, curX, baselineY, runPath)
                    if (runPath.isEmpty && segText.isNotBlank()) {
                        fallbackRuns.add(TextFallbackRun(segText, curX, baselineY))
                    } else if (!runPath.isEmpty) {
                        fullPath.addPath(runPath)
                    }
                }
                curX += segW
            }

            if (layer.underline && lineW > 0.5f) {
                val ulTop = baselineY + max(strokeThickness * 0.8f, fm.descent * 0.25f)
                fullPath.addRect(lineLeftX, ulTop, lineLeftX + lineW, ulTop + strokeThickness, Path.Direction.CW)
            }
            if (layer.strikethrough && lineW > 0.5f) {
                val stMid = baselineY + (fm.ascent + fm.descent) * 0.34f
                fullPath.addRect(
                    lineLeftX,
                    stMid - strokeThickness * 0.5f,
                    lineLeftX + lineW,
                    stMid + strokeThickness * 0.5f,
                    Path.Direction.CW
                )
            }
        }

        val bounds = RectF()
        fullPath.computeBounds(bounds, true)
        val geom = TextVectorGeometry(
            vectorPath = fullPath,
            bounds = bounds,
            fallbackRuns = fallbackRuns
        )
        RenderPools.vectorTextCache.put(key, geom)
        return geom
    }

    private fun drawLinesWithLayout(
        targetCanvas: Canvas,
        layer: TextLayer,
        info: TextLayoutInfo,
        geom: TextVectorGeometry?,
        p: Paint,
        sc: RenderScratch,
        dx: Float = 0f,
        dy: Float = 0f
    ) {
        val cp = info.curvePath
        if (cp != null) {
            p.textAlign = Paint.Align.CENTER
            if (dx != 0f || dy != 0f) {
                targetCanvas.save()
                targetCanvas.translate(dx, dy)
                targetCanvas.drawTextOnPath(info.flatText, cp, info.padCenterShiftX, 0f, p)
                targetCanvas.restore()
            } else {
                targetCanvas.drawTextOnPath(info.flatText, cp, info.padCenterShiftX, 0f, p)
            }
            return
        }

        if (geom != null) {
            val hasVector = !geom.vectorPath.isEmpty
            val hasFallback = geom.fallbackRuns.isNotEmpty()
            if (hasVector) {
                sc.vectorTextPath.set(geom.vectorPath)
                if (dx != 0f || dy != 0f) {
                    targetCanvas.save()
                    targetCanvas.translate(dx, dy)
                    targetCanvas.drawPath(sc.vectorTextPath, p)
                    targetCanvas.restore()
                } else {
                    targetCanvas.drawPath(sc.vectorTextPath, p)
                }
            }
            if (hasFallback) {
                val prevAlign = p.textAlign
                val prevUl = p.isUnderlineText
                val prevSt = p.isStrikeThruText
                p.textAlign = Paint.Align.LEFT
                p.isUnderlineText = false
                p.isStrikeThruText = false
                for (run in geom.fallbackRuns) {
                    targetCanvas.drawText(run.text, run.x + dx, run.y + dy, p)
                }
                p.textAlign = prevAlign
                p.isUnderlineText = prevUl
                p.isStrikeThruText = prevSt
            }
            if (hasVector || hasFallback) return
        }

        val alignOffset = when (layer.align) {
            0 -> -info.maxLineW / 2f
            2 -> info.maxLineW / 2f
            else -> 0f
        } + info.padCenterShiftX + dx
        p.textAlign = when (layer.align) {
            0 -> Paint.Align.LEFT
            2 -> Paint.Align.RIGHT
            else -> Paint.Align.CENTER
        }
        for (idx in info.lines.indices) {
            targetCanvas.drawText(info.lines[idx], alignOffset, info.startY + idx * info.lineHeight + dy, p)
        }
    }

    fun buildTextSilhouette(
        context: Context,
        layer: TextLayer,
        sc: RenderScratch,
        highRes: Boolean = false
    ): LayerSilhouette? {
        val basePaint = sc.textPaint
        configureTextPaint(basePaint, context, layer, 255)
        val info = computeTextLayout(layer, basePaint, sc)
        val geom = if (layer.curve == 0) getOrBuildTextVectorGeometry(layer, info, basePaint, sc) else null
        val contentL = if (geom != null && !geom.bounds.isEmpty) min(info.effLeft, geom.bounds.left) else info.effLeft
        val contentT = if (geom != null && !geom.bounds.isEmpty) min(info.effTop, geom.bounds.top) else info.effTop
        val contentR = if (geom != null && !geom.bounds.isEmpty) max(info.effLeft + info.effW, geom.bounds.right) else (info.effLeft + info.effW)
        val contentB = if (geom != null && !geom.bounds.isEmpty) max(info.effTop + info.effH, geom.bounds.bottom) else (info.effTop + info.effH)
        val contentW = (contentR - contentL).coerceAtLeast(1f)
        val contentH = (contentB - contentT).coerceAtLeast(1f)

        val extraPad = max(14f, layer.fontSize * 0.28f)
        val boxLeft = contentL - extraPad
        val boxTop = contentT - extraPad
        val boxW = contentW + extraPad * 2f
        val boxH = contentH + extraPad * 2f
        val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
        val targetZoom = if (exportDim > 0) (RenderPools.exportZoomScale.get() ?: 1f).coerceIn(1f, 8f) else 1f
        val silMaxDim = when {
            exportDim > 0 -> exportDim.toFloat().coerceIn(1600f, 8192f)
            else -> 2048f
        }
        val silScale = min(targetZoom, silMaxDim / max(boxW, boxH).coerceAtLeast(1f))
        val silW = (boxW * silScale).roundToInt().coerceIn(8, silMaxDim.roundToInt())
        val silH = (boxH * silScale).roundToInt().coerceIn(8, silMaxDim.roundToInt())
        val silKey = buildString(96) {
            append("txt_sil|").append(layer.text.hashCode())
            append('|').append(layer.fontName).append('|').append((layer.fontSize * 10f).roundToInt())
            append('|').append(if (layer.bold) 1 else 0).append(if (layer.italic) 1 else 0)
            append(if (layer.underline) 1 else 0).append(if (layer.strikethrough) 1 else 0)
            append('|').append((layer.letterSpacing * 100f).roundToInt())
            append('|').append((layer.lineSpacing * 100f).roundToInt())
            append('|').append(layer.align).append('|').append(layer.width.roundToInt())
            append('|').append(layer.curve)
            append('|').append(silW).append('x').append(silH)
        }
        val bmp = RenderPools.contourMaskCache.get(silKey)?.takeIf { !it.isRecycled } ?: run {
            val argb = Bitmap.createBitmap(silW, silH, Bitmap.Config.ARGB_8888)
            val c = Canvas(argb)
            c.scale(silW.toFloat() / boxW, silH.toFloat() / boxH)
            c.translate(-boxLeft, -boxTop)
            val silPaint = sc.auxTextPaint
            configureTextPaint(silPaint, context, layer, 255)
            silPaint.color = Color.WHITE
            silPaint.shader = null
            drawLinesWithLayout(c, layer, info, geom, silPaint, sc)
            val extracted = argb.extractAlpha()
            if (!argb.isRecycled) argb.recycle()
            RenderPools.contourMaskCache.put(silKey, extracted)
            extracted
        }
        return LayerSilhouette(
            alphaBmp = bmp,
            key = silKey,
            left = boxLeft,
            top = boxTop,
            width = boxW,
            height = boxH,
            halfW = max(contentW * 0.5f, 16f),
            halfH = max(info.inkBottom, 12f),
            defaultSeedColor = layer.effectiveFillColor()
        )
    }

    fun drawTextVectorSlice(
        context: Context,
        canvas: Canvas,
        layer: TextLayer,
        color: Int,
        alphaFactor: Float,
        sc: RenderScratch,
        gradient: GradientFill? = null
    ) {
        val mainAlpha = (255 * alphaFactor).toInt().coerceIn(0, 255)
        val basePaint = sc.textPaint
        configureTextPaint(basePaint, context, layer, mainAlpha)
        val info = computeTextLayout(layer, basePaint, sc)
        val geom = if (layer.curve == 0) getOrBuildTextVectorGeometry(layer, info, basePaint, sc) else null
        val tdPaint = sc.auxTextPaint
        configureTextPaint(tdPaint, context, layer, mainAlpha)
        if (gradient != null) {
            tdPaint.shader = ShapePathBuilder.createShader(gradient, info.effLeft, info.effTop, info.effW, info.effH)
            tdPaint.alpha = mainAlpha
        } else {
            tdPaint.shader = null
            tdPaint.color = RenderPools.multiplyAlpha(color, alphaFactor)
        }
        drawLinesWithLayout(canvas, layer, info, geom, tdPaint, sc)
        tdPaint.shader = null
    }

    fun measureForegroundLocalBounds(
        context: Context,
        layer: TextLayer,
        sc: RenderScratch
    ): FloatArray {
        val basePaint = sc.textPaint
        configureTextPaint(basePaint, context, layer, 255)
        val info = computeTextLayout(layer, basePaint, sc)
        val isCurved = layer.curve != 0
        val geom = if (!isCurved) getOrBuildTextVectorGeometry(layer, info, basePaint, sc) else null
        val gb = geom?.bounds
        var minL = if (gb != null && !gb.isEmpty) min(info.effLeft, gb.left) else info.effLeft
        var minT = if (gb != null && !gb.isEmpty) min(info.effTop, gb.top) else info.effTop
        var maxR = if (gb != null && !gb.isEmpty) max(info.effLeft + info.effW, gb.right) else (info.effLeft + info.effW)
        var maxB = if (gb != null && !gb.isEmpty) max(info.effTop + info.effH, gb.bottom) else (info.effTop + info.effH)
        if (layer.background.enabled && !isCurved) {
            val bg = layer.background
            val bgScale = bg.size.coerceIn(0, 300) / 100f
            minL = min(minL, -info.maxLineW / 2f - bg.padLeft * bgScale + info.padCenterShiftX)
            minT = min(minT, -info.totalTextH / 2f - bg.padTop * bgScale)
            maxR = max(maxR, info.maxLineW / 2f + bg.padRight * bgScale + info.padCenterShiftX)
            maxB = max(maxB, info.totalTextH / 2f + bg.padBottom * bgScale)
        }
        val extraPad = (if (layer.stroke.enabled) layer.stroke.width * 0.85f else 0f) + max(10f, layer.fontSize * 0.16f)
        val left = minL - extraPad
        val top = minT - extraPad
        val w = (maxR - minL + extraPad * 2f).coerceAtLeast(16f)
        val h = (maxB - minT + extraPad * 2f).coerceAtLeast(16f)
        return floatArrayOf(left, top, w, h)
    }

    fun measureInkVerticalSpan(
        context: Context,
        layer: TextLayer,
        sc: RenderScratch
    ): Pair<Float, Float> {
        val basePaint = sc.textPaint
        configureTextPaint(basePaint, context, layer, 255)
        val info = computeTextLayout(layer, basePaint, sc)
        return info.inkTop to info.inkBottom
    }

    fun renderTextLayer(
        context: Context,
        canvas: Canvas,
        layer: TextLayer,
        alphaFactor: Float,
        sc: RenderScratch
    ) {
        val mainAlpha = (255 * alphaFactor).toInt().coerceIn(0, 255)
        val basePaint = sc.textPaint
        configureTextPaint(basePaint, context, layer, mainAlpha)
        val info = computeTextLayout(layer, basePaint, sc)
        val isCurved = layer.curve != 0
        val geom = if (!isCurved) getOrBuildTextVectorGeometry(layer, info, basePaint, sc) else null
        val canUsePureVectorFx = geom != null && !geom.vectorPath.isEmpty && geom.fallbackRuns.isEmpty()

        val geomBounds = geom?.bounds
        val effLeft = if (geomBounds != null && !geomBounds.isEmpty) min(info.effLeft, geomBounds.left) else info.effLeft
        val effTop = if (geomBounds != null && !geomBounds.isEmpty) min(info.effTop, geomBounds.top) else info.effTop
        val effRight = if (geomBounds != null && !geomBounds.isEmpty) max(info.effLeft + info.effW, geomBounds.right) else (info.effLeft + info.effW)
        val effBottom = if (geomBounds != null && !geomBounds.isEmpty) max(info.effTop + info.effH, geomBounds.bottom) else (info.effTop + info.effH)
        val effW = max(effRight - effLeft, info.effW)
        val effH = max(effBottom - effTop, info.effH)
        val maxLineW = info.maxLineW
        val totalTextH = info.totalTextH
        val padCenterShiftX = info.padCenterShiftX

        fun drawLinesOnCanvas(targetCanvas: Canvas, p: Paint, dx: Float = 0f, dy: Float = 0f) {
            drawLinesWithLayout(targetCanvas, layer, info, geom, p, sc, dx, dy)
        }

        // Build/fetch cached text silhouette ONLY when Emboss, Preset 3D Shadow, or non-vector fallback Inner Shadow/Spread needs it
        val needsSpreadFallback = layer.shadow.enabled && layer.shadow.spread > 0 && !canUsePureVectorFx
        val needsInnerFallback = layer.innerShadow.enabled && !canUsePureVectorFx
        val needsPreset3DShadow = layer.threeDShadow.enabled && layer.threeDShadow.preset != ThreeDShadowPreset.FLOOR_LINE
        val needsTextSilhouette = (layer.emboss.enabled || needsInnerFallback || needsSpreadFallback || needsPreset3DShadow) && effW > 1f && effH > 1f
        var boxLeft = effLeft
        var boxTop = effTop
        var boxW = effW
        var boxH = effH
        var silScale = 1f
        var silKey = ""
        var textSilAlpha: Bitmap? = null

        if (needsTextSilhouette) {
            val extraPad = max(14f, layer.fontSize * 0.28f)
            boxLeft = effLeft - extraPad
            boxTop = effTop - extraPad
            boxW = effW + extraPad * 2f
            boxH = effH + extraPad * 2f
            val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
            val targetZoom = RenderPools.effectiveRenderZoom()
            val silMaxDim = when {
                exportDim > 0 -> exportDim.toFloat().coerceIn(1600f, 8192f)
                else -> 2400f
            }
            silScale = min(targetZoom, silMaxDim / max(boxW, boxH).coerceAtLeast(1f))
            val silW = (boxW * silScale).roundToInt().coerceIn(8, silMaxDim.roundToInt())
            val silH = (boxH * silScale).roundToInt().coerceIn(8, silMaxDim.roundToInt())
            silKey = buildString(96) {
                append("txt_sil|").append(layer.text.hashCode())
                append('|').append(layer.fontName).append('|').append((layer.fontSize * 10f).roundToInt())
                append('|').append(if (layer.bold) 1 else 0).append(if (layer.italic) 1 else 0)
                append(if (layer.underline) 1 else 0).append(if (layer.strikethrough) 1 else 0)
                append('|').append((layer.letterSpacing * 100f).roundToInt())
                append('|').append((layer.lineSpacing * 100f).roundToInt())
                append('|').append(layer.align).append('|').append(layer.width.roundToInt())
                append('|').append(layer.curve)
                append('|').append(silW).append('x').append(silH)
            }
            textSilAlpha = RenderPools.contourMaskCache.get(silKey)?.takeIf { !it.isRecycled } ?: run {
                val argb = Bitmap.createBitmap(silW, silH, Bitmap.Config.ARGB_8888)
                val c = Canvas(argb)
                c.scale(silW.toFloat() / boxW, silH.toFloat() / boxH)
                c.translate(-boxLeft, -boxTop)
                val silPaint = sc.auxTextPaint
                configureTextPaint(silPaint, context, layer, 255)
                silPaint.color = Color.WHITE
                silPaint.shader = null
                drawLinesOnCanvas(c, silPaint)
                val extracted = argb.extractAlpha()
                if (!argb.isRecycled) argb.recycle()
                RenderPools.contourMaskCache.put(silKey, extracted)
                extracted
            }
        }

        // 3D Shadow beneath text (Preset-aware: 3D Shape, Attached, Floor Line)
        if (layer.threeDShadow.enabled) {
            val focal = ThreeDProjectionMath.recommendedFocalDistance(layer.width, layer.height, layer.threeD.depth)
            val autoSeedGrad = if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) layer.gradient else null
            canvas.save()
            canvas.translate(padCenterShiftX, 0f)
            ShadowAndEmbossRenderer.renderThreeDShadowWithPreset(
                canvas = canvas,
                halfW = max(effW * 0.5f, 16f),
                halfH = max(info.inkBottom, 12f),
                tdShadow = layer.threeDShadow,
                threeDDepth = if (layer.threeD.enabled) layer.threeD.depth else 10,
                threeDAngle = layer.threeD.angle,
                rotXDeg = layer.rotX,
                rotYDeg = layer.rotY,
                rotZDeg = 0f,
                silAlphaBmp = textSilAlpha,
                silKey = silKey,
                silLeft = boxLeft - padCenterShiftX,
                silTop = boxTop,
                silRight = boxLeft + boxW - padCenterShiftX,
                silBottom = boxTop + boxH,
                focalDistance = focal,
                alphaFactor = alphaFactor,
                sc = sc,
                isPerspective = (layer.threeD.viewMode == ThreeDViewMode.PERSPECTIVE),
                autoSeedColor = layer.effectiveFillColor(),
                autoSeedGradient = autoSeedGrad
            )
            canvas.restore()
        }

        // Optional Background box
        if (layer.background.enabled && !isCurved) {
            val bg = layer.background
            val bgScale = bg.size.coerceIn(0, 300) / 100f
            val bgRect = sc.rectF
            bgRect.set(
                -maxLineW / 2f - bg.padLeft * bgScale + padCenterShiftX,
                -totalTextH / 2f - bg.padTop * bgScale,
                maxLineW / 2f + bg.padRight * bgScale + padCenterShiftX,
                totalTextH / 2f + bg.padBottom * bgScale
            )
            val bgPaint = sc.paint
            bgPaint.reset()
            bgPaint.flags = Paint.ANTI_ALIAS_FLAG
            if (bg.fillType == FillType.GRADIENT) {
                bgPaint.shader = ShapePathBuilder.createShader(bg.gradient, bgRect.left, bgRect.top, bgRect.width(), bgRect.height())
            } else {
                bgPaint.color = bg.color
            }
            bgPaint.alpha = mainAlpha
            canvas.drawRoundRect(bgRect, bg.radius, bg.radius, bgPaint)
            bgPaint.shader = null
        }

        // Reflection (flush 1:1 mirror at offset=0 & stretch=100, with smooth fade gradient & reverse toggle)
        if (layer.reflection.enabled) {
            val anchorBottomY = info.inkBottom
            val contentH = max(8f, anchorBottomY - info.inkTop)
            val reflGeom = ThreeDProjectionMath.computeReflectionGeometry(
                anchorBottomY = anchorBottomY,
                contentHeight = contentH,
                offset = layer.reflection.offset,
                stretchPct = layer.reflection.stretch
            )
            val profile = ThreeDProjectionMath.computeReflectionGradientProfile(
                opacityPct = layer.reflection.opacity,
                gradientPct = layer.reflection.gradient,
                reverse = layer.reflection.gradientReverse
            )
            val strokePad = if (layer.stroke.enabled) layer.stroke.width + 8f else 8f
            val reflBoxL = effLeft - strokePad
            val reflBoxR = effLeft + effW + strokePad
            val reflBoxT = min(reflGeom.topY, reflGeom.bottomY) - strokePad
            val reflBoxB = max(reflGeom.topY, reflGeom.bottomY) + strokePad

            val reflLayer = canvas.saveLayer(reflBoxL, reflBoxT, reflBoxR, reflBoxB, null)
            canvas.save()
            canvas.translate(0f, reflGeom.topY)
            canvas.scale(1f, reflGeom.scaleY)
            canvas.translate(0f, -anchorBottomY)
            if (layer.stroke.enabled && layer.stroke.width > 0f) {
                val rsp = sc.auxTextPaint
                configureTextPaint(rsp, context, layer, mainAlpha)
                rsp.style = Paint.Style.STROKE
                rsp.strokeJoin = Paint.Join.ROUND
                rsp.strokeCap = Paint.Cap.ROUND
                rsp.strokeWidth = layer.stroke.width
                if (layer.stroke.fillType == FillType.GRADIENT) {
                    rsp.shader = ShapePathBuilder.createShader(
                        layer.stroke.gradient,
                        info.effLeft,
                        info.effTop,
                        info.effW,
                        info.effH
                    )
                    rsp.alpha = ((layer.stroke.opacity.coerceIn(0, 100) / 100f) * mainAlpha).roundToInt().coerceIn(0, 255)
                } else {
                    rsp.shader = null
                    rsp.color = RenderPools.strokePaintColor(layer.stroke, alphaFactor)
                }
                drawLinesOnCanvas(canvas, rsp)
                rsp.shader = null
            }
            val rp = sc.auxTextPaint
            configureTextPaint(rp, context, layer, mainAlpha)
            applyTextFill(context, rp, layer, info.effLeft, info.effTop, info.effW, info.effH, mainAlpha, sc)
            drawLinesOnCanvas(canvas, rp)
            rp.shader = null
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

        // Outer Shadow / Glow (pure vector Path with Solid, Gradient, and Spread)
        if (layer.shadow.enabled) {
            if (layer.shadow.spread > 0 && !canUsePureVectorFx && textSilAlpha != null) {
                val blurScaled = (layer.shadow.blur * silScale).coerceAtLeast(0f)
                val pad = if (blurScaled > 0.5f) ceil(blurScaled * 2.2f).toInt().coerceIn(4, 160) else 4
                val shKey = "$silKey|sh|$pad|${(blurScaled * 4f).roundToInt()}"
                val (shadowAlphaBmp, actualPad) = ShadowAndEmbossRenderer.getOrBuildContourShadow(
                    shKey, textSilAlpha, pad, blurScaled, layer.shadow.spread
                )
                val padWorld = actualPad / silScale
                ShadowAndEmbossRenderer.drawMaskedDropShadowBitmap(
                    canvas = canvas,
                    shadowAlphaBmp = shadowAlphaBmp,
                    shadow = layer.shadow,
                    alphaFactor = alphaFactor,
                    drawLeft = boxLeft - padWorld + layer.shadow.offsetX,
                    drawTop = boxTop - padWorld + layer.shadow.offsetY,
                    drawRight = boxLeft + boxW + padWorld + layer.shadow.offsetX,
                    drawBottom = boxTop + boxH + padWorld + layer.shadow.offsetY,
                    sc = sc
                )
            } else {
                val sp = sc.auxTextPaint
                val shAlpha = ((layer.shadow.opacity.coerceIn(0, 100) / 100f) * mainAlpha).roundToInt().coerceIn(0, 255)
                configureTextPaint(sp, context, layer, shAlpha)
                val spreadPx = if (layer.shadow.spread > 0 && canUsePureVectorFx) {
                    (layer.shadow.blur * 0.55f + 4.5f) * (layer.shadow.spread.coerceIn(0, 50) / 50f)
                } else 0f
                if (spreadPx > 0.5f) {
                    sp.style = Paint.Style.FILL_AND_STROKE
                    sp.strokeWidth = spreadPx * 2f
                    sp.strokeJoin = Paint.Join.ROUND
                    sp.strokeCap = Paint.Cap.ROUND
                } else {
                    sp.style = Paint.Style.FILL
                }
                if (layer.shadow.isGradient) {
                    sp.shader = ShapePathBuilder.createShader(
                        layer.shadow.gradient,
                        info.effLeft + layer.shadow.offsetX,
                        info.effTop + layer.shadow.offsetY,
                        info.effW,
                        info.effH
                    )
                } else {
                    sp.shader = null
                    sp.color = RenderPools.shadowPaintColor(layer.shadow, alphaFactor)
                }
                sp.maskFilter = if (layer.shadow.blur > 0.5f) {
                    BlurMaskFilter(layer.shadow.blur.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
                } else null
                drawLinesOnCanvas(canvas, sp, layer.shadow.offsetX, layer.shadow.offsetY)
                sp.maskFilter = null
                sp.shader = null
            }
        }

        // 3D Extrusion with Perspective/Oblique projection, Auto/Color/Gradient depth, Simulate Lighting & adaptive drag stride
        if (layer.threeD.enabled && layer.threeD.depth > 0) {
            val autoUseGrad = layer.threeD.colorAuto && layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT
            val manualUseGrad = !layer.threeD.colorAuto && layer.threeD.fillType == FillType.GRADIENT
            val useGradDepth = autoUseGrad || manualUseGrad
            val baseExtrudeGrad = if (useGradDepth) {
                if (autoUseGrad) RenderPools.darkenGradient(layer.gradient, layer.threeD.darken) else layer.threeD.gradient
            } else null
            val baseExtrudeColor = if (layer.threeD.colorAuto) {
                RenderPools.darkenColor(layer.effectiveFillColor(), layer.threeD.darken / 100f)
            } else {
                layer.threeD.color
            }
            val tdPaint = sc.auxTextPaint
            configureTextPaint(tdPaint, context, layer, mainAlpha)
            tdPaint.shader = null
            val depth = layer.threeD.depth.coerceAtLeast(1)
            val stride = 1
            val isPersp = layer.threeD.viewMode == ThreeDViewMode.PERSPECTIVE
            val focal = ThreeDProjectionMath.recommendedFocalDistance(layer.width, layer.height, depth)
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
                if (baseExtrudeGrad != null) {
                    val litGrad = if (layer.threeD.simulateLighting) {
                        RenderPools.modulateGradientBrightness(baseExtrudeGrad, slice.brightnessFactor)
                    } else {
                        baseExtrudeGrad
                    }
                    tdPaint.shader = ShapePathBuilder.createShader(litGrad, info.effLeft, info.effTop, info.effW, info.effH)
                    tdPaint.alpha = mainAlpha
                } else {
                    tdPaint.shader = null
                    val litCol = if (layer.threeD.simulateLighting) {
                        RenderPools.modulateRgbBrightness(baseExtrudeColor, slice.brightnessFactor)
                    } else {
                        baseExtrudeColor
                    }
                    tdPaint.color = RenderPools.multiplyAlpha(litCol, alphaFactor)
                }
                canvas.save()
                canvas.translate(slice.offsetX, slice.offsetY)
                if (slice.scale != 1f) {
                    canvas.scale(slice.scale, slice.scale)
                }
                drawLinesOnCanvas(canvas, tdPaint)
                canvas.restore()
            }
            tdPaint.shader = null
        }

        // Stroke (Solid Color or Gradient)
        if (layer.stroke.enabled && layer.stroke.width > 0f) {
            val strokePaint = sc.auxTextPaint
            configureTextPaint(strokePaint, context, layer, mainAlpha)
            strokePaint.style = Paint.Style.STROKE
            strokePaint.strokeJoin = Paint.Join.ROUND
            strokePaint.strokeCap = Paint.Cap.ROUND
            strokePaint.strokeWidth = layer.stroke.width
            if (layer.stroke.fillType == FillType.GRADIENT) {
                strokePaint.shader = ShapePathBuilder.createShader(
                    layer.stroke.gradient,
                    info.effLeft,
                    info.effTop,
                    info.effW,
                    info.effH
                )
                strokePaint.alpha = ((layer.stroke.opacity.coerceIn(0, 100) / 100f) * mainAlpha).roundToInt().coerceIn(0, 255)
            } else {
                strokePaint.shader = null
                strokePaint.color = RenderPools.strokePaintColor(layer.stroke, alphaFactor)
            }
            drawLinesOnCanvas(canvas, strokePaint)
            strokePaint.shader = null
        }

        // Main Fill + Sculpted Interior Bevel Emboss + Simulate Lighting Sweep
        val useTextLighting = (layer.emboss.enabled && layer.emboss.simulateLighting) ||
            (layer.threeD.enabled && layer.threeD.simulateLighting)
        val needFgSaveLayer = (layer.emboss.enabled && textSilAlpha != null) || useTextLighting
        val saveL = min(boxLeft, effLeft) - 8f
        val saveT = min(boxTop, effTop) - 8f
        val saveR = max(boxLeft + boxW, effLeft + effW) + 8f
        val saveB = max(boxTop + boxH, effTop + effH) + 8f
        val fgSave = if (needFgSaveLayer) {
            canvas.saveLayer(saveL, saveT, saveR, saveB, null)
        } else {
            canvas.save()
        }

        applyTextFill(context, basePaint, layer, info.effLeft, info.effTop, info.effW, info.effH, mainAlpha, sc)
        drawLinesOnCanvas(canvas, basePaint)
        basePaint.shader = null

        if (layer.emboss.enabled && textSilAlpha != null) {
            val reliefBmp = BlurEngine.applyAlphaBevelReliefCached(textSilAlpha, layer.emboss, "txt_${layer.text.hashCode()}")
            val bp = sc.bitmapPaint
            bp.reset()
            bp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
            bp.alpha = (255f * alphaFactor).roundToInt().coerceIn(0, 255)
            bp.xfermode = sc.srcAtopXfermode
            sc.rectF.set(boxLeft, boxTop, boxLeft + boxW, boxTop + boxH)
            canvas.drawBitmap(reliefBmp, null, sc.rectF, bp)
            bp.xfermode = null
        }

        if (useTextLighting && effW > 4f && effH > 4f) {
            val only3dLighting = !(layer.emboss.enabled && layer.emboss.simulateLighting)
            val lAngle = if (only3dLighting) layer.threeD.lightAngle else layer.emboss.lightAngle
            val lStrength = if (only3dLighting) layer.threeD.lightIntensity / 100f else layer.emboss.intensity / 100f
            val lRad = lAngle * PI.toFloat() / 180f
            val span = max(effW, effH) * 0.6f
            val lx = cos(lRad) * span
            val ly = sin(lRad) * span
            val cx = effLeft + effW * 0.5f
            val cy = effTop + effH * 0.5f
            val boost = if (only3dLighting) 1.0f else 0.55f
            val hiA = (110f * lStrength * boost * alphaFactor).roundToInt().coerceIn(0, 130)
            val shA = (85f * lStrength * boost * alphaFactor).roundToInt().coerceIn(0, 105)
            val lp = sc.paint
            lp.reset()
            lp.flags = Paint.ANTI_ALIAS_FLAG
            lp.style = Paint.Style.FILL
            lp.shader = LinearGradient(
                cx + lx, cy + ly, cx - lx, cy - ly,
                intArrayOf(Color.argb(hiA, 255, 255, 255), Color.TRANSPARENT, Color.argb(shA, 0, 0, 0)),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            lp.xfermode = sc.srcAtopXfermode
            canvas.drawRect(saveL, saveT, saveR, saveB, lp)
            lp.xfermode = null
            lp.shader = null
        }

        canvas.restoreToCount(fgSave)

        if (layer.innerShadow.enabled) {
            if (canUsePureVectorFx) {
                sc.vectorTextPath.set(geom!!.vectorPath)
                ShadowAndEmbossRenderer.drawPathInnerShadow(canvas, sc.vectorTextPath, layer.innerShadow, alphaFactor, sc)
            } else if (textSilAlpha != null) {
                val blurScaled = (layer.innerShadow.blur * silScale).coerceAtLeast(0f)
                val dxScaled = layer.innerShadow.offsetX * silScale
                val dyScaled = layer.innerShadow.offsetY * silScale
                val ishKey = "$silKey|ish|${(dxScaled * 4f).roundToInt()}|${(dyScaled * 4f).roundToInt()}|${(blurScaled * 4f).roundToInt()}"
                val ishAlpha = ShadowAndEmbossRenderer.getOrBuildContourInnerShadow(
                    ishKey, textSilAlpha, dxScaled, dyScaled, blurScaled, layer.innerShadow.spread
                )
                ShadowAndEmbossRenderer.drawMaskedInnerShadowBitmap(
                    canvas = canvas,
                    ishAlphaBmp = ishAlpha,
                    shadow = layer.innerShadow,
                    alphaFactor = alphaFactor,
                    drawLeft = boxLeft,
                    drawTop = boxTop,
                    drawRight = boxLeft + boxW,
                    drawBottom = boxTop + boxH,
                    sc = sc
                )
            }
        }
    }

    /**
     * Extracts pure vector glyph outlines for [layer] in project workspace coordinates
     * (handles multiline layout, text alignment, underline/strikethrough, and curved arc text
     * via PathMeasure glyph placement without bitmap rasterization).
     */
    fun extractWorldVectorPath(context: Context, layer: TextLayer): Path {
        val sc = RenderPools.scratch()
        val basePaint = TextPaint().apply {
            configureTextPaint(this, context, layer, 255)
        }
        val info = computeTextLayout(layer, basePaint, sc)
        val localPath = Path().apply { fillType = Path.FillType.WINDING }
        val curvePath = info.curvePath
        if (curvePath != null) {
            val flat = info.flatText.ifEmpty { " " }
            val pm = android.graphics.PathMeasure(curvePath, false)
            val arcLen = pm.length
            val textW = basePaint.measureText(flat).coerceAtLeast(1f)
            var dist = (arcLen - textW) * 0.5f + info.padCenterShiftX
            val pos = FloatArray(2)
            val tan = FloatArray(2)
            val glyphPath = Path()
            val glyphMat = android.graphics.Matrix()
            var idx = 0
            while (idx < flat.length) {
                val cpCount = Character.charCount(flat.codePointAt(idx))
                val ch = flat.substring(idx, idx + cpCount)
                val chW = basePaint.measureText(ch)
                val midDist = (dist + chW * 0.5f).coerceIn(0f, arcLen)
                if (pm.getPosTan(midDist, pos, tan)) {
                    glyphPath.reset()
                    basePaint.getTextPath(ch, 0, ch.length, -chW * 0.5f, 0f, glyphPath)
                    if (!glyphPath.isEmpty) {
                        val angleDeg = (kotlin.math.atan2(tan[1].toDouble(), tan[0].toDouble()) * 180.0 / PI).toFloat()
                        glyphMat.reset()
                        glyphMat.postRotate(angleDeg)
                        glyphMat.postTranslate(pos[0], pos[1])
                        glyphPath.transform(glyphMat)
                        localPath.addPath(glyphPath)
                    }
                }
                dist += chW
                idx += cpCount
            }
        } else {
            val geom = getOrBuildTextVectorGeometry(layer, info, basePaint, sc)
            if (!geom.vectorPath.isEmpty) {
                localPath.set(geom.vectorPath)
            }
        }
        val worldMat = android.graphics.Matrix()
        if (layer.rotation != 0f) worldMat.postRotate(layer.rotation)
        worldMat.postTranslate(layer.x, layer.y)
        localPath.transform(worldMat)
        return localPath
    }

    fun hasFallbackRuns(context: Context, layer: TextLayer, sc: RenderScratch): Boolean {
        if (layer.curve != 0) return false
        val basePaint = sc.textPaint
        configureTextPaint(basePaint, context, layer, 255)
        val info = computeTextLayout(layer, basePaint, sc)
        val geom = getOrBuildTextVectorGeometry(layer, info, basePaint, sc)
        return geom.fallbackRuns.isNotEmpty()
    }
}
