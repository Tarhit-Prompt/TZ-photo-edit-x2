package com.tzeronehub.imagetools.tzphotoedit.engine

import com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath.PathToken
import com.tzeronehub.imagetools.tzphotoedit.model.ArrowHeadStyle
import com.tzeronehub.imagetools.tzphotoedit.model.ArrowLayer
import com.tzeronehub.imagetools.tzphotoedit.model.ArtboardState
import com.tzeronehub.imagetools.tzphotoedit.model.BackgroundType
import com.tzeronehub.imagetools.tzphotoedit.model.BezierLayer
import com.tzeronehub.imagetools.tzphotoedit.model.BoundedShapeLabel
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.DrawingLayer
import com.tzeronehub.imagetools.tzphotoedit.model.FillType
import com.tzeronehub.imagetools.tzphotoedit.model.GradientDirection
import com.tzeronehub.imagetools.tzphotoedit.model.GradientFill
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.LayerGroup
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.model.SerializedVectorPath
import com.tzeronehub.imagetools.tzphotoedit.model.ShapeLayer
import com.tzeronehub.imagetools.tzphotoedit.model.StrokeConfig
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pure JVM-testable SVG Vector Importer, Markup Parser, Exporter, and Raster-Guard validator.
 * Converts external or pasted `<svg>` markup directly into editable [ShapeLayer] vector paths
 * (supporting Pathfinder, Shape Builder, color/gradient/stroke/3D/shadow, and transforms),
 * and generates clean standards-compliant SVG XML markup + Copy Code output.
 */
object SvgVectorCodec {

    data class SvgExportEligibility(
        val eligible: Boolean,
        val reasonTitle: String = "",
        val reasonMessage: String = ""
    )

    data class ParsedSvgResult(
        val layers: List<ShapeLayer>,
        val groups: List<LayerGroup> = emptyList()
    )

    data class ParsedSvgElement(
        val tokens: List<PathToken>,
        val fillColor: Int?,
        val fillOpacityPct: Int,
        val fillEvenOdd: Boolean,
        val strokeColor: Int?,
        val strokeWidth: Float,
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float,
        val nameHint: String,
        val groupPath: List<Pair<String, String>> = emptyList()
    )

    data class Matrix2D(
        val a: Float = 1f,
        val b: Float = 0f,
        val c: Float = 0f,
        val d: Float = 1f,
        val e: Float = 0f,
        val f: Float = 0f
    ) {
        fun mapX(x: Float, y: Float): Float = a * x + c * y + e
        fun mapY(x: Float, y: Float): Float = b * x + d * y + f
        fun concat(child: Matrix2D): Matrix2D = Matrix2D(
            a = a * child.a + c * child.b,
            b = b * child.a + d * child.b,
            c = a * child.c + c * child.d,
            d = b * child.c + d * child.d,
            e = a * child.e + c * child.f + e,
            f = b * child.e + d * child.f + f
        )
        fun approxScale(): Float {
            val sx = sqrt((a * a + b * b).toDouble()).toFloat()
            val sy = sqrt((c * c + d * d).toDouble()).toFloat()
            return ((sx + sy) * 0.5f).coerceAtLeast(0.01f)
        }
    }

    private const val COLOR_BLACK = 0xFF000000.toInt()
    private const val COLOR_WHITE = 0xFFFFFFFF.toInt()
    private const val COLOR_TRANSPARENT = 0

    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun colorAlpha(c: Int): Int = (c ushr 24) and 0xFF
    private fun colorRed(c: Int): Int = (c ushr 16) and 0xFF
    private fun colorGreen(c: Int): Int = (c ushr 8) and 0xFF
    private fun colorBlue(c: Int): Int = c and 0xFF

    private data class SvgStyle(
        val fillSet: Boolean = false,
        val fillNone: Boolean = false,
        val fillColor: Int = COLOR_BLACK,
        val fillOpacity: Float = 1f,
        val opacity: Float = 1f,
        val fillEvenOdd: Boolean = false,
        val strokeSet: Boolean = false,
        val strokeNone: Boolean = true,
        val strokeColor: Int = COLOR_BLACK,
        val strokeWidth: Float = 1f
    )

    fun checkSvgExportEligibility(
        project: ProjectState,
        artboards: List<ArtboardState>
    ): SvgExportEligibility {
        if (artboards.isEmpty()) {
            return SvgExportEligibility(
                eligible = false,
                reasonTitle = "Cannot Export as SVG",
                reasonMessage = "No artboard selected to export."
            )
        }
        val allLayers = project.layers.filter { !it.hidden }
        val relevantLayers = if (artboards.size == 1 && project.effectiveArtboards().size == 1) {
            allLayers
        } else {
            val idSet = HashSet<String>()
            for (ab in artboards) {
                idSet.addAll(MultiSelectAndArtboardMath.findContainedLayerIds(ab, allLayers))
            }
            allLayers.filter { it.id in idSet }
        }
        val hasVectorOrText = relevantLayers.any {
            it is ShapeLayer || it is TextLayer || it is BezierLayer || it is ArrowLayer || it is DrawingLayer
        }
        val hasRasterImage = relevantLayers.any { it is ImageLayer }
        val hasRasterBg = artboards.any { it.background.type == BackgroundType.IMAGE && !it.background.imageUri.isNullOrBlank() }

        if (!hasVectorOrText && (hasRasterImage || hasRasterBg)) {
            return SvgExportEligibility(
                eligible = false,
                reasonTitle = "SVG Export Not Available",
                reasonMessage = "Plain imported raster images (PNG/JPG photos) cannot be exported as SVG vector files. Add vector shapes, SVGs, or text—or choose PNG / JPG format instead."
            )
        }
        if (relevantLayers.isEmpty() && !hasRasterBg) {
            return SvgExportEligibility(eligible = true)
        }
        return SvgExportEligibility(eligible = true)
    }

    fun parseSvgToShapeLayers(
        svgMarkup: String,
        targetCenterX: Float,
        targetCenterY: Float,
        maxDimension: Float,
        layerIdPrefix: String = "svg",
        baseTimeMs: Long = System.currentTimeMillis()
    ): List<ShapeLayer> = parseSvgToResult(
        svgMarkup = svgMarkup,
        targetCenterX = targetCenterX,
        targetCenterY = targetCenterY,
        maxDimension = maxDimension,
        layerIdPrefix = layerIdPrefix,
        baseTimeMs = baseTimeMs
    ).layers

