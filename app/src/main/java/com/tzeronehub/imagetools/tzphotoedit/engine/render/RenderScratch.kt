package com.tzeronehub.imagetools.tzphotoedit.engine.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Camera
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.text.TextPaint
import android.util.LruCache
import com.tzeronehub.imagetools.tzphotoedit.engine.BlurEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzeronehub.imagetools.tzphotoedit.engine.ThreeDMeshBuilder
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.GradientFill
import com.tzeronehub.imagetools.tzphotoedit.model.GradientStop
import com.tzeronehub.imagetools.tzphotoedit.model.ShadowConfig
import com.tzeronehub.imagetools.tzphotoedit.model.StrokeConfig
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal class RenderScratch {
    val camera = Camera()
    val matrix3D = Matrix()
    val matrixPersp = Matrix()
    val matrixShader = Matrix()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val auxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    val auxTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    val path = Path()
    val auxPath = Path()
    val vectorTextPath = Path()
    val tempVectorRunPath = Path()
    val rect = Rect()
    val rectF = RectF()
    val auxRectF = RectF()
    val srcPts = FloatArray(8)
    val dstPts = FloatArray(8)
    val radii8 = FloatArray(8)
    val clearXfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    val srcAtopXfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    val srcInXfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
    val dstInXfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    val dstOutXfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    var cachedVignetteShader: RadialGradient? = null
    var cachedVignetteKey: String = ""
    var cachedStripeShader: BitmapShader? = null
    var cachedStripeBmp: Bitmap? = null
    var cachedNoiseShader: BitmapShader? = null
    var cachedNoiseBmp: Bitmap? = null
    var fallbackNoiseShader: BitmapShader? = null
    val texShaderMap = HashMap<Int, BitmapShader>(4)
}

internal data class TextFallbackRun(
    val text: String,
    val x: Float,
    val y: Float
)

internal data class TextVectorGeometry(
    val vectorPath: Path,
    val bounds: RectF,
    val fallbackRuns: List<TextFallbackRun>
)

internal data class CachedLayerBitmap(
    val normalizedLayer: CanvasLayer,
    val bmp: Bitmap,
    val worldLeft: Float,
    val worldTop: Float,
    val worldW: Float,
    val worldH: Float,
    val isInteractivePreview: Boolean = false
)

internal data class LayerSilhouette(
    val alphaBmp: Bitmap,
    val key: String,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val halfW: Float,
    val halfH: Float,
    val defaultSeedColor: Int
)

internal data class Cached3DRender(
    val bmp: Bitmap,
    val worldLeft: Float,
    val worldTop: Float,
    val worldWidth: Float,
    val worldHeight: Float,
    val isInteractivePreview: Boolean
)

internal data class CachedFrontSurface(
    val bmp: Bitmap,
    val texLeft: Float,
    val texTop: Float,
    val texW: Float,
    val texH: Float,
    val contours: List<ThreeDMeshBuilder.ContourLoop>,
    val sideColor: Int,
    val isInteractivePreview: Boolean
)

