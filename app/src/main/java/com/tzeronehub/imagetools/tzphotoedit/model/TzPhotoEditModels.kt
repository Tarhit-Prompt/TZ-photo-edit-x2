package com.tzeronehub.imagetools.tzphotoedit.model

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

enum class StudioTab { THEMES, TEXT, IMAGE, SHAPES, BG, EFFECTS }

enum class GradientDirection { LINEAR_V, LINEAR_H, LINEAR_DIAG, RADIAL }

enum class FillType { COLOR, GRADIENT }

enum class BoundedShapeLabel(val label: String) {
    RECT("Rectangle"),
    OVAL("Circle / Oval"),
    TRI1("Triangle"),
    TRI2("Right Triangle"),
    DIAMOND("Diamond"),
    PENT("Pentagon"),
    HEX("Hexagon"),
    OCT("Octagon"),
    STAR("Star"),
    HEART("Heart"),
    LIGHTNING("Lightning"),
    DROP("Droplet"),
    ARC("Half Arc"),
    ARROW("Arrow"),
    DARROW("Double Arrow"),
    VARROW("Vertical Arrow"),
    BUBBLE1("Speech Bubble"),
    BUBBLE2("Round Bubble"),
    BUBBLE3("Thought Bubble"),
    EXIT("Ribbon / Tag"),
    POST("Signpost"),
    CPOST("Curved Sign"),
    LINE("Line"),
    CUSTOM_PATH("Custom Shape")
}

data class SerializedVectorPath(
    val fillEvenOdd: Boolean = false,
    val commands: String = ""
)

enum class ArrowHeadStyle { NONE, TRIANGLE, STEALTH, CIRCLE, DIAMOND }

enum class BackgroundType { TRANSPARENT, COLOR, GRADIENT, IMAGE }

data class GradientStop(val offset: Float, val color: Int)

data class GradientFill(
    val type: GradientDirection = GradientDirection.LINEAR_V,
    val angle: Float = 180f,
    val stops: List<GradientStop> = listOf(
        GradientStop(0f, Color.parseColor("#99DAFF")),
        GradientStop(1f, Color.parseColor("#008080"))
    ),
    val startX: Float? = null,
    val startY: Float? = null,
    val endX: Float? = null,
    val endY: Float? = null
)

enum class BlurMode(val label: String) {
    NORMAL("Normal Blur"),
    GAUSSIAN("Gaussian Blur"),
    BOX("Box Blur"),
    LENS("Lens Blur"),
    RADIAL("Radial Blur"),
    ZOOM("Zoom Blur")
}

data class BlurConfig(
    val enabled: Boolean = false,
    val mode: BlurMode = BlurMode.NORMAL,
    val radius: Int = 12,
    val intensity: Int = 80,
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f
)

enum class ThreeDShadowPreset(val label: String) {
    ATTACHED("Attached"),
    EXTRUDED_PROJECTION("3D Shape"),
    FLOOR_LINE("Floor Line")
}

data class ThreeDShadowConfig(
    val enabled: Boolean = false,
    val opacity: Int = 70,
    val expand: Int = 25,
    val blur: Float = 16f,
    val hardness: Int = 65,
    val offsetX: Float = 0f,
    val offsetY: Float = 14f,
    val isGradient: Boolean = false,
    val color: Int = Color.argb(180, 0, 0, 0),
    val gradient: GradientFill = GradientFill(
        type = GradientDirection.LINEAR_V,
        angle = 180f,
        stops = listOf(
            GradientStop(0f, Color.argb(210, 15, 23, 42)),
            GradientStop(1f, Color.argb(40, 15, 23, 42))
        )
    ),
    val preset: ThreeDShadowPreset = ThreeDShadowPreset.ATTACHED,
    val stretch: Int = 100,
    val colorAuto: Boolean = true
)

data class AdvanceSizeSettings(
    val width: Int = 1280,
    val height: Int = 1280,
    val dpi: Float = 72f,
    val resample: Boolean = true,
    val methodCode: String = "auto",
    val reduceNoisePct: Int = 15,
    val fitKey: String = "custom"
)

data class ShadowConfig(
    val enabled: Boolean = false,
    val color: Int = Color.argb(120, 0, 0, 0),
    val blur: Float = 12f,
    val offsetX: Float = 0f,
    val offsetY: Float = 6f,
    val outerGlow: Boolean = false,
    val opacity: Int = 100,
    val isGradient: Boolean = false,
    val gradient: GradientFill = GradientFill(
        type = GradientDirection.LINEAR_H,
        angle = 90f,
        stops = listOf(
            GradientStop(0f, Color.parseColor("#FF512F")),
            GradientStop(1f, Color.parseColor("#DD2476"))
        )
    ),
    val spread: Int = 0
)

data class StrokeConfig(
    val enabled: Boolean = false,
    val color: Int = Color.BLACK,
    val width: Float = 6f,
    val opacity: Int = 100,
    val fillType: FillType = FillType.COLOR,
    val gradient: GradientFill = GradientFill(),
    val blurRadius: Float = 0f,
    val joinStyle: Int = 0
)

data class EmbossConfig(
    val enabled: Boolean = false,
    val lightAngle: Int = 45,
    val intensity: Int = 55,
    val ambient: Int = 40,
    val hardness: Int = 55,
    val bevel: Int = 22,
    val simulateLighting: Boolean = true
)

enum class ThreeDViewMode(val label: String) {
    PERSPECTIVE("Perspective"),
    OBLIQUE("Oblique")
}

data class ThreeDConfig(
    val enabled: Boolean = false,
    val viewMode: ThreeDViewMode = ThreeDViewMode.PERSPECTIVE,
    val depth: Int = 14,
    val darken: Int = 45,
    val angle: Int = 135,
    val colorAuto: Boolean = true,
    val fillType: FillType = FillType.COLOR,
    val color: Int = Color.parseColor("#1E293B"),
    val gradient: GradientFill = GradientFill(),
    val simulateLighting: Boolean = false,
    val lightAngle: Int = 45,
    val lightIntensity: Int = 60
)

data class TextBackgroundConfig(
    val enabled: Boolean = false,
    val fillType: FillType = FillType.COLOR,
    val color: Int = Color.parseColor("#0079FF"),
    val gradient: GradientFill = GradientFill(),
    val padLeft: Float = 24f,
    val padRight: Float = 24f,
    val padTop: Float = 12f,
    val padBottom: Float = 12f,
    val radius: Float = 14f,
    val size: Int = 100
)

data class ReflectionConfig(
    val enabled: Boolean = false,
    val offset: Float = 0f,
    val opacity: Int = 55,
    val stretch: Int = 100,
    val gradient: Int = 75,
    val gradientReverse: Boolean = false
)

data class DrawPoint(val x: Float, val y: Float)

data class BezierAnchor(
    val x: Float,
    val y: Float,
    val ctrlInX: Float = x,
    val ctrlInY: Float = y,
    val ctrlOutX: Float = x,
    val ctrlOutY: Float = y
)

data class DrawingStroke(
    val points: List<DrawPoint>,
    val color: Int,
    val width: Float,
    val blur: Float = 0f,
    val dashed: Boolean = false,
    val neon: Boolean = false,
    val fill: Boolean = false,
    val eraser: Boolean = false,
    val presetId: String = "legacy",
    val hardness: Int = 100,
    val opacity: Int = 100,
    val flow: Int = 100,
    val seed: Int = 1
)

enum class LayerContainerKind {
    FOLDER,
    GROUP
}

data class LayerGroup(
    val id: String,
    val name: String,
    val parentGroupId: String? = null,
    val expanded: Boolean = true,
    val hidden: Boolean = false,
    val locked: Boolean = false,
    val kind: LayerContainerKind = LayerContainerKind.FOLDER
)

sealed class CanvasLayer {
    abstract val id: String
    abstract val name: String
    abstract val x: Float
    abstract val y: Float
    abstract val width: Float
    abstract val height: Float
    abstract val rotation: Float
    abstract val rotX: Float
    abstract val rotY: Float
    abstract val opacity: Int
    abstract val locked: Boolean
    abstract val hidden: Boolean
    abstract val groupId: String?

    abstract fun copyBase(
        id: String = this.id,
        name: String = this.name,
        x: Float = this.x,
        y: Float = this.y,
        width: Float = this.width,
        height: Float = this.height,
        rotation: Float = this.rotation,
        rotX: Float = this.rotX,
        rotY: Float = this.rotY,
        opacity: Int = this.opacity,
        locked: Boolean = this.locked,
        hidden: Boolean = this.hidden,
        groupId: String? = this.groupId
    ): CanvasLayer
}

data class TextLayer(
    override val id: String,
    override val name: String,
    override val x: Float,
    override val y: Float,
    override val width: Float = 480f,
    override val height: Float = 140f,
    override val rotation: Float = 0f,
    override val rotX: Float = 0f,
    override val rotY: Float = 0f,
    override val opacity: Int = 100,
    override val locked: Boolean = false,
    override val hidden: Boolean = false,
    override val groupId: String? = null,
    val text: String = "New Text",
    val fontName: String = "Sans Regular",
    val fontSize: Float = 96f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val align: Int = 1, // 0=left, 1=center, 2=right
    val letterSpacing: Float = 0f,
    val lineSpacing: Float = 1.15f,
    val curve: Int = 0, // -100..100
    val paddingLeft: Float = 12f,
    val paddingRight: Float = 12f,
    val fillType: FillType = FillType.COLOR,
    val colorEnabled: Boolean = false,
    val color: Int = Color.WHITE,
    val gradient: GradientFill = GradientFill(),
    val textureUri: String? = null,
    val stroke: StrokeConfig = StrokeConfig(),
    val shadow: ShadowConfig = ShadowConfig(enabled = false),
    val innerShadow: ShadowConfig = ShadowConfig(enabled = false, color = Color.BLACK, blur = 8f, offsetX = 3f, offsetY = 3f),
    val emboss: EmbossConfig = EmbossConfig(),
    val background: TextBackgroundConfig = TextBackgroundConfig(),
    val threeD: ThreeDConfig = ThreeDConfig(),
    val threeDShadow: ThreeDShadowConfig = ThreeDShadowConfig(),
    val reflection: ReflectionConfig = ReflectionConfig(),
    val maskEnabled: Boolean = false,
    val maskInvert: Boolean = false,
    val maskPoints: List<DrawPoint> = emptyList(),
    val perspectiveEnabled: Boolean = false,
    val perspectivePoints: List<DrawPoint> = listOf(
        DrawPoint(0f, 0f), DrawPoint(1f, 0f), DrawPoint(1f, 1f), DrawPoint(0f, 1f)
    )
) : CanvasLayer() {
    fun effectiveFillColor(): Int = if (colorEnabled) color else Color.WHITE

    fun effectiveFillType(): FillType = if (colorEnabled) fillType else FillType.COLOR

    override fun copyBase(
        id: String, name: String, x: Float, y: Float, width: Float, height: Float,
        rotation: Float, rotX: Float, rotY: Float, opacity: Int, locked: Boolean, hidden: Boolean, groupId: String?
    ) = copy(id = id, name = name, x = x, y = y, width = width, height = height,
        rotation = rotation, rotX = rotX, rotY = rotY, opacity = opacity, locked = locked, hidden = hidden, groupId = groupId)
}