    fun parseSvgToResult(
        svgMarkup: String,
        targetCenterX: Float,
        targetCenterY: Float,
        maxDimension: Float,
        layerIdPrefix: String = "svg",
        baseTimeMs: Long = System.currentTimeMillis()
    ): ParsedSvgResult {
        val raw = svgMarkup.trim()
        if (raw.isBlank() || (!raw.contains("<svg", ignoreCase = true) && !raw.contains("<path", ignoreCase = true))) {
            return ParsedSvgResult(emptyList())
        }
        val wrapped = if (raw.contains("<svg", ignoreCase = true)) raw else "<svg viewBox=\"0 0 512 512\">$raw</svg>"
        val cssRules = parseCssRules(wrapped)
        val parsed = parseSvgElements(wrapped, cssRules)
        if (parsed.isEmpty()) return ParsedSvgResult(emptyList())

        // Compute global SVG bounding box across all elements
        var gMinX = Float.POSITIVE_INFINITY
        var gMinY = Float.POSITIVE_INFINITY
        var gMaxX = Float.NEGATIVE_INFINITY
        var gMaxY = Float.NEGATIVE_INFINITY
        for (el in parsed) {
            gMinX = min(gMinX, el.minX)
            gMinY = min(gMinY, el.minY)
            gMaxX = max(gMaxX, el.maxX)
            gMaxY = max(gMaxY, el.maxY)
        }
        val totalW = (gMaxX - gMinX).coerceAtLeast(1f)
        val totalH = (gMaxY - gMinY).coerceAtLeast(1f)
        val gCx = (gMinX + gMaxX) * 0.5f
        val gCy = (gMinY + gMaxY) * 0.5f
        val fitScale = (maxDimension.coerceAtLeast(64f) / max(totalW, totalH))

        // Cap extreme multi-path SVGs at 64 separate ShapeLayers to preserve smooth 120fps performance
        val grouped = if (parsed.size <= 64) {
            parsed
        } else {
            coalesceByColor(parsed, 64)
        }

        // Materialize unique LayerGroups referenced by elements' <g> ancestor chains
        val groupByKey = LinkedHashMap<String, LayerGroup>()
        for (el in grouped) {
            var parentId: String? = null
            for ((rawKey, rawName) in el.groupPath) {
                val gId = "${layerIdPrefix}_grp_${baseTimeMs}_$rawKey"
                if (!groupByKey.containsKey(gId)) {
                    groupByKey[gId] = LayerGroup(
                        id = gId,
                        name = rawName.ifBlank { "SVG Group" },
                        parentGroupId = parentId,
                        expanded = true
                    )
                }
                parentId = gId
            }
        }

        val out = ArrayList<ShapeLayer>(grouped.size)
        grouped.forEachIndexed { idx, el ->
            val ew = ((el.maxX - el.minX) * fitScale).coerceAtLeast(8f)
            val eh = ((el.maxY - el.minY) * fitScale).coerceAtLeast(8f)
            val eCx = targetCenterX + ((el.minX + el.maxX) * 0.5f - gCx) * fitScale
            val eCy = targetCenterY + ((el.minY + el.maxY) * 0.5f - gCy) * fitScale
            val rawW = (el.maxX - el.minX).coerceAtLeast(1e-4f)
            val rawH = (el.maxY - el.minY).coerceAtLeast(1e-4f)
            val rawCx = (el.minX + el.maxX) * 0.5f
            val rawCy = (el.minY + el.maxY) * 0.5f
            val normalizedTokens = el.tokens.map { tok ->
                when (tok) {
                    is PathToken.MoveTo -> PathToken.MoveTo((tok.x - rawCx) / rawW, (tok.y - rawCy) / rawH)
                    is PathToken.LineTo -> PathToken.LineTo((tok.x - rawCx) / rawW, (tok.y - rawCy) / rawH)
                    is PathToken.QuadTo -> PathToken.QuadTo(
                        (tok.cx - rawCx) / rawW, (tok.cy - rawCy) / rawH,
                        (tok.x - rawCx) / rawW, (tok.y - rawCy) / rawH
                    )
                    is PathToken.CubicTo -> PathToken.CubicTo(
                        (tok.c1x - rawCx) / rawW, (tok.c1y - rawCy) / rawH,
                        (tok.c2x - rawCx) / rawW, (tok.c2y - rawCy) / rawH,
                        (tok.x - rawCx) / rawW, (tok.y - rawCy) / rawH
                    )
                    PathToken.Close -> PathToken.Close
                }
            }
            val commands = MultiSelectAndArtboardMath.formatPathCommands(normalizedTokens)
            val fillCol = el.fillColor ?: if (el.strokeColor == null) COLOR_WHITE else COLOR_TRANSPARENT
            val fillEnabled = el.fillColor != null || el.strokeColor == null
            val hasStroke = el.strokeColor != null && el.strokeWidth > 0.05f
            val scaledStrokeW = (el.strokeWidth * fitScale).coerceIn(1f, 64f)
            val assignedGroupId = el.groupPath.lastOrNull()?.let { (rawKey, _) ->
                "${layerIdPrefix}_grp_${baseTimeMs}_$rawKey"
            }
            out.add(
                ShapeLayer(
                    id = "${layerIdPrefix}_${baseTimeMs}_$idx",
                    name = el.nameHint.ifBlank { if (grouped.size == 1) "SVG Vector" else "SVG Part ${idx + 1}" },
                    x = eCx,
                    y = eCy,
                    width = ew,
                    height = eh,
                    groupId = assignedGroupId,
                    shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
                    fillType = FillType.COLOR,
                    colorEnabled = fillEnabled,
                    color = fillCol,
                    fillOpacity = if (el.fillColor != null) el.fillOpacityPct.coerceIn(0, 100) else 0,
                    stroke = StrokeConfig(
                        enabled = hasStroke,
                        color = el.strokeColor ?: COLOR_BLACK,
                        width = scaledStrokeW,
                        opacity = 100
                    ),
                    customVectorPath = SerializedVectorPath(
                        fillEvenOdd = el.fillEvenOdd,
                        commands = commands
                    )
                )
            )
        }
        val rawGroups = groupByKey.values.toList()
        if (out.size <= 1) {
            return ParsedSvgResult(layers = out, groups = rawGroups)
        }
        val rootGroupCount = rawGroups.count { it.parentGroupId == null }
        val ungroupedCount = out.count { it.groupId == null }
        if (rootGroupCount == 1 && ungroupedCount == 0) {
            return ParsedSvgResult(layers = out, groups = rawGroups)
        }
        val rootGroupId = "${layerIdPrefix}_grp_${baseTimeMs}_root"
        val rootGroup = LayerGroup(
            id = rootGroupId,
            name = "SVG Group",
            parentGroupId = null,
            expanded = true
        )
        val wrappedGroups = ArrayList<LayerGroup>(rawGroups.size + 1).apply {
            add(rootGroup)
            for (g in rawGroups) {
                add(if (g.parentGroupId == null) g.copy(parentGroupId = rootGroupId) else g)
            }
        }
        val wrappedLayers = out.map { l ->
            if (l.groupId == null) l.copy(groupId = rootGroupId) else l
        }
        return ParsedSvgResult(layers = wrappedLayers, groups = wrappedGroups)
    }

    private fun coalesceByColor(items: List<ParsedSvgElement>, limit: Int): List<ParsedSvgElement> {
        val byKey = LinkedHashMap<Long, MutableList<ParsedSvgElement>>()
        for (item in items) {
            val k = ((item.fillColor ?: 0).toLong() shl 32) or ((item.strokeColor ?: 0).toLong() and 0xFFFFFFFFL)
            byKey.getOrPut(k) { ArrayList() }.add(item)
        }
        if (byKey.size <= limit) {
            return byKey.values.map { group ->
                val allTokens = ArrayList<PathToken>(group.sumOf { it.tokens.size })
                var minX = Float.POSITIVE_INFINITY
                var minY = Float.POSITIVE_INFINITY
                var maxX = Float.NEGATIVE_INFINITY
                var maxY = Float.NEGATIVE_INFINITY
                for (g in group) {
                    allTokens.addAll(g.tokens)
                    minX = min(minX, g.minX); minY = min(minY, g.minY)
                    maxX = max(maxX, g.maxX); maxY = max(maxY, g.maxY)
                }
                val first = group.first()
                first.copy(tokens = allTokens, minX = minX, minY = minY, maxX = maxX, maxY = maxY)
            }
        }
        return items.take(limit)
    }

