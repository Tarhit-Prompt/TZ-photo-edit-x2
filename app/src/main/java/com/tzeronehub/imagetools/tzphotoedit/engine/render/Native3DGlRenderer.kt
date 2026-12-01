package com.tzeronehub.imagetools.tzphotoedit.engine.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.PathMeasure
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import com.tzeronehub.imagetools.tzphotoedit.engine.ShapePathBuilder
import com.tzeronehub.imagetools.tzphotoedit.engine.ThreeDMeshBuilder
import com.tzeronehub.imagetools.tzphotoedit.model.GradientFill
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal object VectorPath3DContourExtractor {
    fun extractContoursFromPath(
        path: Path,
        flatStepPx: Float = 0.65f,
        simplifyEps: Float = 0.25f
    ): List<ThreeDMeshBuilder.ContourLoop> {
        if (path.isEmpty) return emptyList()
        // Resolve overlapping glyphs/self-intersections (e.g., cursive/tight text or compound strokes)
        // so ear-clipping front caps never drop triangles or allow rear wall bleed-through.
        val cleanPath = Path()
        val unionOk = runCatching {
            val copy = Path(path)
            val empty = Path().apply { fillType = path.fillType }
            cleanPath.fillType = path.fillType
            cleanPath.op(copy, empty, Path.Op.UNION)
        }.getOrDefault(false)
        if (!unionOk || cleanPath.isEmpty) {
            cleanPath.set(path)
        }

        val pm = PathMeasure(cleanPath, false)
        val pos = FloatArray(2)
        val tan = FloatArray(2)
        val rawLoops = ArrayList<List<ThreeDMeshBuilder.Vec2>>(16)
        val stepLen = flatStepPx.coerceAtLeast(0.35f)
        do {
            val len = pm.length
            if (len < 1.5f) continue
            val steps = ceil(len / stepLen).toInt().coerceIn(12, 720)
            val pts = ArrayList<ThreeDMeshBuilder.Vec2>(steps)
            for (i in 0 until steps) {
                val dist = (i.toFloat() / steps) * len
                if (pm.getPosTan(dist, pos, tan)) {
                    pts.add(ThreeDMeshBuilder.Vec2(pos[0], pos[1]))
                }
            }
            if (pts.size < 3) continue
            val simplified = ThreeDMeshBuilder.simplifyClosedLoop(pts, simplifyEps)
            if (simplified.size >= 3 && abs(ThreeDMeshBuilder.signedArea(simplified)) >= 1.5f) {
                rawLoops.add(simplified)
            }
        } while (pm.nextContour())
        if (rawLoops.isEmpty()) return emptyList()
        return ThreeDMeshBuilder.classifyContoursEvenOdd(rawLoops)
    }

    fun smoothAlphaForContour(alpha: IntArray, w: Int, h: Int): IntArray {
        if (w < 3 || h < 3 || alpha.size < w * h) return alpha
        val temp = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            temp[row] = alpha[row]
            temp[row + w - 1] = alpha[row + w - 1]
            for (x in 1 until w - 1) {
                temp[row + x] = (alpha[row + x - 1] + alpha[row + x] * 2 + alpha[row + x + 1] + 2) shr 2
            }
        }
        val out = IntArray(w * h)
        for (x in 0 until w) {
            out[x] = temp[x]
            out[(h - 1) * w + x] = temp[(h - 1) * w + x]
        }
        for (y in 1 until h - 1) {
            val row = y * w
            val prev = (y - 1) * w
            val next = (y + 1) * w
            for (x in 0 until w) {
                out[row + x] = (temp[prev + x] + temp[row + x] * 2 + temp[next + x] + 2) shr 2
            }
        }
        return out
    }
}

/**
 * Native Android OpenGL ES 2.0 + EGL14 offscreen 3D mesh renderer.
 * Renders true watertight extruded 3D geometry and smooth 3D perspective/oblique planes
 * with Blinn-Phong lighting, optional gradient side/back LUT shading, depth occlusion, and SSAA.
 */
internal object Native3DGlRenderer {

    data class Render3DResult(
        val bitmap: Bitmap,
        val worldLeft: Float,
        val worldTop: Float,
        val worldWidth: Float,
        val worldHeight: Float,
        val isInteractivePreview: Boolean
    )

