package com.tzeronehub.imagetools.tzphotoedit.ui.tools

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzeronehub.imagetools.tzphotoedit.R
import com.tzeronehub.imagetools.tzphotoedit.engine.PixelLabRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.RenderCacheManager
import com.tzeronehub.imagetools.tzphotoedit.model.AppDefaults
import com.tzeronehub.imagetools.tzphotoedit.model.AssetRepository
import com.tzeronehub.imagetools.tzphotoedit.model.BackgroundType
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.EffectsState
import com.tzeronehub.imagetools.tzphotoedit.model.GradientDirection
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.JsonPresetCodec
import com.tzeronehub.imagetools.tzphotoedit.model.MediaImportHelper
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.model.SavedBackgroundPreset
import com.tzeronehub.imagetools.tzphotoedit.ui.Dialogs
import com.tzeronehub.imagetools.tzphotoedit.ui.PixelLoupeDrawer
import com.tzeronehub.imagetools.tzphotoedit.ui.ThemeManager
import com.tzeronehub.imagetools.tzphotoedit.view.CanvasStageView
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun ToolPanelHost.populateImageAndBgTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?,
    proj: ProjectState
): Boolean {
    when (toolId) {
        "img_crop" -> {
            buildCropToolUi(body, isImageLayer = true)
            return true
        }

        "bg_crop" -> {
            buildCropToolUi(body, isImageLayer = false)
            return true
        }

        "img_filters" -> {
            val il = sel as? ImageLayer ?: return true
            buildPopupShell(body) { left ->
                addPixelLabSlider(left, "brightness", -100, 100, il.brightness, { "$it" }) { v ->
                    (getSelectedLayer() as? ImageLayer)?.let { updateSelectedLayerLive(it.copy(brightness = v)) }
                }
                addPixelLabSlider(left, "contrast", -80, 150, il.contrast, { "$it" }) { v ->
                    (getSelectedLayer() as? ImageLayer)?.let { updateSelectedLayerLive(it.copy(contrast = v)) }
                }
                addPixelLabSlider(left, "saturation", -100, 150, il.saturation, { "$it" }) { v ->
                    (getSelectedLayer() as? ImageLayer)?.let { updateSelectedLayerLive(it.copy(saturation = v)) }
                }
                addPixelLabSlider(left, "hue", -180, 180, il.hue, { "${it}°" }) { v ->
                    (getSelectedLayer() as? ImageLayer)?.let { updateSelectedLayerLive(it.copy(hue = v)) }
                }
            }
            return true
        }

        "img_remove_color" -> {
            val il = sel as? ImageLayer ?: return true
            val d = isDark()
            buildPopupShell(body, centerVertically = false) { left ->
                var selectedSlot = 0
                var pendingAddMode = false
                var canvasPicking = false

                lateinit var swEnable: SwitchMaterial
                lateinit var contentBox: LinearLayout
                lateinit var swatchRow: LinearLayout
                lateinit var pickingBanner: LinearLayout
                lateinit var tvPickStatus: TextView
                lateinit var pickLiveDot: View

                fun updatePickLiveDot(col: Int) {
                    pickLiveDot.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(col)
                        setStroke(dp(1), ThemeManager.borderColor(d))
                    }
                }

                fun currentTargets(layer: ImageLayer): List<Int> =
                    listOf(layer.removeColorTarget) + layer.removeColorAdditional

                fun applyColorToSlot(pickedColor: Int) {
                    val cur = getSelectedLayer() as? ImageLayer ?: return
                    val updated = if (pendingAddMode) {
                        pendingAddMode = false
                        val nextExtra = cur.removeColorAdditional + pickedColor
                        selectedSlot = nextExtra.size
                        cur.copy(removeColorEnabled = true, removeColorAdditional = nextExtra)
                    } else if (selectedSlot <= 0) {
                        cur.copy(removeColorEnabled = true, removeColorTarget = pickedColor)
                    } else {
                        val extraIdx = (selectedSlot - 1).coerceIn(0, (cur.removeColorAdditional.size - 1).coerceAtLeast(0))
                        if (cur.removeColorAdditional.isEmpty()) {
                            cur.copy(removeColorEnabled = true, removeColorTarget = pickedColor)
                        } else {
                            val nextExtra = cur.removeColorAdditional.toMutableList()
                            nextExtra[extraIdx] = pickedColor
                            cur.copy(removeColorEnabled = true, removeColorAdditional = nextExtra)
                        }
                    }
                    updateSelectedLayerLive(updated)
                    if (!swEnable.isChecked) {
                        swEnable.isChecked = true
                    }
                }

                fun stopCanvasPick() {
                    canvasPicking = false
                    pendingAddMode = false
                    if (canvasStage.toolMode == CanvasStageView.StageToolMode.EYEDROPPER) {
                        canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
                    }
                    pickingBanner.visibility = View.GONE
                }

                lateinit var renderSwatchesRef: () -> Unit

                fun startCanvasPick(isAddingNew: Boolean) {
                    val cur = getSelectedLayer() as? ImageLayer ?: il
                    val seedCol = currentTargets(cur).getOrNull(selectedSlot) ?: cur.removeColorTarget
                    pendingAddMode = isAddingNew
                    canvasPicking = true
                    pickingBanner.visibility = View.VISIBLE
                    updatePickLiveDot(seedCol)
                    tvPickStatus.text = if (isAddingNew) {
                        "Drag canvas to add erase color"
                    } else {
                        "Drag canvas to pick erase color"
                    }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.EYEDROPPER
                    val (cx, cy) = canvasStage.getEyedropperCoords()
                    canvasStage.setEyedropperPositionAndSample(cx, cy, notifyCallbacks = false)
                }

                fun renderSwatches() {
                    swatchRow.removeAllViews()
                    val cur = getSelectedLayer() as? ImageLayer ?: il
                    val targets = currentTargets(cur)
                    if (selectedSlot !in targets.indices) {
                        selectedSlot = 0
                    }

                    // Eyedropper button to sample directly from canvas
                    val btnEyedrop = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        background = ThemeManager.pillDrawable(context, d, active = canvasPicking, radiusDp = 8)
                        setPadding(dp(9), dp(5), dp(9), dp(5))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            dp(32)
                        ).apply { marginEnd = dp(6) }
                        addView(ImageView(context).apply {
                            setImageResource(R.drawable.ic_eyedropper)
                            setColorFilter(ThemeManager.pillTextColor(d, canvasPicking))
                            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(4) }
                        })
                        addView(TextView(context).apply {
                            text = "Pick"
                            textSize = 11.5f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(ThemeManager.pillTextColor(d, canvasPicking))
                        })
                        setOnClickListener {
                            if (canvasPicking) {
                                stopCanvasPick()
                            } else {
                                startCanvasPick(isAddingNew = false)
                            }
                            renderSwatches()
                        }
                    }
                    swatchRow.addView(btnEyedrop)

                    targets.forEachIndexed { idx, col ->
                        val isSel = selectedSlot == idx
                        val slotWrap = FrameLayout(context).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                                setMargins(dp(3), dp(1), dp(3), dp(1))
                            }
                        }
                        val dot = View(context).apply {
                            layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(col)
                                setStroke(
                                    dp(if (isSel) 3 else 1),
                                    if (isSel) accentBlue() else Color.parseColor("#64748B")
                                )
                            }
                            setOnClickListener {
                                stopCanvasPick()
                                if (isSel) {
                                    val prevLayer = getSelectedLayer() as? ImageLayer ?: return@setOnClickListener
                                    Dialogs.showColorPickerDialog(
                                        context = context,
                                        initialColor = col,
                                        project = getProject(),
                                        onLiveChange = { c ->
                                            selectedSlot = idx
                                            pendingAddMode = false
                                            applyColorToSlot(c)
                                        },
                                        onCancel = {
                                            updateSelectedLayerLive(prevLayer)
                                            renderSwatches()
                                        }
                                    ) { c ->
                                        selectedSlot = idx
                                        pendingAddMode = false
                                        applyColorToSlot(c)
                                        renderSwatches()
                                    }
                                } else {
                                    selectedSlot = idx
                                    renderSwatches()
                                }
                            }
                        }
                        slotWrap.addView(dot)
                        if (idx > 0 && isSel) {
                            val badge = TextView(context).apply {
                                text = "×"
                                textSize = 9.5f
                                typeface = Typeface.DEFAULT_BOLD
                                gravity = Gravity.CENTER
                                setTextColor(Color.WHITE)
                                background = GradientDrawable().apply {
                                    shape = GradientDrawable.OVAL
                                    setColor(ThemeManager.dangerColor(d))
                                }
                                layoutParams = FrameLayout.LayoutParams(dp(14), dp(14), Gravity.TOP or Gravity.END)
                                setOnClickListener {
                                    stopCanvasPick()
                                    val curLayer = getSelectedLayer() as? ImageLayer ?: return@setOnClickListener
                                    val nextExtra = curLayer.removeColorAdditional.toMutableList()
                                    val rmIdx = idx - 1
                                    if (rmIdx in nextExtra.indices) {
                                        nextExtra.removeAt(rmIdx)
                                        selectedSlot = (idx - 1).coerceAtLeast(0)
                                        updateSelectedLayerLive(curLayer.copy(removeColorAdditional = nextExtra))
                                        renderSwatches()
                                    }
                                }
                            }
                            slotWrap.addView(badge)
                        }
                        swatchRow.addView(slotWrap)
                    }

                    // '+' action to add another color to erase
                    val btnAddColor = TextView(context).apply {
                        text = "+"
                        textSize = 17f
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        setTextColor(ThemeManager.textPrimary(d))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(ThemeManager.cardElevatedBg(d))
                            setStroke(dp(1), ThemeManager.borderColor(d))
                        }
                        layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                            marginStart = dp(4)
                        }
                        setOnClickListener {
                            stopCanvasPick()
                            val prevLayer = getSelectedLayer() as? ImageLayer ?: return@setOnClickListener
                            val baseExtra = prevLayer.removeColorAdditional
                            val prevEnabled = prevLayer.removeColorEnabled
                            val seedColor = currentTargets(prevLayer).lastOrNull() ?: Color.WHITE
                            Dialogs.showColorPickerDialog(
                                context = context,
                                initialColor = seedColor,
                                project = getProject(),
                                onLiveChange = { c ->
                                    val curLayer = getSelectedLayer() as? ImageLayer ?: return@showColorPickerDialog
                                    val nextExtra = baseExtra + c
                                    selectedSlot = nextExtra.size
                                    updateSelectedLayerLive(curLayer.copy(removeColorEnabled = true, removeColorAdditional = nextExtra))
                                },
                                onCancel = {
                                    val curLayer = getSelectedLayer() as? ImageLayer ?: prevLayer
                                    selectedSlot = baseExtra.size
                                    updateSelectedLayerLive(curLayer.copy(removeColorEnabled = prevEnabled, removeColorAdditional = baseExtra))
                                    renderSwatches()
                                }
                            ) { c ->
                                val curLayer = getSelectedLayer() as? ImageLayer ?: prevLayer
                                val nextExtra = baseExtra + c
                                selectedSlot = nextExtra.size
                                updateSelectedLayerLive(curLayer.copy(removeColorEnabled = true, removeColorAdditional = nextExtra))
                                if (!swEnable.isChecked) swEnable.isChecked = true
                                renderSwatches()
                            }
                        }
                    }
                    swatchRow.addView(btnAddColor)
                }
                renderSwatchesRef = ::renderSwatches

                val headerRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(36)
                    ).apply { bottomMargin = dp(4) }
                    setPadding(dp(2), 0, dp(2), 0)
                }
                headerRow.addView(TextView(context).apply {
                    text = "Enabled : "
                    textSize = 13f
                    setTextColor(ThemeManager.textSecondary(d))
                })

                contentBox = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    visibility = if (il.removeColorEnabled) View.VISIBLE else View.GONE
                }

                swEnable = SwitchMaterial(context).apply {
                    isChecked = il.removeColorEnabled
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
                        contentBox.visibility = if (checked) View.VISIBLE else View.GONE
                        if (!checked) {
                            stopCanvasPick()
                            (left.parent as? android.widget.ScrollView)?.scrollTo(0, 0)
                        }
                        (getSelectedLayer() as? ImageLayer)?.let {
                            updateSelectedLayerLive(it.copy(removeColorEnabled = checked))
                        }
                    }
                }
                headerRow.addView(swEnable)
                pinHeaderRow(left, headerRow)
                left.addView(contentBox)

                pickLiveDot = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                        marginEnd = dp(6)
                    }
                }
                updatePickLiveDot(il.removeColorTarget)
                tvPickStatus = TextView(context).apply {
                    text = "Drag canvas to pick erase color"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(accentBlue())
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val btnCancelPick = TextView(context).apply {
                    text = "Done"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.pillTextColor(d, active = false))
                    background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 8)
                    setPadding(dp(8), dp(3), dp(8), dp(3))
                    setOnClickListener {
                        stopCanvasPick()
                        renderSwatches()
                    }
                }
                pickingBanner = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    visibility = View.GONE
                    setPadding(dp(4), dp(2), dp(4), dp(4))
                    addView(pickLiveDot)
                    addView(tvPickStatus)
                    addView(btnCancelPick)
                }
                contentBox.addView(pickingBanner)

                val hsSwatches = HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(4) }
                }
                swatchRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(2), dp(2), dp(2), dp(2))
                }
                hsSwatches.addView(swatchRow)
                contentBox.addView(hsSwatches)

                addPixelLabSlider(contentBox, "tolerance", 1, 80, il.removeColorTolerance.coerceIn(1, 80), { "$it%" }) { v ->
                    (getSelectedLayer() as? ImageLayer)?.let {
                        updateSelectedLayerLive(it.copy(removeColorEnabled = true, removeColorTolerance = v))
                    }
                }
                addPixelLabSlider(contentBox, "smooth edges", 0, 100, il.removeColorSmoothEdges.coerceIn(0, 100), { "$it%" }) { v ->
                    (getSelectedLayer() as? ImageLayer)?.let {
                        updateSelectedLayerLive(it.copy(removeColorEnabled = true, removeColorSmoothEdges = v))
                    }
                }

                canvasStage.onEyedropperColor = { picked ->
                    if (canvasPicking) {
                        updatePickLiveDot(picked)
                        tvPickStatus.text = "${PixelLoupeDrawer.formatHexRgb(picked)}  •  Release to erase"
                    }
                }
                canvasStage.onEyedropperCommit = { picked ->
                    if (canvasPicking) {
                        applyColorToSlot(picked)
                        stopCanvasPick()
                        renderSwatchesRef()
                    }
                }

                renderSwatches()
            }
            return true
        }

        "bg_presets" -> {
            buildPopupShell(body, centerVertically = true) { left ->
                val actionHs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
                val actionRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, dp(4))
                }
                fun addCompactAction(title: String, onClick: () -> Unit) {
                    val pill = TextView(context).apply {
                        text = title
                        textSize = 11f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(accentBlue())
                        gravity = Gravity.CENTER
                        background = cardPillDrawable(false)
                        elevation = dp(1).toFloat()
                        setPadding(dp(10), dp(4), dp(10), dp(4))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(dp(3), dp(1), dp(3), dp(1)) }
                        setOnClickListener { onClick() }
                    }
                    actionRow.addView(pill)
                }

                addCompactAction("+ Image") { onPickBgPresetImage() }
                addCompactAction("+ Color") {
                    val prevBg = getProject().activeArtboard().background
                    Dialogs.showColorPickerDialog(
                        context = context,
                        initialColor = prevBg.color,
                        project = getProject(),
                        onLiveChange = { picked ->
                            val p = getProject()
                            updateProjectLive(p.withActiveArtboardUpdated { ab ->
                                ab.copy(background = ab.background.copy(type = BackgroundType.COLOR, color = picked))
                            })
                        },
                        onCancel = {
                            val p = getProject()
                            updateProjectLive(p.withActiveArtboardUpdated { ab -> ab.copy(background = prevBg) })
                        }
                    ) { picked ->
                        val preset = SavedBackgroundPreset(
                            id = "bg_c_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                            name = "Color",
                            type = BackgroundType.COLOR,
                            color = picked,
                            isCustom = true
                        )
                        JsonPresetCodec.saveBgPreset(context, preset)
                        val p = getProject()
                        updateProjectLive(p.withActiveArtboardUpdated { ab ->
                            ab.copy(background = ab.background.copy(type = BackgroundType.COLOR, color = picked))
                        })
                        refreshActiveTool()
                    }
                }
                addCompactAction("+ Gradient") {
                    val prevBg = getProject().activeArtboard().background
                    Dialogs.showGradientMakerDialog(
                        context = context,
                        initial = prevBg.gradient,
                        project = getProject(),
                        onLiveChange = { grad ->
                            val p = getProject()
                            updateProjectLive(p.withActiveArtboardUpdated { ab ->
                                ab.copy(background = ab.background.copy(type = BackgroundType.GRADIENT, gradient = grad))
                            })
                        },
                        onCancel = {
                            val p = getProject()
                            updateProjectLive(p.withActiveArtboardUpdated { ab -> ab.copy(background = prevBg) })
                        }
                    ) { grad ->
                        val preset = SavedBackgroundPreset(
                            id = "bg_g_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                            name = "Gradient",
                            type = BackgroundType.GRADIENT,
                            gradient = grad,
                            isCustom = true
                        )
                        JsonPresetCodec.saveBgPreset(context, preset)
                        val p = getProject()
                        updateProjectLive(p.withActiveArtboardUpdated { ab ->
                            ab.copy(background = ab.background.copy(type = BackgroundType.GRADIENT, gradient = grad))
                        })
                        refreshActiveTool()
                    }
                }
                addCompactAction("+ Save Current") {
                    val bg = getProject().activeArtboard().background
                    when (bg.type) {
                        BackgroundType.TRANSPARENT -> {
                            Toast.makeText(context, "Set a color, gradient, or image background first", Toast.LENGTH_SHORT).show()
                        }
                        BackgroundType.COLOR -> {
                            JsonPresetCodec.saveBgPreset(
                                context,
                                SavedBackgroundPreset(
                                    id = "bg_cur_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                                    name = "Saved Color",
                                    type = BackgroundType.COLOR,
                                    color = bg.color,
                                    isCustom = true
                                )
                            )
                            Toast.makeText(context, "Saved to Background Presets", Toast.LENGTH_SHORT).show()
                            refreshActiveTool()
                        }
                        BackgroundType.GRADIENT -> {
                            JsonPresetCodec.saveBgPreset(
                                context,
                                SavedBackgroundPreset(
                                    id = "bg_cur_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                                    name = "Saved Gradient",
                                    type = BackgroundType.GRADIENT,
                                    gradient = bg.gradient,
                                    isCustom = true
                                )
                            )
                            Toast.makeText(context, "Saved to Background Presets", Toast.LENGTH_SHORT).show()
                            refreshActiveTool()
                        }
                        BackgroundType.IMAGE -> {
                            val srcPath = bg.imageUri
                            val savedPath = if (srcPath != null && File(srcPath).exists()) {
                                val srcFile = File(srcPath)
                                val ext = srcFile.extension.takeIf { it.isNotBlank() } ?: "png"
                                val dest = File(context.filesDir, "bg_presets/preset_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.$ext").apply {
                                    parentFile?.mkdirs()
                                }
                                runCatching { srcFile.copyTo(dest, overwrite = true); dest.absolutePath }.getOrDefault(srcPath)
                            } else srcPath
                            if (savedPath != null) {
                                JsonPresetCodec.saveBgPreset(
                                    context,
                                    SavedBackgroundPreset(
                                        id = "bg_cur_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                                        name = "Saved Image",
                                        type = BackgroundType.IMAGE,
                                        imageUri = savedPath,
                                        isCustom = true
                                    )
                                )
                                Toast.makeText(context, "Saved to Background Presets", Toast.LENGTH_SHORT).show()
                                refreshActiveTool()
                            }
                        }
                    }
                }
                actionHs.addView(actionRow)
                left.addView(actionHs)
                bindScrollMemory("bg_presets_actions", actionHs)

                val hs = HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    setPadding(0, dp(4), 0, 0)
                }
                bindScrollMemory("bg_presets_strip", hs)
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }

                val customPresets = JsonPresetCodec.loadSavedBgPresets(context)
                val builtInPresets = AppDefaults.defaultBgPresets
                val allPresets = customPresets + builtInPresets
                val curBg = getProject().activeArtboard().background

                for (item in allPresets) {
                    val isActive = when (item.type) {
                        BackgroundType.COLOR -> curBg.type == BackgroundType.COLOR && curBg.color == item.color
                        BackgroundType.GRADIENT -> curBg.type == BackgroundType.GRADIENT &&
                            JsonPresetCodec.gradToWebJson(curBg.gradient).toString() == JsonPresetCodec.gradToWebJson(item.gradient).toString()
                        BackgroundType.IMAGE -> curBg.type == BackgroundType.IMAGE && curBg.imageUri == item.imageUri
                        else -> false
                    }

                    val cardWrap = FrameLayout(context).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(60), dp(60)).apply {
                            setMargins(dp(4), dp(2), dp(4), dp(2))
                        }
                    }

                    val previewView = ImageView(context).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        )
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        val strokeCol = if (isActive) accentBlue() else Color.parseColor("#CBD5E1")
                        val strokeW = dp(if (isActive) 2 else 1)
                        when (item.type) {
                            BackgroundType.COLOR -> {
                                background = GradientDrawable().apply {
                                    setColor(item.color)
                                    cornerRadius = dp(6).toFloat()
                                    setStroke(strokeW, strokeCol)
                                }
                            }
                            BackgroundType.GRADIENT -> {
                                val cols = if (item.gradient.stops.size >= 2) {
                                    item.gradient.stops.map { it.color }.toIntArray()
                                } else intArrayOf(Color.BLACK, Color.WHITE)
                                val orient = when (item.gradient.type) {
                                    GradientDirection.LINEAR_H -> GradientDrawable.Orientation.LEFT_RIGHT
                                    GradientDirection.LINEAR_DIAG -> GradientDrawable.Orientation.TL_BR
                                    else -> GradientDrawable.Orientation.TOP_BOTTOM
                                }
                                background = GradientDrawable(orient, cols).apply {
                                    cornerRadius = dp(6).toFloat()
                                    setStroke(strokeW, strokeCol)
                                }
                            }
                            BackgroundType.IMAGE -> {
                                background = GradientDrawable().apply {
                                    setColor(Color.parseColor("#E2E8F0"))
                                    cornerRadius = dp(6).toFloat()
                                    setStroke(strokeW, strokeCol)
                                }
                                clipToOutline = true
                                item.imageUri?.let { uri ->
                                    val iv = this
                                    val appCtx = context.applicationContext
                                    RenderCacheManager.submitAsyncTask("bg_preset_$uri") {
                                        val bmp = PixelLabRenderer.loadBitmap(appCtx, uri)
                                        if (bmp != null) {
                                            iv.post {
                                                if (iv.isAttachedToWindow && !bmp.isRecycled) {
                                                    iv.setImageBitmap(bmp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            else -> Unit
                        }
                        setOnClickListener {
                            val p = getProject()
                            updateProjectLive(
                                p.withActiveArtboardUpdated { ab ->
                                    ab.copy(
                                        background = ab.background.copy(
                                            type = item.type,
                                            color = if (item.type == BackgroundType.COLOR) item.color else ab.background.color,
                                            gradient = if (item.type == BackgroundType.GRADIENT) item.gradient else ab.background.gradient,
                                            imageUri = if (item.type == BackgroundType.IMAGE) item.imageUri else ab.background.imageUri
                                        )
                                    )
                                }
                            )
                            refreshActiveTool()
                        }
                    }
                    cardWrap.addView(previewView)

                    if (item.isCustom) {
                        val delBadge = TextView(context).apply {
                            text = "×"
                            textSize = 11f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(Color.WHITE)
                            gravity = Gravity.CENTER
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(Color.argb(200, 220, 38, 38))
                            }
                            layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP or Gravity.END).apply {
                                setMargins(0, dp(2), dp(2), 0)
                            }
                            setOnClickListener {
                                JsonPresetCodec.deleteBgPreset(context, item.id)
                                refreshActiveTool()
                            }
                        }
                        cardWrap.addView(delBadge)
                    }

                    row.addView(cardWrap)
                }

                // Async legacy background asset thumbs off main thread
                val legacyAppCtx = context.applicationContext
                RenderCacheManager.ioExecutor.execute {
                    val legacyBgs = AssetRepository.loadBackgrounds(legacyAppCtx)
                    row.post {
                        if (!row.isAttachedToWindow) return@post
                        for (item in legacyBgs) {
                            val iv = ImageView(context).apply {
                                layoutParams = LinearLayout.LayoutParams(dp(60), dp(60)).apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                background = GradientDrawable().apply {
                                    setColor(Color.parseColor("#E2E8F0"))
                                    cornerRadius = dp(6).toFloat()
                                }
                                clipToOutline = true
                                setOnClickListener {
                                    val p = getProject()
                                    updateProjectLive(
                                        p.withActiveArtboardUpdated { ab ->
                                            ab.copy(background = ab.background.copy(type = BackgroundType.IMAGE, imageUri = item.fullUri))
                                        }
                                    )
                                    refreshActiveTool()
                                }
                            }
                            row.addView(iv)
                            RenderCacheManager.submitAsyncTask("legacy_bg_${item.thumbUri}") {
                                val bmp = PixelLabRenderer.loadBitmap(legacyAppCtx, item.thumbUri)
                                if (bmp != null) {
                                    iv.post {
                                        if (iv.isAttachedToWindow && !bmp.isRecycled) {
                                            iv.setImageBitmap(bmp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                hs.addView(row)
                left.addView(hs)
            }
            return true
        }

        "fx_vignette" -> {
            buildPopupShell(body, centerVertically = false) { left ->
                val content = addUnifiedColorSection(
                    parent = left,
                    sectionKey = "fx_vignette",
                    showEnableToggle = true,
                    initialEnabled = proj.effects.vignetteEnabled,
                    currentColor = { getProject().effects.vignetteColor },
                    onToggleEnabled = { en ->
                        val p = getProject()
                        updateProjectLive(p.copy(effects = p.effects.copy(vignetteEnabled = en)))
                    },
                    onPickColor = { c ->
                        val p = getProject()
                        updateProjectLive(p.copy(effects = p.effects.copy(vignetteEnabled = true, vignetteColor = c)))
                    }
                )
                addPixelLabSlider(content, "alpha", 0, 255, proj.effects.vignetteAlpha, { "$it" }) { v ->
                    val p = getProject()
                    updateProjectLive(p.copy(effects = p.effects.copy(vignetteEnabled = true, vignetteAlpha = v)))
                }
            }
            return true
        }

        "fx_noise" -> {
            buildPopupShell(body, centerVertically = false) { left ->
                val content = addEnabledSection(left, proj.effects.noiseEnabled) { en ->
                    val p = getProject()
                    updateProjectLive(p.copy(effects = p.effects.copy(noiseEnabled = en)))
                }
                addPixelLabSlider(content, "alpha", 0, 200, proj.effects.noiseAlpha, { "$it" }) { v ->
                    val p = getProject()
                    updateProjectLive(p.copy(effects = p.effects.copy(noiseEnabled = true, noiseAlpha = v)))
                }
                addPixelLabSlider(content, "grain scale", 2, 20, proj.effects.noiseScale, { "$it" }) { v ->
                    val p = getProject()
                    updateProjectLive(p.copy(effects = p.effects.copy(noiseEnabled = true, noiseScale = v)))
                }
            }
            return true
        }

        "fx_stripes" -> {
            buildPopupShell(body, centerVertically = false) { left ->
                val content = addEnabledSection(left, proj.effects.stripesEnabled) { en ->
                    val p = getProject()
                    updateProjectLive(p.copy(effects = p.effects.copy(stripesEnabled = en)))
                }
                addPixelLabSlider(content, "alpha", 0, 200, proj.effects.stripesAlpha, { "$it" }) { v ->
                    val p = getProject()
                    updateProjectLive(p.copy(effects = p.effects.copy(stripesEnabled = true, stripesAlpha = v)))
                }
                addPixelLabSlider(content, "repeat count", 2, 40, proj.effects.stripesRepeat, { "$it" }) { v ->
                    val p = getProject()
                    updateProjectLive(p.copy(effects = p.effects.copy(stripesEnabled = true, stripesRepeat = v)))
                }
            }
            return true
        }

        "fx_brightness" -> {
            buildPopupShell(body) { left ->
                addPixelLabSlider(left, "brightness", -100, 100, proj.effects.brightness, { "$it" }) { v ->
                    val p = getProject()
                    updateProjectLive(p.copy(effects = p.effects.copy(brightness = v)))
                }
            }
            return true
        }

        "fx_contrast" -> {
            buildPopupShell(body) { left ->
                addPixelLabSlider(left, "contrast", -80, 150, proj.effects.contrast, { "$it" }) { v ->
                    val p = getProject()
                    updateProjectLive(p.copy(effects = p.effects.copy(contrast = v)))
                }
            }
            return true
        }

        "fx_hue" -> {
            buildPopupShell(body) { left ->
                addPixelLabSlider(left, "hue", -180, 180, proj.effects.hue, { "${it}°" }) { v ->
                    val p = getProject()
                    updateProjectLive(p.copy(effects = p.effects.copy(hue = v)))
                }
            }
            return true
        }

        "fx_saturation" -> {
            buildPopupShell(body) { left ->
                addPixelLabSlider(left, "saturation", -100, 150, proj.effects.saturation, { "$it" }) { v ->
                    val p = getProject()
                    updateProjectLive(p.copy(effects = p.effects.copy(saturation = v)))
                }
            }
            return true
        }
    }
    return false
}

internal fun ToolPanelHost.buildCropToolUi(body: LinearLayout, isImageLayer: Boolean) {
    val ratios: List<Triple<String, Int, Float?>> = listOf(
        Triple("Free", R.drawable.ic_crop_tool, null),
        Triple("1:1", R.drawable.ic_aspect_1_1, 1f),
        Triple("3:4", R.drawable.ic_aspect_3_4, 3f / 4f),
        Triple("4:3", R.drawable.ic_aspect_4_3, 4f / 3f),
        Triple("16:9", R.drawable.ic_aspect_16_9, 16f / 9f),
        Triple("9:16", R.drawable.ic_aspect_9_16, 9f / 16f)
    )

    val d = isDark()
    val inactiveTint = ThemeManager.iconInactive(d)
    val selectedTint = ThemeManager.iconActive(d)
    val dividerColor = ThemeManager.dividerColor(d)

    fun formatDeg(deg: Float): String {
        val clean = if (abs(deg) < 0.05f) 0f else deg
        return String.format(Locale.US, "%.1f°", clean)
    }

    data class OptTile(
        val root: LinearLayout,
        val icon: ImageView,
        val label: TextView
    )

    fun styleOptTile(tile: OptTile, selected: Boolean) {
        if (selected) {
            tile.root.background = GradientDrawable().apply {
                setColor(ThemeManager.selectedStripBubble(d))
                cornerRadius = dp(10).toFloat()
                if (d) setStroke(dp(1), ThemeManager.accentPrimary(true))
            }
            tile.icon.setColorFilter(selectedTint)
            tile.label.setTextColor(selectedTint)
        } else {
            tile.root.background = null
            tile.icon.setColorFilter(inactiveTint)
            tile.label.setTextColor(inactiveTint)
        }
    }

    fun createOptTile(
        iconRes: Int,
        labelText: String,
        minW: Int = dp(64),
        endMargin: Int = dp(4),
        onClick: () -> Unit
    ): OptTile {
        val tileLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumWidth = minW
            setPadding(dp(8), dp(8), dp(8), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = endMargin
            }
        }
        val iv = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(23), dp(23))
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(iconRes)
            setColorFilter(inactiveTint)
        }
        val tv = TextView(context).apply {
            text = labelText
            textSize = 10.5f
            isSingleLine = true
            maxLines = 1
            gravity = Gravity.CENTER
            setTextColor(inactiveTint)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
            }
        }
        tileLayout.addView(iv)
        tileLayout.addView(tv)
        val holder = OptTile(tileLayout, iv, tv)
        tileLayout.setOnClickListener { onClick() }
        return holder
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        showActionCol = true,
        onReset = {
            cropFeatureEnabled = true
            cropStraightenBarOpen = false
            canvasStage.resetCrop()
            canvasStage.toolMode = CanvasStageView.StageToolMode.CROP
            if (isImageLayer) {
                (getSelectedLayer() as? ImageLayer)?.let { img ->
                    updateSelectedLayerLive(
                        img.copy(
                            circularCrop = false,
                            flipH = false,
                            flipV = false
                        )
                    )
                }
            } else {
                val p = getProject()
                updateProjectLive(
                    p.withActiveArtboardUpdated { ab ->
                        ab.copy(
                            background = ab.background.copy(
                                circular = false,
                                flipH = false,
                                flipV = false,
                                imageRotation = 0
                            )
                        )
                    }
                )
            }
            refreshActiveTool()
        }
    ) { leftCol ->
        leftCol.setPadding(dp(8), dp(4), dp(4), dp(4))

        var currentAngle = canvasStage.straightenAngle.coerceIn(-45f, 45f)
        var suppressSlider = false

        val topSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            )
        }

        val enabledHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val enabledLabel = TextView(context).apply {
            text = "Enabled : "
            textSize = 13f
            setTextColor(ThemeManager.textSecondary(d))
        }
        val cropContentBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(72)
            ).apply {
                topMargin = dp(2)
            }
            visibility = if (cropFeatureEnabled) View.VISIBLE else View.GONE
        }
        val enabledSwitch = SwitchMaterial(context).apply {
            isChecked = cropFeatureEnabled
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            ThemeManager.applySwitchTheme(this, d)
            setOnCheckedChangeListener { _, isChecked ->
                cropFeatureEnabled = isChecked
                cropContentBox.visibility = if (isChecked) View.VISIBLE else View.GONE
                if (!isChecked) {
                    cropStraightenBarOpen = false
                }
                canvasStage.toolMode = if (isChecked) {
                    CanvasStageView.StageToolMode.CROP
                } else {
                    CanvasStageView.StageToolMode.NORMAL
                }
            }
        }
        enabledHeaderRow.addView(enabledLabel)
        enabledHeaderRow.addView(enabledSwitch)

        val straightenBarRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
        }

        val tvStraightenVal = TextView(context).apply {
            text = formatDeg(currentAngle)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(tealColor())
            minWidth = dp(44)
            gravity = Gravity.CENTER
        }

        val btnMinus = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            background = ThemeManager.circleButtonDrawable(context, d)
            ThemeManager.styleOutlineCircleView(this)
            setImageResource(R.drawable.ic_minus)
            setColorFilter(ThemeManager.textPrimary(d))
            setPadding(dp(6), dp(6), dp(6), dp(6))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }

        val seekStraighten = SeekBar(context).apply {
            max = 180
            minimumHeight = 0
            ThemeManager.applySeekBarTheme(this, d)
            layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f)
        }

        val btnPlus = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            background = ThemeManager.circleButtonDrawable(context, d)
            ThemeManager.styleOutlineCircleView(this)
            setImageResource(R.drawable.ic_plus_simple)
            setColorFilter(ThemeManager.textPrimary(d))
            setPadding(dp(6), dp(6), dp(6), dp(6))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }

        val btnAngleReset = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                marginStart = dp(4)
            }
            background = ThemeManager.circleButtonDrawable(context, d)
            ThemeManager.styleOutlineCircleView(this)
            setImageResource(R.drawable.ic_reset)
            setColorFilter(ThemeManager.textPrimary(d))
            setPadding(dp(6), dp(6), dp(6), dp(6))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }

        straightenBarRow.addView(tvStraightenVal)
        straightenBarRow.addView(btnMinus)
        straightenBarRow.addView(seekStraighten)
        straightenBarRow.addView(btnPlus)
        straightenBarRow.addView(btnAngleReset)

        topSlot.addView(enabledHeaderRow)
        topSlot.addView(straightenBarRow)
        pinHeaderRow(leftCol, topSlot, horizontalPadDp = 8, topPadDp = 4)

        val straightenWrap = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        lateinit var straightenTile: OptTile
        val straightenModDot = View(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(6), dp(6), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(6)
                marginEnd = dp(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2F6BFF"))
            }
            visibility = View.GONE
        }

        fun syncTopAndStraightenUi(angleDeg: Float) {
            currentAngle = angleDeg.coerceIn(-45f, 45f)
            val modified = abs(currentAngle) > 0.05f
            tvStraightenVal.text = formatDeg(currentAngle)
            btnAngleReset.visibility = if (modified) View.VISIBLE else View.GONE
            straightenModDot.visibility = if (modified && !cropStraightenBarOpen) View.VISIBLE else View.GONE

            val showSlider = cropFeatureEnabled && cropStraightenBarOpen
            straightenBarRow.visibility = if (showSlider) View.VISIBLE else View.GONE
            enabledHeaderRow.visibility = if (showSlider) View.GONE else View.VISIBLE
            styleOptTile(straightenTile, showSlider)
        }

        straightenTile = createOptTile(
            R.drawable.ic_straighten_cw,
            "Straighten",
            minW = dp(62),
            endMargin = 0
        ) {
            cropStraightenBarOpen = !cropStraightenBarOpen
            syncTopAndStraightenUi(currentAngle)
        }
        straightenWrap.addView(straightenTile.root)
        straightenWrap.addView(straightenModDot)
        cropContentBox.addView(straightenWrap)

        cropContentBox.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(42)).apply {
                marginStart = dp(4)
                marginEnd = dp(6)
            }
            setBackgroundColor(dividerColor)
        })

        val optionsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                1f
            )
        }
        val optionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(4), 0)
        }
        optionsScroll.addView(optionsRow)
        cropContentBox.addView(optionsScroll)
        leftCol.addView(cropContentBox)
        bindScrollMemory("crop_strip", optionsScroll)

        suppressSlider = true
        seekStraighten.progress = ((currentAngle + 45f) * 2f).roundToInt().coerceIn(0, 180)
        suppressSlider = false
        syncTopAndStraightenUi(currentAngle)

        fun applyAngleFromStepper(nextDeg: Float) {
            val clamped = nextDeg.coerceIn(-45f, 45f)
            suppressSlider = true
            seekStraighten.progress = ((clamped + 45f) * 2f).roundToInt().coerceIn(0, 180)
            suppressSlider = false
            canvasStage.setStraightenAngle(clamped)
            syncTopAndStraightenUi(clamped)
        }

        seekStraighten.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (suppressSlider) return
                val deg = -45f + progress * 0.5f
                if (fromUser) {
                    canvasStage.setStraightenAngle(deg)
                }
                syncTopAndStraightenUi(deg)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                RenderCacheManager.setInteractiveDrag(true)
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                RenderCacheManager.setInteractiveDrag(false)
            }
        })

        btnMinus.setOnClickListener { applyAngleFromStepper(currentAngle - 0.5f) }
        btnPlus.setOnClickListener { applyAngleFromStepper(currentAngle + 0.5f) }
        btnAngleReset.setOnClickListener {
            ThemeManager.animateResetSpin(btnAngleReset)
            applyAngleFromStepper(0f)
        }

        val ratioTiles = mutableListOf<Pair<Float?, OptTile>>()
        lateinit var manualTile: OptTile
        fun syncRatioHighlights() {
            val isManual = canvasStage.cropManualMode
            styleOptTile(manualTile, isManual)
            val curRatio = canvasStage.cropAspectRatio
            for ((r, tile) in ratioTiles) {
                val isSel = !isManual && (
                    (r == null && curRatio == null) ||
                        (r != null && curRatio != null && abs(r - curRatio) < 0.001f)
                    )
                styleOptTile(tile, isSel)
            }
        }

        manualTile = createOptTile(R.drawable.ic_marquee_select, "Manual") {
            canvasStage.enableManualCropMode()
            syncRatioHighlights()
        }
        optionsRow.addView(manualTile.root)

        for ((label, iconRes, ratio) in ratios) {
            val tile = createOptTile(iconRes, label) {
                canvasStage.setCropAspectRatio(ratio)
                syncRatioHighlights()
            }
            ratioTiles.add(ratio to tile)
            optionsRow.addView(tile.root)
        }
        syncRatioHighlights()

        optionsRow.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(40)).apply {
                setMargins(dp(4), dp(4), dp(6), dp(4))
            }
            setBackgroundColor(dividerColor)
        })

        fun addActionTile(
            iconRes: Int,
            label: String,
            activeProvider: () -> Boolean = { false },
            onClick: () -> Unit
        ) {
            lateinit var tile: OptTile
            tile = createOptTile(iconRes, label) {
                onClick()
                styleOptTile(tile, activeProvider())
            }
            styleOptTile(tile, activeProvider())
            optionsRow.addView(tile.root)
        }

        if (isImageLayer) {
            addActionTile(
                R.drawable.ic_circle_outline,
                "Circle",
                { (getSelectedLayer() as? ImageLayer)?.circularCrop == true }
            ) {
                (getSelectedLayer() as? ImageLayer)?.let {
                    updateSelectedLayerLive(it.copy(circularCrop = !it.circularCrop))
                }
            }
            addActionTile(
                R.drawable.ic_flip_h,
                "Flip H",
                { (getSelectedLayer() as? ImageLayer)?.flipH == true }
            ) {
                (getSelectedLayer() as? ImageLayer)?.let {
                    updateSelectedLayerLive(it.copy(flipH = !it.flipH))
                }
            }
            addActionTile(
                R.drawable.ic_flip_v,
                "Flip V",
                { (getSelectedLayer() as? ImageLayer)?.flipV == true }
            ) {
                (getSelectedLayer() as? ImageLayer)?.let {
                    updateSelectedLayerLive(it.copy(flipV = !it.flipV))
                }
            }
        } else {
            addActionTile(
                R.drawable.ic_circle_outline,
                "Circle",
                { getProject().activeArtboard().background.circular }
            ) {
                val p = getProject()
                updateProjectLive(p.withActiveArtboardUpdated { ab ->
                    ab.copy(background = ab.background.copy(circular = !ab.background.circular))
                })
            }
            addActionTile(
                R.drawable.ic_flip_h,
                "Flip H",
                { getProject().activeArtboard().background.flipH }
            ) {
                val p = getProject()
                updateProjectLive(p.withActiveArtboardUpdated { ab ->
                    ab.copy(background = ab.background.copy(flipH = !ab.background.flipH))
                })
            }
            addActionTile(
                R.drawable.ic_flip_v,
                "Flip V",
                { getProject().activeArtboard().background.flipV }
            ) {
                val p = getProject()
                updateProjectLive(p.withActiveArtboardUpdated { ab ->
                    ab.copy(background = ab.background.copy(flipV = !ab.background.flipV))
                })
            }
            addActionTile(R.drawable.ic_rotate_bg, "Rotate 90°") {
                val p = getProject()
                updateProjectLive(p.withActiveArtboardUpdated { ab ->
                    val rot = (ab.background.imageRotation + 90) % 360
                    ab.copy(background = ab.background.copy(imageRotation = rot))
                })
            }
        }
    }
}

