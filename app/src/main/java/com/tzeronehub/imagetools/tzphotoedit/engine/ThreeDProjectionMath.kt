package com.tzeronehub.imagetools.tzphotoedit.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure JVM math solver for:
 * 1) True 3D perspective projection matrices (per Z-depth slice and front face),
 * 2) Synced 3D shadow geometry & presets (Extruded Projection, Attached, Floor Line),
 * 3) Proportional reflection placement & alpha gradient stops.
 */
object ThreeDProjectionMath {

    data class ReflectionGeometry(
        val anchorY: Float,
        val scaleY: Float,
        val topY: Float,
        val bottomY: Float
    )

    data class ReflectionGradientProfile(
        val positions: FloatArray,
        val alphas: FloatArray
    )

    data class ThreeDSliceTransform(
        val step: Int,
        val frac: Float,
        val offsetX: Float,
        val offsetY: Float,
        val offsetZ: Float,
        val scale: Float,
        val brightnessFactor: Float
    )

    data class ProjectedShadowStep(
        val offsetX: Float,
        val offsetY: Float,
        val offsetZ: Float,
        val alphaWeight: Float
    )

    data class ThreeDGroundShadowSpec(
        val centerY: Float,
        val shiftX: Float,
        val scaleX: Float,
        val scaleY: Float,
        val skewX: Float,
        val syncRotationDeg: Float,
        val expandScale: Float
    )

    /**
     * Computes reflection geometry so at offset = 0 and stretch = 100,
     * the reflection sits flush against [anchorBottomY] with 1:1 unstretched height.
     */
    fun computeReflectionGeometry(
        anchorBottomY: Float,
        contentHeight: Float,
        offset: Float,
        stretchPct: Int
    ): ReflectionGeometry {
        val safeHeight = max(1f, contentHeight)
        val scaleMag = stretchPct.coerceIn(10, 200) / 100f
        val topY = anchorBottomY + offset
        val bottomY = topY + safeHeight * scaleMag
        return ReflectionGeometry(
            anchorY = anchorBottomY,
            scaleY = -scaleMag,
            topY = topY,
            bottomY = bottomY
        )
    }

    /**
     * Computes gradient fade alpha curve (values in 0f..1f) from near-edge to far-edge,
     * optionally reversed by [reverse].
     */
    fun computeReflectionGradientProfile(
        opacityPct: Int,
        gradientPct: Int,
        reverse: Boolean
    ): ReflectionGradientProfile {
        val baseOp = opacityPct.coerceIn(0, 100) / 100f
        val gradFade = gradientPct.coerceIn(0, 100) / 100f
        val nearAlpha = baseOp
        val midAlpha = baseOp * (1f - gradFade * 0.62f).coerceIn(0f, 1f)
        val farAlpha = baseOp * (1f - gradFade).coerceIn(0f, 1f)
        val pos = floatArrayOf(0f, 0.48f, 1f)
        val alphas = if (reverse) {
            floatArrayOf(farAlpha, midAlpha, nearAlpha)
        } else {
            floatArrayOf(nearAlpha, midAlpha, farAlpha)
        }
        return ReflectionGradientProfile(pos, alphas)
    }

    /**
     * Computes a 3x3 Android Matrix homography for a plane at local Z = [offsetZ]
     * shifted in local XY by ([offsetX], [offsetY]), rotated in 3D space around X ([rotXDeg]),
     * Y ([rotYDeg]), and Z ([rotZDeg]), and projected with perspective focal length [focalDistance].
     *
     * Coordinate axes match Android Canvas: +X right, +Y down, +Z into screen (away from camera).
     */
    fun computePerspectiveSliceMatrix(
        rotXDeg: Float,
        rotYDeg: Float,
        rotZDeg: Float,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        offsetZ: Float = 0f,
        focalDistance: Float = 1150f,
        isPerspective: Boolean = true
    ): FloatArray {
        val d = max(240f, focalDistance)
        val rx = (rotXDeg * PI / 180.0)
        val ry = (rotYDeg * PI / 180.0)
        val rz = (rotZDeg * PI / 180.0)

        val cx = cos(rx).toFloat()
        val sx = sin(rx).toFloat()
        val cy = cos(ry).toFloat()
        val sy = sin(ry).toFloat()
        val cz = cos(rz).toFloat()
        val sz = sin(rz).toFloat()

        // R_x: (x, y*cx + z*sx, -y*sx + z*cx) -> top (y<0) goes +Z when rotX > 0
        // R_y: (x*cy - z*sy, y, x*sy + z*cy) -> right (x>0) goes +Z when rotY > 0
        // R_z: (x*cz - y*sz, x*sz + y*cz, z)
        // Combined R = R_z * R_y * R_x
        val yx00 = cy
        val yx01 = sy * sx
        val yx02 = -sy * cx
        val yx10 = 0f
        val yx11 = cx
        val yx12 = sx
        val yx20 = sy
        val yx21 = -cy * sx
        val yx22 = cy * cx

        val r00 = cz * yx00 - sz * yx10
        val r01 = cz * yx01 - sz * yx11
        val r02 = cz * yx02 - sz * yx12

        val r10 = sz * yx00 + cz * yx10
        val r11 = sz * yx01 + cz * yx11
        val r12 = sz * yx02 + cz * yx12

        val r20 = yx20
        val r21 = yx21
        val r22 = yx22

        val tx = r00 * offsetX + r01 * offsetY + r02 * offsetZ
        val ty = r10 * offsetX + r11 * offsetY + r12 * offsetZ
        val tz = r20 * offsetX + r21 * offsetY + r22 * offsetZ

        if (!isPerspective) {
            return floatArrayOf(
                r00, r01, tx,
                r10, r11, ty,
                0f, 0f, 1f
            )
        }

        val wPersp = (1f + tz / d).let { if (abs(it) < 0.08f) if (it >= 0f) 0.08f else -0.08f else it }

        return floatArrayOf(
            r00, r01, tx,
            r10, r11, ty,
            r20 / d, r21 / d, wPersp
        )
    }

