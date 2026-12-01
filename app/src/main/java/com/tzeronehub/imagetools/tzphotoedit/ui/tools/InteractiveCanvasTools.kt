package com.tzeronehub.imagetools.tzphotoedit.ui.tools

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzeronehub.imagetools.tzphotoedit.R
import com.tzeronehub.imagetools.tzphotoedit.engine.BrushEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.CutoutEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.EyedropperStateLogic
import com.tzeronehub.imagetools.tzphotoedit.engine.RetouchEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.WarpEngine
import com.tzeronehub.imagetools.tzphotoedit.model.ArrowLayer
import com.tzeronehub.imagetools.tzphotoedit.model.BackgroundType
import com.tzeronehub.imagetools.tzphotoedit.model.BezierLayer
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.DrawPoint
import com.tzeronehub.imagetools.tzphotoedit.model.FillType
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.ShapeLayer
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer
import com.tzeronehub.imagetools.tzphotoedit.ui.AdvanceDialogs
import com.tzeronehub.imagetools.tzphotoedit.ui.ColorAndGradientDialogs
import com.tzeronehub.imagetools.tzphotoedit.ui.PixelLoupeDrawer
import com.tzeronehub.imagetools.tzphotoedit.ui.ThemeManager
import com.tzeronehub.imagetools.tzphotoedit.view.CanvasStageView
import kotlin.math.roundToInt

