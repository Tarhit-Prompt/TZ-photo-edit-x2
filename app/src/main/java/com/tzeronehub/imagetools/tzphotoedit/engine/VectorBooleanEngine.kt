package com.tzeronehub.imagetools.tzphotoedit.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath.PathToken
import com.tzeronehub.imagetools.tzphotoedit.engine.render.ShapeAndVectorRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.render.TextLayerRenderer
import com.tzeronehub.imagetools.tzphotoedit.model.ArrowLayer
import com.tzeronehub.imagetools.tzphotoedit.model.BezierLayer
import com.tzeronehub.imagetools.tzphotoedit.model.BoundedShapeLabel
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.FillType
import com.tzeronehub.imagetools.tzphotoedit.model.MediaImportHelper
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.model.SerializedVectorPath
import com.tzeronehub.imagetools.tzphotoedit.model.ShapeLayer
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class VectorBooleanOp(val label: String) {
    UNITE("Unite"),
    SUBTRACT("Subtract"),
    INTERSECT("Intersect"),
    EXCLUDE("Exclude")
}

enum class ShapeBuilderMode { MERGE, SUBTRACT }

/**
 * Adobe Illustrator-grade Vector Pathfinder & Interactive Shape Builder Engine.
 * Supports ShapeLayer, TextLayer (pure glyph outline vector paths via Paint.getTextPath),
 * BezierLayer, and ArrowLayer with zero bitmap rasterization bottlenecks.
 */
object VectorBooleanEngine {

    fun isBooleanSupported(layer: CanvasLayer?): Boolean {
        return layer is ShapeLayer ||
            layer is TextLayer ||
            layer is BezierLayer ||
            layer is ArrowLayer
    }

    fun findOverlappingGroupForLayer(project: ProjectState, seedLayer: CanvasLayer): List<CanvasLayer> {
        if (!isBooleanSupported(seedLayer)) return emptyList()
        val candidates = project.layers.filter { !it.hidden && !it.locked && isBooleanSupported(it) }
        val seedAabb = MultiSelectAndArtboardMath.computeLayerAabb(seedLayer)
        val group = candidates.filter { cand ->
            cand.id == seedLayer.id || MultiSelectAndArtboardMath.computeLayerAabb(cand).intersects(seedAabb)
        }
        return if (group.size >= 2) group else listOf(seedLayer)
    }

    fun extractWorldVectorPath(context: Context, layer: CanvasLayer): Path {
        return when (layer) {
            is ShapeLayer -> {
                val p = ShapeAndVectorRenderer.buildLocalShapePath(layer)
                val mat = Matrix()
                if (layer.rotation != 0f) mat.postRotate(layer.rotation)
                mat.postTranslate(layer.x, layer.y)
                p.transform(mat)
                p
            }
            is TextLayer -> TextLayerRenderer.extractWorldVectorPath(context, layer)
            is BezierLayer -> {
                val p = Path()
                ShapeAndVectorRenderer.buildBezierPathInto(p, layer.anchors, true, layer.width, layer.height)
                val mat = Matrix()
                if (layer.rotation != 0f) mat.postRotate(layer.rotation)
                mat.postTranslate(layer.x, layer.y)
                p.transform(mat)
                p
            }
            is ArrowLayer -> {
                val p = Path()
                ShapePathBuilder.buildArrowOutlinePath(
                    outPath = p,
                    totalWidth = layer.width,
                    stemWidth = layer.stemWidth,
                    headSize = layer.headSize,
                    startStyle = layer.startStyle,
                    endStyle = layer.endStyle
                )
                val mat = Matrix()
                if (layer.rotation != 0f) mat.postRotate(layer.rotation)
                mat.postTranslate(layer.x, layer.y)
                p.transform(mat)
                p
            }
            else -> Path()
        }
    }

    fun hasNonEmptyArea(path: Path): Boolean {
        if (path.isEmpty) return false
        val b = RectF()
        path.computeBounds(b, true)
        if (b.width() < 2f || b.height() < 2f) return false
        val size = 28
        val rgn = Region()
        val clip = Region(0, 0, size, size)
        val mapped = Path(path)
        val m = Matrix().apply {
            postTranslate(-b.left, -b.top)
            postScale(size / max(b.width(), 1f), size / max(b.height(), 1f))
        }
        mapped.transform(m)
        return rgn.setPath(mapped, clip) && !rgn.isEmpty
    }

