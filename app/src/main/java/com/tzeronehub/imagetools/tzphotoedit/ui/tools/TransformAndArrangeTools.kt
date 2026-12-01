package com.tzeronehub.imagetools.tzphotoedit.ui.tools

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzeronehub.imagetools.tzphotoedit.R
import com.tzeronehub.imagetools.tzphotoedit.engine.LayerTransformMath
import com.tzeronehub.imagetools.tzphotoedit.engine.RenderCacheManager
import com.tzeronehub.imagetools.tzphotoedit.engine.ShapePathBuilder
import com.tzeronehub.imagetools.tzphotoedit.model.ArrowHeadStyle
import com.tzeronehub.imagetools.tzphotoedit.model.ArrowLayer
import com.tzeronehub.imagetools.tzphotoedit.model.BoundedShapeLabel
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.FillType
import com.tzeronehub.imagetools.tzphotoedit.model.GradientFill
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.MediaImportHelper
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.model.ShapeLayer
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer
import com.tzeronehub.imagetools.tzphotoedit.ui.AdvanceDialogs
import com.tzeronehub.imagetools.tzphotoedit.ui.ThemeManager
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal fun ToolPanelHost.populateTransformAndArrangeTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?,
    proj: ProjectState
): Boolean {
    when (toolId) {
        "position" -> {
            if (sel == null) return true
            var step = 7
            buildPopupShell(body) { left ->
                addPixelLabSlider(left, "move by", 1, 60, step, { "${it}px" }) { step = it }
                val btnRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, dp(8), 0, dp(2))
                }
                btnRow.addView(createCircleIconButton(R.drawable.ic_chevron_left) {
                    getSelectedLayer()?.let { updateSelectedLayerLive(it.copyBase(x = it.x - step)) }
                })
                btnRow.addView(createCircleIconButton(R.drawable.ic_chevron_right) {
                    getSelectedLayer()?.let { updateSelectedLayerLive(it.copyBase(x = it.x + step)) }
                })
                btnRow.addView(createCircleIconButton(R.drawable.ic_chevron_up) {
                    getSelectedLayer()?.let { updateSelectedLayerLive(it.copyBase(y = it.y - step)) }
                })
                btnRow.addView(createCircleIconButton(R.drawable.ic_chevron_down) {
                    getSelectedLayer()?.let { updateSelectedLayerLive(it.copyBase(y = it.y + step)) }
                })
                left.addView(btnRow)
            }
            return true
        }

        "rel_position" -> {
            if (sel == null) return true
            buildPopupShell(body) { left ->
                fun align(target: LayerTransformMath.AlignTarget) {
                    val ab = getProject().activeArtboard()
                    getSelectedLayer()?.let { cur ->
                        val (nx, ny) = LayerTransformMath.alignLayerToCanvasBounds(
                            curX = cur.x - ab.x,
                            curY = cur.y - ab.y,
                            width = cur.width,
                            height = cur.height,
                            rotationDeg = cur.rotation,
                            canvasWidth = ab.width,
                            canvasHeight = ab.height,
                            target = target
                        )
                        updateSelectedLayerLive(cur.copyBase(x = ab.x + nx, y = ab.y + ny))
                    }
                }

                val row1 = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, dp(2), 0, dp(6))
                }
                row1.addView(createCircleIconButton(R.drawable.ic_align_edge_left) {
                    align(LayerTransformMath.AlignTarget.LEFT)
                })
                row1.addView(createCircleIconButton(R.drawable.ic_align_center_h) {
                    align(LayerTransformMath.AlignTarget.CENTER_H)
                })
                row1.addView(createCircleIconButton(R.drawable.ic_align_edge_right) {
                    align(LayerTransformMath.AlignTarget.RIGHT)
                })

                val row2 = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, dp(4), 0, dp(2))
                }
                row2.addView(createCircleIconButton(R.drawable.ic_align_edge_top) {
                    align(LayerTransformMath.AlignTarget.TOP)
                })
                row2.addView(createCircleIconButton(R.drawable.ic_align_center_v) {
                    align(LayerTransformMath.AlignTarget.CENTER_V)
                })
                row2.addView(createCircleIconButton(R.drawable.ic_align_edge_bottom) {
                    align(LayerTransformMath.AlignTarget.BOTTOM)
                })

                left.addView(row1)
                left.addView(row2)
            }
            return true
        }

        "rel_size" -> {
            val l = sel ?: return true
            val ab = proj.activeArtboard()
            val maxPct = 250
            var maintainRatio = true
            var lockedAspect = (l.width / l.height.coerceAtLeast(1f)).coerceAtLeast(0.01f)
            var wPct = ((l.width / ab.width.coerceAtLeast(1)) * 100f).roundToInt().coerceIn(1, maxPct)
            var hPct = ((l.height / ab.height.coerceAtLeast(1)) * 100f).roundToInt().coerceIn(1, maxPct)
            var syncing = false

            buildPopupShell(body, centerVertically = false) { left ->
                lateinit var wSeek: SeekBar
                lateinit var hSeek: SeekBar
                lateinit var wValTv: TextView
                lateinit var hValTv: TextView

                fun applyResize(newW: Float, newH: Float) {
                    getSelectedLayer()?.let { cur ->
                        val updated = if (cur is TextLayer) {
                            val hScale = newH / cur.height.coerceAtLeast(1f)
                            cur.copy(
                                fontSize = (cur.fontSize * hScale).coerceIn(8f, 1200f),
                                width = newW,
                                height = newH
                            )
                        } else {
                            cur.copyBase(width = newW, height = newH)
                        }
                        updateSelectedLayerLive(updated)
                    }
                }

                val d = isDark()
                val headerRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    isClickable = true
                    isSoundEffectsEnabled = false
                    setPadding(0, dp(2), 0, dp(6))
                }
                headerRow.addView(TextView(context).apply {
                    text = "Maintain Ratio : "
                    textSize = 13f
                    setTextColor(ThemeManager.textSecondary(d))
                })
                val swRatio = SwitchMaterial(context).apply {
                    isChecked = maintainRatio
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = 0
                    ThemeManager.applySwitchTheme(this, d)
                    setOnCheckedChangeListener { _, checked ->
                        maintainRatio = checked
                        if (checked) {
                            getSelectedLayer()?.let { cur ->
                                lockedAspect = (cur.width / cur.height.coerceAtLeast(1f)).coerceAtLeast(0.01f)
                            }
                        }
                    }
                }
                headerRow.addView(swRatio)
                left.addView(headerRow)

                fun applyFromWidthPct(targetW: Int) {
                    val cur = getSelectedLayer() ?: return
                    val curAb = getProject().activeArtboard()
                    val res = LayerTransformMath.resizeFromWidthPct(
                        widthPct = targetW,
                        curHeightPx = cur.height,
                        canvasWidth = curAb.width,
                        canvasHeight = curAb.height,
                        maintainRatio = maintainRatio,
                        lockedAspect = lockedAspect,
                        maxPct = maxPct
                    )
                    wPct = res.widthPct
                    hPct = res.heightPct
                    syncing = true
                    wSeek.progress = wPct - 1
                    wValTv.text = "${wPct}%"
                    if (maintainRatio) {
                        hSeek.progress = hPct - 1
                        hValTv.text = "${hPct}%"
                    }
                    syncing = false
                    applyResize(res.widthPx, res.heightPx)
                }

                fun applyFromHeightPct(targetH: Int) {
                    val cur = getSelectedLayer() ?: return
                    val curAb = getProject().activeArtboard()
                    val res = LayerTransformMath.resizeFromHeightPct(
                        heightPct = targetH,
                        curWidthPx = cur.width,
                        canvasWidth = curAb.width,
                        canvasHeight = curAb.height,
                        maintainRatio = maintainRatio,
                        lockedAspect = lockedAspect,
                        maxPct = maxPct
                    )
                    wPct = res.widthPct
                    hPct = res.heightPct
                    syncing = true
                    hSeek.progress = hPct - 1
                    hValTv.text = "${hPct}%"
                    if (maintainRatio) {
                        wSeek.progress = wPct - 1
                        wValTv.text = "${wPct}%"
                    }
                    syncing = false
                    applyResize(res.widthPx, res.heightPx)
                }

                fun buildCompactPctRow(
                    label: String,
                    initPct: Int,
                    onStep: (Int) -> Unit,
                    onBind: (SeekBar, TextView) -> Unit
                ) {
                    val block = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(0, dp(2), 0, dp(4))
                    }
                    val lblRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(2), 0, dp(2), dp(2))
                    }
                    lblRow.addView(TextView(context).apply {
                        text = "$label : "
                        textSize = 12.5f
                        setTextColor(ThemeManager.textSecondary(d))
                    })
                    val tvVal = TextView(context).apply {
                        text = "${initPct}%"
                        textSize = 12.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(accentBlue())
                    }
                    lblRow.addView(tvVal)
                    block.addView(lblRow)

                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val seek = SeekBar(context).apply {
                        max = maxPct - 1
                        progress = (initPct - 1).coerceIn(0, maxPct - 1)
                        minimumHeight = 0
                        ThemeManager.applySeekBarTheme(this, d)
                        layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f)
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                                if (fromUser && !syncing) {
                                    onStep(p + 1)
                                }
                            }
                            override fun onStartTrackingTouch(sb: SeekBar?) {
                                sb?.parent?.requestDisallowInterceptTouchEvent(true)
                                RenderCacheManager.setInteractiveDrag(true)
                            }
                            override fun onStopTrackingTouch(sb: SeekBar?) {
                                sb?.parent?.requestDisallowInterceptTouchEvent(false)
                                RenderCacheManager.setInteractiveDrag(false)
                            }
                        })
                    }
                    val btnMinus = ImageButton(context).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                        background = ThemeManager.circleButtonDrawable(context, d)
                        ThemeManager.styleOutlineCircleView(this)
                        setImageResource(R.drawable.ic_minus)
                        setColorFilter(ThemeManager.textPrimary(d))
                        setPadding(dp(6), dp(6), dp(6), dp(6))
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        setOnClickListener {
                            val next = (seek.progress + 1 - 1).coerceIn(1, maxPct)
                            onStep(next)
                        }
                    }
                    val btnPlus = ImageButton(context).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                        background = ThemeManager.circleButtonDrawable(context, d)
                        ThemeManager.styleOutlineCircleView(this)
                        setImageResource(R.drawable.ic_plus_simple)
                        setColorFilter(ThemeManager.textPrimary(d))
                        setPadding(dp(6), dp(6), dp(6), dp(6))
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        setOnClickListener {
                            val next = (seek.progress + 1 + 1).coerceIn(1, maxPct)
                            onStep(next)
                        }
                    }
                    row.addView(btnMinus)
                    row.addView(seek)
                    row.addView(btnPlus)
                    block.addView(row)
                    left.addView(block)
                    onBind(seek, tvVal)
                }

                buildCompactPctRow("width", wPct, ::applyFromWidthPct) { s, tv ->
                    wSeek = s
                    wValTv = tv
                }
                buildCompactPctRow("height", hPct, ::applyFromHeightPct) { s, tv ->
                    hSeek = s
                    hValTv = tv
                }
            }
            return true
        }

        "opacity" -> {
            val l = sel ?: return true
            buildPopupShell(body) { left ->
                addPixelLabSlider(left, "opacity", 0, 100, l.opacity, { "$it%" }) { v ->
                    getSelectedLayer()?.let { updateSelectedLayerLive(it.copyBase(opacity = v)) }
                }
            }
            return true
        }

        "rotate" -> {
            val l = sel ?: return true
            buildPopupShell(body) { left ->
                addPixelLabSlider(left, "angle", -180, 180, l.rotation.roundToInt(), { "${it}°" }) { v ->
                    getSelectedLayer()?.let { updateSelectedLayerLive(it.copyBase(rotation = v.toFloat())) }
                }
            }
            return true
        }

        "3d_rotate" -> {
            val l = sel ?: return true
            val snapDeg = { v: Int ->
                if (getProject().grid.snap) LayerTransformMath.snapAngleMagnetic(v.toFloat()).roundToInt() else v
            }
            buildPopupShell(body) { left ->
                addPixelLabSlider(left, "x axis", -360, 360, l.rotX.roundToInt(), { "${it}°" }, valueTransform = snapDeg) { v ->
                    getSelectedLayer()?.let { updateSelectedLayerLive(it.copyBase(rotX = v.toFloat())) }
                }
                addPixelLabSlider(left, "y axis", -360, 360, l.rotY.roundToInt(), { "${it}°" }, valueTransform = snapDeg) { v ->
                    getSelectedLayer()?.let { updateSelectedLayerLive(it.copyBase(rotY = v.toFloat())) }
                }
                addPixelLabSlider(left, "z axis", -360, 360, l.rotation.roundToInt(), { "${it}°" }, valueTransform = snapDeg) { v ->
                    getSelectedLayer()?.let { updateSelectedLayerLive(it.copyBase(rotation = v.toFloat())) }
                }
            }
            return true
        }

        "layer_radius" -> {
            openRadiusSheet(body, isBackground = false)
            return true
        }

        "bg_radius" -> {
            openRadiusSheet(body, isBackground = true)
            return true
        }

        "pick_shape" -> {
            val initialShape = sel as? ShapeLayer ?: run {
                val ab = proj.activeArtboard()
                val side = (min(ab.width, ab.height) * 0.36f).coerceIn(160f, 440f)
                ShapeLayer(
                    id = "shape_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                    name = "Square",
                    x = ab.x + ab.width / 2f,
                    y = ab.y + ab.height / 2f,
                    width = side,
                    height = side,
                    shapeLabel = BoundedShapeLabel.RECT
                ).also { addLayer(it) }
            }
            val d = isDark()
            buildPopupShell(body, centerVertically = false) { left ->
                lateinit var radiusSlider: SliderControl
                lateinit var previewIconView: View

                // 1. Centered Shape Selector Preview Card (opens Shape Picker Popup)
                val selectorRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, dp(2), 0, dp(6))
                }
                val selectorCard = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(dp(78), dp(54))
                    background = GradientDrawable().apply {
                        setColor(if (d) ThemeManager.cardElevatedBg(true) else Color.parseColor("#2B3445"))
                        cornerRadius = dp(5).toFloat()
                        setStroke(dp(1), if (d) ThemeManager.borderColor(true) else Color.parseColor("#3E4A5E"))
                    }
                    isClickable = true
                    isFocusable = true
                }

                previewIconView = object : View(context) {
                    override fun onDraw(canvas: Canvas) {
                        super.onDraw(canvas)
                        val cur = getSelectedLayer() as? ShapeLayer ?: initialShape
                        val activeChoiceId = AdvanceDialogs.resolveActiveChoiceId(
                            cur.shapeLabel,
                            cur.width,
                            cur.height,
                            cur.cornerRadius
                        )
                        AdvanceDialogs.drawVectorShapeIcon(
                            canvas = canvas,
                            availW = width.toFloat(),
                            availH = height.toFloat(),
                            choiceId = activeChoiceId,
                            shapeLabel = cur.shapeLabel,
                            width = cur.width,
                            height = cur.height,
                            cornerRadiusPct = cur.cornerRadius,
                            fillColor = Color.WHITE
                        )
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                        setMargins(dp(4), dp(4), dp(4), dp(4))
                    }
                }

                val chevronDivider = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(1), LinearLayout.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(Color.argb(65, 255, 255, 255))
                }
                val chevronView = object : View(context) {
                    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.FILL
                        color = Color.WHITE
                    }
                    private val tri = Path()
                    override fun onDraw(canvas: Canvas) {
                        val cx = width * 0.5f
                        val cy = height * 0.5f
                        val r = dp(4).toFloat()
                        tri.reset()
                        tri.moveTo(cx - r, cy - r * 0.45f)
                        tri.lineTo(cx + r, cy - r * 0.45f)
                        tri.lineTo(cx, cy + r * 0.65f)
                        tri.close()
                        canvas.drawPath(tri, p)
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(dp(18), LinearLayout.LayoutParams.MATCH_PARENT)
                }

                selectorCard.addView(previewIconView)
                selectorCard.addView(chevronDivider)
                selectorCard.addView(chevronView)
                selectorCard.setOnClickListener {
                    val cur = getSelectedLayer() as? ShapeLayer ?: return@setOnClickListener
                    AdvanceDialogs.showShapePickerDialog(
                        context = context,
                        currentLabel = cur.shapeLabel,
                        currentWidth = cur.width,
                        currentHeight = cur.height,
                        currentCornerRadius = cur.cornerRadius
                    ) { choice ->
                        val latest = getSelectedLayer() as? ShapeLayer ?: return@showShapePickerDialog
                        val baseSpan = max(latest.width, latest.height).coerceIn(160f, min(proj.width, proj.height).toFloat().coerceAtLeast(160f))
                        val newW: Float
                        val newH: Float
                        when {
                            choice.id == "line" -> {
                                newW = max(baseSpan, 280f)
                                newH = (newW * 0.08f).coerceIn(14f, 44f)
                            }
                            choice.isSquareVariant -> {
                                val side = if (kotlin.math.abs(latest.width - latest.height) <= max(4f, baseSpan * 0.04f)) latest.width else baseSpan
                                newW = side
                                newH = side
                            }
                            else -> {
                                newW = baseSpan
                                newH = (newW * choice.heightRatioToWidth).coerceAtLeast(36f)
                            }
                        }
                        val nextRadius = choice.defaultCornerRadius
                        updateSelectedLayerLive(
                            latest.copy(
                                shapeLabel = choice.shapeLabel,
                                name = choice.label,
                                width = newW,
                                height = newH,
                                cornerRadius = nextRadius,
                                cornerRadii = null
                            )
                        )
                        radiusSlider.setValue(nextRadius)
                        previewIconView.invalidate()
                    }
                }
                selectorRow.addView(selectorCard)
                left.addView(selectorRow)

                // 2. Radius slider (0..100%)
                radiusSlider = addPixelLabSlider(
                    left,
                    "radius",
                    0,
                    100,
                    initialShape.cornerRadius.coerceIn(0, 100),
                    { "$it%" }
                ) { v ->
                    (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                        updateSelectedLayerLive(cur.copy(cornerRadius = v, cornerRadii = null))
                        previewIconView.invalidate()
                    }
                }

                // 3. Fill Section: opacity + fill color / gradient
                left.addView(TextView(context).apply {
                    text = "Fill"
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(accentBlue())
                    setPadding(dp(2), dp(6), dp(2), dp(2))
                })

                addPixelLabSlider(
                    left,
                    "opacity",
                    0,
                    100,
                    initialShape.fillOpacity.coerceIn(0, 100),
                    { "$it%" }
                ) { v ->
                    (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                        updateSelectedLayerLive(cur.copy(fillOpacity = v))
                    }
                }

                left.addView(TextView(context).apply {
                    text = "fill color :"
                    textSize = 12.5f
                    setTextColor(ThemeManager.textSecondary(d))
                    setPadding(dp(2), dp(2), dp(2), dp(2))
                })

                addUnifiedColorSection(
                    parent = left,
                    sectionKey = "shape_inline_fill",
                    showEnableToggle = false,
                    title = null,
                    supportsGradient = true,
                    initialGradientMode = (initialShape.effectiveFillType() == FillType.GRADIENT),
                    allowImportExport = false,
                    currentColor = { (getSelectedLayer() as? ShapeLayer)?.effectiveFillColor() ?: Color.WHITE },
                    currentGradient = { (getSelectedLayer() as? ShapeLayer)?.gradient ?: GradientFill() },
                    onPickColor = { c ->
                        (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                            updateSelectedLayerLive(cur.copy(colorEnabled = true, fillType = FillType.COLOR, color = c, textureUri = null))
                        }
                    },
                    onPickGradient = { g ->
                        (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                            updateSelectedLayerLive(cur.copy(colorEnabled = true, fillType = FillType.GRADIENT, gradient = g, textureUri = null))
                        }
                    }
                )

                // 4. Stroke Section: stroke width + opacity + stroke color/gradient + 3 join buttons + blur radius
                left.addView(TextView(context).apply {
                    text = "Stroke"
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(accentBlue())
                    setPadding(dp(2), dp(8), dp(2), dp(2))
                })

                val initStrokeW = if (initialShape.stroke.enabled) initialShape.stroke.width.roundToInt().coerceIn(0, 100) else 0
                addPixelLabSlider(
                    left,
                    "stroke width",
                    0,
                    100,
                    initStrokeW,
                    { "$it" }
                ) { v ->
                    (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                        updateSelectedLayerLive(
                            cur.copy(stroke = cur.stroke.copy(enabled = v > 0, width = v.toFloat()))
                        )
                    }
                }

                addPixelLabSlider(
                    left,
                    "opacity",
                    0,
                    100,
                    initialShape.stroke.opacity.coerceIn(0, 100),
                    { "$it%" }
                ) { v ->
                    (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                        updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(opacity = v)))
                    }
                }

                left.addView(TextView(context).apply {
                    text = "stroke color :"
                    textSize = 12.5f
                    setTextColor(ThemeManager.textSecondary(d))
                    setPadding(dp(2), dp(2), dp(2), dp(2))
                })

                addUnifiedColorSection(
                    parent = left,
                    sectionKey = "shape_inline_stroke",
                    showEnableToggle = false,
                    title = null,
                    supportsGradient = true,
                    initialGradientMode = (initialShape.stroke.fillType == FillType.GRADIENT),
                    allowImportExport = false,
                    currentColor = { (getSelectedLayer() as? ShapeLayer)?.stroke?.color ?: Color.BLACK },
                    currentGradient = { (getSelectedLayer() as? ShapeLayer)?.stroke?.gradient ?: GradientFill() },
                    onPickColor = { c ->
                        (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                            updateSelectedLayerLive(
                                cur.copy(
                                    stroke = cur.stroke.copy(
                                        enabled = cur.stroke.width > 0f,
                                        fillType = FillType.COLOR,
                                        color = c
                                    )
                                )
                            )
                        }
                    },
                    onPickGradient = { g ->
                        (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                            updateSelectedLayerLive(
                                cur.copy(
                                    stroke = cur.stroke.copy(
                                        enabled = cur.stroke.width > 0f,
                                        fillType = FillType.GRADIENT,
                                        gradient = g
                                    )
                                )
                            )
                        }
                    }
                )

                // 3 Stroke Join Style Buttons (Round / Bevel / Miter)
                val joinRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, dp(6), 0, dp(4))
                }
                val joinButtons = mutableListOf<View>()
                fun syncJoinButtons() {
                    val curJoin = ((getSelectedLayer() as? ShapeLayer)?.stroke?.joinStyle ?: 0).coerceIn(0, 2)
                    val activeFill = if (d) Color.parseColor("#2F6BFF") else Color.parseColor("#1E88E5")
                    val offFill = ThemeManager.cardBg(d)
                    val offStroke = ThemeManager.borderColor(d)
                    for (idx in joinButtons.indices) {
                        val active = idx == curJoin
                        val v = joinButtons[idx]
                        v.background = GradientDrawable().apply {
                            setColor(if (active) activeFill else offFill)
                            cornerRadius = dp(4).toFloat()
                            setStroke(dp(1), if (active) activeFill else offStroke)
                        }
                        v.tag = active
                        v.invalidate()
                    }
                }
                for (joinIdx in 0..2) {
                    val btn = object : View(context) {
                        private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.STROKE
                            strokeWidth = dp(4).toFloat()
                        }
                        private val cornerPath = Path()
                        override fun onDraw(canvas: Canvas) {
                            super.onDraw(canvas)
                            val active = (tag as? Boolean) == true
                            strokeP.color = if (active) Color.WHITE else ThemeManager.textPrimary(d)
                            val l = width * 0.28f
                            val r = width * 0.72f
                            val t = height * 0.28f
                            val b = height * 0.78f
                            when (joinIdx) {
                                0 -> {
                                    // Round Join arch
                                    strokeP.strokeCap = Paint.Cap.ROUND
                                    strokeP.strokeJoin = Paint.Join.ROUND
                                    cornerPath.reset()
                                    cornerPath.moveTo(l, b)
                                    cornerPath.lineTo(l, t + height * 0.14f)
                                    cornerPath.quadTo(l, t, l + width * 0.14f, t)
                                    cornerPath.lineTo(r - width * 0.14f, t)
                                    cornerPath.quadTo(r, t, r, t + height * 0.14f)
                                    cornerPath.lineTo(r, b)
                                    canvas.drawPath(cornerPath, strokeP)
                                }
                                1 -> {
                                    // Bevel Join chamfered bars
                                    strokeP.strokeCap = Paint.Cap.BUTT
                                    strokeP.strokeJoin = Paint.Join.BEVEL
                                    cornerPath.reset()
                                    cornerPath.moveTo(l, b)
                                    cornerPath.lineTo(l, t + height * 0.16f)
                                    cornerPath.lineTo(l + width * 0.16f, t)
                                    cornerPath.lineTo(r - width * 0.16f, t)
                                    cornerPath.lineTo(r, t + height * 0.16f)
                                    cornerPath.lineTo(r, b)
                                    canvas.drawPath(cornerPath, strokeP)
                                }
                                else -> {
                                    // Miter Join square corner
                                    strokeP.strokeCap = Paint.Cap.SQUARE
                                    strokeP.strokeJoin = Paint.Join.MITER
                                    cornerPath.reset()
                                    cornerPath.moveTo(l, b)
                                    cornerPath.lineTo(l, t)
                                    cornerPath.lineTo(r, t)
                                    cornerPath.lineTo(r, b)
                                    canvas.drawPath(cornerPath, strokeP)
                                }
                            }
                        }
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(dp(38), dp(34)).apply {
                            setMargins(dp(3), 0, dp(3), 0)
                        }
                        setOnClickListener {
                            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                                updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(joinStyle = joinIdx)))
                                syncJoinButtons()
                            }
                        }
                    }
                    joinButtons.add(btn)
                    joinRow.addView(btn)
                }
                syncJoinButtons()
                left.addView(joinRow)

                // Blur Radius slider (0..25)
                addPixelLabSlider(
                    left,
                    "blur radius",
                    0,
                    25,
                    initialShape.stroke.blurRadius.roundToInt().coerceIn(0, 25),
                    { "$it" }
                ) { v ->
                    (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                        updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(blurRadius = v.toFloat())))
                    }
                }
            }
            return true
        }

        "arrow_edit" -> {
            val al = sel as? ArrowLayer ?: return true
            buildPopupShell(body) { left ->
                fun addSelectableArrowStyleRow(
                    labelPrefix: String,
                    getCurStyle: (ArrowLayer) -> ArrowHeadStyle,
                    onSelect: (ArrowLayer, ArrowHeadStyle) -> ArrowLayer
                ) {
                    val hs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
                    bindScrollMemory("pills_arrow_${labelPrefix.lowercase()}", hs)
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(3), 0, dp(3))
                    }
                    val pills = mutableListOf<Pair<ArrowHeadStyle, TextView>>()
                    fun syncPills() {
                        val curStyle = (getSelectedLayer() as? ArrowLayer)?.let(getCurStyle)
                        for ((st, tv) in pills) {
                            val active = (st == curStyle)
                            tv.setTextColor(ThemeManager.pillTextColor(isDark(), active))
                            tv.background = cardPillDrawable(active)
                        }
                    }
                    for (style in ArrowHeadStyle.entries) {
                        val tv = TextView(context).apply {
                            text = "$labelPrefix: ${style.name}"
                            textSize = 12f
                            typeface = Typeface.DEFAULT_BOLD
                            gravity = Gravity.CENTER
                            setPadding(dp(14), dp(8), dp(14), dp(8))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
                            setOnClickListener {
                                (getSelectedLayer() as? ArrowLayer)?.let { cur ->
                                    updateSelectedLayerLive(onSelect(cur, style))
                                    syncPills()
                                }
                            }
                        }
                        pills.add(style to tv)
                        row.addView(tv)
                    }
                    syncPills()
                    hs.addView(row)
                    left.addView(hs)
                }

                fun applyArrowGeometryUpdate(updated: ArrowLayer) {
                    val strokeW = if (updated.stroke.enabled) updated.stroke.width else 0f
                    val fittedH = ShapePathBuilder.computeArrowBoundsHeight(
                        updated.stemWidth,
                        updated.headSize,
                        updated.startStyle,
                        updated.endStyle,
                        strokeW
                    )
                    updateSelectedLayerLive(updated.copy(height = fittedH))
                }

                addSelectableArrowStyleRow("End", { it.endStyle }) { cur, st ->
                    val next = cur.copy(endStyle = st)
                    val strokeW = if (next.stroke.enabled) next.stroke.width else 0f
                    next.copy(
                        height = ShapePathBuilder.computeArrowBoundsHeight(
                            next.stemWidth, next.headSize, next.startStyle, next.endStyle, strokeW
                        )
                    )
                }
                addSelectableArrowStyleRow("Start", { it.startStyle }) { cur, st ->
                    val next = cur.copy(startStyle = st)
                    val strokeW = if (next.stroke.enabled) next.stroke.width else 0f
                    next.copy(
                        height = ShapePathBuilder.computeArrowBoundsHeight(
                            next.stemWidth, next.headSize, next.startStyle, next.endStyle, strokeW
                        )
                    )
                }
                addPixelLabSlider(left, "stem width", 4, 60, al.stemWidth.toInt(), { "${it}px" }) { v ->
                    (getSelectedLayer() as? ArrowLayer)?.let { applyArrowGeometryUpdate(it.copy(stemWidth = v.toFloat())) }
                }
                addPixelLabSlider(left, "head size", 16, 120, al.headSize.toInt(), { "${it}px" }) { v ->
                    (getSelectedLayer() as? ArrowLayer)?.let { applyArrowGeometryUpdate(it.copy(headSize = v.toFloat())) }
                }
            }
            return true
        }
    }
    return false
}

