package com.tzeronehub.imagetools.tzphotoedit.engine

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.tzeronehub.imagetools.tzphotoedit.engine.render.BackgroundRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.render.Cached3DRender
import com.tzeronehub.imagetools.tzphotoedit.engine.render.CachedFrontSurface
import com.tzeronehub.imagetools.tzphotoedit.engine.render.CachedLayerBitmap
import com.tzeronehub.imagetools.tzphotoedit.engine.render.ImageLayerRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.render.LayerSilhouette
import com.tzeronehub.imagetools.tzphotoedit.engine.render.Native3DGlRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.render.RenderPools
import com.tzeronehub.imagetools.tzphotoedit.engine.render.RenderScratch
import com.tzeronehub.imagetools.tzphotoedit.engine.render.ShadowAndEmbossRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.render.ShapeAndVectorRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.render.TextLayerRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.render.VectorPath3DContourExtractor
import com.tzeronehub.imagetools.tzphotoedit.model.ArrowLayer
import com.tzeronehub.imagetools.tzphotoedit.model.BackgroundState
import com.tzeronehub.imagetools.tzphotoedit.model.BackgroundType
import com.tzeronehub.imagetools.tzphotoedit.model.BezierAnchor
import com.tzeronehub.imagetools.tzphotoedit.model.BezierLayer
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.DrawPoint
import com.tzeronehub.imagetools.tzphotoedit.model.DrawingLayer
import com.tzeronehub.imagetools.tzphotoedit.model.DrawingStroke
import com.tzeronehub.imagetools.tzphotoedit.model.FillType
import com.tzeronehub.imagetools.tzphotoedit.model.GradientFill
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.MediaImportHelper
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.model.ReflectionConfig
import com.tzeronehub.imagetools.tzphotoedit.model.ShadowConfig
import com.tzeronehub.imagetools.tzphotoedit.model.ShapeLayer
import com.tzeronehub.imagetools.tzphotoedit.model.StrokeConfig
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer
import com.tzeronehub.imagetools.tzphotoedit.model.ThreeDConfig
import com.tzeronehub.imagetools.tzphotoedit.model.ThreeDShadowConfig
import com.tzeronehub.imagetools.tzphotoedit.model.ThreeDShadowPreset
import com.tzeronehub.imagetools.tzphotoedit.model.ThreeDViewMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Facade & coordinator for canvas rendering, offscreen layer bitmap caching (including 3D-rotated layers),
 * progressive interactive/settled preview baking, and high-res export.
 * Actual layer-specific drawing lives cleanly in modular files under `engine.render`.
 */
object PixelLabRenderer {

    fun clearCache() = RenderPools.clearAll()

    fun trimMemory(level: Int) = RenderPools.trimMemory(level)

    fun loadBitmap(context: Context, uriString: String): Bitmap? = RenderPools.loadBitmap(context, uriString)

    fun loadHighResBitmap(context: Context, uriString: String, maxDim: Int = 4096): Bitmap? =
        RenderPools.loadHighResBitmap(context, uriString, maxDim)

    fun resolveTextLines(layer: TextLayer, paint: Paint, wrapWidth: Float? = null): List<String> =
        TextLayerRenderer.resolveTextLines(layer, paint, wrapWidth)

    fun measureTextBounds(layer: TextLayer, context: Context? = null): Pair<Float, Float> =
        TextLayerRenderer.measureTextBounds(layer, context)

    fun measureWrappedTextBounds(layer: TextLayer, targetBoxW: Float, context: Context? = null): Pair<Float, Float> =
        TextLayerRenderer.measureWrappedTextBounds(layer, targetBoxW, context)

    fun buildBezierPathInto(path: Path, anchors: List<BezierAnchor>, closed: Boolean, w: Float, h: Float) =
        ShapeAndVectorRenderer.buildBezierPathInto(path, anchors, closed, w, h)

    fun drawStroke(canvas: Canvas, stroke: DrawingStroke, alphaFactor: Float = 1f) =
        ShapeAndVectorRenderer.drawStroke(canvas, stroke, alphaFactor)

    fun drawStrokePoints(
        canvas: Canvas,
        points: List<DrawPoint>,
        color: Int,
        width: Float,
        blur: Float,
        dashed: Boolean,
        neon: Boolean,
        fill: Boolean,
        eraser: Boolean,
        alphaFactor: Float = 1f
    ) = ShapeAndVectorRenderer.drawStrokePoints(canvas, points, color, width, blur, dashed, neon, fill, eraser, alphaFactor)

    fun buildColorMatrixFilter(brightness: Int, contrast: Int, saturation: Int, hue: Int): ColorMatrixColorFilter? =
        RenderPools.buildColorMatrixFilter(brightness, contrast, saturation, hue)

    fun hasBgCornerRadius(bg: BackgroundState, w: Float, h: Float): Boolean =
        BackgroundRenderer.hasBgCornerRadius(bg, w, h)

    fun buildArtboardClipPath(
        bg: BackgroundState,
        w: Float,
        h: Float,
        outPath: Path,
        outRect: RectF,
        radii8: FloatArray
    ): Boolean = BackgroundRenderer.buildArtboardClipPath(bg, w, h, outPath, outRect, radii8)

    fun renderBackground(context: Context, canvas: Canvas, project: ProjectState, w: Float, h: Float) =
        BackgroundRenderer.renderBackground(context, canvas, project, w, h)

    fun exportToBitmap(
        context: Context,
        project: ProjectState,
        outWidth: Int,
        outHeight: Int,
        includeBackground: Boolean = true
    ): Bitmap {
        return exportArtboardToBitmap(
            context = context,
            project = project,
            artboard = project.activeArtboard(),
            outWidth = outWidth,
            outHeight = outHeight,
            includeBackground = includeBackground
        )
    }

    private fun createBitmapWithOomFallback(reqW: Int, reqH: Int): Bitmap {
        var tw = reqW.coerceAtLeast(1)
        var th = reqH.coerceAtLeast(1)
        for (attempt in 0..3) {
            try {
                return Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
            } catch (_: OutOfMemoryError) {
                RenderPools.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                System.gc()
                tw = (tw * 0.65f).roundToInt().coerceAtLeast(64)
                th = (th * 0.65f).roundToInt().coerceAtLeast(64)
            }
        }
        return Bitmap.createBitmap(tw.coerceAtMost(512), th.coerceAtMost(512), Bitmap.Config.ARGB_8888)
    }

    fun exportArtboardToBitmap(
        context: Context,
        project: ProjectState,
        artboard: com.tzeronehub.imagetools.tzphotoedit.model.ArtboardState,
        outWidth: Int,
        outHeight: Int,
        includeBackground: Boolean = true
    ): Bitmap {
        if (max(outWidth, outHeight) >= 2048) {
            RenderPools.layerRenderCache.evictAll()
            RenderPools.threeDRenderCache.evictAll()
            RenderPools.threeDFrontCache.evictAll()
            RenderPools.bgBlurCache.evictAll()
        }
        val out = createBitmapWithOomFallback(outWidth.coerceAtLeast(1), outHeight.coerceAtLeast(1))
        val actualW = out.width
        val actualH = out.height
        val canvas = Canvas(out)
        val sx = actualW.toFloat() / artboard.width.toFloat().coerceAtLeast(1f)
        val sy = actualH.toFloat() / artboard.height.toFloat().coerceAtLeast(1f)
        val prevExportDim = RenderPools.exportRenderMaxDim.get()
        val prevExportZoom = RenderPools.exportZoomScale.get()
        val exportZoom = max(sx, sy).coerceAtLeast(1f)
        RenderPools.exportRenderMaxDim.set(max(actualW, actualH).coerceIn(1024, 8192))
        RenderPools.exportZoomScale.set(exportZoom)
        try {
            canvas.save()
            canvas.scale(sx, sy)
            canvas.translate(-artboard.x, -artboard.y)
            val abProject = project.copy(
                width = artboard.width,
                height = artboard.height,
                background = artboard.background
            )
            renderSingleArtboardAndLayers(
                context = context,
                canvas = canvas,
                project = abProject,
                artboard = artboard,
                skipTransparentBg = !includeBackground,
                clipToArtboard = true,
                useLayerCache = false,
                displayZoom = exportZoom
            )
            canvas.restore()
        } finally {
            if (prevExportDim == null) {
                RenderPools.exportRenderMaxDim.remove()
            } else {
                RenderPools.exportRenderMaxDim.set(prevExportDim)
            }
            if (prevExportZoom == null) {
                RenderPools.exportZoomScale.remove()
            } else {
                RenderPools.exportZoomScale.set(prevExportZoom)
            }
        }
        return out
    }

    fun renderLayerPreviewBitmap(context: Context, layer: CanvasLayer, size: Int = 96): Bitmap {
        val s = size.coerceIn(48, 256)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val sc = RenderPools.scratch()

        val tile = (s / 8).coerceAtLeast(6)
        val pLight = sc.paint.apply { reset(); color = Color.parseColor("#7A828E") }
        val pDark = sc.auxPaint.apply { reset(); color = Color.parseColor("#646B75") }
        var y = 0
        while (y < s) {
            var x = 0
            val rowOdd = (y / tile) % 2 == 1
            while (x < s) {
                val colOdd = (x / tile) % 2 == 1
                canvas.drawRect(
                    x.toFloat(), y.toFloat(),
                    (x + tile).toFloat(), (y + tile).toFloat(),
                    if (rowOdd xor colOdd) pDark else pLight
                )
                x += tile
            }
            y += tile
        }

        val lw = layer.width.coerceAtLeast(16f)
        val lh = layer.height.coerceAtLeast(16f)
        val fitScale = min((s * 0.78f) / lw, (s * 0.78f) / lh)

        canvas.save()
        canvas.translate(s / 2f, s / 2f)
        canvas.scale(fitScale, fitScale)
        canvas.translate(-layer.x, -layer.y)
        renderLayer(context, canvas, layer.copyBase(hidden = false), useLayerCache = false)
        canvas.restore()
        return out
    }

    fun renderLayerHighResBitmap(context: Context, layer: CanvasLayer, maxDim: Int = 1600): Bitmap? {
        if (layer is ImageLayer) {
            ImageLayerRenderer.renderImageLayerHighRes(context, layer)?.let { return it }
        }
        val lw = layer.width.coerceAtLeast(32f)
        val lh = layer.height.coerceAtLeast(32f)
        val padFrac = 1.12f
        val targetMax = maxDim.coerceIn(512, 4096).toFloat()
        val fitScale = targetMax / max(lw * padFrac, lh * padFrac)
        val outW = (lw * padFrac * fitScale).toInt().coerceIn(64, 4096)
        val outH = (lh * padFrac * fitScale).toInt().coerceIn(64, 4096)
        val out = runCatching {
            Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        }.getOrElse {
            RenderPools.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
            runCatching { Bitmap.createBitmap((outW / 2).coerceAtLeast(64), (outH / 2).coerceAtLeast(64), Bitmap.Config.ARGB_8888) }.getOrNull()
        } ?: return null
        val actualScale = fitScale * (out.width.toFloat() / outW.toFloat())
        val canvas = Canvas(out)
        canvas.save()
        canvas.translate(out.width / 2f, out.height / 2f)
        canvas.scale(actualScale, actualScale)
        canvas.translate(-layer.x, -layer.y)
        renderLayer(context, canvas, layer.copyBase(hidden = false), useLayerCache = false)
        canvas.restore()
        return out
    }