    /**
     * Suggests a balanced focal distance scaled to the layer size so large and small objects
     * both exhibit convincing 3D perspective without extreme corner clipping.
     */
    fun recommendedFocalDistance(width: Float, height: Float, depth: Int): Float {
        val span = max(width, height).coerceAtLeast(64f)
        return max(920f, span * 2.15f + depth * 6f)
    }

    /**
     * Generates back-to-front 3D extrusion slices supporting both true Perspective convergence
     * and parallel Oblique extrusion, plus smooth directional/depth lighting shading.
     */
    fun computeExtrusionSlices(
        depth: Int,
        angleDeg: Int,
        stride: Int,
        hasTilt3D: Boolean,
        simulateLighting: Boolean,
        lightAngleDeg: Int,
        lightIntensityPct: Int,
        isPerspective: Boolean = true,
        focalDistance: Float = 1150f
    ): List<ThreeDSliceTransform> {
        val safeDepth = depth.coerceAtLeast(1)
        val safeStride = stride.coerceAtLeast(1)
        val safeFocal = max(320f, focalDistance)
        val rad = angleDeg * PI / 180.0
        val ux = cos(rad).toFloat()
        val uy = sin(rad).toFloat()
        val lRad = lightAngleDeg * PI / 180.0
        val lDot = (cos(lRad) * -ux + sin(lRad) * -uy).toFloat()
        val lAmt = lightIntensityPct.coerceIn(0, 100) / 100f

        val xyStepScale = when {
            hasTilt3D -> 0.55f
            isPerspective -> 0.82f
            else -> 0.92f
        }
        val zStepScale = if (hasTilt3D) 2.4f else 4.2f

        val out = ArrayList<ThreeDSliceTransform>((safeDepth / safeStride) + 2)
        var step = safeDepth
        val maxD = safeDepth.toFloat()
        while (step >= 1) {
            val frac = step / maxD
            val zOff = step * zStepScale
            // In straight-on Perspective mode, shrink deeper back slices subtly toward the vanishing axis.
            val perspScale = if (!hasTilt3D && isPerspective) {
                (safeFocal / (safeFocal + zOff * 1.45f)).coerceIn(0.68f, 1f)
            } else {
                1f
            }
            val brightness = if (simulateLighting) {
                val ambientRim = (1f - frac) * 0.14f * lAmt
                val depthShade = 1f - frac * 0.44f * lAmt
                val dirBoost = lDot * 0.34f * lAmt
                (depthShade + dirBoost + ambientRim).coerceIn(0.32f, 1.38f)
            } else {
                1f
            }
            out.add(
                ThreeDSliceTransform(
                    step = step,
                    frac = frac,
                    offsetX = ux * step * xyStepScale * perspScale,
                    offsetY = uy * step * xyStepScale * perspScale,
                    offsetZ = zOff,
                    scale = perspScale,
                    brightnessFactor = brightness
                )
            )
            step -= safeStride
        }
        return out
    }

    fun computeExtrudedShadowVector(
        depth: Int,
        extrudeAngleDeg: Int,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        expandPct: Int,
        rotXDeg: Float,
        rotYDeg: Float,
        stretchPct: Int = 100
    ): Pair<Float, Float> {
        val expFactor = 0.55f + (expandPct.coerceIn(0, 100) / 100f) * 1.15f
        val stretchFactor = stretchPct.coerceIn(25, 250) / 100f
        val baseReach = max(14f, depth * 1.85f) * expFactor * stretchFactor
        val rad = extrudeAngleDeg * PI / 180.0
        val tiltShiftX = -sin(rotYDeg * PI / 180.0).toFloat() * baseReach * 0.55f
        val tiltShiftY = sin(rotXDeg * PI / 180.0).toFloat() * baseReach * 0.45f
        val dirX = cos(rad).toFloat() * baseReach + offsetX + tiltShiftX
        val dirY = sin(rad).toFloat() * baseReach + offsetY + tiltShiftY
        return dirX to dirY
    }