data class ShapeLayer(
    override val id: String,
    override val name: String,
    override val x: Float,
    override val y: Float,
    override val width: Float = 320f,
    override val height: Float = 320f,
    override val rotation: Float = 0f,
    override val rotX: Float = 0f,
    override val rotY: Float = 0f,
    override val opacity: Int = 100,
    override val locked: Boolean = false,
    override val hidden: Boolean = false,
    override val groupId: String? = null,
    val shapeLabel: BoundedShapeLabel = BoundedShapeLabel.RECT,
    val cornerRadius: Int = 0,
    val cornerRadii: List<Float>? = null,
    val cornerEnabled: List<Boolean> = listOf(true, true, true, true),
    val cornerLocked: Boolean = true,
    val fillType: FillType = FillType.COLOR,
    val colorEnabled: Boolean = false,
    val color: Int = Color.WHITE,
    val gradient: GradientFill = GradientFill(),
    val textureUri: String? = null,
    val fillOpacity: Int = 100,
    val stroke: StrokeConfig = StrokeConfig(),
    val shadow: ShadowConfig = ShadowConfig(),
    val innerShadow: ShadowConfig = ShadowConfig(enabled = false, color = Color.BLACK, blur = 8f, offsetX = 3f, offsetY = 3f),
    val emboss: EmbossConfig = EmbossConfig(),
    val threeD: ThreeDConfig = ThreeDConfig(),
    val threeDShadow: ThreeDShadowConfig = ThreeDShadowConfig(),
    val maskEnabled: Boolean = false,
    val maskInvert: Boolean = false,
    val maskPoints: List<DrawPoint> = emptyList(),
    val perspectiveEnabled: Boolean = false,
    val perspectivePoints: List<DrawPoint> = listOf(
        DrawPoint(0f, 0f), DrawPoint(1f, 0f), DrawPoint(1f, 1f), DrawPoint(0f, 1f)
    ),
    val customVectorPath: SerializedVectorPath? = null
) : CanvasLayer() {
    fun effectiveFillColor(): Int = if (colorEnabled) color else 0xFFFFFFFF.toInt()

    fun effectiveFillType(): FillType = if (colorEnabled) fillType else FillType.COLOR

    override fun copyBase(
        id: String, name: String, x: Float, y: Float, width: Float, height: Float,
        rotation: Float, rotX: Float, rotY: Float, opacity: Int, locked: Boolean, hidden: Boolean, groupId: String?
    ) = copy(id = id, name = name, x = x, y = y, width = width, height = height,
        rotation = rotation, rotX = rotX, rotY = rotY, opacity = opacity, locked = locked, hidden = hidden, groupId = groupId)
}

data class BezierLayer(
    override val id: String,
    override val name: String,
    override val x: Float,
    override val y: Float,
    override val width: Float = 640f,
    override val height: Float = 640f,
    override val rotation: Float = 0f,
    override val rotX: Float = 0f,
    override val rotY: Float = 0f,
    override val opacity: Int = 100,
    override val locked: Boolean = false,
    override val hidden: Boolean = false,
    override val groupId: String? = null,
    val anchors: List<BezierAnchor> = emptyList(),
    val closed: Boolean = false,
    val fillEnabled: Boolean = false,
    val fillType: FillType = FillType.COLOR,
    val color: Int = Color.WHITE,
    val gradient: GradientFill = GradientFill(),
    val stroke: StrokeConfig = StrokeConfig(enabled = true, color = Color.WHITE, width = 8f),
    val shadow: ShadowConfig = ShadowConfig()
) : CanvasLayer() {
    override fun copyBase(
        id: String, name: String, x: Float, y: Float, width: Float, height: Float,
        rotation: Float, rotX: Float, rotY: Float, opacity: Int, locked: Boolean, hidden: Boolean, groupId: String?
    ) = copy(id = id, name = name, x = x, y = y, width = width, height = height,
        rotation = rotation, rotX = rotX, rotY = rotY, opacity = opacity, locked = locked, hidden = hidden, groupId = groupId)
}

data class ArrowLayer(
    override val id: String,
    override val name: String,
    override val x: Float,
    override val y: Float,
    override val width: Float = 520f,
    override val height: Float = 64f,
    override val rotation: Float = 0f,
    override val rotX: Float = 0f,
    override val rotY: Float = 0f,
    override val opacity: Int = 100,
    override val locked: Boolean = false,
    override val hidden: Boolean = false,
    override val groupId: String? = null,
    val startStyle: ArrowHeadStyle = ArrowHeadStyle.NONE,
    val endStyle: ArrowHeadStyle = ArrowHeadStyle.TRIANGLE,
    val headSize: Float = 48f,
    val stemWidth: Float = 18f,
    val fillType: FillType = FillType.COLOR,
    val color: Int = Color.WHITE,
    val gradient: GradientFill = GradientFill(),
    val stroke: StrokeConfig = StrokeConfig(),
    val shadow: ShadowConfig = ShadowConfig()
) : CanvasLayer() {
    override fun copyBase(
        id: String, name: String, x: Float, y: Float, width: Float, height: Float,
        rotation: Float, rotX: Float, rotY: Float, opacity: Int, locked: Boolean, hidden: Boolean, groupId: String?
    ) = copy(id = id, name = name, x = x, y = y, width = width, height = height,
        rotation = rotation, rotX = rotX, rotY = rotY, opacity = opacity, locked = locked, hidden = hidden, groupId = groupId)
}

data class DrawingLayer(
    override val id: String,
    override val name: String,
    override val x: Float,
    override val y: Float,
    override val width: Float,
    override val height: Float,
    override val rotation: Float = 0f,
    override val rotX: Float = 0f,
    override val rotY: Float = 0f,
    override val opacity: Int = 100,
    override val locked: Boolean = false,
    override val hidden: Boolean = false,
    override val groupId: String? = null,
    val sourceWidth: Float,
    val sourceHeight: Float,
    val strokes: List<DrawingStroke>,
    val shadow: ShadowConfig = ShadowConfig()
) : CanvasLayer() {
    override fun copyBase(
        id: String, name: String, x: Float, y: Float, width: Float, height: Float,
        rotation: Float, rotX: Float, rotY: Float, opacity: Int, locked: Boolean, hidden: Boolean, groupId: String?
    ) = copy(id = id, name = name, x = x, y = y, width = width, height = height,
        rotation = rotation, rotX = rotX, rotY = rotY, opacity = opacity, locked = locked, hidden = hidden, groupId = groupId)
}

data class ImageLayer(
    override val id: String,
    override val name: String,
    override val x: Float,
    override val y: Float,
    override val width: Float,
    override val height: Float,
    override val rotation: Float = 0f,
    override val rotX: Float = 0f,
    override val rotY: Float = 0f,
    override val opacity: Int = 100,
    override val locked: Boolean = false,
    override val hidden: Boolean = false,
    override val groupId: String? = null,
    val uriString: String = "",
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val circularCrop: Boolean = false,
    val cornerRadii: List<Float> = listOf(0f, 0f, 0f, 0f),
    val cornerEnabled: List<Boolean> = listOf(true, true, true, true),
    val cornerLocked: Boolean = true,
    val colorOverlayEnabled: Boolean = false,
    val colorOverlayFillType: FillType = FillType.COLOR,
    val colorOverlay: Int = Color.RED,
    val colorOverlayGradient: GradientFill = GradientFill(),
    val removeColorEnabled: Boolean = false,
    val removeColorTarget: Int = Color.WHITE,
    val removeColorTolerance: Int = 25,
    val removeColorSmoothEdges: Int = 0,
    val removeColorAdditional: List<Int> = emptyList(),
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val hue: Int = 0,
    val stroke: StrokeConfig = StrokeConfig(),
    val shadow: ShadowConfig = ShadowConfig(),
    val innerShadow: ShadowConfig = ShadowConfig(enabled = false, color = Color.BLACK, blur = 8f, offsetX = 3f, offsetY = 3f),
    val blur: BlurConfig = BlurConfig(),
    val emboss: EmbossConfig = EmbossConfig(),
    val threeD: ThreeDConfig = ThreeDConfig(),
    val threeDShadow: ThreeDShadowConfig = ThreeDShadowConfig(),
    val reflection: ReflectionConfig = ReflectionConfig(),
    val eraserStrokes: List<DrawingStroke> = emptyList(),
    val maskEnabled: Boolean = false,
    val maskInvert: Boolean = false,
    val maskPoints: List<DrawPoint> = emptyList(),
    val perspectiveEnabled: Boolean = false,
    val perspectivePoints: List<DrawPoint> = listOf(
        DrawPoint(0f, 0f), DrawPoint(1f, 0f), DrawPoint(1f, 1f), DrawPoint(0f, 1f)
    )
) : CanvasLayer() {
    override fun copyBase(
        id: String, name: String, x: Float, y: Float, width: Float, height: Float,
        rotation: Float, rotX: Float, rotY: Float, opacity: Int, locked: Boolean, hidden: Boolean, groupId: String?
    ) = copy(id = id, name = name, x = x, y = y, width = width, height = height,
        rotation = rotation, rotX = rotX, rotY = rotY, opacity = opacity, locked = locked, hidden = hidden, groupId = groupId)
}

data class BackgroundState(
    val type: BackgroundType = BackgroundType.GRADIENT,
    val color: Int = Color.parseColor("#95A5A6"),
    val gradient: GradientFill = GradientFill(
        type = GradientDirection.RADIAL,
        stops = listOf(
            GradientStop(0f, Color.parseColor("#B8C6DB")),
            GradientStop(1f, Color.parseColor("#6B7B8C"))
        )
    ),
    val imageUri: String? = null,
    val imageRotation: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val circular: Boolean = false,
    val cornerRadii: List<Float> = listOf(0f, 0f, 0f, 0f),
    val cornerEnabled: List<Boolean> = listOf(true, true, true, true),
    val cornerLocked: Boolean = true,
    val blur: BlurConfig = BlurConfig()
)

data class SavedBackgroundPreset(
    val id: String,
    val name: String,
    val type: BackgroundType,
    val color: Int = Color.WHITE,
    val gradient: GradientFill = GradientFill(),
    val imageUri: String? = null,
    val isCustom: Boolean = false
)

data class EffectsState(
    val vignetteEnabled: Boolean = true,
    val vignetteColor: Int = Color.BLACK,
    val vignetteAlpha: Int = 110,
    val noiseEnabled: Boolean = false,
    val noiseAlpha: Int = 50,
    val noiseScale: Int = 7,
    val stripesEnabled: Boolean = false,
    val stripesAlpha: Int = 90,
    val stripesRepeat: Int = 10,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val hue: Int = 0,
    val saturation: Int = 0
)

data class GridState(
    val enabled: Boolean = false,
    val snap: Boolean = true,
    val artboardSnap: Boolean = true,
    val showGuides: Boolean = true,
    val showPixelGrid: Boolean = false,
    val size: Int = 50,
    val opacity: Int = 85,
    val color: Int = Color.parseColor("#FFFFFF"),
    val snapStrength: Int = 70,
    val magneticField: Int = 14,
    val rows: Int = 3,
    val cols: Int = 3,
    val hGuides: List<Float> = listOf(0.25f, 0.5f, 0.75f),
    val vGuides: List<Float> = listOf(0.25f, 0.5f, 0.75f)
)