    private fun parseCssRules(svg: String): Map<String, String> {
        val map = HashMap<String, String>()
        val styleBlockRegex = Regex("<style[^>]*>(.*?)</style>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val ruleRegex = Regex("([.#]?[a-zA-Z0-9_-]+)\\s*\\{([^}]*)\\}")
        for (block in styleBlockRegex.findAll(svg)) {
            val css = block.groupValues[1]
            for (m in ruleRegex.findAll(css)) {
                val selector = m.groupValues[1].trim()
                val decl = m.groupValues[2].trim()
                map[selector] = decl
            }
        }
        return map
    }

    private fun parseSvgElements(svg: String, cssRules: Map<String, String>): List<ParsedSvgElement> {
        val doc = runCatching {
            val dbf = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            dbf.newDocumentBuilder().parse(InputSource(StringReader(svg)))
        }.getOrNull() ?: return emptyList()

        val root = doc.documentElement ?: return emptyList()
        val out = ArrayList<ParsedSvgElement>()
        var autoGroupIdx = 0

        fun visit(el: Element, curMatrix: Matrix2D, curStyle: SvgStyle, curGroupPath: List<Pair<String, String>>) {
            val tag = (el.tagName ?: el.nodeName).substringAfter(':').lowercase(Locale.ROOT)
            if (tag == "defs" || tag == "clippath" || tag == "mask" || tag == "pattern" || tag == "lineargradient" || tag == "radialgradient" || tag == "style") {
                return
            }
            val attrTransform = el.getAttribute("transform")
            val nextMatrix = if (attrTransform.isNotBlank()) {
                curMatrix.concat(parseTransformList(attrTransform))
            } else curMatrix
            val nextStyle = mergeStyle(curStyle, el, cssRules)

            val nextGroupPath = if (tag == "g") {
                autoGroupIdx++
                val gIdAttr = el.getAttribute("id").trim()
                val gLabelAttr = el.getAttribute("inkscape:label").trim().ifBlank { gIdAttr }
                val gKey = gIdAttr.ifBlank { "g$autoGroupIdx" }.replace(Regex("[^a-zA-Z0-9_-]"), "_") + "_$autoGroupIdx"
                val gName = gLabelAttr.ifBlank { "Group $autoGroupIdx" }
                curGroupPath + (gKey to gName)
            } else {
                curGroupPath
            }

            val rawTokens: List<PathToken>? = when (tag) {
                "path" -> {
                    val d = el.getAttribute("d")
                    if (d.isNotBlank()) parseSvgPathD(d) else null
                }
                "rect" -> parseRectElement(el)
                "circle" -> parseCircleElement(el)
                "ellipse" -> parseEllipseElement(el)
                "polygon" -> parsePolyElement(el, close = true)
                "polyline" -> parsePolyElement(el, close = false)
                "line" -> parseLineElement(el)
                else -> null
            }
            if (!rawTokens.isNullOrEmpty()) {
                val transformed = transformTokens(rawTokens, nextMatrix)
                val bounds = computeTokenBounds(transformed)
                if (bounds != null && (bounds[2] - bounds[0] > 0.001f || bounds[3] - bounds[1] > 0.001f)) {
                    val idName = el.getAttribute("id")
                    val fillCol = if (nextStyle.fillNone) null else nextStyle.fillColor
                    val opacityMult = (nextStyle.fillOpacity * nextStyle.opacity).coerceIn(0f, 1f)
                    val fillPct = (opacityMult * 100f).roundToInt().coerceIn(0, 100)
                    val strokeCol = if (nextStyle.strokeNone) null else nextStyle.strokeColor
                    val strokeW = nextStyle.strokeWidth * nextMatrix.approxScale()
                    if (fillCol != null || (strokeCol != null && strokeW > 0.05f)) {
                        out.add(
                            ParsedSvgElement(
                                tokens = transformed,
                                fillColor = fillCol,
                                fillOpacityPct = fillPct,
                                fillEvenOdd = nextStyle.fillEvenOdd,
                                strokeColor = strokeCol,
                                strokeWidth = strokeW,
                                minX = bounds[0],
                                minY = bounds[1],
                                maxX = bounds[2],
                                maxY = bounds[3],
                                nameHint = idName,
                                groupPath = nextGroupPath
                            )
                        )
                    }
                }
            }

            val children = el.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i)
                if (node.nodeType == Node.ELEMENT_NODE && node is Element) {
                    visit(node, nextMatrix, nextStyle, nextGroupPath)
                }
            }
        }

        visit(root, Matrix2D(), SvgStyle(), emptyList())
        return out
    }

    private fun Element.attrOrNull(name: String): String? =
        if (hasAttribute(name)) getAttribute(name) else null

    private fun mergeStyle(parent: SvgStyle, el: Element, cssRules: Map<String, String>): SvgStyle {
        var s = parent
        fun applyKv(kRaw: String, vRaw: String) {
            val k = kRaw.trim().lowercase(Locale.ROOT)
            val v = vRaw.trim()
            if (v.isEmpty()) return
            when (k) {
                "fill" -> {
                    if (v.equals("none", ignoreCase = true) || v.equals("transparent", ignoreCase = true)) {
                        s = s.copy(fillSet = true, fillNone = true)
                    } else {
                        parseSvgColor(v)?.let { col ->
                            s = s.copy(fillSet = true, fillNone = false, fillColor = col)
                        }
                    }
                }
                "fill-opacity" -> v.toFloatOrNull()?.let { s = s.copy(fillOpacity = it.coerceIn(0f, 1f)) }
                "opacity" -> v.toFloatOrNull()?.let { s = s.copy(opacity = parent.opacity * it.coerceIn(0f, 1f)) }
                "fill-rule" -> s = s.copy(fillEvenOdd = v.equals("evenodd", ignoreCase = true))
                "stroke" -> {
                    if (v.equals("none", ignoreCase = true) || v.equals("transparent", ignoreCase = true)) {
                        s = s.copy(strokeSet = true, strokeNone = true)
                    } else {
                        parseSvgColor(v)?.let { col ->
                            s = s.copy(strokeSet = true, strokeNone = false, strokeColor = col)
                        }
                    }
                }
                "stroke-width" -> {
                    v.removeSuffix("px").trim().toFloatOrNull()?.let { w ->
                        s = s.copy(strokeWidth = w.coerceAtLeast(0f))
                    }
                }
            }
        }
        fun applyCssDecl(decl: String?) {
            if (decl.isNullOrBlank()) return
            for (part in decl.split(';')) {
                val colon = part.indexOf(':')
                if (colon > 0) {
                    applyKv(part.substring(0, colon), part.substring(colon + 1))
                }
            }
        }
        el.attrOrNull("class")?.split(Regex("\\s+"))?.forEach { cls ->
            applyCssDecl(cssRules[".$cls"])
        }
        el.attrOrNull("id")?.let { id ->
            applyCssDecl(cssRules["#$id"])
        }
        val attrs = el.attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i) ?: continue
            val attrName = attr.nodeName
            val attrVal = attr.nodeValue
            if (!attrName.isNullOrBlank() && attrVal != null && !attrName.equals("style", ignoreCase = true)) {
                applyKv(attrName, attrVal)
            }
        }
        applyCssDecl(el.attrOrNull("style"))
        return s
    }

    private fun parseRectElement(el: Element): List<PathToken>? {
        val x = parseLen(el.attrOrNull("x"), 0f)
        val y = parseLen(el.attrOrNull("y"), 0f)
        val w = parseLen(el.attrOrNull("width"), 0f)
        val h = parseLen(el.attrOrNull("height"), 0f)
        if (w <= 0f || h <= 0f) return null
        val rxAttr = el.attrOrNull("rx")
        val ryAttr = el.attrOrNull("ry")
        var rx = parseLen(rxAttr ?: ryAttr, 0f).coerceIn(0f, w * 0.5f)
        var ry = parseLen(ryAttr ?: rxAttr, 0f).coerceIn(0f, h * 0.5f)
        if (rx <= 0.01f && ry <= 0.01f) {
            return listOf(
                PathToken.MoveTo(x, y),
                PathToken.LineTo(x + w, y),
                PathToken.LineTo(x + w, y + h),
                PathToken.LineTo(x, y + h),
                PathToken.Close
            )
        }
        if (rx <= 0f) rx = ry
        if (ry <= 0f) ry = rx
        val k = 0.5522848f
        val kx = rx * k
        val ky = ry * k
        return listOf(
            PathToken.MoveTo(x + rx, y),
            PathToken.LineTo(x + w - rx, y),
            PathToken.CubicTo(x + w - rx + kx, y, x + w, y + ry - ky, x + w, y + ry),
            PathToken.LineTo(x + w, y + h - ry),
            PathToken.CubicTo(x + w, y + h - ry + ky, x + w - rx + kx, y + h, x + w - rx, y + h),
            PathToken.LineTo(x + rx, y + h),
            PathToken.CubicTo(x + rx - kx, y + h, x, y + h - ry + ky, x, y + h - ry),
            PathToken.LineTo(x, y + ry),
            PathToken.CubicTo(x, y + ry - ky, x + rx - kx, y, x + rx, y),
            PathToken.Close
        )
    }

    private fun parseCircleElement(el: Element): List<PathToken>? {
        val cx = parseLen(el.attrOrNull("cx"), 0f)
        val cy = parseLen(el.attrOrNull("cy"), 0f)
        val r = parseLen(el.attrOrNull("r"), 0f)
        if (r <= 0f) return null
        return buildEllipseTokens(cx, cy, r, r)
    }

    private fun parseEllipseElement(el: Element): List<PathToken>? {
        val cx = parseLen(el.attrOrNull("cx"), 0f)
        val cy = parseLen(el.attrOrNull("cy"), 0f)
        val rx = parseLen(el.attrOrNull("rx"), 0f)
        val ry = parseLen(el.attrOrNull("ry"), 0f)
        if (rx <= 0f || ry <= 0f) return null
        return buildEllipseTokens(cx, cy, rx, ry)
    }

    private fun buildEllipseTokens(cx: Float, cy: Float, rx: Float, ry: Float): List<PathToken> {
        val kx = rx * 0.5522848f
        val ky = ry * 0.5522848f
        return listOf(
            PathToken.MoveTo(cx, cy - ry),
            PathToken.CubicTo(cx + kx, cy - ry, cx + rx, cy - ky, cx + rx, cy),
            PathToken.CubicTo(cx + rx, cy + ky, cx + kx, cy + ry, cx, cy + ry),
            PathToken.CubicTo(cx - kx, cy + ry, cx - rx, cy + ky, cx - rx, cy),
            PathToken.CubicTo(cx - rx, cy - ky, cx - kx, cy - ry, cx, cy - ry),
            PathToken.Close
        )
    }

    private fun parsePolyElement(el: Element, close: Boolean): List<PathToken>? {
        val ptsStr = el.attrOrNull("points") ?: return null
        val nums = extractFloats(ptsStr)
        if (nums.size < 4) return null
        val out = ArrayList<PathToken>(nums.size / 2 + 1)
        out.add(PathToken.MoveTo(nums[0], nums[1]))
        var i = 2
        while (i + 1 < nums.size) {
            out.add(PathToken.LineTo(nums[i], nums[i + 1]))
            i += 2
        }
        if (close) out.add(PathToken.Close)
        return out
    }

    private fun parseLineElement(el: Element): List<PathToken> {
        val x1 = parseLen(el.attrOrNull("x1"), 0f)
        val y1 = parseLen(el.attrOrNull("y1"), 0f)
        val x2 = parseLen(el.attrOrNull("x2"), 0f)
        val y2 = parseLen(el.attrOrNull("y2"), 0f)
        return listOf(PathToken.MoveTo(x1, y1), PathToken.LineTo(x2, y2))
    }

    private fun parseLen(s: String?, def: Float): Float {
        if (s.isNullOrBlank()) return def
        return s.trim().removeSuffix("px").removeSuffix("pt").toFloatOrNull() ?: def
    }

    private fun parseTransformList(raw: String): Matrix2D {
        var mat = Matrix2D()
        val cmdRegex = Regex("(matrix|translate|scale|rotate|skewX|skewY)\\s*\\(([^)]*)\\)", RegexOption.IGNORE_CASE)
        for (m in cmdRegex.findAll(raw)) {
            val name = m.groupValues[1].lowercase(Locale.ROOT)
            val args = extractFloats(m.groupValues[2])
            val t = when (name) {
                "matrix" -> if (args.size >= 6) Matrix2D(args[0], args[1], args[2], args[3], args[4], args[5]) else Matrix2D()
                "translate" -> Matrix2D(1f, 0f, 0f, 1f, args.getOrElse(0) { 0f }, args.getOrElse(1) { 0f })
                "scale" -> {
                    val sx = args.getOrElse(0) { 1f }
                    val sy = args.getOrElse(1) { sx }
                    Matrix2D(sx, 0f, 0f, sy, 0f, 0f)
                }
                "rotate" -> {
                    val deg = args.getOrElse(0) { 0f }
                    val rad = deg * PI / 180.0
                    val cs = cos(rad).toFloat()
                    val sn = sin(rad).toFloat()
                    if (args.size >= 3) {
                        val cx = args[1]
                        val cy = args[2]
                        Matrix2D(1f, 0f, 0f, 1f, cx, cy)
                            .concat(Matrix2D(cs, sn, -sn, cs, 0f, 0f))
                            .concat(Matrix2D(1f, 0f, 0f, 1f, -cx, -cy))
                    } else {
                        Matrix2D(cs, sn, -sn, cs, 0f, 0f)
                    }
                }
                "skewx" -> Matrix2D(1f, 0f, tan(args.getOrElse(0) { 0f } * PI / 180.0).toFloat(), 1f, 0f, 0f)
                "skewy" -> Matrix2D(1f, tan(args.getOrElse(0) { 0f } * PI / 180.0).toFloat(), 0f, 1f, 0f, 0f)
                else -> Matrix2D()
            }
            mat = mat.concat(t)
        }
        return mat
    }

    private fun transformTokens(tokens: List<PathToken>, m: Matrix2D): List<PathToken> {
        if (m.a == 1f && m.b == 0f && m.c == 0f && m.d == 1f && m.e == 0f && m.f == 0f) return tokens
        return tokens.map { tok ->
            when (tok) {
                is PathToken.MoveTo -> PathToken.MoveTo(m.mapX(tok.x, tok.y), m.mapY(tok.x, tok.y))
                is PathToken.LineTo -> PathToken.LineTo(m.mapX(tok.x, tok.y), m.mapY(tok.x, tok.y))
                is PathToken.QuadTo -> PathToken.QuadTo(
                    m.mapX(tok.cx, tok.cy), m.mapY(tok.cx, tok.cy),
                    m.mapX(tok.x, tok.y), m.mapY(tok.x, tok.y)
                )
                is PathToken.CubicTo -> PathToken.CubicTo(
                    m.mapX(tok.c1x, tok.c1y), m.mapY(tok.c1x, tok.c1y),
                    m.mapX(tok.c2x, tok.c2y), m.mapY(tok.c2x, tok.c2y),
                    m.mapX(tok.x, tok.y), m.mapY(tok.x, tok.y)
                )
                PathToken.Close -> PathToken.Close
            }
        }
    }

    private fun computeTokenBounds(tokens: List<PathToken>): FloatArray? {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        fun acc(x: Float, y: Float) {
            if (x.isFinite() && y.isFinite()) {
                if (x < minX) minX = x
                if (y < minY) minY = y
                if (x > maxX) maxX = x
                if (y > maxY) maxY = y
            }
        }
        for (t in tokens) {
            when (t) {
                is PathToken.MoveTo -> acc(t.x, t.y)
                is PathToken.LineTo -> acc(t.x, t.y)
                is PathToken.QuadTo -> {
                    acc(t.cx, t.cy)
                    acc(t.x, t.y)
                }
                is PathToken.CubicTo -> {
                    acc(t.c1x, t.c1y)
                    acc(t.c2x, t.c2y)
                    acc(t.x, t.y)
                }
                PathToken.Close -> Unit
            }
        }
        return if (minX.isFinite()) floatArrayOf(minX, minY, maxX, maxY) else null
    }

    fun parseSvgPathD(d: String): List<PathToken> {
        val out = ArrayList<PathToken>()
        val len = d.length
        var i = 0
        var curCmd = ' '
        var curX = 0f
        var curY = 0f
        var startX = 0f
        var startY = 0f
        var lastCtrlX = 0f
        var lastCtrlY = 0f
        var prevCmd = ' '

        fun skipSeparators() {
            while (i < len) {
                val ch = d[i]
                if (ch == ' ' || ch == ',' || ch == '\t' || ch == '\n' || ch == '\r') i++ else break
            }
        }
        fun nextNumber(): Float? {
            skipSeparators()
            if (i >= len) return null
            val start = i
            if (d[i] == '+' || d[i] == '-') i++
            var hasDot = false
            var hasDigit = false
            while (i < len) {
                val ch = d[i]
                if (ch in '0'..'9') {
                    hasDigit = true; i++
                } else if (ch == '.' && !hasDot) {
                    hasDot = true; i++
                } else if ((ch == 'e' || ch == 'E') && hasDigit) {
                    i++
                    if (i < len && (d[i] == '+' || d[i] == '-')) i++
                } else break
            }
            if (!hasDigit) {
                i = start
                return null
            }
            return d.substring(start, i).toFloatOrNull()
        }
        fun nextFlag(): Int? {
            skipSeparators()
            if (i >= len) return null
            val ch = d[i]
            return if (ch == '0' || ch == '1') {
                i++
                ch - '0'
            } else null
        }

        while (i < len) {
            skipSeparators()
            if (i >= len) break
            val ch = d[i]
            if ((ch in 'A'..'Z') || (ch in 'a'..'z')) {
                curCmd = ch
                i++
            } else if (curCmd == ' ') {
                break
            }
            when (curCmd) {
                'M', 'm' -> {
                    val rel = curCmd == 'm'
                    val x = nextNumber() ?: break
                    val y = nextNumber() ?: break
                    curX = if (rel) curX + x else x
                    curY = if (rel) curY + y else y
                    startX = curX; startY = curY
                    out.add(PathToken.MoveTo(curX, curY))
                    lastCtrlX = curX; lastCtrlY = curY
                    prevCmd = curCmd
                    curCmd = if (rel) 'l' else 'L'
                }
                'L', 'l' -> {
                    val rel = curCmd == 'l'
                    val x = nextNumber() ?: break
                    val y = nextNumber() ?: break
                    curX = if (rel) curX + x else x
                    curY = if (rel) curY + y else y
                    out.add(PathToken.LineTo(curX, curY))
                    lastCtrlX = curX; lastCtrlY = curY
                    prevCmd = curCmd
                }
                'H', 'h' -> {
                    val rel = curCmd == 'h'
                    val x = nextNumber() ?: break
                    curX = if (rel) curX + x else x
                    out.add(PathToken.LineTo(curX, curY))
                    lastCtrlX = curX; lastCtrlY = curY
                    prevCmd = curCmd
                }
                'V', 'v' -> {
                    val rel = curCmd == 'v'
                    val y = nextNumber() ?: break
                    curY = if (rel) curY + y else y
                    out.add(PathToken.LineTo(curX, curY))
                    lastCtrlX = curX; lastCtrlY = curY
                    prevCmd = curCmd
                }
                'C', 'c' -> {
                    val rel = curCmd == 'c'
                    val x1 = nextNumber() ?: break
                    val y1 = nextNumber() ?: break
                    val x2 = nextNumber() ?: break
                    val y2 = nextNumber() ?: break
                    val x = nextNumber() ?: break
                    val y = nextNumber() ?: break
                    val ax1 = if (rel) curX + x1 else x1
                    val ay1 = if (rel) curY + y1 else y1
                    val ax2 = if (rel) curX + x2 else x2
                    val ay2 = if (rel) curY + y2 else y2
                    val ax = if (rel) curX + x else x
                    val ay = if (rel) curY + y else y
                    out.add(PathToken.CubicTo(ax1, ay1, ax2, ay2, ax, ay))
                    lastCtrlX = ax2; lastCtrlY = ay2
                    curX = ax; curY = ay
                    prevCmd = curCmd
                }
                'S', 's' -> {
                    val rel = curCmd == 's'
                    val x2 = nextNumber() ?: break
                    val y2 = nextNumber() ?: break
                    val x = nextNumber() ?: break
                    val y = nextNumber() ?: break
                    val refl = prevCmd in charArrayOf('C', 'c', 'S', 's')
                    val ax1 = if (refl) 2f * curX - lastCtrlX else curX
                    val ay1 = if (refl) 2f * curY - lastCtrlY else curY
                    val ax2 = if (rel) curX + x2 else x2
                    val ay2 = if (rel) curY + y2 else y2
                    val ax = if (rel) curX + x else x
                    val ay = if (rel) curY + y else y
                    out.add(PathToken.CubicTo(ax1, ay1, ax2, ay2, ax, ay))
                    lastCtrlX = ax2; lastCtrlY = ay2
                    curX = ax; curY = ay
                    prevCmd = curCmd
                }
                'Q', 'q' -> {
                    val rel = curCmd == 'q'
                    val cx = nextNumber() ?: break
                    val cy = nextNumber() ?: break
                    val x = nextNumber() ?: break
                    val y = nextNumber() ?: break
                    val acx = if (rel) curX + cx else cx
                    val acy = if (rel) curY + cy else cy
                    val ax = if (rel) curX + x else x
                    val ay = if (rel) curY + y else y
                    out.add(PathToken.QuadTo(acx, acy, ax, ay))
                    lastCtrlX = acx; lastCtrlY = acy
                    curX = ax; curY = ay
                    prevCmd = curCmd
                }
                'T', 't' -> {
                    val rel = curCmd == 't'
                    val x = nextNumber() ?: break
                    val y = nextNumber() ?: break
                    val refl = prevCmd in charArrayOf('Q', 'q', 'T', 't')
                    val acx = if (refl) 2f * curX - lastCtrlX else curX
                    val acy = if (refl) 2f * curY - lastCtrlY else curY
                    val ax = if (rel) curX + x else x
                    val ay = if (rel) curY + y else y
                    out.add(PathToken.QuadTo(acx, acy, ax, ay))
                    lastCtrlX = acx; lastCtrlY = acy
                    curX = ax; curY = ay
                    prevCmd = curCmd
                }
                'A', 'a' -> {
                    val rel = curCmd == 'a'
                    val rx = nextNumber() ?: break
                    val ry = nextNumber() ?: break
                    val xAxisRot = nextNumber() ?: break
                    val largeArc = nextFlag() ?: break
                    val sweep = nextFlag() ?: break
                    val x = nextNumber() ?: break
                    val y = nextNumber() ?: break
                    val ax = if (rel) curX + x else x
                    val ay = if (rel) curY + y else y
                    arcToCubicTokens(curX, curY, rx, ry, xAxisRot, largeArc != 0, sweep != 0, ax, ay, out)
                    curX = ax; curY = ay
                    lastCtrlX = curX; lastCtrlY = curY
                    prevCmd = curCmd
                }
                'Z', 'z' -> {
                    out.add(PathToken.Close)
                    curX = startX; curY = startY
                    lastCtrlX = curX; lastCtrlY = curY
                    prevCmd = curCmd
                }
                else -> break
            }
        }
        return out
    }

    private fun arcToCubicTokens(
        x0: Float, y0: Float,
        rxIn: Float, ryIn: Float,
        angleDeg: Float,
        largeArcFlag: Boolean,
        sweepFlag: Boolean,
        x: Float, y: Float,
        out: MutableList<PathToken>
    ) {
        if (abs(x0 - x) < 1e-4f && abs(y0 - y) < 1e-4f) return
        var rx = abs(rxIn.toDouble())
        var ry = abs(ryIn.toDouble())
        if (rx < 1e-4 || ry < 1e-4) {
            out.add(PathToken.LineTo(x, y))
            return
        }
        val phi = angleDeg * PI / 180.0
        val cosPhi = cos(phi)
        val sinPhi = sin(phi)
        val dx2 = (x0 - x) * 0.5
        val dy2 = (y0 - y) * 0.5
        val x1p = cosPhi * dx2 + sinPhi * dy2
        val y1p = -sinPhi * dx2 + cosPhi * dy2

        val lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
        if (lambda > 1.0) {
            val s = sqrt(lambda)
            rx *= s
            ry *= s
        }
        val rx2 = rx * rx
        val ry2 = ry * ry
        val x1p2 = x1p * x1p
        val y1p2 = y1p * y1p
        val num = max(0.0, rx2 * ry2 - rx2 * y1p2 - ry2 * x1p2)
        val den = rx2 * y1p2 + ry2 * x1p2
        val coef = (if (largeArcFlag == sweepFlag) -1.0 else 1.0) * sqrt(if (den > 1e-12) num / den else 0.0)
        val cxp = coef * (rx * y1p / ry)
        val cyp = coef * -(ry * x1p / rx)
        val cx = cosPhi * cxp - sinPhi * cyp + (x0 + x) * 0.5
        val cy = sinPhi * cxp + cosPhi * cyp + (y0 + y) * 0.5

        fun vecAngle(ux: Double, uy: Double, vx: Double, vy: Double): Double {
            val dot = ux * vx + uy * vy
            val len = sqrt((ux * ux + uy * uy) * (vx * vx + vy * vy)).coerceAtLeast(1e-12)
            val ang = acos((dot / len).coerceIn(-1.0, 1.0))
            return if (ux * vy - uy * vx < 0.0) -ang else ang
        }

        val ux = (x1p - cxp) / rx
        val uy = (y1p - cyp) / ry
        val vx = (-x1p - cxp) / rx
        val vy = (-y1p - cyp) / ry
        val theta1 = vecAngle(1.0, 0.0, ux, uy)
        var dTheta = vecAngle(ux, uy, vx, vy)
        if (!sweepFlag && dTheta > 0.0) dTheta -= 2.0 * PI
        if (sweepFlag && dTheta < 0.0) dTheta += 2.0 * PI

        val segs = max(1, ceil(abs(dTheta) / (PI / 2.0)).toInt())
        val delta = dTheta / segs
        val alpha = 4.0 / 3.0 * tan(delta / 4.0)
        for (k in 0 until segs) {
            val t1 = theta1 + k * delta
            val t2 = t1 + delta
            val cos1 = cos(t1); val sin1 = sin(t1)
            val cos2 = cos(t2); val sin2 = sin(t2)
            val p1x = cos1 - alpha * sin1
            val p1y = sin1 + alpha * cos1
            val p2x = cos2 + alpha * sin2
            val p2y = sin2 - alpha * cos2

            val c1x = (cosPhi * rx * p1x - sinPhi * ry * p1y + cx).toFloat()
            val c1y = (sinPhi * rx * p1x + cosPhi * ry * p1y + cy).toFloat()
            val c2x = (cosPhi * rx * p2x - sinPhi * ry * p2y + cx).toFloat()
            val c2y = (sinPhi * rx * p2x + cosPhi * ry * p2y + cy).toFloat()
            val ex = if (k == segs - 1) x else (cosPhi * rx * cos2 - sinPhi * ry * sin2 + cx).toFloat()
            val ey = if (k == segs - 1) y else (sinPhi * rx * cos2 + cosPhi * ry * sin2 + cy).toFloat()
            out.add(PathToken.CubicTo(c1x, c1y, c2x, c2y, ex, ey))
        }
    }

    private fun extractFloats(raw: String): List<Float> {
        val regex = Regex("[-+]?(?:\\d*\\.\\d+|\\d+\\.?)(?:[eE][-+]?\\d+)?")
        return regex.findAll(raw).mapNotNull { it.value.toFloatOrNull() }.toList()
    }

    fun parseSvgColor(raw: String): Int? {
        val c = raw.trim().lowercase(Locale.ROOT)
        if (c == "none" || c == "transparent") return null
        if (c.startsWith("#")) {
            val hex = c.substring(1)
            return when (hex.length) {
                3 -> {
                    val r = "${hex[0]}${hex[0]}".toIntOrNull(16) ?: return null
                    val g = "${hex[1]}${hex[1]}".toIntOrNull(16) ?: return null
                    val b = "${hex[2]}${hex[2]}".toIntOrNull(16) ?: return null
                    rgb(r, g, b)
                }
                6 -> {
                    val v = hex.toIntOrNull(16) ?: return null
                    (0xFF shl 24) or v
                }
                8 -> {
                    val rgbVal = hex.substring(0, 6).toIntOrNull(16) ?: return null
                    val a = hex.substring(6, 8).toIntOrNull(16) ?: return null
                    (a shl 24) or rgbVal
                }
                else -> null
            }
        }
        if (c.startsWith("rgb")) {
            val vals = extractFloats(c)
            if (vals.size >= 3) {
                val r = vals[0].roundToInt().coerceIn(0, 255)
                val g = vals[1].roundToInt().coerceIn(0, 255)
                val b = vals[2].roundToInt().coerceIn(0, 255)
                val a = if (vals.size >= 4) (vals[3] * 255f).roundToInt().coerceIn(0, 255) else 255
                return argb(a, r, g, b)
            }
        }
        return NAMED_COLORS[c]
    }

    // =========================================================================
    // SVG Code Generation (Export & Copy Code)
    // =========================================================================

    fun generateSvgForArtboard(
        project: ProjectState,
        artboard: ArtboardState,
        outWidth: Int = artboard.width,
        outHeight: Int = artboard.height
    ): String {
        val w = outWidth.coerceIn(16, 8192)
        val h = outHeight.coerceIn(16, 8192)
        val abW = artboard.width.toFloat().coerceAtLeast(1f)
        val abH = artboard.height.toFloat().coerceAtLeast(1f)
        val sx = w / abW
        val sy = h / abH

        val defs = StringBuilder()
        val body = StringBuilder()
        var gradCounter = 1

        fun nextGrad(g: GradientFill): String {
            val gid = "grad_${gradCounter++}"
            val stops = g.stops.sortedBy { it.offset }
            if (g.type == GradientDirection.RADIAL) {
                defs.append("    <radialGradient id=\"$gid\" cx=\"50%\" cy=\"50%\" r=\"50%\">\n")
            } else {
                val (x1, y1, x2, y2) = when (g.type) {
                    GradientDirection.LINEAR_H -> listOf(0, 50, 100, 50)
                    GradientDirection.LINEAR_DIAG -> listOf(0, 0, 100, 100)
                    else -> {
                        val rad = g.angle * PI / 180.0
                        val dx = (cos(rad) * 50.0).roundToInt()
                        val dy = (sin(rad) * 50.0).roundToInt()
                        listOf(50 - dx, 50 - dy, 50 + dx, 50 + dy)
                    }
                }
                defs.append("    <linearGradient id=\"$gid\" x1=\"$x1%\" y1=\"$y1%\" x2=\"$x2%\" y2=\"$y2%\">\n")
            }
            for (st in stops) {
                val pct = (st.offset * 100f).roundToInt().coerceIn(0, 100)
                val op = colorAlpha(st.color) / 255f
                defs.append("      <stop offset=\"$pct%\" stop-color=\"${toHexRgb(st.color)}\" stop-opacity=\"${fmt(op)}\" />\n")
            }
            defs.append(if (g.type == GradientDirection.RADIAL) "    </radialGradient>\n" else "    </linearGradient>\n")
            return "url(#$gid)"
        }

        // Background
        val bg = artboard.background
        when (bg.type) {
            BackgroundType.COLOR -> {
                val colHex = toHexRgb(bg.color)
                val bgOp = (colorAlpha(bg.color) / 255f)
                body.append("  <rect x=\"0\" y=\"0\" width=\"$w\" height=\"$h\" fill=\"$colHex\" fill-opacity=\"${fmt(bgOp)}\" />\n")
            }
            BackgroundType.GRADIENT -> {
                val gUrl = nextGrad(bg.gradient)
                body.append("  <rect x=\"0\" y=\"0\" width=\"$w\" height=\"$h\" fill=\"$gUrl\" />\n")
            }
            BackgroundType.TRANSPARENT, BackgroundType.IMAGE -> Unit
        }

        val allAbs = project.effectiveArtboards()
        val containedIds = if (allAbs.size <= 1) {
            project.layers.mapTo(HashSet()) { it.id }
        } else {
            MultiSelectAndArtboardMath.findContainedLayerIds(artboard, project.layers)
        }

        for (layer in project.layers) {
            if (layer.hidden || layer.id !in containedIds) continue
            val lx = (layer.x - artboard.x) * sx
            val ly = (layer.y - artboard.y) * sy
            val lw = layer.width * sx
            val lh = layer.height * sy
            val layerOp = (layer.opacity / 100f).coerceIn(0f, 1f)
            val rotAttr = if (abs(layer.rotation) > 0.01f) {
                " transform=\"translate(${fmt(lx)}, ${fmt(ly)}) rotate(${fmt(layer.rotation)})\""
            } else {
                " transform=\"translate(${fmt(lx)}, ${fmt(ly)})\""
            }

            when (layer) {
                is ShapeLayer -> {
                    val fillStr = when {
                        !layer.colorEnabled && layer.fillOpacity <= 0 -> "none"
                        layer.fillType == FillType.GRADIENT -> nextGrad(layer.gradient)
                        else -> toHexRgb(layer.color)
                    }
                    val fillOp = (layer.fillOpacity / 100f) * layerOp * (if (layer.fillType == FillType.COLOR) colorAlpha(layer.color) / 255f else 1f)
                    val strokeAttrs = if (layer.stroke.enabled && layer.stroke.width > 0f) {
                        " stroke=\"${toHexRgb(layer.stroke.color)}\" stroke-width=\"${fmt(layer.stroke.width * sx)}\" stroke-opacity=\"${fmt(layer.stroke.opacity / 100f)}\""
                    } else ""
                    val dStr = shapeLayerToSvgPathD(layer, lw, lh)
                    val fillRule = if (layer.customVectorPath?.fillEvenOdd == true) " fill-rule=\"evenodd\"" else ""
                    body.append("  <path$rotAttr d=\"$dStr\" fill=\"$fillStr\" fill-opacity=\"${fmt(fillOp)}\"$fillRule$strokeAttrs />\n")
                }
                is BezierLayer -> {
                    if (layer.anchors.size >= 2) {
                        val sb = StringBuilder()
                        layer.anchors.forEachIndexed { idx, a ->
                            val ax = (a.x - 0.5f) * lw
                            val ay = (a.y - 0.5f) * lh
                            if (idx == 0) {
                                sb.append("M ${fmt(ax)} ${fmt(ay)}")
                            } else {
                                val prev = layer.anchors[idx - 1]
                                val c1x = (prev.ctrlOutX - 0.5f) * lw
                                val c1y = (prev.ctrlOutY - 0.5f) * lh
                                val c2x = (a.ctrlInX - 0.5f) * lw
                                val c2y = (a.ctrlInY - 0.5f) * lh
                                sb.append(" C ${fmt(c1x)} ${fmt(c1y)}, ${fmt(c2x)} ${fmt(c2y)}, ${fmt(ax)} ${fmt(ay)}")
                            }
                        }
                        if (layer.closed) sb.append(" Z")
                        val fillStr = if (layer.fillEnabled) {
                            if (layer.fillType == FillType.GRADIENT) nextGrad(layer.gradient) else toHexRgb(layer.color)
                        } else "none"
                        val strokeAttrs = if (layer.stroke.enabled) {
                            " stroke=\"${toHexRgb(layer.stroke.color)}\" stroke-width=\"${fmt(layer.stroke.width * sx)}\""
                        } else ""
                        body.append("  <path$rotAttr d=\"$sb\" fill=\"$fillStr\" fill-opacity=\"${fmt(layerOp)}\"$strokeAttrs />\n")
                    }
                }
                is ArrowLayer -> {
                    val hw = lw * 0.5f
                    val hh = lh * 0.5f
                    val stemHalf = (layer.stemWidth * sx * 0.5f).coerceAtMost(hh * 0.8f)
                    val headW = (layer.headSize * sx).coerceAtMost(lw * 0.45f)
                    val dStr = "M ${fmt(-hw)} ${fmt(-stemHalf)} L ${fmt(hw - headW)} ${fmt(-stemHalf)} L ${fmt(hw - headW)} ${fmt(-hh)} L ${fmt(hw)} 0 L ${fmt(hw - headW)} ${fmt(hh)} L ${fmt(hw - headW)} ${fmt(stemHalf)} L ${fmt(-hw)} ${fmt(stemHalf)} Z"
                    val fillStr = if (layer.fillType == FillType.GRADIENT) nextGrad(layer.gradient) else toHexRgb(layer.color)
                    val strokeAttrs = if (layer.stroke.enabled) {
                        " stroke=\"${toHexRgb(layer.stroke.color)}\" stroke-width=\"${fmt(layer.stroke.width * sx)}\""
                    } else ""
                    body.append("  <path$rotAttr d=\"$dStr\" fill=\"$fillStr\" fill-opacity=\"${fmt(layerOp)}\"$strokeAttrs />\n")
                }
                is TextLayer -> {
                    val fillStr = if (layer.fillType == FillType.GRADIENT) nextGrad(layer.gradient) else toHexRgb(layer.effectiveFillColor())
                    val fSize = (layer.fontSize * sx).coerceAtLeast(6f)
                    val weight = if (layer.bold) " font-weight=\"bold\"" else ""
                    val style = if (layer.italic) " font-style=\"italic\"" else ""
                    val strokeAttrs = if (layer.stroke.enabled) {
                        " stroke=\"${toHexRgb(layer.stroke.color)}\" stroke-width=\"${fmt(layer.stroke.width * sx)}\""
                    } else ""
                    val escaped = xmlEscape(layer.text)
                    body.append("  <text$rotAttr x=\"0\" y=\"${fmt(fSize * 0.35f)}\" text-anchor=\"middle\" font-family=\"${xmlEscape(layer.fontName.ifBlank { "sans-serif" })}\" font-size=\"${fmt(fSize)}\"$weight$style fill=\"$fillStr\" fill-opacity=\"${fmt(layerOp)}\"$strokeAttrs>$escaped</text>\n")
                }
                is DrawingLayer -> {
                    val scaleX = lw / layer.sourceWidth.coerceAtLeast(1f)
                    val scaleY = lh / layer.sourceHeight.coerceAtLeast(1f)
                    for (st in layer.strokes) {
                        if (st.eraser || st.points.size < 2) continue
                        val sb = StringBuilder()
                        st.points.forEachIndexed { idx, pt ->
                            val px = (pt.x - layer.sourceWidth * 0.5f) * scaleX
                            val py = (pt.y - layer.sourceHeight * 0.5f) * scaleY
                            sb.append(if (idx == 0) "M " else " L ").append(fmt(px)).append(' ').append(fmt(py))
                        }
                        val col = toHexRgb(st.color)
                        val sw = (st.width * sx).coerceAtLeast(1f)
                        body.append("  <path$rotAttr d=\"$sb\" fill=\"none\" stroke=\"$col\" stroke-width=\"${fmt(sw)}\" stroke-linecap=\"round\" stroke-linejoin=\"round\" stroke-opacity=\"${fmt((st.opacity / 100f) * layerOp)}\" />\n")
                    }
                }
                is ImageLayer -> Unit
            }
        }

        val svg = StringBuilder()
        svg.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"$w\" height=\"$h\" viewBox=\"0 0 $w $h\">\n")
        if (defs.isNotEmpty()) {
            svg.append("  <defs>\n").append(defs).append("  </defs>\n")
        }
        svg.append(body)
        svg.append("</svg>\n")
        return svg.toString()
    }

    private fun shapeLayerToSvgPathD(layer: ShapeLayer, w: Float, h: Float): String {
        val hw = w * 0.5f
        val hh = h * 0.5f
        val cvp = layer.customVectorPath
        if (layer.shapeLabel == BoundedShapeLabel.CUSTOM_PATH && cvp != null && cvp.commands.isNotBlank()) {
            val tokens = MultiSelectAndArtboardMath.parsePathCommands(cvp.commands)
            val sb = StringBuilder(tokens.size * 18)
            for ((idx, tok) in tokens.withIndex()) {
                if (idx > 0) sb.append(' ')
                when (tok) {
                    is PathToken.MoveTo -> sb.append("M ${fmt(tok.x * w)} ${fmt(tok.y * h)}")
                    is PathToken.LineTo -> sb.append("L ${fmt(tok.x * w)} ${fmt(tok.y * h)}")
                    is PathToken.QuadTo -> sb.append("Q ${fmt(tok.cx * w)} ${fmt(tok.cy * h)} ${fmt(tok.x * w)} ${fmt(tok.y * h)}")
                    is PathToken.CubicTo -> sb.append("C ${fmt(tok.c1x * w)} ${fmt(tok.c1y * h)} ${fmt(tok.c2x * w)} ${fmt(tok.c2y * h)} ${fmt(tok.x * w)} ${fmt(tok.y * h)}")
                    PathToken.Close -> sb.append('Z')
                }
            }
            return sb.toString()
        }
        return when (layer.shapeLabel) {
            BoundedShapeLabel.OVAL -> {
                val kx = hw * 0.5522848f
                val ky = hh * 0.5522848f
                "M 0 ${fmt(-hh)} C ${fmt(kx)} ${fmt(-hh)} ${fmt(hw)} ${fmt(-ky)} ${fmt(hw)} 0 C ${fmt(hw)} ${fmt(ky)} ${fmt(kx)} ${fmt(hh)} 0 ${fmt(hh)} C ${fmt(-kx)} ${fmt(hh)} ${fmt(-hw)} ${fmt(ky)} ${fmt(-hw)} 0 C ${fmt(-hw)} ${fmt(-ky)} ${fmt(-kx)} ${fmt(-hh)} 0 ${fmt(-hh)} Z"
            }
            BoundedShapeLabel.TRI1 -> "M 0 ${fmt(-hh)} L ${fmt(hw)} ${fmt(hh)} L ${fmt(-hw)} ${fmt(hh)} Z"
            BoundedShapeLabel.TRI2 -> "M ${fmt(-hw)} ${fmt(-hh)} L ${fmt(hw)} ${fmt(hh)} L ${fmt(-hw)} ${fmt(hh)} Z"
            BoundedShapeLabel.DIAMOND -> "M 0 ${fmt(-hh)} L ${fmt(hw)} 0 L 0 ${fmt(hh)} L ${fmt(-hw)} 0 Z"
            BoundedShapeLabel.PENT -> regularPolyPath(5, hw, hh)
            BoundedShapeLabel.HEX -> regularPolyPath(6, hw, hh)
            BoundedShapeLabel.OCT -> regularPolyPath(8, hw, hh)
            BoundedShapeLabel.STAR -> starPolyPath(5, hw, hh, 0.42f)
            else -> {
                val rad = (min(w, h) * 0.5f * (layer.cornerRadius.coerceIn(0, 100) / 100f))
                if (rad <= 0.5f) {
                    "M ${fmt(-hw)} ${fmt(-hh)} L ${fmt(hw)} ${fmt(-hh)} L ${fmt(hw)} ${fmt(hh)} L ${fmt(-hw)} ${fmt(hh)} Z"
                } else {
                    val k = rad * 0.5522848f
                    "M ${fmt(-hw + rad)} ${fmt(-hh)} L ${fmt(hw - rad)} ${fmt(-hh)} C ${fmt(hw - rad + k)} ${fmt(-hh)} ${fmt(hw)} ${fmt(-hh + rad - k)} ${fmt(hw)} ${fmt(-hh + rad)} L ${fmt(hw)} ${fmt(hh - rad)} C ${fmt(hw)} ${fmt(hh - rad + k)} ${fmt(hw - rad + k)} ${fmt(hh)} ${fmt(hw - rad)} ${fmt(hh)} L ${fmt(-hw + rad)} ${fmt(hh)} C ${fmt(-hw + rad - k)} ${fmt(hh)} ${fmt(-hw)} ${fmt(hh - rad + k)} ${fmt(-hw)} ${fmt(hh - rad)} L ${fmt(-hw)} ${fmt(-hh + rad)} C ${fmt(-hw)} ${fmt(-hh + rad - k)} ${fmt(-hw + rad - k)} ${fmt(-hh)} ${fmt(-hw + rad)} ${fmt(-hh)} Z"
                }
            }
        }
    }

    private fun regularPolyPath(sides: Int, hw: Float, hh: Float): String {
        val sb = StringBuilder()
        for (i in 0 until sides) {
            val a = -PI / 2.0 + i * (2.0 * PI / sides)
            val px = (cos(a) * hw).toFloat()
            val py = (sin(a) * hh).toFloat()
            sb.append(if (i == 0) "M " else " L ").append(fmt(px)).append(' ').append(fmt(py))
        }
        return sb.append(" Z").toString()
    }

    private fun starPolyPath(points: Int, hw: Float, hh: Float, innerFrac: Float): String {
        val sb = StringBuilder()
        val total = points * 2
        for (i in 0 until total) {
            val a = -PI / 2.0 + i * (2.0 * PI / total)
            val f = if (i % 2 == 0) 1f else innerFrac
            val px = (cos(a) * hw * f).toFloat()
            val py = (sin(a) * hh * f).toFloat()
            sb.append(if (i == 0) "M " else " L ").append(fmt(px)).append(' ').append(fmt(py))
        }
        return sb.append(" Z").toString()
    }

    private fun toHexRgb(color: Int): String {
        return String.format(Locale.US, "#%02X%02X%02X", colorRed(color), colorGreen(color), colorBlue(color))
    }

    private fun xmlEscape(s: String): String {
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }

    private fun fmt(v: Float): String {
        val r = (v * 100f).roundToInt() / 100f
        return if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()
    }

    private val NAMED_COLORS = mapOf(
        "black" to COLOR_BLACK,
        "white" to COLOR_WHITE,
        "red" to rgb(255, 0, 0),
        "green" to rgb(0, 128, 0),
        "lime" to rgb(0, 255, 0),
        "blue" to rgb(0, 0, 255),
        "yellow" to rgb(255, 255, 0),
        "cyan" to rgb(0, 255, 255),
        "aqua" to rgb(0, 255, 255),
        "magenta" to rgb(255, 0, 255),
        "gray" to rgb(128, 128, 128),
        "grey" to rgb(128, 128, 128),
        "silver" to rgb(192, 192, 192),
        "orange" to rgb(255, 165, 0),
        "purple" to rgb(128, 0, 128),
        "pink" to rgb(255, 192, 203),
        "teal" to rgb(0, 128, 128),
        "navy" to rgb(0, 0, 128),
        "indigo" to rgb(75, 0, 130)
    )
}