    /**
     * Converts any world-space Android [Path] into an editable, resolution-independent
     * [SerializedVectorPath] normalized to [-0.5f, 0.5f] around the path's tight bounds.
     */
    fun serializeWorldPathToShapeLayer(
        worldPath: Path,
        templateLayer: CanvasLayer,
        id: String,
        name: String
    ): ShapeLayer? {
        if (worldPath.isEmpty) return null
        val bounds = RectF()
        worldPath.computeBounds(bounds, true)
        val w = bounds.width().coerceAtLeast(8f)
        val h = bounds.height().coerceAtLeast(8f)
        val cx = bounds.centerX()
        val cy = bounds.centerY()

        val tokens = ArrayList<PathToken>(128)
        val pm = PathMeasure(worldPath, false)
        val pos = FloatArray(2)
        val tan = FloatArray(2)

        do {
            val len = pm.length
            if (len < 1f) continue
            val steps = (len / 3.5f).roundToInt().coerceIn(8, 360)
            var prevTanX = 0f
            var prevTanY = 0f
            var lastEmittedX = Float.NaN
            var lastEmittedY = Float.NaN
            var pendingCornerX = 0f
            var pendingCornerY = 0f
            var hasSkippedSegment = false

            for (i in 0..steps) {
                val dist = (i.toFloat() / steps) * len
                if (!pm.getPosTan(dist, pos, tan)) continue
                val nx = (pos[0] - cx) / w
                val ny = (pos[1] - cy) / h
                if (i == 0) {
                    tokens.add(PathToken.MoveTo(nx, ny))
                    prevTanX = tan[0]
                    prevTanY = tan[1]
                    lastEmittedX = nx
                    lastEmittedY = ny
                } else if (i == steps) {
                    tokens.add(PathToken.LineTo(nx, ny))
                } else {
                    val dot = (prevTanX * tan[0] + prevTanY * tan[1]).coerceIn(-1f, 1f)
                    val dx = (nx - lastEmittedX) * w
                    val dy = (ny - lastEmittedY) * h
                    val segDist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                    // Emit vertex when direction bends >= ~2.5 deg OR long span to keep curves silky
                    if (dot < 0.9990f || segDist >= 18f) {
                        if (hasSkippedSegment && dot < 0.985f) {
                            tokens.add(PathToken.LineTo(pendingCornerX, pendingCornerY))
                        }
                        tokens.add(PathToken.LineTo(nx, ny))
                        prevTanX = tan[0]
                        prevTanY = tan[1]
                        lastEmittedX = nx
                        lastEmittedY = ny
                        hasSkippedSegment = false
                    } else {
                        pendingCornerX = nx
                        pendingCornerY = ny
                        hasSkippedSegment = true
                    }
                }
            }
            tokens.add(PathToken.Close)
        } while (pm.nextContour())

        if (tokens.isEmpty()) return null
        val commands = MultiSelectAndArtboardMath.formatPathCommands(tokens)
        val evenOdd = worldPath.fillType == Path.FillType.EVEN_ODD
        return createStyledShapeFromTemplate(
            template = templateLayer,
            id = id,
            name = name,
            cx = cx,
            cy = cy,
            w = w,
            h = h,
            cvp = SerializedVectorPath(fillEvenOdd = evenOdd, commands = commands)
        )
    }