internal fun ToolPanelHost.populateInteractiveCanvasTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?
): Boolean {
    when (toolId) {
        "layer_mask" -> {
            val (en, inv) = when (sel) {
                is TextLayer -> sel.maskEnabled to sel.maskInvert
                is ShapeLayer -> sel.maskEnabled to sel.maskInvert
                is ImageLayer -> sel.maskEnabled to sel.maskInvert
                else -> return true
            }
            buildPopupShell(body, centerVertically = false) { left ->
                val content = addEnabledSection(left, en) { checked ->
                    when (val cur = getSelectedLayer()) {
                        is TextLayer -> updateSelectedLayerLive(cur.copy(maskEnabled = checked))
                        is ShapeLayer -> updateSelectedLayerLive(cur.copy(maskEnabled = checked))
                        is ImageLayer -> updateSelectedLayerLive(cur.copy(maskEnabled = checked))
                        else -> Unit
                    }
                }
                addPillButtonRow(
                    content,
                    listOf(
                        (if (inv) "Mode: Out (Inverted)" else "Mode: In") to {
                            when (val cur = getSelectedLayer()) {
                                is TextLayer -> updateSelectedLayerLive(cur.copy(maskInvert = !cur.maskInvert))
                                is ShapeLayer -> updateSelectedLayerLive(cur.copy(maskInvert = !cur.maskInvert))
                                is ImageLayer -> updateSelectedLayerLive(cur.copy(maskInvert = !cur.maskInvert))
                                else -> Unit
                            }
                        },
                        "Undo Point" to {
                            when (val cur = getSelectedLayer()) {
                                is TextLayer -> updateSelectedLayerLive(cur.copy(maskPoints = cur.maskPoints.dropLast(1)))
                                is ShapeLayer -> updateSelectedLayerLive(cur.copy(maskPoints = cur.maskPoints.dropLast(1)))
                                is ImageLayer -> updateSelectedLayerLive(cur.copy(maskPoints = cur.maskPoints.dropLast(1)))
                                else -> Unit
                            }
                        },
                        "Clear Mask" to {
                            when (val cur = getSelectedLayer()) {
                                is TextLayer -> updateSelectedLayerLive(cur.copy(maskEnabled = false, maskPoints = emptyList()))
                                is ShapeLayer -> updateSelectedLayerLive(cur.copy(maskEnabled = false, maskPoints = emptyList()))
                                is ImageLayer -> updateSelectedLayerLive(cur.copy(maskEnabled = false, maskPoints = emptyList()))
                                else -> Unit
                            }
                        }
                    )
                )
            }
            return true
        }

        "layer_perspective" -> {
            val en = when (sel) {
                is TextLayer -> sel.perspectiveEnabled
                is ShapeLayer -> sel.perspectiveEnabled
                is ImageLayer -> sel.perspectiveEnabled
                else -> return true
            }
            buildPopupShell(body, centerVertically = false) { left ->
                val content = addEnabledSection(left, en) { checked ->
                    when (val cur = getSelectedLayer()) {
                        is TextLayer -> updateSelectedLayerLive(cur.copy(perspectiveEnabled = checked))
                        is ShapeLayer -> updateSelectedLayerLive(cur.copy(perspectiveEnabled = checked))
                        is ImageLayer -> updateSelectedLayerLive(cur.copy(perspectiveEnabled = checked))
                        else -> Unit
                    }
                }
                addPillButtonRow(
                    content,
                    listOf(
                        "Reset Corners" to {
                            val reset = listOf(
                                DrawPoint(0f, 0f),
                                DrawPoint(1f, 0f),
                                DrawPoint(1f, 1f),
                                DrawPoint(0f, 1f)
                            )
                            when (val cur = getSelectedLayer()) {
                                is TextLayer -> updateSelectedLayerLive(cur.copy(perspectiveEnabled = false, perspectivePoints = reset))
                                is ShapeLayer -> updateSelectedLayerLive(cur.copy(perspectiveEnabled = false, perspectivePoints = reset))
                                is ImageLayer -> updateSelectedLayerLive(cur.copy(perspectiveEnabled = false, perspectivePoints = reset))
                                else -> Unit
                            }
                        }
                    )
                )
            }
            return true
        }

        "bezier_edit" -> {
            val bl = sel as? BezierLayer ?: return true
            buildPopupShell(body, centerVertically = false) { left ->
                val modeHs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
                bindScrollMemory("pills_bezier_edit", modeHs)
                val modeRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(2), 0, dp(4))
                }
                fun rebuildBezierPills() {
                    modeRow.removeAllViews()
                    val cur = getSelectedLayer() as? BezierLayer ?: return
                    val mode = canvasStage.bezierActionMode
                    val pills = listOf(
                        Triple("Add Point", mode == 0) {
                            canvasStage.bezierActionMode = 0
                            canvasStage.invalidate()
                            rebuildBezierPills()
                        },
                        Triple("Drag Point", mode == 1) {
                            canvasStage.bezierActionMode = 1
                            canvasStage.invalidate()
                            rebuildBezierPills()
                        },
                        Triple("Move Shape", mode == 2) {
                            canvasStage.bezierActionMode = 2
                            canvasStage.invalidate()
                            rebuildBezierPills()
                        },
                        Triple(if (cur.closed) "Closed ✓" else "Close Path", cur.closed) {
                            val nextClosed = !cur.closed
                            val next = cur.copy(closed = nextClosed)
                            val bounded = if (next.anchors.size >= 2) CanvasStageView.recomputeBezierBounds(next) else next
                            updateSelectedLayerLive(bounded)
                            rebuildBezierPills()
                        },
                        Triple(if (cur.fillEnabled) "Fill On ✓" else "Fill", cur.fillEnabled) {
                            updateSelectedLayerLive(cur.copy(fillEnabled = !cur.fillEnabled))
                            rebuildBezierPills()
                        },
                        Triple("Undo Point", false) {
                            if (cur.anchors.isNotEmpty()) {
                                val trimmed = cur.anchors.dropLast(1)
                                val next = cur.copy(
                                    anchors = trimmed,
                                    closed = if (trimmed.size < 3) false else cur.closed
                                )
                                val bounded = if (next.anchors.size >= 2) CanvasStageView.recomputeBezierBounds(next) else next
                                updateSelectedLayerLive(bounded)
                                rebuildBezierPills()
                            }
                        }
                    )
                    for ((label, isAct, act) in pills) {
                        modeRow.addView(TextView(context).apply {
                            text = label
                            textSize = 12f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(ThemeManager.pillTextColor(isDark(), isAct))
                            gravity = Gravity.CENTER
                            background = cardPillDrawable(isAct)
                            elevation = dp(1).toFloat()
                            setPadding(dp(13), dp(7), dp(13), dp(7))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
                            setOnClickListener { act() }
                        })
                    }
                }
                rebuildBezierPills()
                modeHs.addView(modeRow)
                left.addView(modeHs)
                addPixelLabSlider(left, "stroke width", 1, 36, bl.stroke.width.toInt(), { "${it}px" }) { v ->
                    (getSelectedLayer() as? BezierLayer)?.let {
                        updateSelectedLayerLive(it.copy(stroke = it.stroke.copy(enabled = true, width = v.toFloat())))
                    }
                }
                addPixelLabSlider(left, "stroke opacity", 0, 100, bl.stroke.opacity, { "$it%" }) { v ->
                    (getSelectedLayer() as? BezierLayer)?.let {
                        updateSelectedLayerLive(it.copy(stroke = it.stroke.copy(enabled = true, opacity = v)))
                    }
                }
                addUnifiedColorSection(
                    parent = left,
                    sectionKey = "bezier_edit",
                    showEnableToggle = false,
                    title = "Bezier Color",
                    supportsGradient = true,
                    initialGradientMode = bl.fillType == FillType.GRADIENT,
                    currentColor = { (getSelectedLayer() as? BezierLayer)?.color ?: bl.color },
                    currentGradient = { (getSelectedLayer() as? BezierLayer)?.gradient ?: bl.gradient },
                    onPickColor = { c ->
                        (getSelectedLayer() as? BezierLayer)?.let {
                            updateSelectedLayerLive(it.copy(fillType = FillType.COLOR, color = c, stroke = it.stroke.copy(color = c)))
                        }
                    },
                    onPickGradient = { g ->
                        (getSelectedLayer() as? BezierLayer)?.let {
                            updateSelectedLayerLive(it.copy(fillEnabled = true, fillType = FillType.GRADIENT, gradient = g))
                        }
                    }
                )
            }
            return true
        }

        "img_eraser" -> {
            if (sel !is ImageLayer) return true
            val eraserCfg = canvasStage.imageEraserConfig
            eraserCfg.eraser = true
            canvasStage.toolMode = CanvasStageView.StageToolMode.BITMAP_ERASER

            buildPopupShell(body, centerVertically = true) { left ->
                val d = isDark()
                val cardBgCol = ThemeManager.cardBg(d)
                val borderCol = ThemeManager.borderColor(d)
                val txtPri = ThemeManager.textPrimary(d)
                val previewTint = Color.parseColor("#EF4444")
                val curPreset = BrushEngine.presetOf(eraserCfg.presetId)

                val topRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, dp(6))
                }

                val presetBtn = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = GradientDrawable().apply {
                        setColor(cardBgCol)
                        cornerRadius = dp(7).toFloat()
                        setStroke(dp(1), borderCol)
                    }
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                        marginEnd = dp(6)
                    }
                }
                val ivPresetPreview = ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(22)).apply { marginEnd = dp(6) }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageBitmap(BrushEngine.drawBrushStrokePreview(dp(44), dp(22), curPreset, previewTint, eraserCfg.hardness))
                }
                val tvPresetName = TextView(context).apply {
                    text = curPreset.name
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(txtPri)
                    isSingleLine = true
                }
                presetBtn.addView(ivPresetPreview)
                presetBtn.addView(tvPresetName)
                topRow.addView(presetBtn)

                lateinit var hardnessCtrl: SliderControl

                fun updateEraserVisuals() {
                    val activePreset = BrushEngine.presetOf(eraserCfg.presetId)
                    ivPresetPreview.setImageBitmap(
                        BrushEngine.drawBrushStrokePreview(dp(44), dp(22), activePreset, previewTint, eraserCfg.hardness)
                    )
                    tvPresetName.text = activePreset.name
                }

                fun showLiveEraserPreview() {
                    cancelHideBrushPreview()
                    canvasStage.showBrushCenterPreview(eraserCfg.width, "${eraserCfg.width.roundToInt()} px")
                    scheduleHideBrushPreview()
                }

                presetBtn.setOnClickListener {
                    AdvanceDialogs.showBrushPickerDialog(context, eraserCfg.presetId, previewTint) { picked ->
                        eraserCfg.presetId = picked.id
                        eraserCfg.hardness = picked.defaultHardness
                        eraserCfg.eraser = true
                        hardnessCtrl.setValue(picked.defaultHardness)
                        canvasStage.toolMode = CanvasStageView.StageToolMode.BITMAP_ERASER
                        updateEraserVisuals()
                        showLiveEraserPreview()
                    }
                }

                val btnUndo = TextView(context).apply {
                    text = "Undo Erase"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(txtPri)
                    background = GradientDrawable().apply {
                        setColor(cardBgCol)
                        cornerRadius = dp(7).toFloat()
                        setStroke(dp(1), borderCol)
                    }
                    gravity = Gravity.CENTER
                    setPadding(dp(9), dp(6), dp(9), dp(6))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply {
                        marginEnd = dp(6)
                    }
                    setOnClickListener {
                        (getSelectedLayer() as? ImageLayer)?.let {
                            updateSelectedLayerLive(it.copy(eraserStrokes = it.eraserStrokes.dropLast(1)))
                        }
                    }
                }
                topRow.addView(btnUndo)

                val btnReset = TextView(context).apply {
                    text = "Reset"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.dangerColor(d))
                    background = GradientDrawable().apply {
                        setColor(cardBgCol)
                        cornerRadius = dp(7).toFloat()
                        setStroke(dp(1), borderCol)
                    }
                    gravity = Gravity.CENTER
                    setPadding(dp(9), dp(6), dp(9), dp(6))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
                    setOnClickListener {
                        (getSelectedLayer() as? ImageLayer)?.let {
                            updateSelectedLayerLive(it.copy(eraserStrokes = emptyList()))
                        }
                    }
                }
                topRow.addView(btnReset)
                left.addView(topRow)

                addPixelLabSlider(
                    parent = left,
                    label = "size",
                    min = 1,
                    max = 300,
                    current = eraserCfg.width.roundToInt(),
                    formatValue = { "${it}px" },
                    onStopTracking = { scheduleHideBrushPreview() }
                ) { v ->
                    eraserCfg.width = v.toFloat()
                    showLiveEraserPreview()
                }
                hardnessCtrl = addPixelLabSlider(
                    parent = left,
                    label = "hardness",
                    min = 0,
                    max = 100,
                    current = eraserCfg.hardness,
                    formatValue = { "$it%" },
                    onStopTracking = { scheduleHideBrushPreview() }
                ) { v ->
                    eraserCfg.hardness = v
                    updateEraserVisuals()
                    showLiveEraserPreview()
                }
                addPixelLabSlider(
                    parent = left,
                    label = "opacity",
                    min = 1,
                    max = 100,
                    current = eraserCfg.opacity,
                    formatValue = { "$it%" },
                    onStopTracking = { scheduleHideBrushPreview() }
                ) { v ->
                    eraserCfg.opacity = v
                    showLiveEraserPreview()
                }
                addPixelLabSlider(
                    parent = left,
                    label = "flow",
                    min = 1,
                    max = 100,
                    current = eraserCfg.flow,
                    formatValue = { "$it%" },
                    onStopTracking = { scheduleHideBrushPreview() }
                ) { v ->
                    eraserCfg.flow = v
                    showLiveEraserPreview()
                }
            }
            return true
        }

        "eyedropper", "bg_eyedropper" -> {
            val isBgEyedropper = (toolId == "bg_eyedropper" || getSelectedLayer() == null)
            buildPopupShell(body, centerVertically = false) { left ->
                val d = isDark()
                val enabledHint = if (isBgEyedropper) {
                    "Drag canvas to pick and apply background color"
                } else {
                    "Drag canvas to pick color (tap Apply / ✓ to commit)"
                }

                fun applyPickedColorToTarget(picked: Int) {
                    if (isBgEyedropper) {
                        val p = getProject()
                        updateProjectLive(p.withActiveArtboardUpdated { ab ->
                            ab.copy(background = EyedropperStateLogic.applyPickedColorToBackground(ab.background, picked))
                        })
                    } else {
                        val cur = getSelectedLayer() ?: return
                        updateSelectedLayerLive(EyedropperStateLogic.applyPickedColorToLayer(cur, picked))
                    }
                }

                fun disableAppliedColor() {
                    if (isBgEyedropper) {
                        val p = getProject()
                        updateProjectLive(p.withActiveArtboardUpdated { ab ->
                            ab.copy(background = EyedropperStateLogic.disableBackgroundColor(ab.background))
                        })
                    } else {
                        val cur = getSelectedLayer() ?: return
                        updateSelectedLayerLive(EyedropperStateLogic.disableLayerColor(cur))
                    }
                }

                val initEnabled = EyedropperStateLogic.isTargetColorEnabled(
                    isBackground = isBgEyedropper,
                    background = getProject().activeArtboard().background,
                    layer = getSelectedLayer()
                )
                val targetInitialColor = EyedropperStateLogic.initialTargetColor(
                    isBackground = isBgEyedropper,
                    background = getProject().activeArtboard().background,
                    layer = getSelectedLayer(),
                    fallbackColor = lastEyedropperColor
                )
                lastEyedropperColor = targetInitialColor
                var currentPickedColor = targetInitialColor
                var userPickedInSession = false

                val enableRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(36)
                    )
                    setPadding(dp(2), 0, dp(2), 0)
                }
                val tvEnLabel = TextView(context).apply {
                    text = "Enabled : "
                    textSize = 13f
                    setTextColor(ThemeManager.textSecondary(d))
                }
                val previewDot = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(10) }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(targetInitialColor)
                        setStroke(dp(1), ThemeManager.borderColor(d))
                    }
                }
                val tvHint = TextView(context).apply {
                    text = if (initEnabled) {
                        "${PixelLoupeDrawer.formatHexRgb(targetInitialColor)}  •  Applied"
                    } else {
                        enabledHint
                    }
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.textPrimary(d))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                }
                lateinit var swEnable: SwitchMaterial
                val btnApplyPick = TextView(context).apply {
                    text = "Apply"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.pillTextColor(d, active = false))
                    background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 8)
                    setPadding(dp(11), dp(5), dp(11), dp(5))
                    setOnClickListener {
                        if (swEnable.isChecked) {
                            applyPickedColorToTarget(currentPickedColor)
                        } else {
                            disableAppliedColor()
                        }
                        commitCurrentTool()
                    }
                }
                val controlsRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                    visibility = if (initEnabled) View.VISIBLE else View.GONE
                    addView(previewDot)
                    addView(tvHint)
                    addView(btnApplyPick)
                }

                canvasStage.toolMode = if (initEnabled) {
                    CanvasStageView.StageToolMode.EYEDROPPER
                } else {
                    CanvasStageView.StageToolMode.NORMAL
                }
                swEnable = SwitchMaterial(context).apply {
                    isChecked = initEnabled
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = 0
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        dp(28)
                    )
                    ThemeManager.applySwitchTheme(this, d)
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) {
                            controlsRow.visibility = View.VISIBLE
                            canvasStage.toolMode = CanvasStageView.StageToolMode.EYEDROPPER
                            tvHint.text = if (userPickedInSession || initEnabled) {
                                "${PixelLoupeDrawer.formatHexRgb(currentPickedColor)}  •  Applied"
                            } else {
                                enabledHint
                            }
                            applyPickedColorToTarget(currentPickedColor)
                        } else {
                            controlsRow.visibility = View.GONE
                            (left.parent as? android.widget.ScrollView)?.scrollTo(0, 0)
                            canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
                            disableAppliedColor()
                        }
                    }
                }
                enableRow.addView(tvEnLabel)
                enableRow.addView(swEnable)
                pinHeaderRow(left, enableRow)
                left.addView(controlsRow)

                canvasStage.onEyedropperColor = { picked ->
                    userPickedInSession = true
                    currentPickedColor = picked
                    lastEyedropperColor = picked
                    if (!swEnable.isChecked) swEnable.isChecked = true
                    previewDot.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(picked)
                        setStroke(dp(2), ThemeManager.borderColor(d))
                    }
                    tvHint.text = "${PixelLoupeDrawer.formatHexRgb(picked)}  •  Previewing"
                    applyPickedColorToTarget(picked)
                }
                canvasStage.onEyedropperCommit = { picked ->
                    userPickedInSession = true
                    currentPickedColor = picked
                    lastEyedropperColor = picked
                    if (!swEnable.isChecked) swEnable.isChecked = true
                    previewDot.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(picked)
                        setStroke(dp(2), ThemeManager.borderColor(d))
                    }
                    tvHint.text = "${PixelLoupeDrawer.formatHexRgb(picked)}  •  Applied"
                    applyPickedColorToTarget(picked)
                }
            }
            return true
        }

        "img_eyedropper_pos" -> {
            if (sel !is ImageLayer) return true
            buildPopupShell(
                body = body,
                centerVertically = false,
                onReset = {
                    val proj = getProject()
                    val cx = proj.width * 0.5f
                    val cy = proj.height * 0.5f
                    if (canvasStage.toolMode == CanvasStageView.StageToolMode.EYEDROPPER) {
                        canvasStage.setEyedropperPositionAndSample(cx, cy, notifyCallbacks = true)
                    } else {
                        canvasStage.setEyedropperPositionAndSample(cx, cy, notifyCallbacks = false)
                    }
                }
            ) { left ->
                val d = isDark()
                val proj = getProject()
                val pw = proj.width.coerceAtLeast(1)
                val ph = proj.height.coerceAtLeast(1)
                val (initX, initY) = canvasStage.getEyedropperCoords()
                var curX = initX.roundToInt().coerceIn(0, pw)
                var curY = initY.roundToInt().coerceIn(0, ph)
                var sampledColor = if (sel.colorOverlayEnabled) sel.colorOverlay else lastEyedropperColor
                var hasPickedInSession = false

                fun applyColorToImage(picked: Int) {
                    val cur = getSelectedLayer() as? ImageLayer ?: return
                    updateSelectedLayerLive(EyedropperStateLogic.applyPickedColorToLayer(cur, picked))
                }

                fun disableImageColor() {
                    val cur = getSelectedLayer() as? ImageLayer ?: return
                    updateSelectedLayerLive(EyedropperStateLogic.disableLayerColor(cur))
                }

                val enableRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(36)
                    )
                    setPadding(dp(2), 0, dp(2), 0)
                }
                enableRow.addView(TextView(context).apply {
                    text = "Enabled : "
                    textSize = 13f
                    setTextColor(ThemeManager.textSecondary(d))
                })

                val initEnabled = sel.colorOverlayEnabled
                val controlsCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    visibility = if (initEnabled) View.VISIBLE else View.GONE
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }

                val topRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(4) }
                }
                val previewDot = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(8) }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(sampledColor)
                        setStroke(dp(1), ThemeManager.borderColor(d))
                    }
                }
                val tvInfo = TextView(context).apply {
                    text = "${PixelLoupeDrawer.formatHexRgb(sampledColor)}  •  ($curX, $curY)"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.textPrimary(d))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(6)
                    }
                }
                lateinit var swEnable: SwitchMaterial
                val btnApplyNow = TextView(context).apply {
                    text = "Apply"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.pillTextColor(d, active = false))
                    background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 8)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    setOnClickListener {
                        if (swEnable.isChecked) {
                            applyColorToImage(sampledColor)
                        } else {
                            disableImageColor()
                        }
                        commitCurrentTool()
                    }
                }
                topRow.addView(previewDot)
                topRow.addView(tvInfo)
                topRow.addView(btnApplyNow)
                controlsCol.addView(topRow)

                fun refreshPreviewUi(color: Int, xPx: Int, yPx: Int) {
                    sampledColor = color
                    lastEyedropperColor = color
                    previewDot.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(color)
                        setStroke(dp(1), ThemeManager.borderColor(d))
                    }
                    tvInfo.text = "${PixelLoupeDrawer.formatHexRgb(color)}  •  ($xPx, $yPx)"
                }

                var syncFromCanvas = false
                val xCtrl = addPixelLabSlider(controlsCol, "X Position", 0, pw, curX, { "${it}px" }) { v ->
                    if (syncFromCanvas) return@addPixelLabSlider
                    curX = v
                    hasPickedInSession = true
                    val picked = canvasStage.setEyedropperPositionAndSample(curX.toFloat(), curY.toFloat(), notifyCallbacks = false)
                    refreshPreviewUi(picked, curX, curY)
                    applyColorToImage(picked)
                }
                val yCtrl = addPixelLabSlider(controlsCol, "Y Position", 0, ph, curY, { "${it}px" }) { v ->
                    if (syncFromCanvas) return@addPixelLabSlider
                    curY = v
                    hasPickedInSession = true
                    val picked = canvasStage.setEyedropperPositionAndSample(curX.toFloat(), curY.toFloat(), notifyCallbacks = false)
                    refreshPreviewUi(picked, curX, curY)
                    applyColorToImage(picked)
                }

                canvasStage.toolMode = if (initEnabled) {
                    CanvasStageView.StageToolMode.EYEDROPPER
                } else {
                    CanvasStageView.StageToolMode.NORMAL
                }
                if (initEnabled) {
                    canvasStage.setEyedropperPositionAndSample(curX.toFloat(), curY.toFloat(), notifyCallbacks = false)
                }
                swEnable = SwitchMaterial(context).apply {
                    isChecked = initEnabled
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = 0
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        dp(28)
                    )
                    ThemeManager.applySwitchTheme(this, d)
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) {
                            controlsCol.visibility = View.VISIBLE
                            canvasStage.toolMode = CanvasStageView.StageToolMode.EYEDROPPER
                            val picked = canvasStage.setEyedropperPositionAndSample(
                                curX.toFloat(),
                                curY.toFloat(),
                                notifyCallbacks = false
                            )
                            val displayColor = if (hasPickedInSession) picked else sampledColor
                            refreshPreviewUi(displayColor, curX, curY)
                            applyColorToImage(displayColor)
                        } else {
                            controlsCol.visibility = View.GONE
                            (left.parent as? android.widget.ScrollView)?.scrollTo(0, 0)
                            canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
                            disableImageColor()
                        }
                    }
                }
                enableRow.addView(swEnable)
                pinHeaderRow(left, enableRow)
                left.addView(controlsCol)

                canvasStage.onEyedropperSampled = { px, py, picked ->
                    curX = px.roundToInt().coerceIn(0, pw)
                    curY = py.roundToInt().coerceIn(0, ph)
                    hasPickedInSession = true
                    if (!swEnable.isChecked) swEnable.isChecked = true
                    syncFromCanvas = true
                    xCtrl.setValue(curX)
                    yCtrl.setValue(curY)
                    syncFromCanvas = false
                    refreshPreviewUi(picked, curX, curY)
                    applyColorToImage(picked)
                }
                canvasStage.onEyedropperCommit = { picked ->
                    hasPickedInSession = true
                    if (!swEnable.isChecked) swEnable.isChecked = true
                    refreshPreviewUi(picked, curX, curY)
                    applyColorToImage(picked)
                }
            }
            return true
        }

        "draw", "draw_eraser" -> {
            buildDrawToolUi(body, isEraserMode = drawEraserMode)
            return true
        }

        "img_warp" -> {
            if (sel !is ImageLayer) return true
            buildWarpToolUi(body)
            return true
        }

        "img_cutout" -> {
            if (sel !is ImageLayer) return true
            buildCutoutToolUi(body)
            return true
        }

        "img_retouch" -> {
            if (sel !is ImageLayer) return true
            buildRetouchToolUi(body)
            return true
        }

        "img_retouch_opacity" -> {
            if (sel !is ImageLayer) return true
            buildPopupShell(
                body = body,
                onReset = {
                    canvasStage.retouchOpacity = 100
                    refreshActiveTool()
                }
            ) { left ->
                addPixelLabSlider(
                    parent = left,
                    label = "Retouch Opacity",
                    min = 1,
                    max = 100,
                    current = canvasStage.retouchOpacity.coerceIn(1, 100),
                    formatValue = { "$it%" }
                ) { v ->
                    canvasStage.retouchOpacity = v.coerceIn(1, 100)
                }
                addPillButtonRow(
                    left,
                    listOf(
                        "Open Retouch Brush" to {
                            retouchControlMode = "opacity"
                            openTool("img_retouch", "Retouch")
                        }
                    )
                )
            }
            return true
        }
    }
    return false
}

