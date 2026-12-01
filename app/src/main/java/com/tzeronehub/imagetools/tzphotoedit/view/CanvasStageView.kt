package com.tzeronehub.imagetools.tzphotoedit.view

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.tzeronehub.imagetools.tzphotoedit.engine.BrushEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.CropBounds
import com.tzeronehub.imagetools.tzphotoedit.engine.CropHandle
import com.tzeronehub.imagetools.tzphotoedit.engine.CropZoomMath
import com.tzeronehub.imagetools.tzphotoedit.engine.CutoutEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.LayerTransformMath
import com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzeronehub.imagetools.tzphotoedit.engine.PixelLabRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.RenderCacheManager
import com.tzeronehub.imagetools.tzphotoedit.engine.RetouchEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.ShapeBuilderMode
import com.tzeronehub.imagetools.tzphotoedit.engine.SnapEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.VectorBooleanEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.WarpEngine
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger
import com.tzeronehub.imagetools.tzphotoedit.model.ArrowLayer
import com.tzeronehub.imagetools.tzphotoedit.model.BackgroundType
import com.tzeronehub.imagetools.tzphotoedit.model.BezierAnchor
import com.tzeronehub.imagetools.tzphotoedit.model.BezierLayer
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.DrawPoint
import com.tzeronehub.imagetools.tzphotoedit.model.DrawingLayer
import com.tzeronehub.imagetools.tzphotoedit.model.DrawingStroke
import com.tzeronehub.imagetools.tzphotoedit.model.GridState
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.MediaImportHelper
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.model.ShapeLayer
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer
import com.tzeronehub.imagetools.tzphotoedit.ui.PixelLoupeDrawer
import com.tzeronehub.imagetools.tzphotoedit.view.stage.StageOverlayRenderer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class CanvasStageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    data class BrushConfig(
        var color: Int = Color.parseColor("#FF3B30"),
        var width: Float = 30f,
        var blur: Float = 0f,
        var dashed: Boolean = false,
        var neon: Boolean = false,
        var fill: Boolean = false,
        var eraser: Boolean = false,
        var presetId: String = "hard",
        var hardness: Int = 70,
        var opacity: Int = 100,
        var flow: Int = 100
    )

    enum class StageToolMode {
        NORMAL,
        DRAW,
        PERSPECTIVE,
        MASK,
        BEZIER,
        BITMAP_ERASER,
        EYEDROPPER,
        CROP,
        WARP,
        CUTOUT,
        RETOUCH,
        SHADOW_OFFSET,
        SHAPE_BUILDER,
        SELECT_ARTBOARD
    }

    enum class ShadowDragTarget {
        NONE,
        DROP_SHADOW,
        INNER_SHADOW
    }

    data class WarpCommitResult(
        val uriString: String,
        val newX: Float,
        val newY: Float,
        val newW: Float,
        val newH: Float
    )

    data class CutoutCommitResult(
        val uriString: String,
        val newX: Float,
        val newY: Float,
        val newW: Float,
        val newH: Float
    )

    enum class CropTarget {
        IMAGE_LAYER,
        CANVAS
    }

    var suppressNextAutoFit: Boolean = false

    var project: ProjectState = ProjectState(id = "init")
        set(value) {
            val countChanged = field.effectiveArtboards().size != value.effectiveArtboards().size
            val activeChanged = field.activeArtboardId != value.activeArtboardId
            val dimsChanged = field.width != value.width || field.height != value.height
            field = value
            if (toolMode == StageToolMode.EYEDROPPER) {
                eyedropperBitmapDirty = true
            }
            val allowAutoFit = autoFit && !suppressNextAutoFit &&
                activePointers.isEmpty() &&
                dragMode != DragMode.MOVE_ARTBOARD &&
                dragMode != DragMode.RESIZE_ARTBOARD
            suppressNextAutoFit = false
            val shouldFitForChange = countChanged || (dimsChanged && !activeChanged && toolMode != StageToolMode.SELECT_ARTBOARD)
            if (shouldFitForChange && allowAutoFit && width > 0 && height > 0) {
                fitToScreen()
            } else {
                notifyViewportOrGridChanged()
                invalidate()
            }
        }

    var grid: GridState = GridState()
        set(value) {
            field = value
            notifyViewportOrGridChanged()
            invalidate()
        }

    var advancedGridTool: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) {
                    onActiveSnapGuidesChanged?.invoke(null, null)
                }
                notifyViewportOrGridChanged()
                invalidate()
            }
        }

    var isDarkTheme: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                workspaceDotsPaintCache = null
                invalidate()
            }
        }

    var gridEditMode: Boolean = false
        set(value) {
            field = value
            if (!value) {
                selectedGuideIndex = -1
            } else if (selectedGuideIndex < 0) {
                if (grid.hGuides.isNotEmpty()) {
                    selectedGuideIsHorizontal = true
                    selectedGuideIndex = 0
                } else if (grid.vGuides.isNotEmpty()) {
                    selectedGuideIsHorizontal = false
                    selectedGuideIndex = 0
                }
            }
            invalidate()
        }
    var selectedGuideIsHorizontal: Boolean = true
    var selectedGuideIndex: Int = -1
    var onGridChanged: ((GridState) -> Unit)? = null
    var onGuideSelected: ((Boolean, Int, Float) -> Unit)? = null

    var selectedLayerId: String? = null
        set(value) {
            field = value
            invalidate()
        }

    var selectedLayerIds: Set<String> = emptySet()
        set(value) {
            field = value
            invalidate()
        }

    var dragToSelectEnabled: Boolean = true

    private var lastTouchProjX: Float = 0f
    private var lastTouchProjY: Float = 0f
    private var lastTouchViewX: Float = 0f
    private var lastTouchViewY: Float = 0f
    private var moveAnchorProjX: Float = 0f
    private var moveAnchorProjY: Float = 0f
    private var pendingContextMenuRunnable: Runnable? = null
    private var doubleTapConsumedGesture: Boolean = false
    private var pendingMultiTapSingleId: String? = null
    private var activeArtboardContainedIds: Set<String>? = null

    private fun moveTouchSlopPx(): Float {
        return max(ViewConfiguration.get(context).scaledTouchSlop.toFloat(), dpPx(8f))
    }

    private fun cancelPendingContextMenu() {
        pendingContextMenuRunnable?.let { removeCallbacks(it) }
        pendingContextMenuRunnable = null
    }

    private fun scheduleContextMenuHold() {
        cancelPendingContextMenu()
        if (toolMode == StageToolMode.NORMAL && !zoomModeEnabled) {
            val ctxRunnable = Runnable {
                pendingContextMenuRunnable = null
                val movedDist = hypot(lastTouchViewX - touchStartViewX, lastTouchViewY - touchStartViewY)
                if (toolMode != StageToolMode.NORMAL || zoomModeEnabled) return@Runnable
                if (gestureActive || gestureWaitingAllUp || activePointers.size > 1) return@Runnable
                if (dragSlopPassed || movedDist >= dpPx(4f) || dragMode != DragMode.MOVE) return@Runnable
                if (activeSelectionHandle != LayerTransformMath.StageHandleHit.NONE) return@Runnable
                val (px, py) = viewToProject(touchStartViewX, touchStartViewY)
                val hit = hitTestLayer(px, py) ?: return@Runnable
                val gMap = project.groupMap()
                if (project.isLayerEffectivelyHidden(hit, gMap)) return@Runnable
                cancelSingleFingerInteractions()
                if (!(selectedLayerIds.size >= 2 && hit.id in selectedLayerIds)) {
                    selectedLayerIds = emptySet()
                    onLayerSelected?.invoke(hit.id)
                }
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                invalidate()
                onLayerLongPressContextMenu?.invoke(touchStartViewX, touchStartViewY)
            }
            pendingContextMenuRunnable = ctxRunnable
            postDelayed(ctxRunnable, 750L)
        }
    }

    var zoomModeEnabled: Boolean = false
        set(value) {
            field = value
            notifyZoomChanged()
            invalidate()
        }

    var artboardTransformUnlocked: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var activeEnteredGroupId: String? = null
    var onEnteredGroupChanged: ((String?) -> Unit)? = null
    var onLayerLongPressContextMenu: ((Float, Float) -> Unit)? = null

    var toolMode: StageToolMode = StageToolMode.NORMAL
        set(value) {
            val prev = field
            field = value
            if (prev != value &&
                value != StageToolMode.DRAW &&
                value != StageToolMode.BITMAP_ERASER &&
                value != StageToolMode.WARP &&
                value != StageToolMode.CUTOUT &&
                value != StageToolMode.RETOUCH
            ) {
                brushIndicatorPt = null
                brushPinLabel = null
            }
            if (value != StageToolMode.DRAW) {
                activeDrawPoints.clear()
                drawLastPt = null
            }
            if (value != StageToolMode.BITMAP_ERASER) {
                activeEraserPoints.clear()
                eraserLastLayerPt = null
                eraserStrokeAdded = false
            }
            if (value != StageToolMode.EYEDROPPER) {
                eyedropperX = Float.NaN
                eyedropperY = Float.NaN
                eyedropperDragging = false
                eyedropperBitmapDirty = false
                eyedropperBitmap?.recycle()
                eyedropperBitmap = null
            }
            if (value != StageToolMode.CROP) {
                activeCropHandle = CropHandle.NONE
            }
            if (value != StageToolMode.WARP) {
                warpActiveVertex = -1
                warpLastBmpPt = null
            }
            if (value != StageToolMode.CUTOUT) {
                cutoutPolyPts.clear()
                cutoutDragStartBmp = null
                cutoutDragCurBmp = null
                cutoutLastBrushBmp = null
                colorRangeLoupeActive = false
            }
            if (value != StageToolMode.RETOUCH) {
                retouchLastBmpPt = null
            }
            if (value != StageToolMode.SHADOW_OFFSET) {
                shadowDragging = false
            }
            if (value != StageToolMode.SHAPE_BUILDER) {
                shapeBuilderSession?.highlightedCellIds?.clear()
                shapeBuilderSession?.dragTrailPoints?.clear()
            }
            if (value != StageToolMode.SELECT_ARTBOARD) {
                activeArtboardDragId = null
                artboardTransformUnlocked = false
            } else if (prev != value) {
                artboardTransformUnlocked = false
            }
            invalidate()
        }

    var bezierActionMode: Int = 0 // 0 = Add Point, 1 = Edit/Drag Point, 2 = Move Shape
    val imageEraserConfig = BrushConfig(
        color = Color.WHITE,
        width = 30f,
        eraser = true,
        presetId = "hard",
        hardness = 70,
        opacity = 100,
        flow = 100
    )
    var bitmapEraserWidth: Float
        get() = imageEraserConfig.width
        set(value) {
            imageEraserConfig.width = value
        }

    var warpMode: WarpEngine.WarpMode = WarpEngine.WarpMode.BRUSH
    var warpSize: Float = 160f
    var warpStrength: Int = 50
    var warpOverlayVisible: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    private var warpTargetLayerId: String? = null
    private var warpSession: WarpEngine.WarpSession? = null
    private var warpActiveVertex: Int = -1
    private var warpLastBmpPt: PointF? = null
    private var warpHasChanges: Boolean = false

    var cutoutMode: CutoutEngine.CutoutMode = CutoutEngine.CutoutMode.LASSO
    var cutoutOp: CutoutEngine.SelectionOp = CutoutEngine.SelectionOp.NEW
    var cutoutTolerance: Int = 36
    var cutoutBrushRadius: Float = 36f
    var cutoutFeather: Int = 0
    var cutoutExpand: Int = 0
    var cutoutSmooth: Int = 0
    var cutoutContrast: Int = 0
    var cutoutOverlayVisible: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var onCutoutStateChanged: ((Boolean, Boolean) -> Unit)? = null
    var onPolygonPointsChanged: ((Int) -> Unit)? = null
    var cutoutHighContrastAnts: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    private var cutoutTargetLayerId: String? = null
    private var cutoutSession: CutoutEngine.CutoutSession? = null
    private val cutoutPolyPts = mutableListOf<PointF>()
    private var cutoutDragStartBmp: PointF? = null
    private var cutoutDragCurBmp: PointF? = null
    private var cutoutLastBrushBmp: PointF? = null
    private var colorRangeLoupeActive: Boolean = false
    private var colorRangeTouchViewX: Float = 0f
    private var colorRangeTouchViewY: Float = 0f
    private var colorRangeSampleBmpX: Int = 0
    private var colorRangeSampleBmpY: Int = 0
    private var colorRangeSampledColor: Int = Color.TRANSPARENT
    private var cutoutAntsPhase: Float = 0f
    private val cutoutJobGen = AtomicInteger(0)
    private val cutoutUndoStack = ArrayDeque<CutoutEngine.CutoutUndoSnapshot>()
    private val cutoutRedoStack = ArrayDeque<CutoutEngine.CutoutUndoSnapshot>()
    private var cutoutAntsRunning = false
    private val cutoutAntsRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow ||
                toolMode != StageToolMode.CUTOUT ||
                (cutoutSession?.hasMask != true && cutoutPolyPts.isEmpty() && cutoutDragStartBmp == null)
            ) {
                cutoutAntsRunning = false
                return
            }
            cutoutAntsPhase = (cutoutAntsPhase + 1.25f) % 28f
            invalidate()
            postDelayed(this, 45L)
        }
    }

    var retouchMode: RetouchEngine.RetouchMode = RetouchEngine.RetouchMode.DODGE
    var retouchSize: Float = 60f
    var retouchStrength: Int = 55
    var retouchOpacity: Int = 100
    var retouchOverlayVisible: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    private var retouchTargetLayerId: String? = null
    private var retouchSession: RetouchEngine.RetouchSession? = null
    private var retouchLastBmpPt: PointF? = null
    private var retouchDirtyBounds: RectF? = null

    val brushConfig = BrushConfig()
    private val pendingStrokes = mutableListOf<DrawingStroke>()
    private val activeDrawPoints = mutableListOf<DrawPoint>()
    private val activeEraserPoints = mutableListOf<DrawPoint>()
    private var liveDrawBitmap: Bitmap? = null
    private var liveDrawScale: Float = 1f
    private var liveDrawOriginX: Float = 0f
    private var liveDrawOriginY: Float = 0f
    private var liveDrawWorldW: Float = 1280f
    private var liveDrawWorldH: Float = 1280f
    private var liveDrawStampCounter: Int = 1
    private var currentStrokeSeed: Int = 1
    private var currentEraserSeed: Int = 1
    private var eraserLastLayerPt: DrawPoint? = null
    private var drawLastPt: DrawPoint? = null
    private var brushIndicatorPt: DrawPoint? = null
    private var brushPinLabel: String? = null

    private var activeSmartGuides: List<LayerTransformMath.SmartGuideLine> = emptyList()
    private var sizeSnapMatchedW: Boolean = false
    private var sizeSnapMatchedH: Boolean = false
    private var sizeSnapRefWBounds: LayerTransformMath.LayerBounds? = null
    private var sizeSnapRefHBounds: LayerTransformMath.LayerBounds? = null

    private var activePerspectiveIndex = -1
    private var activeVertexIndex = -1
    private var activeBezierPart = 0 // 0 = anchor, 1 = ctrlIn, 2 = ctrlOut, 3 = moveShape
    private var bezierMoveStartProjX = 0f
    private var bezierMoveStartProjY = 0f
    private var bezierMoveOrigX = 0f
    private var bezierMoveOrigY = 0f
    private var bezierSnapshotSent = false
    private var bezierClosingCandidate = false
    private var bezierTouchDownViewX = 0f
    private var bezierTouchDownViewY = 0f
    private var eyedropperX = Float.NaN
    private var eyedropperY = Float.NaN
    private var eyedropperColor = Color.WHITE
    private var eyedropperDragging = false
    private var eyedropperBitmapDirty = false
    private var eyedropperBitmap: Bitmap? = null

    var shadowDragTarget: ShadowDragTarget = ShadowDragTarget.NONE
    var onShadowOffsetChanged: ((Float, Float) -> Unit)? = null
    private var shadowDragging = false
    private var shadowOrigOffsetX = 0f
    private var shadowOrigOffsetY = 0f

    var onLayerSelected: ((String?) -> Unit)? = null
    var onMultiLayerSelected: ((Set<String>) -> Unit)? = null
    var onMultiLayersMoved: ((Map<String, Pair<Float, Float>>) -> Unit)? = null
    var onMultiLayersTransformed: ((List<CanvasLayer>) -> Unit)? = null
    var onArtboardSelected: ((String) -> Unit)? = null
    var onArtboardMoved: ((String, Float, Float, Set<String>?) -> Unit)? = null
    var onArtboardBoundsChanged: ((String, Float, Float, Int, Int) -> Unit)? = null
    var onShapeBuilderStateChanged: (() -> Unit)? = null
    var onBeforeTransform: (() -> Unit)? = null
    var onLayerTransform: ((CanvasLayer) -> Unit)? = null
    var onTransformEnd: (() -> Unit)? = null
    var onDoubleTapText: ((TextLayer) -> Unit)? = null
    var onDrawStrokeCountChanged: ((Int) -> Unit)? = null
    var onEyedropperColor: ((Int) -> Unit)? = null
    var onEyedropperCommit: ((Int) -> Unit)? = null
    var onEyedropperSampled: ((Float, Float, Int) -> Unit)? = null
    var onZoomChanged: ((Int, Boolean) -> Unit)? = null
    var onViewportOrGridChanged: (() -> Unit)? = null
    var onActiveSnapGuidesChanged: ((Float?, Float?) -> Unit)? = null
    var onDrawingActiveChanged: ((Boolean) -> Unit)? = null

    private var shapeBuilderSession: VectorBooleanEngine.ShapeBuilderSession? = null
    private var marqueeRect: RectF? = null
    private var multiMoveOrigins: Map<String, Pair<Float, Float>> = emptyMap()
    private var multiTransformOrigins: List<MultiSelectAndArtboardMath.LayerOriginSnapshot> = emptyList()
    private var multiGroupCx: Float = 0f
    private var multiGroupCy: Float = 0f
    private var multiGroupOrigCx: Float = 0f
    private var multiGroupOrigCy: Float = 0f
    private var multiGroupOrigW: Float = 0f
    private var multiGroupOrigH: Float = 0f
    private var multiGroupActiveW: Float = 0f
    private var multiGroupActiveH: Float = 0f
    private var multiGroupPreviewRot: Float = 0f
    private var multiScaleAnchorX: Float = 0f
    private var multiScaleAnchorY: Float = 0f
    private var multiScaleEdgeMode: Int = 0 // 0 = uniform corner, 1 = horiz edge, 2 = vert edge
    private var activeArtboardDragId: String? = null
    private var activeArtboardCorner: MultiSelectAndArtboardMath.ArtboardResizeCorner? = null
    private var origArtboardX: Float = 0f
    private var origArtboardY: Float = 0f
    private var origArtboardW: Int = 0
    private var origArtboardH: Int = 0
    private var artboardDragFrozen: Boolean = false
    private var artboardDragStageLeft: Float = 0f
    private var artboardDragStageTop: Float = 0f
    private var artboardDragBaseScale: Float = 1f

    var zoom: Float = 1f
        private set
    var panX: Float = 0f
        private set
    var panY: Float = 0f
        private set
    var autoFit: Boolean = true
        private set

    var cropTarget: CropTarget = CropTarget.CANVAS
        private set
    var cropRect: RectF = RectF(0f, 0f, 1280f, 1280f)
        private set
    var cropAspectRatio: Float? = null
        private set
    var cropManualMode: Boolean = true
        private set
    var straightenAngle: Float = 0f
        private set

    private var activeCropHandle = CropHandle.NONE
    private var cropDragStartX = 0f
    private var cropDragStartY = 0f
    private var cropRectStart = CropBounds(0f, 0f, 1280f, 1280f)
    private var hasManualCropSelection = false
    private var cropDraggingNewRect = false
    private val artboardTitleHitRects = ArrayList<Pair<String, RectF>>(8)
    private var pendingTitleArtboardId: String? = null
    private var pendingTitleDownX = 0f
    private var pendingTitleDownY = 0f

    private val activePointers = LinkedHashMap<Int, Pair<Float, Float>>()
    private var gestureActive = false
    private var gestureWaitingAllUp = false
    private var gesturePid0 = -1
    private var gesturePid1 = -1
    private var gestureInitialDist = 1f
    private var gestureInitialZoom = 1f
    private var gestureInitialPanX = 0f
    private var gestureInitialPanY = 0f
    private var gestureStartMidX = 0f
    private var gestureStartMidY = 0f
    private var gestureAnchorImgX = 0f
    private var gestureAnchorImgY = 0f
    private var gesturePrevDist = 1f
    private var gesturePrevMidX = 0f
    private var gesturePrevMidY = 0f
    private var lastNotifiedZoomPct: Int = -1
    private var lastNotifiedZoomVisible: Boolean? = null

    private var baseScale = 1f
    private var stageLeft = 0f
    private var stageTop = 0f

    private enum class DragMode {
        NONE, MOVE, RESIZE_CORNER, RESIZE_LEFT, RESIZE_RIGHT, RESIZE_TOP, RESIZE_BOTTOM, ROTATE,
        PAN, MOVE_GUIDE, MARQUEE, MOVE_ARTBOARD, RESIZE_ARTBOARD,
        MULTI_RESIZE_CORNER, MULTI_ROTATE
    }

    private var dragMode = DragMode.NONE
    private var activeSelectionHandle = LayerTransformMath.StageHandleHit.NONE
    private var emptyTapPending = false
    private var dragSnapshotSent = false
    private var dragSlopPassed = false
    private var touchStartViewX = 0f
    private var touchStartViewY = 0f
    private var touchStartProjX = 0f
    private var touchStartProjY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var cutoutPendingTap = false
    private var cutoutTapStartViewX = 0f
    private var cutoutTapStartViewY = 0f
    private var cutoutBrushMoved = false
    private var retouchStartViewX = 0f
    private var retouchStartViewY = 0f
    private var retouchMoved = false
    private var origLayerX = 0f
    private var origLayerY = 0f
    private var origLayerW = 0f
    private var origLayerH = 0f
    private var origRot = 0f
    private var origFontSize = 0f
    private var origAspect = 1f
    private var origLocalX = 1f
    private var origLocalY = 1f
    private var origTouchAngleDeg = 0f
    private var origHandleEdgeOffsetX = 0f
    private var origHandleEdgeOffsetY = 0f
    private val tempPath = Path()
    private val tempStageRect = RectF()
    private val tempStageRadii8 = FloatArray(8)
    private val tempOverrideBitmaps = HashMap<String, Bitmap>(2)
    private val tempOverrideSizes = HashMap<String, Pair<Float, Float>>(2)
    private val tempOverrideRotations = HashMap<String, Float>(2)
    private val tempEffHiddenIds = HashSet<String>(16)
    private val tempHitQuadXY = FloatArray(8)
    private val tempSelectableLayers = ArrayList<CanvasLayer>(32)
    private val tempTitleHitRectsForMath = ArrayList<Pair<String, MultiSelectAndArtboardMath.BoundsRect>>(8)
    private var lastEraserUpdateMs: Long = 0L
    private var eraserStrokeAdded = false
    private val overlayRenderer = StageOverlayRenderer()
    private val asyncFrameListener: () -> Unit = { postInvalidateOnAnimation() }

    private val checkerPaint: Paint by lazy {
        val tile = 32
        val half = tile / 2
        val bmp = Bitmap.createBitmap(tile, tile, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val light = Paint().apply { color = Color.parseColor("#FFFFFF") }
        val dark = Paint().apply { color = Color.parseColor("#D9D9D9") }
        c.drawRect(0f, 0f, half.toFloat(), half.toFloat(), light)
        c.drawRect(half.toFloat(), 0f, tile.toFloat(), half.toFloat(), dark)
        c.drawRect(0f, half.toFloat(), half.toFloat(), tile.toFloat(), dark)
        c.drawRect(half.toFloat(), half.toFloat(), tile.toFloat(), tile.toFloat(), light)
        Paint().apply {
            shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }
    private var workspaceDotsPaintCache: Paint? = null
    private fun getWorkspaceDotsPaint(): Paint {
        workspaceDotsPaintCache?.let { return it }
        val spacing = kotlin.math.round(22f * resources.displayMetrics.density).toInt().coerceAtLeast(16)
        val dotRadius = (1.1f * resources.displayMetrics.density).coerceAtLeast(1.2f)
        val bmp = Bitmap.createBitmap(spacing, spacing, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(if (isDarkTheme) Color.parseColor("#121212") else Color.parseColor("#FAFAFA"))
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDarkTheme) Color.argb(40, 255, 255, 255) else Color.argb(46, 127, 127, 127)
            style = Paint.Style.FILL
        }
        c.drawCircle(spacing * 0.5f, spacing * 0.5f, dotRadius, dotPaint)
        return Paint().apply {
            shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }.also { workspaceDotsPaintCache = it }
    }
    private val loupeDrawer: PixelLoupeDrawer by lazy {
        PixelLoupeDrawer(resources.displayMetrics.density)
    }
    private val stageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = Color.parseColor("#B4B4B4")
    }

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            cancelPendingContextMenu()
            if (gestureActive || gestureWaitingAllUp || activePointers.size > 1) return false
            if (zoomModeEnabled) {
                doubleTapConsumedGesture = true
                cancelSingleFingerInteractions()
                resetZoomToFit()
                return true
            }
            if (toolMode != StageToolMode.NORMAL) return false
            val (px, py) = viewToProject(e.x, e.y)
            val hit = hitTestLayer(px, py) ?: return false
            doubleTapConsumedGesture = true
            cancelSingleFingerInteractions()
            val gMap = project.groupMap()
            if (hit.groupId != null && hit.groupId in gMap) {
                val targetGroupId = hit.groupId
                if (activeEnteredGroupId != targetGroupId) {
                    activeEnteredGroupId = targetGroupId
                    selectedLayerIds = emptySet()
                    onEnteredGroupChanged?.invoke(targetGroupId)
                    onLayerSelected?.invoke(hit.id)
                    invalidate()
                    return true
                }
            }
            if (hit is TextLayer && !project.isLayerEffectivelyLocked(hit, gMap)) {
                if (!(selectedLayerId == hit.id && selectedLayerIds.isEmpty())) {
                    selectedLayerIds = emptySet()
                    onLayerSelected?.invoke(hit.id)
                }
                onDoubleTapText?.invoke(hit)
                return true
            }
            if (!project.isLayerEffectivelyHidden(hit, gMap)) {
                if (!(selectedLayerId == hit.id && selectedLayerIds.isEmpty())) {
                    selectedLayerIds = emptySet()
                    onLayerSelected?.invoke(hit.id)
                    invalidate()
                }
            }
            return true
        }
    })

    init {
        gestureDetector.setIsLongpressEnabled(false)
    }

    private fun dpPx(dpVal: Float): Float = dpVal * context.resources.displayMetrics.density

    private fun uiDensityScale(): Float = (context.resources.displayMetrics.density / 2f).coerceIn(1f, 1.8f)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        RenderCacheManager.addAsyncFrameListener(asyncFrameListener)
        syncCutoutAntsLoop()
    }

    override fun onDetachedFromWindow() {
        cancelPendingContextMenu()
        removeCallbacks(cutoutAntsRunnable)
        cutoutAntsRunning = false
        cutoutJobGen.incrementAndGet()
        RenderCacheManager.setInteractiveDrag(false)
        shadowDragging = false
        dragSnapshotSent = false
        RenderCacheManager.removeAsyncFrameListener(asyncFrameListener)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0 && autoFit) {
            fitToScreen()
        } else if (w > 0 && h > 0) {
            notifyViewportOrGridChanged()
        }
    }

    fun getViewportMetrics(): FloatArray {
        updateStageMetrics()
        val ab = project.activeArtboard()
        return floatArrayOf(
            stageLeft + ab.x * baseScale,
            stageTop + ab.y * baseScale,
            baseScale,
            ab.width.toFloat(),
            ab.height.toFloat()
        )
    }

    fun computeSelectionViewBoundsRect(): RectF? {
        updateStageMetrics()
        val gMap = project.groupMap()
        val worldBounds = if (selectedLayerIds.size >= 2) {
            val vis = project.layers.filter {
                it.id in selectedLayerIds && !project.isLayerEffectivelyHidden(it, gMap)
            }
            MultiSelectAndArtboardMath.computeLayersUnionBounds(vis)
        } else {
            val sel = project.layers.firstOrNull { it.id == selectedLayerId }
            if (sel != null && !project.isLayerEffectivelyHidden(sel, gMap)) {
                MultiSelectAndArtboardMath.computeLayerAabb(sel)
            } else {
                null
            }
        } ?: return null
        return RectF(
            stageLeft + worldBounds.left * baseScale,
            stageTop + worldBounds.top * baseScale,
            stageLeft + worldBounds.right * baseScale,
            stageTop + worldBounds.bottom * baseScale
        )
    }

    private fun notifyViewportOrGridChanged() {
        if (width <= 0 || height <= 0) return
        updateStageMetrics()
        onViewportOrGridChanged?.invoke()
    }

    private fun notifyZoomChanged() {
        val fitScale = computeFitScale(width.toFloat(), height.toFloat())
        val pct = if (fitScale > 0.0001f) {
            ((zoom / fitScale) * 100f).roundToIntCompat().coerceIn(5, 3200)
        } else {
            100
        }
        val visible = zoomModeEnabled || !autoFit || abs(zoom - fitScale) > 0.01f
        if (pct != lastNotifiedZoomPct || visible != lastNotifiedZoomVisible) {
            lastNotifiedZoomPct = pct
            lastNotifiedZoomVisible = visible
            onZoomChanged?.invoke(pct, visible)
        }
    }

    private fun Float.roundToIntCompat(): Int = kotlin.math.round(this).toInt()

    private fun computeFitScale(vw: Float, vh: Float): Float {
        val ws = project.workspaceBounds()
        return CropZoomMath.computeFitZoom(
            viewportW = vw,
            viewportH = vh,
            imageW = ws.width.coerceAtLeast(1f),
            imageH = ws.height.coerceAtLeast(1f)
        )
    }

    private fun clampPan() {
        val vw = width.toFloat().coerceAtLeast(1f)
        val vh = height.toFloat().coerceAtLeast(1f)
        val ws = project.workspaceBounds()
        val (cx, cy) = CropZoomMath.clampPan(
            panX = panX,
            panY = panY,
            viewportW = vw,
            viewportH = vh,
            imageW = ws.width.coerceAtLeast(1f),
            imageH = ws.height.coerceAtLeast(1f),
            zoom = zoom
        )
        panX = cx
        panY = cy
    }

    fun fitToScreen() {
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f) {
            autoFit = true
            return
        }
        zoom = computeFitScale(vw, vh)
        panX = 0f
        panY = 0f
        autoFit = true
        notifyZoomChanged()
        notifyViewportOrGridChanged()
        invalidate()
    }

    fun zoomAt(viewX: Float, viewY: Float, targetZoom: Float) {
        val vw = width.toFloat().coerceAtLeast(1f)
        val vh = height.toFloat().coerceAtLeast(1f)
        val ws = project.workspaceBounds()
        val iw = ws.width.coerceAtLeast(1f)
        val ih = ws.height.coerceAtLeast(1f)
        val next = CropZoomMath.zoomAnchoredAt(
            focusViewX = viewX,
            focusViewY = viewY,
            targetZoom = targetZoom,
            viewportW = vw,
            viewportH = vh,
            imageW = iw,
            imageH = ih,
            currentZoom = zoom,
            currentPanX = panX,
            currentPanY = panY
        )
        zoom = next.zoom
        panX = next.panX
        panY = next.panY
        autoFit = false
        clampPan()
        notifyZoomChanged()
        notifyViewportOrGridChanged()
        invalidate()
    }

    fun zoomIn() {
        zoomAt(width * 0.5f, height * 0.5f, zoom * 1.25f)
    }

    fun zoomOut() {
        zoomAt(width * 0.5f, height * 0.5f, zoom / 1.25f)
    }

    fun zoomTo100() {
        zoomAt(width * 0.5f, height * 0.5f, 1f)
    }

    fun resetZoomToFit() {
        fitToScreen()
    }

    fun resetZoom() {
        fitToScreen()
    }

    fun getCropImageDimensions(): Pair<Float, Float> {
        return if (cropTarget == CropTarget.IMAGE_LAYER) {
            val sel = project.layers.firstOrNull { it.id == selectedLayerId } as? ImageLayer
            if (sel != null) {
                sel.width.coerceAtLeast(1f) to sel.height.coerceAtLeast(1f)
            } else {
                val ab = project.activeArtboard()
                ab.width.toFloat().coerceAtLeast(1f) to ab.height.toFloat().coerceAtLeast(1f)
            }
        } else {
            val ab = project.activeArtboard()
            ab.width.toFloat().coerceAtLeast(1f) to ab.height.toFloat().coerceAtLeast(1f)
        }
    }

    fun initCrop(target: CropTarget) {
        cropTarget = target
        val (imgW, imgH) = getCropImageDimensions()
        cropRect = RectF(0f, 0f, imgW, imgH)
        cropAspectRatio = null
        cropManualMode = true
        hasManualCropSelection = false
        cropDraggingNewRect = false
        straightenAngle = 0f
        activeCropHandle = CropHandle.NONE
        toolMode = StageToolMode.CROP
        invalidate()
    }

    fun enableManualCropMode() {
        val (imgW, imgH) = getCropImageDimensions()
        cropManualMode = true
        cropAspectRatio = null
        hasManualCropSelection = false
        cropDraggingNewRect = false
        cropRect = RectF(0f, 0f, imgW, imgH)
        activeCropHandle = CropHandle.NONE
        invalidate()
    }

    fun setCropAspectRatio(ratio: Float?) {
        cropManualMode = false
        hasManualCropSelection = false
        cropDraggingNewRect = false
        cropAspectRatio = ratio
        val (imgW, imgH) = getCropImageDimensions()
        val fitted = CropZoomMath.aspectRatioRect(imgW, imgH, ratio)
        cropRect.set(fitted.left, fitted.top, fitted.right, fitted.bottom)
        invalidate()
    }

    fun setStraightenAngle(deg: Float) {
        straightenAngle = deg.coerceIn(-45f, 45f)
        invalidate()
    }

    fun resetCrop() {
        val (imgW, imgH) = getCropImageDimensions()
        cropRect = RectF(0f, 0f, imgW, imgH)
        cropAspectRatio = null
        cropManualMode = true
        hasManualCropSelection = false
        cropDraggingNewRect = false
        straightenAngle = 0f
        activeCropHandle = CropHandle.NONE
        invalidate()
    }

    fun clearCropState() {
        cropAspectRatio = null
        hasManualCropSelection = false
        cropDraggingNewRect = false
        straightenAngle = 0f
        activeCropHandle = CropHandle.NONE
        if (toolMode == StageToolMode.CROP) {
            toolMode = StageToolMode.NORMAL
        }
        invalidate()
    }

    private fun ensureLiveDrawBitmap(): Bitmap? {
        val ws = project.workspaceBounds()
        val ww = ws.width.coerceAtLeast(1f)
        val wh = ws.height.coerceAtLeast(1f)
        val s = min(1f, 1600f / max(ww, wh))
        var bw = (ww * s).roundToInt().coerceIn(64, 1600)
        var bh = (wh * s).roundToInt().coerceIn(64, 1600)
        val originChanged = liveDrawOriginX != ws.left || liveDrawOriginY != ws.top ||
            liveDrawWorldW != ww || liveDrawWorldH != wh
        liveDrawOriginX = ws.left
        liveDrawOriginY = ws.top
        liveDrawWorldW = ww
        liveDrawWorldH = wh
        val cur = liveDrawBitmap
        if (cur != null && !cur.isRecycled && cur.width == bw && cur.height == bh && !originChanged) {
            liveDrawScale = bw.toFloat() / ww
            return cur
        }
        cur?.recycle()
        liveDrawBitmap = null
        for (attempt in 0..2) {
            try {
                liveDrawScale = bw.toFloat() / ww
                return Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { liveDrawBitmap = it }
            } catch (_: OutOfMemoryError) {
                RenderCacheManager.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                bw = (bw / 2).coerceAtLeast(64)
                bh = (bh / 2).coerceAtLeast(64)
            }
        }
        return null
    }

    private fun rebuildLiveDrawBitmap() {
        val bmp = ensureLiveDrawBitmap() ?: return
        if (bmp.isRecycled) return
        val c = Canvas(bmp)
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        c.save()
        c.scale(liveDrawScale, liveDrawScale)
        c.translate(-liveDrawOriginX, -liveDrawOriginY)
        for (st in pendingStrokes) {
            PixelLabRenderer.drawStroke(c, st, 1f)
        }
        c.restore()
    }

    fun undoPendingStroke() {
        if (pendingStrokes.isNotEmpty()) {
            pendingStrokes.removeAt(pendingStrokes.lastIndex)
            rebuildLiveDrawBitmap()
            onDrawStrokeCountChanged?.invoke(pendingStrokes.size)
            invalidate()
        }
    }

    fun clearPendingDrawing() {
        pendingStrokes.clear()
        activeDrawPoints.clear()
        drawLastPt = null
        brushIndicatorPt = null
        liveDrawBitmap?.recycle()
        liveDrawBitmap = null
        onDrawStrokeCountChanged?.invoke(0)
        invalidate()
    }

    fun finishDrawingLayer(): DrawingLayer? {
        if (pendingStrokes.isEmpty()) {
            clearPendingDrawing()
            return null
        }
        val b = LayerTransformMath.computeTightStrokeBounds(pendingStrokes, minBoxSize = 24f)
        val left = b[0]
        val top = b[1]
        val tightW = b[2]
        val tightH = b[3]
        val normalizedStrokes = pendingStrokes.map { st ->
            st.copy(points = st.points.map { pt -> DrawPoint(pt.x - left, pt.y - top) })
        }
        val layer = DrawingLayer(
            id = "draw_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
            name = "Drawing",
            x = left + tightW * 0.5f,
            y = top + tightH * 0.5f,
            width = tightW,
            height = tightH,
            sourceWidth = tightW,
            sourceHeight = tightH,
            strokes = normalizedStrokes
        )
        pendingStrokes.clear()
        activeDrawPoints.clear()
        drawLastPt = null
        brushIndicatorPt = null
        liveDrawBitmap?.recycle()
        liveDrawBitmap = null
        onDrawStrokeCountChanged?.invoke(0)
        invalidate()
        return layer
    }

    fun initWarp(layer: ImageLayer): Boolean {
        clearWarpState()
        val loaded = PixelLabRenderer.loadHighResBitmap(context, layer.uriString, 3072) ?: return false
        val ab = project.activeArtboard()
        warpMode = WarpEngine.WarpMode.BRUSH
        warpOverlayVisible = true
        warpTargetLayerId = layer.id
        warpSession = try {
            WarpEngine.createSession(
                src = loaded,
                layerW = layer.width,
                layerH = layer.height,
                canvasW = ab.width.toFloat(),
                canvasH = ab.height.toFloat()
            )
        } catch (_: OutOfMemoryError) {
            RenderCacheManager.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
            null
        }
        if (!loaded.isRecycled) loaded.recycle()
        if (warpSession == null) {
            warpTargetLayerId = null
            return false
        }
        warpHasChanges = false
        invalidate()
        return true
    }

    fun switchWarpMode(mode: WarpEngine.WarpMode) {
        val sess = warpSession ?: return
        if (warpMode == mode) return
        if (mode == WarpEngine.WarpMode.PAPER) {
            val (sub, rect) = WarpEngine.buildPaperSourceFromWork(sess)
            if (!sess.paperSrcBmp.isRecycled) sess.paperSrcBmp.recycle()
            sess.paperSrcBmp = sub
            sess.imgRectInBmp.set(rect)
            sess.gridPts.clear()
            sess.gridPts.addAll(WarpEngine.createGridForRect(rect))
        } else {
            sess.gridPts.clear()
            sess.gridPts.addAll(WarpEngine.createGridForRect(sess.imgRectInBmp))
        }
        warpMode = mode
        brushIndicatorPt = null
        brushPinLabel = null
        invalidate()
    }

    fun showBrushCenterPreview(diameterPx: Float, label: String? = "${diameterPx.roundToInt()} px") {
        val vw = width.toFloat().coerceAtLeast(1f)
        val vh = height.toFloat().coerceAtLeast(1f)
        val (cx, cy) = viewToProject(vw * 0.5f, vh * 0.5f)
        brushIndicatorPt = DrawPoint(cx, cy)
        brushPinLabel = label
        invalidate()
    }

    fun hideBrushCenterPreview() {
        brushIndicatorPt = null
        brushPinLabel = null
        invalidate()
    }

    fun resetWarp() {
        val sess = warpSession ?: return
        val c = Canvas(sess.workBmp)
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        c.drawBitmap(sess.initialPaddedBmp, 0f, 0f, null)
        val loaded = warpTargetLayerId?.let { id ->
            project.layers.firstOrNull { it.id == id } as? ImageLayer
        }?.let { PixelLabRenderer.loadHighResBitmap(context, it.uriString, 3072) }
        if (loaded != null) {
            val imgW = (sess.origLayerW * (sess.workBmp.width / sess.paddedCanvasW)).roundToInt().coerceAtLeast(8)
            val imgH = (sess.origLayerH * (sess.workBmp.height / sess.paddedCanvasH)).roundToInt().coerceAtLeast(8)
            val left = (sess.workBmp.width - imgW) * 0.5f
            val top = (sess.workBmp.height - imgH) * 0.5f
            sess.imgRectInBmp.set(left, top, left + imgW, top + imgH)
            if (!sess.paperSrcBmp.isRecycled) sess.paperSrcBmp.recycle()
            sess.paperSrcBmp = try {
                Bitmap.createScaledBitmap(loaded, imgW, imgH, true)
            } catch (_: OutOfMemoryError) {
                RenderCacheManager.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                try {
                    Bitmap.createScaledBitmap(loaded, (imgW / 2).coerceAtLeast(8), (imgH / 2).coerceAtLeast(8), true)
                } catch (_: OutOfMemoryError) {
                    Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
                }
            }
            if (!loaded.isRecycled) loaded.recycle()
        }
        sess.gridPts.clear()
        sess.gridPts.addAll(WarpEngine.createGridForRect(sess.imgRectInBmp))
        warpHasChanges = false
        invalidate()
    }

    fun commitWarp(): WarpCommitResult? {
        val sess = warpSession
        val targetId = warpTargetLayerId
        val layer = project.layers.firstOrNull { it.id == targetId } as? ImageLayer
        val changed = warpHasChanges
        val result = if (changed && sess != null && layer != null && !sess.workBmp.isRecycled) {
            val trimmed = WarpEngine.trimAndMeasureResult(sess, layer.flipH, layer.flipV, layer.rotation)
            val path = WarpEngine.saveWarpedBitmap(context, trimmed.trimmedBmp)
            if (!trimmed.trimmedBmp.isRecycled) trimmed.trimmedBmp.recycle()
            if (path != null) {
                WarpCommitResult(
                    uriString = path,
                    newX = layer.x + trimmed.centerOffsetCanvasX,
                    newY = layer.y + trimmed.centerOffsetCanvasY,
                    newW = trimmed.newCanvasW,
                    newH = trimmed.newCanvasH
                )
            } else null
        } else null
        clearWarpState()
        return result
    }

    fun clearWarpState() {
        warpSession?.let { s ->
            if (!s.initialPaddedBmp.isRecycled) s.initialPaddedBmp.recycle()
            if (!s.workBmp.isRecycled) s.workBmp.recycle()
            if (!s.paperSrcBmp.isRecycled) s.paperSrcBmp.recycle()
        }
        warpSession = null
        warpTargetLayerId = null
        warpActiveVertex = -1
        warpLastBmpPt = null
        warpHasChanges = false
        warpOverlayVisible = true
        brushIndicatorPt = null
        brushPinLabel = null
        if (toolMode == StageToolMode.WARP) {
            toolMode = StageToolMode.NORMAL
        }
        invalidate()
    }

    // ---- Cutout Session API ----
    private fun syncCutoutAntsLoop() {
        val needsAnim = isAttachedToWindow &&
            toolMode == StageToolMode.CUTOUT &&
            (cutoutSession?.hasMask == true || cutoutPolyPts.isNotEmpty() || cutoutDragStartBmp != null)
        if (needsAnim && !cutoutAntsRunning) {
            cutoutAntsRunning = true
            removeCallbacks(cutoutAntsRunnable)
            postDelayed(cutoutAntsRunnable, 45L)
        } else if (!needsAnim && cutoutAntsRunning) {
            cutoutAntsRunning = false
            removeCallbacks(cutoutAntsRunnable)
        }
    }

    private fun pushCutoutUndoSnapshot() {
        val sess = cutoutSession ?: return
        val snap = CutoutEngine.captureSnapshot(sess) ?: return
        if (cutoutUndoStack.size >= 20) {
            cutoutUndoStack.removeFirst()
        }
        cutoutUndoStack.addLast(snap)
        cutoutRedoStack.clear()
    }

    fun canUndoCutout(): Boolean = cutoutUndoStack.isNotEmpty()
    fun canRedoCutout(): Boolean = cutoutRedoStack.isNotEmpty()

    fun undoCutoutStep(): Boolean {
        val sess = cutoutSession ?: return false
        val snap = if (cutoutUndoStack.isNotEmpty()) cutoutUndoStack.removeLast() else return false
        CutoutEngine.captureSnapshot(sess)?.let { cutoutRedoStack.addLast(it) }
        if (!CutoutEngine.restoreSnapshot(sess, snap)) return false
        onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
        syncCutoutAntsLoop()
        invalidate()
        return true
    }

    fun redoCutoutStep(): Boolean {
        val sess = cutoutSession ?: return false
        val snap = if (cutoutRedoStack.isNotEmpty()) cutoutRedoStack.removeLast() else return false
        CutoutEngine.captureSnapshot(sess)?.let { cutoutUndoStack.addLast(it) }
        if (!CutoutEngine.restoreSnapshot(sess, snap)) return false
        onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
        syncCutoutAntsLoop()
        invalidate()
        return true
    }

    fun initCutout(layer: ImageLayer): Boolean {
        clearCutoutState()
        val loaded = PixelLabRenderer.loadHighResBitmap(context, layer.uriString, 3072) ?: return false
        cutoutTargetLayerId = layer.id
        cutoutOverlayVisible = true
        val sess = try {
            CutoutEngine.createSession(loaded)
        } catch (_: OutOfMemoryError) {
            RenderCacheManager.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
            null
        }
        if (!loaded.isRecycled) loaded.recycle()
        if (sess == null) {
            cutoutTargetLayerId = null
            return false
        }
        // Allow cutout selections freely anywhere on the layer, including parts extending outside the artboard
        sess.canvasAllowedMask = null
        cutoutSession = sess
        cutoutFeather = 0
        cutoutExpand = 0
        cutoutSmooth = 0
        cutoutContrast = 0
        cutoutPolyPts.clear()
        cutoutUndoStack.clear()
        cutoutRedoStack.clear()
        onPolygonPointsChanged?.invoke(0)
        onCutoutStateChanged?.invoke(false, false)
        syncCutoutAntsLoop()
        invalidate()
        return true
    }

    fun hasCutoutSelection(): Boolean = cutoutSession?.hasMask == true
    fun hasCutoutImageChanges(): Boolean = cutoutSession?.hasImageChanges == true
    fun cutoutPolyPointCount(): Int = cutoutPolyPts.size

    private fun applyPendingCutoutModifiers(sess: CutoutEngine.CutoutSession) {
        if (cutoutFeather > 0 || cutoutExpand != 0 || cutoutSmooth > 0 || cutoutContrast > 0) {
            CutoutEngine.applyMaskModifiers(sess, cutoutFeather, cutoutExpand, cutoutSmooth, cutoutContrast)
        }
    }

    fun closePolygonCutoutSelection(pushUndo: Boolean = true): Boolean {
        val sess = cutoutSession ?: return false
        if (cutoutPolyPts.size < 3) return false
        if (pushUndo) pushCutoutUndoSnapshot()
        val pts = cutoutPolyPts.toList()
        cutoutPolyPts.clear()
        onPolygonPointsChanged?.invoke(0)
        CutoutEngine.applyPathSelection(sess, cutoutOp) { c, p ->
            val path = Path().apply { fillType = Path.FillType.WINDING }
            path.moveTo(pts[0].x, pts[0].y)
            for (i in 1 until pts.size) path.lineTo(pts[i].x, pts[i].y)
            path.close()
            c.drawPath(path, p)
        }
        applyPendingCutoutModifiers(sess)
        onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
        syncCutoutAntsLoop()
        invalidate()
        return true
    }

    private fun ensurePendingPolygonClosedIfReady(): Boolean {
        if (cutoutMode == CutoutEngine.CutoutMode.POLYGON && cutoutPolyPts.size >= 3) {
            return closePolygonCutoutSelection(pushUndo = false)
        }
        return false
    }

    fun clearPolygonPoints() {
        if (cutoutPolyPts.isNotEmpty()) {
            cutoutPolyPts.clear()
            onPolygonPointsChanged?.invoke(0)
            syncCutoutAntsLoop()
            invalidate()
        }
    }

    fun invertCutoutSelection() {
        val sess = cutoutSession ?: return
        val closedPending = ensurePendingPolygonClosedIfReady()
        if (!sess.hasMask && !closedPending) return
        pushCutoutUndoSnapshot()
        CutoutEngine.invertSelection(sess)
        onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
        syncCutoutAntsLoop()
        invalidate()
    }

    fun clearCutoutSelection() {
        val sess = cutoutSession ?: return
        cutoutJobGen.incrementAndGet()
        if (sess.hasMask) pushCutoutUndoSnapshot()
        cutoutPolyPts.clear()
        onPolygonPointsChanged?.invoke(0)
        sess.clearMask()
        onCutoutStateChanged?.invoke(false, sess.hasImageChanges)
        syncCutoutAntsLoop()
        invalidate()
    }

    fun updateCutoutModifiers(
        featherPx: Int = cutoutFeather,
        expandPx: Int = cutoutExpand,
        smoothPx: Int = cutoutSmooth,
        contrastPct: Int = cutoutContrast
    ) {
        cutoutFeather = featherPx
        cutoutExpand = expandPx
        cutoutSmooth = smoothPx
        cutoutContrast = contrastPct
        val sess = cutoutSession ?: return
        if (sess.hasMask) {
            CutoutEngine.applyMaskModifiers(sess, featherPx, expandPx, smoothPx, contrastPct)
            onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
            syncCutoutAntsLoop()
            invalidate()
        }
    }

    fun keepInsideCutout(): Boolean {
        val sess = cutoutSession ?: return false
        pushCutoutUndoSnapshot()
        ensurePendingPolygonClosedIfReady()
        val ok = CutoutEngine.keepInsideSelection(sess)
        if (ok) {
            onCutoutStateChanged?.invoke(false, true)
            syncCutoutAntsLoop()
            invalidate()
        } else if (cutoutUndoStack.isNotEmpty()) {
            cutoutUndoStack.removeLast()
        }
        return ok
    }

    fun eraseInsideCutout(): Boolean {
        val sess = cutoutSession ?: return false
        pushCutoutUndoSnapshot()
        ensurePendingPolygonClosedIfReady()
        val ok = CutoutEngine.eraseInsideSelection(sess)
        if (ok) {
            onCutoutStateChanged?.invoke(false, true)
            syncCutoutAntsLoop()
            invalidate()
        } else if (cutoutUndoStack.isNotEmpty()) {
            cutoutUndoStack.removeLast()
        }
        return ok
    }

    fun extractCutoutAsNewImageLayer(offsetPx: Float = 24f): ImageLayer? {
        val sess = cutoutSession ?: return null
        val layer = project.layers.firstOrNull { it.id == cutoutTargetLayerId } as? ImageLayer ?: return null
        if (cutoutMode == CutoutEngine.CutoutMode.POLYGON && cutoutPolyPts.size >= 3) {
            closePolygonCutoutSelection(pushUndo = true)
        }
        val (cropped, r) = CutoutEngine.extractSelectionWithBounds(sess) ?: return null
        val path = CutoutEngine.saveExactBitmap(context, cropped, "cutout_extract")
        if (!cropped.isRecycled) cropped.recycle()
        if (path == null) return null

        val bw = sess.w.coerceAtLeast(1).toFloat()
        val bh = sess.h.coerceAtLeast(1).toFloat()
        val u = (r.left + r.width() * 0.5f) / bw
        val v = (r.top + r.height() * 0.5f) / bh
        val lx = ((if (layer.flipH) 1f - u else u) - 0.5f) * layer.width
        val ly = ((if (layer.flipV) 1f - v else v) - 0.5f) * layer.height
        val rad = layer.rotation * PI / 180.0
        val dx = (lx * cos(rad) - ly * sin(rad)).toFloat()
        val dy = (lx * sin(rad) + ly * cos(rad)).toFloat()

        return ImageLayer(
            id = "cut_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
            name = "${layer.name} Cutout",
            x = layer.x + dx + offsetPx,
            y = layer.y + dy + offsetPx,
            width = max(16f, (r.width() / bw) * layer.width),
            height = max(16f, (r.height() / bh) * layer.height),
            rotation = layer.rotation,
            flipH = layer.flipH,
            flipV = layer.flipV,
            uriString = path
        )
    }

    fun cutToNewImageLayer(): ImageLayer? {
        val sess = cutoutSession ?: return null
        if (cutoutMode == CutoutEngine.CutoutMode.POLYGON && cutoutPolyPts.size >= 3) {
            closePolygonCutoutSelection(pushUndo = true)
        }
        val extracted = extractCutoutAsNewImageLayer(offsetPx = 0f) ?: return null
        pushCutoutUndoSnapshot()
        CutoutEngine.eraseInsideSelection(sess)
        onCutoutStateChanged?.invoke(false, true)
        syncCutoutAntsLoop()
        invalidate()
        return extracted
    }

    fun resetCutout() {
        val sess = cutoutSession ?: return
        cutoutJobGen.incrementAndGet()
        pushCutoutUndoSnapshot()
        cutoutPolyPts.clear()
        onPolygonPointsChanged?.invoke(0)
        CutoutEngine.resetSession(sess)
        onCutoutStateChanged?.invoke(false, false)
        syncCutoutAntsLoop()
        invalidate()
    }

    fun commitCutout(): CutoutCommitResult? {
        val sess = cutoutSession
        val layer = project.layers.firstOrNull { it.id == cutoutTargetLayerId } as? ImageLayer
        val res = if (sess != null && layer != null && sess.hasImageChanges) {
            val saved = CutoutEngine.saveTrimmedBitmap(context, sess.workBmp, "cutout")
            if (saved != null) {
                val (path, r) = saved
                val bw = sess.w.coerceAtLeast(1).toFloat()
                val bh = sess.h.coerceAtLeast(1).toFloat()
                val u = (r.left + r.width() * 0.5f) / bw
                val v = (r.top + r.height() * 0.5f) / bh
                val lx = ((if (layer.flipH) 1f - u else u) - 0.5f) * layer.width
                val ly = ((if (layer.flipV) 1f - v else v) - 0.5f) * layer.height
                val rad = layer.rotation * PI / 180.0
                val dx = (lx * cos(rad) - ly * sin(rad)).toFloat()
                val dy = (lx * sin(rad) + ly * cos(rad)).toFloat()
                CutoutCommitResult(
                    uriString = path,
                    newX = layer.x + dx,
                    newY = layer.y + dy,
                    newW = max(16f, (r.width() / bw) * layer.width),
                    newH = max(16f, (r.height() / bh) * layer.height)
                )
            } else null
        } else null
        clearCutoutState()
        return res
    }

    fun clearCutoutState() {
        cutoutJobGen.incrementAndGet()
        removeCallbacks(cutoutAntsRunnable)
        cutoutAntsRunning = false
        cutoutUndoStack.clear()
        cutoutRedoStack.clear()
        cutoutSession?.recycle()
        cutoutSession = null
        cutoutTargetLayerId = null
        cutoutPolyPts.clear()
        onPolygonPointsChanged?.invoke(0)
        cutoutDragStartBmp = null
        cutoutDragCurBmp = null
        cutoutLastBrushBmp = null
        colorRangeLoupeActive = false
        cutoutOverlayVisible = true
        brushIndicatorPt = null
        brushPinLabel = null
        if (toolMode == StageToolMode.CUTOUT) {
            toolMode = StageToolMode.NORMAL
        }
        invalidate()
    }

    fun getEyedropperCoords(): Pair<Float, Float> {
        val ab = project.activeArtboard()
        val w = ab.width.toFloat().coerceAtLeast(1f)
        val h = ab.height.toFloat().coerceAtLeast(1f)
        val cx = if (!eyedropperX.isNaN()) eyedropperX else ab.x + w * 0.5f
        val cy = if (!eyedropperY.isNaN()) eyedropperY else ab.y + h * 0.5f
        return cx.coerceIn(ab.x, ab.x + w) to cy.coerceIn(ab.y, ab.y + h)
    }

    fun setEyedropperPositionAndSample(px: Float, py: Float, notifyCallbacks: Boolean = true): Int {
        val ab = project.activeArtboard()
        val pw = ab.width.toFloat().coerceAtLeast(1f)
        val ph = ab.height.toFloat().coerceAtLeast(1f)
        val clampedPx = px.coerceIn(ab.x, ab.x + pw)
        val clampedPy = py.coerceIn(ab.y, ab.y + ph)
        eyedropperX = clampedPx
        eyedropperY = clampedPy
        ensureEyedropperBitmap()
        eyedropperBitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }?.let { snap ->
            val ix = (((clampedPx - ab.x) / pw) * (snap.width - 1)).roundToInt().coerceIn(0, snap.width - 1)
            val iy = (((clampedPy - ab.y) / ph) * (snap.height - 1)).roundToInt().coerceIn(0, snap.height - 1)
            eyedropperColor = snap.getPixel(ix, iy)
        }
        if (notifyCallbacks) {
            onEyedropperColor?.invoke(eyedropperColor)
            onEyedropperSampled?.invoke(clampedPx, clampedPy, eyedropperColor)
        }
        invalidate()
        return eyedropperColor
    }

    private fun ensureEyedropperBitmap() {
        if (eyedropperBitmap != null && eyedropperBitmap?.isRecycled == false && !eyedropperBitmapDirty) {
            return
        }
        eyedropperBitmap?.recycle()
        eyedropperBitmap = null
        val ab = project.activeArtboard()
        val maxSide = max(ab.width, ab.height).coerceAtLeast(1)
        val snapScale = min(1f, 1080f / maxSide.toFloat())
        var sw = (ab.width * snapScale).roundToInt().coerceIn(64, 1080)
        var sh = (ab.height * snapScale).roundToInt().coerceIn(64, 1080)
        var baseSnap: Bitmap? = null
        for (attempt in 0..1) {
            try {
                baseSnap = PixelLabRenderer.exportArtboardToBitmap(context, project, ab, sw, sh, includeBackground = true)
                break
            } catch (_: OutOfMemoryError) {
                RenderCacheManager.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                sw = (sw / 2).coerceAtLeast(64)
                sh = (sh / 2).coerceAtLeast(64)
            }
        }
        if (baseSnap != null && !baseSnap.isRecycled) {
            liveDrawBitmap?.takeIf { !it.isRecycled }?.let { liveBmp ->
                val sc = Canvas(baseSnap)
                sc.save()
                sc.scale(sw.toFloat() / ab.width.coerceAtLeast(1), sh.toFloat() / ab.height.coerceAtLeast(1))
                sc.translate(-ab.x, -ab.y)
                tempStageRect.set(liveDrawOriginX, liveDrawOriginY, liveDrawOriginX + liveDrawWorldW, liveDrawOriginY + liveDrawWorldH)
                sc.drawBitmap(liveBmp, null, tempStageRect, null)
                sc.restore()
            }
            eyedropperBitmap = baseSnap
            eyedropperBitmapDirty = false
        }
    }

    // ---- Mixed Grid Edit Helpers ----
    fun addGuide(horizontal: Boolean): GridState {
        val list = (if (horizontal) grid.hGuides else grid.vGuides).toMutableList()
        val nextPos = if (list.isEmpty()) 0.5f else {
            val sorted = list.sorted()
            var bestGap = sorted.first()
            var bestMid = sorted.first() * 0.5f
            for (i in 0 until sorted.size - 1) {
                val g = sorted[i + 1] - sorted[i]
                if (g > bestGap) {
                    bestGap = g
                    bestMid = (sorted[i] + sorted[i + 1]) * 0.5f
                }
            }
            val tailGap = 1f - sorted.last()
            if (tailGap > bestGap) {
                bestMid = (sorted.last() + 1f) * 0.5f
            }
            bestMid.coerceIn(0.05f, 0.95f)
        }
        list.add(nextPos)
        val updated = if (horizontal) {
            grid.copy(enabled = true, showGuides = true, hGuides = list)
        } else {
            grid.copy(enabled = true, showGuides = true, vGuides = list)
        }
        grid = updated
        selectedGuideIsHorizontal = horizontal
        selectedGuideIndex = list.lastIndex
        onGridChanged?.invoke(updated)
        onGuideSelected?.invoke(horizontal, selectedGuideIndex, nextPos)
        invalidate()
        return updated
    }

    fun deleteSelectedGuide(): GridState? {
        if (selectedGuideIndex < 0) return null
        val updated = if (selectedGuideIsHorizontal) {
            if (selectedGuideIndex !in grid.hGuides.indices) return null
            val next = grid.hGuides.toMutableList().apply { removeAt(selectedGuideIndex) }
            grid.copy(hGuides = next)
        } else {
            if (selectedGuideIndex !in grid.vGuides.indices) return null
            val next = grid.vGuides.toMutableList().apply { removeAt(selectedGuideIndex) }
            grid.copy(vGuides = next)
        }
        grid = updated
        if (updated.hGuides.isNotEmpty()) {
            selectedGuideIsHorizontal = true
            selectedGuideIndex = selectedGuideIndex.coerceIn(0, updated.hGuides.lastIndex)
        } else if (updated.vGuides.isNotEmpty()) {
            selectedGuideIsHorizontal = false
            selectedGuideIndex = selectedGuideIndex.coerceIn(0, updated.vGuides.lastIndex)
        } else {
            selectedGuideIndex = -1
        }
        onGridChanged?.invoke(updated)
        invalidate()
        return updated
    }

    fun removeGuide(horizontal: Boolean): GridState? {
        val list = if (horizontal) grid.hGuides else grid.vGuides
        if (list.isEmpty()) return null
        val removeIdx = if (selectedGuideIsHorizontal == horizontal && selectedGuideIndex in list.indices) {
            selectedGuideIndex
        } else {
            list.lastIndex
        }
        val next = list.toMutableList().apply { removeAt(removeIdx) }
        val updated = if (horizontal) grid.copy(hGuides = next) else grid.copy(vGuides = next)
        grid = updated
        if (selectedGuideIsHorizontal == horizontal) {
            selectedGuideIndex = if (next.isNotEmpty()) removeIdx.coerceIn(0, next.lastIndex) else -1
        }
        if (selectedGuideIndex < 0) {
            if (updated.hGuides.isNotEmpty()) {
                selectedGuideIsHorizontal = true
                selectedGuideIndex = updated.hGuides.lastIndex
            } else if (updated.vGuides.isNotEmpty()) {
                selectedGuideIsHorizontal = false
                selectedGuideIndex = updated.vGuides.lastIndex
            }
        }
        onGridChanged?.invoke(updated)
        invalidate()
        return updated
    }

    fun clearAxisGuides(horizontal: Boolean): GridState {
        val updated = if (horizontal) grid.copy(hGuides = emptyList()) else grid.copy(vGuides = emptyList())
        grid = updated
        if (selectedGuideIsHorizontal == horizontal) {
            val fallback = if (horizontal) updated.vGuides else updated.hGuides
            if (fallback.isNotEmpty()) {
                selectedGuideIsHorizontal = !horizontal
                selectedGuideIndex = fallback.lastIndex
            } else {
                selectedGuideIndex = -1
            }
        }
        onGridChanged?.invoke(updated)
        invalidate()
        return updated
    }

    fun getSelectedGuidePosition(): Float? {
        val idx = selectedGuideIndex
        return if (selectedGuideIsHorizontal) {
            grid.hGuides.getOrNull(idx)
        } else {
            grid.vGuides.getOrNull(idx)
        }
    }

    fun setSelectedGuidePosition(normPos: Float): GridState? {
        val norm = normPos.coerceIn(0.01f, 0.99f)
        val idx = selectedGuideIndex
        val updated = if (selectedGuideIsHorizontal) {
            if (idx !in grid.hGuides.indices) return null
            val next = grid.hGuides.toMutableList().apply { set(idx, norm) }
            grid.copy(hGuides = next)
        } else {
            if (idx !in grid.vGuides.indices) return null
            val next = grid.vGuides.toMutableList().apply { set(idx, norm) }
            grid.copy(vGuides = next)
        }
        grid = updated
        onGridChanged?.invoke(updated)
        invalidate()
        return updated
    }

    fun applyGuideCount(hCount: Int, vCount: Int): GridState {
        val hN = hCount.coerceIn(0, 500)
        val vN = vCount.coerceIn(0, 500)
        val hs = (1..hN).map { it.toFloat() / (hN + 1) }
        val vs = (1..vN).map { it.toFloat() / (vN + 1) }
        val updated = grid.copy(enabled = true, showGuides = true, hGuides = hs, vGuides = vs)
        grid = updated
        if (hs.isNotEmpty()) {
            selectedGuideIsHorizontal = true
            selectedGuideIndex = 0
        } else if (vs.isNotEmpty()) {
            selectedGuideIsHorizontal = false
            selectedGuideIndex = 0
        } else {
            selectedGuideIndex = -1
        }
        onGridChanged?.invoke(updated)
        invalidate()
        return updated
    }

    // ---- Retouch Session API ----
    fun initRetouch(layer: ImageLayer): Boolean {
        clearRetouchState()
        val loaded = PixelLabRenderer.loadHighResBitmap(context, layer.uriString, 3072) ?: return false
        retouchTargetLayerId = layer.id
        retouchOverlayVisible = true
        retouchDirtyBounds = null
        retouchSession = try {
            RetouchEngine.createSession(loaded)
        } catch (_: OutOfMemoryError) {
            RenderCacheManager.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
            null
        }
        if (!loaded.isRecycled) loaded.recycle()
        if (retouchSession == null) {
            retouchTargetLayerId = null
            return false
        }
        invalidate()
        return true
    }

    fun resetRetouch() {
        retouchSession?.reset()
        retouchDirtyBounds = null
        invalidate()
    }

    fun commitRetouch(): String? {
        val sess = retouchSession
        val saved = if (sess != null && sess.hasChanges) {
            RetouchEngine.saveRetouchBitmap(context, sess.workBmp)
        } else null
        clearRetouchState()
        return saved
    }

    fun clearRetouchState() {
        retouchSession?.recycle()
        retouchSession = null
        retouchTargetLayerId = null
        retouchLastBmpPt = null
        retouchDirtyBounds = null
        retouchOverlayVisible = true
        brushIndicatorPt = null
        brushPinLabel = null
        if (toolMode == StageToolMode.RETOUCH) {
            toolMode = StageToolMode.NORMAL
        }
        invalidate()
    }

    private fun reconcilePanAfterArtboardDrag() {
        if (!artboardDragFrozen) return
        artboardDragFrozen = false
        val vw = width.toFloat().coerceAtLeast(1f)
        val vh = height.toFloat().coerceAtLeast(1f)
        val ws = project.workspaceBounds()
        val wsW = ws.width.coerceAtLeast(1f) * baseScale
        val wsH = ws.height.coerceAtLeast(1f) * baseScale
        autoFit = false
        panX = artboardDragStageLeft - ((vw - wsW) * 0.5f - ws.left * baseScale)
        panY = artboardDragStageTop - ((vh - wsH) * 0.5f - ws.top * baseScale)
        clampPan()
        notifyZoomChanged()
    }

    private fun updateStageMetrics() {
        if (artboardDragFrozen && (dragMode == DragMode.MOVE_ARTBOARD || dragMode == DragMode.RESIZE_ARTBOARD)) {
            baseScale = artboardDragBaseScale
            stageLeft = artboardDragStageLeft
            stageTop = artboardDragStageTop
            return
        }
        val vw = width.toFloat().coerceAtLeast(1f)
        val vh = height.toFloat().coerceAtLeast(1f)
        baseScale = CropZoomMath.clampZoom(zoom)
        val ws = project.workspaceBounds()
        val wsW = ws.width.coerceAtLeast(1f) * baseScale
        val wsH = ws.height.coerceAtLeast(1f) * baseScale
        stageLeft = (vw - wsW) * 0.5f - ws.left * baseScale + panX
        stageTop = (vh - wsH) * 0.5f - ws.top * baseScale + panY
    }

    // ---- Interactive Shape Builder API ----
    fun initShapeBuilder(layers: List<CanvasLayer>): Boolean {
        clearShapeBuilderState()
        val sess = VectorBooleanEngine.ShapeBuilderSession.create(context, project, layers) ?: return false
        shapeBuilderSession = sess
        toolMode = StageToolMode.SHAPE_BUILDER
        onShapeBuilderStateChanged?.invoke()
        invalidate()
        return true
    }

    fun getShapeBuilderSession(): VectorBooleanEngine.ShapeBuilderSession? = shapeBuilderSession

    fun setShapeBuilderMode(mode: ShapeBuilderMode) {
        shapeBuilderSession?.mode = mode
        onShapeBuilderStateChanged?.invoke()
        invalidate()
    }

    fun getShapeBuilderMode(): ShapeBuilderMode = shapeBuilderSession?.mode ?: ShapeBuilderMode.MERGE

    fun canUndoShapeBuilder(): Boolean = shapeBuilderSession?.canUndo() == true

    fun undoShapeBuilder(): Boolean {
        val ok = shapeBuilderSession?.undo() == true
        if (ok) {
            onShapeBuilderStateChanged?.invoke()
            invalidate()
        }
        return ok
    }

    fun commitShapeBuilder(): Pair<ProjectState, Set<String>>? {
        val sess = shapeBuilderSession ?: return null
        val res = sess.applyToProject(project)
        clearShapeBuilderState()
        return res
    }

    fun clearShapeBuilderState() {
        shapeBuilderSession = null
        if (toolMode == StageToolMode.SHAPE_BUILDER) {
            toolMode = StageToolMode.NORMAL
        }
        onShapeBuilderStateChanged?.invoke()
        invalidate()
    }

    private fun viewToProject(vx: Float, vy: Float): Pair<Float, Float> {
        updateStageMetrics()
        val px = (vx - stageLeft) / baseScale
        val py = (vy - stageTop) / baseScale
        return Pair(px, py)
    }

    private fun projectToLayerNormalized(layer: CanvasLayer, px: Float, py: Float): DrawPoint {
        val dx = px - layer.x
        val dy = py - layer.y
        val rad = -layer.rotation * PI / 180.0
        val lx = (dx * cos(rad) - dy * sin(rad)).toFloat()
        val ly = (dx * sin(rad) + dy * cos(rad)).toFloat()
        val nx = (lx / layer.width.coerceAtLeast(1f)) + 0.5f
        val ny = (ly / layer.height.coerceAtLeast(1f)) + 0.5f
        return DrawPoint(nx, ny)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), getWorkspaceDotsPaint())
        updateStageMetrics()

        val activeAb = project.activeArtboard()
        val allArtboards = project.effectiveArtboards()
        val pw = activeAb.width.toFloat()
        val ph = activeAb.height.toFloat()
        canvas.save()
        canvas.translate(stageLeft, stageTop)
        canvas.save()
        canvas.scale(baseScale, baseScale)

        for (ab in allArtboards) {
            val abW = ab.width.toFloat()
            val abH = ab.height.toFloat()
            val hasAbCorners = PixelLabRenderer.hasBgCornerRadius(ab.background, abW, abH)
            val isTransparentOrAlphaBg = ab.background.type == BackgroundType.TRANSPARENT ||
                ab.background.type == BackgroundType.IMAGE ||
                (ab.background.type == BackgroundType.COLOR && Color.alpha(ab.background.color) < 255)
            if (isTransparentOrAlphaBg) {
                canvas.save()
                canvas.translate(ab.x, ab.y)
                if ((ab.background.circular || hasAbCorners) &&
                    PixelLabRenderer.buildArtboardClipPath(ab.background, abW, abH, tempPath, tempStageRect, tempStageRadii8)
                ) {
                    canvas.clipPath(tempPath)
                }
                canvas.drawRect(0f, 0f, abW, abH, checkerPaint)
                canvas.restore()
            }
        }

        tempOverrideBitmaps.clear()
        tempOverrideSizes.clear()
        tempOverrideRotations.clear()
        if (
            toolMode == StageToolMode.CROP &&
            cropTarget == CropTarget.IMAGE_LAYER &&
            abs(straightenAngle) > 0.01f
        ) {
            val selId = selectedLayerId
            if (selId != null) {
                val imgLayer = project.layers.firstOrNull { it.id == selId } as? ImageLayer
                if (imgLayer != null) {
                    tempOverrideRotations[selId] = imgLayer.rotation + straightenAngle
                }
            }
        }
        if (toolMode == StageToolMode.WARP && warpTargetLayerId != null) {
            warpSession?.let { sess ->
                tempOverrideBitmaps[warpTargetLayerId!!] = sess.workBmp
                tempOverrideSizes[warpTargetLayerId!!] = sess.paddedCanvasW to sess.paddedCanvasH
            }
        } else if (toolMode == StageToolMode.CUTOUT && cutoutTargetLayerId != null) {
            cutoutSession?.let { sess ->
                tempOverrideBitmaps[cutoutTargetLayerId!!] = sess.workBmp
            }
        } else if (toolMode == StageToolMode.RETOUCH && retouchTargetLayerId != null) {
            retouchSession?.let { sess ->
                tempOverrideBitmaps[retouchTargetLayerId!!] = sess.workBmp
            }
        }

        canvas.save()
        if (toolMode == StageToolMode.CROP && cropTarget == CropTarget.CANVAS && abs(straightenAngle) > 0.01f) {
            canvas.rotate(straightenAngle, activeAb.x + pw * 0.5f, activeAb.y + ph * 0.5f)
        }
        PixelLabRenderer.renderProject(
            context = context,
            canvas = canvas,
            project = project,
            skipTransparentBg = false,
            clipToArtboard = false,
            overrideImageBitmaps = tempOverrideBitmaps,
            overrideImageSizes = tempOverrideSizes,
            overrideLayerRotations = tempOverrideRotations,
            useLayerCache = true,
            displayZoom = baseScale
        )
        canvas.restore()

        if (toolMode == StageToolMode.DRAW || toolMode == StageToolMode.EYEDROPPER) {
            liveDrawBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
                tempStageRect.set(
                    liveDrawOriginX,
                    liveDrawOriginY,
                    liveDrawOriginX + liveDrawWorldW,
                    liveDrawOriginY + liveDrawWorldH
                )
                canvas.drawBitmap(bmp, null, tempStageRect, null)
            }
        }

        val invScale = (1f / baseScale).coerceAtLeast(0.01f)
        val uiInvScale = invScale * uiDensityScale()

        for (ab in allArtboards) {
            val abW = ab.width.toFloat()
            val abH = ab.height.toFloat()
            val hasAbCorners = PixelLabRenderer.hasBgCornerRadius(ab.background, abW, abH)
            if (ab.background.circular || hasAbCorners) {
                canvas.save()
                canvas.translate(ab.x, ab.y)
                if (PixelLabRenderer.buildArtboardClipPath(ab.background, abW, abH, tempPath, tempStageRect, tempStageRadii8)) {
                    val prevW = stageBorderPaint.strokeWidth
                    stageBorderPaint.strokeWidth = 1.5f * invScale
                    canvas.drawPath(tempPath, stageBorderPaint)
                    stageBorderPaint.strokeWidth = prevW
                }
                canvas.restore()
            }
        }

        overlayRenderer.drawArtboardFrames(
            canvas = canvas,
            artboards = allArtboards,
            activeArtboardId = activeAb.id,
            selectArtboardMode = toolMode == StageToolMode.SELECT_ARTBOARD,
            artboardTransformUnlocked = artboardTransformUnlocked,
            invScale = uiInvScale,
            activeArtboardCorner = activeArtboardCorner
        )

        if (grid.enabled) {
            canvas.save()
            canvas.translate(activeAb.x, activeAb.y)
            overlayRenderer.drawMixedGridOverlay(
                canvas = canvas,
                grid = grid,
                gridEditMode = gridEditMode,
                selectedGuideIsHorizontal = selectedGuideIsHorizontal,
                selectedGuideIndex = selectedGuideIndex,
                pw = pw,
                ph = ph,
                baseScale = baseScale,
                invScale = uiInvScale,
                drawLines = !advancedGridTool
            )
            canvas.restore()
        }

        if (activeSmartGuides.isNotEmpty()) {
            overlayRenderer.drawSmartGuidesOverlay(canvas, activeSmartGuides, uiInvScale)
        }

        val gMap = project.groupMap()
        val selected = project.layers.firstOrNull {
            it.id == selectedLayerId && LayerTransformMath.shouldShowArtboardSelection(
                project.isLayerEffectivelyHidden(it, gMap),
                project.isLayerEffectivelyLocked(it, gMap)
            )
        }
        if (selected != null && (sizeSnapMatchedW || sizeSnapMatchedH)) {
            overlayRenderer.drawSizeSnapOverlay(
                canvas = canvas,
                activeLayer = selected,
                matchedW = sizeSnapMatchedW,
                matchedH = sizeSnapMatchedH,
                refWBounds = sizeSnapRefWBounds,
                refHBounds = sizeSnapRefHBounds,
                invScale = uiInvScale
            )
        }
        if (toolMode == StageToolMode.SHAPE_BUILDER && shapeBuilderSession != null) {
            overlayRenderer.drawShapeBuilderOverlay(canvas, shapeBuilderSession!!, uiInvScale)
        } else if (toolMode == StageToolMode.SELECT_ARTBOARD) {
            // Active artboard frame + corner handles already rendered above
        } else if (toolMode == StageToolMode.CROP) {
            if (cropTarget == CropTarget.CANVAS) {
                canvas.save()
                canvas.translate(activeAb.x, activeAb.y)
                overlayRenderer.drawCropOverlay(
                    canvas,
                    cropRect,
                    pw,
                    ph,
                    uiInvScale,
                    manualMode = cropManualMode,
                    hasManualSelection = hasManualCropSelection || cropDraggingNewRect
                )
                canvas.restore()
            } else if (selected is ImageLayer) {
                canvas.save()
                canvas.translate(selected.x - selected.width * 0.5f, selected.y - selected.height * 0.5f)
                if (selected.rotation != 0f) {
                    canvas.rotate(selected.rotation, selected.width * 0.5f, selected.height * 0.5f)
                }
                overlayRenderer.drawCropOverlay(
                    canvas,
                    cropRect,
                    selected.width,
                    selected.height,
                    uiInvScale,
                    manualMode = cropManualMode,
                    hasManualSelection = hasManualCropSelection || cropDraggingNewRect
                )
                canvas.restore()
            }
        } else if (toolMode == StageToolMode.WARP && selected is ImageLayer) {
            overlayRenderer.drawWarpOverlay(canvas, selected, warpSession, warpMode, uiInvScale, visible = warpOverlayVisible)
        } else if (toolMode == StageToolMode.CUTOUT && selected is ImageLayer) {
            overlayRenderer.drawCutoutOverlay(
                canvas = canvas,
                layer = selected,
                cutoutSession = cutoutSession,
                cutoutMode = cutoutMode,
                cutoutPolyPts = cutoutPolyPts,
                cutoutDragStartBmp = cutoutDragStartBmp,
                cutoutDragCurBmp = cutoutDragCurBmp,
                invScale = uiInvScale,
                visible = cutoutOverlayVisible,
                antsPhase = cutoutAntsPhase,
                highContrastAnts = cutoutHighContrastAnts
            )
        } else if (toolMode == StageToolMode.RETOUCH && selected is ImageLayer) {
            overlayRenderer.drawRetouchOverlay(
                canvas = canvas,
                layer = selected,
                dirtyBmpRect = retouchDirtyBounds,
                bmpW = retouchSession?.w ?: 1,
                bmpH = retouchSession?.h ?: 1,
                visible = retouchOverlayVisible,
                invScale = uiInvScale
            )
        } else if (toolMode == StageToolMode.NORMAL && selectedLayerIds.size >= 2) {
            tempEffHiddenIds.clear()
            for (l in project.layers) {
                if (project.isLayerEffectivelyHidden(l, gMap)) {
                    tempEffHiddenIds.add(l.id)
                }
            }
            overlayRenderer.drawMultiSelectionOverlay(
                canvas = canvas,
                layers = project.layers,
                selectedIds = selectedLayerIds,
                invScale = uiInvScale,
                previewRotationDeg = multiGroupPreviewRot,
                previewCenterX = if (dragMode == DragMode.MULTI_ROTATE || dragMode == DragMode.MULTI_RESIZE_CORNER) multiGroupCx else Float.NaN,
                previewCenterY = if (dragMode == DragMode.MULTI_ROTATE || dragMode == DragMode.MULTI_RESIZE_CORNER) multiGroupCy else Float.NaN,
                previewWidth = multiGroupActiveW,
                previewHeight = multiGroupActiveH,
                activeHandle = activeSelectionHandle,
                effectivelyHiddenIds = tempEffHiddenIds
            )
        } else if (selected != null) {
            when (toolMode) {
                StageToolMode.NORMAL -> overlayRenderer.drawSelectionOverlay(canvas, selected, uiInvScale, activeSelectionHandle)
                StageToolMode.SHADOW_OFFSET -> overlayRenderer.drawSelectionOverlay(canvas, selected, uiInvScale, activeSelectionHandle)
                StageToolMode.PERSPECTIVE -> overlayRenderer.drawPerspectiveOverlay(canvas, selected, uiInvScale)
                StageToolMode.MASK -> overlayRenderer.drawMaskOverlay(canvas, selected, uiInvScale)
                StageToolMode.BEZIER -> if (selected is BezierLayer) {
                    overlayRenderer.drawBezierOverlay(canvas, selected, activeVertexIndex, bezierActionMode, uiInvScale)
                }
                StageToolMode.BITMAP_ERASER -> overlayRenderer.drawSelectionOverlay(canvas, selected, uiInvScale, activeSelectionHandle)
                else -> Unit
            }
        }

        val mRect = marqueeRect
        if (mRect != null && dragMode == DragMode.MARQUEE) {
            if (selectedLayerIds.size == 1) {
                val singleMarquee = project.layers.firstOrNull {
                    it.id in selectedLayerIds && !project.isLayerEffectivelyHidden(it, gMap)
                }
                if (singleMarquee != null) {
                    overlayRenderer.drawSelectionOverlay(canvas, singleMarquee, uiInvScale, LayerTransformMath.StageHandleHit.NONE)
                }
            }
            overlayRenderer.drawMarqueeOverlay(canvas, mRect, uiInvScale)
        }

        val showBrushCircle = (
            toolMode == StageToolMode.DRAW ||
            toolMode == StageToolMode.BITMAP_ERASER ||
            (toolMode == StageToolMode.WARP && warpMode == WarpEngine.WarpMode.BRUSH) ||
            toolMode == StageToolMode.RETOUCH ||
            (toolMode == StageToolMode.CUTOUT && cutoutMode == CutoutEngine.CutoutMode.QUICK_SELECT)
        )
        if (showBrushCircle && brushIndicatorPt != null) {
            overlayRenderer.drawBrushIndicatorOverlay(
                canvas = canvas,
                pt = brushIndicatorPt!!,
                toolMode = toolMode,
                warpSize = warpSize,
                retouchSize = retouchSize,
                cutoutBrushRadius = cutoutBrushRadius,
                brushConfig = if (toolMode == StageToolMode.BITMAP_ERASER) imageEraserConfig else brushConfig,
                brushPinLabel = brushPinLabel,
                density = resources.displayMetrics.density,
                invScale = invScale
            )
        }

        canvas.restore()
        canvas.restore()

        overlayRenderer.drawArtboardTitlesScreenSpace(
            canvas = canvas,
            artboards = allArtboards,
            activeArtboardId = activeAb.id,
            stageLeft = stageLeft,
            stageTop = stageTop,
            baseScale = baseScale,
            viewWidth = width.toFloat(),
            viewHeight = height.toFloat(),
            density = resources.displayMetrics.density,
            isDarkTheme = isDarkTheme,
            outTitleHitRects = artboardTitleHitRects
        )

        if (toolMode == StageToolMode.EYEDROPPER && !eyedropperX.isNaN() && !eyedropperY.isNaN()) {
            val vx = stageLeft + eyedropperX * baseScale
            val vy = stageTop + eyedropperY * baseScale
            val snap = eyedropperBitmap
            if (snap != null && !snap.isRecycled) {
                val ix = (((eyedropperX - activeAb.x) / pw.coerceAtLeast(1f)) * (snap.width - 1)).roundToInt().coerceIn(0, snap.width - 1)
                val iy = (((eyedropperY - activeAb.y) / ph.coerceAtLeast(1f)) * (snap.height - 1)).roundToInt().coerceIn(0, snap.height - 1)
                loupeDrawer.drawLoupeWithCrosshair(
                    canvas = canvas,
                    viewWidth = width.toFloat(),
                    viewHeight = height.toFloat(),
                    bitmap = snap,
                    sampleBmpX = ix,
                    sampleBmpY = iy,
                    touchX = vx,
                    touchY = vy,
                    sampledColor = eyedropperColor,
                    showLoupe = eyedropperDragging,
                    flipThresholdTopPx = 56f * resources.displayMetrics.density
                )
            } else {
                loupeDrawer.drawCrosshairOnly(canvas, vx, vy, eyedropperColor)
            }
        }
        if (toolMode == StageToolMode.CUTOUT && cutoutMode == CutoutEngine.CutoutMode.COLOR_RANGE && colorRangeLoupeActive) {
            val sess = cutoutSession
            if (sess != null && !sess.workBmp.isRecycled) {
                loupeDrawer.drawLoupeWithCrosshair(
                    canvas = canvas,
                    viewWidth = width.toFloat(),
                    viewHeight = height.toFloat(),
                    bitmap = sess.workBmp,
                    sampleBmpX = colorRangeSampleBmpX,
                    sampleBmpY = colorRangeSampleBmpY,
                    touchX = colorRangeTouchViewX,
                    touchY = colorRangeTouchViewY,
                    sampledColor = colorRangeSampledColor,
                    showLoupe = true,
                    flipThresholdTopPx = 56f * resources.displayMetrics.density
                )
            }
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun cancelSingleFingerInteractions() {
        cancelPendingContextMenu()
        if (dragSnapshotSent) {
            RenderCacheManager.setInteractiveDrag(false)
            onTransformEnd?.invoke()
        }
        if (shadowDragging) {
            shadowDragging = false
            RenderCacheManager.setInteractiveDrag(false)
        }
        reconcilePanAfterArtboardDrag()
        dragMode = DragMode.NONE
        pendingMultiTapSingleId = null
        activeArtboardContainedIds = null
        marqueeRect = null
        multiMoveOrigins = emptyMap()
        multiTransformOrigins = emptyList()
        multiGroupActiveW = 0f
        multiGroupActiveH = 0f
        multiGroupPreviewRot = 0f
        multiScaleEdgeMode = 0
        activeArtboardDragId = null
        activeArtboardCorner = null
        shapeBuilderSession?.highlightedCellIds?.clear()
        shapeBuilderSession?.dragTrailPoints?.clear()
        activeSelectionHandle = LayerTransformMath.StageHandleHit.NONE
        emptyTapPending = false
        dragSnapshotSent = false
        dragSlopPassed = false
        activeSmartGuides = emptyList()
        sizeSnapMatchedW = false
        sizeSnapMatchedH = false
        sizeSnapRefWBounds = null
        sizeSnapRefHBounds = null
        activeCropHandle = CropHandle.NONE
        cropDraggingNewRect = false
        pendingTitleArtboardId = null
        activePerspectiveIndex = -1
        activeVertexIndex = -1
        warpActiveVertex = -1
        warpLastBmpPt = null
        brushIndicatorPt = null
        brushPinLabel = null
        activeDrawPoints.clear()
        drawLastPt = null
        activeEraserPoints.clear()
        eraserStrokeAdded = false
        eyedropperDragging = false
        cutoutPendingTap = false
        cutoutBrushMoved = false
        cutoutDragStartBmp = null
        cutoutDragCurBmp = null
        cutoutLastBrushBmp = null
        colorRangeLoupeActive = false
        if (toolMode == StageToolMode.CUTOUT && cutoutMode != CutoutEngine.CutoutMode.POLYGON && cutoutPolyPts.isNotEmpty()) {
            cutoutPolyPts.clear()
            onPolygonPointsChanged?.invoke(0)
        }
        retouchMoved = false
        retouchLastBmpPt = null
        onActiveSnapGuidesChanged?.invoke(null, null)
        onDrawingActiveChanged?.invoke(false)
        invalidate()
    }

    private fun syncActivePointers(event: MotionEvent) {
        val count = event.pointerCount
        for (i in 0 until count) {
            val pid = event.getPointerId(i)
            activePointers[pid] = event.getX(i) to event.getY(i)
        }
        val iter = activePointers.keys.iterator()
        while (iter.hasNext()) {
            val pid = iter.next()
            var stillPresent = false
            for (i in 0 until count) {
                if (event.getPointerId(i) == pid) {
                    stillPresent = true
                    break
                }
            }
            if (!stillPresent) iter.remove()
        }
    }

    private fun firstTwoPointerEntries(): Pair<Map.Entry<Int, Pair<Float, Float>>, Map.Entry<Int, Pair<Float, Float>>>? {
        val iter = activePointers.entries.iterator()
        if (!iter.hasNext()) return null
        val a = iter.next()
        if (!iter.hasNext()) return null
        val b = iter.next()
        return a to b
    }

    private fun beginTwoFingerGesture(): Boolean {
        val entries = firstTwoPointerEntries() ?: return false
        val pidA = entries.first.key
        val ptA = entries.first.value
        val pidB = entries.second.key
        val ptB = entries.second.value
        gesturePid0 = pidA
        gesturePid1 = pidB
        gestureInitialDist = max(1f, hypot(ptA.first - ptB.first, ptA.second - ptB.second))
        gestureInitialZoom = zoom
        gestureInitialPanX = panX
        gestureInitialPanY = panY
        val midX = (ptA.first + ptB.first) * 0.5f
        val midY = (ptA.second + ptB.second) * 0.5f
        gestureStartMidX = midX
        gestureStartMidY = midY
        gesturePrevDist = gestureInitialDist
        gesturePrevMidX = midX
        gesturePrevMidY = midY
        val ws = project.workspaceBounds()
        val (ux, uy) = CropZoomMath.viewToImage(
            midX, midY,
            width.toFloat().coerceAtLeast(1f),
            height.toFloat().coerceAtLeast(1f),
            ws.width.coerceAtLeast(1f),
            ws.height.coerceAtLeast(1f),
            zoom, panX, panY
        )
        gestureAnchorImgX = ux
        gestureAnchorImgY = uy
        gestureActive = true
        gestureWaitingAllUp = false
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            requestUnbufferedDispatch(event)
            activePointers.clear()
            activePointers[event.getPointerId(0)] = event.x to event.y
            gestureActive = false
            gestureWaitingAllUp = false
            emptyTapPending = false
            doubleTapConsumedGesture = false
            gesturePid0 = -1
            gesturePid1 = -1
        }
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            performClick()
        }
        gestureDetector.onTouchEvent(event)
        if (doubleTapConsumedGesture) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                activePointers.clear()
                gestureActive = false
                gestureWaitingAllUp = false
                doubleTapConsumedGesture = false
            }
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> Unit
            MotionEvent.ACTION_POINTER_DOWN -> {
                syncActivePointers(event)
                if (activePointers.size >= 2 && !gestureActive) {
                    cancelSingleFingerInteractions()
                    beginTwoFingerGesture()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                syncActivePointers(event)
                if (!gestureActive && activePointers.size >= 2) {
                    cancelSingleFingerInteractions()
                    beginTwoFingerGesture()
                }
                if (gestureActive && activePointers.size >= 2) {
                    var a = activePointers[gesturePid0]
                    var b = activePointers[gesturePid1]
                    if (a == null || b == null) {
                        if (!beginTwoFingerGesture()) return true
                        a = activePointers[gesturePid0] ?: return true
                        b = activePointers[gesturePid1] ?: return true
                    }
                    val dist = max(1f, hypot(a.first - b.first, a.second - b.second))
                    val midX = (a.first + b.first) * 0.5f
                    val midY = (a.second + b.second) * 0.5f
                    val vw = width.toFloat().coerceAtLeast(1f)
                    val vh = height.toFloat().coerceAtLeast(1f)
                    val ws = project.workspaceBounds()
                    val iw = ws.width.coerceAtLeast(1f)
                    val ih = ws.height.coerceAtLeast(1f)
                    val targetZoom = CropZoomMath.clampZoom(zoom * (dist / max(1f, gesturePrevDist)))
                    val stepped = CropZoomMath.pinchStepTransform(
                        prevMidX = gesturePrevMidX,
                        prevMidY = gesturePrevMidY,
                        curMidX = midX,
                        curMidY = midY,
                        targetZoom = targetZoom,
                        viewportW = vw,
                        viewportH = vh,
                        imageW = iw,
                        imageH = ih,
                        currentZoom = zoom,
                        currentPanX = panX,
                        currentPanY = panY
                    )
                    zoom = stepped.zoom
                    val (cx, cy) = CropZoomMath.clampPan(stepped.panX, stepped.panY, vw, vh, iw, ih, zoom)
                    panX = cx
                    panY = cy
                    gesturePrevDist = dist
                    gesturePrevMidX = midX
                    gesturePrevMidY = midY
                    autoFit = false
                    notifyZoomChanged()
                    notifyViewportOrGridChanged()
                    invalidate()
                    return true
                }
                if (gestureWaitingAllUp) {
                    if (event.pointerCount == 1 && zoomModeEnabled) {
                        panX += event.x - lastTouchX
                        panY += event.y - lastTouchY
                        autoFit = false
                        clampPan()
                        lastTouchX = event.x
                        lastTouchY = event.y
                        notifyZoomChanged()
                        notifyViewportOrGridChanged()
                        invalidate()
                    }
                    return true
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val liftedId = event.getPointerId(event.actionIndex)
                syncActivePointers(event)
                activePointers.remove(liftedId)
                if (activePointers.size >= 2) {
                    if (liftedId == gesturePid0 || liftedId == gesturePid1 || !gestureActive) {
                        beginTwoFingerGesture()
                    }
                } else {
                    gestureActive = false
                    gesturePid0 = -1
                    gesturePid1 = -1
                    gestureWaitingAllUp = true
                    val rem = activePointers.values.firstOrNull()
                    if (rem != null) {
                        lastTouchX = rem.first
                        lastTouchY = rem.second
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointers.clear()
                gestureActive = false
                gesturePid0 = -1
                gesturePid1 = -1
                if (gestureWaitingAllUp) {
                    gestureWaitingAllUp = false
                    emptyTapPending = false
                    dragMode = DragMode.NONE
                    return true
                }
            }
        }


        if (zoomModeEnabled && toolMode != StageToolMode.CROP) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragMode = DragMode.PAN
                    emptyTapPending = false
                    lastTouchX = event.x
                    lastTouchY = event.y
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragMode == DragMode.PAN && !gestureActive) {
                        panX += event.x - lastTouchX
                        panY += event.y - lastTouchY
                        autoFit = false
                        clampPan()
                        lastTouchX = event.x
                        lastTouchY = event.y
                        notifyZoomChanged()
                        notifyViewportOrGridChanged()
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragMode = DragMode.NONE
            }
            return true
        }

        if (!gestureActive && !gestureWaitingAllUp && (toolMode == StageToolMode.NORMAL || toolMode == StageToolMode.SELECT_ARTBOARD)) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    tempTitleHitRectsForMath.clear()
                    for (entry in artboardTitleHitRects) {
                        val r = entry.second
                        tempTitleHitRectsForMath.add(
                            entry.first to MultiSelectAndArtboardMath.BoundsRect(r.left, r.top, r.right, r.bottom)
                        )
                    }
                    val hitAbId = MultiSelectAndArtboardMath.findArtboardTitleAt(tempTitleHitRectsForMath, event.x, event.y, dpPx(4f))
                    if (hitAbId != null) {
                        pendingTitleArtboardId = hitAbId
                        pendingTitleDownX = event.x
                        pendingTitleDownY = event.y
                        return true
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (pendingTitleArtboardId != null) {
                        if (hypot(event.x - pendingTitleDownX, event.y - pendingTitleDownY) > dpPx(12f)) {
                            pendingTitleArtboardId = null
                        } else {
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val targetAbId = pendingTitleArtboardId
                    if (targetAbId != null) {
                        pendingTitleArtboardId = null
                        suppressNextAutoFit = true
                        onArtboardSelected?.invoke(targetAbId)
                        invalidate()
                        return true
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    pendingTitleArtboardId = null
                }
            }
        }

        val (px, py) = viewToProject(event.x, event.y)

        when (toolMode) {
            StageToolMode.CROP -> {
                handleCropTouch(event, px, py)
                return true
            }
            StageToolMode.DRAW -> {
                handleFreehandDraw(event, px, py)
                return true
            }
            StageToolMode.PERSPECTIVE -> {
                handlePerspectiveTouch(event, px, py)
                return true
            }
            StageToolMode.MASK -> {
                handleMaskTouch(event, px, py)
                return true
            }
            StageToolMode.BEZIER -> {
                handleBezierTouch(event, px, py)
                return true
            }
            StageToolMode.BITMAP_ERASER -> {
                handleBitmapEraserTouch(event, px, py)
                return true
            }
            StageToolMode.WARP -> {
                handleWarpTouch(event, px, py)
                return true
            }
            StageToolMode.CUTOUT -> {
                handleCutoutTouch(event, px, py)
                return true
            }
            StageToolMode.RETOUCH -> {
                handleRetouchTouch(event, px, py)
                return true
            }
            StageToolMode.SHADOW_OFFSET -> {
                handleShadowOffsetTouch(event, px, py)
                return true
            }
            StageToolMode.SHAPE_BUILDER -> {
                handleShapeBuilderTouch(event, px, py)
                return true
            }
            StageToolMode.SELECT_ARTBOARD -> {
                handleSelectArtboardTouch(event, px, py)
                return true
            }
            StageToolMode.EYEDROPPER -> {
                val ab = project.activeArtboard()
                val pw = ab.width.toFloat().coerceAtLeast(1f)
                val ph = ab.height.toFloat().coerceAtLeast(1f)
                val clampedPx = px.coerceIn(ab.x, ab.x + pw)
                val clampedPy = py.coerceIn(ab.y, ab.y + ph)
                eyedropperX = clampedPx
                eyedropperY = clampedPy
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> eyedropperDragging = true
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> eyedropperDragging = false
                }
                if (event.actionMasked == MotionEvent.ACTION_DOWN || eyedropperBitmap == null || eyedropperBitmap?.isRecycled == true || (eyedropperBitmapDirty && !eyedropperDragging)) {
                    ensureEyedropperBitmap()
                }
                eyedropperBitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }?.let { snap ->
                    val ix = (((clampedPx - ab.x) / pw) * (snap.width - 1)).roundToInt().coerceIn(0, snap.width - 1)
                    val iy = (((clampedPy - ab.y) / ph) * (snap.height - 1)).roundToInt().coerceIn(0, snap.height - 1)
                    eyedropperColor = snap.getPixel(ix, iy)
                    onEyedropperColor?.invoke(eyedropperColor)
                    onEyedropperSampled?.invoke(clampedPx, clampedPy, eyedropperColor)
                }
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    onEyedropperCommit?.invoke(eyedropperColor)
                }
                invalidate()
                return true
            }
            StageToolMode.NORMAL -> Unit
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragSnapshotSent = false
                dragSlopPassed = false
                touchStartViewX = event.x
                touchStartViewY = event.y
                lastTouchViewX = event.x
                lastTouchViewY = event.y
                touchStartProjX = px
                touchStartProjY = py

                // Priority 1: Dragging an editable Grid Guide when gridEditMode is ON
                if (grid.enabled && gridEditMode && grid.showGuides) {
                    val ab = project.activeArtboard()
                    val lx = px - ab.x
                    val ly = py - ab.y
                    val hitDist = max(28f / baseScale, 20f)
                    val pw = ab.width.toFloat().coerceAtLeast(1f)
                    val ph = ab.height.toFloat().coerceAtLeast(1f)
                    var bestH = -1
                    var bestHD = hitDist
                    for (i in grid.hGuides.indices) {
                        val d = abs(ly - grid.hGuides[i] * ph)
                        if (d < bestHD) {
                            bestHD = d; bestH = i
                        }
                    }
                    var bestV = -1
                    var bestVD = hitDist
                    for (i in grid.vGuides.indices) {
                        val d = abs(lx - grid.vGuides[i] * pw)
                        if (d < bestVD) {
                            bestVD = d; bestV = i
                        }
                    }
                    if (bestH >= 0 || bestV >= 0) {
                        val pickH = bestH >= 0 && (bestV < 0 || bestHD <= bestVD)
                        selectedGuideIsHorizontal = pickH
                        selectedGuideIndex = if (pickH) bestH else bestV
                        dragMode = DragMode.MOVE_GUIDE
                        val normPos = if (pickH) grid.hGuides[bestH] else grid.vGuides[bestV]
                        onGuideSelected?.invoke(pickH, selectedGuideIndex, normPos)
                        invalidate()
                        return true
                    }
                }

                if (selectedLayerIds.size >= 2) {
                    val multiHandle = hitTestMultiTransformHandle(px, py)
                    if (multiHandle != LayerTransformMath.StageHandleHit.NONE) {
                        val gMap = project.groupMap()
                        val selLayers = project.layers.filter {
                            it.id in selectedLayerIds &&
                                !project.isLayerEffectivelyHidden(it, gMap) &&
                                !project.isLayerEffectivelyLocked(it, gMap)
                        }
                        val union = MultiSelectAndArtboardMath.computeLayersUnionBounds(selLayers)
                        if (union != null && selLayers.isNotEmpty()) {
                            multiTransformOrigins = selLayers.map { layer ->
                                MultiSelectAndArtboardMath.LayerOriginSnapshot(
                                    id = layer.id,
                                    x = layer.x,
                                    y = layer.y,
                                    width = layer.width,
                                    height = layer.height,
                                    rotation = layer.rotation,
                                    fontSize = (layer as? TextLayer)?.fontSize ?: 0f
                                )
                            }
                            multiGroupOrigCx = union.centerX
                            multiGroupOrigCy = union.centerY
                            multiGroupCx = union.centerX
                            multiGroupCy = union.centerY
                            multiGroupOrigW = union.width.coerceAtLeast(16f)
                            multiGroupOrigH = union.height.coerceAtLeast(16f)
                            multiGroupActiveW = multiGroupOrigW
                            multiGroupActiveH = multiGroupOrigH
                            multiGroupPreviewRot = 0f
                            activeSelectionHandle = multiHandle
                            if (multiHandle == LayerTransformMath.StageHandleHit.ROTATE) {
                                dragMode = DragMode.MULTI_ROTATE
                                origTouchAngleDeg = (atan2(py - multiGroupCy, px - multiGroupCx) * 180.0 / PI).toFloat()
                            } else {
                                dragMode = DragMode.MULTI_RESIZE_CORNER
                                multiScaleEdgeMode = when (multiHandle) {
                                    LayerTransformMath.StageHandleHit.RESIZE_LEFT,
                                    LayerTransformMath.StageHandleHit.RESIZE_RIGHT -> 1
                                    LayerTransformMath.StageHandleHit.RESIZE_TOP,
                                    LayerTransformMath.StageHandleHit.RESIZE_BOTTOM -> 2
                                    else -> 0
                                }
                            }
                            invalidate()
                            return true
                        }
                    }
                }

                val gMap = project.groupMap()
                val sel = if (selectedLayerIds.size <= 1) {
                    project.layers.firstOrNull {
                        it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(
                            project.isLayerEffectivelyHidden(it, gMap),
                            project.isLayerEffectivelyLocked(it, gMap)
                        )
                    }
                } else null
                if (sel != null) {
                    val hitHandleEnum = resolveHandleHitEnum(sel, px, py)
                    val handleDragMode = handleHitToDragMode(hitHandleEnum)
                    if (handleDragMode != DragMode.NONE) {
                        activeSelectionHandle = hitHandleEnum
                        dragMode = handleDragMode
                        origLayerX = sel.x
                        origLayerY = sel.y
                        origLayerW = sel.width
                        origLayerH = sel.height
                        origRot = sel.rotation
                        origFontSize = (sel as? TextLayer)?.fontSize ?: 0f
                        origAspect = (sel.width / sel.height.coerceAtLeast(1f)).coerceAtLeast(0.05f)
                        origTouchAngleDeg = (atan2(py - sel.y, px - sel.x) * 180.0 / PI).toFloat()
                        val (lx, ly) = projectToLayerLocal(sel, px, py)
                        origLocalX = lx
                        origLocalY = ly
                        origHandleEdgeOffsetX = when (handleDragMode) {
                            DragMode.RESIZE_LEFT -> lx + sel.width / 2f
                            else -> lx - sel.width / 2f
                        }
                        origHandleEdgeOffsetY = when (handleDragMode) {
                            DragMode.RESIZE_TOP -> ly + sel.height / 2f
                            else -> ly - sel.height / 2f
                        }
                        invalidate()
                        return true
                    }
                }

                cancelPendingContextMenu()
                pendingMultiTapSingleId = null
                lastTouchProjX = px
                lastTouchProjY = py
                moveAnchorProjX = px
                moveAnchorProjY = py

                val hit = hitTestLayer(px, py)
                if (hit != null) {
                    if (selectedLayerIds.size >= 2 && hit.id in selectedLayerIds) {
                        pendingMultiTapSingleId = hit.id
                        multiMoveOrigins = project.layers
                            .filter {
                                it.id in selectedLayerIds &&
                                    !project.isLayerEffectivelyHidden(it, gMap) &&
                                    !project.isLayerEffectivelyLocked(it, gMap)
                            }
                            .associate { it.id to (it.x to it.y) }
                        if (multiMoveOrigins.isNotEmpty()) {
                            dragMode = DragMode.MOVE
                            origLayerX = hit.x
                            origLayerY = hit.y
                            scheduleContextMenuHold()
                        } else {
                            dragMode = DragMode.NONE
                        }
                    } else {
                        val (grpIds, singleId) = MultiSelectAndArtboardMath.resolveCanvasTapSelection(
                            project = project,
                            tappedLayerId = hit.id,
                            activeEnteredGroupId = activeEnteredGroupId
                        )
                        if (grpIds.size >= 2) {
                            if (activeEnteredGroupId != null && hit.groupId !in project.descendantGroupIds(activeEnteredGroupId!!)) {
                                activeEnteredGroupId = null
                                onEnteredGroupChanged?.invoke(null)
                            }
                            if (selectedLayerIds != grpIds) {
                                selectedLayerIds = grpIds
                                onMultiLayerSelected?.invoke(grpIds)
                            }
                            multiMoveOrigins = project.layers
                                .filter {
                                    it.id in grpIds &&
                                        !project.isLayerEffectivelyHidden(it, gMap) &&
                                        !project.isLayerEffectivelyLocked(it, gMap)
                                }
                                .associate { it.id to (it.x to it.y) }
                            if (multiMoveOrigins.isNotEmpty()) {
                                dragMode = DragMode.MOVE
                                scheduleContextMenuHold()
                            } else {
                                dragMode = DragMode.NONE
                            }
                            origLayerX = hit.x
                            origLayerY = hit.y
                        } else {
                            if (activeEnteredGroupId != null && (hit.groupId == null || hit.groupId !in project.descendantGroupIds(activeEnteredGroupId!!))) {
                                activeEnteredGroupId = null
                                onEnteredGroupChanged?.invoke(null)
                            }
                            multiMoveOrigins = emptyMap()
                            val targetId = singleId ?: hit.id
                            if (!(selectedLayerId == targetId && selectedLayerIds.isEmpty())) {
                                selectedLayerIds = emptySet()
                                onLayerSelected?.invoke(targetId)
                            }
                            if (!project.isLayerEffectivelyLocked(hit, gMap)) {
                                dragMode = DragMode.MOVE
                                origLayerX = hit.x
                                origLayerY = hit.y
                                scheduleContextMenuHold()
                            } else {
                                dragMode = DragMode.NONE
                            }
                        }
                    }
                } else {
                    multiMoveOrigins = emptyMap()
                    dragMode = DragMode.NONE
                    emptyTapPending = true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                lastTouchViewX = event.x
                lastTouchViewY = event.y
                if (hypot(event.x - touchStartViewX, event.y - touchStartViewY) >= dpPx(4f)) {
                    cancelPendingContextMenu()
                }
                val gMap = project.groupMap()
                if (dragMode == DragMode.NONE && emptyTapPending && dragToSelectEnabled) {
                    if (hypot(event.x - touchStartViewX, event.y - touchStartViewY) >= dpPx(5f)) {
                        tempSelectableLayers.clear()
                        for (l in project.layers) {
                            if (!project.isLayerEffectivelyHidden(l, gMap) && !project.isLayerEffectivelyLocked(l, gMap)) {
                                tempSelectableLayers.add(l)
                            }
                        }
                        dragMode = DragMode.MARQUEE
                        emptyTapPending = false
                        marqueeRect = RectF(touchStartProjX, touchStartProjY, px, py)
                        selectedLayerIds = MultiSelectAndArtboardMath.selectIntersectingLayers(
                            tempSelectableLayers, touchStartProjX, touchStartProjY, px, py
                        )
                        invalidate()
                        return true
                    }
                }
                if (dragMode == DragMode.MARQUEE) {
                    tempSelectableLayers.clear()
                    for (l in project.layers) {
                        if (!project.isLayerEffectivelyHidden(l, gMap) && !project.isLayerEffectivelyLocked(l, gMap)) {
                            tempSelectableLayers.add(l)
                        }
                    }
                    marqueeRect = RectF(touchStartProjX, touchStartProjY, px, py)
                    val hitIds = MultiSelectAndArtboardMath.selectIntersectingLayers(
                        tempSelectableLayers, touchStartProjX, touchStartProjY, px, py
                    )
                    if (hitIds != selectedLayerIds) {
                        selectedLayerIds = hitIds
                    }
                    invalidate()
                    return true
                }
                if (emptyTapPending && hypot(event.x - touchStartViewX, event.y - touchStartViewY) >= dpPx(5f)) {
                    emptyTapPending = false
                }
                if (dragMode == DragMode.MOVE_GUIDE) {
                    val ab = project.activeArtboard()
                    val pw = ab.width.toFloat().coerceAtLeast(1f)
                    val ph = ab.height.toFloat().coerceAtLeast(1f)
                    var snappedLx = px - ab.x
                    var snappedLy = py - ab.y
                    if (advancedGridTool && grid.snap) {
                        val sp = SnapEngine.snapPoint(
                            x = snappedLx,
                            y = snappedLy,
                            canvasWidth = pw,
                            canvasHeight = ph,
                            gridEnabled = grid.enabled,
                            gridSize = grid.size,
                            zoom = baseScale,
                            magneticFieldPx = grid.magneticField,
                            snapStrengthPct = grid.snapStrength,
                            showGuides = false
                        )
                        snappedLx += sp.dx
                        snappedLy += sp.dy
                        onActiveSnapGuidesChanged?.invoke(
                            if (selectedGuideIsHorizontal) null else sp.guideX,
                            if (selectedGuideIsHorizontal) sp.guideY else null
                        )
                    } else {
                        onActiveSnapGuidesChanged?.invoke(null, null)
                    }
                    if (selectedGuideIsHorizontal && selectedGuideIndex in grid.hGuides.indices) {
                        val norm = (snappedLy / ph).coerceIn(0.01f, 0.99f)
                        val updated = grid.hGuides.toMutableList().apply { set(selectedGuideIndex, norm) }
                        grid = grid.copy(hGuides = updated)
                        onGridChanged?.invoke(grid)
                        onGuideSelected?.invoke(true, selectedGuideIndex, norm)
                    } else if (!selectedGuideIsHorizontal && selectedGuideIndex in grid.vGuides.indices) {
                        val norm = (snappedLx / pw).coerceIn(0.01f, 0.99f)
                        val updated = grid.vGuides.toMutableList().apply { set(selectedGuideIndex, norm) }
                        grid = grid.copy(vGuides = updated)
                        onGridChanged?.invoke(grid)
                        onGuideSelected?.invoke(false, selectedGuideIndex, norm)
                    }
                    return true
                }
                if (dragMode == DragMode.NONE) return true
                if ((dragMode == DragMode.MULTI_RESIZE_CORNER || dragMode == DragMode.MULTI_ROTATE) && multiTransformOrigins.isNotEmpty()) {
                    if (!dragSlopPassed) {
                        if (hypot(event.x - touchStartViewX, event.y - touchStartViewY) < dpPx(4f)) {
                            return true
                        }
                        dragSlopPassed = true
                    }
                    if (!dragSnapshotSent) {
                        dragSnapshotSent = true
                        RenderCacheManager.setInteractiveDrag(true)
                        onBeforeTransform?.invoke()
                    }
                    if (dragMode == DragMode.MULTI_ROTATE) {
                        val curAngleDeg = (atan2(py - multiGroupCy, px - multiGroupCx) * 180.0 / PI).toFloat()
                        var deltaDeg = curAngleDeg - origTouchAngleDeg
                        while (deltaDeg > 180f) deltaDeg -= 360f
                        while (deltaDeg < -180f) deltaDeg += 360f
                        if (grid.snap) {
                            deltaDeg = snapAngle(deltaDeg)
                        }
                        multiGroupPreviewRot = deltaDeg
                        val poses = MultiSelectAndArtboardMath.computeGroupRotateTransform(
                            origins = multiTransformOrigins,
                            pivotX = multiGroupCx,
                            pivotY = multiGroupCy,
                            deltaDeg = deltaDeg
                        )
                        val updated = project.layers.map { l ->
                            val pose = poses[l.id]
                            if (pose != null) l.copyBase(x = pose.x, y = pose.y, rotation = pose.rotation) else l
                        }
                        onMultiLayersTransformed?.invoke(updated)
                        invalidate()
                    } else {
                        var rawScale = if (multiScaleEdgeMode == 1) {
                            val origDx = touchStartProjX - multiScaleAnchorX
                            if (abs(origDx) > 8f) ((px - multiScaleAnchorX) / origDx) else 1f
                        } else if (multiScaleEdgeMode == 2) {
                            val origDy = touchStartProjY - multiScaleAnchorY
                            if (abs(origDy) > 8f) ((py - multiScaleAnchorY) / origDy) else 1f
                        } else {
                            val diagX = touchStartProjX - multiScaleAnchorX
                            val diagY = touchStartProjY - multiScaleAnchorY
                            val lenSq = (diagX * diagX + diagY * diagY).coerceAtLeast(64f)
                            (((px - multiScaleAnchorX) * diagX + (py - multiScaleAnchorY) * diagY) / lenSq)
                        }.coerceIn(0.12f, 10f)

                        if (grid.snap || grid.artboardSnap) {
                            val ab = project.activeArtboard()
                            val pw = ab.width.toFloat().coerceAtLeast(1f)
                            val ph = ab.height.toFloat().coerceAtLeast(1f)
                            val sxPreview = if (multiScaleEdgeMode == 2) 1f else rawScale
                            val syPreview = if (multiScaleEdgeMode == 1) 1f else rawScale
                            val activeW = multiGroupOrigW * sxPreview
                            val activeH = multiGroupOrigH * syPreview
                            val activeCx = multiScaleAnchorX + (multiGroupOrigCx - multiScaleAnchorX) * sxPreview
                            val activeCy = multiScaleAnchorY + (multiGroupOrigCy - multiScaleAnchorY) * syPreview
                            val candEdgeX = if (multiScaleEdgeMode == 2) Float.NaN else if (touchStartProjX >= multiScaleAnchorX) activeCx + activeW * 0.5f else activeCx - activeW * 0.5f
                            val candEdgeY = if (multiScaleEdgeMode == 1) Float.NaN else if (touchStartProjY >= multiScaleAnchorY) activeCy + activeH * 0.5f else activeCy - activeH * 0.5f
                            val effGridMesh = grid.snap && (grid.showPixelGrid || advancedGridTool)
                            val snapX = if (!candEdgeX.isNaN()) {
                                LayerTransformMath.snapEdgeCoordinate(
                                    rawCoord = candEdgeX - ab.x,
                                    draggedCrossStart = (activeCy - activeH * 0.5f) - ab.y,
                                    draggedCrossEnd = (activeCy + activeH * 0.5f) - ab.y,
                                    isHorizontalAxisCoord = true,
                                    canvasWidth = pw,
                                    canvasHeight = ph,
                                    otherBounds = emptyList(),
                                    snapEnabled = true,
                                    gridEnabled = grid.enabled,
                                    showGuides = grid.showGuides,
                                    guidesNorm = grid.vGuides,
                                    showPixelGrid = effGridMesh,
                                    gridStep = grid.size,
                                    baseScale = baseScale,
                                    magneticFieldPx = grid.magneticField,
                                    includeArtboardLines = grid.artboardSnap
                                )
                            } else null
                            val snapY = if (!candEdgeY.isNaN()) {
                                LayerTransformMath.snapEdgeCoordinate(
                                    rawCoord = candEdgeY - ab.y,
                                    draggedCrossStart = (activeCx - activeW * 0.5f) - ab.x,
                                    draggedCrossEnd = (activeCx + activeW * 0.5f) - ab.x,
                                    isHorizontalAxisCoord = false,
                                    canvasWidth = pw,
                                    canvasHeight = ph,
                                    otherBounds = emptyList(),
                                    snapEnabled = true,
                                    gridEnabled = grid.enabled,
                                    showGuides = grid.showGuides,
                                    guidesNorm = grid.hGuides,
                                    showPixelGrid = effGridMesh,
                                    gridStep = grid.size,
                                    baseScale = baseScale,
                                    magneticFieldPx = grid.magneticField,
                                    includeArtboardLines = grid.artboardSnap
                                )
                            } else null
                            val distX = if (snapX?.snapped == true) abs((snapX.snappedCoord + ab.x) - candEdgeX) else Float.MAX_VALUE
                            val distY = if (snapY?.snapped == true) abs((snapY.snappedCoord + ab.y) - candEdgeY) else Float.MAX_VALUE
                            val guidesOut = ArrayList<LayerTransformMath.SmartGuideLine>(4)
                            if (snapX?.snapped == true && distX <= distY) {
                                val targetWorldX = snapX.snappedCoord + ab.x
                                val origSpanX = abs((if (touchStartProjX >= multiScaleAnchorX) multiGroupOrigCx + multiGroupOrigW * 0.5f else multiGroupOrigCx - multiGroupOrigW * 0.5f) - multiScaleAnchorX).coerceAtLeast(8f)
                                rawScale = (abs(targetWorldX - multiScaleAnchorX) / origSpanX).coerceIn(0.12f, 10f)
                                for (g in snapX.guides) {
                                    guidesOut.add(g.copy(coord = g.coord + ab.x, startSpan = g.startSpan + ab.y, endSpan = g.endSpan + ab.y))
                                }
                            } else if (snapY?.snapped == true) {
                                val targetWorldY = snapY.snappedCoord + ab.y
                                val origSpanY = abs((if (touchStartProjY >= multiScaleAnchorY) multiGroupOrigCy + multiGroupOrigH * 0.5f else multiGroupOrigCy - multiGroupOrigH * 0.5f) - multiScaleAnchorY).coerceAtLeast(8f)
                                rawScale = (abs(targetWorldY - multiScaleAnchorY) / origSpanY).coerceIn(0.12f, 10f)
                                for (g in snapY.guides) {
                                    guidesOut.add(g.copy(coord = g.coord + ab.y, startSpan = g.startSpan + ab.x, endSpan = g.endSpan + ab.x))
                                }
                            }
                            activeSmartGuides = guidesOut
                        } else {
                            activeSmartGuides = emptyList()
                        }

                        val scaleX = if (multiScaleEdgeMode == 2) 1f else rawScale
                        val scaleY = if (multiScaleEdgeMode == 1) 1f else rawScale
                        multiGroupActiveW = multiGroupOrigW * scaleX
                        multiGroupActiveH = multiGroupOrigH * scaleY
                        multiGroupCx = multiScaleAnchorX + (multiGroupOrigCx - multiScaleAnchorX) * scaleX
                        multiGroupCy = multiScaleAnchorY + (multiGroupOrigCy - multiScaleAnchorY) * scaleY
                        val poses = MultiSelectAndArtboardMath.computeGroupAxisScaleTransform(
                            origins = multiTransformOrigins,
                            anchorX = multiScaleAnchorX,
                            anchorY = multiScaleAnchorY,
                            scaleX = scaleX,
                            scaleY = scaleY
                        )
                        val updated = project.layers.map { l ->
                            val pose = poses[l.id]
                            if (pose == null) {
                                l
                            } else if (l is TextLayer) {
                                if (pose.fontSize > 0f && multiScaleEdgeMode == 0) {
                                    val probe = l.copy(fontSize = pose.fontSize.coerceIn(10f, 520f))
                                    val (nw, nh) = PixelLabRenderer.measureWrappedTextBounds(probe, pose.width, context)
                                    probe.copy(x = pose.x, y = pose.y, width = nw, height = nh)
                                } else if (multiScaleEdgeMode == 1) {
                                    val (nw, nh) = PixelLabRenderer.measureWrappedTextBounds(l, pose.width, context)
                                    l.copy(x = pose.x, y = pose.y, width = nw, height = nh)
                                } else {
                                    val origSnap = multiTransformOrigins.firstOrNull { it.id == l.id }
                                    val origH = origSnap?.height?.coerceAtLeast(1f) ?: l.height.coerceAtLeast(1f)
                                    val ratio = (pose.height / origH).coerceIn(0.15f, 10f)
                                    val baseFs = (origSnap?.fontSize ?: l.fontSize).coerceAtLeast(10f)
                                    val probe = l.copy(fontSize = (baseFs * ratio).coerceIn(10f, 520f))
                                    val (nw, nh) = PixelLabRenderer.measureWrappedTextBounds(probe, pose.width, context)
                                    probe.copy(x = pose.x, y = pose.y, width = nw, height = nh)
                                }
                            } else {
                                l.copyBase(x = pose.x, y = pose.y, width = pose.width, height = pose.height)
                            }
                        }
                        onMultiLayersTransformed?.invoke(updated)
                        invalidate()
                    }
                    return true
                }
                if (dragMode == DragMode.MOVE && multiMoveOrigins.size >= 2) {
                    lastTouchProjX = px
                    lastTouchProjY = py
                    if (!dragSlopPassed) {
                        val moveSlop = moveTouchSlopPx()
                        if (hypot(event.x - touchStartViewX, event.y - touchStartViewY) < moveSlop) {
                            return true
                        }
                        cancelPendingContextMenu()
                        pendingMultiTapSingleId = null
                        val (anchorVx, anchorVy) = LayerTransformMath.computeSlopBoundaryViewPoint(
                            touchStartViewX, touchStartViewY, event.x, event.y, moveSlop
                        )
                        val (axProj, ayProj) = viewToProject(anchorVx, anchorVy)
                        moveAnchorProjX = axProj
                        moveAnchorProjY = ayProj
                        dragSlopPassed = true
                    }
                    if (!dragSnapshotSent) {
                        dragSnapshotSent = true
                        RenderCacheManager.setInteractiveDrag(true)
                        onBeforeTransform?.invoke()
                    }
                    var dx = px - moveAnchorProjX
                    var dy = py - moveAnchorProjY
                    if (grid.snap || grid.artboardSnap) {
                        val ab = project.activeArtboard()
                        val selectedOrigBounds = multiMoveOrigins.entries.mapNotNull { (id, origPos) ->
                            val layer = project.layers.firstOrNull { it.id == id } ?: return@mapNotNull null
                            val (hw, hh) = LayerTransformMath.rotatedHalfExtents(layer.width, layer.height, layer.rotation)
                            LayerTransformMath.LayerBounds(
                                id = id,
                                left = origPos.first - hw,
                                centerX = origPos.first,
                                right = origPos.first + hw,
                                top = origPos.second - hh,
                                centerY = origPos.second,
                                bottom = origPos.second + hh
                            )
                        }
                        if (selectedOrigBounds.isNotEmpty()) {
                            val uLeft = selectedOrigBounds.minOf { it.left }
                            val uTop = selectedOrigBounds.minOf { it.top }
                            val uRight = selectedOrigBounds.maxOf { it.right }
                            val uBottom = selectedOrigBounds.maxOf { it.bottom }
                            val otherBounds = if (grid.snap) {
                                project.layers.filter {
                                    it.id !in multiMoveOrigins.keys && !project.isLayerEffectivelyHidden(it, gMap)
                                }.map { l ->
                                    val (hw, hh) = LayerTransformMath.rotatedHalfExtents(l.width, l.height, l.rotation)
                                    LayerTransformMath.LayerBounds(
                                        id = l.id,
                                        left = l.x - hw,
                                        centerX = l.x,
                                        right = l.x + hw,
                                        top = l.y - hh,
                                        centerY = l.y,
                                        bottom = l.y + hh
                                    )
                                }.toMutableList()
                            } else mutableListOf()
                            if (grid.artboardSnap) {
                                for (art in project.effectiveArtboards()) {
                                    if (art.id != ab.id) {
                                        otherBounds.add(
                                            LayerTransformMath.LayerBounds(
                                                id = "__ab_${art.id}",
                                                left = art.x,
                                                centerX = art.x + art.width * 0.5f,
                                                right = art.x + art.width,
                                                top = art.y,
                                                centerY = art.y + art.height * 0.5f,
                                                bottom = art.y + art.height
                                            )
                                        )
                                    }
                                }
                            }
                            val mSnap = LayerTransformMath.snapMultiSelectMove(
                                unionLeft = uLeft,
                                unionTop = uTop,
                                unionRight = uRight,
                                unionBottom = uBottom,
                                rawDx = dx,
                                rawDy = dy,
                                artboardX = ab.x,
                                artboardY = ab.y,
                                artboardWidth = ab.width.toFloat(),
                                artboardHeight = ab.height.toFloat(),
                                otherBounds = otherBounds,
                                advancedGridTool = advancedGridTool,
                                snapEnabled = grid.snap,
                                artboardSnap = grid.artboardSnap,
                                gridEnabled = grid.enabled,
                                gridSize = grid.size,
                                showGuides = grid.showGuides,
                                vGuidesNorm = grid.vGuides,
                                hGuidesNorm = grid.hGuides,
                                showPixelGrid = grid.showPixelGrid || advancedGridTool,
                                baseScale = baseScale,
                                magneticFieldPx = grid.magneticField,
                                snapStrengthPct = grid.snapStrength
                            )
                            dx = mSnap.snappedDx
                            dy = mSnap.snappedDy
                            activeSmartGuides = mSnap.guides
                            onActiveSnapGuidesChanged?.invoke(mSnap.advGuideX, mSnap.advGuideY)
                        }
                    } else {
                        activeSmartGuides = emptyList()
                        onActiveSnapGuidesChanged?.invoke(null, null)
                    }
                    val movedMap = HashMap<String, Pair<Float, Float>>(multiMoveOrigins.size)
                    for ((id, orig) in multiMoveOrigins) {
                        movedMap[id] = (orig.first + dx) to (orig.second + dy)
                    }
                    onMultiLayersMoved?.invoke(movedMap)
                    return true
                }
                if (dragMode == DragMode.MOVE) {
                    lastTouchProjX = px
                    lastTouchProjY = py
                }
                val sel = project.layers.firstOrNull {
                    it.id == selectedLayerId &&
                        !project.isLayerEffectivelyHidden(it, gMap) &&
                        !project.isLayerEffectivelyLocked(it, gMap)
                } ?: return true

                if (!dragSlopPassed) {
                    if (dragMode == DragMode.MOVE) {
                        val moveSlop = moveTouchSlopPx()
                        if (hypot(event.x - touchStartViewX, event.y - touchStartViewY) < moveSlop) {
                            return true
                        }
                        cancelPendingContextMenu()
                        val (anchorVx, anchorVy) = LayerTransformMath.computeSlopBoundaryViewPoint(
                            touchStartViewX, touchStartViewY, event.x, event.y, moveSlop
                        )
                        val (axProj, ayProj) = viewToProject(anchorVx, anchorVy)
                        moveAnchorProjX = axProj
                        moveAnchorProjY = ayProj
                        dragSlopPassed = true
                    } else {
                        if (hypot(event.x - touchStartViewX, event.y - touchStartViewY) < dpPx(5f)) {
                            return true
                        }
                        dragSlopPassed = true
                    }
                }

                if (!dragSnapshotSent) {
                    dragSnapshotSent = true
                    RenderCacheManager.setInteractiveDrag(true)
                    onBeforeTransform?.invoke()
                }

                when (dragMode) {
                    DragMode.MOVE -> {
                        var nx = origLayerX + (px - moveAnchorProjX)
                        var ny = origLayerY + (py - moveAnchorProjY)
                        val ab = project.activeArtboard()
                        if (advancedGridTool && (grid.snap || grid.artboardSnap)) {
                            activeSmartGuides = emptyList()
                            val (halfW, halfH) = LayerTransformMath.rotatedHalfExtents(sel.width, sel.height, sel.rotation)
                            val sd = SnapEngine.snapDelta(
                                left = nx - halfW - ab.x,
                                centerX = nx - ab.x,
                                right = nx + halfW - ab.x,
                                top = ny - halfH - ab.y,
                                centerY = ny - ab.y,
                                bottom = ny + halfH - ab.y,
                                canvasWidth = ab.width.toFloat(),
                                canvasHeight = ab.height.toFloat(),
                                gridEnabled = grid.enabled,
                                gridSize = grid.size,
                                zoom = baseScale,
                                magneticFieldPx = grid.magneticField,
                                snapStrengthPct = grid.snapStrength,
                                showGuides = grid.showGuides,
                                vGuidesNorm = grid.vGuides,
                                hGuidesNorm = grid.hGuides
                            )
                            nx += sd.dx
                            ny += sd.dy
                            onActiveSnapGuidesChanged?.invoke(sd.guideX, sd.guideY)
                        } else if (grid.snap || grid.artboardSnap) {
                            onActiveSnapGuidesChanged?.invoke(null, null)
                            val (halfW, halfH) = LayerTransformMath.rotatedHalfExtents(sel.width, sel.height, sel.rotation)
                            val otherBounds = if (grid.snap) collectOtherLayerBounds(sel.id).toMutableList() else mutableListOf()
                            if (grid.artboardSnap) {
                                for (art in project.effectiveArtboards()) {
                                    otherBounds.add(
                                        LayerTransformMath.LayerBounds(
                                            id = "__ab_${art.id}",
                                            left = art.x,
                                            centerX = art.x + art.width * 0.5f,
                                            right = art.x + art.width,
                                            top = art.y,
                                            centerY = art.y + art.height * 0.5f,
                                            bottom = art.y + art.height
                                        )
                                    )
                                }
                            }
                            val snapRes = LayerTransformMath.snapMoveWithSmartGuides(
                                centerX = nx - ab.x,
                                centerY = ny - ab.y,
                                halfW = halfW,
                                halfH = halfH,
                                canvasWidth = ab.width.toFloat(),
                                canvasHeight = ab.height.toFloat(),
                                otherBounds = otherBounds.map {
                                    it.copy(
                                        left = it.left - ab.x,
                                        centerX = it.centerX - ab.x,
                                        right = it.right - ab.x,
                                        top = it.top - ab.y,
                                        centerY = it.centerY - ab.y,
                                        bottom = it.bottom - ab.y
                                    )
                                },
                                snapEnabled = grid.snap || grid.artboardSnap,
                                gridEnabled = grid.enabled,
                                showGuides = grid.showGuides,
                                vGuidesNorm = grid.vGuides,
                                hGuidesNorm = grid.hGuides,
                                showPixelGrid = grid.showPixelGrid,
                                gridStep = grid.size,
                                baseScale = baseScale,
                                magneticFieldPx = grid.magneticField
                            )
                            nx = snapRes.snappedX + ab.x
                            ny = snapRes.snappedY + ab.y
                            activeSmartGuides = snapRes.guides.map { g ->
                                LayerTransformMath.SmartGuideLine(
                                    isHorizontal = g.isHorizontal,
                                    coord = g.coord + if (g.isHorizontal) ab.y else ab.x,
                                    startSpan = g.startSpan + if (g.isHorizontal) ab.x else ab.y,
                                    endSpan = g.endSpan + if (g.isHorizontal) ab.x else ab.y,
                                    isCanvasOrCenter = g.isCanvasOrCenter
                                )
                            }
                        } else {
                            activeSmartGuides = emptyList()
                            onActiveSnapGuidesChanged?.invoke(null, null)
                        }
                        onLayerTransform?.invoke(sel.copyBase(x = nx, y = ny))
                    }
                    DragMode.RESIZE_CORNER -> {
                        val (lx, ly) = projectToOriginLocal(px, py)
                        val ax = -origLayerW / 2f
                        val ay = -origLayerH / 2f
                        val origDx = origLocalX - ax
                        val origDy = origLocalY - ay
                        val lenSq = (origDx * origDx + origDy * origDy).coerceAtLeast(64f)
                        var scale = (((lx - ax) * origDx + (ly - ay) * origDy) / lenSq).coerceIn(0.12f, 12f)
                        val minW = if (sel is TextLayer) 48f else 36f
                        val minH = 28f
                        sizeSnapMatchedW = false
                        sizeSnapMatchedH = false
                        sizeSnapRefWBounds = null
                        sizeSnapRefHBounds = null

                        val ab = project.activeArtboard()
                        val others = if (grid.snap) collectOtherLayerBounds(sel.id).toMutableList() else mutableListOf()
                        if (grid.artboardSnap) {
                            for (art in project.effectiveArtboards()) {
                                if (art.id != ab.id) {
                                    others.add(
                                        LayerTransformMath.LayerBounds(
                                            id = "__ab_${art.id}",
                                            left = art.x,
                                            centerX = art.x + art.width * 0.5f,
                                            right = art.x + art.width,
                                            top = art.y,
                                            centerY = art.y + art.height * 0.5f,
                                            bottom = art.y + art.height
                                        )
                                    )
                                }
                            }
                        }
                        val rawCornerW = (origLayerW * scale).coerceAtLeast(minW)
                        val rawCornerH = (rawCornerW / origAspect).coerceAtLeast(minH)
                        val normRot = ((origRot % 360f) + 360f) % 360f
                        val isHorizRot = abs(normRot) < 2.5f || abs(normRot - 180f) < 2.5f || abs(normRot - 360f) < 2.5f
                        val isVertRot = abs(normRot - 90f) < 2.5f || abs(normRot - 270f) < 2.5f
                        val (anchorCanvasX, anchorCanvasY) = originLocalShiftToCanvas(ax, ay)
                        val (rawCornerCanvasX, rawCornerCanvasY) = originLocalShiftToCanvas(
                            ax + rawCornerW,
                            ay + rawCornerH
                        )
                        val cornerSnap = LayerTransformMath.snapCornerResize(
                            rawW = rawCornerW,
                            rawH = rawCornerH,
                            origAspect = origAspect,
                            isShapeLayer = sel is ShapeLayer,
                            isHorizRot = isHorizRot,
                            isVertRot = isVertRot,
                            anchorCanvasX = anchorCanvasX,
                            anchorCanvasY = anchorCanvasY,
                            rawCornerCanvasX = rawCornerCanvasX,
                            rawCornerCanvasY = rawCornerCanvasY,
                            artboardX = ab.x,
                            artboardY = ab.y,
                            artboardWidth = ab.width.toFloat(),
                            artboardHeight = ab.height.toFloat(),
                            otherBounds = others,
                            snapEnabled = grid.snap,
                            artboardSnap = grid.artboardSnap,
                            gridEnabled = grid.enabled,
                            showGuides = grid.showGuides,
                            vGuidesNorm = grid.vGuides,
                            hGuidesNorm = grid.hGuides,
                            showPixelGrid = grid.showPixelGrid || advancedGridTool,
                            gridStep = grid.size,
                            baseScale = baseScale,
                            magneticFieldPx = grid.magneticField,
                            minW = minW,
                            minH = minH
                        )
                        activeSmartGuides = cornerSnap.guides
                        val edgeSnappedCorner = cornerSnap.edgeSnapped
                        var targetCornerW = cornerSnap.width
                        var targetCornerH = cornerSnap.height
                        scale = (targetCornerW / origLayerW.coerceAtLeast(1f)).coerceIn(0.12f, 12f)

                        if (grid.snap && !edgeSnappedCorner) {
                            val sizeSnap = LayerTransformMath.snapResizeDimensions(
                                rawW = targetCornerW,
                                rawH = targetCornerH,
                                centerX = origLayerX,
                                centerY = origLayerY,
                                otherBounds = collectOtherLayerBounds(sel.id),
                                snapEnabled = true,
                                gridEnabled = grid.enabled,
                                baseScale = baseScale,
                                magneticFieldPx = grid.magneticField,
                                snapW = true,
                                snapH = true
                            )
                            val dw = if (sizeSnap.matchedWidth) abs(sizeSnap.snappedW - targetCornerW) else Float.MAX_VALUE
                            val dh = if (sizeSnap.matchedHeight) abs(sizeSnap.snappedH - targetCornerH) else Float.MAX_VALUE
                            if (sizeSnap.matchedWidth && dw <= dh) {
                                scale = (sizeSnap.snappedW / origLayerW.coerceAtLeast(1f)).coerceIn(0.12f, 12f)
                                targetCornerW = (origLayerW * scale).coerceAtLeast(minW)
                                targetCornerH = (targetCornerW / origAspect).coerceAtLeast(minH)
                                sizeSnapMatchedW = true
                                sizeSnapRefWBounds = sizeSnap.matchedWidthBounds
                            } else if (sizeSnap.matchedHeight) {
                                scale = ((sizeSnap.snappedH * origAspect) / origLayerW.coerceAtLeast(1f)).coerceIn(0.12f, 12f)
                                targetCornerW = (origLayerW * scale).coerceAtLeast(minW)
                                targetCornerH = (targetCornerW / origAspect).coerceAtLeast(minH)
                                sizeSnapMatchedH = true
                                sizeSnapRefHBounds = sizeSnap.matchedHeightBounds
                            }
                        }
                        if (sel is TextLayer) {
                            val nextFont = (origFontSize * scale).coerceIn(14f, 450f)
                            val fontRatio = (nextFont / origFontSize.coerceAtLeast(1f)).coerceAtLeast(0.1f)
                            val targetW = (origLayerW * fontRatio).coerceAtLeast(48f)
                            val probe = sel.copy(fontSize = nextFont)
                            val (nw, nh) = PixelLabRenderer.measureWrappedTextBounds(probe, targetW, context)
                            val (nx, ny) = originLocalShiftToCanvas((nw - origLayerW) / 2f, (nh - origLayerH) / 2f)
                            onLayerTransform?.invoke(probe.copy(x = nx, y = ny, width = nw, height = nh))
                        } else {
                            val nw = targetCornerW.coerceAtLeast(36f)
                            val nh = targetCornerH.coerceAtLeast(28f)
                            val (nx, ny) = originLocalShiftToCanvas((nw - origLayerW) / 2f, (nh - origLayerH) / 2f)
                            onLayerTransform?.invoke(sel.copyBase(x = nx, y = ny, width = nw, height = nh))
                        }
                    }
                    DragMode.RESIZE_RIGHT -> {
                        val (lx, _) = projectToOriginLocal(px, py)
                        val rawRightEdge = lx - origHandleEdgeOffsetX
                        val rightEdge = snapLocalEdge(sel.id, rawRightEdge, isLocalXEdge = true, isPositiveSide = true)
                        val edgeDidSnap = activeSmartGuides.isNotEmpty()
                        val minW = if (sel is TextLayer) 64f else 36f
                        var targetW = (rightEdge - (-origLayerW / 2f)).coerceAtLeast(minW)
                        sizeSnapMatchedW = false
                        sizeSnapMatchedH = false
                        sizeSnapRefWBounds = null
                        sizeSnapRefHBounds = null
                        if (grid.snap && !edgeDidSnap) {
                            val sizeSnap = LayerTransformMath.snapResizeDimensions(
                                rawW = targetW,
                                rawH = sel.height,
                                centerX = origLayerX,
                                centerY = origLayerY,
                                otherBounds = collectOtherLayerBounds(sel.id),
                                snapEnabled = true,
                                gridEnabled = grid.enabled,
                                baseScale = baseScale,
                                magneticFieldPx = grid.magneticField,
                                snapW = true,
                                snapH = false
                            )
                            if (sizeSnap.matchedWidth && sizeSnap.snappedW >= minW) {
                                targetW = sizeSnap.snappedW
                                sizeSnapMatchedW = true
                                sizeSnapRefWBounds = sizeSnap.matchedWidthBounds
                            }
                        }
                        if (sel is TextLayer) {
                            val (nw, nh) = PixelLabRenderer.measureWrappedTextBounds(sel, targetW, context)
                            val (nx, ny) = originLocalShiftToCanvas((nw - origLayerW) / 2f, (nh - origLayerH) / 2f)
                            onLayerTransform?.invoke(sel.copy(x = nx, y = ny, width = nw, height = nh))
                        } else {
                            val (nx, ny) = originLocalShiftToCanvas((targetW - origLayerW) / 2f, 0f)
                            onLayerTransform?.invoke(sel.copyBase(x = nx, y = ny, width = targetW))
                        }
                    }
                    DragMode.RESIZE_LEFT -> {
                        val (lx, _) = projectToOriginLocal(px, py)
                        val rawLeftEdge = lx - origHandleEdgeOffsetX
                        val leftEdge = snapLocalEdge(sel.id, rawLeftEdge, isLocalXEdge = true, isPositiveSide = false)
                        val edgeDidSnap = activeSmartGuides.isNotEmpty()
                        val minW = if (sel is TextLayer) 64f else 36f
                        var targetW = ((origLayerW / 2f) - leftEdge).coerceAtLeast(minW)
                        sizeSnapMatchedW = false
                        sizeSnapMatchedH = false
                        sizeSnapRefWBounds = null
                        sizeSnapRefHBounds = null
                        if (grid.snap && !edgeDidSnap) {
                            val sizeSnap = LayerTransformMath.snapResizeDimensions(
                                rawW = targetW,
                                rawH = sel.height,
                                centerX = origLayerX,
                                centerY = origLayerY,
                                otherBounds = collectOtherLayerBounds(sel.id),
                                snapEnabled = true,
                                gridEnabled = grid.enabled,
                                baseScale = baseScale,
                                magneticFieldPx = grid.magneticField,
                                snapW = true,
                                snapH = false
                            )
                            if (sizeSnap.matchedWidth && sizeSnap.snappedW >= minW) {
                                targetW = sizeSnap.snappedW
                                sizeSnapMatchedW = true
                                sizeSnapRefWBounds = sizeSnap.matchedWidthBounds
                            }
                        }
                        if (sel is TextLayer) {
                            val (nw, nh) = PixelLabRenderer.measureWrappedTextBounds(sel, targetW, context)
                            val (nx, ny) = originLocalShiftToCanvas((origLayerW - nw) / 2f, (nh - origLayerH) / 2f)
                            onLayerTransform?.invoke(sel.copy(x = nx, y = ny, width = nw, height = nh))
                        } else {
                            val (nx, ny) = originLocalShiftToCanvas((origLayerW - targetW) / 2f, 0f)
                            onLayerTransform?.invoke(sel.copyBase(x = nx, y = ny, width = targetW))
                        }
                    }
                    DragMode.RESIZE_BOTTOM -> {
                        val (_, ly) = projectToOriginLocal(px, py)
                        val rawBottomEdge = ly - origHandleEdgeOffsetY
                        val bottomEdge = snapLocalEdge(sel.id, rawBottomEdge, isLocalXEdge = false, isPositiveSide = true)
                        val edgeDidSnap = activeSmartGuides.isNotEmpty()
                        val minH = if (sel is TextLayer) 28f else 32f
                        var targetH = (bottomEdge - (-origLayerH / 2f)).coerceAtLeast(minH)
                        sizeSnapMatchedW = false
                        sizeSnapMatchedH = false
                        sizeSnapRefWBounds = null
                        sizeSnapRefHBounds = null
                        if (grid.snap && !edgeDidSnap) {
                            val sizeSnap = LayerTransformMath.snapResizeDimensions(
                                rawW = sel.width,
                                rawH = targetH,
                                centerX = origLayerX,
                                centerY = origLayerY,
                                otherBounds = collectOtherLayerBounds(sel.id),
                                snapEnabled = true,
                                gridEnabled = grid.enabled,
                                baseScale = baseScale,
                                magneticFieldPx = grid.magneticField,
                                snapW = false,
                                snapH = true
                            )
                            if (sizeSnap.matchedHeight && sizeSnap.snappedH >= minH) {
                                targetH = sizeSnap.snappedH
                                sizeSnapMatchedH = true
                                sizeSnapRefHBounds = sizeSnap.matchedHeightBounds
                            }
                        }
                        if (sel is TextLayer) {
                            val ratio = (targetH / origLayerH.coerceAtLeast(1f)).coerceIn(0.15f, 12f)
                            val nextFont = (origFontSize * ratio).coerceIn(14f, 450f)
                            val probe = sel.copy(fontSize = nextFont)
                            val (nw, nh) = PixelLabRenderer.measureWrappedTextBounds(probe, origLayerW, context)
                            val (nx, ny) = originLocalShiftToCanvas(0f, (nh - origLayerH) / 2f)
                            onLayerTransform?.invoke(probe.copy(x = nx, y = ny, width = nw, height = nh))
                        } else {
                            val (nx, ny) = originLocalShiftToCanvas(0f, (targetH - origLayerH) / 2f)
                            onLayerTransform?.invoke(sel.copyBase(x = nx, y = ny, height = targetH))
                        }
                    }
                    DragMode.RESIZE_TOP -> {
                        val (_, ly) = projectToOriginLocal(px, py)
                        val rawTopEdge = ly - origHandleEdgeOffsetY
                        val topEdge = snapLocalEdge(sel.id, rawTopEdge, isLocalXEdge = false, isPositiveSide = false)
                        val edgeDidSnap = activeSmartGuides.isNotEmpty()
                        val minH = if (sel is TextLayer) 28f else 32f
                        var targetH = ((origLayerH / 2f) - topEdge).coerceAtLeast(minH)
                        sizeSnapMatchedW = false
                        sizeSnapMatchedH = false
                        sizeSnapRefWBounds = null
                        sizeSnapRefHBounds = null
                        if (grid.snap && !edgeDidSnap) {
                            val sizeSnap = LayerTransformMath.snapResizeDimensions(
                                rawW = sel.width,
                                rawH = targetH,
                                centerX = origLayerX,
                                centerY = origLayerY,
                                otherBounds = collectOtherLayerBounds(sel.id),
                                snapEnabled = true,
                                gridEnabled = grid.enabled,
                                baseScale = baseScale,
                                magneticFieldPx = grid.magneticField,
                                snapW = false,
                                snapH = true
                            )
                            if (sizeSnap.matchedHeight && sizeSnap.snappedH >= minH) {
                                targetH = sizeSnap.snappedH
                                sizeSnapMatchedH = true
                                sizeSnapRefHBounds = sizeSnap.matchedHeightBounds
                            }
                        }
                        if (sel is TextLayer) {
                            val ratio = (targetH / origLayerH.coerceAtLeast(1f)).coerceIn(0.15f, 12f)
                            val nextFont = (origFontSize * ratio).coerceIn(14f, 450f)
                            val probe = sel.copy(fontSize = nextFont)
                            val (nw, nh) = PixelLabRenderer.measureWrappedTextBounds(probe, origLayerW, context)
                            val (nx, ny) = originLocalShiftToCanvas(0f, (origLayerH - nh) / 2f)
                            onLayerTransform?.invoke(probe.copy(x = nx, y = ny, width = nw, height = nh))
                        } else {
                            val (nx, ny) = originLocalShiftToCanvas(0f, (origLayerH - targetH) / 2f)
                            onLayerTransform?.invoke(sel.copyBase(x = nx, y = ny, height = targetH))
                        }
                    }
                    DragMode.ROTATE -> {
                        activeSmartGuides = emptyList()
                        val curAngleDeg = (atan2(py - sel.y, px - sel.x) * 180.0 / PI).toFloat()
                        var deg = origRot + (curAngleDeg - origTouchAngleDeg)
                        while (deg > 180f) deg -= 360f
                        while (deg < -180f) deg += 360f
                        if (grid.snap) {
                            deg = snapAngle(deg)
                        }
                        onLayerTransform?.invoke(sel.copyBase(rotation = deg))
                    }
                    else -> Unit
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val tappedMultiId = pendingMultiTapSingleId
                pendingMultiTapSingleId = null
                cancelPendingContextMenu()
                if (dragMode == DragMode.MARQUEE) {
                    val finalRect = marqueeRect
                    marqueeRect = null
                    dragMode = DragMode.NONE
                    if (finalRect != null && event.actionMasked == MotionEvent.ACTION_UP) {
                        val gMap = project.groupMap()
                        val selectableLayers = project.layers.filter {
                            !project.isLayerEffectivelyHidden(it, gMap) && !project.isLayerEffectivelyLocked(it, gMap)
                        }
                        val hitIds = MultiSelectAndArtboardMath.selectIntersectingLayers(
                            selectableLayers, finalRect.left, finalRect.top, finalRect.right, finalRect.bottom
                        )
                        if (hitIds.size >= 2) {
                            selectedLayerIds = hitIds
                            onMultiLayerSelected?.invoke(hitIds)
                        } else if (hitIds.size == 1) {
                            selectedLayerIds = emptySet()
                            onLayerSelected?.invoke(hitIds.first())
                        } else {
                            selectedLayerIds = emptySet()
                            onLayerSelected?.invoke(null)
                        }
                    } else {
                        selectedLayerIds = emptySet()
                    }
                    invalidate()
                    return true
                }
                if (tappedMultiId != null && !dragSlopPassed && !dragSnapshotSent && !doubleTapConsumedGesture &&
                    event.actionMasked == MotionEvent.ACTION_UP &&
                    hypot(event.x - touchStartViewX, event.y - touchStartViewY) < moveTouchSlopPx()
                ) {
                    val (grpIds, singleId) = MultiSelectAndArtboardMath.resolveCanvasTapSelection(
                        project = project,
                        tappedLayerId = tappedMultiId,
                        activeEnteredGroupId = activeEnteredGroupId
                    )
                    if (grpIds.size >= 2) {
                        selectedLayerIds = grpIds
                        onMultiLayerSelected?.invoke(grpIds)
                    } else {
                        selectedLayerIds = emptySet()
                        onLayerSelected?.invoke(singleId ?: tappedMultiId)
                    }
                }
                activeSmartGuides = emptyList()
                onActiveSnapGuidesChanged?.invoke(null, null)
                sizeSnapMatchedW = false
                sizeSnapMatchedH = false
                sizeSnapRefWBounds = null
                sizeSnapRefHBounds = null
                if (emptyTapPending && event.actionMasked == MotionEvent.ACTION_UP) {
                    if (activeEnteredGroupId != null) {
                        activeEnteredGroupId = null
                        onEnteredGroupChanged?.invoke(null)
                    }
                    selectedLayerIds = emptySet()
                    onLayerSelected?.invoke(null)
                }
                emptyTapPending = false
                multiMoveOrigins = emptyMap()
                multiTransformOrigins = emptyList()
                multiGroupActiveW = 0f
                multiGroupActiveH = 0f
                multiGroupPreviewRot = 0f
                multiScaleEdgeMode = 0
                if (dragSnapshotSent) {
                    RenderCacheManager.setInteractiveDrag(false)
                    onTransformEnd?.invoke()
                }
                dragMode = DragMode.NONE
                activeSelectionHandle = LayerTransformMath.StageHandleHit.NONE
                dragSnapshotSent = false
                invalidate()
            }
        }
        return true
    }

    private fun handleShapeBuilderTouch(event: MotionEvent, px: Float, py: Float) {
        val sess = shapeBuilderSession ?: return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                sess.highlightedCellIds.clear()
                sess.dragTrailPoints.clear()
                sess.dragTrailPoints.add(px to py)
                sess.findCellAt(px, py)?.let { sess.highlightedCellIds.add(it.id) }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                sess.dragTrailPoints.add(px to py)
                sess.findCellAt(px, py)?.let { sess.highlightedCellIds.add(it.id) }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val changed = sess.commitGesture(sess.highlightedCellIds)
                sess.highlightedCellIds.clear()
                sess.dragTrailPoints.clear()
                if (changed) {
                    onShapeBuilderStateChanged?.invoke()
                }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                sess.highlightedCellIds.clear()
                sess.dragTrailPoints.clear()
                invalidate()
            }
        }
    }

    private fun handleSelectArtboardTouch(event: MotionEvent, px: Float, py: Float) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragSnapshotSent = false
                dragSlopPassed = false
                touchStartViewX = event.x
                touchStartViewY = event.y
                touchStartProjX = px
                touchStartProjY = py
                val activeAb = project.activeArtboard()
                if (!artboardTransformUnlocked) {
                    // Artboard transform is locked by default; only allow selecting/switching artboards
                    val hitAb = MultiSelectAndArtboardMath.findArtboardAt(project.effectiveArtboards(), px, py)
                    if (hitAb != null && hitAb.id != activeAb.id) {
                        suppressNextAutoFit = true
                        onArtboardSelected?.invoke(hitAb.id)
                    }
                    activeArtboardDragId = null
                    activeArtboardCorner = null
                    dragMode = DragMode.NONE
                    invalidate()
                    return
                }
                val invScale = (1f / baseScale).coerceAtLeast(0.01f)
                val cornerHitRadius = max(32f * invScale * uiDensityScale(), 18f * invScale)
                val corner = MultiSelectAndArtboardMath.hitTestArtboardCorner(activeAb, px, py, cornerHitRadius)
                if (corner != null) {
                    updateStageMetrics()
                    artboardDragStageLeft = stageLeft
                    artboardDragStageTop = stageTop
                    artboardDragBaseScale = baseScale
                    artboardDragFrozen = true
                    activeArtboardDragId = activeAb.id
                    activeArtboardCorner = corner
                    origArtboardX = activeAb.x
                    origArtboardY = activeAb.y
                    origArtboardW = activeAb.width
                    origArtboardH = activeAb.height
                    dragMode = DragMode.RESIZE_ARTBOARD
                    invalidate()
                    return
                }
                val hitAb = MultiSelectAndArtboardMath.findArtboardAt(project.effectiveArtboards(), px, py)
                if (hitAb != null) {
                    if (hitAb.id != activeAb.id) {
                        suppressNextAutoFit = true
                        onArtboardSelected?.invoke(hitAb.id)
                    }
                    updateStageMetrics()
                    artboardDragStageLeft = stageLeft
                    artboardDragStageTop = stageTop
                    artboardDragBaseScale = baseScale
                    artboardDragFrozen = true
                    activeArtboardDragId = hitAb.id
                    activeArtboardContainedIds = MultiSelectAndArtboardMath.findContainedLayerIds(hitAb, project.layers)
                    activeArtboardCorner = null
                    origArtboardX = hitAb.x
                    origArtboardY = hitAb.y
                    origArtboardW = hitAb.width
                    origArtboardH = hitAb.height
                    dragMode = DragMode.MOVE_ARTBOARD
                } else {
                    activeArtboardDragId = null
                    activeArtboardContainedIds = null
                    activeArtboardCorner = null
                    dragMode = DragMode.NONE
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!artboardTransformUnlocked) return
                val abId = activeArtboardDragId ?: return
                if (dragMode != DragMode.MOVE_ARTBOARD && dragMode != DragMode.RESIZE_ARTBOARD) return
                if (!dragSlopPassed) {
                    if (hypot(event.x - touchStartViewX, event.y - touchStartViewY) < dpPx(5f)) {
                        return
                    }
                    dragSlopPassed = true
                }
                if (!dragSnapshotSent) {
                    dragSnapshotSent = true
                    RenderCacheManager.setInteractiveDrag(true)
                    onBeforeTransform?.invoke()
                }
                val allAbs = project.effectiveArtboards()
                val thresholdW = (24f / baseScale.coerceAtLeast(0.25f)).coerceIn(8f, 96f)
                if (dragMode == DragMode.RESIZE_ARTBOARD) {
                    val corner = activeArtboardCorner ?: return
                    if (grid.artboardSnap && allAbs.size > 1) {
                        val snapRes = MultiSelectAndArtboardMath.computeArtboardResizeSnap(
                            resizedId = abId,
                            origX = origArtboardX,
                            origY = origArtboardY,
                            origW = origArtboardW,
                            origH = origArtboardH,
                            corner = corner,
                            worldX = px,
                            worldY = py,
                            allArtboards = allAbs,
                            thresholdWorld = thresholdW
                        )
                        val guides = ArrayList<LayerTransformMath.SmartGuideLine>(2)
                        snapRes.guideX?.let { gx ->
                            guides.add(
                                LayerTransformMath.SmartGuideLine(
                                    isHorizontal = false,
                                    coord = gx,
                                    startSpan = snapRes.y - 120f,
                                    endSpan = snapRes.y + snapRes.height + 120f,
                                    isCanvasOrCenter = snapRes.matchedWidth
                                )
                            )
                        }
                        snapRes.guideY?.let { gy ->
                            guides.add(
                                LayerTransformMath.SmartGuideLine(
                                    isHorizontal = true,
                                    coord = gy,
                                    startSpan = snapRes.x - 120f,
                                    endSpan = snapRes.x + snapRes.width + 120f,
                                    isCanvasOrCenter = snapRes.matchedHeight
                                )
                            )
                        }
                        activeSmartGuides = guides
                        onArtboardBoundsChanged?.invoke(abId, snapRes.x, snapRes.y, snapRes.width, snapRes.height)
                    } else {
                        activeSmartGuides = emptyList()
                        val nextBounds = MultiSelectAndArtboardMath.resizeArtboardBounds(
                            origX = origArtboardX,
                            origY = origArtboardY,
                            origW = origArtboardW,
                            origH = origArtboardH,
                            corner = corner,
                            worldX = px,
                            worldY = py
                        )
                        onArtboardBoundsChanged?.invoke(abId, nextBounds.x, nextBounds.y, nextBounds.width, nextBounds.height)
                    }
                } else {
                    val rawX = origArtboardX + (px - touchStartProjX)
                    val rawY = origArtboardY + (py - touchStartProjY)
                    if (grid.artboardSnap && allAbs.size > 1) {
                        val snap = MultiSelectAndArtboardMath.computeArtboardSnapDelta(
                            draggedId = abId,
                            rawX = rawX,
                            rawY = rawY,
                            draggedW = origArtboardW,
                            draggedH = origArtboardH,
                            allArtboards = allAbs,
                            thresholdWorld = thresholdW
                        )
                        val guides = ArrayList<LayerTransformMath.SmartGuideLine>(2)
                        snap.guideX?.let { gx ->
                            guides.add(
                                LayerTransformMath.SmartGuideLine(
                                    isHorizontal = false,
                                    coord = gx,
                                    startSpan = snap.snappedY - 120f,
                                    endSpan = snap.snappedY + origArtboardH + 120f,
                                    isCanvasOrCenter = true
                                )
                            )
                        }
                        snap.guideY?.let { gy ->
                            guides.add(
                                LayerTransformMath.SmartGuideLine(
                                    isHorizontal = true,
                                    coord = gy,
                                    startSpan = snap.snappedX - 120f,
                                    endSpan = snap.snappedX + origArtboardW + 120f,
                                    isCanvasOrCenter = true
                                )
                            )
                        }
                        activeSmartGuides = guides
                        onArtboardMoved?.invoke(abId, snap.snappedX, snap.snappedY, activeArtboardContainedIds)
                    } else {
                        activeSmartGuides = emptyList()
                        onArtboardMoved?.invoke(abId, rawX, rawY, activeArtboardContainedIds)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeSmartGuides = emptyList()
                reconcilePanAfterArtboardDrag()
                if (dragSnapshotSent) {
                    RenderCacheManager.setInteractiveDrag(false)
                    onTransformEnd?.invoke()
                }
                dragSnapshotSent = false
                dragSlopPassed = false
                dragMode = DragMode.NONE
                activeArtboardDragId = null
                activeArtboardContainedIds = null
                activeArtboardCorner = null
                notifyViewportOrGridChanged()
                invalidate()
            }
        }
    }

    private fun handleShadowOffsetTouch(event: MotionEvent, px: Float, py: Float) {
        val sel = project.layers.firstOrNull { it.id == selectedLayerId && !it.hidden && !it.locked } ?: return
        if (shadowDragTarget == ShadowDragTarget.NONE) return
        val curShadow = when (shadowDragTarget) {
            ShadowDragTarget.DROP_SHADOW -> when (sel) {
                is TextLayer -> sel.shadow
                is ShapeLayer -> sel.shadow
                is BezierLayer -> sel.shadow
                is ArrowLayer -> sel.shadow
                is ImageLayer -> sel.shadow
                else -> return
            }
            ShadowDragTarget.INNER_SHADOW -> when (sel) {
                is TextLayer -> sel.innerShadow
                is ShapeLayer -> sel.innerShadow
                is ImageLayer -> sel.innerShadow
                else -> return
            }
            ShadowDragTarget.NONE -> return
        }
        if (!curShadow.enabled) return

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchStartProjX = px
                touchStartProjY = py
                shadowOrigOffsetX = curShadow.offsetX
                shadowOrigOffsetY = curShadow.offsetY
                shadowDragging = true
                RenderCacheManager.setInteractiveDrag(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!shadowDragging) return
                val dx = px - touchStartProjX
                val dy = py - touchStartProjY
                val rad = -sel.rotation * PI / 180.0
                val localDx = (dx * cos(rad) - dy * sin(rad)).toFloat()
                val localDy = (dx * sin(rad) + dy * cos(rad)).toFloat()
                val nextOx = (shadowOrigOffsetX + localDx).coerceIn(-100f, 100f)
                val nextOy = (shadowOrigOffsetY + localDy).coerceIn(-100f, 100f)
                val nextShadow = curShadow.copy(enabled = true, offsetX = nextOx, offsetY = nextOy)
                val updated = when (shadowDragTarget) {
                    ShadowDragTarget.DROP_SHADOW -> when (sel) {
                        is TextLayer -> sel.copy(shadow = nextShadow)
                        is ShapeLayer -> sel.copy(shadow = nextShadow)
                        is BezierLayer -> sel.copy(shadow = nextShadow)
                        is ArrowLayer -> sel.copy(shadow = nextShadow)
                        is ImageLayer -> sel.copy(shadow = nextShadow)
                        else -> sel
                    }
                    ShadowDragTarget.INNER_SHADOW -> when (sel) {
                        is TextLayer -> sel.copy(innerShadow = nextShadow)
                        is ShapeLayer -> sel.copy(innerShadow = nextShadow)
                        is ImageLayer -> sel.copy(innerShadow = nextShadow)
                        else -> sel
                    }
                    ShadowDragTarget.NONE -> sel
                }
                onLayerTransform?.invoke(updated)
                onShadowOffsetChanged?.invoke(nextOx, nextOy)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                shadowDragging = false
                RenderCacheManager.setInteractiveDrag(false)
            }
        }
    }

    private fun handleCropTouch(event: MotionEvent, px: Float, py: Float) {
        val (cx, cy) = if (cropTarget == CropTarget.IMAGE_LAYER) {
            val sel = project.layers.firstOrNull {
                it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(it.hidden, it.locked)
            } as? ImageLayer ?: return
            val (lx, ly) = projectToLayerLocal(sel, px, py)
            (lx + sel.width * 0.5f) to (ly + sel.height * 0.5f)
        } else {
            val ab = project.activeArtboard()
            (px - ab.x) to (py - ab.y)
        }
        val (imgW, imgH) = getCropImageDimensions()
        val invScale = (1f / baseScale).coerceAtLeast(0.01f)
        val hitRadius = max(34f * invScale * uiDensityScale(), 12f * invScale)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val bounds = CropBounds(cropRect.left, cropRect.top, cropRect.right, cropRect.bottom)
                val hit = if (!cropManualMode || hasManualCropSelection) {
                    CropZoomMath.hitCropHandle(bounds, cx, cy, hitRadius)
                } else {
                    CropHandle.NONE
                }
                if (hit != CropHandle.NONE) {
                    activeCropHandle = hit
                    cropDraggingNewRect = false
                    cropDragStartX = cx
                    cropDragStartY = cy
                    cropRectStart = bounds
                } else if (cropManualMode) {
                    activeCropHandle = CropHandle.NONE
                    cropDraggingNewRect = true
                    cropDragStartX = cx.coerceIn(0f, imgW)
                    cropDragStartY = cy.coerceIn(0f, imgH)
                } else {
                    activeCropHandle = CropHandle.NONE
                    cropDraggingNewRect = false
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (cropDraggingNewRect) {
                    val next = CropZoomMath.marqueeSelectionRect(
                        startX = cropDragStartX,
                        startY = cropDragStartY,
                        curX = cx,
                        curY = cy,
                        imageW = imgW,
                        imageH = imgH,
                        minSize = 2f
                    )
                    cropRect.set(next.left, next.top, next.right, next.bottom)
                    hasManualCropSelection = true
                    invalidate()
                } else if (activeCropHandle != CropHandle.NONE) {
                    val next = CropZoomMath.resizeCrop(
                        handle = activeCropHandle,
                        dx = cx - cropDragStartX,
                        dy = cy - cropDragStartY,
                        start = cropRectStart,
                        imageW = imgW,
                        imageH = imgH,
                        aspectRatio = cropAspectRatio
                    )
                    cropRect.set(next.left, next.top, next.right, next.bottom)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (cropDraggingNewRect) {
                    if (abs(cx - cropDragStartX) < 6f && abs(cy - cropDragStartY) < 6f) {
                        cropRect.set(0f, 0f, imgW, imgH)
                        hasManualCropSelection = false
                    } else {
                        val finalized = CropZoomMath.marqueeSelectionRect(
                            startX = cropDragStartX,
                            startY = cropDragStartY,
                            curX = cx,
                            curY = cy,
                            imageW = imgW,
                            imageH = imgH,
                            minSize = CropZoomMath.MIN_CROP_SIZE
                        )
                        cropRect.set(finalized.left, finalized.top, finalized.right, finalized.bottom)
                        hasManualCropSelection = true
                    }
                    cropDraggingNewRect = false
                    invalidate()
                }
                activeCropHandle = CropHandle.NONE
            }
        }
    }

    private fun handleFreehandDraw(event: MotionEvent, px: Float, py: Float) {
        val preset = BrushEngine.presetOf(brushConfig.presetId)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onDrawingActiveChanged?.invoke(true)
                activeDrawPoints.clear()
                activeDrawPoints.add(DrawPoint(px, py))
                drawLastPt = DrawPoint(px, py)
                brushIndicatorPt = DrawPoint(px, py)
                currentStrokeSeed = liveDrawStampCounter
                val bmp = ensureLiveDrawBitmap()
                if (bmp != null && !bmp.isRecycled) {
                    val c = Canvas(bmp)
                    c.save()
                    c.scale(liveDrawScale, liveDrawScale)
                    c.translate(-liveDrawOriginX, -liveDrawOriginY)
                    liveDrawStampCounter = BrushEngine.stampSegment(
                        canvas = c,
                        preset = preset,
                        diameter = brushConfig.width,
                        hardness = brushConfig.hardness,
                        color = brushConfig.color,
                        opacityPct = brushConfig.opacity,
                        flowPct = brushConfig.flow,
                        eraser = brushConfig.eraser,
                        x0 = px,
                        y0 = py,
                        x1 = px,
                        y1 = py,
                        stampCounterStart = liveDrawStampCounter
                    )
                    c.restore()
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val prev = drawLastPt ?: DrawPoint(px, py)
                activeDrawPoints.add(DrawPoint(px, py))
                drawLastPt = DrawPoint(px, py)
                brushIndicatorPt = DrawPoint(px, py)
                val bmp = ensureLiveDrawBitmap()
                if (bmp != null && !bmp.isRecycled) {
                    val c = Canvas(bmp)
                    c.save()
                    c.scale(liveDrawScale, liveDrawScale)
                    c.translate(-liveDrawOriginX, -liveDrawOriginY)
                    liveDrawStampCounter = BrushEngine.stampSegment(
                        canvas = c,
                        preset = preset,
                        diameter = brushConfig.width,
                        hardness = brushConfig.hardness,
                        color = brushConfig.color,
                        opacityPct = brushConfig.opacity,
                        flowPct = brushConfig.flow,
                        eraser = brushConfig.eraser,
                        x0 = prev.x,
                        y0 = prev.y,
                        x1 = px,
                        y1 = py,
                        stampCounterStart = liveDrawStampCounter
                    )
                    c.restore()
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                onDrawingActiveChanged?.invoke(false)
                if (activeDrawPoints.isNotEmpty()) {
                    pendingStrokes.add(
                        DrawingStroke(
                            points = activeDrawPoints.toList(),
                            color = brushConfig.color,
                            width = brushConfig.width,
                            blur = brushConfig.blur,
                            dashed = brushConfig.dashed,
                            neon = brushConfig.neon,
                            fill = brushConfig.fill,
                            eraser = brushConfig.eraser,
                            presetId = brushConfig.presetId,
                            hardness = brushConfig.hardness,
                            opacity = brushConfig.opacity,
                            flow = brushConfig.flow,
                            seed = currentStrokeSeed
                        )
                    )
                    activeDrawPoints.clear()
                    onDrawStrokeCountChanged?.invoke(pendingStrokes.size)
                }
                drawLastPt = null
                brushIndicatorPt = null
                invalidate()
            }
        }
    }

    private fun handleWarpTouch(event: MotionEvent, px: Float, py: Float) {
        val sel = project.layers.firstOrNull { it.id == warpTargetLayerId } as? ImageLayer ?: return
        val sess = warpSession ?: return
        val work = sess.workBmp
        val bw = work.width.coerceAtLeast(1).toFloat()
        val bh = work.height.coerceAtLeast(1).toFloat()

        // Map canvas (px, py) into expanded padded bitmap coordinates
        val dx = px - sel.x
        val dy = py - sel.y
        val rad = -sel.rotation * PI / 180.0
        val lx = (dx * cos(rad) - dy * sin(rad)).toFloat()
        val ly = (dx * sin(rad) + dy * cos(rad)).toFloat()
        val nx = (lx / sess.paddedCanvasW.coerceAtLeast(1f)) + 0.5f
        val ny = (ly / sess.paddedCanvasH.coerceAtLeast(1f)) + 0.5f
        val u = if (sel.flipH) 1f - nx else nx
        val v = if (sel.flipV) 1f - ny else ny
        val bx = u * bw
        val by = v * bh

        if (warpMode == WarpEngine.WarpMode.BRUSH) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    RenderCacheManager.setInteractiveDrag(true)
                    warpLastBmpPt = PointF(bx, by)
                    brushPinLabel = null
                    brushIndicatorPt = DrawPoint(px, py)
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    val last = warpLastBmpPt ?: PointF(bx, by)
                    val bmpRadius = max(4f, (warpSize * 0.5f) * (bw / sess.paddedCanvasW.coerceAtLeast(1f)))
                    WarpEngine.warpBrushSegment(work, last.x, last.y, bx, by, bmpRadius, warpStrength)
                    warpLastBmpPt = PointF(bx, by)
                    brushPinLabel = null
                    brushIndicatorPt = DrawPoint(px, py)
                    warpHasChanges = true
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    RenderCacheManager.setInteractiveDrag(false)
                    warpLastBmpPt = null
                    brushIndicatorPt = null
                    invalidate()
                }
            }
        } else {
            val pts = sess.gridPts
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val hitThresh = max(42f / baseScale, 32f) * (bw / sess.paddedCanvasW.coerceAtLeast(1f))
                    var bestIdx = -1
                    var bestDist = hitThresh
                    for (i in pts.indices) {
                        val d = hypot(pts[i].x - bx, pts[i].y - by)
                        if (d < bestDist) {
                            bestDist = d
                            bestIdx = i
                        }
                    }
                    warpActiveVertex = bestIdx
                    if (bestIdx >= 0) {
                        RenderCacheManager.setInteractiveDrag(true)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (warpActiveVertex in pts.indices) {
                        pts[warpActiveVertex].set(bx.coerceIn(0f, bw), by.coerceIn(0f, bh))
                        WarpEngine.renderPaperMesh(sess.paperSrcBmp, work, pts)
                        warpHasChanges = true
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    RenderCacheManager.setInteractiveDrag(false)
                    warpActiveVertex = -1
                }
            }
        }
    }

    private fun canvasToCutoutBmp(layer: ImageLayer, sess: CutoutEngine.CutoutSession, px: Float, py: Float): PointF {
        val np = projectToLayerNormalized(layer, px, py)
        val u = if (layer.flipH) 1f - np.x else np.x
        val v = if (layer.flipV) 1f - np.y else np.y
        return PointF(u * sess.w.toFloat(), v * sess.h.toFloat())
    }

    private fun maybeSnapProjectPoint(px: Float, py: Float): Pair<Float, Float> {
        if (!advancedGridTool || !grid.snap) {
            onActiveSnapGuidesChanged?.invoke(null, null)
            return px to py
        }
        val ab = project.activeArtboard()
        val sd = SnapEngine.snapPoint(
            x = px - ab.x,
            y = py - ab.y,
            canvasWidth = ab.width.toFloat(),
            canvasHeight = ab.height.toFloat(),
            gridEnabled = grid.enabled,
            gridSize = grid.size,
            zoom = baseScale,
            magneticFieldPx = grid.magneticField,
            snapStrengthPct = grid.snapStrength,
            showGuides = grid.showGuides,
            vGuidesNorm = grid.vGuides,
            hGuidesNorm = grid.hGuides
        )
        onActiveSnapGuidesChanged?.invoke(sd.guideX, sd.guideY)
        return (px + sd.dx) to (py + sd.dy)
    }

    private fun handleCutoutTouch(event: MotionEvent, px: Float, py: Float) {
        val sel = project.layers.firstOrNull { it.id == cutoutTargetLayerId } as? ImageLayer ?: return
        val sess = cutoutSession ?: return
        val shouldSnapCutout = advancedGridTool && grid.snap && (
            cutoutMode == CutoutEngine.CutoutMode.RECT ||
                cutoutMode == CutoutEngine.CutoutMode.ELLIPSE ||
                cutoutMode == CutoutEngine.CutoutMode.POLYGON
            )
        val (spx, spy) = if (shouldSnapCutout) maybeSnapProjectPoint(px, py) else (px to py)
        val bp = canvasToCutoutBmp(sel, sess, spx, spy)

        when (cutoutMode) {
            CutoutEngine.CutoutMode.LASSO -> {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        cutoutPolyPts.clear()
                        cutoutPolyPts.add(bp)
                        onPolygonPointsChanged?.invoke(1)
                        syncCutoutAntsLoop()
                        invalidate()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val last = cutoutPolyPts.lastOrNull()
                        if (last == null || hypot(bp.x - last.x, bp.y - last.y) >= 0.5f) {
                            cutoutPolyPts.add(bp)
                            invalidate()
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        val last = cutoutPolyPts.lastOrNull()
                        if (last == null || hypot(bp.x - last.x, bp.y - last.y) >= 0.25f) {
                            cutoutPolyPts.add(bp)
                        }
                        if (cutoutPolyPts.size >= 3) {
                            pushCutoutUndoSnapshot()
                            val pts = cutoutPolyPts.toList()
                            CutoutEngine.applyPathSelection(sess, cutoutOp) { c, p ->
                                val path = Path().apply { fillType = Path.FillType.WINDING }
                                path.moveTo(pts[0].x, pts[0].y)
                                for (i in 1 until pts.size) path.lineTo(pts[i].x, pts[i].y)
                                path.close()
                                c.drawPath(path, p)
                            }
                            applyPendingCutoutModifiers(sess)
                            onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                        }
                        cutoutPolyPts.clear()
                        onPolygonPointsChanged?.invoke(0)
                        syncCutoutAntsLoop()
                        invalidate()
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        cutoutPolyPts.clear()
                        onPolygonPointsChanged?.invoke(0)
                        syncCutoutAntsLoop()
                        invalidate()
                    }
                }
            }
            CutoutEngine.CutoutMode.POLYGON -> {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        cutoutPendingTap = true
                        cutoutTapStartViewX = event.x
                        cutoutTapStartViewY = event.y
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (cutoutPendingTap && hypot(event.x - cutoutTapStartViewX, event.y - cutoutTapStartViewY) > dpPx(12f)) {
                            cutoutPendingTap = false
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        onActiveSnapGuidesChanged?.invoke(null, null)
                        if (cutoutPendingTap) {
                            cutoutPendingTap = false
                            if (cutoutPolyPts.size >= 3) {
                                val first = cutoutPolyPts[0]
                                val hitPx = hypot(bp.x - first.x, bp.y - first.y) * (sel.width / sess.w.coerceAtLeast(1))
                                if (hitPx < max(28f / baseScale, 18f)) {
                                    closePolygonCutoutSelection()
                                    return
                                }
                            }
                            cutoutPolyPts.add(bp)
                            onPolygonPointsChanged?.invoke(cutoutPolyPts.size)
                            syncCutoutAntsLoop()
                            invalidate()
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        cutoutPendingTap = false
                        onActiveSnapGuidesChanged?.invoke(null, null)
                    }
                }
            }
            CutoutEngine.CutoutMode.RECT, CutoutEngine.CutoutMode.ELLIPSE -> {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        cutoutDragStartBmp = bp
                        cutoutDragCurBmp = bp
                        syncCutoutAntsLoop()
                        invalidate()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        cutoutDragCurBmp = bp
                        invalidate()
                    }
                    MotionEvent.ACTION_UP -> {
                        onActiveSnapGuidesChanged?.invoke(null, null)
                        val d0 = cutoutDragStartBmp
                        val d1 = bp
                        cutoutDragStartBmp = null
                        cutoutDragCurBmp = null
                        if (d0 != null && abs(d1.x - d0.x) >= 3f && abs(d1.y - d0.y) >= 3f) {
                            pushCutoutUndoSnapshot()
                            val rect = RectF(min(d0.x, d1.x), min(d0.y, d1.y), max(d0.x, d1.x), max(d0.y, d1.y))
                            CutoutEngine.applyPathSelection(sess, cutoutOp) { c, p ->
                                if (cutoutMode == CutoutEngine.CutoutMode.RECT) c.drawRect(rect, p)
                                else c.drawOval(rect, p)
                            }
                            applyPendingCutoutModifiers(sess)
                            onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                        }
                        syncCutoutAntsLoop()
                        invalidate()
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        onActiveSnapGuidesChanged?.invoke(null, null)
                        cutoutDragStartBmp = null
                        cutoutDragCurBmp = null
                        syncCutoutAntsLoop()
                        invalidate()
                    }
                }
            }
            CutoutEngine.CutoutMode.COLOR_RANGE -> {
                fun updateColorRangePreview() {
                    val bx = bp.x.roundToInt().coerceIn(0, sess.w - 1)
                    val by = bp.y.roundToInt().coerceIn(0, sess.h - 1)
                    colorRangeSampleBmpX = bx
                    colorRangeSampleBmpY = by
                    colorRangeTouchViewX = event.x
                    colorRangeTouchViewY = event.y
                    colorRangeSampledColor = sess.pixels[by * sess.w + bx]
                    colorRangeLoupeActive = true
                }
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        cutoutPendingTap = true
                        updateColorRangePreview()
                        invalidate()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (cutoutPendingTap) {
                            updateColorRangePreview()
                            invalidate()
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        val wasLoupeActive = colorRangeLoupeActive
                        val shouldSample = cutoutPendingTap || colorRangeLoupeActive
                        cutoutPendingTap = false
                        colorRangeLoupeActive = false
                        invalidate()
                        if (shouldSample) {
                            val gen = cutoutJobGen.incrementAndGet()
                            val opSnap = cutoutOp
                            val tolSnap = cutoutTolerance
                            val tx = (if (wasLoupeActive) colorRangeSampleBmpX else bp.x.roundToInt()).coerceIn(0, sess.w - 1)
                            val ty = (if (wasLoupeActive) colorRangeSampleBmpY else bp.y.roundToInt()).coerceIn(0, sess.h - 1)
                            val targetLayerId = cutoutTargetLayerId
                            val pxCopy: IntArray
                            val maskCopy: ByteArray
                            try {
                                pxCopy = sess.pixels.copyOf()
                                maskCopy = sess.mask.copyOf()
                            } catch (_: OutOfMemoryError) {
                                RenderCacheManager.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                                return
                            }
                            val allowed = sess.canvasAllowedMask
                            val sw = sess.w
                            val sh = sess.h
                            RenderCacheManager.ioExecutor.execute {
                                val cancelCheck = { cutoutJobGen.get() != gen }
                                val resultMask = CutoutEngine.computeColorRangeMask(
                                    pxCopy, maskCopy, sw, sh, tx, ty, tolSnap, opSnap, allowed, cancelCheck
                                ) ?: return@execute
                                if (cancelCheck()) return@execute
                                post {
                                    if (cutoutJobGen.get() != gen || cutoutSession !== sess || cutoutTargetLayerId != targetLayerId) {
                                        return@post
                                    }
                                    pushCutoutUndoSnapshot()
                                    CutoutEngine.applyComputedMask(sess, resultMask)
                                    applyPendingCutoutModifiers(sess)
                                    onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                                    syncCutoutAntsLoop()
                                    invalidate()
                                }
                            }
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        cutoutPendingTap = false
                        colorRangeLoupeActive = false
                        invalidate()
                    }
                }
            }
            CutoutEngine.CutoutMode.MAGIC_WAND,
            CutoutEngine.CutoutMode.AUTO_SELECT -> {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        cutoutPendingTap = true
                        cutoutTapStartViewX = event.x
                        cutoutTapStartViewY = event.y
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (cutoutPendingTap && hypot(event.x - cutoutTapStartViewX, event.y - cutoutTapStartViewY) > dpPx(12f)) {
                            cutoutPendingTap = false
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (cutoutPendingTap) {
                            cutoutPendingTap = false
                            val gen = cutoutJobGen.incrementAndGet()
                            val modeSnap = cutoutMode
                            val opSnap = cutoutOp
                            val tolSnap = cutoutTolerance
                            val tx = bp.x.roundToInt()
                            val ty = bp.y.roundToInt()
                            val targetLayerId = cutoutTargetLayerId
                            val pxCopy: IntArray
                            val maskCopy: ByteArray
                            try {
                                pxCopy = sess.pixels.copyOf()
                                maskCopy = sess.mask.copyOf()
                            } catch (_: OutOfMemoryError) {
                                RenderCacheManager.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                                return
                            }
                            val allowed = sess.canvasAllowedMask
                            val sw = sess.w
                            val sh = sess.h
                            RenderCacheManager.ioExecutor.execute {
                                val cancelCheck = { cutoutJobGen.get() != gen }
                                val resultMask = when (modeSnap) {
                                    CutoutEngine.CutoutMode.MAGIC_WAND ->
                                        CutoutEngine.computeMagicWandMask(pxCopy, maskCopy, sw, sh, tx, ty, tolSnap, opSnap, allowed, cancelCheck)
                                    else ->
                                        CutoutEngine.computeAutoSubjectMask(pxCopy, maskCopy, sw, sh, tx, ty, tolSnap, opSnap, allowed, cancelCheck)
                                } ?: return@execute
                                if (cancelCheck()) return@execute
                                post {
                                    if (cutoutJobGen.get() != gen || cutoutSession !== sess || cutoutTargetLayerId != targetLayerId) {
                                        return@post
                                    }
                                    pushCutoutUndoSnapshot()
                                    CutoutEngine.applyComputedMask(sess, resultMask)
                                    applyPendingCutoutModifiers(sess)
                                    onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                                    syncCutoutAntsLoop()
                                    invalidate()
                                }
                            }
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        cutoutPendingTap = false
                    }
                }
            }
            CutoutEngine.CutoutMode.QUICK_SELECT -> {
                val bmpRad = max(3f, cutoutBrushRadius * (sess.w.toFloat() / sel.width.coerceAtLeast(1f)))
                val isSub = cutoutOp == CutoutEngine.SelectionOp.SUB
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        onDrawingActiveChanged?.invoke(true)
                        pushCutoutUndoSnapshot()
                        cutoutLastBrushBmp = bp
                        cutoutTapStartViewX = event.x
                        cutoutTapStartViewY = event.y
                        cutoutBrushMoved = false
                        brushPinLabel = null
                        brushIndicatorPt = DrawPoint(px, py)
                        invalidate()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!cutoutBrushMoved && hypot(event.x - cutoutTapStartViewX, event.y - cutoutTapStartViewY) < dpPx(4f)) {
                            brushIndicatorPt = DrawPoint(px, py)
                            invalidate()
                            return
                        }
                        cutoutBrushMoved = true
                        val last = cutoutLastBrushBmp ?: bp
                        CutoutEngine.paintQuickSelection(sess, last.x, last.y, bp.x, bp.y, bmpRad, isSub)
                        cutoutLastBrushBmp = bp
                        brushIndicatorPt = DrawPoint(px, py)
                        onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                        syncCutoutAntsLoop()
                        invalidate()
                    }
                    MotionEvent.ACTION_UP -> {
                        onDrawingActiveChanged?.invoke(false)
                        if (!cutoutBrushMoved && cutoutLastBrushBmp != null) {
                            CutoutEngine.paintQuickSelection(sess, bp.x, bp.y, bp.x, bp.y, bmpRad, isSub)
                            onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                        }
                        cutoutLastBrushBmp = null
                        cutoutBrushMoved = false
                        brushIndicatorPt = null
                        syncCutoutAntsLoop()
                        invalidate()
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        onDrawingActiveChanged?.invoke(false)
                        cutoutLastBrushBmp = null
                        cutoutBrushMoved = false
                        brushIndicatorPt = null
                        syncCutoutAntsLoop()
                        invalidate()
                    }
                }
            }
        }
    }

    private fun handleRetouchTouch(event: MotionEvent, px: Float, py: Float) {
        val sel = project.layers.firstOrNull { it.id == retouchTargetLayerId } as? ImageLayer ?: return
        val sess = retouchSession ?: return
        val np = projectToLayerNormalized(sel, px, py)
        val u = if (sel.flipH) 1f - np.x else np.x
        val v = if (sel.flipV) 1f - np.y else np.y
        val bx = u * sess.w.toFloat()
        val by = v * sess.h.toFloat()
        val bmpRad = max(3f, (retouchSize * 0.5f) * (sess.w.toFloat() / sel.width.coerceAtLeast(1f)))

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                RenderCacheManager.setInteractiveDrag(true)
                onDrawingActiveChanged?.invoke(true)
                retouchLastBmpPt = PointF(bx, by)
                retouchStartViewX = event.x
                retouchStartViewY = event.y
                retouchMoved = false
                brushPinLabel = null
                brushIndicatorPt = DrawPoint(px, py)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!retouchMoved && hypot(event.x - retouchStartViewX, event.y - retouchStartViewY) < dpPx(4f)) {
                    brushIndicatorPt = DrawPoint(px, py)
                    invalidate()
                    return
                }
                retouchMoved = true
                val last = retouchLastBmpPt ?: PointF(bx, by)
                RetouchEngine.retouchSegment(sess.workBmp, retouchMode, last.x, last.y, bx, by, bmpRad, retouchStrength, retouchOpacity)
                expandRetouchDirtyBounds(last.x, last.y, bx, by, bmpRad, sess.w.toFloat(), sess.h.toFloat())
                retouchLastBmpPt = PointF(bx, by)
                brushIndicatorPt = DrawPoint(px, py)
                sess.hasChanges = true
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                RenderCacheManager.setInteractiveDrag(false)
                onDrawingActiveChanged?.invoke(false)
                if (!retouchMoved && retouchLastBmpPt != null) {
                    RetouchEngine.retouchSegment(sess.workBmp, retouchMode, bx, by, bx, by, bmpRad, retouchStrength, retouchOpacity)
                    expandRetouchDirtyBounds(bx, by, bx, by, bmpRad, sess.w.toFloat(), sess.h.toFloat())
                    sess.hasChanges = true
                }
                retouchLastBmpPt = null
                retouchMoved = false
                brushIndicatorPt = null
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                RenderCacheManager.setInteractiveDrag(false)
                onDrawingActiveChanged?.invoke(false)
                retouchLastBmpPt = null
                retouchMoved = false
                brushIndicatorPt = null
                invalidate()
            }
        }
    }

    private fun handlePerspectiveTouch(event: MotionEvent, px: Float, py: Float) {
        val sel = project.layers.firstOrNull {
            it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(it.hidden, it.locked)
        } ?: return
        val pts = when (sel) {
            is TextLayer -> sel.perspectivePoints
            is ShapeLayer -> sel.perspectivePoints
            is ImageLayer -> sel.perspectivePoints
            else -> return
        }
        if (pts.size != 4) return
        val np = projectToLayerNormalized(sel, px, py)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePerspectiveIndex = pts.indices.minByOrNull { idx ->
                    hypot(pts[idx].x - np.x, pts[idx].y - np.y)
                } ?: -1
                if (activePerspectiveIndex >= 0) {
                    val dist = hypot((pts[activePerspectiveIndex].x - np.x) * sel.width, (pts[activePerspectiveIndex].y - np.y) * sel.height)
                    if (dist > max(64f / baseScale, 48f)) activePerspectiveIndex = -1
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (activePerspectiveIndex in 0..3) {
                    val updatedPts = pts.toMutableList()
                    // Unlimited perspective freedom: allow dragging corners freely across and beyond artboard boundaries
                    updatedPts[activePerspectiveIndex] = DrawPoint(np.x, np.y)
                    val updated = when (sel) {
                        is TextLayer -> sel.copy(perspectiveEnabled = true, perspectivePoints = updatedPts)
                        is ShapeLayer -> sel.copy(perspectiveEnabled = true, perspectivePoints = updatedPts)
                        is ImageLayer -> sel.copy(perspectiveEnabled = true, perspectivePoints = updatedPts)
                        else -> sel
                    }
                    onLayerTransform?.invoke(updated)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> activePerspectiveIndex = -1
        }
    }

    private fun handleMaskTouch(event: MotionEvent, px: Float, py: Float) {
        val sel = project.layers.firstOrNull {
            it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(it.hidden, it.locked)
        } ?: return
        val pts = when (sel) {
            is TextLayer -> sel.maskPoints
            is ShapeLayer -> sel.maskPoints
            is ImageLayer -> sel.maskPoints
            else -> return
        }
        val (spx, spy) = maybeSnapProjectPoint(px, py)
        val np = projectToLayerNormalized(sel, spx, spy)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hitIdx = pts.indexOfFirst {
                    hypot((it.x - np.x) * sel.width, (it.y - np.y) * sel.height) < max(42f / baseScale, 32f)
                }
                if (hitIdx >= 0) {
                    activeVertexIndex = hitIdx
                } else {
                    val nextPts = pts + np
                    val updated = when (sel) {
                        is TextLayer -> sel.copy(maskEnabled = nextPts.size >= 3, maskPoints = nextPts)
                        is ShapeLayer -> sel.copy(maskEnabled = nextPts.size >= 3, maskPoints = nextPts)
                        is ImageLayer -> sel.copy(maskEnabled = nextPts.size >= 3, maskPoints = nextPts)
                        else -> sel
                    }
                    onLayerTransform?.invoke(updated)
                    activeVertexIndex = nextPts.lastIndex
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (activeVertexIndex in pts.indices) {
                    val nextPts = pts.toMutableList()
                    nextPts[activeVertexIndex] = np
                    val updated = when (sel) {
                        is TextLayer -> sel.copy(maskPoints = nextPts)
                        is ShapeLayer -> sel.copy(maskPoints = nextPts)
                        is ImageLayer -> sel.copy(maskPoints = nextPts)
                        else -> sel
                    }
                    onLayerTransform?.invoke(updated)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeVertexIndex = -1
                onActiveSnapGuidesChanged?.invoke(null, null)
            }
        }
    }

    private fun handleBezierTouch(event: MotionEvent, px: Float, py: Float) {
        val sel = project.layers.firstOrNull {
            it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(it.hidden, it.locked)
        } as? BezierLayer ?: return
        val (spx, spy) = if (event.actionMasked == MotionEvent.ACTION_MOVE) maybeSnapProjectPoint(px, py) else (px to py)
        val np = projectToLayerNormalized(sel, spx, spy)
        val hitThresh = max(44f / baseScale, 32f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                bezierSnapshotSent = false
                bezierClosingCandidate = false
                bezierTouchDownViewX = event.x
                bezierTouchDownViewY = event.y
                if (bezierActionMode == 2) {
                    activeVertexIndex = 0
                    activeBezierPart = 3
                    bezierMoveStartProjX = spx
                    bezierMoveStartProjY = spy
                    bezierMoveOrigX = sel.x
                    bezierMoveOrigY = sel.y
                    return
                }
                // 1) Hit-test anchor points first
                var bestIdx = -1
                var bestPart = 0
                var bestDist = hitThresh
                for (i in sel.anchors.indices) {
                    val anc = sel.anchors[i]
                    val dAnchor = hypot((anc.x - np.x) * sel.width, (anc.y - np.y) * sel.height)
                    if (dAnchor < bestDist) {
                        bestDist = dAnchor
                        bestIdx = i
                        bestPart = 0
                    }
                }
                // 2) Hit-test control handles (ctrlIn / ctrlOut)
                if (bestIdx < 0) {
                    for (i in sel.anchors.indices) {
                        val anc = sel.anchors[i]
                        val dIn = hypot((anc.ctrlInX - np.x) * sel.width, (anc.ctrlInY - np.y) * sel.height)
                        if (dIn < bestDist) {
                            bestDist = dIn
                            bestIdx = i
                            bestPart = 1
                        }
                        val dOut = hypot((anc.ctrlOutX - np.x) * sel.width, (anc.ctrlOutY - np.y) * sel.height)
                        if (dOut < bestDist) {
                            bestDist = dOut
                            bestIdx = i
                            bestPart = 2
                        }
                    }
                }

                if (bestIdx >= 0) {
                    activeVertexIndex = bestIdx
                    activeBezierPart = bestPart
                    bezierClosingCandidate = (
                        bestIdx == 0 &&
                        bestPart == 0 &&
                        bezierActionMode == 0 &&
                        !sel.closed &&
                        sel.anchors.size >= 3
                    )
                    invalidate()
                } else if (bezierActionMode == 0) {
                    onBeforeTransform?.invoke()
                    bezierSnapshotSent = true
                    val prev = sel.anchors.lastOrNull()
                    val minHandle = 0.06f
                    val newAnchor = if (prev != null) {
                        val rawDx = (np.x - prev.x) * 0.25f
                        val rawDy = (np.y - prev.y) * 0.25f
                        val mag = hypot(rawDx, rawDy)
                        val dx = if (mag < 0.015f) minHandle else rawDx
                        val dy = if (mag < 0.015f) 0f else rawDy
                        BezierAnchor(np.x, np.y, np.x - dx, np.y - dy, np.x + dx, np.y + dy)
                    } else {
                        BezierAnchor(np.x, np.y, np.x - 0.08f, np.y, np.x + 0.08f, np.y)
                    }
                    onLayerTransform?.invoke(sel.copy(anchors = sel.anchors + newAnchor))
                    activeVertexIndex = sel.anchors.size
                    activeBezierPart = 0
                } else {
                    activeVertexIndex = -1
                    activeBezierPart = 0
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (bezierClosingCandidate && hypot(event.x - bezierTouchDownViewX, event.y - bezierTouchDownViewY) >= dpPx(4f)) {
                    bezierClosingCandidate = false
                }
                if (activeBezierPart == 3 && bezierActionMode == 2) {
                    if (!bezierSnapshotSent) {
                        onBeforeTransform?.invoke()
                        bezierSnapshotSent = true
                    }
                    val nx = bezierMoveOrigX + (spx - bezierMoveStartProjX)
                    val ny = bezierMoveOrigY + (spy - bezierMoveStartProjY)
                    onLayerTransform?.invoke(sel.copy(x = nx, y = ny))
                    return
                }
                if (activeVertexIndex in sel.anchors.indices) {
                    if (!bezierSnapshotSent) {
                        onBeforeTransform?.invoke()
                        bezierSnapshotSent = true
                    }
                    val list = sel.anchors.toMutableList()
                    val old = list[activeVertexIndex]
                    list[activeVertexIndex] = when (activeBezierPart) {
                        1 -> old.copy(ctrlInX = np.x, ctrlInY = np.y)
                        2 -> old.copy(ctrlOutX = np.x, ctrlOutY = np.y)
                        else -> {
                            val dx = np.x - old.x
                            val dy = np.y - old.y
                            old.copy(
                                x = np.x,
                                y = np.y,
                                ctrlInX = old.ctrlInX + dx,
                                ctrlInY = old.ctrlInY + dy,
                                ctrlOutX = old.ctrlOutX + dx,
                                ctrlOutY = old.ctrlOutY + dy
                            )
                        }
                    }
                    onLayerTransform?.invoke(sel.copy(anchors = list))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                onActiveSnapGuidesChanged?.invoke(null, null)
                if (bezierClosingCandidate && event.actionMasked == MotionEvent.ACTION_UP) {
                    onBeforeTransform?.invoke()
                    val closedLayer = sel.copy(closed = true)
                    val bounded = if (closedLayer.anchors.size >= 2) recomputeBezierBounds(closedLayer) else closedLayer
                    onLayerTransform?.invoke(bounded)
                    onTransformEnd?.invoke()
                } else if (bezierSnapshotSent) {
                    if (activeBezierPart != 3 && sel.anchors.size >= 2) {
                        onLayerTransform?.invoke(recomputeBezierBounds(sel))
                    }
                    onTransformEnd?.invoke()
                }
                bezierClosingCandidate = false
                activeVertexIndex = -1
                activeBezierPart = 0
                bezierSnapshotSent = false
                invalidate()
            }
        }
    }

    private fun handleBitmapEraserTouch(event: MotionEvent, px: Float, py: Float) {
        val sel = project.layers.firstOrNull {
            it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(it.hidden, it.locked)
        } as? ImageLayer ?: return
        val np = projectToLayerNormalized(sel, px, py)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                RenderCacheManager.setInteractiveDrag(true)
                onDrawingActiveChanged?.invoke(true)
                currentEraserSeed = (currentEraserSeed + 1).coerceAtLeast(1)
                activeEraserPoints.clear()
                activeEraserPoints.add(np)
                eraserLastLayerPt = np
                lastEraserUpdateMs = android.os.SystemClock.uptimeMillis()
                brushPinLabel = null
                brushIndicatorPt = DrawPoint(px, py)
                val previewStroke = DrawingStroke(
                    points = activeEraserPoints.toList(),
                    color = Color.TRANSPARENT,
                    width = imageEraserConfig.width,
                    eraser = true,
                    presetId = imageEraserConfig.presetId,
                    hardness = imageEraserConfig.hardness,
                    opacity = imageEraserConfig.opacity,
                    flow = imageEraserConfig.flow,
                    seed = currentEraserSeed
                )
                eraserStrokeAdded = true
                onLayerTransform?.invoke(sel.copy(eraserStrokes = sel.eraserStrokes + previewStroke))
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val last = eraserLastLayerPt
                val distLayerPx = if (last != null) {
                    hypot((np.x - last.x) * sel.width, (np.y - last.y) * sel.height)
                } else {
                    999f
                }
                if (distLayerPx >= 1.2f) {
                    activeEraserPoints.add(np)
                    eraserLastLayerPt = np
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastEraserUpdateMs >= 16L) {
                        lastEraserUpdateMs = now
                        val previewStroke = DrawingStroke(
                            points = activeEraserPoints.toList(),
                            color = Color.TRANSPARENT,
                            width = imageEraserConfig.width,
                            eraser = true,
                            presetId = imageEraserConfig.presetId,
                            hardness = imageEraserConfig.hardness,
                            opacity = imageEraserConfig.opacity,
                            flow = imageEraserConfig.flow,
                            seed = currentEraserSeed
                        )
                        val base = if (eraserStrokeAdded && sel.eraserStrokes.isNotEmpty()) sel.eraserStrokes.dropLast(1) else sel.eraserStrokes
                        eraserStrokeAdded = true
                        onLayerTransform?.invoke(sel.copy(eraserStrokes = base + previewStroke))
                    }
                }
                brushPinLabel = null
                brushIndicatorPt = DrawPoint(px, py)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                RenderCacheManager.setInteractiveDrag(false)
                onDrawingActiveChanged?.invoke(false)
                val hadStroke = eraserStrokeAdded || activeEraserPoints.isNotEmpty()
                if (activeEraserPoints.isNotEmpty()) {
                    val last = eraserLastLayerPt
                    if (last == null || hypot((np.x - last.x) * sel.width, (np.y - last.y) * sel.height) >= 0.5f) {
                        activeEraserPoints.add(np)
                    }
                    val finalStroke = DrawingStroke(
                        points = activeEraserPoints.toList(),
                        color = Color.TRANSPARENT,
                        width = imageEraserConfig.width,
                        eraser = true,
                        presetId = imageEraserConfig.presetId,
                        hardness = imageEraserConfig.hardness,
                        opacity = imageEraserConfig.opacity,
                        flow = imageEraserConfig.flow,
                        seed = currentEraserSeed
                    )
                    val base = if (eraserStrokeAdded && sel.eraserStrokes.isNotEmpty()) sel.eraserStrokes.dropLast(1) else sel.eraserStrokes
                    onLayerTransform?.invoke(sel.copy(eraserStrokes = base + finalStroke))
                }
                activeEraserPoints.clear()
                eraserLastLayerPt = null
                eraserStrokeAdded = false
                brushIndicatorPt = null
                brushPinLabel = null
                if (hadStroke) {
                    onTransformEnd?.invoke()
                }
                invalidate()
            }
        }
    }

    private fun expandRetouchDirtyBounds(
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        radius: Float,
        bmpW: Float,
        bmpH: Float
    ) {
        val left = (min(x0, x1) - radius).coerceIn(0f, bmpW)
        val top = (min(y0, y1) - radius).coerceIn(0f, bmpH)
        val right = (max(x0, x1) + radius).coerceIn(0f, bmpW)
        val bottom = (max(y0, y1) + radius).coerceIn(0f, bmpH)
        val r = retouchDirtyBounds
        if (r == null) {
            retouchDirtyBounds = RectF(left, top, right, bottom)
        } else {
            r.union(left, top, right, bottom)
        }
    }

    private fun collectOtherLayerBounds(excludeLayerId: String): List<LayerTransformMath.LayerBounds> {
        val out = ArrayList<LayerTransformMath.LayerBounds>(project.layers.size)
        for (l in project.layers) {
            if (l.id == excludeLayerId || l.hidden) continue
            val perspPts = when (l) {
                is TextLayer -> if (l.perspectiveEnabled && l.perspectivePoints.size == 4) l.perspectivePoints else null
                is ShapeLayer -> if (l.perspectiveEnabled && l.perspectivePoints.size == 4) l.perspectivePoints else null
                is ImageLayer -> if (l.perspectiveEnabled && l.perspectivePoints.size == 4) l.perspectivePoints else null
                else -> null
            }
            if (perspPts != null) {
                val rad = l.rotation * PI / 180.0
                val cosR = cos(rad).toFloat()
                val sinR = sin(rad).toFloat()
                var minX = Float.MAX_VALUE
                var maxX = -Float.MAX_VALUE
                var minY = Float.MAX_VALUE
                var maxY = -Float.MAX_VALUE
                for (pt in perspPts) {
                    val lx = (pt.x - 0.5f) * l.width
                    val ly = (pt.y - 0.5f) * l.height
                    val wx = l.x + (lx * cosR - ly * sinR)
                    val wy = l.y + (lx * sinR + ly * cosR)
                    minX = min(minX, wx); maxX = max(maxX, wx)
                    minY = min(minY, wy); maxY = max(maxY, wy)
                }
                out.add(
                    LayerTransformMath.LayerBounds(
                        id = l.id,
                        left = minX,
                        centerX = (minX + maxX) * 0.5f,
                        right = maxX,
                        top = minY,
                        centerY = (minY + maxY) * 0.5f,
                        bottom = maxY
                    )
                )
            } else {
                val (hw, hh) = LayerTransformMath.rotatedHalfExtents(l.width, l.height, l.rotation)
                out.add(
                    LayerTransformMath.LayerBounds(
                        id = l.id,
                        left = l.x - hw,
                        centerX = l.x,
                        right = l.x + hw,
                        top = l.y - hh,
                        centerY = l.y,
                        bottom = l.y + hh
                    )
                )
            }
        }
        return out
    }

    private fun snapLocalEdge(
        layerId: String,
        rawLocalEdge: Float,
        isLocalXEdge: Boolean,
        isPositiveSide: Boolean
    ): Float {
        if (!grid.snap && !grid.artboardSnap) {
            activeSmartGuides = emptyList()
            return rawLocalEdge
        }
        val rad = origRot * PI / 180.0
        val sinR = abs(sin(rad))
        val cosR = abs(cos(rad))
        val isHorizRot = sinR < 0.04
        val isVertRot = cosR < 0.04
        if (!isHorizRot && !isVertRot) {
            activeSmartGuides = emptyList()
            return rawLocalEdge
        }
        val ab = project.activeArtboard()
        val pw = ab.width.toFloat().coerceAtLeast(1f)
        val ph = ab.height.toFloat().coerceAtLeast(1f)
        val (cx, cy) = if (isLocalXEdge) {
            originLocalShiftToCanvas(rawLocalEdge, 0f)
        } else {
            originLocalShiftToCanvas(0f, rawLocalEdge)
        }
        val isCanvasHorizAxis = if (isLocalXEdge) isHorizRot else isVertRot
        val crossStart = if (isCanvasHorizAxis) {
            origLayerY - (if (isLocalXEdge && isHorizRot) origLayerH else origLayerW) * 0.5f - ab.y
        } else {
            origLayerX - (if (isLocalXEdge && isVertRot) origLayerH else origLayerW) * 0.5f - ab.x
        }
        val crossEnd = if (isCanvasHorizAxis) {
            origLayerY + (if (isLocalXEdge && isHorizRot) origLayerH else origLayerW) * 0.5f - ab.y
        } else {
            origLayerX + (if (isLocalXEdge && isVertRot) origLayerH else origLayerW) * 0.5f - ab.x
        }
        val relOtherBounds = if (grid.snap) {
            collectOtherLayerBounds(layerId).map {
                it.copy(
                    left = it.left - ab.x,
                    centerX = it.centerX - ab.x,
                    right = it.right - ab.x,
                    top = it.top - ab.y,
                    centerY = it.centerY - ab.y,
                    bottom = it.bottom - ab.y
                )
            }.toMutableList()
        } else mutableListOf()
        if (grid.artboardSnap) {
            for (art in project.effectiveArtboards()) {
                if (art.id != ab.id) {
                    relOtherBounds.add(
                        LayerTransformMath.LayerBounds(
                            id = "__ab_${art.id}",
                            left = art.x - ab.x,
                            centerX = art.x + art.width * 0.5f - ab.x,
                            right = art.x + art.width - ab.x,
                            top = art.y - ab.y,
                            centerY = art.y + art.height * 0.5f - ab.y,
                            bottom = art.y + art.height - ab.y
                        )
                    )
                }
            }
        }
        val guidesNorm = if (isCanvasHorizAxis) grid.vGuides else grid.hGuides
        val snapRes = LayerTransformMath.snapEdgeCoordinate(
            rawCoord = if (isCanvasHorizAxis) (cx - ab.x) else (cy - ab.y),
            draggedCrossStart = crossStart,
            draggedCrossEnd = crossEnd,
            isHorizontalAxisCoord = isCanvasHorizAxis,
            canvasWidth = pw,
            canvasHeight = ph,
            otherBounds = relOtherBounds,
            snapEnabled = grid.snap,
            gridEnabled = grid.enabled,
            showGuides = grid.showGuides,
            guidesNorm = guidesNorm,
            showPixelGrid = grid.snap && (grid.showPixelGrid || advancedGridTool),
            gridStep = grid.size,
            baseScale = baseScale,
            magneticFieldPx = grid.magneticField,
            includeArtboardLines = grid.artboardSnap
        )
        activeSmartGuides = snapRes.guides.map { g ->
            g.copy(
                coord = g.coord + if (g.isHorizontal) ab.y else ab.x,
                startSpan = g.startSpan + if (g.isHorizontal) ab.x else ab.y,
                endSpan = g.endSpan + if (g.isHorizontal) ab.x else ab.y
            )
        }
        if (!snapRes.snapped) return rawLocalEdge
        val snappedCanvasX = if (isCanvasHorizAxis) (snapRes.snappedCoord + ab.x) else cx
        val snappedCanvasY = if (isCanvasHorizAxis) cy else (snapRes.snappedCoord + ab.y)
        val (snappedLx, snappedLy) = projectToOriginLocal(snappedCanvasX, snappedCanvasY)
        return if (isLocalXEdge) {
            if (isPositiveSide) max(-origLayerW * 0.5f + 36f, snappedLx) else min(origLayerW * 0.5f - 36f, snappedLx)
        } else {
            if (isPositiveSide) max(-origLayerH * 0.5f + 28f, snappedLy) else min(origLayerH * 0.5f - 28f, snappedLy)
        }
    }

    private fun snapAngle(deg: Float): Float {
        val snapTargets = floatArrayOf(0f, 90f, -90f, 180f, -180f)
        for (target in snapTargets) {
            if (abs(deg - target) <= 4f) return target
        }
        return deg
    }

    private fun projectToOriginLocal(px: Float, py: Float): Pair<Float, Float> {
        val dx = px - origLayerX
        val dy = py - origLayerY
        val rad = -origRot * PI / 180.0
        val lx = (dx * cos(rad) - dy * sin(rad)).toFloat()
        val ly = (dx * sin(rad) + dy * cos(rad)).toFloat()
        return lx to ly
    }

    private fun originLocalShiftToCanvas(cxLocal: Float, cyLocal: Float): Pair<Float, Float> {
        val rad = origRot * PI / 180.0
        val nx = origLayerX + (cxLocal * cos(rad) - cyLocal * sin(rad)).toFloat()
        val ny = origLayerY + (cxLocal * sin(rad) + cyLocal * cos(rad)).toFloat()
        return nx to ny
    }

    private fun projectToLayerLocal(layer: CanvasLayer, px: Float, py: Float): Pair<Float, Float> {
        val dx = px - layer.x
        val dy = py - layer.y
        val rad = -layer.rotation * PI / 180.0
        val lx = (dx * cos(rad) - dy * sin(rad)).toFloat()
        val ly = (dx * sin(rad) + dy * cos(rad)).toFloat()
        return lx to ly
    }

    private fun hitTestMultiTransformHandle(px: Float, py: Float): LayerTransformMath.StageHandleHit {
        if (selectedLayerIds.size < 2) return LayerTransformMath.StageHandleHit.NONE
        val gMap = project.groupMap()
        val selLayers = project.layers.filter {
            it.id in selectedLayerIds &&
                !project.isLayerEffectivelyHidden(it, gMap) &&
                !project.isLayerEffectivelyLocked(it, gMap)
        }
        val union = MultiSelectAndArtboardMath.computeLayersUnionBounds(selLayers) ?: return LayerTransformMath.StageHandleHit.NONE
        val pad = 0f
        val boxW = union.width + 2f * pad
        val boxH = union.height + 2f * pad
        val hit = LayerTransformMath.resolveSelectionHandleHit(
            isTextLayer = false,
            localX = px - union.centerX,
            localY = py - union.centerY,
            layerWidth = boxW,
            layerHeight = boxH,
            baseScale = baseScale,
            densityScale = uiDensityScale()
        )
        when (hit) {
            LayerTransformMath.StageHandleHit.RESIZE_CORNER -> {
                multiScaleAnchorX = union.left
                multiScaleAnchorY = union.top
            }
            LayerTransformMath.StageHandleHit.RESIZE_TOP -> {
                multiScaleAnchorX = union.centerX
                multiScaleAnchorY = union.bottom
            }
            LayerTransformMath.StageHandleHit.RESIZE_BOTTOM -> {
                multiScaleAnchorX = union.centerX
                multiScaleAnchorY = union.top
            }
            LayerTransformMath.StageHandleHit.RESIZE_LEFT -> {
                multiScaleAnchorX = union.right
                multiScaleAnchorY = union.centerY
            }
            LayerTransformMath.StageHandleHit.RESIZE_RIGHT -> {
                multiScaleAnchorX = union.left
                multiScaleAnchorY = union.centerY
            }
            else -> Unit
        }
        return hit
    }

    private fun resolveHandleHitEnum(layer: CanvasLayer, px: Float, py: Float): LayerTransformMath.StageHandleHit {
        val (lx, ly) = projectToLayerLocal(layer, px, py)
        return LayerTransformMath.resolveSelectionHandleHit(
            isTextLayer = layer is TextLayer,
            localX = lx,
            localY = ly,
            layerWidth = layer.width,
            layerHeight = layer.height,
            baseScale = baseScale,
            densityScale = uiDensityScale()
        )
    }

    private fun handleHitToDragMode(hit: LayerTransformMath.StageHandleHit): DragMode {
        return when (hit) {
            LayerTransformMath.StageHandleHit.NONE -> DragMode.NONE
            LayerTransformMath.StageHandleHit.RESIZE_CORNER -> DragMode.RESIZE_CORNER
            LayerTransformMath.StageHandleHit.RESIZE_LEFT -> DragMode.RESIZE_LEFT
            LayerTransformMath.StageHandleHit.RESIZE_RIGHT -> DragMode.RESIZE_RIGHT
            LayerTransformMath.StageHandleHit.RESIZE_TOP -> DragMode.RESIZE_TOP
            LayerTransformMath.StageHandleHit.RESIZE_BOTTOM -> DragMode.RESIZE_BOTTOM
            LayerTransformMath.StageHandleHit.ROTATE -> DragMode.ROTATE
        }
    }

    private fun hitTestLayer(px: Float, py: Float): CanvasLayer? {
        val gMap = project.groupMap()
        for (i in project.layers.indices.reversed()) {
            val l = project.layers[i]
            if (!LayerTransformMath.isLayerSelectableOnArtboard(
                    project.isLayerEffectivelyHidden(l, gMap),
                    project.isLayerEffectivelyLocked(l, gMap)
                )
            ) continue
            val dx = px - l.x
            val dy = py - l.y
            val rad = -l.rotation * PI / 180.0
            val lx = (dx * cos(rad) - dy * sin(rad)).toFloat()
            val ly = (dx * sin(rad) + dy * cos(rad)).toFloat()
            val pad = max(14f / baseScale, 10f)
            val perspPts = when (l) {
                is TextLayer -> if (l.perspectiveEnabled && l.perspectivePoints.size == 4) l.perspectivePoints else null
                is ShapeLayer -> if (l.perspectiveEnabled && l.perspectivePoints.size == 4) l.perspectivePoints else null
                is ImageLayer -> if (l.perspectiveEnabled && l.perspectivePoints.size == 4) l.perspectivePoints else null
                else -> null
            }
            if (perspPts != null) {
                for (q in 0..3) {
                    tempHitQuadXY[q * 2] = (perspPts[q].x - 0.5f) * l.width
                    tempHitQuadXY[q * 2 + 1] = (perspPts[q].y - 0.5f) * l.height
                }
                if (LayerTransformMath.isPointInExpandedQuad(lx, ly, tempHitQuadXY, pad)) {
                    return l
                }
            } else if (l is BezierLayer && l.anchors.isNotEmpty()) {
                var minX = Float.MAX_VALUE
                var maxX = -Float.MAX_VALUE
                var minY = Float.MAX_VALUE
                var maxY = -Float.MAX_VALUE
                for (a in l.anchors) {
                    val ax0 = (a.x - 0.5f) * l.width
                    val ay0 = (a.y - 0.5f) * l.height
                    minX = min(minX, ax0); maxX = max(maxX, ax0)
                    minY = min(minY, ay0); maxY = max(maxY, ay0)

                    val ax1 = (a.ctrlInX - 0.5f) * l.width
                    val ay1 = (a.ctrlInY - 0.5f) * l.height
                    minX = min(minX, ax1); maxX = max(maxX, ax1)
                    minY = min(minY, ay1); maxY = max(maxY, ay1)

                    val ax2 = (a.ctrlOutX - 0.5f) * l.width
                    val ay2 = (a.ctrlOutY - 0.5f) * l.height
                    minX = min(minX, ax2); maxX = max(maxX, ax2)
                    minY = min(minY, ay2); maxY = max(maxY, ay2)
                }
                val bPad = max(pad + l.stroke.width * 0.5f, 24f / baseScale)
                if (lx in (minX - bPad)..(maxX + bPad) && ly in (minY - bPad)..(maxY + bPad)) {
                    return l
                }
            } else if (abs(lx) <= l.width / 2f + pad && abs(ly) <= l.height / 2f + pad) {
                return l
            }
        }
        return null
    }

    companion object {
        fun recomputeBezierBounds(layer: BezierLayer): BezierLayer {
            if (layer.anchors.isEmpty()) return layer
            var minLx = Float.MAX_VALUE
            var maxLx = -Float.MAX_VALUE
            var minLy = Float.MAX_VALUE
            var maxLy = -Float.MAX_VALUE
            for (a in layer.anchors) {
                val vx0 = (a.x - 0.5f) * layer.width
                val vy0 = (a.y - 0.5f) * layer.height
                minLx = min(minLx, vx0); maxLx = max(maxLx, vx0)
                minLy = min(minLy, vy0); maxLy = max(maxLy, vy0)

                val vx1 = (a.ctrlInX - 0.5f) * layer.width
                val vy1 = (a.ctrlInY - 0.5f) * layer.height
                minLx = min(minLx, vx1); maxLx = max(maxLx, vx1)
                minLy = min(minLy, vy1); maxLy = max(maxLy, vy1)

                val vx2 = (a.ctrlOutX - 0.5f) * layer.width
                val vy2 = (a.ctrlOutY - 0.5f) * layer.height
                minLx = min(minLx, vx2); maxLx = max(maxLx, vx2)
                minLy = min(minLy, vy2); maxLy = max(maxLy, vy2)
            }
            val pad = max(24f, layer.stroke.width * 0.75f)
            minLx -= pad
            maxLx += pad
            minLy -= pad
            maxLy += pad
            val newW = (maxLx - minLx).coerceAtLeast(48f)
            val newH = (maxLy - minLy).coerceAtLeast(48f)
            val cxLocal = (minLx + maxLx) * 0.5f
            val cyLocal = (minLy + maxLy) * 0.5f
            val rad = layer.rotation * PI / 180.0
            val newCenterX = layer.x + (cxLocal * cos(rad) - cyLocal * sin(rad)).toFloat()
            val newCenterY = layer.y + (cxLocal * sin(rad) + cyLocal * cos(rad)).toFloat()

            fun mapX(nx: Float): Float {
                val vx = (nx - 0.5f) * layer.width
                return ((vx - minLx) / newW)
            }
            fun mapY(ny: Float): Float {
                val vy = (ny - 0.5f) * layer.height
                return ((vy - minLy) / newH)
            }

            val remapped = layer.anchors.map { a ->
                BezierAnchor(
                    x = mapX(a.x),
                    y = mapY(a.y),
                    ctrlInX = mapX(a.ctrlInX),
                    ctrlInY = mapY(a.ctrlInY),
                    ctrlOutX = mapX(a.ctrlOutX),
                    ctrlOutY = mapY(a.ctrlOutY)
                )
            }
            return layer.copy(
                x = newCenterX,
                y = newCenterY,
                width = newW,
                height = newH,
                anchors = remapped
            )
        }
    }
}
