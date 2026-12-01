package com.tzeronehub.imagetools.tzphotoedit.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import com.tzeronehub.imagetools.tzphotoedit.model.MediaImportHelper
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

object CutoutEngine {

    enum class CutoutMode(val label: String) {
        LASSO("Lasso"),
        POLYGON("Polygon"),
        RECT("Rectangle"),
        ELLIPSE("Ellipse"),
        MAGIC_WAND("Magic Wand"),
        COLOR_RANGE("Color Range"),
        QUICK_SELECT("Quick Select"),
        AUTO_SELECT("Auto Select")
    }

    enum class SelectionOp(val label: String) {
        NEW("New"),
        ADD("Add"),
        SUB("Subtract"),
        INT("Intersect")
    }

    data class CutoutUndoSnapshot(
        val w: Int,
        val h: Int,
        val pixels: IntArray,
        val mask: ByteArray,
        val baseMask: ByteArray,
        val hasMask: Boolean,
        val hasImageChanges: Boolean
    )

    class CutoutSession(
        val initialBmp: Bitmap,
        var workBmp: Bitmap,
        val w: Int,
        val h: Int
    ) {
        val pixels = IntArray(w * h)
        var mask = ByteArray(w * h)
        var baseMask = ByteArray(w * h)
        var canvasAllowedMask: BooleanArray? = null
        var hasMask: Boolean = false
        var hasImageChanges: Boolean = false
        val overlayBmp: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        private val overlayBuf = IntArray(w * h)

        init {
            refreshPixels()
        }

        fun ensureValidBuffers(): Boolean {
            val expected = w * h
            if (w <= 0 || h <= 0 || expected <= 0) return false
            if (pixels.size != expected) return false
            if (mask.size != expected) {
                mask = ByteArray(expected)
                hasMask = false
            }
            if (baseMask.size != expected) {
                baseMask = ByteArray(expected)
            }
            if (overlayBuf.size != expected) return false
            return !workBmp.isRecycled && !overlayBmp.isRecycled
        }

        fun refreshPixels() {
            if (!workBmp.isRecycled && workBmp.width == w && workBmp.height == h) {
                workBmp.getPixels(pixels, 0, w, 0, 0, w, h)
            }
        }

        fun snapshotBaseMask() {
            if (mask.size == baseMask.size) {
                System.arraycopy(mask, 0, baseMask, 0, mask.size)
            }
        }

        fun updateOverlay() {
            if (!ensureValidBuffers()) return
            var any = false
            val fillCol = Color.argb(92, 47, 107, 255)
            val edgeCol = Color.argb(245, 255, 255, 255)
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    val idx = row + x
                    val a = mask[idx].toInt() and 0xFF
                    if (a > 12) {
                        any = true
                        val isBorder =
                            x == 0 || x == w - 1 || y == 0 || y == h - 1 ||
                            (mask[idx - 1].toInt() and 0xFF) <= 12 ||
                            (mask[idx + 1].toInt() and 0xFF) <= 12 ||
                            (mask[idx - w].toInt() and 0xFF) <= 12 ||
                            (mask[idx + w].toInt() and 0xFF) <= 12
                        overlayBuf[idx] = if (isBorder) edgeCol else fillCol
                    } else {
                        overlayBuf[idx] = 0
                    }
                }
            }
            hasMask = any
            overlayBmp.setPixels(overlayBuf, 0, w, 0, 0, w, h)
        }

        fun updateOverlayRect(x0: Int, y0: Int, x1: Int, y1: Int, allowClearedCheck: Boolean) {
            if (!ensureValidBuffers()) return
            val dx0 = max(0, x0 - 1)
            val dy0 = max(0, y0 - 1)
            val dx1 = min(w - 1, x1 + 1)
            val dy1 = min(h - 1, y1 + 1)
            if (dx1 < dx0 || dy1 < dy0) return

            var anyInRect = false
            val fillCol = Color.argb(92, 47, 107, 255)
            val edgeCol = Color.argb(245, 255, 255, 255)
            for (y in dy0..dy1) {
                val row = y * w
                for (x in dx0..dx1) {
                    val idx = row + x
                    val a = mask[idx].toInt() and 0xFF
                    if (a > 12) {
                        anyInRect = true
                        val isBorder =
                            x == 0 || x == w - 1 || y == 0 || y == h - 1 ||
                            (mask[idx - 1].toInt() and 0xFF) <= 12 ||
                            (mask[idx + 1].toInt() and 0xFF) <= 12 ||
                            (mask[idx - w].toInt() and 0xFF) <= 12 ||
                            (mask[idx + w].toInt() and 0xFF) <= 12
                        overlayBuf[idx] = if (isBorder) edgeCol else fillCol
                    } else {
                        overlayBuf[idx] = 0
                    }
                }
            }
            if (anyInRect) {
                hasMask = true
            } else if (allowClearedCheck && hasMask) {
                var remaining = false
                for (i in mask.indices) {
                    if ((mask[i].toInt() and 0xFF) > 12) {
                        remaining = true
                        break
                    }
                }
                hasMask = remaining
            }
            val rw = dx1 - dx0 + 1
            val rh = dy1 - dy0 + 1
            overlayBmp.setPixels(overlayBuf, dy0 * w + dx0, w, dx0, dy0, rw, rh)
        }

        fun clearMask() {
            if (mask.size == w * h) mask.fill(0)
            if (baseMask.size == w * h) baseMask.fill(0)
            hasMask = false
            if (overlayBuf.size == w * h) overlayBuf.fill(0)
            if (!overlayBmp.isRecycled && overlayBmp.width == w && overlayBmp.height == h) {
                overlayBmp.setPixels(overlayBuf, 0, w, 0, 0, w, h)
            }
        }

        fun recycle() {
            if (!initialBmp.isRecycled) initialBmp.recycle()
            if (!workBmp.isRecycled) workBmp.recycle()
            if (!overlayBmp.isRecycled) overlayBmp.recycle()
        }
    }

    fun captureSnapshot(session: CutoutSession): CutoutUndoSnapshot? {
        if (!session.ensureValidBuffers()) return null
        return CutoutUndoSnapshot(
            w = session.w,
            h = session.h,
            pixels = session.pixels.copyOf(),
            mask = session.mask.copyOf(),
            baseMask = session.baseMask.copyOf(),
            hasMask = session.hasMask,
            hasImageChanges = session.hasImageChanges
        )
    }

    fun restoreSnapshot(session: CutoutSession, snap: CutoutUndoSnapshot): Boolean {
        if (session.w != snap.w || session.h != snap.h) return false
        if (!session.ensureValidBuffers()) return false
        if (snap.pixels.size != session.pixels.size || snap.mask.size != session.mask.size) return false
        System.arraycopy(snap.pixels, 0, session.pixels, 0, session.pixels.size)
        System.arraycopy(snap.mask, 0, session.mask, 0, session.mask.size)
        System.arraycopy(snap.baseMask, 0, session.baseMask, 0, session.baseMask.size)
        session.workBmp.setPixels(session.pixels, 0, session.w, 0, 0, session.w, session.h)
        session.hasMask = snap.hasMask
        session.hasImageChanges = snap.hasImageChanges
        session.updateOverlay()
        return true
    }

    fun createSession(src: Bitmap): CutoutSession {
        val maxSides = floatArrayOf(1024f, 768f, 512f)
        var lastOom: OutOfMemoryError? = null
        for (maxSide in maxSides) {
            var scaled: Bitmap? = null
            var work: Bitmap? = null
            try {
                val scale = min(1f, maxSide / max(src.width, src.height).coerceAtLeast(1))
                val w = (src.width * scale).roundToInt().coerceAtLeast(16)
                val h = (src.height * scale).roundToInt().coerceAtLeast(16)
                scaled = Bitmap.createScaledBitmap(src, w, h, true)
                work = if (scaled.config == Bitmap.Config.ARGB_8888 && scaled.isMutable) {
                    scaled.also { scaled = null }
                } else {
                    scaled.copy(Bitmap.Config.ARGB_8888, true).also {
                        if (scaled !== src && scaled?.isRecycled == false) scaled?.recycle()
                        scaled = null
                    }
                }
                val init = work.copy(Bitmap.Config.ARGB_8888, false)
                return CutoutSession(init, work, w, h)
            } catch (oom: OutOfMemoryError) {
                lastOom = oom
                if (scaled != null && scaled !== src && !scaled!!.isRecycled) scaled!!.recycle()
                if (work != null && work !== src && !work!!.isRecycled) work!!.recycle()
                PixelLabRenderer.trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                System.gc()
            }
        }
        throw lastOom ?: OutOfMemoryError("Unable to allocate CutoutSession")
    }

    fun combineMaskValue(existing: Int, incoming: Int, op: SelectionOp): Int {
        val e = existing.coerceIn(0, 255)
        val n = incoming.coerceIn(0, 255)
        return when (op) {
            SelectionOp.NEW -> n
            SelectionOp.ADD -> max(e, n)
            SelectionOp.SUB -> max(0, e - n)
            SelectionOp.INT -> min(e, n)
        }
    }

    fun applyMaskBuffer(mask: ByteArray, incoming: ByteArray, op: SelectionOp) {
        if (mask.size != incoming.size) return
        for (i in mask.indices) {
            val next = combineMaskValue(mask[i].toInt() and 0xFF, incoming[i].toInt() and 0xFF, op)
            mask[i] = next.toByte()
        }
    }

    fun applyComputedMask(session: CutoutSession, newMask: ByteArray) {
        if (!session.ensureValidBuffers() || newMask.size != session.mask.size) return
        System.arraycopy(newMask, 0, session.mask, 0, newMask.size)
        session.snapshotBaseMask()
        enforceCanvasBounds(session)
        session.updateOverlay()
    }

    fun enforceCanvasBounds(session: CutoutSession) {
        val allowed = session.canvasAllowedMask ?: return
        val mask = session.mask
        val base = session.baseMask
        if (allowed.size != mask.size || base.size != mask.size) return
        for (i in mask.indices) {
            if (!allowed[i]) {
                mask[i] = 0
                base[i] = 0
            }
        }
    }

    fun applyPathSelection(
        session: CutoutSession,
        op: SelectionOp,
        drawFn: (Canvas, Paint) -> Unit
    ) {
        if (!session.ensureValidBuffers()) return
        var temp: Bitmap? = null
        try {
            temp = Bitmap.createBitmap(session.w, session.h, Bitmap.Config.ARGB_8888)
            val c = Canvas(temp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.WHITE
            }
            drawFn(c, p)
            val tmpPx = IntArray(session.w * session.h)
            temp.getPixels(tmpPx, 0, session.w, 0, 0, session.w, session.h)

            for (i in tmpPx.indices) {
                val a = (tmpPx[i] ushr 24) and 0xFF
                val cur = session.mask[i].toInt() and 0xFF
                session.mask[i] = combineMaskValue(cur, a, op).toByte()
            }
            session.snapshotBaseMask()
            enforceCanvasBounds(session)
            session.updateOverlay()
        } catch (_: OutOfMemoryError) {
            PixelLabRenderer.trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        } finally {
            if (temp != null && !temp.isRecycled) temp.recycle()
        }
    }

    fun paintQuickSelection(
        session: CutoutSession,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        radiusPx: Float,
        subtract: Boolean
    ) {
        if (!session.ensureValidBuffers()) return
        val r = max(2f, radiusPx)
        val dist = hypot(bx - ax, by - ay)
        val steps = max(1, ceil(dist / max(1f, r * 0.25f)).toInt())
        val dx = (bx - ax) / steps
        val dy = (by - ay) / steps
        val rr = r * r
        val allowed = session.canvasAllowedMask
        var dirtyX0 = session.w - 1
        var dirtyY0 = session.h - 1
        var dirtyX1 = 0
        var dirtyY1 = 0
        for (s in 0..steps) {
            val cx = ax + dx * s
            val cy = ay + dy * s
            val sx = max(0, floor(cx - r).toInt())
            val sy = max(0, floor(cy - r).toInt())
            val ex = min(session.w - 1, ceil(cx + r).toInt())
            val ey = min(session.h - 1, ceil(cy + r).toInt())
            if (sx <= ex && sy <= ey) {
                if (sx < dirtyX0) dirtyX0 = sx
                if (sy < dirtyY0) dirtyY0 = sy
                if (ex > dirtyX1) dirtyX1 = ex
                if (ey > dirtyY1) dirtyY1 = ey
            }
            for (y in sy..ey) {
                val dy2 = (y - cy) * (y - cy)
                val row = y * session.w
                for (x in sx..ex) {
                    val d2 = (x - cx) * (x - cx) + dy2
                    if (d2 <= rr) {
                        val idx = row + x
                        if (allowed != null && idx < allowed.size && !allowed[idx]) {
                            session.mask[idx] = 0
                            session.baseMask[idx] = 0
                            continue
                        }
                        val edge = (1f - sqrt(d2) / r).coerceIn(0f, 1f)
                        val alpha = (edge * 4f).coerceIn(0f, 1f)
                        val v = (alpha * 255f).roundToInt()
                        val cur = session.mask[idx].toInt() and 0xFF
                        val nextVal = if (subtract) {
                            min(cur, 255 - v)
                        } else {
                            max(cur, v)
                        }
                        val b = nextVal.toByte()
                        session.mask[idx] = b
                        session.baseMask[idx] = b
                    }
                }
            }
        }
        if (dirtyX1 >= dirtyX0 && dirtyY1 >= dirtyY0) {
            session.updateOverlayRect(dirtyX0, dirtyY0, dirtyX1, dirtyY1, allowClearedCheck = subtract)
        }
    }

    /**
     * Thread-safe pure magic wand computation returning a new ByteArray mask without mutating live buffers.
     */
    fun computeMagicWandMask(
        pixels: IntArray,
        existingMask: ByteArray,
        w: Int,
        h: Int,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp,
        allowedMask: BooleanArray? = null,
        isCancelled: () -> Boolean = { false }
    ): ByteArray? {
        val total = w * h
        if (w <= 0 || h <= 0 || pixels.size != total || existingMask.size != total) return null
        if (tapX !in 0 until w || tapY !in 0 until h) return null
        val start = tapY * w + tapX
        if (allowedMask != null && allowedMask.size == total && !allowedMask[start]) return null
        if (isCancelled()) return null

        val seed = pixels[start]
        val sr = (seed ushr 16) and 0xFF
        val sg = (seed ushr 8) and 0xFF
        val sb = seed and 0xFF
        val sa = (seed ushr 24) and 0xFF
        val tolSq = tolerance.coerceIn(0, 255).let { it * it * 4 }

        val region = ByteArray(total)
        val seen = BooleanArray(total)
        val stack = IntArray(total)
        var top = 0
        stack[top++] = start
        seen[start] = true

        while (top > 0) {
            if ((top and 1023) == 0 && isCancelled()) return null
            val i = stack[--top]
            region[i] = 255.toByte()
            val x = i % w
            val y = i / w
            if (x > 0) {
                val n = i - 1
                if (!seen[n] && colorNear(pixels[n], sr, sg, sb, sa, tolSq)) {
                    seen[n] = true
                    stack[top++] = n
                }
            }
            if (x < w - 1) {
                val n = i + 1
                if (!seen[n] && colorNear(pixels[n], sr, sg, sb, sa, tolSq)) {
                    seen[n] = true
                    stack[top++] = n
                }
            }
            if (y > 0) {
                val n = i - w
                if (!seen[n] && colorNear(pixels[n], sr, sg, sb, sa, tolSq)) {
                    seen[n] = true
                    stack[top++] = n
                }
            }
            if (y < h - 1) {
                val n = i + w
                if (!seen[n] && colorNear(pixels[n], sr, sg, sb, sa, tolSq)) {
                    seen[n] = true
                    stack[top++] = n
                }
            }
        }

        val out = existingMask.copyOf()
        applyMaskBuffer(out, region, op)
        return out
    }

    fun computeColorRangeMask(
        pixels: IntArray,
        existingMask: ByteArray,
        w: Int,
        h: Int,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp,
        allowedMask: BooleanArray? = null,
        isCancelled: () -> Boolean = { false }
    ): ByteArray? {
        val total = w * h
        if (w <= 0 || h <= 0 || pixels.size != total || existingMask.size != total) return null
        if (tapX !in 0 until w || tapY !in 0 until h) return null
        val start = tapY * w + tapX
        if (allowedMask != null && allowedMask.size == total && !allowedMask[start]) return null

        val seed = pixels[start]
        val sr = (seed ushr 16) and 0xFF
        val sg = (seed ushr 8) and 0xFF
        val sb = seed and 0xFF
        val sa = (seed ushr 24) and 0xFF
        val maxD = max(1f, tolerance.coerceIn(0, 255) * 2f)

        val out = ByteArray(total)
        for (i in 0 until total) {
            if ((i and 4095) == 0 && isCancelled()) return null
            val c = pixels[i]
            val dr = ((c ushr 16) and 0xFF) - sr
            val dg = ((c ushr 8) and 0xFF) - sg
            val db = (c and 0xFF) - sb
            val da = ((c ushr 24) and 0xFF) - sa
            val d = sqrt((dr * dr + dg * dg + db * db + da * da).toFloat())
            val alpha = if (d <= maxD) {
                val soft = ((1f - (d / maxD) * 0.35f) * 255f).roundToInt().coerceIn(0, 255)
                if (d < maxD * 0.7f) 255 else soft
            } else 0
            out[i] = combineMaskValue(existingMask[i].toInt() and 0xFF, alpha, op).toByte()
        }
        return out
    }

    fun computeAutoSubjectMask(
        pixels: IntArray,
        existingMask: ByteArray,
        w: Int,
        h: Int,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp,
        allowedMask: BooleanArray? = null,
        isCancelled: () -> Boolean = { false }
    ): ByteArray? {
        val total = w * h
        if (w <= 0 || h <= 0 || pixels.size != total || existingMask.size != total) return null
        if (tapX !in 0 until w || tapY !in 0 until h) return null
        val start = tapY * w + tapX
        if (allowedMask != null && allowedMask.size == total && !allowedMask[start]) return null

        var transparentCount = 0
        for (i in 0 until total step 13) {
            if (((pixels[i] ushr 24) and 0xFF) < 24) transparentCount++
        }
        val region = ByteArray(total)
        if (transparentCount > total / 130) {
            val seedAlpha = (pixels[start] ushr 24) and 0xFF
            if (seedAlpha >= 24) {
                val seen = BooleanArray(total)
                val stack = IntArray(total)
                var top = 0
                seen[start] = true
                stack[top++] = start
                while (top > 0) {
                    if ((top and 1023) == 0 && isCancelled()) return null
                    val i = stack[--top]
                    region[i] = ((pixels[i] ushr 24) and 0xFF).toByte()
                    val x = i % w
                    val y = i / w
                    if (x > 0 && !seen[i - 1] && ((pixels[i - 1] ushr 24) and 0xFF) >= 24) {
                        seen[i - 1] = true; stack[top++] = i - 1
                    }
                    if (x < w - 1 && !seen[i + 1] && ((pixels[i + 1] ushr 24) and 0xFF) >= 24) {
                        seen[i + 1] = true; stack[top++] = i + 1
                    }
                    if (y > 0 && !seen[i - w] && ((pixels[i - w] ushr 24) and 0xFF) >= 24) {
                        seen[i - w] = true; stack[top++] = i - w
                    }
                    if (y < h - 1 && !seen[i + w] && ((pixels[i + w] ushr 24) and 0xFF) >= 24) {
                        seen[i + w] = true; stack[top++] = i + w
                    }
                }
                val out = existingMask.copyOf()
                applyMaskBuffer(out, region, op)
                return out
            }
        }

        val corners = intArrayOf(
            pixels[0], pixels[w - 1], pixels[(h - 1) * w], pixels[total - 1]
        )
        var br = 0; var bg = 0; var bb = 0
        for (c in corners) {
            br += (c ushr 16) and 0xFF
            bg += (c ushr 8) and 0xFF
            bb += c and 0xFF
        }
        br /= 4; bg /= 4; bb /= 4

        val tapCol = pixels[start]
        val tr = (tapCol ushr 16) and 0xFF
        val tg = (tapCol ushr 8) and 0xFF
        val tb = tapCol and 0xFF
        val tapDistFromBg = hypot(
            (tr - br).toFloat(),
            hypot((tg - bg).toFloat(), (tb - bb).toFloat())
        )
        val tolSq = max(24, tolerance + 16).let { it * it * 4 }

        if (tapDistFromBg < tolerance * 1.4f) {
            return computeMagicWandMask(
                pixels = pixels,
                existingMask = existingMask,
                w = w,
                h = h,
                tapX = tapX,
                tapY = tapY,
                tolerance = max(24, tolerance + 10),
                op = op,
                allowedMask = allowedMask,
                isCancelled = isCancelled
            )
        }

        val isBg = BooleanArray(total)
        val stack = IntArray(total)
        var top = 0
        fun trySeed(idx: Int) {
            if (!isBg[idx] && colorNear(pixels[idx], br, bg, bb, 255, tolSq)) {
                isBg[idx] = true
                stack[top++] = idx
            }
        }
        for (x in 0 until w) {
            trySeed(x)
            trySeed((h - 1) * w + x)
        }
        for (y in 0 until h) {
            trySeed(y * w)
            trySeed(y * w + (w - 1))
        }
        while (top > 0) {
            if ((top and 1023) == 0 && isCancelled()) return null
            val i = stack[--top]
            val x = i % w
            val y = i / w
            if (x > 0) trySeed(i - 1)
            if (x < w - 1) trySeed(i + 1)
            if (y > 0) trySeed(i - w)
            if (y < h - 1) trySeed(i + w)
        }
        for (i in 0 until total) {
            region[i] = if (isBg[i]) 0 else 255.toByte()
        }
        val out = existingMask.copyOf()
        applyMaskBuffer(out, region, op)
        return out
    }

    fun selectMagicWand(
        session: CutoutSession,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp
    ) {
        if (!session.ensureValidBuffers()) return
        val computed = computeMagicWandMask(
            pixels = session.pixels,
            existingMask = session.mask,
            w = session.w,
            h = session.h,
            tapX = tapX,
            tapY = tapY,
            tolerance = tolerance,
            op = op,
            allowedMask = session.canvasAllowedMask
        ) ?: return
        applyComputedMask(session, computed)
    }

    fun selectColorRange(
        session: CutoutSession,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp
    ) {
        if (!session.ensureValidBuffers()) return
        val computed = computeColorRangeMask(
            pixels = session.pixels,
            existingMask = session.mask,
            w = session.w,
            h = session.h,
            tapX = tapX,
            tapY = tapY,
            tolerance = tolerance,
            op = op,
            allowedMask = session.canvasAllowedMask
        ) ?: return
        applyComputedMask(session, computed)
    }

    fun selectAutoSubject(
        session: CutoutSession,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp
    ) {
        if (!session.ensureValidBuffers()) return
        val computed = computeAutoSubjectMask(
            pixels = session.pixels,
            existingMask = session.mask,
            w = session.w,
            h = session.h,
            tapX = tapX,
            tapY = tapY,
            tolerance = tolerance,
            op = op,
            allowedMask = session.canvasAllowedMask
        ) ?: return
        applyComputedMask(session, computed)
    }

    private fun colorNear(c: Int, sr: Int, sg: Int, sb: Int, sa: Int, tolSq: Int): Boolean {
        val dr = ((c ushr 16) and 0xFF) - sr
        val dg = ((c ushr 8) and 0xFF) - sg
        val db = (c and 0xFF) - sb
        val da = ((c ushr 24) and 0xFF) - sa
        return dr * dr + dg * dg + db * db + da * da <= tolSq
    }

    fun invertSelection(session: CutoutSession) {
        if (!session.ensureValidBuffers()) return
        for (i in session.mask.indices) {
            val v = session.mask[i].toInt() and 0xFF
            session.mask[i] = (255 - v).toByte()
        }
        session.snapshotBaseMask()
        enforceCanvasBounds(session)
        session.updateOverlay()
    }

    private fun separableBoxBlur(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
        val f = radius.coerceIn(1, 45)
        val tmp = IntArray(w * h)
        val out = IntArray(w * h)
        val diam = f * 2 + 1
        for (y in 0 until h) {
            val row = y * w
            var sum = 0
            for (kx in -f..f) {
                sum += src[row + kx.coerceIn(0, w - 1)]
            }
            for (x in 0 until w) {
                tmp[row + x] = sum / diam
                val rem = src[row + (x - f).coerceIn(0, w - 1)]
                val add = src[row + (x + f + 1).coerceIn(0, w - 1)]
                sum += add - rem
            }
        }
        for (x in 0 until w) {
            var sum = 0
            for (ky in -f..f) {
                sum += tmp[ky.coerceIn(0, h - 1) * w + x]
            }
            for (y in 0 until h) {
                out[y * w + x] = sum / diam
                val rem = tmp[(y - f).coerceIn(0, h - 1) * w + x]
                val add = tmp[(y + f + 1).coerceIn(0, h - 1) * w + x]
                sum += add - rem
            }
        }
        return out
    }

    fun applyMaskModifiers(
        session: CutoutSession,
        featherPx: Int,
        expandPx: Int,
        smoothPx: Int = 0,
        contrastPct: Int = 0
    ) {
        if (!session.ensureValidBuffers()) return
        val w = session.w
        val h = session.h
        var work = IntArray(session.baseMask.size) { i -> session.baseMask[i].toInt() and 0xFF }

        val sm = smoothPx.coerceIn(0, 40)
        if (sm > 0) {
            val blurred = separableBoxBlur(work, w, h, sm)
            for (i in work.indices) {
                work[i] = if (blurred[i] >= 128) 255 else 0
            }
        }

        val exp = expandPx.coerceIn(-40, 40)
        if (exp != 0) {
            val r = kotlin.math.abs(exp)
            val tmp = IntArray(w * h)
            val out = IntArray(w * h)
            val isDilate = exp > 0
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    var best = if (isDilate) 0 else 255
                    val x0 = max(0, x - r)
                    val x1 = min(w - 1, x + r)
                    for (kx in x0..x1) {
                        val v = work[row + kx]
                        best = if (isDilate) max(best, v) else min(best, v)
                    }
                    tmp[row + x] = best
                }
            }
            for (x in 0 until w) {
                for (y in 0 until h) {
                    var best = if (isDilate) 0 else 255
                    val y0 = max(0, y - r)
                    val y1 = min(h - 1, y + r)
                    for (ky in y0..y1) {
                        val v = tmp[ky * w + x]
                        best = if (isDilate) max(best, v) else min(best, v)
                    }
                    out[y * w + x] = best
                }
            }
            work = out
        }

        val f = featherPx.coerceIn(0, 40)
        if (f > 0) {
            work = separableBoxBlur(work, w, h, f)
        }

        val cPct = contrastPct.coerceIn(0, 100)
        if (cPct > 0) {
            val gain = 1f + cPct / 15f
            for (i in work.indices) {
                val n = work[i] / 255f
                val boosted = ((n - 0.5f) * gain + 0.5f).coerceIn(0f, 1f)
                work[i] = (boosted * 255f).roundToInt()
            }
        }

        val allowed = session.canvasAllowedMask
        for (i in work.indices) {
            val v = if (allowed != null && i < allowed.size && !allowed[i]) 0 else work[i].coerceIn(0, 255)
            session.mask[i] = v.toByte()
        }
        session.updateOverlay()
    }

    fun keepInsideSelection(session: CutoutSession): Boolean {
        if (!session.ensureValidBuffers() || !session.hasMask) return false
        session.workBmp.setHasAlpha(true)
        for (i in session.pixels.indices) {
            val c = session.pixels[i]
            val origA = (c ushr 24) and 0xFF
            val m = session.mask[i].toInt() and 0xFF
            val newA = (origA * m) / 255
            session.pixels[i] = if (newA == 0) 0 else (c and 0x00FFFFFF) or (newA shl 24)
        }
        session.workBmp.setPixels(session.pixels, 0, session.w, 0, 0, session.w, session.h)
        session.hasImageChanges = true
        session.clearMask()
        return true
    }

    fun eraseInsideSelection(session: CutoutSession): Boolean {
        if (!session.ensureValidBuffers() || !session.hasMask) return false
        session.workBmp.setHasAlpha(true)
        for (i in session.pixels.indices) {
            val c = session.pixels[i]
            val origA = (c ushr 24) and 0xFF
            val invM = 255 - (session.mask[i].toInt() and 0xFF)
            val newA = (origA * invM) / 255
            session.pixels[i] = if (newA == 0) 0 else (c and 0x00FFFFFF) or (newA shl 24)
        }
        session.workBmp.setPixels(session.pixels, 0, session.w, 0, 0, session.w, session.h)
        session.hasImageChanges = true
        session.clearMask()
        return true
    }

    fun extractSelectionAsBitmap(session: CutoutSession): Bitmap? {
        val result = extractSelectionWithBounds(session) ?: return null
        return result.first
    }

    fun extractSelectionWithBounds(session: CutoutSession): Pair<Bitmap, Rect>? {
        if (!session.ensureValidBuffers() || !session.hasMask) return null
        var full: Bitmap? = null
        return try {
            val out = IntArray(session.pixels.size)
            for (i in session.pixels.indices) {
                val c = session.pixels[i]
                val origA = (c ushr 24) and 0xFF
                val newA = (origA * (session.mask[i].toInt() and 0xFF)) / 255
                out[i] = (c and 0x00FFFFFF) or (newA shl 24)
            }
            full = Bitmap.createBitmap(session.w, session.h, Bitmap.Config.ARGB_8888)
            full.setPixels(out, 0, session.w, 0, 0, session.w, session.h)
            val r = WarpEngine.extractNonZeroRect(full)
            val cropped = Bitmap.createBitmap(full, r.left, r.top, r.width().coerceAtLeast(1), r.height().coerceAtLeast(1))
            if (cropped !== full && !full.isRecycled) full.recycle()
            full = null
            cropped to r
        } catch (_: OutOfMemoryError) {
            if (full != null && !full.isRecycled) full.recycle()
            PixelLabRenderer.trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
            null
        }
    }

    fun resetSession(session: CutoutSession) {
        if (session.initialBmp.isRecycled || session.workBmp.isRecycled) return
        val c = Canvas(session.workBmp)
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        c.drawBitmap(session.initialBmp, 0f, 0f, null)
        session.refreshPixels()
        session.clearMask()
        session.hasImageChanges = false
    }

    fun saveTrimmedBitmap(context: Context, bmp: Bitmap, prefix: String = "cutout"): Pair<String, Rect>? {
        if (bmp.isRecycled) return null
        var trimmed: Bitmap? = null
        return try {
            val r = WarpEngine.extractNonZeroRect(bmp)
            trimmed = Bitmap.createBitmap(bmp, r.left, r.top, r.width().coerceAtLeast(1), r.height().coerceAtLeast(1))
            val path = runCatching {
                val dir = File(context.filesDir, "media").apply { mkdirs() }
                val file = File(dir, "${prefix}_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.png")
                FileOutputStream(file).use { out ->
                    trimmed.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                file.absolutePath
            }.getOrNull()
            if (path != null) path to r else null
        } catch (_: OutOfMemoryError) {
            PixelLabRenderer.trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
            null
        } finally {
            if (trimmed != null && trimmed !== bmp && !trimmed.isRecycled) {
                trimmed.recycle()
            }
        }
    }

    fun saveExactBitmap(context: Context, bmp: Bitmap, prefix: String = "cutout_extract"): String? {
        if (bmp.isRecycled) return null
        return runCatching {
            val dir = File(context.filesDir, "media").apply { mkdirs() }
            val file = File(dir, "${prefix}_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.png")
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            file.absolutePath
        }.getOrNull()
    }
}