data class ArtboardState(
    val id: String = "ab_main",
    val name: String = "Artboard 1",
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Int = 1280,
    val height: Int = 1280,
    val background: BackgroundState = BackgroundState()
)

data class ProjectState(
    val id: String,
    val name: String = "Untitled Design",
    val width: Int = 1280,
    val height: Int = 1280,
    val dpi: Float = 72f,
    val background: BackgroundState = BackgroundState(),
    val effects: EffectsState = EffectsState(),
    val grid: GridState = GridState(),
    val layers: List<CanvasLayer> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
    val advanceSize: AdvanceSizeSettings? = null,
    val artboards: List<ArtboardState> = emptyList(),
    val activeArtboardId: String = "ab_main",
    val layerGroups: List<LayerGroup> = emptyList()
) {
    fun groupMap(): Map<String, LayerGroup> = layerGroups.associateBy { it.id }

    fun isGroupEffectivelyHidden(groupId: String?, gMap: Map<String, LayerGroup> = groupMap()): Boolean {
        var curId = groupId
        val visited = HashSet<String>()
        while (curId != null && visited.add(curId)) {
            val g = gMap[curId] ?: break
            if (g.hidden) return true
            curId = g.parentGroupId
        }
        return false
    }

    fun isGroupEffectivelyLocked(groupId: String?, gMap: Map<String, LayerGroup> = groupMap()): Boolean {
        var curId = groupId
        val visited = HashSet<String>()
        while (curId != null && visited.add(curId)) {
            val g = gMap[curId] ?: break
            if (g.locked) return true
            curId = g.parentGroupId
        }
        return false
    }

    fun isLayerEffectivelyHidden(layer: CanvasLayer, gMap: Map<String, LayerGroup> = groupMap()): Boolean =
        layer.hidden || isGroupEffectivelyHidden(layer.groupId, gMap)

    fun isLayerEffectivelyLocked(layer: CanvasLayer, gMap: Map<String, LayerGroup> = groupMap()): Boolean =
        layer.locked || isGroupEffectivelyLocked(layer.groupId, gMap)

    fun topAncestorGroupId(groupId: String?, gMap: Map<String, LayerGroup> = groupMap()): String? {
        var curId = groupId ?: return null
        val visited = HashSet<String>()
        var top: String = curId
        while (visited.add(curId)) {
            val g = gMap[curId] ?: break
            top = g.id
            curId = g.parentGroupId ?: break
        }
        return top
    }

    fun descendantGroupIds(rootGroupId: String): Set<String> {
        val result = LinkedHashSet<String>()
        val queue = ArrayDeque<String>()
        queue.add(rootGroupId)
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (!result.add(id)) continue
            for (g in layerGroups) {
                if (g.parentGroupId == id && g.id !in result) {
                    queue.add(g.id)
                }
            }
        }
        return result
    }

    fun collectLayerIdsInGroup(groupId: String): Set<String> {
        val gIds = descendantGroupIds(groupId)
        return layers.filter { it.groupId != null && it.groupId in gIds }.mapTo(LinkedHashSet()) { it.id }
    }
    fun effectiveArtboards(): List<ArtboardState> {
        if (artboards.isNotEmpty()) return artboards
        return listOf(
            ArtboardState(
                id = activeArtboardId.ifBlank { "ab_main" },
                name = "Artboard 1",
                x = 0f,
                y = 0f,
                width = width,
                height = height,
                background = background
            )
        )
    }

    fun activeArtboard(): ArtboardState {
        val list = effectiveArtboards()
        return list.firstOrNull { it.id == activeArtboardId } ?: list.first()
    }

    fun withActiveArtboardUpdated(transform: (ArtboardState) -> ArtboardState): ProjectState {
        val currentList = effectiveArtboards()
        val curActive = currentList.firstOrNull { it.id == activeArtboardId } ?: currentList.first()
        val updatedActive = transform(curActive)
        val nextList = currentList.map { if (it.id == curActive.id) updatedActive else it }
        return copy(
            width = updatedActive.width,
            height = updatedActive.height,
            background = updatedActive.background,
            artboards = nextList,
            activeArtboardId = updatedActive.id
        )
    }

    fun selectingArtboard(artboardId: String): ProjectState {
        val currentList = effectiveArtboards()
        val target = currentList.firstOrNull { it.id == artboardId } ?: return this
        return copy(
            width = target.width,
            height = target.height,
            background = target.background,
            artboards = currentList,
            activeArtboardId = target.id
        )
    }

    fun addingArtboard(
        width: Int,
        height: Int,
        name: String? = null,
        bg: BackgroundState = activeArtboard().background.copy(imageUri = null)
    ): ProjectState {
        val existing = effectiveArtboards()
        val safeW = width.coerceIn(64, 8192)
        val safeH = height.coerceIn(64, 8192)
        val (nx, ny) = com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath
            .computeNextArtboardOrigin(existing, safeW, safeH)
        val nextIdx = existing.size + 1
        val id = "ab_${System.currentTimeMillis()}_$nextIdx"
        val resolvedName = name?.takeIf { it.isNotBlank() } ?: "Artboard $nextIdx"
        val created = ArtboardState(
            id = id,
            name = resolvedName,
            x = nx,
            y = ny,
            width = safeW,
            height = safeH,
            background = bg
        )
        return copy(
            width = created.width,
            height = created.height,
            background = created.background,
            artboards = existing + created,
            activeArtboardId = created.id
        )
    }

    fun movingArtboard(
        artboardId: String,
        newX: Float,
        newY: Float,
        moveContainedLayers: Boolean = true,
        precomputedContainedIds: Set<String>? = null
    ): ProjectState {
        val currentList = effectiveArtboards()
        val target = currentList.firstOrNull { it.id == artboardId } ?: return this
        val dx = newX - target.x
        val dy = newY - target.y
        if (dx == 0f && dy == 0f) return this
        val containedIds = if (moveContainedLayers) {
            precomputedContainedIds ?: com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath
                .findContainedLayerIds(target, layers)
        } else emptySet()
        val nextList = currentList.map {
            if (it.id == artboardId) it.copy(x = newX, y = newY) else it
        }
        val nextLayers = if (containedIds.isEmpty()) layers else layers.map { l ->
            if (l.id in containedIds) l.copyBase(x = l.x + dx, y = l.y + dy) else l
        }
        return copy(artboards = nextList, layers = nextLayers)
    }

    fun resizingArtboard(
        artboardId: String,
        newWidth: Int,
        newHeight: Int
    ): ProjectState {
        val safeW = newWidth.coerceIn(64, 8192)
        val safeH = newHeight.coerceIn(64, 8192)
        val currentList = effectiveArtboards()
        val nextList = currentList.map {
            if (it.id == artboardId) it.copy(width = safeW, height = safeH) else it
        }
        val active = nextList.firstOrNull { it.id == activeArtboardId } ?: nextList.first()
        return copy(
            width = active.width,
            height = active.height,
            background = active.background,
            artboards = nextList,
            activeArtboardId = active.id
        )
    }

    fun resizingArtboardBounds(
        artboardId: String,
        newX: Float,
        newY: Float,
        newWidth: Int,
        newHeight: Int
    ): ProjectState {
        val safeW = newWidth.coerceIn(64, 8192)
        val safeH = newHeight.coerceIn(64, 8192)
        val currentList = effectiveArtboards()
        val nextList = currentList.map {
            if (it.id == artboardId) it.copy(x = newX, y = newY, width = safeW, height = safeH) else it
        }
        val active = nextList.firstOrNull { it.id == activeArtboardId } ?: nextList.first()
        return copy(
            width = active.width,
            height = active.height,
            background = active.background,
            artboards = nextList,
            activeArtboardId = active.id
        )
    }

    fun deletingArtboard(artboardId: String): ProjectState {
        val currentList = effectiveArtboards()
        if (currentList.size <= 1) return this
        val nextList = currentList.filterNot { it.id == artboardId }
        val active = nextList.firstOrNull { it.id == activeArtboardId } ?: nextList.first()
        return copy(
            width = active.width,
            height = active.height,
            background = active.background,
            artboards = nextList,
            activeArtboardId = active.id
        )
    }

    fun workspaceBounds(): com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath.BoundsRect {
        return com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath.computeWorkspaceBounds(this)
    }
    fun toJson(): JSONObject {
        val obj = JSONObject()
        obj.put("id", id)
        obj.put("name", name)
        obj.put("width", width)
        obj.put("height", height)
        obj.put("dpi", dpi.toDouble())
        obj.put("updatedAt", updatedAt)
        advanceSize?.let { adv ->
            obj.put("advSize", JSONObject().apply {
                put("w", adv.width)
                put("h", adv.height)
                put("dpi", adv.dpi.toDouble())
                put("res", adv.resample)
                put("met", adv.methodCode)
                put("nr", adv.reduceNoisePct)
                put("fit", adv.fitKey)
            })
        }
        putBackgroundToJson(obj, background)
        if (artboards.isNotEmpty()) {
            obj.put("activeAbId", activeArtboardId)
            val abArr = JSONArray()
            for (ab in artboards) {
                abArr.put(JSONObject().apply {
                    put("id", ab.id)
                    put("name", ab.name)
                    put("x", ab.x.toDouble())
                    put("y", ab.y.toDouble())
                    put("w", ab.width)
                    put("h", ab.height)
                    putBackgroundToJson(this, ab.background)
                })
            }
            obj.put("artboards", abArr)
        }

        val gj = JSONObject().apply {
            put("en", grid.enabled)
            put("sn", grid.snap)
            put("abSn", grid.artboardSnap)
            put("sg", grid.showGuides)
            put("spg", grid.showPixelGrid)
            put("sz", grid.size)
            put("op", grid.opacity)
            put("col", grid.color)
            put("str", grid.snapStrength)
            put("fld", grid.magneticField)
            put("rows", grid.rows)
            put("cols", grid.cols)
            put("hg", floatsToJson(grid.hGuides))
            put("vg", floatsToJson(grid.vGuides))
        }
        obj.put("grid", gj)

        val fx = JSONObject().apply {
            put("vEn", effects.vignetteEnabled)
            put("vCol", effects.vignetteColor)
            put("vAlp", effects.vignetteAlpha)
            put("nEn", effects.noiseEnabled)
            put("nAlp", effects.noiseAlpha)
            put("nScl", effects.noiseScale)
            put("sEn", effects.stripesEnabled)
            put("sAlp", effects.stripesAlpha)
            put("sRep", effects.stripesRepeat)
            put("br", effects.brightness)
            put("co", effects.contrast)
            put("hu", effects.hue)
            put("sa", effects.saturation)
        }
        obj.put("effects", fx)

        if (layerGroups.isNotEmpty()) {
            val gArr = JSONArray()
            for (g in layerGroups) {
                gArr.put(JSONObject().apply {
                    put("id", g.id)
                    put("name", g.name)
                    g.parentGroupId?.let { put("parent", it) }
                    put("exp", g.expanded)
                    put("hid", g.hidden)
                    put("lock", g.locked)
                    put("kind", g.kind.name)
                })
            }
            obj.put("layerGroups", gArr)
        }

        val arr = JSONArray()
        for (l in layers) {
            val lj = JSONObject()
            lj.put("id", l.id)
            lj.put("name", l.name)
            lj.put("x", l.x.toDouble())
            lj.put("y", l.y.toDouble())
            lj.put("w", l.width.toDouble())
            lj.put("h", l.height.toDouble())
            lj.put("rot", l.rotation.toDouble())
            lj.put("rotX", l.rotX.toDouble())
            lj.put("rotY", l.rotY.toDouble())
            lj.put("op", l.opacity)
            lj.put("locked", l.locked)
            lj.put("hidden", l.hidden)
            l.groupId?.let { lj.put("gid", it) }
            when (l) {
                is TextLayer -> {
                    lj.put("kind", "text")
                    lj.put("text", l.text)
                    lj.put("font", l.fontName)
                    lj.put("size", l.fontSize.toDouble())
                    lj.put("bold", l.bold)
                    lj.put("italic", l.italic)
                    lj.put("under", l.underline)
                    lj.put("strike", l.strikethrough)
                    lj.put("align", l.align)
                    lj.put("lSpace", l.letterSpacing.toDouble())
                    lj.put("lineSpace", l.lineSpacing.toDouble())
                    lj.put("curve", l.curve)
                    lj.put("padL", l.paddingLeft.toDouble())
                    lj.put("padR", l.paddingRight.toDouble())
                    lj.put("fillType", l.fillType.name)
                    lj.put("colEn", l.colorEnabled)
                    lj.put("color", l.color)
                    lj.put("grad", gradToJson(l.gradient))
                    lj.put("tex", l.textureUri ?: "")
                    putStrokeToJson(lj, l.stroke)
                    lj.put("shEn", l.shadow.enabled)
                    lj.put("shCol", l.shadow.color)
                    lj.put("shBlur", l.shadow.blur.toDouble())
                    lj.put("shDx", l.shadow.offsetX.toDouble())
                    lj.put("shDy", l.shadow.offsetY.toDouble())
                    lj.put("shGlow", l.shadow.outerGlow)
                    lj.put("shOp", l.shadow.opacity)
                    lj.put("shIsGrad", l.shadow.isGradient)
                    lj.put("shGrad", gradToJson(l.shadow.gradient))
                    lj.put("shSpread", l.shadow.spread)
                    lj.put("ishEn", l.innerShadow.enabled)
                    lj.put("ishCol", l.innerShadow.color)
                    lj.put("ishBlur", l.innerShadow.blur.toDouble())
                    lj.put("ishDx", l.innerShadow.offsetX.toDouble())
                    lj.put("ishDy", l.innerShadow.offsetY.toDouble())
                    lj.put("ishGlow", l.innerShadow.outerGlow)
                    lj.put("ishOp", l.innerShadow.opacity)
                    lj.put("ishIsGrad", l.innerShadow.isGradient)
                    lj.put("ishGrad", gradToJson(l.innerShadow.gradient))
                    lj.put("ishSpread", l.innerShadow.spread)
                    lj.put("emEn", l.emboss.enabled)
                    lj.put("emAng", l.emboss.lightAngle)
                    lj.put("emInt", l.emboss.intensity)
                    lj.put("emAmb", l.emboss.ambient)
                    lj.put("emHard", l.emboss.hardness)
                    lj.put("emBev", l.emboss.bevel)
                    lj.put("emSim", l.emboss.simulateLighting)
                    lj.put("bgEn", l.background.enabled)
                    lj.put("bgFillType", l.background.fillType.name)
                    lj.put("bgCol", l.background.color)
                    lj.put("bgGrad", gradToJson(l.background.gradient))
                    lj.put("bgRad", l.background.radius.toDouble())
                    lj.put("bgPadL", l.background.padLeft.toDouble())
                    lj.put("bgPadR", l.background.padRight.toDouble())
                    lj.put("bgPadT", l.background.padTop.toDouble())
                    lj.put("bgPadB", l.background.padBottom.toDouble())
                    lj.put("bgSize", l.background.size)
                    lj.put("tdEn", l.threeD.enabled)
                    lj.put("tdView", l.threeD.viewMode.name)
                    lj.put("tdDepth", l.threeD.depth)
                    lj.put("tdAngle", l.threeD.angle)
                    lj.put("tdDarken", l.threeD.darken)
                    lj.put("tdAuto", l.threeD.colorAuto)
                    lj.put("tdFillType", l.threeD.fillType.name)
                    lj.put("tdColor", l.threeD.color)
                    lj.put("tdGrad", gradToJson(l.threeD.gradient))
                    lj.put("tdSim", l.threeD.simulateLighting)
                    lj.put("tdLAng", l.threeD.lightAngle)
                    lj.put("tdLInt", l.threeD.lightIntensity)
                    lj.put("tdSh", threeDShadowToJson(l.threeDShadow))
                    lj.put("rfEn", l.reflection.enabled)
                    lj.put("rfOff", l.reflection.offset.toDouble())
                    lj.put("rfOp", l.reflection.opacity)
                    lj.put("rfStr", l.reflection.stretch)
                    lj.put("rfGrad", l.reflection.gradient)
                    lj.put("rfRev", l.reflection.gradientReverse)
                    lj.put("mEn", l.maskEnabled)
                    lj.put("mInv", l.maskInvert)
                    lj.put("mPts", pointsToJson(l.maskPoints))
                    lj.put("pEn", l.perspectiveEnabled)
                    lj.put("pPts", pointsToJson(l.perspectivePoints))
                }
                is ShapeLayer -> {
                    lj.put("kind", "shape")
                    lj.put("shape", l.shapeLabel.name)
                    lj.put("cr", l.cornerRadius)
                    l.cornerRadii?.let { radii -> lj.put("crList", floatsToJson(radii)) }
                    lj.put("crEn", boolsToJson(l.cornerEnabled))
                    lj.put("crLock", l.cornerLocked)
                    lj.put("fillType", l.fillType.name)
                    lj.put("colEn", l.colorEnabled)
                    lj.put("color", l.color)
                    lj.put("grad", gradToJson(l.gradient))
                    lj.put("tex", l.textureUri ?: "")
                    lj.put("fillOp", l.fillOpacity)
                    putStrokeToJson(lj, l.stroke)
                    lj.put("shEn", l.shadow.enabled)
                    lj.put("shCol", l.shadow.color)
                    lj.put("shBlur", l.shadow.blur.toDouble())
                    lj.put("shDx", l.shadow.offsetX.toDouble())
                    lj.put("shDy", l.shadow.offsetY.toDouble())
                    lj.put("shGlow", l.shadow.outerGlow)
                    lj.put("shOp", l.shadow.opacity)
                    lj.put("shIsGrad", l.shadow.isGradient)
                    lj.put("shGrad", gradToJson(l.shadow.gradient))
                    lj.put("shSpread", l.shadow.spread)
                    lj.put("ishEn", l.innerShadow.enabled)
                    lj.put("ishCol", l.innerShadow.color)
                    lj.put("ishBlur", l.innerShadow.blur.toDouble())
                    lj.put("ishDx", l.innerShadow.offsetX.toDouble())
                    lj.put("ishDy", l.innerShadow.offsetY.toDouble())
                    lj.put("ishGlow", l.innerShadow.outerGlow)
                    lj.put("ishOp", l.innerShadow.opacity)
                    lj.put("ishIsGrad", l.innerShadow.isGradient)
                    lj.put("ishGrad", gradToJson(l.innerShadow.gradient))
                    lj.put("ishSpread", l.innerShadow.spread)
                    lj.put("emEn", l.emboss.enabled)
                    lj.put("emAng", l.emboss.lightAngle)
                    lj.put("emInt", l.emboss.intensity)
                    lj.put("emAmb", l.emboss.ambient)
                    lj.put("emHard", l.emboss.hardness)
                    lj.put("emBev", l.emboss.bevel)
                    lj.put("emSim", l.emboss.simulateLighting)
                    lj.put("tdEn", l.threeD.enabled)
                    lj.put("tdView", l.threeD.viewMode.name)
                    lj.put("tdDepth", l.threeD.depth)
                    lj.put("tdAngle", l.threeD.angle)
                    lj.put("tdDarken", l.threeD.darken)
                    lj.put("tdAuto", l.threeD.colorAuto)
                    lj.put("tdFillType", l.threeD.fillType.name)
                    lj.put("tdColor", l.threeD.color)
                    lj.put("tdGrad", gradToJson(l.threeD.gradient))
                    lj.put("tdSim", l.threeD.simulateLighting)
                    lj.put("tdLAng", l.threeD.lightAngle)
                    lj.put("tdLInt", l.threeD.lightIntensity)
                    lj.put("tdSh", threeDShadowToJson(l.threeDShadow))
                    lj.put("mEn", l.maskEnabled)
                    lj.put("mInv", l.maskInvert)
                    lj.put("mPts", pointsToJson(l.maskPoints))
                    lj.put("pEn", l.perspectiveEnabled)
                    lj.put("pPts", pointsToJson(l.perspectivePoints))
                    l.customVectorPath?.let { cvp ->
                        lj.put("cvp", cvp.commands)
                        lj.put("cvpEo", cvp.fillEvenOdd)
                    }
                }
                is BezierLayer -> {
                    lj.put("kind", "bezier")
                    lj.put("closed", l.closed)
                    lj.put("fillEn", l.fillEnabled)
                    lj.put("fillType", l.fillType.name)
                    lj.put("color", l.color)
                    lj.put("grad", gradToJson(l.gradient))
                    putStrokeToJson(lj, l.stroke)
                    lj.put("shEn", l.shadow.enabled)
                    lj.put("shCol", l.shadow.color)
                    lj.put("shBlur", l.shadow.blur.toDouble())
                    lj.put("shDx", l.shadow.offsetX.toDouble())
                    lj.put("shDy", l.shadow.offsetY.toDouble())
                    lj.put("shGlow", l.shadow.outerGlow)
                    lj.put("shOp", l.shadow.opacity)
                    lj.put("shIsGrad", l.shadow.isGradient)
                    lj.put("shGrad", gradToJson(l.shadow.gradient))
                    lj.put("shSpread", l.shadow.spread)
                    val ancArr = JSONArray()
                    for (a in l.anchors) {
                        ancArr.put(JSONObject().apply {
                            put("x", a.x.toDouble()); put("y", a.y.toDouble())
                            put("ix", a.ctrlInX.toDouble()); put("iy", a.ctrlInY.toDouble())
                            put("ox", a.ctrlOutX.toDouble()); put("oy", a.ctrlOutY.toDouble())
                        })
                    }
                    lj.put("anchors", ancArr)
                }
                is ArrowLayer -> {
                    lj.put("kind", "arrow")
                    lj.put("start", l.startStyle.name)
                    lj.put("end", l.endStyle.name)
                    lj.put("head", l.headSize.toDouble())
                    lj.put("stem", l.stemWidth.toDouble())
                    lj.put("fillType", l.fillType.name)
                    lj.put("color", l.color)
                    lj.put("grad", gradToJson(l.gradient))
                    putStrokeToJson(lj, l.stroke)
                    lj.put("shEn", l.shadow.enabled)
                    lj.put("shCol", l.shadow.color)
                    lj.put("shBlur", l.shadow.blur.toDouble())
                    lj.put("shDx", l.shadow.offsetX.toDouble())
                    lj.put("shDy", l.shadow.offsetY.toDouble())
                    lj.put("shGlow", l.shadow.outerGlow)
                    lj.put("shOp", l.shadow.opacity)
                    lj.put("shIsGrad", l.shadow.isGradient)
                    lj.put("shGrad", gradToJson(l.shadow.gradient))
                    lj.put("shSpread", l.shadow.spread)
                }
                is ImageLayer -> {
                    lj.put("kind", "image")
                    lj.put("uri", l.uriString)
                    lj.put("flipH", l.flipH)
                    lj.put("flipV", l.flipV)
                    lj.put("circ", l.circularCrop)
                    lj.put("crList", floatsToJson(l.cornerRadii))
                    lj.put("crEn", boolsToJson(l.cornerEnabled))
                    lj.put("crLock", l.cornerLocked)
                    lj.put("coEn", l.colorOverlayEnabled)
                    lj.put("coFillType", l.colorOverlayFillType.name)
                    lj.put("coCol", l.colorOverlay)
                    lj.put("coGrad", gradToJson(l.colorOverlayGradient))
                    lj.put("rcEn", l.removeColorEnabled)
                    lj.put("rcTarget", l.removeColorTarget)
                    lj.put("rcTol", l.removeColorTolerance)
                    lj.put("rcSmooth", l.removeColorSmoothEdges)
                    if (l.removeColorAdditional.isNotEmpty()) {
                        lj.put("rcExtraCols", intsToJson(l.removeColorAdditional))
                    }
                    lj.put("br", l.brightness)
                    lj.put("ct", l.contrast)
                    lj.put("sa", l.saturation)
                    lj.put("hu", l.hue)
                    putStrokeToJson(lj, l.stroke)
                    lj.put("shEn", l.shadow.enabled)
                    lj.put("shCol", l.shadow.color)
                    lj.put("shBlur", l.shadow.blur.toDouble())
                    lj.put("shDx", l.shadow.offsetX.toDouble())
                    lj.put("shDy", l.shadow.offsetY.toDouble())
                    lj.put("shGlow", l.shadow.outerGlow)
                    lj.put("shOp", l.shadow.opacity)
                    lj.put("shIsGrad", l.shadow.isGradient)
                    lj.put("shGrad", gradToJson(l.shadow.gradient))
                    lj.put("shSpread", l.shadow.spread)
                    lj.put("ishEn", l.innerShadow.enabled)
                    lj.put("ishCol", l.innerShadow.color)
                    lj.put("ishBlur", l.innerShadow.blur.toDouble())
                    lj.put("ishDx", l.innerShadow.offsetX.toDouble())
                    lj.put("ishDy", l.innerShadow.offsetY.toDouble())
                    lj.put("ishGlow", l.innerShadow.outerGlow)
                    lj.put("ishOp", l.innerShadow.opacity)
                    lj.put("ishIsGrad", l.innerShadow.isGradient)
                    lj.put("ishGrad", gradToJson(l.innerShadow.gradient))
                    lj.put("ishSpread", l.innerShadow.spread)
                    lj.put("blur", blurToJson(l.blur))
                    lj.put("emEn", l.emboss.enabled)
                    lj.put("emAng", l.emboss.lightAngle)
                    lj.put("emInt", l.emboss.intensity)
                    lj.put("emAmb", l.emboss.ambient)
                    lj.put("emHard", l.emboss.hardness)
                    lj.put("emBev", l.emboss.bevel)
                    lj.put("emSim", l.emboss.simulateLighting)
                    lj.put("tdEn", l.threeD.enabled)
                    lj.put("tdView", l.threeD.viewMode.name)
                    lj.put("tdDepth", l.threeD.depth)
                    lj.put("tdAngle", l.threeD.angle)
                    lj.put("tdDarken", l.threeD.darken)
                    lj.put("tdAuto", l.threeD.colorAuto)
                    lj.put("tdFillType", l.threeD.fillType.name)
                    lj.put("tdColor", l.threeD.color)
                    lj.put("tdGrad", gradToJson(l.threeD.gradient))
                    lj.put("tdSim", l.threeD.simulateLighting)
                    lj.put("tdLAng", l.threeD.lightAngle)
                    lj.put("tdLInt", l.threeD.lightIntensity)
                    lj.put("tdSh", threeDShadowToJson(l.threeDShadow))
                    lj.put("rfEn", l.reflection.enabled)
                    lj.put("rfOff", l.reflection.offset.toDouble())
                    lj.put("rfOp", l.reflection.opacity)
                    lj.put("rfStr", l.reflection.stretch)
                    lj.put("rfGrad", l.reflection.gradient)
                    lj.put("rfRev", l.reflection.gradientReverse)
                    lj.put("erStrokes", strokesToJson(l.eraserStrokes))
                    lj.put("mEn", l.maskEnabled)
                    lj.put("mInv", l.maskInvert)
                    lj.put("mPts", pointsToJson(l.maskPoints))
                    lj.put("pEn", l.perspectiveEnabled)
                    lj.put("pPts", pointsToJson(l.perspectivePoints))
                }
                is DrawingLayer -> {
                    lj.put("kind", "drawing")
                    lj.put("srcW", l.sourceWidth.toDouble())
                    lj.put("srcH", l.sourceHeight.toDouble())
                    lj.put("strokes", strokesToJson(l.strokes))
                    lj.put("shEn", l.shadow.enabled)
                    lj.put("shCol", l.shadow.color)
                    lj.put("shBlur", l.shadow.blur.toDouble())
                    lj.put("shDx", l.shadow.offsetX.toDouble())
                    lj.put("shDy", l.shadow.offsetY.toDouble())
                    lj.put("shGlow", l.shadow.outerGlow)
                    lj.put("shOp", l.shadow.opacity)
                    lj.put("shIsGrad", l.shadow.isGradient)
                    lj.put("shGrad", gradToJson(l.shadow.gradient))
                    lj.put("shSpread", l.shadow.spread)
                }
            }
            arr.put(lj)
        }
        obj.put("layers", arr)
        return obj
    }

    companion object {
        private fun pointsToJson(pts: List<DrawPoint>): JSONArray {
            val arr = JSONArray()
            for (pt in pts) {
                arr.put(JSONObject().apply {
                    put("x", pt.x.toDouble())
                    put("y", pt.y.toDouble())
                })
            }
            return arr
        }

        private fun jsonToPoints(arr: JSONArray?): List<DrawPoint> {
            if (arr == null) return emptyList()
            val out = mutableListOf<DrawPoint>()
            for (i in 0 until arr.length()) {
                val p = arr.getJSONObject(i)
                out.add(DrawPoint(p.optDouble("x", 0.0).toFloat(), p.optDouble("y", 0.0).toFloat()))
            }
            return out
        }

        private fun strokesToJson(strokes: List<DrawingStroke>): JSONArray {
            val strokesArr = JSONArray()
            for (st in strokes) {
                val sj = JSONObject()
                sj.put("col", st.color)
                sj.put("w", st.width.toDouble())
                sj.put("bl", st.blur.toDouble())
                sj.put("da", st.dashed)
                sj.put("ne", st.neon)
                sj.put("fi", st.fill)
                sj.put("er", st.eraser)
                sj.put("pr", st.presetId)
                sj.put("hd", st.hardness)
                sj.put("op", st.opacity)
                sj.put("fl", st.flow)
                sj.put("sd", st.seed)
                sj.put("pts", pointsToJson(st.points))
                strokesArr.put(sj)
            }
            return strokesArr
        }

        private fun jsonToStrokes(strokesArr: JSONArray?): List<DrawingStroke> {
            if (strokesArr == null) return emptyList()
            val strokes = mutableListOf<DrawingStroke>()
            for (sIdx in 0 until strokesArr.length()) {
                val sj = strokesArr.getJSONObject(sIdx)
                strokes.add(
                    DrawingStroke(
                        points = jsonToPoints(sj.optJSONArray("pts")),
                        color = sj.optInt("col", Color.BLACK),
                        width = sj.optDouble("w", 12.0).toFloat(),
                        blur = sj.optDouble("bl", 0.0).toFloat(),
                        dashed = sj.optBoolean("da", false),
                        neon = sj.optBoolean("ne", false),
                        fill = sj.optBoolean("fi", false),
                        eraser = sj.optBoolean("er", false),
                        presetId = sj.optString("pr", "legacy").ifEmpty { "legacy" },
                        hardness = sj.optInt("hd", 100),
                        opacity = sj.optInt("op", 100),
                        flow = sj.optInt("fl", 100),
                        seed = sj.optInt("sd", 1)
                    )
                )
            }
            return strokes
        }

        private fun defaultPerspective(): List<DrawPoint> = listOf(
            DrawPoint(0f, 0f), DrawPoint(1f, 0f), DrawPoint(1f, 1f), DrawPoint(0f, 1f)
        )

        private fun floatsToJson(vals: List<Float>): JSONArray = JSONArray().apply {
            for (v in vals) put(v.toDouble())
        }

        private fun jsonToFloats(arr: JSONArray?, expectedSize: Int): List<Float>? {
            if (arr == null || arr.length() < expectedSize) return null
            return List(expectedSize) { i -> arr.optDouble(i, 0.0).toFloat() }
        }

        private fun boolsToJson(vals: List<Boolean>): JSONArray = JSONArray().apply {
            for (v in vals) put(v)
        }

        private fun jsonToBools(arr: JSONArray?, expectedSize: Int): List<Boolean> {
            if (arr == null || arr.length() < expectedSize) return List(expectedSize) { true }
            return List(expectedSize) { i -> arr.optBoolean(i, true) }
        }

        private fun intsToJson(vals: List<Int>): JSONArray = JSONArray().apply {
            for (v in vals) put(v)
        }

        private fun jsonToInts(arr: JSONArray?): List<Int> {
            if (arr == null || arr.length() == 0) return emptyList()
            return List(arr.length()) { i -> arr.optInt(i, Color.WHITE) }
        }

        internal fun gradToJson(g: GradientFill): JSONObject {
            val j = JSONObject()
            j.put("type", g.type.name)
            j.put("angle", g.angle.toDouble())
            g.startX?.let { j.put("sx", it.toDouble()) }
            g.startY?.let { j.put("sy", it.toDouble()) }
            g.endX?.let { j.put("ex", it.toDouble()) }
            g.endY?.let { j.put("ey", it.toDouble()) }
            val s = JSONArray()
            for (st in g.stops) {
                s.put(JSONObject().apply {
                    put("o", st.offset.toDouble())
                    put("c", st.color)
                })
            }
            j.put("stops", s)
            return j
        }

        internal fun jsonToGrad(j: JSONObject?): GradientFill {
            if (j == null) return GradientFill()
            val t = runCatching { GradientDirection.valueOf(j.optString("type", "LINEAR_V")) }.getOrDefault(GradientDirection.LINEAR_V)
            val ang = j.optDouble("angle", 180.0).toFloat()
            val sx = if (j.has("sx")) j.optDouble("sx").toFloat() else null
            val sy = if (j.has("sy")) j.optDouble("sy").toFloat() else null
            val ex = if (j.has("ex")) j.optDouble("ex").toFloat() else null
            val ey = if (j.has("ey")) j.optDouble("ey").toFloat() else null
            val stopsArr = j.optJSONArray("stops")
            val stops = mutableListOf<GradientStop>()
            if (stopsArr != null) {
                for (i in 0 until stopsArr.length()) {
                    val sj = stopsArr.getJSONObject(i)
                    stops.add(GradientStop(sj.optDouble("o", 0.0).toFloat(), sj.optInt("c", Color.BLACK)))
                }
            }
            return GradientFill(t, ang, if (stops.size >= 2) stops else GradientFill().stops, sx, sy, ex, ey)
        }

        internal fun blurToJson(b: BlurConfig): JSONObject = JSONObject().apply {
            put("en", b.enabled)
            put("mode", b.mode.name)
            put("rad", b.radius)
            put("int", b.intensity)
            put("cx", b.centerX.toDouble())
            put("cy", b.centerY.toDouble())
        }

        internal fun jsonToBlur(j: JSONObject?): BlurConfig {
            if (j == null) return BlurConfig()
            val mode = runCatching { BlurMode.valueOf(j.optString("mode", BlurMode.NORMAL.name)) }.getOrDefault(BlurMode.NORMAL)
            return BlurConfig(
                enabled = j.optBoolean("en", false),
                mode = mode,
                radius = j.optInt("rad", 12).coerceIn(0, 100),
                intensity = j.optInt("int", 80).coerceIn(10, 100),
                centerX = j.optDouble("cx", 0.5).toFloat().coerceIn(0.05f, 0.95f),
                centerY = j.optDouble("cy", 0.5).toFloat().coerceIn(0.05f, 0.95f)
            )
        }

        internal fun threeDShadowToJson(s: ThreeDShadowConfig): JSONObject = JSONObject().apply {
            put("en", s.enabled)
            put("op", s.opacity)
            put("exp", s.expand)
            put("bl", s.blur.toDouble())
            put("hard", s.hardness)
            put("dx", s.offsetX.toDouble())
            put("dy", s.offsetY.toDouble())
            put("isGrad", s.isGradient)
            put("col", s.color)
            put("grad", gradToJson(s.gradient))
            put("preset", s.preset.name)
            put("str", s.stretch)
            put("cAuto", s.colorAuto)
        }

        internal fun jsonToThreeDShadow(j: JSONObject?): ThreeDShadowConfig {
            if (j == null) return ThreeDShadowConfig()
            val defGrad = ThreeDShadowConfig().gradient
            val rawPreset = j.optString("preset", ThreeDShadowPreset.ATTACHED.name)
            val preset = if (rawPreset == "FLOATING") {
                ThreeDShadowPreset.ATTACHED
            } else {
                runCatching { ThreeDShadowPreset.valueOf(rawPreset) }.getOrDefault(ThreeDShadowPreset.ATTACHED)
            }
            val hasExplicitColor = j.has("col") || j.optBoolean("isGrad", false)
            val colorAuto = if (j.has("cAuto")) {
                j.optBoolean("cAuto", !hasExplicitColor)
            } else {
                !hasExplicitColor
            }
            return ThreeDShadowConfig(
                enabled = j.optBoolean("en", false),
                opacity = j.optInt("op", 70).coerceIn(0, 100),
                expand = j.optInt("exp", 25).coerceIn(0, 100),
                blur = j.optDouble("bl", 16.0).toFloat().coerceIn(0f, 60f),
                hardness = j.optInt("hard", 65).coerceIn(0, 100),
                offsetX = j.optDouble("dx", 0.0).toFloat().coerceIn(-160f, 160f),
                offsetY = j.optDouble("dy", 14.0).toFloat().coerceIn(-120f, 140f),
                isGradient = j.optBoolean("isGrad", false),
                color = j.optInt("col", Color.argb(180, 0, 0, 0)),
                gradient = if (j.has("grad")) jsonToGrad(j.optJSONObject("grad")) else defGrad,
                preset = preset,
                stretch = j.optInt("str", 100).coerceIn(25, 250),
                colorAuto = colorAuto
            )
        }

        internal fun parseReflectionFromJson(lj: JSONObject): ReflectionConfig = ReflectionConfig(
            enabled = lj.optBoolean("rfEn", false),
            offset = lj.optDouble("rfOff", 0.0).toFloat(),
            opacity = lj.optInt("rfOp", 55).coerceIn(0, 100),
            stretch = lj.optInt("rfStr", 100).coerceIn(10, 200),
            gradient = lj.optInt("rfGrad", 75).coerceIn(0, 100),
            gradientReverse = lj.optBoolean("rfRev", false)
        )

        private fun parseShadowFromJson(lj: JSONObject, defaultColor: Int = Color.BLACK): ShadowConfig {
            val defGrad = ShadowConfig().gradient
            return ShadowConfig(
                enabled = lj.optBoolean("shEn", false),
                color = lj.optInt("shCol", defaultColor),
                blur = lj.optDouble("shBlur", 12.0).toFloat(),
                offsetX = lj.optDouble("shDx", 0.0).toFloat(),
                offsetY = lj.optDouble("shDy", 6.0).toFloat(),
                outerGlow = lj.optBoolean("shGlow", false),
                opacity = lj.optInt("shOp", 100).coerceIn(0, 100),
                isGradient = lj.optBoolean("shIsGrad", false),
                gradient = if (lj.has("shGrad")) jsonToGrad(lj.optJSONObject("shGrad")) else defGrad,
                spread = lj.optInt("shSpread", 0).coerceIn(0, 50)
            )
        }

        private fun parseInnerShadowFromJson(lj: JSONObject): ShadowConfig {
            val defGrad = ShadowConfig().gradient
            return ShadowConfig(
                enabled = lj.optBoolean("ishEn", false),
                color = lj.optInt("ishCol", Color.BLACK),
                blur = lj.optDouble("ishBlur", 8.0).toFloat(),
                offsetX = lj.optDouble("ishDx", 3.0).toFloat(),
                offsetY = lj.optDouble("ishDy", 3.0).toFloat(),
                outerGlow = lj.optBoolean("ishGlow", false),
                opacity = lj.optInt("ishOp", 100).coerceIn(0, 100),
                isGradient = lj.optBoolean("ishIsGrad", false),
                gradient = if (lj.has("ishGrad")) jsonToGrad(lj.optJSONObject("ishGrad")) else defGrad,
                spread = lj.optInt("ishSpread", 0).coerceIn(0, 50)
            )
        }

        private fun putStrokeToJson(lj: JSONObject, st: StrokeConfig) {
            lj.put("stEn", st.enabled)
            lj.put("stCol", st.color)
            lj.put("stW", st.width.toDouble())
            lj.put("stOp", st.opacity)
            lj.put("stFill", st.fillType.name)
            lj.put("stGrad", gradToJson(st.gradient))
            lj.put("stBlur", st.blurRadius.toDouble())
            lj.put("stJoin", st.joinStyle)
        }

        private fun parseStrokeFromJson(
            lj: JSONObject,
            defaultEnabled: Boolean = false,
            defaultColor: Int = Color.BLACK,
            defaultWidth: Double = 6.0
        ): StrokeConfig {
            val fillType = runCatching {
                FillType.valueOf(lj.optString("stFill", FillType.COLOR.name))
            }.getOrDefault(FillType.COLOR)
            val grad = if (lj.has("stGrad")) jsonToGrad(lj.optJSONObject("stGrad")) else GradientFill()
            return StrokeConfig(
                enabled = lj.optBoolean("stEn", defaultEnabled),
                color = lj.optInt("stCol", defaultColor),
                width = lj.optDouble("stW", defaultWidth).toFloat().coerceIn(0f, 200f),
                opacity = lj.optInt("stOp", 100).coerceIn(0, 100),
                fillType = fillType,
                gradient = grad,
                blurRadius = lj.optDouble("stBlur", 0.0).toFloat().coerceIn(0f, 50f),
                joinStyle = lj.optInt("stJoin", 0).coerceIn(0, 2)
            )
        }

        private fun putBackgroundToJson(obj: JSONObject, background: BackgroundState) {
            obj.put("bgType", background.type.name)
            obj.put("bgColor", background.color)
            obj.put("bgImageUri", background.imageUri ?: "")
            obj.put("bgRot", background.imageRotation)
            obj.put("bgFlipH", background.flipH)
            obj.put("bgFlipV", background.flipV)
            obj.put("bgCircular", background.circular)
            obj.put("bgCrList", floatsToJson(background.cornerRadii))
            obj.put("bgCrEn", boolsToJson(background.cornerEnabled))
            obj.put("bgCrLock", background.cornerLocked)
            obj.put("bgGrad", gradToJson(background.gradient))
            obj.put("bgBlur", blurToJson(background.blur))
        }

        private fun parseBackgroundFromJson(obj: JSONObject): BackgroundState {
            val bgType = runCatching { BackgroundType.valueOf(obj.optString("bgType", "GRADIENT")) }.getOrDefault(BackgroundType.GRADIENT)
            return BackgroundState(
                type = bgType,
                color = obj.optInt("bgColor", Color.GRAY),
                gradient = jsonToGrad(obj.optJSONObject("bgGrad")),
                imageUri = obj.optString("bgImageUri").ifEmpty { null },
                imageRotation = obj.optInt("bgRot", 0),
                flipH = obj.optBoolean("bgFlipH", false),
                flipV = obj.optBoolean("bgFlipV", false),
                circular = obj.optBoolean("bgCircular", false),
                cornerRadii = jsonToFloats(obj.optJSONArray("bgCrList"), 4) ?: listOf(0f, 0f, 0f, 0f),
                cornerEnabled = jsonToBools(obj.optJSONArray("bgCrEn"), 4),
                cornerLocked = obj.optBoolean("bgCrLock", true),
                blur = jsonToBlur(obj.optJSONObject("bgBlur"))
            )
        }

        fun fromJson(obj: JSONObject): ProjectState {
            val bg = parseBackgroundFromJson(obj)
            val artboardsArr = obj.optJSONArray("artboards")
            val parsedArtboards = if (artboardsArr != null && artboardsArr.length() > 0) {
                val list = ArrayList<ArtboardState>(artboardsArr.length())
                for (i in 0 until artboardsArr.length()) {
                    val aj = artboardsArr.optJSONObject(i) ?: continue
                    list.add(
                        ArtboardState(
                            id = aj.optString("id", "ab_$i").ifBlank { "ab_$i" },
                            name = aj.optString("name", "Artboard ${i + 1}").ifBlank { "Artboard ${i + 1}" },
                            x = aj.optDouble("x", 0.0).toFloat(),
                            y = aj.optDouble("y", 0.0).toFloat(),
                            width = aj.optInt("w", 1280).coerceIn(64, 8192),
                            height = aj.optInt("h", 1280).coerceIn(64, 8192),
                            background = parseBackgroundFromJson(aj)
                        )
                    )
                }
                list
            } else emptyList()
            val parsedActiveAbId = obj.optString("activeAbId", parsedArtboards.firstOrNull()?.id ?: "ab_main")
                .ifBlank { parsedArtboards.firstOrNull()?.id ?: "ab_main" }
            val fxJ = obj.optJSONObject("effects")
            val fx = if (fxJ != null) EffectsState(
                vignetteEnabled = fxJ.optBoolean("vEn", false),
                vignetteColor = fxJ.optInt("vCol", Color.BLACK),
                vignetteAlpha = fxJ.optInt("vAlp", 110),
                noiseEnabled = fxJ.optBoolean("nEn", false),
                noiseAlpha = fxJ.optInt("nAlp", 50),
                noiseScale = fxJ.optInt("nScl", 7),
                stripesEnabled = fxJ.optBoolean("sEn", false),
                stripesAlpha = fxJ.optInt("sAlp", 90),
                stripesRepeat = fxJ.optInt("sRep", 10),
                brightness = fxJ.optInt("br", 0),
                contrast = fxJ.optInt("co", 0),
                hue = fxJ.optInt("hu", 0),
                saturation = fxJ.optInt("sa", 0)
            ) else EffectsState()

            val groupsArr = obj.optJSONArray("layerGroups")
            val parsedGroups = if (groupsArr != null && groupsArr.length() > 0) {
                val list = ArrayList<LayerGroup>(groupsArr.length())
                for (gi in 0 until groupsArr.length()) {
                    val gj = groupsArr.optJSONObject(gi) ?: continue
                    val gid = gj.optString("id")
                    if (gid.isBlank()) continue
                    list.add(
                        LayerGroup(
                            id = gid,
                            name = gj.optString("name", "Group").ifBlank { "Group" },
                            parentGroupId = gj.optString("parent").ifEmpty { null },
                            expanded = gj.optBoolean("exp", true),
                            hidden = gj.optBoolean("hid", false),
                            locked = gj.optBoolean("lock", false),
                            kind = runCatching {
                                LayerContainerKind.valueOf(gj.optString("kind", LayerContainerKind.FOLDER.name))
                            }.getOrDefault(LayerContainerKind.FOLDER)
                        )
                    )
                }
                list
            } else emptyList()

            val layers = mutableListOf<CanvasLayer>()
            val arr = obj.optJSONArray("layers") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val lj = arr.getJSONObject(i)
                val id = lj.optString("id", "layer_$i")
                val name = lj.optString("name", "Layer")
                val x = lj.optDouble("x", 640.0).toFloat()
                val y = lj.optDouble("y", 640.0).toFloat()
                val w = lj.optDouble("w", 320.0).toFloat()
                val h = lj.optDouble("h", 320.0).toFloat()
                val rot = lj.optDouble("rot", 0.0).toFloat()
                val rotX = lj.optDouble("rotX", 0.0).toFloat()
                val rotY = lj.optDouble("rotY", 0.0).toFloat()
                val op = lj.optInt("op", 100)
                val locked = lj.optBoolean("locked", false)
                val hidden = lj.optBoolean("hidden", false)
                val groupId = lj.optString("gid").ifEmpty { null }

                when (lj.optString("kind")) {
                    "text" -> {
                        val pPts = jsonToPoints(lj.optJSONArray("pPts"))
                        layers.add(
                            TextLayer(
                                id = id, name = name, x = x, y = y, width = w, height = h,
                                rotation = rot, rotX = rotX, rotY = rotY, opacity = op, locked = locked, hidden = hidden, groupId = groupId,
                                text = lj.optString("text", "New Text"),
                                fontName = lj.optString("font", "Sans Regular"),
                                fontSize = lj.optDouble("size", 96.0).toFloat(),
                                bold = lj.optBoolean("bold", false),
                                italic = lj.optBoolean("italic", false),
                                underline = lj.optBoolean("under", false),
                                strikethrough = lj.optBoolean("strike", false),
                                align = lj.optInt("align", 1),
                                letterSpacing = lj.optDouble("lSpace", 0.0).toFloat(),
                                lineSpacing = lj.optDouble("lineSpace", 1.15).toFloat(),
                                curve = lj.optInt("curve", 0),
                                paddingLeft = lj.optDouble("padL", 12.0).toFloat(),
                                paddingRight = lj.optDouble("padR", 12.0).toFloat(),
                                fillType = runCatching { FillType.valueOf(lj.optString("fillType", "COLOR")) }.getOrDefault(FillType.COLOR),
                                colorEnabled = if (lj.has("colEn")) {
                                    lj.optBoolean("colEn", false)
                                } else {
                                    lj.optInt("color", Color.WHITE) != Color.WHITE ||
                                        lj.optString("fillType", "COLOR") == FillType.GRADIENT.name
                                },
                                color = lj.optInt("color", Color.WHITE),
                                gradient = jsonToGrad(lj.optJSONObject("grad")),
                                textureUri = lj.optString("tex").ifEmpty { null },
                                stroke = parseStrokeFromJson(lj),
                                shadow = parseShadowFromJson(lj, Color.argb(120, 0, 0, 0)),
                                innerShadow = parseInnerShadowFromJson(lj),
                                emboss = EmbossConfig(
                                    enabled = lj.optBoolean("emEn", false),
                                    lightAngle = lj.optInt("emAng", 45),
                                    intensity = lj.optInt("emInt", 55),
                                    ambient = lj.optInt("emAmb", 40),
                                    hardness = lj.optInt("emHard", 55),
                                    bevel = lj.optInt("emBev", 22),
                                    simulateLighting = lj.optBoolean("emSim", true)
                                ),
                                background = TextBackgroundConfig(
                                    enabled = lj.optBoolean("bgEn", false),
                                    fillType = runCatching { FillType.valueOf(lj.optString("bgFillType", "COLOR")) }.getOrDefault(FillType.COLOR),
                                    color = lj.optInt("bgCol", Color.parseColor("#0079FF")),
                                    gradient = jsonToGrad(lj.optJSONObject("bgGrad")),
                                    padLeft = lj.optDouble("bgPadL", 24.0).toFloat(),
                                    padRight = lj.optDouble("bgPadR", 24.0).toFloat(),
                                    padTop = lj.optDouble("bgPadT", 12.0).toFloat(),
                                    padBottom = lj.optDouble("bgPadB", 12.0).toFloat(),
                                    radius = lj.optDouble("bgRad", 14.0).toFloat(),
                                    size = lj.optInt("bgSize", 100).coerceIn(0, 300)
                                ),
                                threeD = ThreeDConfig(
                                    enabled = lj.optBoolean("tdEn", false),
                                    viewMode = runCatching { ThreeDViewMode.valueOf(lj.optString("tdView", ThreeDViewMode.PERSPECTIVE.name)) }.getOrDefault(ThreeDViewMode.PERSPECTIVE),
                                    depth = lj.optInt("tdDepth", 14),
                                    darken = lj.optInt("tdDarken", 45),
                                    angle = lj.optInt("tdAngle", 135),
                                    colorAuto = lj.optBoolean("tdAuto", true),
                                    fillType = runCatching { FillType.valueOf(lj.optString("tdFillType", FillType.COLOR.name)) }.getOrDefault(FillType.COLOR),
                                    color = lj.optInt("tdColor", Color.DKGRAY),
                                    gradient = if (lj.has("tdGrad")) jsonToGrad(lj.optJSONObject("tdGrad")) else GradientFill(),
                                    simulateLighting = lj.optBoolean("tdSim", false),
                                    lightAngle = lj.optInt("tdLAng", 45),
                                    lightIntensity = lj.optInt("tdLInt", 60)
                                ),
                                threeDShadow = jsonToThreeDShadow(lj.optJSONObject("tdSh")),
                                reflection = parseReflectionFromJson(lj),
                                maskEnabled = lj.optBoolean("mEn", false),
                                maskInvert = lj.optBoolean("mInv", false),
                                maskPoints = jsonToPoints(lj.optJSONArray("mPts")),
                                perspectiveEnabled = lj.optBoolean("pEn", false),
                                perspectivePoints = if (pPts.size == 4) pPts else defaultPerspective()
                            )
                        )
                    }
                    "shape" -> {
                        val pPts = jsonToPoints(lj.optJSONArray("pPts"))
                        layers.add(
                            ShapeLayer(
                                id = id, name = name, x = x, y = y, width = w, height = h,
                                rotation = rot, rotX = rotX, rotY = rotY, opacity = op, locked = locked, hidden = hidden, groupId = groupId,
                                shapeLabel = runCatching { BoundedShapeLabel.valueOf(lj.optString("shape", "RECT")) }.getOrDefault(BoundedShapeLabel.RECT),
                                cornerRadius = lj.optInt("cr", 0),
                                cornerRadii = jsonToFloats(lj.optJSONArray("crList"), 4),
                                cornerEnabled = jsonToBools(lj.optJSONArray("crEn"), 4),
                                cornerLocked = lj.optBoolean("crLock", true),
                                fillType = runCatching { FillType.valueOf(lj.optString("fillType", "COLOR")) }.getOrDefault(FillType.COLOR),
                                colorEnabled = if (lj.has("colEn")) {
                                    lj.optBoolean("colEn", false)
                                } else {
                                    lj.optInt("color", Color.WHITE) != Color.WHITE ||
                                        lj.optString("fillType", "COLOR") == FillType.GRADIENT.name
                                },
                                color = lj.optInt("color", Color.WHITE),
                                gradient = jsonToGrad(lj.optJSONObject("grad")),
                                textureUri = lj.optString("tex").ifEmpty { null },
                                fillOpacity = lj.optInt("fillOp", 100).coerceIn(0, 100),
                                stroke = parseStrokeFromJson(lj),
                                shadow = parseShadowFromJson(lj, Color.BLACK),
                                innerShadow = parseInnerShadowFromJson(lj),
                                emboss = EmbossConfig(
                                    enabled = lj.optBoolean("emEn", false),
                                    lightAngle = lj.optInt("emAng", 45),
                                    intensity = lj.optInt("emInt", 55),
                                    ambient = lj.optInt("emAmb", 40),
                                    hardness = lj.optInt("emHard", 55),
                                    bevel = lj.optInt("emBev", 22),
                                    simulateLighting = lj.optBoolean("emSim", true)
                                ),
                                threeD = ThreeDConfig(
                                    enabled = lj.optBoolean("tdEn", false),
                                    viewMode = runCatching { ThreeDViewMode.valueOf(lj.optString("tdView", ThreeDViewMode.PERSPECTIVE.name)) }.getOrDefault(ThreeDViewMode.PERSPECTIVE),
                                    depth = lj.optInt("tdDepth", 14),
                                    darken = lj.optInt("tdDarken", 45),
                                    angle = lj.optInt("tdAngle", 135),
                                    colorAuto = lj.optBoolean("tdAuto", true),
                                    fillType = runCatching { FillType.valueOf(lj.optString("tdFillType", FillType.COLOR.name)) }.getOrDefault(FillType.COLOR),
                                    color = lj.optInt("tdColor", Color.parseColor("#1E293B")),
                                    gradient = if (lj.has("tdGrad")) jsonToGrad(lj.optJSONObject("tdGrad")) else GradientFill(),
                                    simulateLighting = lj.optBoolean("tdSim", false),
                                    lightAngle = lj.optInt("tdLAng", 45),
                                    lightIntensity = lj.optInt("tdLInt", 60)
                                ),
                                threeDShadow = jsonToThreeDShadow(lj.optJSONObject("tdSh")),
                                maskEnabled = lj.optBoolean("mEn", false),
                                maskInvert = lj.optBoolean("mInv", false),
                                maskPoints = jsonToPoints(lj.optJSONArray("mPts")),
                                perspectiveEnabled = lj.optBoolean("pEn", false),
                                perspectivePoints = if (pPts.size == 4) pPts else defaultPerspective(),
                                customVectorPath = lj.optString("cvp").takeIf { it.isNotBlank() }?.let { cmd ->
                                    SerializedVectorPath(
                                        fillEvenOdd = lj.optBoolean("cvpEo", false),
                                        commands = cmd
                                    )
                                }
                            )
                        )
                    }
                    "bezier" -> {
                        val ancArr = lj.optJSONArray("anchors") ?: JSONArray()
                        val anchors = mutableListOf<BezierAnchor>()
                        for (aIdx in 0 until ancArr.length()) {
                            val aj = ancArr.getJSONObject(aIdx)
                            val ax = aj.optDouble("x", 0.0).toFloat()
                            val ay = aj.optDouble("y", 0.0).toFloat()
                            anchors.add(
                                BezierAnchor(
                                    x = ax, y = ay,
                                    ctrlInX = aj.optDouble("ix", ax.toDouble()).toFloat(),
                                    ctrlInY = aj.optDouble("iy", ay.toDouble()).toFloat(),
                                    ctrlOutX = aj.optDouble("ox", ax.toDouble()).toFloat(),
                                    ctrlOutY = aj.optDouble("oy", ay.toDouble()).toFloat()
                                )
                            )
                        }
                        layers.add(
                            BezierLayer(
                                id = id, name = name, x = x, y = y, width = w, height = h,
                                rotation = rot, rotX = rotX, rotY = rotY, opacity = op, locked = locked, hidden = hidden, groupId = groupId,
                                anchors = anchors,
                                closed = lj.optBoolean("closed", false),
                                fillEnabled = lj.optBoolean("fillEn", false),
                                fillType = runCatching { FillType.valueOf(lj.optString("fillType", "COLOR")) }.getOrDefault(FillType.COLOR),
                                color = lj.optInt("color", Color.WHITE),
                                gradient = jsonToGrad(lj.optJSONObject("grad")),
                                stroke = parseStrokeFromJson(lj, defaultEnabled = true, defaultColor = Color.WHITE, defaultWidth = 8.0),
                                shadow = parseShadowFromJson(lj, Color.BLACK)
                            )
                        )
                    }
                    "arrow" -> layers.add(
                        ArrowLayer(
                            id = id, name = name, x = x, y = y, width = w, height = h,
                            rotation = rot, rotX = rotX, rotY = rotY, opacity = op, locked = locked, hidden = hidden, groupId = groupId,
                            startStyle = runCatching { ArrowHeadStyle.valueOf(lj.optString("start", "NONE")) }.getOrDefault(ArrowHeadStyle.NONE),
                            endStyle = runCatching { ArrowHeadStyle.valueOf(lj.optString("end", "TRIANGLE")) }.getOrDefault(ArrowHeadStyle.TRIANGLE),
                            headSize = lj.optDouble("head", 48.0).toFloat(),
                            stemWidth = lj.optDouble("stem", 18.0).toFloat(),
                            fillType = runCatching { FillType.valueOf(lj.optString("fillType", "COLOR")) }.getOrDefault(FillType.COLOR),
                            color = lj.optInt("color", Color.WHITE),
                            gradient = jsonToGrad(lj.optJSONObject("grad")),
                            stroke = parseStrokeFromJson(lj),
                            shadow = parseShadowFromJson(lj, Color.BLACK)
                        )
                    )
                    "image" -> {
                        val pPts = jsonToPoints(lj.optJSONArray("pPts"))
                        layers.add(
                            ImageLayer(
                                id = id, name = name, x = x, y = y, width = w, height = h,
                                rotation = rot, rotX = rotX, rotY = rotY, opacity = op, locked = locked, hidden = hidden, groupId = groupId,
                                uriString = lj.optString("uri", ""),
                                flipH = lj.optBoolean("flipH", false),
                                flipV = lj.optBoolean("flipV", false),
                                circularCrop = lj.optBoolean("circ", false),
                                cornerRadii = jsonToFloats(lj.optJSONArray("crList"), 4) ?: listOf(0f, 0f, 0f, 0f),
                                cornerEnabled = jsonToBools(lj.optJSONArray("crEn"), 4),
                                cornerLocked = lj.optBoolean("crLock", true),
                                colorOverlayEnabled = lj.optBoolean("coEn", false),
                                colorOverlayFillType = runCatching { FillType.valueOf(lj.optString("coFillType", "COLOR")) }.getOrDefault(FillType.COLOR),
                                colorOverlay = lj.optInt("coCol", Color.parseColor("#0079FF")),
                                colorOverlayGradient = jsonToGrad(lj.optJSONObject("coGrad")),
                                removeColorEnabled = lj.optBoolean("rcEn", false),
                                removeColorTarget = lj.optInt("rcTarget", Color.WHITE),
                                removeColorTolerance = lj.optInt("rcTol", 25),
                                removeColorSmoothEdges = lj.optInt("rcSmooth", 0).coerceIn(0, 100),
                                removeColorAdditional = jsonToInts(lj.optJSONArray("rcExtraCols")),
                                brightness = lj.optInt("br", 0),
                                contrast = lj.optInt("ct", 0),
                                saturation = lj.optInt("sa", 0),
                                hue = lj.optInt("hu", 0),
                                stroke = parseStrokeFromJson(lj),
                                shadow = parseShadowFromJson(lj, Color.BLACK),
                                innerShadow = parseInnerShadowFromJson(lj),
                                blur = jsonToBlur(lj.optJSONObject("blur")),
                                emboss = EmbossConfig(
                                    enabled = lj.optBoolean("emEn", false),
                                    lightAngle = lj.optInt("emAng", 45),
                                    intensity = lj.optInt("emInt", 55),
                                    ambient = lj.optInt("emAmb", 40),
                                    hardness = lj.optInt("emHard", 55),
                                    bevel = lj.optInt("emBev", 22),
                                    simulateLighting = lj.optBoolean("emSim", true)
                                ),
                                threeD = ThreeDConfig(
                                    enabled = lj.optBoolean("tdEn", false),
                                    viewMode = runCatching { ThreeDViewMode.valueOf(lj.optString("tdView", ThreeDViewMode.PERSPECTIVE.name)) }.getOrDefault(ThreeDViewMode.PERSPECTIVE),
                                    depth = lj.optInt("tdDepth", 14),
                                    darken = lj.optInt("tdDarken", 45),
                                    angle = lj.optInt("tdAngle", 135),
                                    colorAuto = lj.optBoolean("tdAuto", true),
                                    fillType = runCatching { FillType.valueOf(lj.optString("tdFillType", FillType.COLOR.name)) }.getOrDefault(FillType.COLOR),
                                    color = lj.optInt("tdColor", Color.parseColor("#1E293B")),
                                    gradient = if (lj.has("tdGrad")) jsonToGrad(lj.optJSONObject("tdGrad")) else GradientFill(),
                                    simulateLighting = lj.optBoolean("tdSim", false),
                                    lightAngle = lj.optInt("tdLAng", 45),
                                    lightIntensity = lj.optInt("tdLInt", 60)
                                ),
                                threeDShadow = jsonToThreeDShadow(lj.optJSONObject("tdSh")),
                                reflection = parseReflectionFromJson(lj),
                                eraserStrokes = jsonToStrokes(lj.optJSONArray("erStrokes")),
                                maskEnabled = lj.optBoolean("mEn", false),
                                maskInvert = lj.optBoolean("mInv", false),
                                maskPoints = jsonToPoints(lj.optJSONArray("mPts")),
                                perspectiveEnabled = lj.optBoolean("pEn", false),
                                perspectivePoints = if (pPts.size == 4) pPts else defaultPerspective()
                            )
                        )
                    }
                    "drawing" -> layers.add(
                        DrawingLayer(
                            id = id, name = name, x = x, y = y, width = w, height = h,
                            rotation = rot, rotX = rotX, rotY = rotY, opacity = op, locked = locked, hidden = hidden, groupId = groupId,
                            sourceWidth = lj.optDouble("srcW", w.toDouble()).toFloat(),
                            sourceHeight = lj.optDouble("srcH", h.toDouble()).toFloat(),
                            strokes = jsonToStrokes(lj.optJSONArray("strokes")),
                            shadow = parseShadowFromJson(lj, Color.argb(120, 0, 0, 0))
                        )
                    )
                }
            }

            val gj = obj.optJSONObject("grid")
            val gridState = if (gj != null) {
                val defaultG = GridState()
                val hgArr = gj.optJSONArray("hg")
                val vgArr = gj.optJSONArray("vg")
                GridState(
                    enabled = gj.optBoolean("en", defaultG.enabled),
                    snap = gj.optBoolean("sn", defaultG.snap),
                    artboardSnap = gj.optBoolean("abSn", defaultG.artboardSnap),
                    showGuides = gj.optBoolean("sg", defaultG.showGuides),
                    showPixelGrid = gj.optBoolean("spg", defaultG.showPixelGrid),
                    size = gj.optInt("sz", defaultG.size).coerceIn(8, 400),
                    opacity = gj.optInt("op", defaultG.opacity).coerceIn(5, 100),
                    color = gj.optInt("col", defaultG.color),
                    snapStrength = gj.optInt("str", defaultG.snapStrength).coerceIn(0, 100),
                    magneticField = gj.optInt("fld", defaultG.magneticField).coerceIn(2, 60),
                    rows = gj.optInt("rows", defaultG.rows),
                    cols = gj.optInt("cols", defaultG.cols),
                    hGuides = if (hgArr != null) List(hgArr.length()) { k -> hgArr.optDouble(k, 0.5).toFloat() } else defaultG.hGuides,
                    vGuides = if (vgArr != null) List(vgArr.length()) { k -> vgArr.optDouble(k, 0.5).toFloat() } else defaultG.vGuides
                )
            } else GridState()

            val advJ = obj.optJSONObject("advSize")
            val advSettings = if (advJ != null) {
                AdvanceSizeSettings(
                    width = advJ.optInt("w", obj.optInt("width", 1280)).coerceIn(1, 8192),
                    height = advJ.optInt("h", obj.optInt("height", 1280)).coerceIn(1, 8192),
                    dpi = advJ.optDouble("dpi", obj.optDouble("dpi", 72.0)).toFloat().coerceIn(1f, 99999f),
                    resample = advJ.optBoolean("res", true),
                    methodCode = advJ.optString("met", "auto").ifBlank { "auto" },
                    reduceNoisePct = advJ.optInt("nr", 15).coerceIn(0, 100),
                    fitKey = advJ.optString("fit", "custom").ifBlank { "custom" }
                )
            } else null

            return ProjectState(
                id = obj.optString("id", "proj"),
                name = obj.optString("name", "Project"),
                width = obj.optInt("width", 1280),
                height = obj.optInt("height", 1280),
                dpi = obj.optDouble("dpi", 72.0).toFloat().coerceIn(1f, 99999f),
                background = bg,
                effects = fx,
                grid = gridState,
                layers = layers,
                updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
                advanceSize = advSettings,
                artboards = parsedArtboards,
                activeArtboardId = parsedActiveAbId,
                layerGroups = parsedGroups
            )
        }
    }
}