    fun renderBackgroundHighResBitmap(context: Context, project: ProjectState, maxDim: Int = 2400): Bitmap? {
        val activeAb = project.activeArtboard()
        val bg = activeAb.background
        val pw = activeAb.width.coerceAtLeast(1)
        val ph = activeAb.height.coerceAtLeast(1)
        if (bg.type == BackgroundType.IMAGE && !bg.imageUri.isNullOrBlank()) {
            val srcBmp = RenderPools.loadHighResBitmap(context, bg.imageUri, maxDim = 8192)
            if (srcBmp != null) {
                try {
                    val targetMax = max(max(srcBmp.width, srcBmp.height), max(pw, ph)).coerceIn(256, 8192)
                    val scale = targetMax.toFloat() / max(pw, ph).toFloat()
                    val reqW = (pw * scale).toInt().coerceAtLeast(64)
                    val reqH = (ph * scale).toInt().coerceAtLeast(64)
                    val out = createBitmapWithOomFallback(reqW, reqH)
                    val outW = out.width
                    val outH = out.height
                    val effScale = outW.toFloat() / pw.toFloat()
                    val canvas = Canvas(out)
                    val sc = RenderPools.scratch()
                    val w = outW.toFloat()
                    val h = outH.toFloat()

                    val scaledBg = bg.copy(cornerRadii = bg.cornerRadii.map { it * effScale })
                    val saveCount = if (BackgroundRenderer.buildArtboardClipPath(scaledBg, w, h, sc.path, sc.auxRectF, sc.radii8)) {
                        val c = canvas.save()
                        canvas.clipPath(sc.path)
                        c
                    } else -1

                    val paint = sc.bitmapPaint
                    paint.reset()
                    paint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                    paint.colorFilter = RenderPools.buildColorMatrixFilter(
                        project.effects.brightness,
                        project.effects.contrast,
                        project.effects.saturation,
                        project.effects.hue
                    )
                    canvas.save()
                    canvas.translate(w / 2f, h / 2f)
                    if (bg.imageRotation != 0) canvas.rotate(bg.imageRotation.toFloat())
                    canvas.scale(if (bg.flipH) -1f else 1f, if (bg.flipV) -1f else 1f)
                    val isSwapped = bg.imageRotation % 180 != 0
                    val targetW = if (isSwapped) h else w
                    val targetH = if (isSwapped) w else h
                    val imgScale = max(targetW / srcBmp.width, targetH / srcBmp.height)
                    val drawW = srcBmp.width * imgScale
                    val drawH = srcBmp.height * imgScale
                    sc.rectF.set(-drawW / 2f, -drawH / 2f, drawW / 2f, drawH / 2f)
                    canvas.drawBitmap(srcBmp, null, sc.rectF, paint)
                    paint.colorFilter = null
                    canvas.restore()
                    if (saveCount >= 0) canvas.restoreToCount(saveCount)
                    if (bg.blur.enabled && bg.blur.radius > 0) {
                        val blurred = BlurEngine.applyBlur(out, bg.blur, maxWorkDim = 4096)
                        if (blurred !== out && !out.isRecycled) out.recycle()
                        return blurred
                    }
                    return out
                } finally {
                    if (!srcBmp.isRecycled) srcBmp.recycle()
                }
            }
        }
        val scale = min(1f, maxDim.toFloat() / max(pw, ph).toFloat())
        val bw = (pw * scale).toInt().coerceAtLeast(64)
        val bh = (ph * scale).toInt().coerceAtLeast(64)
        return exportArtboardToBitmap(context, project.copy(layers = emptyList()), activeAb, bw, bh, includeBackground = true)
    }

    fun renderProjectPreviewBitmap(context: Context, project: ProjectState, maxDim: Int = 180): Bitmap {
        val ab = project.activeArtboard()
        val pw = ab.width.coerceAtLeast(1)
        val ph = ab.height.coerceAtLeast(1)
        val scale = min(maxDim.toFloat() / pw, maxDim.toFloat() / ph)
        val reqW = (pw * scale).toInt().coerceIn(32, maxDim)
        val reqH = (ph * scale).toInt().coerceIn(32, maxDim)
        val out = createBitmapWithOomFallback(reqW, reqH)
        val outW = out.width
        val outH = out.height
        val canvas = Canvas(out)
        val sc = RenderPools.scratch()

        if (ab.background.type == BackgroundType.TRANSPARENT ||
            ab.background.circular ||
            BackgroundRenderer.hasBgCornerRadius(ab.background, pw.toFloat(), ph.toFloat())
        ) {
            val tile = 14
            val pLight = sc.paint.apply { reset(); color = Color.WHITE }
            val pDark = sc.auxPaint.apply { reset(); color = Color.parseColor("#D9D9D9") }
            var y = 0
            while (y < outH) {
                var x = 0
                val rowOdd = (y / tile) % 2 == 1
                while (x < outW) {
                    val colOdd = (x / tile) % 2 == 1
                    canvas.drawRect(
                        x.toFloat(), y.toFloat(),
                        (x + tile).toFloat(), (y + tile).toFloat(),
                        if (rowOdd xor colOdd) pDark else pLight
                    )
                    x += tile
                }
                y += tile
            }
        }

        val sx = outW.toFloat() / pw
        val sy = outH.toFloat() / ph
        canvas.save()
        canvas.scale(sx, sy)
        canvas.translate(-ab.x, -ab.y)
        renderSingleArtboardAndLayers(
            context = context,
            canvas = canvas,
            project = project,
            artboard = ab,
            skipTransparentBg = false,
            clipToArtboard = true,
            useLayerCache = false
        )
        canvas.restore()
        return out
    }

    fun renderArtboardBackgroundAndFx(
        context: Context,
        canvas: Canvas,
        project: ProjectState,
        artboard: com.tzeronehub.imagetools.tzphotoedit.model.ArtboardState,
        skipTransparentBg: Boolean = false
    ) {
        val w = artboard.width.toFloat()
        val h = artboard.height.toFloat()
        val sc = RenderPools.scratch()
        val isPureTransparent = artboard.background.type == BackgroundType.TRANSPARENT
        val abProject = if (project.background == artboard.background && project.width == artboard.width && project.height == artboard.height) {
            project
        } else {
            project.copy(width = artboard.width, height = artboard.height, background = artboard.background)
        }
        val bgSave = canvas.save()
        canvas.translate(artboard.x, artboard.y)
        BackgroundRenderer.clipArtboardShape(canvas, artboard.background, w, h, sc)
        if (!skipTransparentBg) {
            BackgroundRenderer.renderBackground(context, canvas, abProject, w, h)
        }
        if (!isPureTransparent && project.effects.stripesEnabled) {
            BackgroundRenderer.renderStripes(context, canvas, w, h, project.effects)
        }
        if (!isPureTransparent && project.effects.noiseEnabled) {
            BackgroundRenderer.renderNoise(context, canvas, w, h, project.effects)
        }
        canvas.restoreToCount(bgSave)
    }

    fun renderArtboardVignette(
        canvas: Canvas,
        project: ProjectState,
        artboard: com.tzeronehub.imagetools.tzphotoedit.model.ArtboardState
    ) {
        val isPureTransparent = artboard.background.type == BackgroundType.TRANSPARENT
        if (isPureTransparent || !project.effects.vignetteEnabled) return
        val w = artboard.width.toFloat()
        val h = artboard.height.toFloat()
        val sc = RenderPools.scratch()
        val vigSave = canvas.save()
        canvas.translate(artboard.x, artboard.y)
        BackgroundRenderer.clipArtboardShape(canvas, artboard.background, w, h, sc)
        BackgroundRenderer.renderVignette(canvas, w, h, project.effects)
        canvas.restoreToCount(vigSave)
    }

    private fun renderSingleArtboardAndLayers(
        context: Context,
        canvas: Canvas,
        project: ProjectState,
        artboard: com.tzeronehub.imagetools.tzphotoedit.model.ArtboardState,
        skipTransparentBg: Boolean = false,
        clipToArtboard: Boolean = true,
        overrideImageBitmaps: Map<String, Bitmap> = emptyMap(),
        overrideImageSizes: Map<String, Pair<Float, Float>> = emptyMap(),
        overrideLayerRotations: Map<String, Float> = emptyMap(),
        useLayerCache: Boolean = true,
        displayZoom: Float = 1f
    ) {
        renderArtboardBackgroundAndFx(context, canvas, project, artboard, skipTransparentBg)
        val sc = RenderPools.scratch()
        val layerSave = if (clipToArtboard) {
            canvas.save().also {
                canvas.translate(artboard.x, artboard.y)
                BackgroundRenderer.clipArtboardShape(canvas, artboard.background, artboard.width.toFloat(), artboard.height.toFloat(), sc)
                canvas.translate(-artboard.x, -artboard.y)
            }
        } else {
            -1
        }
        val gMap = project.groupMap()
        for (layer in project.layers) {
            if (!project.isLayerEffectivelyHidden(layer, gMap)) {
                renderLayer(
                    context = context,
                    canvas = canvas,
                    layer = layer,
                    overrideImageBitmaps = overrideImageBitmaps,
                    overrideImageSizes = overrideImageSizes,
                    overrideLayerRotations = overrideLayerRotations,
                    useLayerCache = useLayerCache,
                    displayZoom = displayZoom
                )
            }
        }
        if (layerSave >= 0) {
            canvas.restoreToCount(layerSave)
        }
        renderArtboardVignette(canvas, project, artboard)
    }

    fun renderProject(
        context: Context,
        canvas: Canvas,
        project: ProjectState,
        skipTransparentBg: Boolean = false,
        clipToArtboard: Boolean = true,
        overrideImageBitmaps: Map<String, Bitmap> = emptyMap(),
        overrideImageSizes: Map<String, Pair<Float, Float>> = emptyMap(),
        overrideLayerRotations: Map<String, Float> = emptyMap(),
        useLayerCache: Boolean = true,
        displayZoom: Float = 1f
    ) {
        val artboards = project.effectiveArtboards()
        if (artboards.size == 1) {
            val ab = artboards.first()
            renderSingleArtboardAndLayers(
                context = context,
                canvas = canvas,
                project = project,
                artboard = ab,
                skipTransparentBg = skipTransparentBg,
                clipToArtboard = clipToArtboard,
                overrideImageBitmaps = overrideImageBitmaps,
                overrideImageSizes = overrideImageSizes,
                overrideLayerRotations = overrideLayerRotations,
                useLayerCache = useLayerCache,
                displayZoom = displayZoom
            )
            return
        }
        for (ab in artboards) {
            renderArtboardBackgroundAndFx(context, canvas, project, ab, skipTransparentBg)
        }
        val gMap = project.groupMap()
        for (layer in project.layers) {
            if (!project.isLayerEffectivelyHidden(layer, gMap)) {
                renderLayer(
                    context = context,
                    canvas = canvas,
                    layer = layer,
                    overrideImageBitmaps = overrideImageBitmaps,
                    overrideImageSizes = overrideImageSizes,
                    overrideLayerRotations = overrideLayerRotations,
                    useLayerCache = useLayerCache,
                    displayZoom = displayZoom
                )
            }
        }
        for (ab in artboards) {
            renderArtboardVignette(canvas, project, ab)
        }
    }