internal fun ToolPanelHost.buildDrawToolUi(body: LinearLayout, isEraserMode: Boolean) {
    val brush = canvasStage.brushConfig
    val proj = getProject()
    brush.eraser = isEraserMode
    canvasStage.toolMode = CanvasStageView.StageToolMode.DRAW

    buildPopupShell(body, centerVertically = isEraserMode) { left ->
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }

        val d = isDark()
        val cardBgCol = ThemeManager.cardBg(d)
        val borderCol = ThemeManager.borderColor(d)
        val txtPri = ThemeManager.textPrimary(d)

        val curPreset = BrushEngine.presetOf(brush.presetId)
        val previewTint = if (isEraserMode) Color.parseColor("#EF4444") else brush.color

        val modeBadge = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = if (isEraserMode) "Switch to Paint" else "Switch to Eraser"
            background = GradientDrawable().apply {
                setColor(if (isEraserMode) Color.parseColor("#EF4444") else ThemeManager.accentPrimary(d))
                cornerRadius = dp(7).toFloat()
                setStroke(dp(1), Color.argb(95, 255, 255, 255))
            }
            setPadding(dp(9), dp(5), dp(10), dp(5))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply {
                marginEnd = dp(6)
            }
            addView(ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(4) }
                setImageResource(if (isEraserMode) R.drawable.ic_eraser else R.drawable.ic_draw)
                setColorFilter(Color.WHITE)
            })
            addView(TextView(context).apply {
                text = if (isEraserMode) "Eraser" else "Paint"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                isSingleLine = true
            })
            setOnClickListener {
                cancelHideBrushPreview()
                canvasStage.hideBrushCenterPreview()
                canvasStage.onEyedropperColor = null
                canvasStage.onEyedropperCommit = null
                drawEraserMode = !isEraserMode
                canvasStage.brushConfig.eraser = drawEraserMode
                canvasStage.toolMode = CanvasStageView.StageToolMode.DRAW
                refreshActiveTool()
                animateBodyFade()
            }
        }
        topRow.addView(modeBadge)

        val presetBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(cardBgCol)
                cornerRadius = dp(7).toFloat()
                setStroke(dp(1), borderCol)
            }
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                marginEnd = dp(6)
            }
        }
        val ivPresetPreview = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(22)).apply { marginEnd = dp(6) }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(BrushEngine.drawBrushStrokePreview(dp(44), dp(22), curPreset, previewTint, brush.hardness))
        }
        val tvPresetName = TextView(context).apply {
            text = curPreset.name
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(txtPri)
            isSingleLine = true
        }
        presetBtn.addView(ivPresetPreview)
        presetBtn.addView(tvPresetName)
        topRow.addView(presetBtn)

        lateinit var hardnessCtrl: SliderControl

        fun updatePaintVisuals() {
            val activePreset = BrushEngine.presetOf(brush.presetId)
            val pTint = if (isEraserMode) Color.parseColor("#EF4444") else brush.color
            ivPresetPreview.setImageBitmap(
                BrushEngine.drawBrushStrokePreview(dp(44), dp(22), activePreset, pTint, brush.hardness)
            )
            tvPresetName.text = activePreset.name
        }

        fun showLiveDrawPreview() {
            cancelHideBrushPreview()
            canvasStage.showBrushCenterPreview(brush.width, "${brush.width.roundToInt()} px")
            scheduleHideBrushPreview()
        }

        presetBtn.setOnClickListener {
            val activeTint = if (isEraserMode) Color.parseColor("#EF4444") else brush.color
            AdvanceDialogs.showBrushPickerDialog(context, brush.presetId, activeTint) { picked ->
                brush.presetId = picked.id
                brush.hardness = picked.defaultHardness
                brush.eraser = isEraserMode
                hardnessCtrl.setValue(picked.defaultHardness)
                canvasStage.toolMode = CanvasStageView.StageToolMode.DRAW
                updatePaintVisuals()
                showLiveDrawPreview()
            }
        }

        var syncSwatchesAction: (() -> Unit)? = null

        var syncColorSwatch: (() -> Unit)? = null
        if (!isEraserMode) {
            val btnColor = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(6) }
                ThemeManager.styleOutlineCircleView(this)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(brush.color)
                    setStroke(dp(2), if (d) Color.parseColor("#94A3B8") else Color.parseColor("#64748B"))
                }
            }
            syncColorSwatch = {
                (btnColor.background as? GradientDrawable)?.setColor(brush.color)
                updatePaintVisuals()
                syncSwatchesAction?.invoke()
            }
            btnColor.setOnClickListener {
                val prevCol = brush.color
                ColorAndGradientDialogs.showColorPickerDialog(
                    context = context,
                    initialColor = prevCol,
                    project = proj,
                    onLiveChange = { c ->
                        brush.color = c
                        brush.eraser = false
                        syncColorSwatch?.invoke()
                        cancelHideBrushPreview()
                        canvasStage.showBrushCenterPreview(brush.width, "${brush.width.roundToInt()} px")
                    },
                    onCancel = {
                        brush.color = prevCol
                        syncColorSwatch?.invoke()
                        canvasStage.hideBrushCenterPreview()
                    }
                ) { c ->
                    brush.color = c
                    brush.eraser = false
                    syncColorSwatch?.invoke()
                    showLiveDrawPreview()
                }
            }
            topRow.addView(btnColor)

            val btnEye = android.widget.ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(6) }
                ThemeManager.styleOutlineCircleView(this)
                setImageResource(R.drawable.ic_eyedropper)
                setPadding(dp(7), dp(7), dp(7), dp(7))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
            fun styleEyeBtn(eyeOn: Boolean) {
                btnEye.background = ThemeManager.circleButtonDrawable(context, d, eyeOn)
                btnEye.setColorFilter(if (eyeOn) tealColor() else txtPri)
            }
            styleEyeBtn(canvasStage.toolMode == CanvasStageView.StageToolMode.EYEDROPPER)
            btnEye.setOnClickListener {
                if (canvasStage.toolMode == CanvasStageView.StageToolMode.EYEDROPPER) {
                    canvasStage.onEyedropperColor = null
                    canvasStage.onEyedropperCommit = null
                    canvasStage.toolMode = CanvasStageView.StageToolMode.DRAW
                    styleEyeBtn(false)
                } else {
                    canvasStage.onEyedropperColor = { c ->
                        brush.color = c
                        brush.eraser = false
                        syncColorSwatch?.invoke()
                    }
                    canvasStage.onEyedropperCommit = { c ->
                        brush.color = c
                        brush.eraser = false
                        syncColorSwatch?.invoke()
                        canvasStage.onEyedropperColor = null
                        canvasStage.onEyedropperCommit = null
                        canvasStage.toolMode = CanvasStageView.StageToolMode.DRAW
                        styleEyeBtn(false)
                        showLiveDrawPreview()
                    }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.EYEDROPPER
                    styleEyeBtn(true)
                }
            }
            topRow.addView(btnEye)
        }

        val btnUndo = TextView(context).apply {
            text = "Undo"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(txtPri)
            background = GradientDrawable().apply {
                setColor(cardBgCol)
                cornerRadius = dp(7).toFloat()
                setStroke(dp(1), borderCol)
            }
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
            setOnClickListener { canvasStage.undoPendingStroke() }
        }
        topRow.addView(btnUndo)
        left.addView(topRow)

        if (!isEraserMode) {
            addUnifiedColorSection(
                parent = left,
                sectionKey = "draw_color",
                showEnableToggle = false,
                title = "Paint Color",
                supportsGradient = false,
                currentColor = { brush.color },
                onPickColor = { c ->
                    brush.color = c
                    brush.eraser = false
                    syncColorSwatch?.invoke()
                    showLiveDrawPreview()
                },
                onProvideSwatchRefresher = { refresher ->
                    syncSwatchesAction = refresher
                }
            )
        }

        addPixelLabSlider(
            parent = left,
            label = "size",
            min = 1,
            max = 300,
            current = brush.width.roundToInt(),
            formatValue = { "${it}px" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            brush.width = v.toFloat()
            showLiveDrawPreview()
        }
        hardnessCtrl = addPixelLabSlider(
            parent = left,
            label = "hardness",
            min = 0,
            max = 100,
            current = brush.hardness,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            brush.hardness = v
            updatePaintVisuals()
            showLiveDrawPreview()
        }
        addPixelLabSlider(
            parent = left,
            label = "opacity",
            min = 1,
            max = 100,
            current = brush.opacity,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            brush.opacity = v
            showLiveDrawPreview()
        }
        addPixelLabSlider(
            parent = left,
            label = "flow",
            min = 1,
            max = 100,
            current = brush.flow,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            brush.flow = v
            showLiveDrawPreview()
        }
    }
}