    private const val VERTEX_SHADER = """
        uniform mat4 uMvpMatrix;
        uniform mat3 uNormalMatrix;
        attribute vec3 aPosition;
        attribute vec3 aNormal;
        attribute vec2 aTexCoord;
        varying vec3 vNormal;
        varying vec2 vTexCoord;
        varying float vLocalZ;
        void main() {
            gl_Position = uMvpMatrix * vec4(aPosition, 1.0);
            vNormal = normalize(uNormalMatrix * aNormal);
            vTexCoord = aTexCoord;
            vLocalZ = aPosition.z;
        }
    """

    private const val FRAGMENT_SHADER = """
        precision mediump float;
        uniform sampler2D uTexture;
        uniform int uUseTexture;
        uniform vec4 uSolidColor;
        uniform int uLightingEnabled;
        uniform int uIsSideMesh;
        uniform vec3 uLightDir;
        uniform float uLightStrength;
        uniform float uDepthZ;
        uniform float uSpecGain;
        varying vec3 vNormal;
        varying vec2 vTexCoord;
        varying float vLocalZ;

        void main() {
            vec4 baseCol = (uUseTexture == 1) ? texture2D(uTexture, vTexCoord) : uSolidColor;
            if (baseCol.a <= 0.002) {
                discard;
            }
            vec3 n = normalize(vNormal);
            if (!gl_FrontFacing) {
                n = -n;
            }
            float depthFrac = (uDepthZ > 0.5) ? clamp(vLocalZ / uDepthZ, 0.0, 1.0) : 0.0;
            if (uLightingEnabled == 1) {
                vec3 l = normalize(uLightDir);
                float ndl = dot(n, l);
                float wrapDiff = clamp(ndl * 0.55 + 0.45, 0.0, 1.0);
                float depthShade = (uIsSideMesh == 1) ? (1.0 - depthFrac * (0.30 * uLightStrength)) : 1.0;
                float sideContrast = (uIsSideMesh == 1) ? (0.56 + 0.60 * wrapDiff) : (0.86 + 0.18 * wrapDiff);
                float litMul = mix(1.0, sideContrast * depthShade, uLightStrength);

                vec3 viewDir = vec3(0.0, 0.0, -1.0);
                vec3 halfVec = normalize(l + viewDir);
                float specPow = (uIsSideMesh == 1) ? 20.0 : 28.0;
                float spec = pow(max(dot(n, halfVec), 0.0), specPow) * uSpecGain * uLightStrength;

                vec3 shadedRgb = clamp(baseCol.rgb * litMul + vec3(spec * baseCol.a), 0.0, baseCol.a);
                gl_FragColor = vec4(shadedRgb, baseCol.a);
            } else if (uIsSideMesh == 1 && uDepthZ > 0.5) {
                // Subtle natural 3D sculptural shading across side facets & extrusion depth
                float rimCue = abs(n.x) * 0.14 + clamp(-n.y, -1.0, 1.0) * 0.10;
                float aoMul = clamp(0.92 - depthFrac * 0.22 + rimCue, 0.62, 1.08);
                vec3 shadedRgb = clamp(baseCol.rgb * aoMul, 0.0, baseCol.a);
                gl_FragColor = vec4(shadedRgb, baseCol.a);
            } else {
                gl_FragColor = baseCol;
            }
        }
    """

    private class GlContextState {
        var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var context: EGLContext = EGL14.EGL_NO_CONTEXT
        var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        var program = 0
        var fbo = 0
        var colorTex = 0
        var depthRb = 0
        var fboW = 0
        var fboH = 0
        var initialized = false
        var failed = false

        var uMvpLoc = -1
        var uNormalMatLoc = -1
        var aPosLoc = -1
        var aNormLoc = -1
        var aTexLoc = -1
        var uTexLoc = -1
        var uUseTexLoc = -1
        var uSolidColLoc = -1
        var uLightEnabledLoc = -1
        var uIsSideMeshLoc = -1
        var uLightDirLoc = -1
        var uLightStrengthLoc = -1
        var uDepthZLoc = -1
        var uSpecGainLoc = -1