    /**
     * Allow offscreen bitmap caching EVEN when rotX/rotY != 0!
     * `renderLayer` applies 3D Camera rotX/rotY transform on `canvas` BEFORE blitting the cached bitmap,
     * turning 3D rotation dragging on Text, Shapes, and Image layers into a <1ms GPU blit.
     */
    private fun isPerspectiveEnabled(layer: CanvasLayer): Boolean = when (layer) {
        is TextLayer -> layer.perspectiveEnabled && layer.perspectivePoints.size == 4
        is ShapeLayer -> layer.perspectiveEnabled && layer.perspectivePoints.size == 4
        is ImageLayer -> layer.perspectiveEnabled && layer.perspectivePoints.size == 4
        else -> false
    }

    private fun isLayerMaskActive(layer: CanvasLayer): Boolean = when (layer) {
        is TextLayer -> layer.maskEnabled && layer.maskPoints.size >= 3
        is ShapeLayer -> layer.maskEnabled && layer.maskPoints.size >= 3
        is ImageLayer -> layer.maskEnabled && layer.maskPoints.size >= 3
        else -> false
    }

    private fun normalizeLayerForCache(layer: CanvasLayer): CanvasLayer = layer.copyBase(
        id = "",
        name = "",
        x = 0f,
        y = 0f,
        rotation = 0f,
        rotX = 0f,
        rotY = 0f,
        opacity = 100,
        locked = false,
        hidden = false,
        groupId = null
    )

    private fun shouldUseLayerCache(layer: CanvasLayer, hasOverride: Boolean): Boolean {
        if (hasOverride || isPerspectiveEnabled(layer)) return false
        return when (layer) {
            is TextLayer -> {
                layer.rotX != 0f || layer.rotY != 0f ||
                    layer.shadow.enabled ||
                    layer.innerShadow.enabled ||
                    layer.threeDShadow.enabled ||
                    layer.reflection.enabled ||
                    layer.emboss.enabled ||
                    layer.threeD.enabled ||
                    layer.maskEnabled ||
                    layer.curve != 0 ||
                    layer.background.enabled ||
                    (layer.stroke.enabled && layer.stroke.width > 0f)
            }
            is ShapeLayer -> {
                layer.rotX != 0f || layer.rotY != 0f ||
                    layer.shadow.enabled ||
                    layer.innerShadow.enabled ||
                    layer.threeDShadow.enabled ||
                    layer.emboss.enabled ||
                    layer.threeD.enabled ||
                    layer.maskEnabled ||
                    (layer.stroke.enabled && layer.stroke.width > 0f)
            }
            is BezierLayer -> {
                layer.rotX != 0f || layer.rotY != 0f ||
                    layer.shadow.enabled ||
                    (layer.stroke.enabled && layer.stroke.width > 0f)
            }
            is ArrowLayer -> {
                layer.rotX != 0f || layer.rotY != 0f ||
                    layer.shadow.enabled ||
                    (layer.stroke.enabled && layer.stroke.width > 0f)
            }
            is DrawingLayer -> layer.strokes.isNotEmpty()
            is ImageLayer -> {
                layer.rotX != 0f || layer.rotY != 0f ||
                    layer.shadow.enabled ||
                    layer.innerShadow.enabled ||
                    layer.threeDShadow.enabled ||
                    layer.reflection.enabled ||
                    layer.blur.enabled ||
                    layer.emboss.enabled ||
                    layer.threeD.enabled ||
                    (layer.stroke.enabled && layer.stroke.width > 0f) ||
                    layer.colorOverlayEnabled ||
                    layer.removeColorEnabled ||
                    layer.eraserStrokes.isNotEmpty() ||
                    layer.maskEnabled ||
                    layer.circularCrop ||
                    layer.cornerRadii.any { it > 0.5f } ||
                    layer.brightness != 0 ||
                    layer.contrast != 0 ||
                    layer.saturation != 0 ||
                    layer.hue != 0
            }
        }
    }

    private fun computeCachedLayerBounds(layer: CanvasLayer): FloatArray {
        val hw = layer.width.coerceAtLeast(16f) * 0.5f
        val hh = layer.height.coerceAtLeast(16f) * 0.5f
        var padL = 12f
        var padT = 12f
        var padR = 12f
        var padB = 12f

        fun addShadow(sh: ShadowConfig) {
            if (!sh.enabled) return
            val spreadPx = if (sh.spread > 0) (sh.blur * 0.55f + 4.5f) * (sh.spread.coerceIn(0, 50) / 50f) else 0f
            val blurPad = (if (sh.blur > 0.5f) ceil(sh.blur * 2.4f) + 4f else 4f) + spreadPx
            padL = max(padL, blurPad - sh.offsetX + 4f)
            padR = max(padR, blurPad + sh.offsetX + 4f)
            padT = max(padT, blurPad - sh.offsetY + 4f)
            padB = max(padB, blurPad + sh.offsetY + 4f)
        }

        fun addStroke(st: StrokeConfig) {
            if (!st.enabled || st.width <= 0f) return
            val sp = st.width * 1.35f + ceil(st.blurRadius * 2.2f) + 6f
            padL = max(padL, sp)
            padR = max(padR, sp)
            padT = max(padT, sp)
            padB = max(padB, sp)
        }

        fun addThreeDShadow(tdSh: ThreeDShadowConfig, tdConfig: ThreeDConfig? = null) {
            if (!tdSh.enabled) return
            val stretchFactor = tdSh.stretch.coerceIn(25, 250) / 100f
            val expScale = 0.65f + (tdSh.expand.coerceIn(0, 100) / 100f) * 0.9f
            val offXAbs = abs(tdSh.offsetX)
            if (tdSh.preset == ThreeDShadowPreset.FLOOR_LINE) {
                val floorHalfW = max(hw, hh)
                val floorSpec = FloorShadowMath.computeSpec(
                    halfW = floorHalfW,
                    expandPct = tdSh.expand,
                    stretchPct = tdSh.stretch,
                    hardnessPct = tdSh.hardness,
                    blurRadius = tdSh.blur
                )
                val margin = 12f
                padL = max(padL, max(0f, floorSpec.outerRx - hw) + margin + max(0f, -tdSh.offsetX))
                padR = max(padR, max(0f, floorSpec.outerRx - hw) + margin + max(0f, tdSh.offsetX))
                padT = max(padT, floorSpec.outerRy + margin + max(0f, -tdSh.offsetY))
                padB = max(padB, max(0f, tdSh.offsetY) + floorSpec.outerRy + margin)
                return
            }
            val rx = max(16f, hw * expScale)
            val ry = max(8f, (rx * 0.28f + tdSh.blur * 0.35f) * stretchFactor)
            val blurPad = if (tdSh.blur > 0.5f) ceil(tdSh.blur * 2.2f) + 10f else 10f
            padL = max(padL, max(0f, rx - hw) + blurPad + max(0f, -tdSh.offsetX))
            padR = max(padR, max(0f, rx - hw) + blurPad + max(0f, tdSh.offsetX))
            padT = max(padT, ry + blurPad + max(0f, -tdSh.offsetY))
            padB = max(padB, max(0f, tdSh.offsetY) + ry + blurPad)
            if (tdSh.preset == ThreeDShadowPreset.ATTACHED) {
                val attachExtraB = hh * (stretchFactor - 1f).coerceAtLeast(0f) * 0.5f
                padB = max(padB, max(0f, tdSh.offsetY) + ry + blurPad + attachExtraB)
            }
            if (tdSh.preset == ThreeDShadowPreset.EXTRUDED_PROJECTION) {
                val depth = max(tdConfig?.depth ?: 10, 8)
                val reach = max(14f, depth * 1.85f) * (0.55f + (tdSh.expand.coerceIn(0, 100) / 100f) * 1.15f) * stretchFactor
                val extra = reach + blurPad + 14f
                padL = max(padL, extra + offXAbs)
                padR = max(padR, extra + offXAbs)
                padT = max(padT, extra + max(0f, -tdSh.offsetY))
                padB = max(padB, extra + max(0f, tdSh.offsetY))
            }
        }

        when (layer) {
            is TextLayer -> {
                val extraText = max(24f, layer.fontSize * 0.45f)
                padL += extraText; padR += extraText; padT += extraText; padB += extraText
                if (layer.curve != 0) {
                    val curvePad = layer.width * 0.6f + layer.height
                    padL += curvePad; padR += curvePad; padT += curvePad; padB += curvePad
                }
                if (layer.background.enabled) {
                    val bgScale = layer.background.size.coerceIn(0, 300) / 100f
                    padL = max(padL, layer.background.padLeft * bgScale + 16f)
                    padR = max(padR, layer.background.padRight * bgScale + 16f)
                    padT = max(padT, layer.background.padTop * bgScale + 16f)
                    padB = max(padB, layer.background.padBottom * bgScale + 16f)
                }
                if (layer.threeD.enabled && layer.threeD.depth > 0) {
                    val td = layer.threeD.depth * 1.1f + 8f
                    padL += td; padR += td; padT += td; padB += td
                }
                if (layer.reflection.enabled) {
                    val stretchFactor = layer.reflection.stretch.coerceIn(10, 200) / 100f
                    padB = max(padB, layer.height * stretchFactor + max(0f, layer.reflection.offset) + 32f)
                }
                addStroke(layer.stroke)
                addShadow(layer.shadow)
                addThreeDShadow(layer.threeDShadow, layer.threeD)
            }
            is ShapeLayer -> {
                if (layer.threeD.enabled && layer.threeD.depth > 0) {
                    val td = layer.threeD.depth * 1.1f + 8f
                    padL += td; padR += td; padT += td; padB += td
                }
                addStroke(layer.stroke)
                addShadow(layer.shadow)
                addThreeDShadow(layer.threeDShadow, layer.threeD)
            }
            is BezierLayer -> {
                addStroke(layer.stroke)
                addShadow(layer.shadow)
            }
            is ArrowLayer -> {
                val ap = max(24f, layer.headSize * 0.6f)
                padL += ap; padR += ap; padT += ap; padB += ap
                addStroke(layer.stroke)
                addShadow(layer.shadow)
            }
            is ImageLayer -> {
                if (layer.threeD.enabled && layer.threeD.depth > 0) {
                    val td = layer.threeD.depth * 1.1f + 8f
                    padL += td; padR += td; padT += td; padB += td
                }
                if (layer.reflection.enabled) {
                    val stretchFactor = layer.reflection.stretch.coerceIn(10, 200) / 100f
                    padB = max(padB, layer.height * stretchFactor + max(0f, layer.reflection.offset) + 32f)
                }
                if (layer.blur.enabled && layer.blur.radius > 0) {
                    val bp = layer.blur.radius * 1.6f + 8f
                    padL = max(padL, bp); padR = max(padR, bp); padT = max(padT, bp); padB = max(padB, bp)
                }
                addStroke(layer.stroke)
                addShadow(layer.shadow)
                addThreeDShadow(layer.threeDShadow, layer.threeD)
            }
            is DrawingLayer -> Unit
        }
        return floatArrayOf(-hw - padL, -hh - padT, layer.width + padL + padR, layer.height + padT + padB)
    }