internal fun ToolPanelHost.buildWarpToolUi(body: LinearLayout) {
    val d = isDark()
    buildPopupShell(
        body = body,
        centerVertically = false,
        showActionCol = true,
        onReset = {
            canvasStage.resetWarp()
            canvasStage.hideBrushCenterPreview()
        }
    ) { leftCol ->
        leftCol.setPadding(dp(8), dp(4), dp(8), dp(4))
        val topSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(58)
            )
        }
        leftCol.addView(topSlot)

        leftCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(2)
                bottomMargin = dp(4)
            }
            setBackgroundColor(ThemeManager.dividerColor(d))
        })

        val hs = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(68))
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        lateinit var tileBrushWarp: LinearLayout
        lateinit var tileSize: LinearLayout
        lateinit var tileStrength: LinearLayout
        lateinit var tilePaperWarp: LinearLayout
        lateinit var tileOverlay: LinearLayout

        var lastTopSlotKey: String? = null
        fun renderTopSlot() {
            val isBrush = canvasStage.warpMode == WarpEngine.WarpMode.BRUSH
            val nextKey = if (isBrush) "brush:$warpControlMode" else "paper"
            if (lastTopSlotKey == nextKey) return
            lastTopSlotKey = nextKey
            topSlot.removeAllViews()
            if (isBrush) {
                if (warpControlMode == "strength") {
                    topSlot.addView(
                        buildCompactSliderBar(
                            label = "Strength",
                            min = 5,
                            max = 100,
                            current = canvasStage.warpStrength,
                            defaultVal = 50,
                            formatValue = { "$it%" },
                            onLiveChange = { v -> canvasStage.warpStrength = v }
                        )
                    )
                } else {
                    topSlot.addView(
                        buildCompactSliderBar(
                            label = "Size",
                            min = 10,
                            max = 400,
                            current = canvasStage.warpSize.roundToInt(),
                            defaultVal = 160,
                            formatValue = { "$it px" },
                            onLiveChange = { v ->
                                canvasStage.warpSize = v.toFloat()
                                canvasStage.showBrushCenterPreview(v.toFloat(), "$v px")
                                scheduleHideBrushPreview()
                            },
                            onStopTracking = { scheduleHideBrushPreview() }
                        )
                    )
                }
            } else {
                topSlot.addView(TextView(context).apply {
                    text = "Paper Warp: drag 4×4 mesh handles directly on image"
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setTextColor(ThemeManager.textSecondary(d))
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                })
            }
        }

        fun syncTiles() {
            val isBrush = canvasStage.warpMode == WarpEngine.WarpMode.BRUSH
            styleStripTile(tileBrushWarp, isBrush, enabled = true)
            styleStripTile(tileSize, isBrush && warpControlMode == "size", enabled = isBrush)
            styleStripTile(tileStrength, isBrush && warpControlMode == "strength", enabled = isBrush)
            styleStripTile(tilePaperWarp, !isBrush, enabled = true)
            val vis = canvasStage.warpOverlayVisible
            (tileOverlay.getChildAt(1) as? TextView)?.text = if (vis) "Hide Selection" else "Show Selection"
            styleStripTile(tileOverlay, vis, enabled = true)
        }

        tileBrushWarp = buildStripTile(R.drawable.ic_quick_brush, "Brush Warp", true) {
            if (canvasStage.warpMode == WarpEngine.WarpMode.BRUSH) return@buildStripTile
            canvasStage.switchWarpMode(WarpEngine.WarpMode.BRUSH)
            syncTiles()
            renderTopSlot()
        }
        tileSize = buildStripTile(R.drawable.ic_size, "Size", true) {
            if (warpControlMode == "size" && canvasStage.warpMode == WarpEngine.WarpMode.BRUSH) {
                canvasStage.showBrushCenterPreview(canvasStage.warpSize, "${canvasStage.warpSize.roundToInt()} px")
                scheduleHideBrushPreview()
                return@buildStripTile
            }
            warpControlMode = "size"
            canvasStage.showBrushCenterPreview(canvasStage.warpSize, "${canvasStage.warpSize.roundToInt()} px")
            scheduleHideBrushPreview()
            syncTiles()
            renderTopSlot()
        }
        tileStrength = buildStripTile(R.drawable.ic_contrast, "Strength", false) {
            if (warpControlMode == "strength" && canvasStage.warpMode == WarpEngine.WarpMode.BRUSH) return@buildStripTile
            warpControlMode = "strength"
            canvasStage.hideBrushCenterPreview()
            syncTiles()
            renderTopSlot()
        }
        tilePaperWarp = buildStripTile(R.drawable.ic_grid, "Paper Warp", false) {
            if (canvasStage.warpMode == WarpEngine.WarpMode.PAPER) return@buildStripTile
            canvasStage.hideBrushCenterPreview()
            canvasStage.switchWarpMode(WarpEngine.WarpMode.PAPER)
            syncTiles()
            renderTopSlot()
        }
        tileOverlay = buildStripTile(
            R.drawable.ic_eye,
            if (canvasStage.warpOverlayVisible) "Hide Selection" else "Show Selection",
            canvasStage.warpOverlayVisible
        ) {
            canvasStage.warpOverlayVisible = !canvasStage.warpOverlayVisible
            syncTiles()
        }

        row.addView(tileBrushWarp)
        row.addView(tileSize)
        row.addView(tileStrength)
        row.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(40)).apply {
                marginStart = dp(4)
                marginEnd = dp(8)
            }
            setBackgroundColor(ThemeManager.dividerColor(d))
        })
        row.addView(tilePaperWarp)
        row.addView(tileOverlay)

        hs.addView(row)
        leftCol.addView(hs)
        bindScrollMemory("warp_strip", hs)
        syncTiles()
        renderTopSlot()
    }
}