internal fun ToolPanelHost.applyImageLayerCrop(): Boolean {
    val sel = getSelectedLayer() as? ImageLayer ?: return false
    val rect = RectF(canvasStage.cropRect)
    val angle = canvasStage.straightenAngle
    val fullW = sel.width.coerceAtLeast(1f)
    val fullH = sel.height.coerceAtLeast(1f)

    val isNoOp = rect.left <= 0.5f &&
        rect.top <= 0.5f &&
        abs(rect.width() - fullW) < 0.5f &&
        abs(rect.height() - fullH) < 0.5f &&
        abs(angle) < 0.05f
    if (isNoOp) {
        return false
    }

    val srcBmp = PixelLabRenderer.loadBitmap(context, sel.uriString) ?: return false
    val layerAspect = (fullW / fullH).coerceIn(0.05f, 20f)
    val maxBase = max(srcBmp.width, srcBmp.height).coerceIn(256, 4608).toFloat()
    val tmpW: Int
    val tmpH: Int
    if (layerAspect >= 1f) {
        tmpW = maxBase.roundToInt().coerceAtLeast(1)
        tmpH = (maxBase / layerAspect).roundToInt().coerceAtLeast(1)
    } else {
        tmpH = maxBase.roundToInt().coerceAtLeast(1)
        tmpW = (maxBase * layerAspect).roundToInt().coerceAtLeast(1)
    }

    var tmpBmp: Bitmap? = null
    var croppedBmp: Bitmap? = null
    val savedOk = try {
        tmpBmp = Bitmap.createBitmap(tmpW, tmpH, Bitmap.Config.ARGB_8888)
        val tmpCanvas = Canvas(tmpBmp)
        tmpCanvas.save()
        tmpCanvas.translate(tmpW * 0.5f, tmpH * 0.5f)
        if (abs(angle) > 0.01f) {
            tmpCanvas.rotate(angle)
        }
        tmpCanvas.scale(if (sel.flipH) -1f else 1f, if (sel.flipV) -1f else 1f)
        val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val dstRect = RectF(-tmpW * 0.5f, -tmpH * 0.5f, tmpW * 0.5f, tmpH * 0.5f)
        tmpCanvas.drawBitmap(srcBmp, null, dstRect, drawPaint)
        tmpCanvas.restore()

        val sx = tmpW.toFloat() / fullW
        val sy = tmpH.toFloat() / fullH
        val cx = (rect.left * sx).roundToInt().coerceIn(0, tmpW - 1)
        val cy = (rect.top * sy).roundToInt().coerceIn(0, tmpH - 1)
        val cw = (rect.width() * sx).roundToInt().coerceIn(1, tmpW - cx)
        val ch = (rect.height() * sy).roundToInt().coerceIn(1, tmpH - cy)

        croppedBmp = Bitmap.createBitmap(tmpBmp, cx, cy, cw, ch)
        if (croppedBmp !== tmpBmp && !tmpBmp.isRecycled) {
            tmpBmp.recycle()
        }
        true
    } catch (_: OutOfMemoryError) {
        PixelLabRenderer.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        if (tmpBmp != null && !tmpBmp.isRecycled) tmpBmp.recycle()
        if (croppedBmp != null && !croppedBmp.isRecycled) croppedBmp.recycle()
        Toast.makeText(context, "Image too large for device memory", Toast.LENGTH_SHORT).show()
        false
    }
    if (!savedOk || croppedBmp == null) return false

    val outFile = File(context.filesDir, "media/crop_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.png").apply {
        parentFile?.mkdirs()
    }
    val compressedOk = runCatching {
        FileOutputStream(outFile).use { out ->
            croppedBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        true
    }.getOrDefault(false)
    if (!croppedBmp.isRecycled) {
        croppedBmp.recycle()
    }
    if (!compressedOk) return false

    val localDx = rect.centerX() - fullW * 0.5f
    val localDy = rect.centerY() - fullH * 0.5f
    val rad = sel.rotation * PI / 180.0
    val nx = sel.x + (localDx * cos(rad) - localDy * sin(rad)).toFloat()
    val ny = sel.y + (localDx * sin(rad) + localDy * cos(rad)).toFloat()

    val prev = snapshotBeforeEdit ?: getProject()
    pushHistory(prev)

    val updatedLayer = sel.copy(
        uriString = outFile.absolutePath,
        x = nx,
        y = ny,
        width = rect.width().coerceAtLeast(24f),
        height = rect.height().coerceAtLeast(24f),
        flipH = false,
        flipV = false
    )
    val curProj = getProject()
    canvasStage.suppressNextAutoFit = true
    updateProjectLive(curProj.copy(layers = curProj.layers.map { if (it.id == sel.id) updatedLayer else it }))
    onRestoreSelection(sel.id)
    return true
}

internal fun ToolPanelHost.applyCanvasCrop(): Boolean {
    val proj = getProject()
    val ab = proj.activeArtboard()
    val rect = RectF(canvasStage.cropRect)
    val angle = canvasStage.straightenAngle
    val oldW = ab.width.toFloat().coerceAtLeast(1f)
    val oldH = ab.height.toFloat().coerceAtLeast(1f)

    val isNoOp = rect.left <= 0.5f &&
        rect.top <= 0.5f &&
        abs(rect.width() - oldW) < 0.5f &&
        abs(rect.height() - oldH) < 0.5f &&
        abs(angle) < 0.05f
    if (isNoOp) {
        return false
    }

    val cx = rect.left.roundToInt().coerceIn(0, (ab.width - 24).coerceAtLeast(0))
    val cy = rect.top.roundToInt().coerceIn(0, (ab.height - 24).coerceAtLeast(0))
    val nw = rect.width().roundToInt().coerceIn(1, (ab.width - cx).coerceAtLeast(1))
    val nh = rect.height().roundToInt().coerceIn(1, (ab.height - cy).coerceAtLeast(1))

    var nextBg = ab.background
    if (ab.background.type == BackgroundType.IMAGE && ab.background.imageUri != null) {
        var outBmp: Bitmap? = null
        val saved = try {
            outBmp = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
            val c = Canvas(outBmp)
            c.save()
            c.translate(-cx.toFloat(), -cy.toFloat())
            if (abs(angle) > 0.01f) {
                c.rotate(angle, oldW * 0.5f, oldH * 0.5f)
            }
            val neutralProj = proj.copy(
                width = ab.width,
                height = ab.height,
                effects = EffectsState(),
                background = ab.background.copy(
                    circular = false,
                    cornerRadii = listOf(0f, 0f, 0f, 0f)
                )
            )
            PixelLabRenderer.renderBackground(context, c, neutralProj, oldW, oldH)
            c.restore()

            val outFile = File(context.filesDir, "media/bg_crop_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.png").apply {
                parentFile?.mkdirs()
            }
            val ok = runCatching {
                FileOutputStream(outFile).use { out ->
                    outBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                true
            }.getOrDefault(false)
            if (ok) {
                nextBg = ab.background.copy(
                    imageUri = outFile.absolutePath,
                    imageRotation = 0,
                    flipH = false,
                    flipV = false
                )
            }
            ok
        } catch (_: OutOfMemoryError) {
            PixelLabRenderer.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
            Toast.makeText(context, "Image too large for device memory", Toast.LENGTH_SHORT).show()
            false
        } finally {
            if (outBmp != null && !outBmp.isRecycled) outBmp.recycle()
        }
        if (!saved && ab.background.type == BackgroundType.IMAGE) {
            return false
        }
    }

    val rad = angle * PI / 180.0
    val cosA = cos(rad).toFloat()
    val sinA = sin(rad).toFloat()
    val halfOldW = ab.x + oldW * 0.5f
    val halfOldH = ab.y + oldH * 0.5f
    val newLayers = proj.layers.map { l ->
        val insideAb = l.x >= ab.x - 16f && l.x <= ab.x + oldW + 16f &&
            l.y >= ab.y - 16f && l.y <= ab.y + oldH + 16f
        if (!insideAb) l else {
            val dx = l.x - halfOldW
            val dy = l.y - halfOldH
            val rx = halfOldW + dx * cosA - dy * sinA
            val ry = halfOldH + dx * sinA + dy * cosA
            l.copyBase(
                x = rx - cx,
                y = ry - cy,
                rotation = l.rotation + angle
            )
        }
    }

    val prev = snapshotBeforeEdit ?: proj
    pushHistory(prev)

    val croppedProj = proj
        .copy(layers = newLayers)
        .withActiveArtboardUpdated { curAb -> curAb.copy(width = nw, height = nh, background = nextBg) }
    canvasStage.suppressNextAutoFit = true
    updateProjectLive(croppedProj)
    onRestoreSelection(getSelectedLayer()?.id)
    return true
}
