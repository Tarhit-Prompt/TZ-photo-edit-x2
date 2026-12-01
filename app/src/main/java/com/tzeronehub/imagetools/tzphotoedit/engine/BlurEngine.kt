package com.tzeronehub.imagetools.tzphotoedit.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.LruCache
import com.tzeronehub.imagetools.tzphotoedit.model.BlurConfig
import com.tzeronehub.imagetools.tzphotoedit.model.BlurMode
import com.tzeronehub.imagetools.tzphotoedit.model.EmbossConfig
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure math + CPU-safe Photoshop-style Blur & Emboss Height-Map relief engine.
 * Safe across all Android hardware-accelerated Canvas paths with zero deprecated RenderScript dependencies,
 * adaptive OOM-safe downscaling, Fibonacci bokeh sampling, and cached BevelField surface normals.
 */
object BlurEngine {

    private data class BevelField(
        val w: Int,
        val h: Int,
        val bevel: Int,
        val alpha01: FloatArray,
        val nx: FloatArray,
        val ny: FloatArray,
        val nnz: FloatArray,
        val slopeMag: FloatArray,
        val origRgb: IntArray?
    )

    private val blurCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return if (value.isRecycled) 1 else value.allocationByteCount.coerceAtLeast(1)
        }
    }

    private val bevelFieldCache = object : LruCache<String, BevelField>(14 * 1024 * 1024) {
        override fun sizeOf(key: String, value: BevelField): Int {
            val len = value.alpha01.size
            val arraysCount = if (value.origRgb != null) 6 else 5
            return (len * 4 * arraysCount).coerceAtLeast(1024)
        }
    }

    fun clearCache() {
        blurCache.evictAll()
        bevelFieldCache.evictAll()
    }

    /**
     * Generates a normalized 1D Gaussian convolution kernel for unit-tested bell-curve weights.
     */
    fun computeGaussianKernel(radius: Int): FloatArray {
        val r = radius.coerceIn(0, 64)
        if (r == 0) return floatArrayOf(1f)
        val sigma = max(0.8f, r / 2.2f)
        val twoSigmaSq = 2f * sigma * sigma
        val size = r * 2 + 1
        val kernel = FloatArray(size)
        var sum = 0f
        for (i in -r..r) {
            val w = exp(-(i * i) / twoSigmaSq)
            kernel[i + r] = w
            sum += w
        }
        val inv = if (sum > 0f) 1f / sum else 1f
        for (i in kernel.indices) {
            kernel[i] *= inv
        }
        return kernel
    }

    /**
     * Builds disc sample offsets (dx, dy) for circular Bokeh / Lens Blur (preserved for deterministic API & tests).
     */
    fun computeLensDiscOffsets(radius: Int): List<Pair<Int, Int>> {
        val r = radius.coerceIn(1, 24)
        val rSq = r * r
        val out = ArrayList<Pair<Int, Int>>(rSq * 4)
        for (dy in -r..r) {
            for (dx in -r..r) {
                if (dx * dx + dy * dy <= rSq) {
                    out.add(dx to dy)
                }
            }
        }
        return out
    }

    /**
     * Builds golden-angle Fibonacci sunflower disc offsets (dx, dy) capped at [sampleCount] points.
     * Produces smoother, 15x faster Lens Bokeh blur with zero freeze even at max blur radius.
     */
    fun computeFibonacciBokehOffsets(radius: Float, sampleCount: Int = 38): Array<FloatArray> {
        val rMax = radius.coerceIn(0.5f, 36f)
        val count = sampleCount.coerceIn(12, 56)
        val goldenAngle = 2.3999632f
        val xs = FloatArray(count)
        val ys = FloatArray(count)
        xs[0] = 0f
        ys[0] = 0f
        for (i in 1 until count) {
            val frac = sqrt((i + 0.5f) / count.toFloat())
            val theta = i * goldenAngle
            val rad = frac * rMax
            xs[i] = cos(theta) * rad
            ys[i] = sin(theta) * rad
        }
        return arrayOf(xs, ys)
    }

    fun computeEffectiveRadius(radius: Int, scale: Float, maxRadius: Int = 48): Int {
        if (radius <= 0) return 0
        return max(1, (radius * scale).roundToInt()).coerceIn(1, maxRadius)
    }

    fun clampFocal(v: Float): Float = v.coerceIn(0.05f, 0.95f)

    fun adaptiveMaxWorkDim(mode: BlurMode, requestedMaxDim: Int, interactive: Boolean): Int {
        val exportBoost = requestedMaxDim > 1280
        val modeCap = when (mode) {
            BlurMode.LENS -> when {
                exportBoost -> requestedMaxDim.coerceIn(1024, 3072)
                interactive -> 640
                else -> 800
            }
            BlurMode.RADIAL, BlurMode.ZOOM -> when {
                exportBoost -> requestedMaxDim.coerceIn(1280, 4096)
                interactive -> 800
                else -> 960
            }
            BlurMode.NORMAL, BlurMode.GAUSSIAN, BlurMode.BOX -> when {
                exportBoost -> requestedMaxDim.coerceIn(2048, 8192)
                interactive -> 1200
                else -> 1600
            }
        }
        return min(requestedMaxDim.coerceIn(64, 8192), modeCap)
    }

    fun applyBlurCached(
        src: Bitmap,
        config: BlurConfig,
        cacheKeyPrefix: String,
        maxWorkDim: Int = 720
    ): Bitmap {
        if (!config.enabled || config.radius <= 0 || src.isRecycled) return src
        val isExporting = (com.tzeronehub.imagetools.tzphotoedit.engine.render.RenderPools.exportRenderMaxDim.get() ?: 0) > 0
        val interactive = false
        val settledMaxDim = if (isExporting) {
            maxWorkDim.coerceIn(64, 8192)
        } else {
            adaptiveMaxWorkDim(config.mode, maxWorkDim, false)
        }
        val effMaxDim = settledMaxDim

        val settledKey = buildBlurCacheKey(cacheKeyPrefix, src, config, settledMaxDim)
        blurCache.get(settledKey)?.takeIf { !it.isRecycled }?.let { return it }

        val activeKey = if (effMaxDim == settledMaxDim) settledKey else buildBlurCacheKey(cacheKeyPrefix, src, config, effMaxDim)
        blurCache.get(activeKey)?.takeIf { !it.isRecycled }?.let {
            if (!interactive && effMaxDim < settledMaxDim) {
                scheduleAsyncBlur(src, config, settledKey, settledMaxDim)
            }
            return it
        }

        val result = applyBlur(src, config, effMaxDim)
        if (result !== src && !result.isRecycled) {
            blurCache.put(activeKey, result)
        }
        if (!interactive && effMaxDim < settledMaxDim) {
            scheduleAsyncBlur(src, config, settledKey, settledMaxDim)
        }
        return result
    }

    private fun scheduleAsyncBlur(src: Bitmap, config: BlurConfig, cacheKey: String, maxDim: Int) {
        if (src.isRecycled) return
        RenderCacheManager.submitAsyncTask("blur|$cacheKey") {
            if (blurCache.get(cacheKey)?.takeIf { !it.isRecycled } != null) return@submitAsyncTask
            if (src.isRecycled) return@submitAsyncTask
            val hiRes = applyBlur(src, config, maxDim)
            if (hiRes !== src && !hiRes.isRecycled) {
                blurCache.put(cacheKey, hiRes)
            }
        }
    }

    private fun buildBlurCacheKey(prefix: String, src: Bitmap, config: BlurConfig, maxDim: Int): String = buildString(96) {
        append(prefix).append('|')
        append(src.generationId).append('|')
        append(src.width).append('x').append(src.height).append('|')
        append(config.mode.name).append('|')
        append(config.radius).append('|')
        append(config.intensity).append('|')
        append((config.centerX * 100).roundToInt()).append(',')
        append((config.centerY * 100).roundToInt()).append('|')
        append(maxDim)
    }

    fun applyBlur(
        src: Bitmap,
        config: BlurConfig,
        maxWorkDim: Int = 720
    ): Bitmap {
        if (!config.enabled || config.radius <= 0 || src.isRecycled) {
            return src
        }
        val safeCap = maxWorkDim.coerceIn(64, 8192)
        return try {
            applyBlurInternal(src, config, safeCap)
        } catch (_: OutOfMemoryError) {
            clearCache()
            System.gc()
            try {
                applyBlurInternal(src, config, min(256, safeCap / 2).coerceAtLeast(64))
            } catch (_: Throwable) {
                src
            }
        } catch (_: Throwable) {
            src
        }
    }

    private fun applyBlurInternal(
        src: Bitmap,
        config: BlurConfig,
        maxWorkDim: Int
    ): Bitmap {
        val origW = src.width.coerceAtLeast(1)
        val origH = src.height.coerceAtLeast(1)
        val scale = min(1f, maxWorkDim.toFloat() / max(origW, origH).toFloat())
        val workW = max(2, (origW * scale).roundToInt()).coerceAtLeast(2)
        val workH = max(2, (origH * scale).roundToInt()).coerceAtLeast(2)

        val working = createMutableArgbCopy(src, workW, workH) ?: return src
        val pxCount = workW * workH
        val pixels = IntArray(pxCount)
        working.getPixels(pixels, 0, workW, 0, 0, workW, workH)
        val strength = (config.intensity.coerceIn(10, 100) / 100f)
        val safeRadius = config.radius.coerceIn(0, 80)
        val maxBlurRad = if (max(workW, workH) > 1600) 140 else 46
        val effRadius = computeEffectiveRadius(safeRadius, scale * 0.75f, maxRadius = max(2, min(maxBlurRad, max(workW, workH) - 1)))

        val outPixels = when (config.mode) {
            BlurMode.NORMAL -> applyBoxBlurMultiPass(pixels, workW, workH, max(1, (effRadius * 0.65f).roundToInt()), passes = 2)
            BlurMode.GAUSSIAN -> applyBoxBlurMultiPass(pixels, workW, workH, effRadius, passes = 3)
            BlurMode.BOX -> applyBoxBlurMultiPass(pixels, workW, workH, effRadius, passes = 1)
            BlurMode.LENS -> applyLensBokehBlur(pixels, workW, workH, max(1.5f, (effRadius * 0.62f).coerceAtMost(18f)), strength)
            BlurMode.RADIAL -> applyRadialSpinBlur(
                pixels, workW, workH,
                clampFocal(config.centerX) * workW,
                clampFocal(config.centerY) * workH,
                (safeRadius / 100f) * strength
            )
            BlurMode.ZOOM -> applyZoomBlur(
                pixels, workW, workH,
                clampFocal(config.centerX) * workW,
                clampFocal(config.centerY) * workH,
                (safeRadius / 100f) * strength
            )
        }

        val finalPixels = if (strength < 0.99f && (config.mode == BlurMode.NORMAL || config.mode == BlurMode.GAUSSIAN || config.mode == BlurMode.BOX)) {
            blendPixelArrays(pixels, outPixels, strength)
        } else {
            outPixels
        }

        working.setPixels(finalPixels, 0, workW, 0, 0, workW, workH)
        return working
    }

    private fun createMutableArgbCopy(src: Bitmap, workW: Int, workH: Int): Bitmap? {
        if (src.isRecycled) return null
        val origW = src.width.coerceAtLeast(1)
        val origH = src.height.coerceAtLeast(1)
        val scaled = if (workW != origW || workH != origH) {
            Bitmap.createScaledBitmap(src, workW, workH, true)
        } else {
            src.copy(Bitmap.Config.ARGB_8888, true)
        } ?: return null
        if (scaled.config == Bitmap.Config.ARGB_8888 && scaled.isMutable) return scaled
        val cpy = scaled.copy(Bitmap.Config.ARGB_8888, true)
        if (scaled !== src && !scaled.isRecycled) scaled.recycle()
        return cpy
    }

    /**
     * Pure-math O(W*H) separable box blur on normalized float arrays (used for smooth interior bevel heightmaps).
     */
    fun blurFloatArraySeparable(src: FloatArray, w: Int, h: Int, radius: Int, passes: Int = 2): FloatArray {
        if (radius <= 0 || w <= 1 || h <= 1) return src.copyOf()
        val r = radius.coerceIn(1, min(32, max(w, h) - 1))
        val win = (2 * r + 1).toFloat()
        val bufA = src.copyOf()
        val bufB = FloatArray(w * h)

        repeat(passes.coerceIn(1, 3)) {
            for (y in 0 until h) {
                val rowOff = y * w
                var sum = 0f
                for (dx in -r..r) {
                    sum += bufA[rowOff + dx.coerceIn(0, w - 1)]
                }
                for (x in 0 until w) {
                    bufB[rowOff + x] = (sum / win).coerceIn(0f, 1f)
                    val outV = bufA[rowOff + (x - r).coerceIn(0, w - 1)]
                    val inV = bufA[rowOff + (x + r + 1).coerceIn(0, w - 1)]
                    sum += inV - outV
                }
            }
            for (x in 0 until w) {
                var sum = 0f
                for (dy in -r..r) {
                    sum += bufB[dy.coerceIn(0, h - 1) * w + x]
                }
                for (y in 0 until h) {
                    bufA[y * w + x] = (sum / win).coerceIn(0f, 1f)
                    val outV = bufB[(y - r).coerceIn(0, h - 1) * w + x]
                    val inV = bufB[(y + r + 1).coerceIn(0, h - 1) * w + x]
                    sum += inV - outV
                }
            }
        }
        return bufA
    }

    /**
     * Exact 1D squared Euclidean Distance Transform (Felzenszwalb-Huttenlocher, O(n)).
     */
    private fun edt1D(f: FloatArray, d: FloatArray, v: IntArray, z: FloatArray, n: Int) {
        if (n <= 0) return
        var k = 0
        v[0] = 0
        z[0] = -1e12f
        z[1] = 1e12f
        for (q in 1 until n) {
            var s: Float
            while (true) {
                val vk = v[k]
                s = ((f[q] + q * q) - (f[vk] + vk * vk)) / (2f * (q - vk))
                if (s > z[k]) break
                k--
            }
            k++
            v[k] = q
            z[k] = s
            z[k + 1] = 1e12f
        }
        k = 0
        for (q in 0 until n) {
            while (z[k + 1] < q) k++
            val vk = v[k]
            val dx = (q - vk).toFloat()
            d[q] = dx * dx + f[vk]
        }
    }

    /**
     * Separable 3-tap Gaussian [0.25, 0.5, 0.25] pass on normalized float array to remove micro-noise
     * before computing Sobel surface normals.
     */
    private fun smoothFloatArrayGaussian3x3(src: FloatArray, w: Int, h: Int, passes: Int = 2): FloatArray {
        if (w <= 2 || h <= 2) return src.copyOf()
        var cur = src.copyOf()
        var tmp = FloatArray(w * h)
        repeat(passes.coerceIn(1, 4)) {
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    val xm = if (x > 0) x - 1 else 0
                    val xp = if (x + 1 < w) x + 1 else w - 1
                    tmp[row + x] = cur[row + xm] * 0.25f + cur[row + x] * 0.5f + cur[row + xp] * 0.25f
                }
            }
            for (y in 0 until h) {
                val ym = (if (y > 0) y - 1 else 0) * w
                val y0 = y * w
                val yp = (if (y + 1 < h) y + 1 else h - 1) * w
                for (x in 0 until w) {
                    cur[y0 + x] = tmp[ym + x] * 0.25f + tmp[y0 + x] * 0.5f + tmp[yp + x] * 0.25f
                }
            }
        }
        return cur
    }

    /**
     * Builds an isotropic, artifact-free inward bevel height-map from normalized silhouette alpha
     * using exact 2D Felzenszwalb-Huttenlocher Euclidean Distance Transform + Hermite smoothstep profile.
     */
    fun computeBevelHeightMapFromAlpha(alpha01: FloatArray, w: Int, h: Int, bevel: Int): FloatArray {
        val len = w * h
        if (len <= 0 || alpha01.size < len) return FloatArray(0)
        val inf = 1e9f
        val d1 = FloatArray(len)
        val maxLen = max(w, h)
        val fBuf = FloatArray(maxLen)
        val dBuf = FloatArray(maxLen)
        val vBuf = IntArray(maxLen)
        val zBuf = FloatArray(maxLen + 1)

        // Seed exterior (a <= 0.08) with 0, anti-aliased edge subtly seeded for subpixel smoothness
        for (x in 0 until w) {
            for (y in 0 until h) {
                val a = alpha01[y * w + x]
                fBuf[y] = when {
                    a <= 0.08f -> 0f
                    a < 0.94f -> {
                        val sub = a * 0.85f
                        sub * sub
                    }
                    else -> inf
                }
            }
            edt1D(fBuf, dBuf, vBuf, zBuf, h)
            for (y in 0 until h) {
                d1[y * w + x] = dBuf[y]
            }
        }

        val scaleFactor = (min(w, h).coerceAtLeast(24) / 240f).coerceIn(0.65f, 3.2f)
        val maxBevelDist = max(2.2f, bevel.coerceIn(1, 100) * 0.20f * scaleFactor)
        val invMaxDist = 1f / maxBevelDist
        val out = FloatArray(len)

        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) fBuf[x] = d1[rowOff + x]
            edt1D(fBuf, dBuf, vBuf, zBuf, w)
            for (x in 0 until w) {
                val i = rowOff + x
                val a = alpha01[i]
                if (a <= 0.001f) {
                    out[i] = 0f
                } else {
                    val dist = sqrt(max(0f, dBuf[x]))
                    val t = (dist * invMaxDist).coerceIn(0f, 1f)
                    val smooth = t * t * (3f - 2f * t)
                    out[i] = smooth * a
                }
            }
        }
        return out
    }

    private fun extractNormalizedAlpha(bmp: Bitmap): FloatArray {
        val w = bmp.width
        val h = bmp.height
        val out = FloatArray(w * h)
        if (bmp.config == Bitmap.Config.ALPHA_8 && bmp.rowBytes == w) {
            val buf = ByteBuffer.allocate(w * h)
            bmp.copyPixelsToBuffer(buf)
            val bytes = buf.array()
            for (i in out.indices) {
                out[i] = (bytes[i].toInt() and 0xFF) / 255f
            }
            return out
        }
        val argb = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(argb).drawBitmap(bmp, 0f, 0f, Paint().apply { color = Color.WHITE })
        val px = IntArray(w * h)
        argb.getPixels(px, 0, w, 0, 0, w, h)
        if (!argb.isRecycled) argb.recycle()
        for (i in px.indices) {
            out[i] = ((px[i] ushr 24) and 0xFF) / 255f
        }
        return out
    }

    private fun getOrBuildImageBevelField(src: Bitmap, bevel: Int, w: Int, h: Int): BevelField {
        val key = "img_bf|${src.generationId}|$w|$h|$bevel"
        bevelFieldCache.get(key)?.let { return it }

        val work = createMutableArgbCopy(src, w, h) ?: return BevelField(
            w, h, bevel, FloatArray(0), FloatArray(0), FloatArray(0), FloatArray(0), FloatArray(0), null
        )
        val px = IntArray(w * h)
        work.getPixels(px, 0, w, 0, 0, w, h)
        if (work !== src && !work.isRecycled) work.recycle()

        val alpha01 = FloatArray(w * h)
        val lumArr = FloatArray(w * h)
        for (i in px.indices) {
            val c = px[i]
            val a = ((c ushr 24) and 0xFF) / 255f
            alpha01[i] = a
            lumArr[i] = (0.299f * ((c ushr 16) and 0xFF) + 0.587f * ((c ushr 8) and 0xFF) + 0.114f * (c and 0xFF)) / 255f
        }

        val alphaBevel = computeBevelHeightMapFromAlpha(alpha01, w, h, bevel)
        val lumSmooth = smoothFloatArrayGaussian3x3(lumArr, w, h, passes = 2)
        val heightMap = FloatArray(w * h)
        for (i in px.indices) {
            val a = alpha01[i]
            heightMap[i] = if (a <= 0.001f) 0f else (lumSmooth[i] * 0.36f + alphaBevel[i] * 0.64f) * a
        }

        val field = buildNormalField(w, h, bevel, alpha01, heightMap, depthSlopeDivisor = 12f, minSlope = 0.55f, maxSlope = 4.6f, origRgb = px)
        bevelFieldCache.put(key, field)
        return field
    }

    private fun getOrBuildAlphaBevelField(alphaMask: Bitmap, bevel: Int, w: Int, h: Int): BevelField {
        val key = "alp_bf|${alphaMask.generationId}|$w|$h|$bevel"
        bevelFieldCache.get(key)?.let { return it }

        val alpha01 = extractNormalizedAlpha(alphaMask)
        val heightMap = computeBevelHeightMapFromAlpha(alpha01, w, h, bevel)
        val field = buildNormalField(w, h, bevel, alpha01, heightMap, depthSlopeDivisor = 8.5f, minSlope = 0.75f, maxSlope = 5.8f, origRgb = null)
        bevelFieldCache.put(key, field)
        return field
    }

    private fun buildNormalField(
        w: Int,
        h: Int,
        bevel: Int,
        alpha01: FloatArray,
        heightMap: FloatArray,
        depthSlopeDivisor: Float,
        minSlope: Float,
        maxSlope: Float,
        origRgb: IntArray?
    ): BevelField {
        val len = w * h
        val nxArr = FloatArray(len)
        val nyArr = FloatArray(len)
        val nnzArr = FloatArray(len)
        val slopeMagArr = FloatArray(len)
        val depthSlope = (bevel / depthSlopeDivisor).coerceIn(minSlope, maxSlope)

        // Isotropic 3x3 Sobel gradient operator prevents double-edge ghosting & staircase banding
        for (y in 0 until h) {
            val yUp = if (y > 0) y - 1 else 0
            val yDn = if (y + 1 < h) y + 1 else h - 1
            val rowUp = yUp * w
            val row0 = y * w
            val rowDn = yDn * w
            for (x in 0 until w) {
                val i = row0 + x
                if (alpha01[i] <= 0.001f) continue
                val xLt = if (x > 0) x - 1 else 0
                val xRt = if (x + 1 < w) x + 1 else w - 1

                val tl = heightMap[rowUp + xLt]
                val tc = heightMap[rowUp + x]
                val tr = heightMap[rowUp + xRt]
                val ml = heightMap[row0 + xLt]
                val mr = heightMap[row0 + xRt]
                val bl = heightMap[rowDn + xLt]
                val bc = heightMap[rowDn + x]
                val br = heightMap[rowDn + xRt]

                val gx = ((tr + 2f * mr + br) - (tl + 2f * ml + bl)) * 0.125f * depthSlope
                val gy = ((bl + 2f * bc + br) - (tl + 2f * tc + tr)) * 0.125f * depthSlope
                val nx = -gx
                val ny = -gy
                val invLen = 1f / sqrt(nx * nx + ny * ny + 1f)
                val fnx = nx * invLen
                val fny = ny * invLen
                nxArr[i] = fnx
                nyArr[i] = fny
                nnzArr[i] = invLen
                slopeMagArr[i] = sqrt(fnx * fnx + fny * fny)
            }
        }
        return BevelField(w, h, bevel, alpha01, nxArr, nyArr, nnzArr, slopeMagArr, origRgb)
    }

    /**
     * Generates a tactile Photoshop-style height-map emboss relief bitmap for any ImageLayer.
     * Uses cached BevelField surface normals so spinning Light Angle / intensity sliders is near-instant.
     */
    fun applyImageEmbossCached(
        src: Bitmap,
        emboss: EmbossConfig,
        cacheKeyPrefix: String,
        maxWorkDim: Int = 1440
    ): Bitmap {
        if (!emboss.enabled || src.isRecycled) return src
        val interactive = false
        val settledCap = maxWorkDim.coerceIn(64, 8192)
        val capDim = settledCap

        val settledKey = buildEmbossKey("img_emb", cacheKeyPrefix, src, emboss, settledCap)
        blurCache.get(settledKey)?.takeIf { !it.isRecycled }?.let { return it }

        val activeKey = if (capDim == settledCap) settledKey else buildEmbossKey("img_emb", cacheKeyPrefix, src, emboss, capDim)
        blurCache.get(activeKey)?.takeIf { !it.isRecycled }?.let {
            if (!interactive && capDim < settledCap) {
                scheduleAsyncImageEmboss(src, emboss, settledKey, settledCap)
            }
            return it
        }

        val outBmp = runCatching {
            renderImageEmbossWithField(src, emboss, capDim)
        }.getOrElse { src }
        if (outBmp !== src && !outBmp.isRecycled) {
            blurCache.put(activeKey, outBmp)
        }
        if (!interactive && capDim < settledCap) {
            scheduleAsyncImageEmboss(src, emboss, settledKey, settledCap)
        }
        return outBmp
    }

    private fun scheduleAsyncImageEmboss(src: Bitmap, emboss: EmbossConfig, settledKey: String, capDim: Int) {
        if (src.isRecycled) return
        RenderCacheManager.submitAsyncTask("emb|$settledKey") {
            if (blurCache.get(settledKey)?.takeIf { !it.isRecycled } != null || src.isRecycled) return@submitAsyncTask
            val hi = renderImageEmbossWithField(src, emboss, capDim)
            if (hi !== src && !hi.isRecycled) {
                blurCache.put(settledKey, hi)
            }
        }
    }

    private fun renderImageEmbossWithField(src: Bitmap, emboss: EmbossConfig, maxWorkDim: Int): Bitmap {
        val origW = src.width.coerceAtLeast(1)
        val origH = src.height.coerceAtLeast(1)
        val scale = min(1f, maxWorkDim.toFloat() / max(origW, origH).toFloat())
        val w = max(3, (origW * scale).roundToInt())
        val h = max(3, (origH * scale).roundToInt())

        val field = getOrBuildImageBevelField(src, emboss.bevel, w, h)
        val px = field.origRgb ?: return src
        if (px.isEmpty()) return src

        val rad = emboss.lightAngle * (PI.toFloat() / 180f)
        val lx = cos(rad)
        val ly = sin(rad)
        val lz = 0.52f
        val lLen = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(0.001f)
        val nlx = lx / lLen
        val nly = ly / lLen
        val nlz = lz / lLen

        val hx = nlx
        val hy = nly
        val hz = nlz + 1f
        val hLen = sqrt(hx * hx + hy * hy + hz * hz).coerceAtLeast(0.001f)
        val nhx = hx / hLen
        val nhy = hy / hLen
        val nhz = hz / hLen

        val strength = (emboss.intensity.coerceIn(0, 100) / 100f)
        val ambientBase = 0.35f + (emboss.ambient.coerceIn(0, 100) / 100f) * 0.55f
        val specPower = 4f + (emboss.hardness.coerceIn(0, 100) / 100f) * 28f
        val specGain = if (emboss.simulateLighting) 0.48f * strength else 0.22f * strength

        val out = IntArray(w * h)
        val nxArr = field.nx
        val nyArr = field.ny
        val nnzArr = field.nnz

        for (y in 0 until h) {
            val rowOff = y * w
            val normY = (y.toFloat() / max(1, h - 1)) - 0.5f
            for (x in 0 until w) {
                val i = rowOff + x
                val c = px[i]
                val a = (c ushr 24) and 0xFF
                if (a == 0) {
                    out[i] = 0
                    continue
                }
                val nx = nxArr[i]
                val ny = nyArr[i]
                val nnz = nnzArr[i]

                val diffuse = (nx * nlx + ny * nly + nnz * nlz).coerceIn(-0.4f, 1.35f)
                val nDotH = (nx * nhx + ny * nhy + nnz * nhz).coerceIn(0f, 1f)
                val spec = nDotH.pow(specPower) * specGain

                val simDirLight = if (emboss.simulateLighting) {
                    val normX = (x.toFloat() / max(1, w - 1)) - 0.5f
                    1f + ((normX * nlx + normY * nly) * 0.28f * strength)
                } else 1f

                val totalLight = ((ambientBase + (diffuse - 0.35f) * strength * 1.15f) * simDirLight).coerceIn(0.2f, 1.75f)
                val cr = (c ushr 16) and 0xFF
                val cg = (c ushr 8) and 0xFF
                val cb = c and 0xFF

                val specAdd = spec * 255f
                val nr = (cr * totalLight + specAdd).roundToInt().coerceIn(0, 255)
                val ng = (cg * totalLight + specAdd).roundToInt().coerceIn(0, 255)
                val nb = (cb * totalLight + specAdd).roundToInt().coerceIn(0, 255)
                out[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, w, 0, 0, w, h)
        return bmp
    }

    /**
     * Generates a crisp interior 3D bevel highlight/shadow relief overlay bitmap from an alpha silhouette
     * (TextLayer or ShapeLayer). Reuses cached BevelField surface normals for ultra-fast light angle drags.
     */
    fun applyAlphaBevelReliefCached(
        alphaMask: Bitmap,
        emboss: EmbossConfig,
        cacheKeyPrefix: String
    ): Bitmap {
        val w = alphaMask.width.coerceAtLeast(3)
        val h = alphaMask.height.coerceAtLeast(3)
        val key = buildEmbossKey("alpha_bev", cacheKeyPrefix, alphaMask, emboss, w)
        blurCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        return try {
            val field = getOrBuildAlphaBevelField(alphaMask, emboss.bevel, w, h)
            val rad = emboss.lightAngle * (PI.toFloat() / 180f)
            val lx = cos(rad)
            val ly = sin(rad)
            val lz = 0.56f
            val lLen = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(0.001f)
            val nlx = lx / lLen
            val nly = ly / lLen
            val nlz = lz / lLen

            val hx = nlx
            val hy = nly
            val hz = nlz + 1f
            val hLen = sqrt(hx * hx + hy * hy + hz * hz).coerceAtLeast(0.001f)
            val nhx = hx / hLen
            val nhy = hy / hLen
            val nhz = hz / hLen

            val strength = (emboss.intensity.coerceIn(0, 100) / 100f)
            val ambFill = (emboss.ambient.coerceIn(0, 100) / 100f)
            val shadowSuppress = 1f - ambFill * 0.62f
            val specPower = 4f + (emboss.hardness.coerceIn(0, 100) / 100f) * 26f
            val specGain = (0.35f + (emboss.hardness.coerceIn(0, 100) / 100f) * 0.55f) * strength
            val baseAmbientDiff = nlz

            val out = IntArray(w * h)
            val alpha01 = field.alpha01
            val nxArr = field.nx
            val nyArr = field.ny
            val nnzArr = field.nnz
            val slopeArr = field.slopeMag

            for (y in 0 until h) {
                val rowOff = y * w
                val normY = (y.toFloat() / max(1, h - 1)) - 0.5f
                for (x in 0 until w) {
                    val i = rowOff + x
                    val a = alpha01[i]
                    if (a <= 0.01f) {
                        out[i] = 0
                        continue
                    }
                    val nx = nxArr[i]
                    val ny = nyArr[i]
                    val nnz = nnzArr[i]
                    val slopeMag = slopeArr[i]

                    val diffuseDelta = ((nx * nlx + ny * nly + nnz * nlz) - baseAmbientDiff) * strength * 1.45f
                    val nDotH = (nx * nhx + ny * nhy + nnz * nhz).coerceIn(0f, 1f)
                    val spec = if (slopeMag > 0.03f) nDotH.pow(specPower) * specGain * min(1f, slopeMag * 3.5f) else 0f

                    val dirSweep = if (emboss.simulateLighting) {
                        val normX = (x.toFloat() / max(1, w - 1)) - 0.5f
                        (normX * nlx + normY * nly) * 0.35f * strength
                    } else 0f

                    val net = diffuseDelta + spec + dirSweep
                    if (net > 0.002f) {
                        val alphaOut = (net * 235f * a).roundToInt().coerceIn(0, 238)
                        out[i] = (alphaOut shl 24) or 0x00FFFFFF
                    } else if (net < -0.002f) {
                        val alphaOut = (-net * shadowSuppress * 230f * a).roundToInt().coerceIn(0, 225)
                        out[i] = (alphaOut shl 24)
                    } else {
                        out[i] = 0
                    }
                }
            }

            val reliefBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            reliefBmp.setPixels(out, 0, w, 0, 0, w, h)
            blurCache.put(key, reliefBmp)
            reliefBmp
        } catch (_: OutOfMemoryError) {
            clearCache()
            alphaMask
        }
    }

    private fun buildEmbossKey(tag: String, prefix: String, src: Bitmap, emboss: EmbossConfig, capDim: Int): String = buildString(96) {
        append(tag).append('|').append(prefix).append('|')
        append(src.generationId).append('|')
        append(src.width).append('x').append(src.height).append('|')
        append(emboss.lightAngle).append('|')
        append(emboss.intensity).append('|')
        append(emboss.ambient).append('|')
        append(emboss.hardness).append('|')
        append(emboss.bevel).append('|')
        append(if (emboss.simulateLighting) 1 else 0).append('|')
        append(capDim)
    }

    private fun blendPixelArrays(a: IntArray, b: IntArray, t: Float): IntArray {
        val inv = 1f - t
        val out = IntArray(a.size)
        for (i in a.indices) {
            val c1 = a[i]
            val c2 = b[i]
            val na = (((c1 ushr 24) and 0xFF) * inv + ((c2 ushr 24) and 0xFF) * t).roundToInt().coerceIn(0, 255)
            val nr = (((c1 ushr 16) and 0xFF) * inv + ((c2 ushr 16) and 0xFF) * t).roundToInt().coerceIn(0, 255)
            val ng = (((c1 ushr 8) and 0xFF) * inv + ((c2 ushr 8) and 0xFF) * t).roundToInt().coerceIn(0, 255)
            val nb = ((c1 and 0xFF) * inv + (c2 and 0xFF) * t).roundToInt().coerceIn(0, 255)
            out[i] = (na shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        return out
    }

    /**
     * Premultiplied-alpha O(W*H) separable sliding-window box blur (1 pass = Box, 2 = Normal, 3 = Gaussian).
     */
    private fun applyBoxBlurMultiPass(src: IntArray, w: Int, h: Int, radius: Int, passes: Int): IntArray {
        if (radius <= 0 || w <= 1 || h <= 1) return src.copyOf()
        val r = radius.coerceIn(1, min(64, max(w, h) - 1))
        val win = 2 * r + 1
        val bufA = src.copyOf()
        val bufB = IntArray(w * h)

        repeat(passes.coerceIn(1, 3)) {
            for (y in 0 until h) {
                val rowOff = y * w
                var sumA = 0L
                var sumR = 0L
                var sumG = 0L
                var sumB = 0L
                for (dx in -r..r) {
                    val c = bufA[rowOff + dx.coerceIn(0, w - 1)]
                    val a = (c ushr 24) and 0xFF
                    sumA += a
                    sumR += ((c ushr 16) and 0xFF) * a
                    sumG += ((c ushr 8) and 0xFF) * a
                    sumB += (c and 0xFF) * a
                }
                for (x in 0 until w) {
                    val avgA = (sumA / win).toInt().coerceIn(0, 255)
                    bufB[rowOff + x] = if (avgA == 0 || sumA == 0L) {
                        0
                    } else {
                        val nr = (sumR / sumA).toInt().coerceIn(0, 255)
                        val ng = (sumG / sumA).toInt().coerceIn(0, 255)
                        val nb = (sumB / sumA).toInt().coerceIn(0, 255)
                        (avgA shl 24) or (nr shl 16) or (ng shl 8) or nb
                    }
                    val outC = bufA[rowOff + (x - r).coerceIn(0, w - 1)]
                    val inC = bufA[rowOff + (x + r + 1).coerceIn(0, w - 1)]
                    val outA = (outC ushr 24) and 0xFF
                    val inA = (inC ushr 24) and 0xFF
                    sumA += inA - outA
                    sumR += ((inC ushr 16) and 0xFF) * inA - ((outC ushr 16) and 0xFF) * outA
                    sumG += ((inC ushr 8) and 0xFF) * inA - ((outC ushr 8) and 0xFF) * outA
                    sumB += (inC and 0xFF) * inA - (outC and 0xFF) * outA
                }
            }

            for (x in 0 until w) {
                var sumA = 0L
                var sumR = 0L
                var sumG = 0L
                var sumB = 0L
                for (dy in -r..r) {
                    val c = bufB[dy.coerceIn(0, h - 1) * w + x]
                    val a = (c ushr 24) and 0xFF
                    sumA += a
                    sumR += ((c ushr 16) and 0xFF) * a
                    sumG += ((c ushr 8) and 0xFF) * a
                    sumB += (c and 0xFF) * a
                }
                for (y in 0 until h) {
                    val avgA = (sumA / win).toInt().coerceIn(0, 255)
                    bufA[y * w + x] = if (avgA == 0 || sumA == 0L) {
                        0
                    } else {
                        val nr = (sumR / sumA).toInt().coerceIn(0, 255)
                        val ng = (sumG / sumA).toInt().coerceIn(0, 255)
                        val nb = (sumB / sumA).toInt().coerceIn(0, 255)
                        (avgA shl 24) or (nr shl 16) or (ng shl 8) or nb
                    }
                    val outC = bufB[(y - r).coerceIn(0, h - 1) * w + x]
                    val inC = bufB[(y + r + 1).coerceIn(0, h - 1) * w + x]
                    val outA = (outC ushr 24) and 0xFF
                    val inA = (inC ushr 24) and 0xFF
                    sumA += inA - outA
                    sumR += ((inC ushr 16) and 0xFF) * inA - ((outC ushr 16) and 0xFF) * outA
                    sumG += ((inC ushr 8) and 0xFF) * inA - ((outC ushr 8) and 0xFF) * outA
                    sumB += (inC and 0xFF) * inA - (outC and 0xFF) * outA
                }
            }
        }
        return bufA
    }

    /**
     * Circular aperture Bokeh / Lens blur using Fibonacci sunflower sampling (<= 40 taps).
     * Eliminates the 617-tap freeze/crash when blur is maximized while preserving specular highlight discs.
     */
    private fun applyLensBokehBlur(src: IntArray, w: Int, h: Int, radius: Float, strength: Float): IntArray {
        val sampleCount = 40
        val disc = computeFibonacciBokehOffsets(radius, sampleCount)
        val dxs = disc[0]
        val dys = disc[1]
        val dxInt = IntArray(sampleCount) { dxs[it].roundToInt() }
        val dyInt = IntArray(sampleCount) { dys[it].roundToInt() }
        val out = IntArray(w * h)
        val highlightPow = 1f + strength * 2.1f
        val invSamples = 1f / sampleCount.toFloat()

        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) {
                var sumW = 0f
                var sumA = 0f
                var sumR = 0f
                var sumG = 0f
                var sumB = 0f
                for (s in 0 until sampleCount) {
                    val sx = (x + dxInt[s]).coerceIn(0, w - 1)
                    val sy = (y + dyInt[s]).coerceIn(0, h - 1)
                    val c = src[sy * w + sx]
                    val a = ((c ushr 24) and 0xFF) / 255f
                    if (a <= 0.001f) continue
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                    val bokehW = (0.55f + lum.pow(highlightPow) * 1.9f) * a
                    sumW += bokehW
                    sumA += a * bokehW
                    sumR += r * bokehW
                    sumG += g * bokehW
                    sumB += b * bokehW
                }
                if (sumW <= 0.001f) {
                    out[rowOff + x] = 0
                } else {
                    val na = ((sumA * invSamples) * 255f).roundToInt().coerceIn(0, 255)
                    val origA = (src[rowOff + x] ushr 24) and 0xFF
                    val finalA = max(na, (origA * 0.4f).roundToInt()).coerceIn(0, 255)
                    val nr = (sumR / sumW).roundToInt().coerceIn(0, 255)
                    val ng = (sumG / sumW).roundToInt().coerceIn(0, 255)
                    val nb = (sumB / sumW).roundToInt().coerceIn(0, 255)
                    out[rowOff + x] = (finalA shl 24) or (nr shl 16) or (ng shl 8) or nb
                }
            }
        }
        return out
    }

    private fun sampleBilinearPremul(
        src: IntArray,
        w: Int,
        h: Int,
        fx: Float,
        fy: Float,
        outSample: FloatArray
    ) {
        val cx = fx.coerceIn(0f, (w - 1).toFloat())
        val cy = fy.coerceIn(0f, (h - 1).toFloat())
        val x0 = floor(cx).toInt().coerceIn(0, w - 1)
        val y0 = floor(cy).toInt().coerceIn(0, h - 1)
        val x1 = (x0 + 1).coerceAtMost(w - 1)
        val y1 = (y0 + 1).coerceAtMost(h - 1)
        val tx = cx - x0
        val ty = cy - y0
        val w00 = (1f - tx) * (1f - ty)
        val w10 = tx * (1f - ty)
        val w01 = (1f - tx) * ty
        val w11 = tx * ty

        val c00 = src[y0 * w + x0]
        val c10 = src[y0 * w + x1]
        val c01 = src[y1 * w + x0]
        val c11 = src[y1 * w + x1]

        val a00 = ((c00 ushr 24) and 0xFF).toFloat()
        val a10 = ((c10 ushr 24) and 0xFF).toFloat()
        val a01 = ((c01 ushr 24) and 0xFF).toFloat()
        val a11 = ((c11 ushr 24) and 0xFF).toFloat()

        val fa00 = a00 / 255f
        val fa10 = a10 / 255f
        val fa01 = a01 / 255f
        val fa11 = a11 / 255f

        outSample[0] = a00 * w00 + a10 * w10 + a01 * w01 + a11 * w11
        outSample[1] = ((c00 ushr 16) and 0xFF) * fa00 * w00 +
            ((c10 ushr 16) and 0xFF) * fa10 * w10 +
            ((c01 ushr 16) and 0xFF) * fa01 * w01 +
            ((c11 ushr 16) and 0xFF) * fa11 * w11
        outSample[2] = ((c00 ushr 8) and 0xFF) * fa00 * w00 +
            ((c10 ushr 8) and 0xFF) * fa10 * w10 +
            ((c01 ushr 8) and 0xFF) * fa01 * w01 +
            ((c11 ushr 8) and 0xFF) * fa11 * w11
        outSample[3] = (c00 and 0xFF) * fa00 * w00 +
            (c10 and 0xFF) * fa10 * w10 +
            (c01 and 0xFF) * fa01 * w01 +
            (c11 and 0xFF) * fa11 * w11
    }

    /**
     * Rotational tangential Spin / Radial Blur around (cx, cy) with bilinear premultiplied sampling.
     */
    private fun applyRadialSpinBlur(
        src: IntArray,
        w: Int,
        h: Int,
        cx: Float,
        cy: Float,
        amount: Float
    ): IntArray {
        val out = IntArray(w * h)
        val maxAngle = (amount.coerceIn(0.01f, 1f) * 0.55f)
        val samples = 13
        val half = samples / 2
        val maxDim = max(w, h).toFloat().coerceAtLeast(1f)
        val sampleBuf = FloatArray(4)

        for (y in 0 until h) {
            val dy = y - cy
            val rowOff = y * w
            for (x in 0 until w) {
                val dx = x - cx
                val distNorm = (sqrt(dx * dx + dy * dy) / (maxDim * 0.5f)).coerceIn(0f, 1.3f)
                val thetaSpan = maxAngle * distNorm
                if (thetaSpan < 0.003f) {
                    out[rowOff + x] = src[rowOff + x]
                    continue
                }
                var sumA = 0f
                var sumR = 0f
                var sumG = 0f
                var sumB = 0f
                var sumW = 0f
                for (s in -half..half) {
                    val ang = (s.toFloat() / half) * thetaSpan
                    val ca = cos(ang)
                    val sa = sin(ang)
                    val fx = cx + dx * ca - dy * sa
                    val fy = cy + dx * sa + dy * ca
                    sampleBilinearPremul(src, w, h, fx, fy, sampleBuf)
                    val weight = 1f - (kotlin.math.abs(s).toFloat() / (half + 1)) * 0.45f
                    sumA += sampleBuf[0] * weight
                    sumR += sampleBuf[1] * weight
                    sumG += sampleBuf[2] * weight
                    sumB += sampleBuf[3] * weight
                    sumW += weight
                }
                val avgA = (sumA / sumW).roundToInt().coerceIn(0, 255)
                if (avgA == 0) {
                    out[rowOff + x] = 0
                } else {
                    val aScale = 255f / avgA.toFloat()
                    val nr = ((sumR / sumW) * aScale).roundToInt().coerceIn(0, 255)
                    val ng = ((sumG / sumW) * aScale).roundToInt().coerceIn(0, 255)
                    val nb = ((sumB / sumW) * aScale).roundToInt().coerceIn(0, 255)
                    out[rowOff + x] = (avgA shl 24) or (nr shl 16) or (ng shl 8) or nb
                }
            }
        }
        return out
    }

    /**
     * Radial Zoom Blur diverging outward from (cx, cy) with bilinear premultiplied sampling.
     */
    private fun applyZoomBlur(
        src: IntArray,
        w: Int,
        h: Int,
        cx: Float,
        cy: Float,
        amount: Float
    ): IntArray {
        val out = IntArray(w * h)
        val zoomSpan = (amount.coerceIn(0.01f, 1f) * 0.42f)
        val samples = 14
        val sampleBuf = FloatArray(4)

        for (y in 0 until h) {
            val dy = y - cy
            val rowOff = y * w
            for (x in 0 until w) {
                val dx = x - cx
                var sumA = 0f
                var sumR = 0f
                var sumG = 0f
                var sumB = 0f
                var sumW = 0f
                for (s in 0 until samples) {
                    val t = s.toFloat() / (samples - 1)
                    val scale = 1f - zoomSpan * t
                    val fx = cx + dx * scale
                    val fy = cy + dy * scale
                    sampleBilinearPremul(src, w, h, fx, fy, sampleBuf)
                    val weight = 1f - t * 0.55f
                    sumA += sampleBuf[0] * weight
                    sumR += sampleBuf[1] * weight
                    sumG += sampleBuf[2] * weight
                    sumB += sampleBuf[3] * weight
                    sumW += weight
                }
                val avgA = (sumA / sumW).roundToInt().coerceIn(0, 255)
                if (avgA == 0) {
                    out[rowOff + x] = 0
                } else {
                    val aScale = 255f / avgA.toFloat()
                    val nr = ((sumR / sumW) * aScale).roundToInt().coerceIn(0, 255)
                    val ng = ((sumG / sumW) * aScale).roundToInt().coerceIn(0, 255)
                    val nb = ((sumB / sumW) * aScale).roundToInt().coerceIn(0, 255)
                    out[rowOff + x] = (avgA shl 24) or (nr shl 16) or (ng shl 8) or nb
                }
            }
        }
        return out
    }
}