internal fun ToolPanelHost.buildCutoutToolUi(body: LinearLayout) {
    val d = isDark()

    body.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            cutoutOpSyncHook = null
        }
    })

    buildPopupShell(
        body = body,
        centerVertically = false,
        showActionCol = true,
        onReset = {
            canvasStage.resetCutout()
            syncCutoutHudVisuals()
        }
    ) { leftCol ->
        leftCol.setPadding(dp(8), dp(4), dp(8), dp(4))

        val topSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(58)
            )
        }
        leftCol.addView(topSlot)

        leftCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(2)
                bottomMargin = dp(4)
            }
            setBackgroundColor(ThemeManager.dividerColor(d))
        })

        var lastTopSlotKey: String? = null
        fun renderTopSlot() {
            val curMode = canvasStage.cutoutMode
            val nextKey = when {
                cutoutSubPanel == "modify" -> "modify"
                cutoutSubPanel == "param" && curMode == CutoutEngine.CutoutMode.QUICK_SELECT -> "param_brush"
                cutoutSubPanel == "param" && (
                    curMode == CutoutEngine.CutoutMode.MAGIC_WAND ||
                        curMode == CutoutEngine.CutoutMode.COLOR_RANGE ||
                        curMode == CutoutEngine.CutoutMode.AUTO_SELECT
                    ) -> "param_${curMode.name}"
                else -> "op"
            }
            if (lastTopSlotKey == nextKey) {
                if (nextKey == "op") {
                    cutoutOpSyncHook?.invoke()
                }
                return
            }
            lastTopSlotKey = nextKey
            topSlot.removeAllViews()
            cutoutOpSyncHook = null

            when {
                cutoutSubPanel == "modify" -> {
                    val modBox = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        )
                    }
                    val tabCol = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.MATCH_PARENT
                        )
                    }
                    val sliderBox = FrameLayout(context).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(34)
                        )
                    }
                    fun renderModSlider() {
                        sliderBox.removeAllViews()
                        val modSlider = when (cutoutModifyTab) {
                            "expand" -> buildCompactSliderBar(
                                "Expand", -20, 20, canvasStage.cutoutExpand, 0,
                                { "${it}px" }, { v -> canvasStage.updateCutoutModifiers(expandPx = v) },
                                compactInline = true
                            )
                            "smooth" -> buildCompactSliderBar(
                                "Smooth", 0, 25, canvasStage.cutoutSmooth, 0,
                                { "${it}px" }, { v -> canvasStage.updateCutoutModifiers(smoothPx = v) },
                                compactInline = true
                            )
                            "contrast" -> buildCompactSliderBar(
                                "Contrast", 0, 100, canvasStage.cutoutContrast, 0,
                                { "$it%" }, { v -> canvasStage.updateCutoutModifiers(contrastPct = v) },
                                compactInline = true
                            )
                            else -> buildCompactSliderBar(
                                "Feather", 0, 40, canvasStage.cutoutFeather, 0,
                                { "${it}px" }, { v -> canvasStage.updateCutoutModifiers(featherPx = v) },
                                compactInline = true
                            )
                        }
                        sliderBox.addView(modSlider)
                    }

                    val tabChips = mutableListOf<Pair<String, TextView>>()
                    fun syncModChips() {
                        for ((tid, tv) in tabChips) {
                            val active = cutoutModifyTab == tid
                            tv.setTextColor(ThemeManager.pillTextColor(d, active))
                            tv.background = ThemeManager.pillDrawable(context, d, active = active, radiusDp = 6)
                        }
                    }

                    val tabs = listOf(
                        "feather" to "Feather",
                        "expand" to "Expand",
                        "smooth" to "Smooth",
                        "contrast" to "Contrast"
                    )
                    for ((tid, tlabel) in tabs) {
                        val chip = TextView(context).apply {
                            text = tlabel
                            textSize = 10.5f
                            typeface = Typeface.DEFAULT_BOLD
                            gravity = Gravity.CENTER
                            isSingleLine = true
                            setPadding(dp(10), dp(2), dp(10), dp(2))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                dp(22)
                            ).apply { marginEnd = dp(5) }
                            setOnClickListener {
                                if (cutoutModifyTab == tid) return@setOnClickListener
                                cutoutModifyTab = tid
                                syncModChips()
                                renderModSlider()
                            }
                        }
                        tabChips.add(tid to chip)
                        tabCol.addView(chip)
                    }
                    syncModChips()
                    renderModSlider()

                    val hsMod = HorizontalScrollView(context).apply {
                        isHorizontalScrollBarEnabled = false
                        overScrollMode = View.OVER_SCROLL_NEVER
                        isFillViewport = true
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(24)
                        )
                        addView(tabCol)
                    }
                    bindScrollMemory("cutout_mod_tabs", hsMod)
                    modBox.addView(hsMod)
                    modBox.addView(sliderBox)
                    topSlot.addView(modBox)
                }

                cutoutSubPanel == "param" && (curMode == CutoutEngine.CutoutMode.QUICK_SELECT) -> {
                    topSlot.addView(
                        buildCompactSliderBar(
                            label = "Brush Size",
                            min = 8,
                            max = 150,
                            current = canvasStage.cutoutBrushRadius.roundToInt(),
                            defaultVal = 36,
                            formatValue = { "$it px" },
                            onLiveChange = { v ->
                                canvasStage.cutoutBrushRadius = v.toFloat()
                                canvasStage.showBrushCenterPreview(v * 2f, "$v px")
                                scheduleHideBrushPreview()
                            },
                            onStopTracking = { scheduleHideBrushPreview() }
                        )
                    )
                }

                cutoutSubPanel == "param" && (curMode == CutoutEngine.CutoutMode.MAGIC_WAND || curMode == CutoutEngine.CutoutMode.COLOR_RANGE || curMode == CutoutEngine.CutoutMode.AUTO_SELECT) -> {
                    topSlot.addView(
                        buildCompactSliderBar(
                            label = when (curMode) {
                                CutoutEngine.CutoutMode.AUTO_SELECT -> "Auto Sensitivity"
                                CutoutEngine.CutoutMode.COLOR_RANGE -> "Color Tolerance"
                                else -> "Wand Tolerance"
                            },
                            min = 5,
                            max = 120,
                            current = canvasStage.cutoutTolerance,
                            defaultVal = 36,
                            formatValue = { "$it" },
                            onLiveChange = { v -> canvasStage.cutoutTolerance = v }
                        )
                    )
                }

                else -> {
                    val hsOp = HorizontalScrollView(context).apply {
                        isHorizontalScrollBarEnabled = false
                        overScrollMode = View.OVER_SCROLL_NEVER
                        isFillViewport = true
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        )
                    }
                    val opRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        setPadding(dp(4), 0, dp(4), 0)
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        )
                    }
                    opRow.addView(TextView(context).apply {
                        text = "Mode:"
                        textSize = 12f
                        setTextColor(ThemeManager.textSecondary(d))
                        setPadding(dp(2), 0, dp(8), 0)
                    })
                    val opTiles = mutableListOf<Pair<CutoutEngine.SelectionOp, LinearLayout>>()
                    fun syncOpTiles() {
                        for ((opVal, tileBox) in opTiles) {
                            val active = canvasStage.cutoutOp == opVal
                            val iconView = tileBox.getChildAt(0) as? ImageView
                            val labelView = tileBox.getChildAt(1) as? TextView
                            val fg = ThemeManager.pillTextColor(d, active)
                            iconView?.setColorFilter(fg)
                            labelView?.setTextColor(fg)
                            tileBox.background = ThemeManager.pillDrawable(context, d, active = active, radiusDp = 8)
                        }
                    }
                    cutoutOpSyncHook = { syncOpTiles() }

                    val ops = listOf(
                        Triple(CutoutEngine.SelectionOp.NEW, R.drawable.ic_sel_new, "New"),
                        Triple(CutoutEngine.SelectionOp.ADD, R.drawable.ic_sel_add, "Add"),
                        Triple(CutoutEngine.SelectionOp.SUB, R.drawable.ic_sel_sub, "Subtract"),
                        Triple(CutoutEngine.SelectionOp.INT, R.drawable.ic_sel_int, "Intersect")
                    )
                    for ((op, iconRes, label) in ops) {
                        val tile = LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER
                            minimumWidth = dp(58)
                            setPadding(dp(9), dp(4), dp(9), dp(4))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                dp(50)
                            ).apply { marginEnd = dp(6) }
                            addView(ImageView(context).apply {
                                setImageResource(iconRes)
                                scaleType = ImageView.ScaleType.CENTER_INSIDE
                                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                                    bottomMargin = dp(3)
                                }
                            })
                            addView(TextView(context).apply {
                                text = label
                                textSize = 10.5f
                                typeface = Typeface.DEFAULT_BOLD
                                gravity = Gravity.CENTER
                                isSingleLine = true
                                includeFontPadding = false
                            })
                            setOnClickListener {
                                if (canvasStage.cutoutOp == op) return@setOnClickListener
                                canvasStage.cutoutOp = op
                                syncOpTiles()
                                syncCutoutHudVisuals()
                            }
                        }
                        opTiles.add(op to tile)
                        opRow.addView(tile)
                    }
                    syncOpTiles()
                    hsOp.addView(opRow)
                    topSlot.addView(hsOp)
                }
            }
        }

        val hs = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(68))
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val modeTiles = mutableListOf<Pair<CutoutEngine.CutoutMode, LinearLayout>>()
        lateinit var tileOp: LinearLayout
        lateinit var tileRefine: LinearLayout
        lateinit var tileOverlay: LinearLayout

        fun syncTiles() {
            val curMode = canvasStage.cutoutMode
            for ((m, tile) in modeTiles) {
                styleStripTile(tile, curMode == m)
            }
            styleStripTile(tileOp, cutoutSubPanel == "op")
            styleStripTile(tileRefine, cutoutSubPanel == "modify")
            val vis = canvasStage.cutoutOverlayVisible
            (tileOverlay.getChildAt(1) as? TextView)?.text = if (vis) "Hide Selection" else "Show Selection"
            styleStripTile(tileOverlay, vis)
        }

        fun selectMode(m: CutoutEngine.CutoutMode) {
            val targetSubPanel = when (m) {
                CutoutEngine.CutoutMode.QUICK_SELECT,
                CutoutEngine.CutoutMode.MAGIC_WAND,
                CutoutEngine.CutoutMode.COLOR_RANGE,
                CutoutEngine.CutoutMode.AUTO_SELECT -> "param"
                else -> "op"
            }
            if (canvasStage.cutoutMode == m && cutoutSubPanel == targetSubPanel) {
                return
            }
            if (m != CutoutEngine.CutoutMode.POLYGON) {
                canvasStage.clearPolygonPoints()
            }
            canvasStage.cutoutMode = m
            cutoutSubPanel = targetSubPanel
            syncCutoutHudVisuals()
            syncTiles()
            renderTopSlot()
        }

        val modeSpecs = listOf(
            Triple(CutoutEngine.CutoutMode.LASSO, R.drawable.ic_lasso, "Lasso"),
            Triple(CutoutEngine.CutoutMode.POLYGON, R.drawable.ic_polygon_lasso, "Polygon"),
            Triple(CutoutEngine.CutoutMode.RECT, R.drawable.ic_marquee_rect, "Rectangle"),
            Triple(CutoutEngine.CutoutMode.ELLIPSE, R.drawable.ic_marquee_ellipse, "Ellipse"),
            Triple(CutoutEngine.CutoutMode.QUICK_SELECT, R.drawable.ic_quick_brush, "Quick Select"),
            Triple(CutoutEngine.CutoutMode.AUTO_SELECT, R.drawable.ic_auto_select, "Auto Select"),
            Triple(CutoutEngine.CutoutMode.MAGIC_WAND, R.drawable.ic_wand, "Magic Wand"),
            Triple(CutoutEngine.CutoutMode.COLOR_RANGE, R.drawable.ic_eyedropper, "Color Range")
        )
        for ((mode, iconRes, label) in modeSpecs) {
            val tile = buildStripTile(iconRes, label, canvasStage.cutoutMode == mode) {
                selectMode(mode)
            }
            modeTiles.add(mode to tile)
            row.addView(tile)
        }

        tileOp = buildStripTile(R.drawable.ic_add, "Op", false) {
            if (cutoutSubPanel == "op") return@buildStripTile
            cutoutSubPanel = "op"
            syncTiles()
            renderTopSlot()
        }
        tileRefine = buildStripTile(R.drawable.ic_effects, "Refine", false) {
            if (cutoutSubPanel == "modify") return@buildStripTile
            cutoutSubPanel = "modify"
            syncTiles()
            renderTopSlot()
        }
        tileOverlay = buildStripTile(
            R.drawable.ic_eye,
            if (canvasStage.cutoutOverlayVisible) "Hide Selection" else "Show Selection",
            canvasStage.cutoutOverlayVisible
        ) {
            canvasStage.cutoutOverlayVisible = !canvasStage.cutoutOverlayVisible
            syncTiles()
        }

        row.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(40)).apply {
                marginStart = dp(4)
                marginEnd = dp(8)
            }
            setBackgroundColor(ThemeManager.dividerColor(d))
        })
        row.addView(tileOp)
        row.addView(tileRefine)
        row.addView(tileOverlay)

        hs.addView(row)
        leftCol.addView(hs)
        bindScrollMemory("cutout_strip", hs)
        syncTiles()
        renderTopSlot()
    }
}