internal object RenderPools {
    private val maxCacheKb = ((Runtime.getRuntime().maxMemory() / 1024L) * 2L / 5L).toInt().coerceIn(40960, 327680)
    val bitmapCache = object : LruCache<String, Bitmap>(maxCacheKb) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            if (value.isRecycled) 1 else (value.byteCount / 1024).coerceAtLeast(1)
    }

    val maxLayerCacheKb = ((Runtime.getRuntime().maxMemory() / 1024L) / 6L).toInt().coerceIn(20480, 73728)
    val layerRenderCache = object : LruCache<String, CachedLayerBitmap>(maxLayerCacheKb) {
        override fun sizeOf(key: String, value: CachedLayerBitmap): Int =
            if (value.bmp.isRecycled) 1 else (value.bmp.byteCount / 1024).coerceAtLeast(1)
    }

    val chromaCache = object : LruCache<String, Bitmap>(24576) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            if (value.isRecycled) 1 else (value.byteCount / 1024).coerceAtLeast(1)
    }
    val drawingLayerCache = object : LruCache<String, Bitmap>(24576) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            if (value.isRecycled) 1 else (value.byteCount / 1024).coerceAtLeast(1)
    }
    val vectorTextCache = LruCache<String, TextVectorGeometry>(96)
    val contourMaskCache = object : LruCache<String, Bitmap>(40960) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            if (value.isRecycled) 1 else (value.byteCount / 1024).coerceAtLeast(1)
    }
    val extrudedOriginCache = object : LruCache<String, Pair<Int, Int>>(192) {}
    val dominantColorCache = LruCache<Int, Int>(96)
    val bgBlurCache = object : LruCache<String, Bitmap>(40960) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            if (value.isRecycled) 1 else (value.byteCount / 1024).coerceAtLeast(1)
    }
    val threeDRenderCache = object : LruCache<String, Cached3DRender>(40960) {
        override fun sizeOf(key: String, value: Cached3DRender): Int =
            if (value.bmp.isRecycled) 1 else (value.bmp.byteCount / 1024).coerceAtLeast(1)
    }
    val threeDFrontCache = object : LruCache<String, CachedFrontSurface>(24576) {
        override fun sizeOf(key: String, value: CachedFrontSurface): Int =
            if (value.bmp.isRecycled) 1 else (value.bmp.byteCount / 1024).coerceAtLeast(1)
    }
    val glMeshCache = LruCache<String, ThreeDMeshBuilder.MeshBuffers>(64)

    /** Set on the export thread during exportArtboardToBitmap so sub-renderers use full target resolution. */
    val exportRenderMaxDim = ThreadLocal<Int>()
    val exportZoomScale = ThreadLocal<Float>()
    val displayZoomScale = ThreadLocal<Float>()
    val usedAsyncFallback = ThreadLocal<Boolean>()

    fun effectiveRenderZoom(): Float {
        val exportDim = exportRenderMaxDim.get() ?: 0
        return if (exportDim > 0) {
            (exportZoomScale.get() ?: 1f).coerceIn(1f, 8f)
        } else {
            (displayZoomScale.get() ?: 1f).coerceIn(1f, 4f)
        }
    }

    private val scratchHolder = ThreadLocal.withInitial { RenderScratch() }
    fun scratch(): RenderScratch = scratchHolder.get()!!

    fun shaderForTexture(sc: RenderScratch, bmp: Bitmap): BitmapShader {
        val genId = bmp.generationId
        sc.texShaderMap[genId]?.let { return it }
        if (sc.texShaderMap.size >= 8) {
            sc.texShaderMap.clear()
        }
        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also {
            sc.texShaderMap[genId] = it
        }
    }

    fun clearAll() {
        bitmapCache.evictAll()
        layerRenderCache.evictAll()
        chromaCache.evictAll()
        drawingLayerCache.evictAll()
        vectorTextCache.evictAll()
        contourMaskCache.evictAll()
        extrudedOriginCache.evictAll()
        dominantColorCache.evictAll()
        bgBlurCache.evictAll()
        threeDRenderCache.evictAll()
        threeDFrontCache.evictAll()
        glMeshCache.evictAll()
        BlurEngine.clearCache()
        Native3DGlRenderer.release()
    }

    @Suppress("DEPRECATION")
    fun trimMemory(level: Int) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            layerRenderCache.evictAll()
            chromaCache.evictAll()
            drawingLayerCache.evictAll()
            vectorTextCache.trimToSize(24)
            contourMaskCache.trimToSize(4096)
            extrudedOriginCache.trimToSize(64)
            dominantColorCache.evictAll()
            bgBlurCache.evictAll()
            threeDRenderCache.evictAll()
            threeDFrontCache.evictAll()
            glMeshCache.evictAll()
        } else {
            layerRenderCache.trimToSize(maxLayerCacheKb / 2)
            threeDRenderCache.trimToSize(12288)
            threeDFrontCache.trimToSize(8192)
        }
    }

    fun openUriStream(context: Context, uriString: String): java.io.InputStream? {
        return when {
            uriString.startsWith("asset://") -> context.assets.open(uriString.removePrefix("asset://"))
            uriString.startsWith("/") -> java.io.FileInputStream(uriString)
            else -> context.contentResolver.openInputStream(Uri.parse(uriString))
        }
    }

    fun calculateInSampleSize(rawW: Int, rawH: Int, maxDim: Int = 2048): Int =
        MultiSelectAndArtboardMath.calculateInSampleSize(rawW, rawH, maxDim)

    fun loadBitmap(context: Context, uriString: String): Bitmap? {
        if (uriString.isBlank()) return null
        val exportDim = exportRenderMaxDim.get() ?: 0
        if (exportDim > 0) {
            return loadCachedHighResBitmap(context, uriString, exportDim.coerceIn(2048, 8192))
        }
        bitmapCache.get(uriString)?.let { if (!it.isRecycled) return it }
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openUriStream(context, uriString)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val caps = intArrayOf(8192, 6144, 4608, 3072, 2048, 1280)
            var trimmedOnce = false
            for (cap in caps) {
                val sample = if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    calculateInSampleSize(bounds.outWidth, bounds.outHeight, cap)
                } else 1
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inSampleSize = sample
                }
                for (attempt in 0..1) {
                    try {
                        val bmp = openUriStream(context, uriString)?.use { input ->
                            BitmapFactory.decodeStream(input, null, opts)
                        }
                        if (bmp != null) {
                            runCatching { bmp.setHasMipMap(true) }
                            val prev = bitmapCache.get(uriString)
                            if (prev == null || prev.isRecycled || (bmp.width >= prev.width && bmp.height >= prev.height)) {
                                bitmapCache.put(uriString, bmp)
                            }
                            return@runCatching bmp
                        }
                        break
                    } catch (_: OutOfMemoryError) {
                        if (!trimmedOnce) {
                            trimmedOnce = true
                            trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                            System.gc()
                        } else {
                            break
                        }
                    }
                }
            }
            null
        }.getOrNull()
    }

    fun loadCachedHighResBitmap(context: Context, uriString: String, maxDim: Int = 4096): Bitmap? {
        if (uriString.isBlank()) return null
        val targetCap = maxDim.coerceIn(512, 8192)
        val hrKey = "$uriString|hr$targetCap"
        bitmapCache.get(hrKey)?.let { if (!it.isRecycled) return it }
        val base = bitmapCache.get(uriString)?.takeIf { !it.isRecycled }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { openUriStream(context, uriString)?.use { BitmapFactory.decodeStream(it, null, bounds) } }
        if (base != null && bounds.outWidth > 0 && bounds.outHeight > 0) {
            val expectedSample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, targetCap)
            val expectedW = (bounds.outWidth / expectedSample).coerceAtLeast(1)
            val expectedH = (bounds.outHeight / expectedSample).coerceAtLeast(1)
            if (base.width >= expectedW && base.height >= expectedH) {
                return base
            }
        } else if (base != null && (base.width >= targetCap || base.height >= targetCap)) {
            return base
        }
        val decoded = loadHighResBitmap(context, uriString, targetCap)
        if (decoded != null && !decoded.isRecycled) {
            runCatching { decoded.setHasMipMap(true) }
            val exportDim = exportRenderMaxDim.get() ?: 0
            if (exportDim >= 3072) {
                // During large exports, update main uriString slot only if higher-res, avoiding duplicate 8K+base cache pressure
                if (base == null || (decoded.width >= base.width && decoded.height >= base.height)) {
                    bitmapCache.put(uriString, decoded)
                } else {
                    bitmapCache.put(hrKey, decoded)
                }
            } else {
                bitmapCache.put(hrKey, decoded)
                if (base == null || (decoded.width > base.width && decoded.height > base.height)) {
                    bitmapCache.put(uriString, decoded)
                }
            }
            return decoded
        }
        return base
    }

    fun loadHighResBitmap(context: Context, uriString: String, maxDim: Int = 4096): Bitmap? {
        if (uriString.isBlank()) return null
        val targetCap = maxDim.coerceIn(512, 8192)
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openUriStream(context, uriString)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val caps = intArrayOf(targetCap, 6144, 4608, 4096, 3072, 2048, 1280)
                .filter { it <= targetCap }
                .distinct()
            var trimmedOnce = false
            for (cap in caps) {
                val sample = if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    calculateInSampleSize(bounds.outWidth, bounds.outHeight, cap)
                } else 1
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inSampleSize = sample
                }
                for (attempt in 0..1) {
                    try {
                        val bmp = openUriStream(context, uriString)?.use { input ->
                            BitmapFactory.decodeStream(input, null, opts)
                        }
                        if (bmp != null) {
                            runCatching { bmp.setHasMipMap(true) }
                            return@runCatching bmp
                        }
                        break
                    } catch (_: OutOfMemoryError) {
                        if (!trimmedOnce) {
                            trimmedOnce = true
                            trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                            System.gc()
                        } else {
                            break
                        }
                    }
                }
            }
            null
        }.getOrNull()
    }

    fun applyChromaKey(
        src: Bitmap,
        targetColor: Int,
        tolerancePct: Int,
        smoothEdgesPct: Int = 0,
        additionalColors: List<Int> = emptyList(),
        maxWorkDim: Int = 1440
    ): Bitmap {
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return src
        val targetColors = ChromaKeyMath.buildTargetColorArray(targetColor, additionalColors)
        val tol = tolerancePct.coerceIn(1, 100)
        val smooth = smoothEdgesPct.coerceIn(0, 100)

        var cap = maxWorkDim.coerceIn(512, 8192)
        for (attempt in 0..2) {
            var sampled: Bitmap? = null
            try {
                sampled = if (src.width > cap || src.height > cap) {
                    val ratio = min(cap.toFloat() / src.width, cap.toFloat() / src.height)
                    Bitmap.createScaledBitmap(
                        src,
                        (src.width * ratio).toInt().coerceAtLeast(1),
                        (src.height * ratio).toInt().coerceAtLeast(1),
                        true
                    )
                } else {
                    src
                }
                val w = sampled.width.coerceAtLeast(1)
                val h = sampled.height.coerceAtLeast(1)
                val pixels = IntArray(w * h)
                sampled.getPixels(pixels, 0, w, 0, 0, w, h)
                if (sampled !== src && !sampled.isRecycled) {
                    sampled.recycle()
                }
                sampled = null
                for (i in pixels.indices) {
                    pixels[i] = ChromaKeyMath.processPixel(pixels[i], targetColors, tol, smooth)
                }
                val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                out.setPixels(pixels, 0, w, 0, 0, w, h)
                return out
            } catch (_: OutOfMemoryError) {
                if (sampled != null && sampled !== src && !sampled.isRecycled) {
                    sampled.recycle()
                }
                trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                System.gc()
                cap = (cap / 2).coerceAtLeast(384)
            }
        }
        return src
    }

    fun buildColorMatrixFilter(brightness: Int, contrast: Int, saturation: Int, hue: Int): ColorMatrixColorFilter? {
        if (brightness == 0 && contrast == 0 && saturation == 0 && hue == 0) return null
        val cm = ColorMatrix()

        if (saturation != 0) {
            val satMat = ColorMatrix()
            satMat.setSaturation((1f + saturation / 100f).coerceIn(0f, 3f))
            cm.postConcat(satMat)
        }

        if (contrast != 0 || brightness != 0) {
            val c = (1f + contrast / 100f).coerceIn(0.2f, 3f)
            val b = brightness * 2.55f
            val translate = (-0.5f * c + 0.5f) * 255f + b
            val cbMat = ColorMatrix(
                floatArrayOf(
                    c, 0f, 0f, 0f, translate,
                    0f, c, 0f, 0f, translate,
                    0f, 0f, c, 0f, translate,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            cm.postConcat(cbMat)
        }

        if (hue != 0) {
            val rad = hue * PI.toFloat() / 180f
            val cosVal = cos(rad)
            val sinVal = sin(rad)
            val lumR = 0.213f
            val lumG = 0.715f
            val lumB = 0.072f
            val hueMat = ColorMatrix(
                floatArrayOf(
                    lumR + cosVal * (1f - lumR) + sinVal * (-lumR), lumG + cosVal * (-lumG) + sinVal * (-lumG), lumB + cosVal * (-lumB) + sinVal * (1f - lumB), 0f, 0f,
                    lumR + cosVal * (-lumR) + sinVal * 0.143f, lumG + cosVal * (1f - lumG) + sinVal * 0.140f, lumB + cosVal * (-lumB) + sinVal * (-0.283f), 0f, 0f,
                    lumR + cosVal * (-lumR) + sinVal * (-(1f - lumR)), lumG + cosVal * (-lumG) + sinVal * lumG, lumB + cosVal * (1f - lumB) + sinVal * lumB, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            cm.postConcat(hueMat)
        }

        return ColorMatrixColorFilter(cm)
    }

    fun shadowPaintColor(shadow: ShadowConfig, layerAlpha: Float): Int {
        val op = (shadow.opacity.coerceIn(0, 100) / 100f) * layerAlpha
        return multiplyAlpha(shadow.color, op)
    }

    fun strokePaintColor(stroke: StrokeConfig, layerAlpha: Float): Int {
        val op = (stroke.opacity.coerceIn(0, 100) / 100f) * layerAlpha
        return multiplyAlpha(stroke.color, op)
    }

    fun multiplyAlpha(color: Int, factor: Float): Int {
        val a = (Color.alpha(color) * factor).toInt().coerceIn(0, 255)
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    fun darkenColor(color: Int, amount: Float): Int {
        val f = (1f - amount).coerceIn(0.15f, 1f)
        return Color.argb(
            Color.alpha(color),
            (Color.red(color) * f).toInt(),
            (Color.green(color) * f).toInt(),
            (Color.blue(color) * f).toInt()
        )
    }

    fun modulateRgbBrightness(color: Int, factor: Float): Int {
        val a = Color.alpha(color)
        val r = (Color.red(color) * factor).roundToInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun darkenGradient(grad: GradientFill, darkenPct: Int): GradientFill {
        val amount = darkenPct / 100f
        return grad.copy(
            stops = grad.stops.map { st ->
                GradientStop(st.offset, darkenColor(st.color, amount))
            }
        )
    }

    fun modulateGradientBrightness(grad: GradientFill, factor: Float): GradientFill {
        if (kotlin.math.abs(factor - 1f) < 0.005f) return grad
        return grad.copy(
            stops = grad.stops.map { st ->
                GradientStop(st.offset, modulateRgbBrightness(st.color, factor))
            }
        )
    }

    fun sampleDominantCenterColor(bmp: Bitmap): Int {
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return Color.DKGRAY
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0L
        val cols = 5
        val rows = 5
        for (ry in 1..rows) {
            val y = ((bmp.height * ry) / (rows + 1)).coerceIn(0, bmp.height - 1)
            for (rx in 1..cols) {
                val x = ((bmp.width * rx) / (cols + 1)).coerceIn(0, bmp.width - 1)
                val px = bmp.getPixel(x, y)
                if (Color.alpha(px) > 64) {
                    sumR += Color.red(px)
                    sumG += Color.green(px)
                    sumB += Color.blue(px)
                    count++
                }
            }
        }
        return if (count == 0L) {
            Color.parseColor("#475569")
        } else {
            Color.rgb((sumR / count).toInt(), (sumG / count).toInt(), (sumB / count).toInt())
        }
    }

    fun getOrSampleDominantColor(bmp: Bitmap): Int {
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return Color.parseColor("#475569")
        val genId = bmp.generationId
        dominantColorCache.get(genId)?.let { return it }
        val sampled = sampleDominantCenterColor(bmp)
        dominantColorCache.put(genId, sampled)
        return sampled
    }

    fun deriveAutoShadowColor(subjectColor: Int): Int {
        val alpha = Color.alpha(subjectColor).coerceAtLeast(220)
        val hsv = FloatArray(3)
        Color.colorToHSV(subjectColor, hsv)
        if (hsv[1] < 0.12f) {
            hsv[0] = 215f
            hsv[1] = 0.22f
            hsv[2] = (hsv[2] * 0.24f).coerceIn(0.10f, 0.24f)
        } else {
            hsv[1] = (hsv[1] * 1.12f).coerceIn(0.22f, 0.85f)
            hsv[2] = (hsv[2] * 0.34f).coerceIn(0.12f, 0.38f)
        }
        return Color.HSVToColor(alpha, hsv)
    }

    fun deriveAutoShadowGradient(grad: GradientFill): GradientFill {
        return grad.copy(
            stops = grad.stops.map { st ->
                GradientStop(st.offset, deriveAutoShadowColor(st.color))
            }
        )
    }
}