        var gradTexId = 0
        var frontTexId = 0
        var vboId = 0
        var quadVboId = 0
        var glMaxTexSize = 2048
        var lastFrontKey: String? = null
        var lastMeshKey: String? = null
        var reusableReadBuf: ByteBuffer? = null
        var reusableFloatBuf: FloatBuffer? = null
        var reusableFloatCap = 0
    }

    private val glLock = Any()
    private val glState = GlContextState()

    fun release() {
        synchronized(glLock) {
            destroyGlLocked()
        }
    }

    private fun destroyGlLocked() {
        val s = glState
        if (s.display !== EGL14.EGL_NO_DISPLAY) {
            runCatching {
                EGL14.eglMakeCurrent(s.display, s.surface, s.surface, s.context)
                val ids = intArrayOf(s.colorTex, s.gradTexId, s.frontTexId)
                GLES20.glDeleteTextures(ids.size, ids, 0)
                if (s.depthRb != 0) GLES20.glDeleteRenderbuffers(1, intArrayOf(s.depthRb), 0)
                if (s.fbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(s.fbo), 0)
                val vbos = intArrayOf(s.vboId, s.quadVboId)
                GLES20.glDeleteBuffers(vbos.size, vbos, 0)
                if (s.program != 0) GLES20.glDeleteProgram(s.program)
                EGL14.eglMakeCurrent(
                    s.display,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT
                )
                if (s.surface !== EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(s.display, s.surface)
                if (s.context !== EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(s.display, s.context)
                EGL14.eglTerminate(s.display)
            }
        }
        s.display = EGL14.EGL_NO_DISPLAY
        s.context = EGL14.EGL_NO_CONTEXT
        s.surface = EGL14.EGL_NO_SURFACE
        s.program = 0
        s.fbo = 0
        s.colorTex = 0
        s.depthRb = 0
        s.fboW = 0
        s.fboH = 0
        s.gradTexId = 0
        s.frontTexId = 0
        s.vboId = 0
        s.quadVboId = 0
        s.lastFrontKey = null
        s.lastMeshKey = null
        s.reusableReadBuf = null
        s.reusableFloatBuf = null
        s.reusableFloatCap = 0
        s.initialized = false
    }

    private fun ensureGlInitializedLocked(): Boolean {
        val s = glState
        if (s.initialized) {
            return EGL14.eglMakeCurrent(s.display, s.surface, s.surface, s.context)
        }
        if (s.failed) return false

        return runCatching {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display === EGL14.EGL_NO_DISPLAY) {
                s.failed = true
                return@runCatching false
            }
            val vers = IntArray(2)
            if (!EGL14.eglInitialize(display, vers, 0, vers, 1)) {
                s.failed = true
                return@runCatching false
            }

            val cfgAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numCfg = IntArray(1)
            if (!EGL14.eglChooseConfig(display, cfgAttribs, 0, configs, 0, 1, numCfg, 0) || numCfg[0] <= 0 || configs[0] == null) {
                s.failed = true
                return@runCatching false
            }

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (context == null || context === EGL14.EGL_NO_CONTEXT) {
                s.failed = true
                return@runCatching false
            }

            val surfAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            val surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfAttribs, 0)
            if (surface == null || surface === EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroyContext(display, context)
                s.failed = true
                return@runCatching false
            }

            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
                EGL14.eglDestroySurface(display, surface)
                EGL14.eglDestroyContext(display, context)
                s.failed = true
                return@runCatching false
            }

            val vs = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
            val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
            if (vs == 0 || fs == 0) {
                if (vs != 0) GLES20.glDeleteShader(vs)
                if (fs != 0) GLES20.glDeleteShader(fs)
                s.failed = true
                return@runCatching false
            }
            val prog = GLES20.glCreateProgram()
            GLES20.glAttachShader(prog, vs)
            GLES20.glAttachShader(prog, fs)
            GLES20.glLinkProgram(prog)
            val linkStatus = IntArray(1)
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
            if (linkStatus[0] == 0) {
                GLES20.glDeleteProgram(prog)
                s.failed = true
                return@runCatching false
            }

            val texIds = IntArray(2)
            GLES20.glGenTextures(2, texIds, 0)
            val vboIds = IntArray(2)
            GLES20.glGenBuffers(2, vboIds, 0)
            val fboArr = IntArray(1)
            GLES20.glGenFramebuffers(1, fboArr, 0)

            s.display = display
            s.context = context
            s.surface = surface
            s.program = prog
            s.gradTexId = texIds[0]
            s.frontTexId = texIds[1]
            s.vboId = vboIds[0]
            s.quadVboId = vboIds[1]
            s.fbo = fboArr[0]

            s.uMvpLoc = GLES20.glGetUniformLocation(prog, "uMvpMatrix")
            s.uNormalMatLoc = GLES20.glGetUniformLocation(prog, "uNormalMatrix")
            s.aPosLoc = GLES20.glGetAttribLocation(prog, "aPosition")
            s.aNormLoc = GLES20.glGetAttribLocation(prog, "aNormal")
            s.aTexLoc = GLES20.glGetAttribLocation(prog, "aTexCoord")
            s.uTexLoc = GLES20.glGetUniformLocation(prog, "uTexture")
            s.uUseTexLoc = GLES20.glGetUniformLocation(prog, "uUseTexture")
            s.uSolidColLoc = GLES20.glGetUniformLocation(prog, "uSolidColor")
            s.uLightEnabledLoc = GLES20.glGetUniformLocation(prog, "uLightingEnabled")
            s.uIsSideMeshLoc = GLES20.glGetUniformLocation(prog, "uIsSideMesh")
            s.uLightDirLoc = GLES20.glGetUniformLocation(prog, "uLightDir")
            s.uLightStrengthLoc = GLES20.glGetUniformLocation(prog, "uLightStrength")
            s.uDepthZLoc = GLES20.glGetUniformLocation(prog, "uDepthZ")
            s.uSpecGainLoc = GLES20.glGetUniformLocation(prog, "uSpecGain")

            val maxTexArr = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTexArr, 0)
            s.glMaxTexSize = maxTexArr[0].takeIf { it >= 512 } ?: 2048