internal fun ToolPanelHost.buildRetouchToolUi(body: LinearLayout) {
    val d = isDark()
    buildPopupShell(
        body = body,
        centerVertically = false,
        showActionCol = true,
        onReset = {
            canvasStage.resetRetouch()
            canvasStage.hideBrushCenterPreview()
        }
    ) { leftCol ->
        leftCol.setPadding(dp(8), dp(4), dp(8), dp(4))

        val topSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(58)
            )
        }
        leftCol.addView(topSlot)

        leftCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(2)
                bottomMargin = dp(4)
            }
            setBackgroundColor(ThemeManager.dividerColor(d))
        })

        var lastTopSlotKey: String? = null
        fun renderTopSlot() {
            if (lastTopSlotKey == retouchControlMode) return
            lastTopSlotKey = retouchControlMode
            topSlot.removeAllViews()
            when (retouchControlMode) {
                "strength" -> {
                    topSlot.addView(
                        buildCompactSliderBar(
                            label = "Strength",
                            min = 5,
                            max = 100,
                            current = canvasStage.retouchStrength,
                            defaultVal = 55,
                            formatValue = { "$it%" },
                            onLiveChange = { v -> canvasStage.retouchStrength = v }
                        )
                    )
                }
                "opacity" -> {
                    topSlot.addView(
                        buildCompactSliderBar(
                            label = "Opacity",
                            min = 1,
                            max = 100,
                            current = canvasStage.retouchOpacity.coerceIn(1, 100),
                            defaultVal = 100,
                            formatValue = { "$it%" },
                            onLiveChange = { v -> canvasStage.retouchOpacity = v }
                        )
                    )
                }
                else -> {
                    topSlot.addView(
                        buildCompactSliderBar(
                            label = "Brush Size",
                            min = 8,
                            max = 180,
                            current = canvasStage.retouchSize.roundToInt(),
                            defaultVal = 60,
                            formatValue = { "$it px" },
                            onLiveChange = { v ->
                                canvasStage.retouchSize = v.toFloat()
                                canvasStage.showBrushCenterPreview(v.toFloat(), "$v px")
                                scheduleHideBrushPreview()
                            },
                            onStopTracking = { scheduleHideBrushPreview() }
                        )
                    )
                }
            }
        }

        val hs = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(68))
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val modeTiles = mutableListOf<Pair<RetouchEngine.RetouchMode, LinearLayout>>()
        lateinit var tileSize: LinearLayout
        lateinit var tileStrength: LinearLayout
        lateinit var tileOpacity: LinearLayout
        lateinit var tileOverlay: LinearLayout

        fun syncTiles() {
            val cur = canvasStage.retouchMode
            for ((m, tile) in modeTiles) {
                styleStripTile(tile, cur == m)
            }
            styleStripTile(tileSize, retouchControlMode == "size")
            styleStripTile(tileStrength, retouchControlMode == "strength")
            styleStripTile(tileOpacity, retouchControlMode == "opacity")
            val vis = canvasStage.retouchOverlayVisible
            (tileOverlay.getChildAt(1) as? TextView)?.text = if (vis) "Hide Selection" else "Show Selection"
            styleStripTile(tileOverlay, vis)
        }

        val modes = listOf(
            Triple(RetouchEngine.RetouchMode.HEAL, R.drawable.ic_retouch, "Heal"),
            Triple(RetouchEngine.RetouchMode.DODGE, R.drawable.ic_brightness, "Dodge"),
            Triple(RetouchEngine.RetouchMode.BURN, R.drawable.ic_contrast, "Burn"),
            Triple(RetouchEngine.RetouchMode.BLUR, R.drawable.ic_noise, "Blur"),
            Triple(RetouchEngine.RetouchMode.MOSAIC, R.drawable.ic_grid, "Mosaic")
        )
        for ((mode, iconRes, label) in modes) {
            val tile = buildStripTile(iconRes, label, canvasStage.retouchMode == mode) {
                if (canvasStage.retouchMode == mode) return@buildStripTile
                canvasStage.retouchMode = mode
                syncTiles()
            }
            modeTiles.add(mode to tile)
            row.addView(tile)
        }

        row.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(40)).apply {
                marginStart = dp(4)
                marginEnd = dp(8)
            }
            setBackgroundColor(ThemeManager.dividerColor(d))
        })

        tileSize = buildStripTile(R.drawable.ic_size, "Size", retouchControlMode == "size") {
            if (retouchControlMode == "size") {
                canvasStage.showBrushCenterPreview(canvasStage.retouchSize, "${canvasStage.retouchSize.roundToInt()} px")
                scheduleHideBrushPreview()
                return@buildStripTile
            }
            retouchControlMode = "size"
            canvasStage.showBrushCenterPreview(canvasStage.retouchSize, "${canvasStage.retouchSize.roundToInt()} px")
            scheduleHideBrushPreview()
            syncTiles()
            renderTopSlot()
        }
        tileStrength = buildStripTile(R.drawable.ic_opacity, "Strength", retouchControlMode == "strength") {
            if (retouchControlMode == "strength") return@buildStripTile
            retouchControlMode = "strength"
            canvasStage.hideBrushCenterPreview()
            syncTiles()
            renderTopSlot()
        }
        tileOpacity = buildStripTile(R.drawable.ic_retouch_opacity, "Opacity", retouchControlMode == "opacity") {
            if (retouchControlMode == "opacity") return@buildStripTile
            retouchControlMode = "opacity"
            canvasStage.hideBrushCenterPreview()
            syncTiles()
            renderTopSlot()
        }
        tileOverlay = buildStripTile(
            R.drawable.ic_eye,
            if (canvasStage.retouchOverlayVisible) "Hide Selection" else "Show Selection",
            canvasStage.retouchOverlayVisible
        ) {
            canvasStage.retouchOverlayVisible = !canvasStage.retouchOverlayVisible
            syncTiles()
        }
        row.addView(tileSize)
        row.addView(tileStrength)
        row.addView(tileOpacity)
        row.addView(tileOverlay)

        hs.addView(row)
        leftCol.addView(hs)
        bindScrollMemory("retouch_strip", hs)
        syncTiles()
        renderTopSlot()
    }
}