    private fun createStyledShapeFromTemplate(
        template: CanvasLayer,
        id: String,
        name: String,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        cvp: SerializedVectorPath
    ): ShapeLayer {
        return when (template) {
            is ShapeLayer -> template.copy(
                id = id,
                name = name,
                x = cx,
                y = cy,
                width = w,
                height = h,
                rotation = 0f,
                rotX = 0f,
                rotY = 0f,
                shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
                cornerRadius = 0,
                cornerRadii = null,
                maskEnabled = false,
                perspectiveEnabled = false,
                customVectorPath = cvp
            )
            is TextLayer -> ShapeLayer(
                id = id,
                name = name,
                x = cx,
                y = cy,
                width = w,
                height = h,
                opacity = template.opacity,
                shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
                fillType = template.effectiveFillType(),
                colorEnabled = true,
                color = template.effectiveFillColor(),
                gradient = template.gradient,
                textureUri = template.textureUri,
                stroke = template.stroke,
                shadow = template.shadow,
                innerShadow = template.innerShadow,
                emboss = template.emboss,
                threeD = template.threeD,
                threeDShadow = template.threeDShadow,
                customVectorPath = cvp
            )
            is BezierLayer -> ShapeLayer(
                id = id,
                name = name,
                x = cx,
                y = cy,
                width = w,
                height = h,
                opacity = template.opacity,
                shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
                fillType = template.fillType,
                colorEnabled = true,
                color = if (template.fillEnabled) template.color else template.stroke.color,
                gradient = template.gradient,
                stroke = template.stroke,
                shadow = template.shadow,
                customVectorPath = cvp
            )
            is ArrowLayer -> ShapeLayer(
                id = id,
                name = name,
                x = cx,
                y = cy,
                width = w,
                height = h,
                opacity = template.opacity,
                shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
                fillType = template.fillType,
                colorEnabled = true,
                color = template.color,
                gradient = template.gradient,
                stroke = template.stroke,
                shadow = template.shadow,
                customVectorPath = cvp
            )
            else -> ShapeLayer(
                id = id,
                name = name,
                x = cx,
                y = cy,
                width = w,
                height = h,
                shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
                colorEnabled = true,
                customVectorPath = cvp
            )
        }
    }

    /**
     * Executes single-shot Pathfinder / Boolean operation on selected vector-capable layers
     * (`ShapeLayer`, `TextLayer`, `BezierLayer`, `ArrowLayer`) in project Z-order.
     */
    fun executeBooleanOp(
        context: Context,
        project: ProjectState,
        selectedIds: Set<String>,
        op: VectorBooleanOp
    ): Pair<ProjectState, String?>? {
        val ordered = project.layers.filter { it.id in selectedIds && isBooleanSupported(it) }
        if (ordered.size < 2) return null

        val paths = ordered.map { extractWorldVectorPath(context, it) }
        val resultPath = Path(paths.first())
        for (i in 1 until paths.size) {
            val next = paths[i]
            val ok = when (op) {
                VectorBooleanOp.UNITE -> resultPath.op(next, Path.Op.UNION)
                VectorBooleanOp.SUBTRACT -> resultPath.op(next, Path.Op.DIFFERENCE)
                VectorBooleanOp.INTERSECT -> resultPath.op(next, Path.Op.INTERSECT)
                VectorBooleanOp.EXCLUDE -> resultPath.op(next, Path.Op.XOR)
            }
            if (!ok) return null
        }

        if (!hasNonEmptyArea(resultPath)) {
            return project to null
        }

        val templateLayer = ordered.firstOrNull { it is ShapeLayer } ?: ordered.first()
        val newId = "shp_bool_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
        val labelName = when (op) {
            VectorBooleanOp.UNITE -> "Merged Shape"
            VectorBooleanOp.SUBTRACT -> "Subtracted Shape"
            VectorBooleanOp.INTERSECT -> "Intersected Shape"
            VectorBooleanOp.EXCLUDE -> "Excluded Shape"
        }
        val created = serializeWorldPathToShapeLayer(resultPath, templateLayer, newId, labelName)
            ?: return project to null

        val insertIdx = project.layers.indexOfLast { it.id in selectedIds }.coerceAtLeast(0)
        val remaining = ArrayList<CanvasLayer>(project.layers.size)
        var inserted = false
        for (i in project.layers.indices) {
            val layer = project.layers[i]
            if (layer.id in selectedIds && isBooleanSupported(layer)) {
                if (i == insertIdx && !inserted) {
                    remaining.add(created)
                    inserted = true
                }
            } else {
                remaining.add(layer)
            }
        }
        if (!inserted) remaining.add(created)
        return project.copy(layers = remaining) to created.id
    }

    data class ShapeBuilderCell(
        val id: Int,
        val path: Path,
        val bounds: RectF,
        val previewColor: Int,
        val templateLayer: CanvasLayer,
        val deleted: Boolean = false
    ) {
        fun buildRegion(clip: Region): Region {
            val r = Region()
            r.setPath(path, clip)
            return r
        }
    }