            s.initialized = true
            true
        }.getOrElse {
            s.failed = true
            false
        }
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) return 0
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun ensureFboSizeLocked(w: Int, h: Int) {
        val s = glState
        if (s.fboW == w && s.fboH == h && s.colorTex != 0 && s.depthRb != 0) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, s.fbo)
            return
        }
        if (s.colorTex != 0) GLES20.glDeleteTextures(1, intArrayOf(s.colorTex), 0)
        if (s.depthRb != 0) GLES20.glDeleteRenderbuffers(1, intArrayOf(s.depthRb), 0)

        val texArr = IntArray(1)
        GLES20.glGenTextures(1, texArr, 0)
        s.colorTex = texArr[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, s.colorTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)

        val rbArr = IntArray(1)
        GLES20.glGenRenderbuffers(1, rbArr, 0)
        s.depthRb = rbArr[0]
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, s.depthRb)
        GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, w, h)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, s.fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, s.colorTex, 0)
        GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, s.depthRb)

        s.fboW = w
        s.fboH = h
    }

    /**
     * Renders a true 3D solid mesh (extruded walls + caps when [extrudeDepth] > 0) and/or
     * perspective-projected textured surface (`frontBitmap`) using native OpenGL ES 2.0.
     *
     * Note: [rotZDeg] should be 0f (2D layer rotation is applied afterward on Android Canvas).
     */
    fun render3DObject(
        frontBitmap: Bitmap,
        texLeft: Float,
        texTop: Float,
        texW: Float,
        texH: Float,
        contours: List<ThreeDMeshBuilder.ContourLoop>,
        rotXDeg: Float,
        rotYDeg: Float,
        extrudeEnabled: Boolean,
        extrudeDepth: Int,
        extrudeAngleDeg: Int,
        isPerspective: Boolean,
        focalDistance: Float,
        sideColor: Int,
        sideGradient: GradientFill?,
        simulateLighting: Boolean,
        lightAngleDeg: Int,
        lightIntensityPct: Int,
        interactive: Boolean,
        frontKey: String? = null,
        meshKey: String? = null,
        displayZoom: Float = 1f
    ): Render3DResult? {
        if (frontBitmap.isRecycled || frontBitmap.width <= 0 || frontBitmap.height <= 0) return null

        val hasExtrusion = extrudeEnabled && extrudeDepth > 0 && contours.isNotEmpty()
        val hasTilt3D = (rotXDeg != 0f || rotYDeg != 0f)
        val xyStepScale = when {
            hasTilt3D -> 0.55f
            isPerspective -> 0.82f
            else -> 0.92f
        }
        val zStepScale = if (hasTilt3D) 2.4f else 4.2f
        val depthZ = if (hasExtrusion) extrudeDepth * zStepScale else 0f
        val angRad = extrudeAngleDeg * PI / 180.0
        val shiftX = if (hasExtrusion) cos(angRad).toFloat() * extrudeDepth * xyStepScale else 0f
        val shiftY = if (hasExtrusion) sin(angRad).toFloat() * extrudeDepth * xyStepScale else 0f

        val mesh = if (hasExtrusion) {
            val cachedMesh = meshKey?.let { RenderPools.glMeshCache.get(it) }
            cachedMesh ?: ThreeDMeshBuilder.buildExtrudedMesh(
                loops = contours,
                depthZ = depthZ,
                shiftX = shiftX,
                shiftY = shiftY,
                texLeft = texLeft,
                texTop = texTop,
                texW = texW,
                texH = texH,
                creaseAngleDeg = 44f,
                includeFrontAndBackCaps = true
            ).also { built ->
                if (meshKey != null && built.totalVertexCount > 0) {
                    RenderPools.glMeshCache.put(meshKey, built)
                }
            }
        } else {
            null
        }
        val quadFloats = ThreeDMeshBuilder.buildTiltedQuadMesh(
            left = texLeft,
            top = texTop,
            width = texW,
            height = texH,
            z = if (hasExtrusion) -0.15f else 0f,
            cols = 14,
            rows = 14
        )

        // Compute 3D bounding box corners and project to find exact screen-space world bounds
        var minX = texLeft
        var maxX = texLeft + texW
        var minY = texTop
        var maxY = texTop + texH
        if (hasExtrusion) {
            minX = min(minX, minX + shiftX)
            maxX = max(maxX, maxX + shiftX)
            minY = min(minY, minY + shiftY)
            maxY = max(maxY, maxY + shiftY)
        }
        val minZ = -1f
        val maxZ = depthZ + 1f

        val rxRad = rotXDeg * PI / 180.0
        val ryRad = rotYDeg * PI / 180.0
        val cx = cos(rxRad).toFloat()
        val sx = sin(rxRad).toFloat()
        val cy = cos(ryRad).toFloat()
        val sy = sin(ryRad).toFloat()

        // R = R_y * R_x matching ThreeDProjectionMath.computePerspectiveSliceMatrix
        val r00 = cy
        val r01 = sy * sx
        val r02 = -sy * cx
        val r10 = 0f
        val r11 = cx
        val r12 = sx
        val r20 = sy
        val r21 = -cy * sx
        val r22 = cy * cx

        val maxExtent = max(max(abs(minX), abs(maxX)), max(max(abs(minY), abs(maxY)), maxZ)).coerceAtLeast(32f)
        val safeFocal = max(focalDistance, maxExtent * 2.65f)

        var outMinX = Float.POSITIVE_INFINITY
        var outMaxX = Float.NEGATIVE_INFINITY
        var outMinY = Float.POSITIVE_INFINITY
        var outMaxY = Float.NEGATIVE_INFINITY
        var maxAbsRotZ = 16f

        val xs = floatArrayOf(minX, maxX)
        val ys = floatArrayOf(minY, maxY)
        val zs = floatArrayOf(minZ, maxZ)
        for (px in xs) {
            for (py in ys) {
                for (pz in zs) {
                    val rxv = r00 * px + r01 * py + r02 * pz
                    val ryv = r10 * px + r11 * py + r12 * pz
                    val rzv = r20 * px + r21 * py + r22 * pz
                    maxAbsRotZ = max(maxAbsRotZ, abs(rzv))
                    val w = if (isPerspective) (1f + rzv / safeFocal).coerceAtLeast(0.18f) else 1f
                    val sxProj = rxv / w
                    val syProj = ryv / w
                    if (sxProj < outMinX) outMinX = sxProj
                    if (sxProj > outMaxX) outMaxX = sxProj
                    if (syProj < outMinY) outMinY = syProj
                    if (syProj > outMaxY) outMaxY = syProj
                }
            }
        }

        val spanW = (outMaxX - outMinX).coerceAtLeast(4f)
        val spanH = (outMaxY - outMinY).coerceAtLeast(4f)
        val marginWorld = max(6f, max(spanW, spanH) * 0.03f)
        val worldLeft = outMinX - marginWorld
        val worldTop = outMinY - marginWorld
        val worldW = spanW + marginWorld * 2f
        val worldH = spanH + marginWorld * 2f

        val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
        val isExporting = exportDim > 0
        val zoomBoost = displayZoom.coerceIn(1f, if (isExporting) 8.0f else 2.0f)
        val maxOutDim = when {
            isExporting -> exportDim.coerceIn(1440, 8192)
            else -> (1440f * zoomBoost).roundToInt().coerceIn(1440, 2048)
        }
        val baseScale = min(
            if (isExporting) (1.85f * zoomBoost).coerceAtMost(8.0f) else (1.85f * zoomBoost).coerceAtMost(4.0f),
            maxOutDim.toFloat() / max(worldW, worldH)
        )
        val outW = (worldW * baseScale).roundToInt().coerceIn(8, maxOutDim)
        val outH = (worldH * baseScale).roundToInt().coerceIn(8, maxOutDim)

        val ssaaFactor = if (interactive && !isExporting) 1.0f else 2.0f

        val cxOut = worldLeft + worldW * 0.5f
        val cyOut = worldTop + worldH * 0.5f
        val halfW = worldW * 0.5f
        val halfH = worldH * 0.5f
        val zHalfSpan = max(600f, maxAbsRotZ * 2.15f)
        val invD = if (isPerspective) 1f / safeFocal else 0f

        // Column-major 4x4 MVP matrix: M = Proj * Rot
        // Row 0: x_clip = (rx - cxOut * w) / halfW = ((r00 - cxOut*invD*r20)*x + ... ) / halfW
        // Row 1: y_clip = (ry - cyOut * w) / halfH (directly top-down in glReadPixels!)
        // Row 2: z_clip = (rz / zHalfSpan) * w -> use linear in rz when !persp; in persp approximate w*rz/zHalfSpan?
        // Actually exact projective Z preserving depth order:
        // If z_clip = (rz / zHalfSpan) and w = 1 + rz * invD:
        // Note d(rz / (1 + rz*invD))/d(rz) = 1 / (1 + rz*invD)^2 > 0! So z_ndc is strictly monotonic in rz!
        // Thus Row 2 = [r20 / zHalfSpan, r21 / zHalfSpan, r22 / zHalfSpan, 0] guarantees |z_ndc| < 1 AND strict depth order!
        val mvpColMajor = floatArrayOf(
            // Column 0 (x)
            (r00 - cxOut * invD * r20) / halfW,
            (r10 - cyOut * invD * r20) / halfH,
            r20 / zHalfSpan,
            invD * r20,
            // Column 1 (y)
            (r01 - cxOut * invD * r21) / halfW,
            (r11 - cyOut * invD * r21) / halfH,
            r21 / zHalfSpan,
            invD * r21,
            // Column 2 (z)
            (r02 - cxOut * invD * r22) / halfW,
            (r12 - cyOut * invD * r22) / halfH,
            r22 / zHalfSpan,
            invD * r22,
            // Column 3 (w=1)
            -cxOut / halfW,
            -cyOut / halfH,
            0f,
            1f
        )
        val normalMatColMajor = floatArrayOf(
            r00, r10, r20,
            r01, r11, r21,
            r02, r12, r22
        )

        val lRad = lightAngleDeg * PI.toFloat() / 180f
        val lx = cos(lRad)
        val ly = sin(lRad)
        val lz = -0.68f
        val lLen = kotlin.math.sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(0.001f)
        val nlx = lx / lLen
        val nly = ly / lLen
        val nlz = lz / lLen
        val lightStrength = if (simulateLighting) (lightIntensityPct.coerceIn(0, 100) / 100f) else 0f

        var sideGradBmp: Bitmap? = null
        var fboW = outW
        var fboH = outH
        var pixelBuf: ByteBuffer? = null

        val ok = try {
            if (hasExtrusion && sideGradient != null) {
                sideGradBmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).also { gb ->
                    val gc = Canvas(gb)
                    val gp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                    gp.shader = ShapePathBuilder.createShader(sideGradient, 0f, 0f, 128f, 128f)
                    gc.drawRect(0f, 0f, 128f, 128f, gp)
                }
            }

            synchronized(glLock) {
                if (!ensureGlInitializedLocked()) return@synchronized false
                val s = glState

                val maxFboDim = min(max(2048, s.glMaxTexSize), if (isExporting) 8192 else 2400)
                val ssaaCapScale = min(ssaaFactor, maxFboDim.toFloat() / max(outW, outH).coerceAtLeast(1))
                fboW = (outW * ssaaCapScale).roundToInt().coerceIn(8, maxFboDim)
                fboH = (outH * ssaaCapScale).roundToInt().coerceIn(8, maxFboDim)
                val neededReadBytes = fboW * fboH * 4
                val existingReadBuf = s.reusableReadBuf
                val buf = if (existingReadBuf != null && existingReadBuf.capacity() >= neededReadBytes) {
                    existingReadBuf.clear()
                    existingReadBuf.limit(neededReadBytes)
                    existingReadBuf
                } else {
                    ByteBuffer.allocateDirect(neededReadBytes).order(ByteOrder.nativeOrder()).also {
                        s.reusableReadBuf = it
                    }
                }
                pixelBuf = buf

            ensureFboSizeLocked(fboW, fboH)
            GLES20.glViewport(0, 0, fboW, fboH)
            GLES20.glClearColor(0f, 0f, 0f, 0f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

            GLES20.glUseProgram(s.program)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glDepthFunc(GLES20.GL_LEQUAL)
            GLES20.glDisable(GLES20.GL_CULL_FACE)

            GLES20.glUniformMatrix4fv(s.uMvpLoc, 1, false, mvpColMajor, 0)
            GLES20.glUniformMatrix3fv(s.uNormalMatLoc, 1, false, normalMatColMajor, 0)
            GLES20.glUniform3f(s.uLightDirLoc, nlx, nly, nlz)
            GLES20.glUniform1f(s.uLightStrengthLoc, lightStrength)
            GLES20.glUniform1f(s.uDepthZLoc, max(1f, depthZ))

            val strideBytes = ThreeDMeshBuilder.FLOATS_PER_VERTEX * 4

            // Pass 1: Solid 3D Extruded Mesh (Side Walls + Back Cap + depth-prepass Front Cap)
            if (mesh != null && mesh.totalVertexCount > 0) {
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, s.vboId)
                if (meshKey == null || s.lastMeshKey != meshKey) {
                    val meshBuf = reuseDirectFloatBufferLocked(s, mesh.vertexData)
                    GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, mesh.vertexData.size * 4, meshBuf, GLES20.GL_DYNAMIC_DRAW)
                    s.lastMeshKey = meshKey
                }

                bindMeshAttributesLocked(s, strideBytes)

                GLES20.glDisable(GLES20.GL_BLEND)
                GLES20.glDepthMask(true)

                if (sideGradBmp != null) {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, s.gradTexId)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                    GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, sideGradBmp, 0)
                    GLES20.glUniform1i(s.uTexLoc, 0)
                    GLES20.glUniform1i(s.uUseTexLoc, 1)
                } else {
                    GLES20.glUniform1i(s.uUseTexLoc, 0)
                    val sr = Color.red(sideColor) / 255f
                    val sg = Color.green(sideColor) / 255f
                    val sb = Color.blue(sideColor) / 255f
                    GLES20.glUniform4f(s.uSolidColLoc, sr, sg, sb, 1f)
                }
                GLES20.glUniform1i(s.uIsSideMeshLoc, 1)
                GLES20.glUniform1i(s.uLightEnabledLoc, if (simulateLighting) 1 else 0)
                GLES20.glUniform1f(s.uSpecGainLoc, 0.28f)

                val frontOffset = 0
                val sideOffset = mesh.frontCapVertexCount
                val backOffset = sideOffset + mesh.sideWallVertexCount

                // Draw Side Walls + Back Cap with polygon offset to prevent coplanar Z-fighting against Front Quad
                GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL)
                GLES20.glPolygonOffset(1.0f, 1.0f)
                if (mesh.sideWallVertexCount > 0) {
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLES, sideOffset, mesh.sideWallVertexCount)
                }
                if (mesh.backCapVertexCount > 0) {
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLES, backOffset, mesh.backCapVertexCount)
                }
                GLES20.glDisable(GLES20.GL_POLYGON_OFFSET_FILL)

                // Depth-only pass on Front Cap at z = 0 so interior opaque cap occludes any oblique rear side wall
                // without bleeding a silhouette rim around anti-aliased front edges.
                if (mesh.frontCapVertexCount > 0) {
                    GLES20.glColorMask(false, false, false, false)
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLES, frontOffset, mesh.frontCapVertexCount)
                    GLES20.glColorMask(true, true, true, true)
                }
            }

            // Pass 2: Crisp Foreground Artwork Quad at z = -0.15 (or 0 if unextruded)
            val quadBuf = reuseDirectFloatBufferLocked(s, quadFloats)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, s.quadVboId)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, quadFloats.size * 4, quadBuf, GLES20.GL_DYNAMIC_DRAW)
            bindMeshAttributesLocked(s, strideBytes)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, s.frontTexId)
            if (frontKey == null || s.lastFrontKey != frontKey) {
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, frontBitmap, 0)
                s.lastFrontKey = frontKey
            }

            GLES20.glUniform1i(s.uTexLoc, 0)
            GLES20.glUniform1i(s.uUseTexLoc, 1)
            GLES20.glUniform1i(s.uIsSideMeshLoc, 0)
            GLES20.glUniform1i(s.uLightEnabledLoc, if (simulateLighting) 1 else 0)
            GLES20.glUniform1f(s.uSpecGainLoc, 0.12f)

            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFuncSeparate(
                GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA,
                GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA
            )
            GLES20.glDepthMask(!hasExtrusion)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, quadFloats.size / ThreeDMeshBuilder.FLOATS_PER_VERTEX)
            GLES20.glDepthMask(true)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)

                buf.rewind()
                GLES20.glReadPixels(0, 0, fboW, fboH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
                true
            }
        } catch (_: OutOfMemoryError) {
            RenderPools.trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
            System.gc()
            false
        } finally {
            if (sideGradBmp != null && !sideGradBmp.isRecycled) {
                sideGradBmp.recycle()
            }
        }
        val readBuf = pixelBuf
        if (!ok || readBuf == null) return null

        return try {
            readBuf.rewind()
            val hiResBmp = Bitmap.createBitmap(fboW, fboH, Bitmap.Config.ARGB_8888)
            hiResBmp.copyPixelsFromBuffer(readBuf)

            val finalBmp = if (fboW != outW || fboH != outH) {
                val downsampled = Bitmap.createScaledBitmap(hiResBmp, outW, outH, true)
                if (downsampled !== hiResBmp && !hiResBmp.isRecycled) {
                    hiResBmp.recycle()
                }
                downsampled
            } else {
                hiResBmp
            }

            Render3DResult(
                bitmap = finalBmp,
                worldLeft = worldLeft,
                worldTop = worldTop,
                worldWidth = worldW,
                worldHeight = worldH,
                isInteractivePreview = interactive
            )
        } catch (_: OutOfMemoryError) {
            RenderPools.trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
            System.gc()
            null
        }
    }

    private fun bindMeshAttributesLocked(s: GlContextState, strideBytes: Int) {
        GLES20.glEnableVertexAttribArray(s.aPosLoc)
        GLES20.glVertexAttribPointer(s.aPosLoc, 3, GLES20.GL_FLOAT, false, strideBytes, 0)
        GLES20.glEnableVertexAttribArray(s.aNormLoc)
        GLES20.glVertexAttribPointer(s.aNormLoc, 3, GLES20.GL_FLOAT, false, strideBytes, 3 * 4)
        GLES20.glEnableVertexAttribArray(s.aTexLoc)
        GLES20.glVertexAttribPointer(s.aTexLoc, 2, GLES20.GL_FLOAT, false, strideBytes, 6 * 4)
    }

    private fun reuseDirectFloatBufferLocked(s: GlContextState, data: FloatArray): FloatBuffer {
        val len = data.size
        val existing = s.reusableFloatBuf
        val fb = if (existing != null && s.reusableFloatCap >= len) {
            existing.clear()
            existing
        } else {
            ByteBuffer.allocateDirect(len * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .also {
                    s.reusableFloatBuf = it
                    s.reusableFloatCap = len
                }
        }
        fb.put(data)
        fb.flip()
        return fb
    }
}