    /**
     * Computes stepped 3D projection shadow slices for the EXTRUDED_PROJECTION preset.
     * Combines layer 3D depth/angle, manual offsetX/offsetY, expand, stretch, and 3D rotation sync
     * with an ease-out opacity falloff to prevent harsh stair-stepped banding.
     */
    fun computeExtrudedShadowSteps(
        depth: Int,
        extrudeAngleDeg: Int,
        offsetX: Float = 0f,
        offsetY: Float,
        expandPct: Int,
        rotXDeg: Float,
        rotYDeg: Float,
        stepsCount: Int = 10,
        stretchPct: Int = 100
    ): List<ProjectedShadowStep> {
        val count = stepsCount.coerceIn(2, 24)
        val expFactor = 0.55f + (expandPct.coerceIn(0, 100) / 100f) * 1.15f
        val stretchFactor = stretchPct.coerceIn(25, 250) / 100f
        val baseReach = max(14f, depth * 1.85f) * expFactor * stretchFactor
        val (dirX, dirY) = computeExtrudedShadowVector(
            depth = depth,
            extrudeAngleDeg = extrudeAngleDeg,
            offsetX = offsetX,
            offsetY = offsetY,
            expandPct = expandPct,
            rotXDeg = rotXDeg,
            rotYDeg = rotYDeg,
            stretchPct = stretchPct
        )

        return List(count) { idx ->
            val t = (idx + 1) / count.toFloat()
            val easeAlpha = ((1f - t * 0.72f) * (1f - t * 0.24f)).coerceIn(0.06f, 1f)
            ProjectedShadowStep(
                offsetX = dirX * t,
                offsetY = dirY * t,
                offsetZ = depth * 2.2f + baseReach * 0.65f * t,
                alphaWeight = easeAlpha
            )
        }
    }

    /**
     * Computes grounded ATTACHED shadow placement anchored cleanly along the subject's base/feet
     * plane and synced with 3D rotation (rotX, rotY, rotationZ), user X/Y offsets, and stretch.
     */
    fun computeGroundShadowSpec(
        halfW: Float,
        halfH: Float,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        expandPct: Int,
        blur: Float,
        rotXDeg: Float,
        rotYDeg: Float,
        rotZDeg: Float,
        extrudeAngleDeg: Int = 135,
        stretchPct: Int = 100
    ): ThreeDGroundShadowSpec {
        val expScale = 0.76f + (expandPct.coerceIn(0, 100) / 100f) * 0.54f
        val stretchFactor = stretchPct.coerceIn(25, 250) / 100f
        val rxRad = (rotXDeg * PI / 180.0)
        val ryRad = (rotYDeg * PI / 180.0)
        val rzRad = (rotZDeg * PI / 180.0)
        val cosX = abs(cos(rxRad)).toFloat()
        val cosY = abs(cos(ryRad)).toFloat()
        val sinY = sin(ryRad).toFloat()
        val sinX = sin(rxRad).toFloat()
        val cosZ = abs(cos(rzRad)).toFloat()
        val sinZ = abs(sin(rzRad)).toFloat()

        // Effective base distance beneath rotated object's feet/bottom edge
        val rotatedBottomHalf = (halfW * sinZ + halfH * cosZ).coerceAtLeast(12f)
        val scaleY = (0.20f + (1f - cosX) * 0.20f + min(0.10f, blur / 280f)).coerceIn(0.18f, 0.46f)
        val scaleX = (0.30f + 0.70f * cosY).coerceIn(0.24f, 1.12f) * expScale
        val extShear = cos(extrudeAngleDeg * PI / 180.0).toFloat() * 0.14f

        // Anchor center so the compressed ground silhouette tucks naturally just behind and under the subject base
        val baseContactY = rotatedBottomHalf * (0.86f + 0.10f * cosX) + sinX * halfH * 0.12f
        val tiltShiftX = -sinY * halfW * 0.16f
        val baseScaleY = scaleY * (0.85f + (expandPct.coerceIn(0, 100) / 100f) * 0.35f)
        val stretchedScaleY = (baseScaleY * stretchFactor).coerceIn(0.06f, 1.35f)
        val stretchAnchorShift = rotatedBottomHalf * (stretchedScaleY - baseScaleY) * 0.55f

        return ThreeDGroundShadowSpec(
            centerY = baseContactY + offsetY + stretchAnchorShift,
            shiftX = offsetX + tiltShiftX,
            scaleX = scaleX,
            scaleY = stretchedScaleY,
            skewX = (-sinY * 0.48f - extShear).coerceIn(-0.62f, 0.62f),
            syncRotationDeg = rotZDeg * 0.85f,
            expandScale = expScale
        )
    }
}
