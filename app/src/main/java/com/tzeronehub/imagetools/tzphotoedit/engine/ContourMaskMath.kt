package com.tzeronehub.imagetools.tzphotoedit.engine

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class InnerShadowMaskResult(
    val width: Int,
    val height: Int,
    val alpha: IntArray
)

data class StrokeMaskResult(
    val width: Int,
    val height: Int,
    val pad: Int,
    val alpha: IntArray
)

data class ExtrudedShadowMaskResult(
    val width: Int,
    val height: Int,
    val originX: Int,
    val originY: Int,
    val alpha: IntArray
)

object ContourMaskMath {

    /**
     * Builds a sharp, solid contour stroke alpha mask around non-transparent pixels
     * using exact 2D Euclidean Distance Transform (Felzenszwalb-Huttenlocher, O(W*H)).
     */
    fun computeContourStrokeAlpha(
        origAlpha: IntArray,
        sw: Int,
        sh: Int,
        pad: Int,
        radiusPx: Float
    ): StrokeMaskResult {
        val w = sw + pad * 2
        val h = sh + pad * 2
        val paddedOrig = IntArray(w * h)
        for (y in 0 until sh) {
            val srcOff = y * sw
            val dstOff = (y + pad) * w + pad
            System.arraycopy(origAlpha, srcOff, paddedOrig, dstOff, sw)
        }

        val inf = 1e9f
        val d1 = FloatArray(w * h)
        val maxLen = max(w, h)
        val fBuf = FloatArray(maxLen)
        val dBuf = FloatArray(maxLen)
        val vBuf = IntArray(maxLen)
        val zBuf = FloatArray(maxLen + 1)

        // Vertical EDT pass: core subject silhouette threshold at alpha >= 110
        for (x in 0 until w) {
            for (y in 0 until h) {
                fBuf[y] = if (paddedOrig[y * w + x] >= 110) 0f else inf
            }
            edt1D(fBuf, dBuf, vBuf, zBuf, h)
            for (y in 0 until h) {
                d1[y * w + x] = dBuf[y]
            }
        }

        // Horizontal EDT pass + razor-crisp solid contour ring synthesis
        val r = radiusPx.coerceAtLeast(0.85f)
        val aa = 0.55f
        val outerLimit = r + 0.5f
        val outerLimitSq = outerLimit * outerLimit
        val outAlpha = IntArray(w * h)

        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) fBuf[x] = d1[rowOff + x]
            edt1D(fBuf, dBuf, vBuf, zBuf, w)
            for (x in 0 until w) {
                val dSq = dBuf[x]
                if (dSq > outerLimitSq) {
                    outAlpha[rowOff + x] = 0
                } else {
                    val dist = sqrt(dSq)
                    val outerCov = ((r + 0.35f - dist) / aa).coerceIn(0f, 1f)
                    val origA = paddedOrig[rowOff + x] / 255f
                    val strokeCov = if (dSq >= 0.5f) {
                        // 100% solid contour outside the subject core (no washed-out edge)
                        outerCov
                    } else {
                        // Solid AA seam just inside translucent boundary, without flooding deep translucent interiors
                        outerCov * ((origA - 0.35f) / 0.65f).coerceIn(0.25f, 1f)
                    }
                    outAlpha[rowOff + x] = (strokeCov * 255f).roundToInt().coerceIn(0, 255)
                }
            }
        }

        return StrokeMaskResult(w, h, pad, outAlpha)
    }

    /**
     * Builds a contour inner shadow alpha mask strictly inside the subject alpha silhouette
     * using deterministic 3-pass O(W*H) sliding-window box blur with optional Photoshop-style Choke/Spread.
     */
    fun computeContourInnerShadowAlpha(
        origAlpha: IntArray,
        sw: Int,
        sh: Int,
        dx: Float,
        dy: Float,
        blur: Float,
        spreadPct: Int = 0
    ): InnerShadowMaskResult {
        val pad = ceil(blur * 1.8f + max(abs(dx), abs(dy)) + 6f).toInt().coerceIn(8, 256)
        val pw = sw + pad * 2
        val ph = sh + pad * 2
        val bufA = IntArray(pw * ph)
        val bufB = IntArray(pw * ph)

        // 1. Sample shifted silhouette smoothly & compute exterior shadow emitter
        for (py in 0 until ph) {
            val sy = (py - pad) - dy
            val sy0 = floor(sy).toInt()
            val ty = sy - sy0
            val rowOff = py * pw
            for (px in 0 until pw) {
                val sx = (px - pad) - dx
                val sx0 = floor(sx).toInt()
                val tx = sx - sx0
                val shiftedA = sampleAlphaBilinear(origAlpha, sw, sh, sx0, sy0, tx, ty)
                bufA[rowOff + px] = (255f - shiftedA).roundToInt().coerceIn(0, 255)
            }
        }

        // 2. Separable 3-pass box blur approximating true Gaussian blur in O(pw * ph)
        val rFloat = (blur * 0.52f).coerceAtLeast(0f)
        if (rFloat >= 0.05f) {
            if (rFloat < 1.0f) {
                val unblurred = bufA.copyOf()
                boxBlur3Pass(bufA, bufB, pw, ph, 1)
                val t = rFloat.coerceIn(0f, 1f)
                val invT = 1f - t
                for (i in bufA.indices) {
                    bufA[i] = (unblurred[i] * invT + bufA[i] * t).roundToInt().coerceIn(0, 255)
                }
            } else {
                val radius = rFloat.roundToInt().coerceIn(1, pad - 1)
                boxBlur3Pass(bufA, bufB, pw, ph, radius)
            }
        }

        // Optional Photoshop-style Inner Shadow Choke/Spread (0..50% expands crisp shadow band inward)
        val choke = (spreadPct.coerceIn(0, 50) / 50f)
        val chokeScale = 1f + choke * 2.4f

        // 3. Clip strictly to unshifted subject silhouette alpha
        val out = IntArray(sw * sh)
        for (y in 0 until sh) {
            val srcRow = (y + pad) * pw + pad
            val dstRow = y * sw
            for (x in 0 until sw) {
                val origA = origAlpha[dstRow + x]
                if (origA == 0) {
                    out[dstRow + x] = 0
                } else {
                    val rawSh = bufA[srcRow + x]
                    val choked = if (choke > 0.001f) {
                        min(255, (rawSh * chokeScale).roundToInt())
                    } else rawSh
                    out[dstRow + x] = ((choked * origA + 127) / 255).coerceIn(0, 255)
                }
            }
        }
        return InnerShadowMaskResult(sw, sh, out)
    }

    /**
     * Builds a Photoshop-style Drop Shadow alpha mask around an arbitrary silhouette with Spread (0..50%) + Blur.
     */
    fun computeContourDropShadowAlpha(
        origAlpha: IntArray,
        sw: Int,
        sh: Int,
        blur: Float,
        spreadPct: Int = 0
    ): StrokeMaskResult {
        val spreadNorm = spreadPct.coerceIn(0, 50) / 50f
        val blurNorm = blur.coerceAtLeast(0f)
        val spreadPx = (blurNorm * 0.55f * spreadNorm) + spreadNorm * 4.5f
        val pad = ceil(blurNorm * 1.6f + spreadPx + 4f).toInt().coerceIn(6, 200)
        val pw = sw + pad * 2
        val ph = sh + pad * 2
        val bufA = IntArray(pw * ph)
        val bufB = IntArray(pw * ph)

        for (y in 0 until sh) {
            System.arraycopy(origAlpha, y * sw, bufA, (y + pad) * pw + pad, sw)
        }

        val spreadRadius = spreadPx.roundToInt().coerceIn(0, pad - 1)
        if (spreadRadius > 0) {
            // Separable morphological max-dilation for crisp silhouette spread
            for (y in 0 until ph) {
                val rowOff = y * pw
                for (x in 0 until pw) {
                    var mx = 0
                    val x0 = max(0, x - spreadRadius)
                    val x1 = min(pw - 1, x + spreadRadius)
                    for (kx in x0..x1) {
                        val v = bufA[rowOff + kx]
                        if (v > mx) mx = v
                        if (mx == 255) break
                    }
                    bufB[rowOff + x] = mx
                }
            }
            for (x in 0 until pw) {
                for (y in 0 until ph) {
                    var mx = 0
                    val y0 = max(0, y - spreadRadius)
                    val y1 = min(ph - 1, y + spreadRadius)
                    for (ky in y0..y1) {
                        val v = bufB[ky * pw + x]
                        if (v > mx) mx = v
                        if (mx == 255) break
                    }
                    bufA[y * pw + x] = mx
                }
            }
        }

        val rFloat = (blurNorm * 0.48f * (1f - spreadNorm * 0.35f)).coerceAtLeast(0f)
        if (rFloat >= 0.5f) {
            val blurR = rFloat.roundToInt().coerceIn(1, pad - 1)
            boxBlur3Pass(bufA, bufB, pw, ph, blurR)
        }
        return StrokeMaskResult(pw, ph, pad, bufA)
    }

    /**
     * Builds a single continuous, artifact-free 3D Shape extruded shadow mask along vector (dx, dy)
     * with smooth subpixel ray marching, hardness-controlled falloff/crispness, and clean blur (crisp when blur == 0).
     */
    fun computeExtrudedProjectionAlpha(
        origAlpha: IntArray,
        sw: Int,
        sh: Int,
        dx: Float,
        dy: Float,
        blur: Float,
        hardnessPct: Int = 65,
        maxSteps: Int = 220
    ): ExtrudedShadowMaskResult {
        if (sw <= 0 || sh <= 0) {
            return ExtrudedShadowMaskResult(1, 1, 0, 0, IntArray(1))
        }
        val hardNorm = hardnessPct.coerceIn(0, 100) / 100f
        val blurNorm = blur.coerceAtLeast(0f)
        val effBlur = if (blurNorm < 0.35f) 0f else blurNorm * (1.0f - hardNorm * 0.30f)
        val pad = if (effBlur >= 0.4f) ceil(effBlur * 1.85f + 3f).toInt().coerceIn(4, 120) else 2

        val originX = ceil(max(0f, -dx)).toInt() + pad
        val originY = ceil(max(0f, -dy)).toInt() + pad
        val rightPad = ceil(max(0f, dx)).toInt() + pad
        val bottomPad = ceil(max(0f, dy)).toInt() + pad
        val outW = sw + originX + rightPad
        val outH = sh + originY + bottomPad

        // Find tight active silhouette bounds for fast early-out
        var minSx = sw
        var maxSx = -1
        var minSy = sh
        var maxSy = -1
        for (y in 0 until sh) {
            val rowOff = y * sw
            for (x in 0 until sw) {
                if (origAlpha[rowOff + x] > 0) {
                    if (x < minSx) minSx = x
                    if (x > maxSx) maxSx = x
                    if (y < minSy) minSy = y
                    if (y > maxSy) maxSy = y
                }
            }
        }
        val bufA = IntArray(outW * outH)
        if (maxSx < minSx || maxSy < minSy) {
            return ExtrudedShadowMaskResult(outW, outH, originX, originY, bufA)
        }

        if (abs(dx) < 0.25f && abs(dy) < 0.25f) {
            for (y in minSy..maxSy) {
                System.arraycopy(origAlpha, y * sw + minSx, bufA, (y + originY) * outW + originX + minSx, maxSx - minSx + 1)
            }
        } else {
            val vecLen = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            val gaplessSteps = ceil(vecLen * 1.45f).toInt()
            val steps = max(gaplessSteps, maxSteps).coerceIn(2, 2400)
            // Keep crisp full density when blur == 0; gently feather toward tip only when blurred with low hardness
            val fadeAmt = if (blurNorm < 0.35f) 0f else 0.28f * (1f - hardNorm)

            val activeMinX = (minSx - 1).toFloat()
            val activeMaxX = (maxSx + 1).toFloat()
            val activeMinY = (minSy - 1).toFloat()
            val activeMaxY = (maxSy + 1).toFloat()

            val loopMinOx = max(0, floor(min(activeMinX, activeMinX + dx)).toInt() + originX - 1)
            val loopMaxOx = min(outW - 1, ceil(max(activeMaxX, activeMaxX + dx)).toInt() + originX + 1)
            val loopMinOy = max(0, floor(min(activeMinY, activeMinY + dy)).toInt() + originY - 1)
            val loopMaxOy = min(outH - 1, ceil(max(activeMaxY, activeMaxY + dy)).toInt() + originY + 1)

            val invSteps = 1f / steps
            for (oy in loopMinOy..loopMaxOy) {
                val py = (oy - originY).toFloat()
                val rowOff = oy * outW
                for (ox in loopMinOx..loopMaxOx) {
                    val px = (ox - originX).toFloat()
                    // Intersect t in [0, 1] with active source bounds
                    var tMin = 0f
                    var tMax = 1f
                    if (abs(dx) > 1e-4f) {
                        val tx0 = (px - activeMaxX) / dx
                        val tx1 = (px - activeMinX) / dx
                        tMin = max(tMin, min(tx0, tx1))
                        tMax = min(tMax, max(tx0, tx1))
                    } else if (px < activeMinX || px > activeMaxX) {
                        continue
                    }
                    if (abs(dy) > 1e-4f) {
                        val ty0 = (py - activeMaxY) / dy
                        val ty1 = (py - activeMinY) / dy
                        tMin = max(tMin, min(ty0, ty1))
                        tMax = min(tMax, max(ty0, ty1))
                    } else if (py < activeMinY || py > activeMaxY) {
                        continue
                    }
                    if (tMin > tMax) continue

                    val iStart = floor(tMin * steps).toInt().coerceIn(0, steps)
                    val iEnd = ceil(tMax * steps).toInt().coerceIn(iStart, steps)
                    var best = 0f
                    for (i in iStart..iEnd) {
                        val t = i * invSteps
                        val falloff = 1f - fadeAmt * t
                        if (255f * falloff <= best) break
                        val sx = px - t * dx
                        val sy = py - t * dy
                        val sx0 = floor(sx).toInt()
                        val sy0 = floor(sy).toInt()
                        val a = sampleAlphaBilinear(origAlpha, sw, sh, sx0, sy0, sx - sx0, sy - sy0)
                        if (a > 0f) {
                            val weighted = a * falloff
                            if (weighted > best) {
                                best = weighted
                                if (best >= 254.5f && a >= 254.5f) break
                            }
                        }
                    }
                    if (best > 0.25f) {
                        bufA[rowOff + ox] = best.roundToInt().coerceIn(0, 255)
                    }
                }
            }
        }

        val rFloat = (effBlur * 0.48f).coerceAtLeast(0f)
        if (rFloat >= 0.35f) {
            val bufB = IntArray(outW * outH)
            if (rFloat < 1.0f) {
                val unblurred = bufA.copyOf()
                boxBlur3Pass(bufA, bufB, outW, outH, 1)
                val t = rFloat.coerceIn(0f, 1f)
                val invT = 1f - t
                for (i in bufA.indices) {
                    bufA[i] = (unblurred[i] * invT + bufA[i] * t).roundToInt().coerceIn(0, 255)
                }
            } else {
                val blurR = rFloat.roundToInt().coerceIn(1, max(1, pad - 1))
                boxBlur3Pass(bufA, bufB, outW, outH, blurR)
            }
            if (hardNorm > 0.35f) {
                val adjHard = ((hardNorm - 0.35f) / 0.65f).coerceIn(0f, 1f) * 0.85f
                for (i in bufA.indices) {
                    val v = bufA[i]
                    if (v in 1..254) {
                        bufA[i] = applyCrispShadowEdgeTransfer(v, adjHard)
                    }
                }
            }
        } else if (hardNorm > 0.05f) {
            for (i in bufA.indices) {
                val v = bufA[i]
                if (v in 1..254) {
                    bufA[i] = applyCrispShadowEdgeTransfer(v, hardNorm)
                }
            }
        }

        return ExtrudedShadowMaskResult(outW, outH, originX, originY, bufA)
    }

    /**
     * C1 Hermite smoothstep edge transfer curve for crisp high-hardness 3D shadows.
     * Tightens the core opacity smoothly while retaining >= ~36 alpha levels of subpixel AA
     * so diagonal and curved shadow contours stay razor-sharp with zero stair-stepping or jagged cutouts.
     */
    fun applyCrispShadowEdgeTransfer(alpha: Int, hardNorm: Float): Int {
        if (alpha <= 0) return 0
        if (alpha >= 255) return 255
        val hn = hardNorm.coerceIn(0f, 1f)
        if (hn <= 0.05f) return alpha
        val halfSpan = 127.5f * (1f - hn * 0.72f)
        val lo = (127.5f - halfSpan).coerceAtLeast(14f)
        val hi = (127.5f + halfSpan).coerceAtMost(241f)
        val t = ((alpha - lo) / (hi - lo).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val smooth = t * t * (3f - 2f * t)
        return (smooth * 255f).roundToInt().coerceIn(0, 255)
    }

    private fun sampleAlphaBilinear(
        alpha: IntArray,
        w: Int,
        h: Int,
        x0: Int,
        y0: Int,
        tx: Float,
        ty: Float
    ): Float {
        if (x0 < -1 || x0 >= w || y0 < -1 || y0 >= h) return 0f
        fun at(x: Int, y: Int): Int {
            return if (x in 0 until w && y in 0 until h) alpha[y * w + x] else 0
        }
        val a00 = at(x0, y0)
        val a10 = at(x0 + 1, y0)
        val a01 = at(x0, y0 + 1)
        val a11 = at(x0 + 1, y0 + 1)
        val top = a00 + (a10 - a00) * tx
        val bot = a01 + (a11 - a01) * tx
        return top + (bot - top) * ty
    }

    private fun boxBlur3Pass(bufA: IntArray, bufB: IntArray, w: Int, h: Int, r: Int) {
        if (r <= 0 || w <= 0 || h <= 0) return
        val win = 2 * r + 1
        val half = win / 2
        repeat(3) {
            // Horizontal: bufA -> bufB
            for (y in 0 until h) {
                val rowOff = y * w
                var sum = 0
                for (dx in -r..r) {
                    val sx = dx.coerceIn(0, w - 1)
                    sum += bufA[rowOff + sx]
                }
                for (x in 0 until w) {
                    bufB[rowOff + x] = ((sum + half) / win).coerceIn(0, 255)
                    val outIdx = (x - r).coerceIn(0, w - 1)
                    val inIdx = (x + r + 1).coerceIn(0, w - 1)
                    sum += bufA[rowOff + inIdx] - bufA[rowOff + outIdx]
                }
            }
            // Vertical: bufB -> bufA
            for (x in 0 until w) {
                var sum = 0
                for (dy in -r..r) {
                    val sy = dy.coerceIn(0, h - 1)
                    sum += bufB[sy * w + x]
                }
                for (y in 0 until h) {
                    bufA[y * w + x] = ((sum + half) / win).coerceIn(0, 255)
                    val outIdx = (y - r).coerceIn(0, h - 1)
                    val inIdx = (y + r + 1).coerceIn(0, h - 1)
                    sum += bufB[inIdx * w + x] - bufB[outIdx * w + x]
                }
            }
        }
    }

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
}