    class ShapeBuilderSession private constructor(
        val participatingLayerIds: Set<String>,
        val insertIndex: Int,
        private val clipRegion: Region
    ) {
        var mode: ShapeBuilderMode = ShapeBuilderMode.MERGE
        var cells: MutableList<ShapeBuilderCell> = mutableListOf()
            private set
        var highlightedCellIds: LinkedHashSet<Int> = linkedSetOf()
        var dragTrailPoints: MutableList<Pair<Float, Float>> = mutableListOf()
        private val undoStack = ArrayDeque<List<ShapeBuilderCell>>()
        private var nextCellId = 1
        var hasEdited: Boolean = false
            private set

        private val cellRegions = HashMap<Int, Region>()

        fun canUndo(): Boolean = undoStack.isNotEmpty()

        fun rebuildRegions() {
            cellRegions.clear()
            for (c in cells) {
                if (!c.deleted) {
                    cellRegions[c.id] = c.buildRegion(clipRegion)
                }
            }
        }

        fun findCellAt(worldX: Float, worldY: Float): ShapeBuilderCell? {
            val ix = worldX.roundToInt()
            val iy = worldY.roundToInt()
            for (i in cells.indices.reversed()) {
                val cell = cells[i]
                if (cell.deleted) continue
                if (!cell.bounds.contains(worldX, worldY)) continue
                val rgn = cellRegions[cell.id]
                if (rgn != null && rgn.contains(ix, iy)) {
                    return cell
                }
            }
            return null
        }

        private fun pushUndo() {
            if (undoStack.size >= 30) undoStack.removeFirst()
            undoStack.addLast(cells.map { it.copy(path = Path(it.path), bounds = RectF(it.bounds)) })
        }

        fun undo(): Boolean {
            if (undoStack.isEmpty()) return false
            cells = undoStack.removeLast().toMutableList()
            highlightedCellIds.clear()
            dragTrailPoints.clear()
            rebuildRegions()
            hasEdited = undoStack.isNotEmpty()
            return true
        }

        fun commitGesture(cellIds: Set<Int>): Boolean {
            if (cellIds.isEmpty()) return false
            if (mode == ShapeBuilderMode.MERGE) {
                if (cellIds.size < 2) return false
                val toMerge = cells.filter { !it.deleted && it.id in cellIds }
                if (toMerge.size < 2) return false
                pushUndo()
                val unionPath = Path(toMerge.first().path)
                for (i in 1 until toMerge.size) {
                    unionPath.op(toMerge[i].path, Path.Op.UNION)
                }
                val b = RectF()
                unionPath.computeBounds(b, true)
                val mergedCell = ShapeBuilderCell(
                    id = nextCellId++,
                    path = unionPath,
                    bounds = b,
                    previewColor = toMerge.first().previewColor,
                    templateLayer = toMerge.first().templateLayer,
                    deleted = false
                )
                cells.removeAll { it.id in cellIds }
                cells.add(mergedCell)
                hasEdited = true
                rebuildRegions()
                return true
            } else {
                val activeTargets = cells.count { !it.deleted && it.id in cellIds }
                if (activeTargets == 0) return false
                pushUndo()
                for (i in cells.indices) {
                    if (cells[i].id in cellIds) {
                        cells[i] = cells[i].copy(deleted = true)
                    }
                }
                hasEdited = true
                rebuildRegions()
                return true
            }
        }

        fun applyToProject(project: ProjectState): Pair<ProjectState, Set<String>> {
            val activeCells = cells.filter { !it.deleted }
            val resultShapes = ArrayList<ShapeLayer>(activeCells.size)
            val stamp = System.currentTimeMillis()
            val seq = MediaImportHelper.nextSequenceId()
            activeCells.forEachIndexed { idx, cell ->
                val created = serializeWorldPathToShapeLayer(
                    worldPath = cell.path,
                    templateLayer = cell.templateLayer,
                    id = "shp_sb_${stamp}_${seq}_$idx",
                    name = if (activeCells.size == 1) "Built Shape" else "Shape Part ${idx + 1}"
                )
                if (created != null) {
                    resultShapes.add(created)
                }
            }
            val newLayers = ArrayList<CanvasLayer>(project.layers.size + resultShapes.size)
            var inserted = false
            for (i in project.layers.indices) {
                val l = project.layers[i]
                if (l.id in participatingLayerIds) {
                    if (i == insertIndex && !inserted) {
                        newLayers.addAll(resultShapes)
                        inserted = true
                    }
                } else {
                    newLayers.add(l)
                }
            }
            if (!inserted) {
                newLayers.addAll(resultShapes)
            }
            return project.copy(layers = newLayers) to resultShapes.map { it.id }.toCollection(LinkedHashSet())
        }

        companion object {
            fun create(
                context: Context,
                project: ProjectState,
                targetLayers: List<CanvasLayer>
            ): ShapeBuilderSession? {
                val valid = targetLayers.filter { isBooleanSupported(it) }
                if (valid.size < 2) return null

                val layerData = valid.map { layer ->
                    val p = extractWorldVectorPath(context, layer)
                    val col = when (layer) {
                        is ShapeLayer -> layer.effectiveFillColor()
                        is TextLayer -> layer.effectiveFillColor()
                        is BezierLayer -> if (layer.fillEnabled) layer.color else layer.stroke.color
                        is ArrowLayer -> layer.color
                        else -> Color.WHITE
                    }
                    Triple(layer, p, col)
                }

                val totalBounds = RectF()
                val tmpB = RectF()
                for ((_, p, _) in layerData) {
                    p.computeBounds(tmpB, true)
                    totalBounds.union(tmpB)
                }
                val clip = Region(
                    (totalBounds.left - 32).roundToInt(),
                    (totalBounds.top - 32).roundToInt(),
                    (totalBounds.right + 32).roundToInt(),
                    (totalBounds.bottom + 32).roundToInt()
                )

                val insertIdx = project.layers.indexOfLast { it.id in valid.map { v -> v.id } }.coerceAtLeast(0)
                val session = ShapeBuilderSession(
                    participatingLayerIds = valid.map { it.id }.toSet(),
                    insertIndex = insertIdx,
                    clipRegion = clip
                )

                val atomic = ArrayList<ShapeBuilderCell>()
                for ((layer, layerPath, col) in layerData) {
                    if (layerPath.isEmpty) continue
                    val nextList = ArrayList<ShapeBuilderCell>(atomic.size * 2 + 1)
                    val remaining = Path(layerPath)

                    for (cell in atomic) {
                        val bCheck = RectF()
                        val lBounds = RectF()
                        layerPath.computeBounds(lBounds, true)
                        if (!RectF.intersects(cell.bounds, lBounds)) {
                            nextList.add(cell)
                            continue
                        }
                        val inter = Path(cell.path)
                        inter.op(layerPath, Path.Op.INTERSECT)
                        if (hasNonEmptyArea(inter)) {
                            val ib = RectF()
                            inter.computeBounds(ib, true)
                            nextList.add(
                                ShapeBuilderCell(
                                    id = session.nextCellId++,
                                    path = inter,
                                    bounds = ib,
                                    previewColor = col,
                                    templateLayer = layer
                                )
                            )
                        }

                        val diff = Path(cell.path)
                        diff.op(layerPath, Path.Op.DIFFERENCE)
                        if (hasNonEmptyArea(diff)) {
                            val db = RectF()
                            diff.computeBounds(db, true)
                            nextList.add(
                                ShapeBuilderCell(
                                    id = session.nextCellId++,
                                    path = diff,
                                    bounds = db,
                                    previewColor = cell.previewColor,
                                    templateLayer = cell.templateLayer
                                )
                            )
                        }

                        remaining.op(cell.path, Path.Op.DIFFERENCE)
                    }

                    if (hasNonEmptyArea(remaining)) {
                        val rb = RectF()
                        remaining.computeBounds(rb, true)
                        nextList.add(
                            ShapeBuilderCell(
                                id = session.nextCellId++,
                                path = remaining,
                                bounds = rb,
                                previewColor = col,
                                templateLayer = layer
                            )
                        )
                    }
                    atomic.clear()
                    atomic.addAll(nextList)
                }

                if (atomic.isEmpty()) return null
                session.cells.addAll(atomic)
                session.rebuildRegions()
                return session
            }
        }
    }
}