    private fun bakeLayerBitmap(
        context: Context,
        norm: CanvasLayer,
        targetMaxDim: Int,
        isInteractivePreview: Boolean
    ): CachedLayerBitmap? {
        val b = computeCachedLayerBounds(norm)
        val worldLeft = b[0]
        val worldTop = b[1]
        val worldW = b[2].coerceAtLeast(8f)
        val worldH = b[3].coerceAtLeast(8f)
        val maxSide = max(worldW, worldH)
        val scale = (targetMaxDim.toFloat() / maxSide).coerceIn(0.25f, 8.0f)
        val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
        val capDim = if (exportDim > 0) 8192 else 4096
        val bmpW = (worldW * scale).roundToInt().coerceIn(8, capDim)
        val bmpH = (worldH * scale).roundToInt().coerceIn(8, capDim)
        val offBmp = runCatching {
            Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888).also {
                it.setHasMipMap(true)
            }
        }.getOrNull() ?: return null

        var fallbackUsed = false
        val prevFallback = RenderPools.usedAsyncFallback.get()
        val prevDisplayZoom = RenderPools.displayZoomScale.get()
        RenderPools.usedAsyncFallback.set(false)
        RenderPools.displayZoomScale.set(max(1f, bmpW.toFloat() / worldW).coerceIn(1f, 4f))
        try {
            val sc = RenderPools.scratch()
            val offCanvas = Canvas(offBmp)
            offCanvas.save()
            offCanvas.scale(bmpW.toFloat() / worldW, bmpH.toFloat() / worldH)
            offCanvas.translate(-worldLeft, -worldTop)
            applyLayerMaskIfNeeded(offCanvas, norm, sc)
            when (norm) {
                is TextLayer -> TextLayerRenderer.renderTextLayer(context, offCanvas, norm, 1f, sc)
                is ShapeLayer -> ShapeAndVectorRenderer.renderShapeLayer(context, offCanvas, norm, 1f, sc)
                is BezierLayer -> ShapeAndVectorRenderer.renderBezierLayer(offCanvas, norm, 1f, sc)
                is ArrowLayer -> ShapeAndVectorRenderer.renderArrowLayer(offCanvas, norm, 1f, sc)
                is DrawingLayer -> ShapeAndVectorRenderer.renderDrawingLayer(offCanvas, norm, 1f, sc)
                is ImageLayer -> ImageLayerRenderer.renderImageLayer(context, offCanvas, norm, 1f, sc, highResDecode = true)
            }
            offCanvas.restore()
            fallbackUsed = RenderPools.usedAsyncFallback.get() == true
        } finally {
            if (prevFallback == null) {
                RenderPools.usedAsyncFallback.remove()
            } else {
                RenderPools.usedAsyncFallback.set(prevFallback)
            }
            if (prevDisplayZoom == null) {
                RenderPools.displayZoomScale.remove()
            } else {
                RenderPools.displayZoomScale.set(prevDisplayZoom)
            }
        }
        return CachedLayerBitmap(norm, offBmp, worldLeft, worldTop, worldW, worldH, isInteractivePreview || fallbackUsed)
    }

    fun renderLayer(
        context: Context,
        canvas: Canvas,
        layer: CanvasLayer,
        overrideImageBitmaps: Map<String, Bitmap> = emptyMap(),
        overrideImageSizes: Map<String, Pair<Float, Float>> = emptyMap(),
        overrideLayerRotations: Map<String, Float> = emptyMap(),
        useLayerCache: Boolean = true,
        displayZoom: Float = 1f
    ) {
        val sc = RenderPools.scratch()
        val effRotation = overrideLayerRotations[layer.id] ?: layer.rotation
        val alphaFactor = (layer.opacity.coerceIn(0, 100) / 100f)
        val hasOverride = overrideImageBitmaps.containsKey(layer.id) || overrideImageSizes.containsKey(layer.id)

        val tdConfig: ThreeDConfig? = when (layer) {
            is TextLayer -> layer.threeD
            is ShapeLayer -> layer.threeD
            is ImageLayer -> layer.threeD
            else -> null
        }
        val tdShadowConfig: ThreeDShadowConfig? = when (layer) {
            is TextLayer -> layer.threeDShadow
            is ShapeLayer -> layer.threeDShadow
            is ImageLayer -> layer.threeDShadow
            else -> null
        }
        val dropShadowConfig: ShadowConfig? = when (layer) {
            is TextLayer -> layer.shadow
            is ShapeLayer -> layer.shadow
            is ImageLayer -> layer.shadow
            else -> null
        }
        val reflConfig: ReflectionConfig? = when (layer) {
            is TextLayer -> layer.reflection
            is ImageLayer -> layer.reflection
            else -> null
        }

        val isNative3DCandidate = (layer is TextLayer || layer is ShapeLayer || layer is ImageLayer) &&
            !hasOverride &&
            !isPerspectiveEnabled(layer) &&
            ((layer.rotX != 0f || layer.rotY != 0f) ||
                (tdConfig != null && tdConfig.enabled && tdConfig.depth > 0))

        if (isNative3DCandidate) {
            val depth = if (tdConfig?.enabled == true) tdConfig.depth else 10
            val focal = ThreeDProjectionMath.recommendedFocalDistance(layer.width, layer.height, depth)
            val isPersp = tdConfig?.viewMode != ThreeDViewMode.OBLIQUE

            val interactive = useLayerCache && RenderCacheManager.isInteractiveDrag
            val zoomTier = if (displayZoom > 1.35f) 2 else 1
            val settledKey = buildNative3DCacheKey(layer, interactive = false, zoomTier = zoomTier)
            val fastKey = buildNative3DCacheKey(layer, interactive = true, zoomTier = zoomTier)

            val glRender: Cached3DRender? = if (!useLayerCache) {
                renderNative3DObjectUncached(context, layer, interactive = false, sc = sc, displayZoom = displayZoom)
            } else {
                val cachedSettled = RenderPools.threeDRenderCache.get(settledKey)?.takeIf { !it.bmp.isRecycled }
                if (cachedSettled != null) {
                    cachedSettled
                } else if (interactive) {
                    val cachedFast = RenderPools.threeDRenderCache.get(fastKey)?.takeIf { !it.bmp.isRecycled }
                    cachedFast ?: renderNative3DObjectUncached(context, layer, interactive = true, sc = sc, displayZoom = displayZoom)?.also {
                        RenderPools.threeDRenderCache.put(fastKey, it)
                    }
                } else {
                    val cachedFast = RenderPools.threeDRenderCache.get(fastKey)?.takeIf { !it.bmp.isRecycled }
                    val fastReady = cachedFast ?: renderNative3DObjectUncached(context, layer, interactive = true, sc = sc, displayZoom = displayZoom)?.also {
                        RenderPools.threeDRenderCache.put(fastKey, it)
                    }
                    RenderCacheManager.submitAsyncTask("gl3d_settle|$settledKey") {
                        if (RenderPools.threeDRenderCache.get(settledKey)?.bmp?.isRecycled == false) {
                            return@submitAsyncTask
                        }
                        val workerScratch = RenderPools.scratch()
                        renderNative3DObjectUncached(context, layer, interactive = false, sc = workerScratch, displayZoom = displayZoom)?.let { full ->
                            RenderPools.threeDRenderCache.put(settledKey, full)
                        }
                    }
                    fastReady
                }
            }

            if (glRender != null) {
                canvas.save()
                canvas.translate(layer.x, layer.y)
                if (effRotation != 0f) {
                    canvas.rotate(effRotation)
                }

                val needsSilForShadows = (tdShadowConfig?.enabled == true && tdShadowConfig.preset != ThreeDShadowPreset.FLOOR_LINE) ||
                    (dropShadowConfig?.enabled == true)
                val sil: LayerSilhouette? = if (needsSilForShadows) {
                    when (layer) {
                        is TextLayer -> TextLayerRenderer.buildTextSilhouette(context, layer, sc, highRes = !useLayerCache)
                        is ShapeLayer -> ShapeAndVectorRenderer.getOrBuildShapeSilhouette(layer, sc, highRes = !useLayerCache)
                        is ImageLayer -> ImageLayerRenderer.buildImageSilhouette(context, layer, sc, highRes = !useLayerCache)
                        else -> null
                    }
                } else {
                    null
                }

                if (tdShadowConfig != null && tdShadowConfig.enabled) {
                    val padShiftX = if (layer is TextLayer) (layer.paddingLeft - layer.paddingRight) * 0.5f else 0f
                    val shadowSeedCol = when (layer) {
                        is TextLayer -> layer.effectiveFillColor()
                        is ShapeLayer -> layer.effectiveFillColor()
                        is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                            layer.colorOverlay
                        } else {
                            sil?.defaultSeedColor ?: Color.parseColor("#252B36")
                        }
                        else -> Color.parseColor("#252B36")
                    }
                    val shadowSeedGrad: GradientFill? = when (layer) {
                        is TextLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) layer.gradient else null
                        is ShapeLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) layer.gradient else null
                        is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT) layer.colorOverlayGradient else null
                        else -> null
                    }
                    canvas.save()
                    if (padShiftX != 0f) canvas.translate(padShiftX, 0f)
                    ShadowAndEmbossRenderer.renderThreeDShadowWithPreset(
                        canvas = canvas,
                        halfW = sil?.halfW ?: max(layer.width * 0.5f, 16f),
                        halfH = sil?.halfH ?: max(layer.height * 0.5f, 12f),
                        tdShadow = tdShadowConfig,
                        threeDDepth = depth,
                        threeDAngle = tdConfig?.angle ?: 45,
                        rotXDeg = layer.rotX,
                        rotYDeg = layer.rotY,
                        rotZDeg = 0f,
                        silAlphaBmp = sil?.alphaBmp,
                        silKey = sil?.key ?: "",
                        silLeft = (sil?.left ?: -layer.width * 0.5f) - padShiftX,
                        silTop = sil?.top ?: -layer.height * 0.5f,
                        silRight = (sil?.let { it.left + it.width } ?: (layer.width * 0.5f)) - padShiftX,
                        silBottom = sil?.let { it.top + it.height } ?: (layer.height * 0.5f),
                        focalDistance = focal,
                        alphaFactor = alphaFactor,
                        sc = sc,
                        isPerspective = isPersp,
                        autoSeedColor = shadowSeedCol,
                        autoSeedGradient = shadowSeedGrad
                    )
                    canvas.restore()
                }

                if (reflConfig != null && reflConfig.enabled) {
                    drawNative3DLayerReflection(
                        context = context,
                        canvas = canvas,
                        layer = layer,
                        reflection = reflConfig,
                        focalDistance = focal,
                        isPerspective = isPersp,
                        alphaFactor = alphaFactor,
                        sc = sc
                    )
                }

                if (dropShadowConfig != null && dropShadowConfig.enabled && sil != null) {
                    val silScaleX = sil.alphaBmp.width.toFloat() / sil.width.coerceAtLeast(1f)
                    val blurScaled = (dropShadowConfig.blur * silScaleX).coerceAtLeast(0f)
                    val pad = if (blurScaled > 0.5f) ceil(blurScaled * 2.2f).toInt().coerceIn(4, 160) else 2
                    val shKey = "${sil.key}|glsh|$pad|${(blurScaled * 4f).roundToInt()}"
                    val (shadowAlphaBmp, actualPad) = ShadowAndEmbossRenderer.getOrBuildContourShadow(
                        shKey, sil.alphaBmp, pad, blurScaled, dropShadowConfig.spread
                    )
                    val padWorld = actualPad / silScaleX.coerceAtLeast(0.01f)
                    canvas.save()
                    if (layer.rotX != 0f || layer.rotY != 0f) {
                        val shMat = ThreeDProjectionMath.computePerspectiveSliceMatrix(
                            rotXDeg = layer.rotX,
                            rotYDeg = layer.rotY,
                            rotZDeg = 0f,
                            offsetX = 0f,
                            offsetY = 0f,
                            offsetZ = 0f,
                            focalDistance = focal,
                            isPerspective = isPersp
                        )
                        sc.matrix3D.setValues(shMat)
                        canvas.concat(sc.matrix3D)
                    }
                    ShadowAndEmbossRenderer.drawMaskedDropShadowBitmap(
                        canvas = canvas,
                        shadowAlphaBmp = shadowAlphaBmp,
                        shadow = dropShadowConfig,
                        alphaFactor = alphaFactor,
                        drawLeft = sil.left - padWorld + dropShadowConfig.offsetX,
                        drawTop = sil.top - padWorld + dropShadowConfig.offsetY,
                        drawRight = sil.left + sil.width + padWorld + dropShadowConfig.offsetX,
                        drawBottom = sil.top + sil.height + padWorld + dropShadowConfig.offsetY,
                        sc = sc
                    )
                    canvas.restore()
                }

                val glPaint = sc.bitmapPaint
                glPaint.reset()
                glPaint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                glPaint.alpha = (255f * alphaFactor).roundToInt().coerceIn(0, 255)
                sc.rectF.set(
                    glRender.worldLeft,
                    glRender.worldTop,
                    glRender.worldLeft + glRender.worldWidth,
                    glRender.worldTop + glRender.worldHeight
                )
                canvas.drawBitmap(glRender.bmp, null, sc.rectF, glPaint)
                canvas.restore()
                return
            }
        }

        val hasTilted3D = (layer.rotX != 0f || layer.rotY != 0f) &&
            !hasOverride &&
            !isPerspectiveEnabled(layer) &&
            ((tdConfig != null && tdConfig.enabled && tdConfig.depth > 0) ||
                (tdShadowConfig != null && tdShadowConfig.enabled))

        if (hasTilted3D) {
            canvas.save()
            canvas.translate(layer.x, layer.y)
            if (effRotation != 0f) {
                canvas.rotate(effRotation)
            }

            val depth = tdConfig?.depth ?: 10
            val focal = ThreeDProjectionMath.recommendedFocalDistance(layer.width, layer.height, depth)
            val needsTiltedSil = layer is ImageLayer ||
                (tdShadowConfig != null && tdShadowConfig.enabled && tdShadowConfig.preset != ThreeDShadowPreset.FLOOR_LINE)
            val sil: LayerSilhouette? = if (needsTiltedSil) {
                when (layer) {
                    is TextLayer -> TextLayerRenderer.buildTextSilhouette(context, layer, sc, highRes = !useLayerCache)
                    is ShapeLayer -> ShapeAndVectorRenderer.getOrBuildShapeSilhouette(layer, sc, highRes = !useLayerCache)
                    is ImageLayer -> ImageLayerRenderer.buildImageSilhouette(context, layer, sc, highRes = !useLayerCache)
                    else -> null
                }
            } else {
                null
            }

            val isPersp = tdConfig?.viewMode != ThreeDViewMode.OBLIQUE

            if (tdShadowConfig != null && tdShadowConfig.enabled) {
                val padShiftX = if (layer is TextLayer) (layer.paddingLeft - layer.paddingRight) * 0.5f else 0f
                val shadowSeedCol = when (layer) {
                    is TextLayer -> layer.effectiveFillColor()
                    is ShapeLayer -> layer.effectiveFillColor()
                    is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                        layer.colorOverlay
                    } else {
                        sil?.defaultSeedColor ?: Color.parseColor("#252B36")
                    }
                    else -> Color.parseColor("#252B36")
                }
                val shadowSeedGrad: GradientFill? = when (layer) {
                    is TextLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) layer.gradient else null
                    is ShapeLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) layer.gradient else null
                    is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT) layer.colorOverlayGradient else null
                    else -> null
                }
                canvas.save()
                if (padShiftX != 0f) canvas.translate(padShiftX, 0f)
                ShadowAndEmbossRenderer.renderThreeDShadowWithPreset(
                    canvas = canvas,
                    halfW = sil?.halfW ?: max(layer.width * 0.5f, 16f),
                    halfH = sil?.halfH ?: max(layer.height * 0.5f, 12f),
                    tdShadow = tdShadowConfig,
                    threeDDepth = if (tdConfig?.enabled == true) tdConfig.depth else 10,
                    threeDAngle = tdConfig?.angle ?: 45,
                    rotXDeg = layer.rotX,
                    rotYDeg = layer.rotY,
                    rotZDeg = 0f,
                    silAlphaBmp = sil?.alphaBmp,
                    silKey = sil?.key ?: "",
                    silLeft = (sil?.left ?: -layer.width * 0.5f) - padShiftX,
                    silTop = sil?.top ?: -layer.height * 0.5f,
                    silRight = (sil?.let { it.left + it.width } ?: (layer.width * 0.5f)) - padShiftX,
                    silBottom = sil?.let { it.top + it.height } ?: (layer.height * 0.5f),
                    focalDistance = focal,
                    alphaFactor = alphaFactor,
                    sc = sc,
                    isPerspective = isPersp,
                    autoSeedColor = shadowSeedCol,
                    autoSeedGradient = shadowSeedGrad
                )
                canvas.restore()
            }

            if (tdConfig != null && tdConfig.enabled && tdConfig.depth > 0) {
                val stride = 1
                val slices = ThreeDProjectionMath.computeExtrusionSlices(
                    depth = tdConfig.depth,
                    angleDeg = tdConfig.angle,
                    stride = stride,
                    hasTilt3D = true,
                    simulateLighting = tdConfig.simulateLighting,
                    lightAngleDeg = tdConfig.lightAngle,
                    lightIntensityPct = tdConfig.lightIntensity,
                    isPerspective = isPersp,
                    focalDistance = focal
                )
                val baseSeedColor = when (layer) {
                    is TextLayer -> layer.effectiveFillColor()
                    is ShapeLayer -> layer.effectiveFillColor()
                    is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                        layer.colorOverlay
                    } else {
                        sil?.defaultSeedColor ?: Color.DKGRAY
                    }
                    else -> Color.DKGRAY
                }
                val baseExtrudeColor = if (tdConfig.colorAuto) {
                    RenderPools.darkenColor(baseSeedColor, tdConfig.darken / 100f)
                } else {
                    tdConfig.color
                }
                val autoExtrudeGrad: GradientFill? = if (tdConfig.colorAuto) {
                    when (layer) {
                        is TextLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) {
                            RenderPools.darkenGradient(layer.gradient, tdConfig.darken)
                        } else null
                        is ShapeLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) {
                            RenderPools.darkenGradient(layer.gradient, tdConfig.darken)
                        } else null
                        is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT) {
                            RenderPools.darkenGradient(layer.colorOverlayGradient, tdConfig.darken)
                        } else null
                        else -> null
                    }
                } else if (tdConfig.fillType == FillType.GRADIENT) {
                    tdConfig.gradient
                } else {
                    null
                }

                val tiltedGradSilBmp = if (layer is ImageLayer && autoExtrudeGrad != null && sil != null) {
                    val gw = sil.alphaBmp.width.coerceAtLeast(1)
                    val gh = sil.alphaBmp.height.coerceAtLeast(1)
                    val tgKey = "tg3d|${sil.key}|${autoExtrudeGrad.hashCode()}|${gw}x$gh"
                    RenderPools.contourMaskCache.get(tgKey)?.takeIf { !it.isRecycled } ?: runCatching {
                        val out = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888)
                        val gc = Canvas(out)
                        val gp = Paint(Paint.ANTI_ALIAS_FLAG)
                        gp.color = Color.WHITE
                        gc.drawBitmap(sil.alphaBmp, 0f, 0f, gp)
                        gp.shader = ShapePathBuilder.createShader(autoExtrudeGrad, 0f, 0f, gw.toFloat(), gh.toFloat())
                        gp.xfermode = sc.srcInXfermode
                        gc.drawRect(0f, 0f, gw.toFloat(), gh.toFloat(), gp)
                        RenderPools.contourMaskCache.put(tgKey, out)
                        out
                    }.getOrNull()
                } else null

                val slicePaint = sc.bitmapPaint
                for (slice in slices) {
                    val matVals = ThreeDProjectionMath.computePerspectiveSliceMatrix(
                        rotXDeg = layer.rotX,
                        rotYDeg = layer.rotY,
                        rotZDeg = 0f,
                        offsetX = slice.offsetX,
                        offsetY = slice.offsetY,
                        offsetZ = slice.offsetZ,
                        focalDistance = focal,
                        isPerspective = isPersp
                    )
                    canvas.save()
                    sc.matrix3D.setValues(matVals)
                    canvas.concat(sc.matrix3D)
                    applyLayerMaskIfNeeded(canvas, layer, sc)
                    val litGrad = if (autoExtrudeGrad != null && tdConfig.simulateLighting) {
                        RenderPools.modulateGradientBrightness(autoExtrudeGrad, slice.brightnessFactor)
                    } else {
                        autoExtrudeGrad
                    }
                    val litCol = if (tdConfig.simulateLighting) {
                        RenderPools.modulateRgbBrightness(baseExtrudeColor, slice.brightnessFactor)
                    } else {
                        baseExtrudeColor
                    }
                    when {
                        layer is TextLayer ->
                            TextLayerRenderer.drawTextVectorSlice(context, canvas, layer, litCol, alphaFactor, sc, litGrad)
                        layer is ShapeLayer ->
                            ShapeAndVectorRenderer.drawShapeVectorSlice(canvas, layer, litCol, alphaFactor, sc, litGrad)
                        tiltedGradSilBmp != null && sil != null -> {
                            slicePaint.reset()
                            slicePaint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                            slicePaint.alpha = (255f * alphaFactor).roundToInt().coerceIn(0, 255)
                            slicePaint.colorFilter = if (tdConfig.simulateLighting) {
                                RenderPools.buildColorMatrixFilter(
                                    brightness = ((slice.brightnessFactor - 1f) * 100f).roundToInt().coerceIn(-80, 80),
                                    contrast = 0,
                                    saturation = 0,
                                    hue = 0
                                )
                            } else null
                            sc.auxRectF.set(sil.left, sil.top, sil.left + sil.width, sil.top + sil.height)
                            canvas.drawBitmap(tiltedGradSilBmp, null, sc.auxRectF, slicePaint)
                            slicePaint.colorFilter = null
                        }
                        sil != null -> {
                            slicePaint.reset()
                            slicePaint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                            slicePaint.color = RenderPools.multiplyAlpha(litCol, alphaFactor)
                            sc.auxRectF.set(sil.left, sil.top, sil.left + sil.width, sil.top + sil.height)
                            canvas.drawBitmap(sil.alphaBmp, null, sc.auxRectF, slicePaint)
                        }
                    }
                    canvas.restore()
                }
            }

            // Front face at offsetZ = 0 with Perspective or Oblique matrix
            val frontMat = ThreeDProjectionMath.computePerspectiveSliceMatrix(
                rotXDeg = layer.rotX,
                rotYDeg = layer.rotY,
                rotZDeg = 0f,
                offsetX = 0f,
                offsetY = 0f,
                offsetZ = 0f,
                focalDistance = focal,
                isPerspective = isPersp
            )
            canvas.save()
            sc.matrix3D.setValues(frontMat)
            canvas.concat(sc.matrix3D)

            val frontLayer: CanvasLayer = when (layer) {
                is TextLayer -> layer.copy(
                    threeD = layer.threeD.copy(depth = 0),
                    threeDShadow = layer.threeDShadow.copy(enabled = false)
                )
                is ShapeLayer -> layer.copy(
                    threeD = layer.threeD.copy(depth = 0),
                    threeDShadow = layer.threeDShadow.copy(enabled = false)
                )
                is ImageLayer -> layer.copy(
                    threeD = layer.threeD.copy(depth = 0),
                    threeDShadow = layer.threeDShadow.copy(enabled = false)
                )
                else -> layer
            }

            renderFlatOrCachedContent(
                context = context,
                canvas = canvas,
                layer = frontLayer,
                alphaFactor = alphaFactor,
                hasOverride = hasOverride,
                overrideImageBitmaps = overrideImageBitmaps,
                overrideImageSizes = overrideImageSizes,
                useLayerCache = useLayerCache,
                displayZoom = displayZoom,
                sc = sc
            )
            canvas.restore()
            canvas.restore()
            return
        }

        canvas.save()
        canvas.translate(layer.x, layer.y)

        if (layer.rotX != 0f || layer.rotY != 0f) {
            if (effRotation != 0f) {
                canvas.rotate(effRotation)
            }
            val focal = ThreeDProjectionMath.recommendedFocalDistance(layer.width, layer.height, tdConfig?.depth ?: 0)
            val matVals = ThreeDProjectionMath.computePerspectiveSliceMatrix(
                rotXDeg = layer.rotX,
                rotYDeg = layer.rotY,
                rotZDeg = 0f,
                offsetX = 0f,
                offsetY = 0f,
                offsetZ = 0f,
                focalDistance = focal,
                isPerspective = (tdConfig?.viewMode != ThreeDViewMode.OBLIQUE)
            )
            sc.matrix3D.setValues(matVals)
            canvas.concat(sc.matrix3D)
        } else if (effRotation != 0f) {
            canvas.rotate(effRotation)
        }

        renderFlatOrCachedContent(
            context = context,
            canvas = canvas,
            layer = layer,
            alphaFactor = alphaFactor,
            hasOverride = hasOverride,
            overrideImageBitmaps = overrideImageBitmaps,
            overrideImageSizes = overrideImageSizes,
            useLayerCache = useLayerCache,
            displayZoom = displayZoom,
            sc = sc
        )

        canvas.restore()
    }

    private fun stripNon3DForegroundEffects(layer: CanvasLayer): CanvasLayer {
        return when (layer) {
            is TextLayer -> layer.copy(
                x = 0f,
                y = 0f,
                rotation = 0f,
                opacity = 100,
                hidden = false,
                locked = false,
                threeD = layer.threeD.copy(depth = 0),
                shadow = layer.shadow.copy(enabled = false),
                threeDShadow = layer.threeDShadow.copy(enabled = false),
                reflection = layer.reflection.copy(enabled = false)
            )
            is ShapeLayer -> layer.copy(
                x = 0f,
                y = 0f,
                rotation = 0f,
                opacity = 100,
                hidden = false,
                locked = false,
                threeD = layer.threeD.copy(depth = 0),
                shadow = layer.shadow.copy(enabled = false),
                threeDShadow = layer.threeDShadow.copy(enabled = false)
            )
            is ImageLayer -> layer.copy(
                x = 0f,
                y = 0f,
                rotation = 0f,
                opacity = 100,
                hidden = false,
                locked = false,
                threeD = layer.threeD.copy(depth = 0),
                shadow = layer.shadow.copy(enabled = false),
                threeDShadow = layer.threeDShadow.copy(enabled = false),
                reflection = layer.reflection.copy(enabled = false)
            )
            else -> layer
        }
    }

    private fun stripLayerIdAndSpatial(layer: CanvasLayer): CanvasLayer = when (layer) {
        is TextLayer -> layer.copy(
            id = "", name = "", groupId = null, x = 0f, y = 0f, rotation = 0f, opacity = 100, hidden = false, locked = false,
            shadow = ShadowConfig(), threeDShadow = ThreeDShadowConfig(), reflection = ReflectionConfig()
        )
        is ShapeLayer -> layer.copy(
            id = "", name = "", groupId = null, x = 0f, y = 0f, rotation = 0f, opacity = 100, hidden = false, locked = false,
            shadow = ShadowConfig(), threeDShadow = ThreeDShadowConfig()
        )
        is ImageLayer -> layer.copy(
            id = "", name = "", groupId = null, x = 0f, y = 0f, rotation = 0f, opacity = 100, hidden = false, locked = false,
            shadow = ShadowConfig(), threeDShadow = ThreeDShadowConfig(), reflection = ReflectionConfig()
        )
        else -> layer
    }

    private fun buildNative3DCacheKey(
        layer: CanvasLayer,
        interactive: Boolean,
        zoomTier: Int = 1
    ): String {
        val norm3D = stripLayerIdAndSpatial(layer)
        val td = when (layer) {
            is TextLayer -> layer.threeD
            is ShapeLayer -> layer.threeD
            is ImageLayer -> layer.threeD
            else -> ThreeDConfig()
        }
        return buildString(80) {
            append("gl3d")
            append('|').append(norm3D.hashCode())
            append('|').append(layer.width.roundToInt()).append('x').append(layer.height.roundToInt())
            append('|').append((layer.rotX * 10f).roundToInt()).append(',').append((layer.rotY * 10f).roundToInt())
            append('|').append(if (td.enabled) td.depth else 0).append(',').append(td.angle)
            append(',').append(td.viewMode.ordinal).append(',').append(if (td.simulateLighting) 1 else 0)
            append(',').append(if (interactive) 1 else 0).append('|').append(zoomTier)
        }
    }

    private fun buildFrontSurfaceCacheKey(
        @Suppress("UNUSED_PARAMETER") layerId: String,
        frontLayer: CanvasLayer,
        hasExtrusion: Boolean,
        td: ThreeDConfig,
        interactive: Boolean,
        zoomTier: Int = 1
    ): String {
        val sharedFront = when (frontLayer) {
            is TextLayer -> frontLayer.copy(id = "", name = "", groupId = null)
            is ShapeLayer -> frontLayer.copy(id = "", name = "", groupId = null)
            is ImageLayer -> frontLayer.copy(id = "", name = "", groupId = null)
            else -> frontLayer
        }
        return buildString(80) {
            append("f3d")
            append('|').append(sharedFront.hashCode())
            append('|').append(frontLayer.width.roundToInt()).append('x').append(frontLayer.height.roundToInt())
            append('|').append(if (hasExtrusion) 1 else 0)
            append('|').append(if (td.colorAuto) 1 else 0).append(',').append(td.darken).append(',').append(td.color)
            append('|').append(if (interactive) 1 else 0).append('|').append(zoomTier)
        }
    }

    private fun renderNative3DObjectUncached(
        context: Context,
        layer: CanvasLayer,
        interactive: Boolean,
        sc: RenderScratch,
        displayZoom: Float = 1f
    ): Cached3DRender? {
        val td: ThreeDConfig = when (layer) {
            is TextLayer -> layer.threeD
            is ShapeLayer -> layer.threeD
            is ImageLayer -> layer.threeD
            else -> return null
        }
        val frontLayer = stripNon3DForegroundEffects(layer)
        val hasExtrusion = td.enabled && td.depth > 0
        val zoomTier = if (displayZoom > 1.35f) 2 else 1
        val settledFrontKey = buildFrontSurfaceCacheKey(layer.id, frontLayer, hasExtrusion, td, interactive = false, zoomTier = zoomTier)
        val frontSurfaceKey = buildFrontSurfaceCacheKey(layer.id, frontLayer, hasExtrusion, td, interactive = interactive, zoomTier = zoomTier)

        val cachedFront: CachedFrontSurface = RenderPools.threeDFrontCache.get(settledFrontKey)
            ?.takeIf { !it.bmp.isRecycled }
            ?: (if (interactive) {
                RenderPools.threeDFrontCache.get(frontSurfaceKey)?.takeIf { !it.bmp.isRecycled }
            } else {
                null
            })
            ?: run {
                val fgBounds = when (frontLayer) {
                    is TextLayer -> TextLayerRenderer.measureForegroundLocalBounds(context, frontLayer, sc)
                    is ShapeLayer -> ShapeAndVectorRenderer.measureForegroundLocalBounds(frontLayer, sc)
                    is ImageLayer -> {
                        val strokePad = if (frontLayer.stroke.enabled) frontLayer.stroke.width + 6f else 6f
                        val pad = strokePad + 6f
                        val hw = frontLayer.width.coerceAtLeast(16f) * 0.5f
                        val hh = frontLayer.height.coerceAtLeast(16f) * 0.5f
                        floatArrayOf(
                            -hw - pad,
                            -hh - pad,
                            frontLayer.width.coerceAtLeast(16f) + pad * 2f,
                            frontLayer.height.coerceAtLeast(16f) + pad * 2f
                        )
                    }
                    else -> return null
                }
                val texLeft = fgBounds[0]
                val texTop = fgBounds[1]
                val texW = fgBounds[2].coerceAtLeast(8f)
                val texH = fgBounds[3].coerceAtLeast(8f)

                val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
                val frontMaxDim = when {
                    exportDim > 0 -> exportDim.toFloat().coerceIn(1536f, 8192f)
                    displayZoom > 1.35f -> 2048f
                    else -> 1536f
                }
                val maxTexScale = if (exportDim > 0) 8.0f else 2.5f
                val frontScale = min(maxTexScale, frontMaxDim / max(texW, texH))
                val maxOutCap = if (exportDim > 0) 8192 else 2048
                val frontW = (texW * frontScale).roundToInt().coerceIn(8, maxOutCap)
                val frontH = (texH * frontScale).roundToInt().coerceIn(8, maxOutCap)
                val frontBmp = runCatching {
                    Bitmap.createBitmap(frontW, frontH, Bitmap.Config.ARGB_8888)
                }.getOrNull() ?: return null

                val fc = Canvas(frontBmp)
                fc.save()
                fc.scale(frontW.toFloat() / texW, frontH.toFloat() / texH)
                fc.translate(-texLeft, -texTop)
                applyLayerMaskIfNeeded(fc, frontLayer, sc)
                when (frontLayer) {
                    is TextLayer -> TextLayerRenderer.renderTextLayer(context, fc, frontLayer, 1f, sc)
                    is ShapeLayer -> ShapeAndVectorRenderer.renderShapeLayer(context, fc, frontLayer, 1f, sc)
                    is ImageLayer -> ImageLayerRenderer.renderImageLayer(context, fc, frontLayer, 1f, sc, highResDecode = true)
                    else -> Unit
                }
                fc.restore()

                val flatStep = 0.65f
                val vecEps = 0.2f
                val vectorContours: List<ThreeDMeshBuilder.ContourLoop>? = if (hasExtrusion) {
                    when {
                        frontLayer is TextLayer &&
                            !frontLayer.background.enabled &&
                            !frontLayer.maskEnabled &&
                            (!frontLayer.stroke.enabled || frontLayer.stroke.width <= 1.5f) &&
                            !TextLayerRenderer.hasFallbackRuns(context, frontLayer, sc) -> {
                            val vecPath = TextLayerRenderer.extractWorldVectorPath(context, frontLayer)
                            VectorPath3DContourExtractor.extractContoursFromPath(vecPath, flatStepPx = flatStep, simplifyEps = vecEps)
                                .takeIf { it.isNotEmpty() }
                        }
                        frontLayer is ShapeLayer &&
                            !frontLayer.maskEnabled &&
                            (!frontLayer.stroke.enabled || frontLayer.stroke.width <= 1.5f) -> {
                            val vecPath = ShapeAndVectorRenderer.buildLocalShapePath(frontLayer)
                            VectorPath3DContourExtractor.extractContoursFromPath(vecPath, flatStepPx = flatStep, simplifyEps = vecEps)
                                .takeIf { it.isNotEmpty() }
                        }
                        else -> null
                    }
                } else {
                    emptyList()
                }

                val contours = vectorContours ?: if (hasExtrusion) {
                    val contourMax = 560f
                    val cScale = min(1f, contourMax / max(frontW, frontH).toFloat())
                    val cw = (frontW * cScale).roundToInt().coerceIn(8, 560)
                    val ch = (frontH * cScale).roundToInt().coerceIn(8, 560)
                    val cBmp = if (cw < frontW - 1 || ch < frontH - 1) {
                        Bitmap.createScaledBitmap(frontBmp, cw, ch, true)
                    } else {
                        frontBmp
                    }
                    val pixels = IntArray(cw * ch)
                    cBmp.getPixels(pixels, 0, cw, 0, 0, cw, ch)
                    if (cBmp !== frontBmp && !cBmp.isRecycled) {
                        cBmp.recycle()
                    }
                    val rawAlpha = IntArray(cw * ch) { idx -> (pixels[idx] ushr 24) and 0xFF }
                    val smoothedAlpha = VectorPath3DContourExtractor.smoothAlphaForContour(rawAlpha, cw, ch)
                    ThreeDMeshBuilder.extractContoursFromAlpha(
                        alpha = smoothedAlpha,
                        w = cw,
                        h = ch,
                        left = texLeft,
                        top = texTop,
                        worldW = texW,
                        worldH = texH,
                        threshold = 80,
                        simplifyEpsPx = 0.3f
                    ).ifEmpty {
                        ThreeDMeshBuilder.extractContoursFromAlpha(
                            alpha = smoothedAlpha,
                            w = cw,
                            h = ch,
                            left = texLeft,
                            top = texTop,
                            worldW = texW,
                            worldH = texH,
                            threshold = 24,
                            simplifyEpsPx = 0.3f
                        )
                    }
                } else {
                    emptyList()
                }

                val baseSeedColor = when (layer) {
                    is TextLayer -> layer.effectiveFillColor()
                    is ShapeLayer -> layer.effectiveFillColor()
                    is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                        layer.colorOverlay
                    } else {
                        RenderPools.getOrSampleDominantColor(frontBmp)
                    }
                    else -> Color.DKGRAY
                }
                val sideColor = if (td.colorAuto) {
                    RenderPools.darkenColor(baseSeedColor, td.darken / 100f)
                } else {
                    td.color
                }
                CachedFrontSurface(
                    bmp = frontBmp,
                    texLeft = texLeft,
                    texTop = texTop,
                    texW = texW,
                    texH = texH,
                    contours = contours,
                    sideColor = sideColor,
                    isInteractivePreview = interactive
                ).also { built ->
                    RenderPools.threeDFrontCache.put(frontSurfaceKey, built)
                }
            }

        val sideGradient: GradientFill? = if (td.colorAuto) {
            when (layer) {
                is TextLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) {
                    RenderPools.darkenGradient(layer.gradient, td.darken)
                } else null
                is ShapeLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) {
                    RenderPools.darkenGradient(layer.gradient, td.darken)
                } else null
                is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT) {
                    RenderPools.darkenGradient(layer.colorOverlayGradient, td.darken)
                } else null
                else -> null
            }
        } else if (td.fillType == FillType.GRADIENT) {
            td.gradient
        } else {
            null
        }

        val depth = if (td.enabled) td.depth else 0
        val focal = ThreeDProjectionMath.recommendedFocalDistance(layer.width, layer.height, depth)
        val isPersp = td.viewMode != ThreeDViewMode.OBLIQUE
        val hasTilt3D = (layer.rotX != 0f || layer.rotY != 0f)
        val activeFrontKey = if (cachedFront.isInteractivePreview) frontSurfaceKey else settledFrontKey
        val meshKey = "$activeFrontKey|m|$depth|${td.angle}|p=${if (isPersp) 1 else 0}|t=${if (hasTilt3D) 1 else 0}"

        val res = Native3DGlRenderer.render3DObject(
            frontBitmap = cachedFront.bmp,
            texLeft = cachedFront.texLeft,
            texTop = cachedFront.texTop,
            texW = cachedFront.texW,
            texH = cachedFront.texH,
            contours = cachedFront.contours,
            rotXDeg = layer.rotX,
            rotYDeg = layer.rotY,
            extrudeEnabled = hasExtrusion,
            extrudeDepth = depth,
            extrudeAngleDeg = td.angle,
            isPerspective = isPersp,
            focalDistance = focal,
            sideColor = cachedFront.sideColor,
            sideGradient = sideGradient,
            simulateLighting = td.simulateLighting,
            lightAngleDeg = td.lightAngle,
            lightIntensityPct = td.lightIntensity,
            interactive = interactive,
            frontKey = activeFrontKey,
            meshKey = meshKey,
            displayZoom = displayZoom
        ) ?: return null

        return Cached3DRender(
            bmp = res.bitmap,
            worldLeft = res.worldLeft,
            worldTop = res.worldTop,
            worldWidth = res.worldWidth,
            worldHeight = res.worldHeight,
            isInteractivePreview = res.isInteractivePreview
        )
    }

    private fun drawNative3DLayerReflection(
        context: Context,
        canvas: Canvas,
        layer: CanvasLayer,
        reflection: ReflectionConfig,
        focalDistance: Float,
        isPerspective: Boolean,
        alphaFactor: Float,
        sc: RenderScratch
    ) {
        val frontLayer = stripNon3DForegroundEffects(layer)
        val anchorBottomY: Float
        val contentH: Float
        val bounds: FloatArray
        when (frontLayer) {
            is TextLayer -> {
                val span = TextLayerRenderer.measureInkVerticalSpan(context, frontLayer, sc)
                anchorBottomY = span.second
                contentH = max(8f, span.second - span.first)
                bounds = TextLayerRenderer.measureForegroundLocalBounds(context, frontLayer, sc)
            }
            is ImageLayer -> {
                val hh = frontLayer.height.coerceAtLeast(16f) * 0.5f
                val hw = frontLayer.width.coerceAtLeast(16f) * 0.5f
                val pad = (if (frontLayer.stroke.enabled) frontLayer.stroke.width else 0f) + 8f
                anchorBottomY = hh
                contentH = frontLayer.height.coerceAtLeast(16f)
                bounds = floatArrayOf(-hw - pad, -hh - pad, frontLayer.width.coerceAtLeast(16f) + pad * 2f, frontLayer.height.coerceAtLeast(16f) + pad * 2f)
            }
            else -> return
        }

        val reflGeom = ThreeDProjectionMath.computeReflectionGeometry(
            anchorBottomY = anchorBottomY,
            contentHeight = contentH,
            offset = reflection.offset,
            stretchPct = reflection.stretch
        )
        val profile = ThreeDProjectionMath.computeReflectionGradientProfile(
            opacityPct = reflection.opacity,
            gradientPct = reflection.gradient,
            reverse = reflection.gradientReverse
        )
        val boxL = bounds[0] - 8f
        val boxR = bounds[0] + bounds[2] + 8f
        val boxT = min(reflGeom.topY, reflGeom.bottomY) - 8f
        val boxB = max(reflGeom.topY, reflGeom.bottomY) + 8f

        canvas.save()
        if (layer.rotX != 0f || layer.rotY != 0f) {
            val matVals = ThreeDProjectionMath.computePerspectiveSliceMatrix(
                rotXDeg = layer.rotX,
                rotYDeg = layer.rotY,
                rotZDeg = 0f,
                offsetX = 0f,
                offsetY = 0f,
                offsetZ = 0f,
                focalDistance = focalDistance,
                isPerspective = isPerspective
            )
            sc.matrix3D.setValues(matVals)
            canvas.concat(sc.matrix3D)
        }
        val reflLayer = canvas.saveLayer(boxL, boxT, boxR, boxB, null)
        canvas.save()
        canvas.translate(0f, reflGeom.topY)
        canvas.scale(1f, reflGeom.scaleY)
        canvas.translate(0f, -anchorBottomY)
        applyLayerMaskIfNeeded(canvas, frontLayer, sc)
        when (frontLayer) {
            is TextLayer -> TextLayerRenderer.renderTextLayer(context, canvas, frontLayer, alphaFactor, sc)
            is ImageLayer -> ImageLayerRenderer.renderImageLayer(context, canvas, frontLayer, alphaFactor, sc, highResDecode = true)
            else -> Unit
        }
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
        canvas.drawRect(boxL, boxT, boxR, boxB, gp)
        gp.xfermode = null
        gp.shader = null
        canvas.restoreToCount(reflLayer)
        canvas.restore()
    }

    private fun renderFlatOrCachedContent(
        context: Context,
        canvas: Canvas,
        layer: CanvasLayer,
        alphaFactor: Float,
        hasOverride: Boolean,
        overrideImageBitmaps: Map<String, Bitmap>,
        overrideImageSizes: Map<String, Pair<Float, Float>>,
        useLayerCache: Boolean,
        displayZoom: Float = 1f,
        sc: RenderScratch
    ) {
        var crispZoomBoost = displayZoom
        if (useLayerCache && shouldUseLayerCache(layer, hasOverride)) {
            val norm = normalizeLayerForCache(layer)
            val interactive = RenderCacheManager.isInteractiveDrag
            val desiredMaxDim = (max(norm.width, norm.height) * max(1f, displayZoom)).roundToInt().coerceIn(1600, 4096)
            crispZoomBoost = max(displayZoom, desiredMaxDim.toFloat() / max(norm.width, norm.height).coerceAtLeast(1f)).coerceIn(1f, 4f)
            val cacheKey = "layer_${norm.hashCode()}"
            val existing = RenderPools.layerRenderCache.get(cacheKey)
            val cacheHit = existing != null && !existing.bmp.isRecycled && existing.normalizedLayer == norm
            val canDrawCrispUncachedOnResize = interactive &&
                layer.rotX == 0f &&
                layer.rotY == 0f &&
                !isPerspectiveEnabled(layer) &&
                !isLayerMaskActive(layer) &&
                (layer !is ImageLayer || layer.eraserStrokes.isEmpty()) &&
                layer !is DrawingLayer
            val cached = if (cacheHit) {
                val curMaxBmp = max(existing!!.bmp.width, existing.bmp.height)
                if (!interactive && (existing.isInteractivePreview || curMaxBmp < (desiredMaxDim * 0.72f).toInt())) {
                    // Draw cached preview right away, then settle full/zoom-sharp bitmap on background thread!
                    RenderCacheManager.submitAsyncTask("layer_settle|$cacheKey|$desiredMaxDim") {
                        val cur = RenderPools.layerRenderCache.get(cacheKey)
                        if (cur != null && !cur.isInteractivePreview && cur.normalizedLayer == norm &&
                            max(cur.bmp.width, cur.bmp.height) >= (desiredMaxDim * 0.72f).toInt()
                        ) {
                            return@submitAsyncTask
                        }
                        bakeLayerBitmap(context, norm, targetMaxDim = desiredMaxDim, isInteractivePreview = false)?.let { full ->
                            val latest = RenderPools.layerRenderCache.get(cacheKey)
                            if (latest == null || latest.normalizedLayer == norm) {
                                RenderPools.layerRenderCache.put(cacheKey, full)
                            }
                        }
                    }
                }
                existing
            } else if (canDrawCrispUncachedOnResize) {
                // Draw directly at matched supersampled quality during resize so effects never drop resolution mid-drag
                null
            } else {
                bakeLayerBitmap(context, norm, targetMaxDim = desiredMaxDim, isInteractivePreview = false)?.also {
                    RenderPools.layerRenderCache.put(cacheKey, it)
                }
            }

            if (cached != null) {
                val p = sc.bitmapPaint
                p.reset()
                p.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                p.alpha = (255f * alphaFactor).roundToInt().coerceIn(0, 255)
                sc.rectF.set(
                    cached.worldLeft,
                    cached.worldTop,
                    cached.worldLeft + cached.worldW,
                    cached.worldTop + cached.worldH
                )
                canvas.drawBitmap(cached.bmp, null, sc.rectF, p)
                return
            }
        }

        val perspective = when (layer) {
            is TextLayer -> if (layer.perspectiveEnabled && layer.perspectivePoints.size == 4) layer.perspectivePoints else null
            is ShapeLayer -> if (layer.perspectiveEnabled && layer.perspectivePoints.size == 4) layer.perspectivePoints else null
            is ImageLayer -> if (layer.perspectiveEnabled && layer.perspectivePoints.size == 4) layer.perspectivePoints else null
            else -> null
        }
        if (perspective != null) {
            val hw = layer.width / 2f
            val hh = layer.height / 2f
            val src = sc.srcPts
            src[0] = -hw; src[1] = -hh
            src[2] = hw; src[3] = -hh
            src[4] = hw; src[5] = hh
            src[6] = -hw; src[7] = hh

            val dst = sc.dstPts
            for (i in 0..3) {
                dst[i * 2] = (perspective[i].x - 0.5f) * layer.width
                dst[i * 2 + 1] = (perspective[i].y - 0.5f) * layer.height
            }
            if (sc.matrixPersp.setPolyToPoly(src, 0, dst, 0, 4)) {
                canvas.concat(sc.matrixPersp)
            }
        }

        applyLayerMaskIfNeeded(canvas, layer, sc)

        val prevDisplayZoom = RenderPools.displayZoomScale.get()
        RenderPools.displayZoomScale.set(crispZoomBoost.coerceIn(1f, 4f))
        try {
            when (layer) {
                is TextLayer -> TextLayerRenderer.renderTextLayer(context, canvas, layer, alphaFactor, sc)
                is ShapeLayer -> ShapeAndVectorRenderer.renderShapeLayer(context, canvas, layer, alphaFactor, sc)
                is BezierLayer -> ShapeAndVectorRenderer.renderBezierLayer(canvas, layer, alphaFactor, sc)
                is ArrowLayer -> ShapeAndVectorRenderer.renderArrowLayer(canvas, layer, alphaFactor, sc)
                is DrawingLayer -> ShapeAndVectorRenderer.renderDrawingLayer(canvas, layer, alphaFactor, sc)
                is ImageLayer -> ImageLayerRenderer.renderImageLayer(
                    context, canvas, layer, alphaFactor, sc,
                    overrideImageBitmaps[layer.id],
                    overrideImageSizes[layer.id],
                    highResDecode = true
                )
            }
        } finally {
            if (prevDisplayZoom == null) {
                RenderPools.displayZoomScale.remove()
            } else {
                RenderPools.displayZoomScale.set(prevDisplayZoom)
            }
        }
    }

    private fun applyLayerMaskIfNeeded(canvas: Canvas, layer: CanvasLayer, sc: RenderScratch) {
        val enabled: Boolean
        val invert: Boolean
        val pts: List<DrawPoint>
        when (layer) {
            is TextLayer -> { enabled = layer.maskEnabled; invert = layer.maskInvert; pts = layer.maskPoints }
            is ShapeLayer -> { enabled = layer.maskEnabled; invert = layer.maskInvert; pts = layer.maskPoints }
            is ImageLayer -> { enabled = layer.maskEnabled; invert = layer.maskInvert; pts = layer.maskPoints }
            else -> return
        }
        if (!enabled || pts.size < 3) return
        val maskPath = sc.path
        maskPath.reset()
        val hw = layer.width / 2f
        val hh = layer.height / 2f
        maskPath.moveTo((pts[0].x - 0.5f) * layer.width, (pts[0].y - 0.5f) * layer.height)
        for (i in 1 until pts.size) {
            maskPath.lineTo((pts[i].x - 0.5f) * layer.width, (pts[i].y - 0.5f) * layer.height)
        }
        maskPath.close()
        if (invert) {
            val outer = sc.auxPath
            outer.reset()
            outer.addRect(-hw * 3f, -hh * 3f, hw * 3f, hh * 3f, Path.Direction.CW)
            outer.op(maskPath, Path.Op.DIFFERENCE)
            canvas.clipPath(outer)
        } else {
            canvas.clipPath(maskPath)
        }
    }

    fun rasterizeLayerToImageLayer(context: Context, layer: CanvasLayer): ImageLayer? {
        if (layer is ImageLayer) return layer
        val neutral = layer.copyBase(
            x = 0f,
            y = 0f,
            hidden = false,
            rotation = 0f,
            rotX = 0f,
            rotY = 0f,
            opacity = 100
        )
        val b = computeCachedLayerBounds(neutral)
        val worldLeft = b[0]
        val worldTop = b[1]
        val worldW = b[2].coerceAtLeast(16f)
        val worldH = b[3].coerceAtLeast(16f)
        val targetMax = 1600f
        val fitScale = (targetMax / max(worldW, worldH)).coerceIn(0.25f, 3.0f)
        val rawW = (worldW * fitScale).roundToInt().coerceIn(32, 1600)
        val rawH = (worldH * fitScale).roundToInt().coerceIn(32, 1600)
        val rawBmp = runCatching {
            Bitmap.createBitmap(rawW, rawH, Bitmap.Config.ARGB_8888)
        }.getOrNull() ?: return null

        var outBmp: Bitmap? = null
        try {
            val canvas = Canvas(rawBmp)
            canvas.save()
            canvas.scale(rawW.toFloat() / worldW, rawH.toFloat() / worldH)
            canvas.translate(-worldLeft, -worldTop)
            renderLayer(context, canvas, neutral, useLayerCache = false)
            canvas.restore()

            var minX = rawW
            var minY = rawH
            var maxX = -1
            var maxY = -1
            val pixels = try {
                IntArray(rawW * rawH).also { rawBmp.getPixels(it, 0, rawW, 0, 0, rawW, rawH) }
            } catch (_: OutOfMemoryError) {
                null
            }
            if (pixels != null) {
                for (py in 0 until rawH) {
                    val rowOff = py * rawW
                    for (px in 0 until rawW) {
                        val a = (pixels[rowOff + px] ushr 24) and 0xFF
                        if (a > 2) {
                            if (px < minX) minX = px
                            if (px > maxX) maxX = px
                            if (py < minY) minY = py
                            if (py > maxY) maxY = py
                        }
                    }
                }
            }

            val hasOpaque = pixels != null && maxX >= minX && maxY >= minY
            outBmp = if (hasOpaque) {
                val cropW = (maxX - minX + 1).coerceAtLeast(1)
                val cropH = (maxY - minY + 1).coerceAtLeast(1)
                runCatching { Bitmap.createBitmap(rawBmp, minX, minY, cropW, cropH) }.getOrNull() ?: rawBmp
            } else {
                rawBmp
            }

            val savedPath = runCatching {
                val dir = File(context.filesDir, "media").apply { mkdirs() }
                val outFile = File(dir, "rast_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.png")
                FileOutputStream(outFile).use { out ->
                    outBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                outFile.absolutePath
            }.getOrNull() ?: return null

            val trimmed = if (hasOpaque) {
                LayerTransformMath.computeTrimmedWorldBounds(
                    layerX = layer.x,
                    layerY = layer.y,
                    rotationDeg = layer.rotation,
                    worldLeft = worldLeft,
                    worldTop = worldTop,
                    worldW = worldW,
                    worldH = worldH,
                    bmpW = rawW,
                    bmpH = rawH,
                    trimMinX = minX,
                    trimMinY = minY,
                    trimMaxX = maxX,
                    trimMaxY = maxY
                )
            } else {
                floatArrayOf(layer.x, layer.y, layer.width.coerceAtLeast(16f), layer.height.coerceAtLeast(16f))
            }

            return ImageLayer(
                id = layer.id,
                name = layer.name,
                x = trimmed[0],
                y = trimmed[1],
                width = trimmed[2],
                height = trimmed[3],
                rotation = layer.rotation,
                rotX = layer.rotX,
                rotY = layer.rotY,
                opacity = layer.opacity,
                locked = layer.locked,
                hidden = layer.hidden,
                groupId = layer.groupId,
                uriString = savedPath
            )
        } finally {
            if (outBmp != null && outBmp !== rawBmp && !outBmp.isRecycled) outBmp.recycle()
            if (!rawBmp.isRecycled) rawBmp.recycle()
        }
    }
}