internal fun ToolPanelHost.openRadiusSheet(body: LinearLayout, isBackground: Boolean = false) {
    val proj = getProject()
    val activeAb = proj.activeArtboard()
    val layer = if (isBackground) null else getSelectedLayer()
    val isImage = layer is ImageLayer
    val isRectShape = layer is ShapeLayer && layer.shapeLabel == BoundedShapeLabel.RECT
    if (!isBackground && !isImage && !isRectShape) return

    val maxR = if (isBackground) {
        (min(activeAb.width, activeAb.height) / 2f).roundToInt().coerceAtLeast(1)
    } else {
        (min(layer!!.width, layer.height) / 2f).roundToInt().coerceAtLeast(1)
    }

    val radii = when {
        isBackground -> activeAb.background.cornerRadii.toMutableList()
        layer is ImageLayer -> layer.cornerRadii.toMutableList()
        layer is ShapeLayer -> (layer.cornerRadii ?: listOf(0f, 0f, 0f, 0f)).toMutableList()
        else -> mutableListOf(0f, 0f, 0f, 0f)
    }
    while (radii.size < 4) radii.add(0f)

    val enabled = when {
        isBackground -> activeAb.background.cornerEnabled.toMutableList()
        layer is ImageLayer -> layer.cornerEnabled.toMutableList()
        layer is ShapeLayer -> layer.cornerEnabled.toMutableList()
        else -> mutableListOf(true, true, true, true)
    }
    while (enabled.size < 4) enabled.add(true)

    var locked = when {
        isBackground -> activeAb.background.cornerLocked
        layer is ImageLayer -> layer.cornerLocked
        layer is ShapeLayer -> layer.cornerLocked
        else -> true
    }

    fun applyRadiusChanges() {
        if (isBackground) {
            val curProj = getProject()
            updateProjectLive(
                curProj.withActiveArtboardUpdated { ab ->
                    ab.copy(
                        background = ab.background.copy(
                            cornerRadii = radii.toList(),
                            cornerEnabled = enabled.toList(),
                            cornerLocked = locked
                        )
                    )
                }
            )
            return
        }
        when (val cur = getSelectedLayer()) {
            is ImageLayer -> updateSelectedLayerLive(
                cur.copy(
                    cornerRadii = radii.toList(),
                    cornerEnabled = enabled.toList(),
                    cornerLocked = locked
                )
            )
            is ShapeLayer -> updateSelectedLayerLive(
                cur.copy(
                    cornerRadii = radii.toList(),
                    cornerEnabled = enabled.toList(),
                    cornerLocked = locked
                )
            )
            else -> Unit
        }
    }

    val container = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isFocusable = false
        isSoundEffectsEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
        setBackgroundColor(sheetBg())
        setPadding(dp(8), dp(4), dp(8), dp(4))
    }

    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isSoundEffectsEnabled = false
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(34))
        setPadding(dp(4), 0, dp(2), dp(2))
    }

    val d = isDark()
    val radiusBlue = if (d) Color.parseColor("#2F6BFF") else Color.parseColor("#1E88E5")
    val iconView = ImageView(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
        setImageResource(R.drawable.ic_radius)
        setColorFilter(ThemeManager.textPrimary(d))
    }
    header.addView(iconView)
    header.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })

    val lockBtn = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(46), dp(26)).apply { marginEnd = dp(8) }
    }
    val lockIcon = ImageView(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(14), dp(14))
    }
    lockBtn.addView(lockIcon)

    fun refreshLockUi() {
        lockBtn.background = GradientDrawable().apply {
            setColor(if (locked) radiusBlue else ThemeManager.borderColor(d))
            cornerRadius = dp(999).toFloat()
        }
        lockIcon.setImageResource(if (locked) R.drawable.ic_lock else R.drawable.ic_unlock)
        lockIcon.setColorFilter(if (locked) Color.WHITE else ThemeManager.textPrimary(d))
    }
    refreshLockUi()

    val resetBtn = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(8) }
        background = null
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(R.drawable.ic_reset)
        setColorFilter(ThemeManager.textPrimary(d))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(4), dp(4), dp(4), dp(4))
    }

    val checkCircleBtn = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (d) radiusBlue else sageColBg())
        }
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(R.drawable.ic_check)
        setColorFilter(Color.WHITE)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(7), dp(7), dp(7), dp(7))
        setOnClickListener { commitCurrentTool() }
    }

    header.addView(lockBtn)
    header.addView(resetBtn)
    header.addView(checkCircleBtn)
    container.addView(header)

    val seekBars = arrayOfNulls<SeekBar>(4)
    val valLabels = arrayOfNulls<TextView>(4)
    val switches = arrayOfNulls<SwitchMaterial>(4)
    var updatingUi = false

    fun syncCardControls() {
        updatingUi = true
        for (i in 0..3) {
            val r = radii[i].roundToInt().coerceIn(0, maxR)
            seekBars[i]?.progress = r
            seekBars[i]?.isEnabled = enabled[i]
            valLabels[i]?.text = r.toString()
            switches[i]?.isChecked = enabled[i]
        }
        updatingUi = false
    }

    val switchThumbStates = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(Color.WHITE, Color.WHITE)
    )
    val switchTrackStates = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(radiusBlue, if (d) Color.parseColor("#3F3F46") else Color.parseColor("#B0BEC5"))
    )

    fun buildCornerCard(cornerIdx: Int): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = false
            isSoundEffectsEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                setMargins(dp(3), dp(2), dp(3), dp(2))
            }
            background = GradientDrawable().apply {
                setColor(ThemeManager.cardBg(d))
                cornerRadius = dp(6).toFloat()
                setStroke(dp(1), ThemeManager.borderColor(d))
            }
            setPadding(dp(7), dp(3), dp(7), dp(3))
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isSoundEffectsEnabled = false
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val diagram = object : View(context) {
            private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (d) Color.parseColor("#6B7280") else Color.parseColor("#B0B7C3")
                style = Paint.Style.STROKE
                strokeWidth = 1.6f * context.resources.displayMetrics.density
            }
            private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = radiusBlue
                style = Paint.Style.STROKE
                strokeWidth = 2.2f * context.resources.displayMetrics.density
                strokeCap = Paint.Cap.ROUND
            }
            private val rect = RectF()
            private val arcRect = RectF()
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val pad = 2.5f * context.resources.displayMetrics.density
                val r = 5f * context.resources.displayMetrics.density
                rect.set(pad, pad, width - pad, height - pad)
                canvas.drawRoundRect(rect, r, r, basePaint)
                val dia = r * 2f
                when (cornerIdx) {
                    0 -> arcRect.set(rect.left, rect.top, rect.left + dia, rect.top + dia)
                    1 -> arcRect.set(rect.right - dia, rect.top, rect.right, rect.top + dia)
                    2 -> arcRect.set(rect.right - dia, rect.bottom - dia, rect.right, rect.bottom)
                    else -> arcRect.set(rect.left, rect.bottom - dia, rect.left + dia, rect.bottom)
                }
                val startAngle = when (cornerIdx) {
                    0 -> 180f
                    1 -> 270f
                    2 -> 0f
                    else -> 90f
                }
                canvas.drawArc(arcRect, startAngle, 90f, false, activePaint)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(17), dp(17))
        }
        topRow.addView(diagram)
        topRow.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })

        val swWrap = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(20))
            clipChildren = false
            clipToPadding = false
        }
        val sw = SwitchMaterial(context).apply {
            isChecked = enabled[cornerIdx]
            scaleX = 0.74f
            scaleY = 0.74f
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            thumbTintList = switchThumbStates
            trackTintList = switchTrackStates
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            setOnCheckedChangeListener { _, isChecked ->
                if (updatingUi) return@setOnCheckedChangeListener
                enabled[cornerIdx] = isChecked
                syncCardControls()
                applyRadiusChanges()
            }
        }
        swWrap.addView(sw)
        switches[cornerIdx] = sw
        topRow.addView(swWrap)
        card.addView(topRow)

        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isSoundEffectsEnabled = false
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val tvVal = TextView(context).apply {
            text = radii[cornerIdx].roundToInt().toString()
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(d))
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(28), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val sb = SeekBar(context).apply {
            max = maxR
            progress = radii[cornerIdx].roundToInt().coerceIn(0, maxR)
            isEnabled = enabled[cornerIdx]
            minimumHeight = 0
            thumbTintList = ColorStateList.valueOf(radiusBlue)
            progressTintList = ColorStateList.valueOf(radiusBlue)
            progressBackgroundTintList = ColorStateList.valueOf(ThemeManager.seekTrackColor(d))
            setPadding(dp(6), 0, dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(22), 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser || updatingUi) return
                    if (locked) {
                        for (i in 0..3) radii[i] = p.toFloat()
                    } else {
                        radii[cornerIdx] = p.toFloat()
                    }
                    syncCardControls()
                    applyRadiusChanges()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {
                    s?.parent?.requestDisallowInterceptTouchEvent(true)
                    RenderCacheManager.setInteractiveDrag(true)
                }
                override fun onStopTrackingTouch(s: SeekBar?) {
                    s?.parent?.requestDisallowInterceptTouchEvent(false)
                    RenderCacheManager.setInteractiveDrag(false)
                }
            })
        }
        seekBars[cornerIdx] = sb
        valLabels[cornerIdx] = tvVal
        bottomRow.addView(sb)
        bottomRow.addView(tvVal)
        card.addView(bottomRow)

        return card
    }

    val row1 = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
    }
    row1.addView(buildCornerCard(0))
    row1.addView(buildCornerCard(1))

    val row2 = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
    }
    row2.addView(buildCornerCard(3))
    row2.addView(buildCornerCard(2))

    lockBtn.setOnClickListener {
        locked = !locked
        if (locked) {
            val baseVal = radii[0]
            for (i in 0..3) radii[i] = baseVal
            syncCardControls()
        }
        refreshLockUi()
        applyRadiusChanges()
    }

    resetBtn.setOnClickListener {
        ThemeManager.animateResetSpin(resetBtn)
        for (i in 0..3) {
            radii[i] = 0f
            enabled[i] = true
        }
        syncCardControls()
        applyRadiusChanges()
    }

    container.addView(row1)
    container.addView(row2)
    body.addView(container)
}
