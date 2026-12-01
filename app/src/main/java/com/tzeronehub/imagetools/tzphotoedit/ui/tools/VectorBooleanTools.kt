package com.tzeronehub.imagetools.tzphotoedit.ui.tools

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tzeronehub.imagetools.tzphotoedit.R
import com.tzeronehub.imagetools.tzphotoedit.engine.ShapeBuilderMode
import com.tzeronehub.imagetools.tzphotoedit.engine.VectorBooleanEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.VectorBooleanOp
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.ui.Dialogs
import com.tzeronehub.imagetools.tzphotoedit.ui.ThemeManager
import com.tzeronehub.imagetools.tzphotoedit.view.CanvasStageView
import kotlin.math.max
import kotlin.math.roundToInt

private fun resolveVectorTargets(
    proj: ProjectState,
    sel: CanvasLayer?,
    selectedIds: Set<String>
): List<CanvasLayer> {
    if (selectedIds.size >= 2) {
        val multi = proj.layers.filter { it.id in selectedIds && VectorBooleanEngine.isBooleanSupported(it) }
        if (multi.size >= 2) return multi
    }
    if (sel != null && VectorBooleanEngine.isBooleanSupported(sel)) {
        return VectorBooleanEngine.findOverlappingGroupForLayer(proj, sel)
    }
    return emptyList()
}

internal fun ToolPanelHost.populateVectorBooleanAndArtboardTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?,
    proj: ProjectState
): Boolean {
    when (toolId) {
        "shape_boolean" -> {
            buildPopupShell(body, centerVertically = false) { left ->
                val d = isDark()
                val targets = resolveVectorTargets(getProject(), getSelectedLayer(), getSelectedLayerIds())

                val tvStatus = TextView(context).apply {
                    text = if (targets.size >= 2) {
                        "${targets.size} layers ready (Pathfinder)"
                    } else {
                        "Overlap or multi-select 2+ layers"
                    }
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.textSecondary(d))
                    setPadding(dp(2), dp(2), dp(2), dp(6))
                }
                left.addView(tvStatus)

                val hs = HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                }
                bindScrollMemory("shape_boolean_row", hs)
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(2), 0, dp(2))
                }

                fun addBoolButton(iconRes: Int, label: String, active: Boolean = false, onClick: () -> Unit) {
                    val pill = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = cardPillDrawable(active)
                        setPadding(dp(12), dp(8), dp(12), dp(8))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
                        setOnClickListener { onClick() }
                    }
                    val iv = ImageView(context).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) }
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageResource(iconRes)
                        setColorFilter(if (active) ThemeManager.pillTextColor(d, true) else accentBlue())
                    }
                    val tv = TextView(context).apply {
                        text = label
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(if (active) ThemeManager.pillTextColor(d, true) else accentBlue())
                    }
                    pill.addView(iv)
                    pill.addView(tv)
                    row.addView(pill)
                }

                fun runOp(op: VectorBooleanOp) {
                    val curProj = getProject()
                    val curTargets = resolveVectorTargets(curProj, getSelectedLayer(), getSelectedLayerIds())
                    if (curTargets.size < 2) {
                        Toast.makeText(
                            context,
                            "Select or overlap at least 2 layers",
                            Toast.LENGTH_SHORT
                        ).show()
                        return
                    }
                    val ids = curTargets.mapTo(LinkedHashSet()) { it.id }
                    val res = VectorBooleanEngine.executeBooleanOp(context, curProj, ids, op)
                    val newId = res?.second
                    if (res == null || newId == null) {
                        Toast.makeText(
                            context,
                            "No overlapping area to create ${op.label}",
                            Toast.LENGTH_SHORT
                        ).show()
                        return
                    }
                    updateProjectLive(res.first)
                    onSelectLayerIds(setOf(newId))
                    onRestoreSelection(newId)
                    Toast.makeText(context, "${op.label} applied (editable shape)", Toast.LENGTH_SHORT).show()
                    refreshActiveTool()
                }

                addBoolButton(R.drawable.ic_boolean_unite, "Unite") { runOp(VectorBooleanOp.UNITE) }
                addBoolButton(R.drawable.ic_boolean_subtract, "Subtract") { runOp(VectorBooleanOp.SUBTRACT) }
                addBoolButton(R.drawable.ic_boolean_intersect, "Intersect") { runOp(VectorBooleanOp.INTERSECT) }
                addBoolButton(R.drawable.ic_boolean_exclude, "Exclude") { runOp(VectorBooleanOp.EXCLUDE) }
                addBoolButton(R.drawable.ic_shape_builder, "Shape Builder", active = true) {
                    val curProj = getProject()
                    val curTargets = resolveVectorTargets(curProj, getSelectedLayer(), getSelectedLayerIds())
                    if (curTargets.size < 2) {
                        Toast.makeText(
                            context,
                            "Select or overlap at least 2 layers",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        openTool("shape_builder", "Shape Builder")
                    }
                }

                hs.addView(row)
                left.addView(hs)
            }
            return true
        }

        "shape_builder" -> {
            val targets = resolveVectorTargets(proj, sel, getSelectedLayerIds())
            if (canvasStage.getShapeBuilderSession() == null) {
                if (targets.size < 2 || !canvasStage.initShapeBuilder(targets)) {
                    Toast.makeText(
                        context,
                        "Select or overlap 2+ layers first",
                        Toast.LENGTH_SHORT
                    ).show()
                    cancelCurrentTool()
                    return true
                }
            }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHAPE_BUILDER

            buildPopupShell(
                body = body,
                centerVertically = false,
                showActionCol = true,
                onReset = {
                    val baseProj = snapshotBeforeEdit ?: getProject()
                    val resetTargets = resolveVectorTargets(baseProj, getSelectedLayer(), getSelectedLayerIds())
                    if (resetTargets.size >= 2) {
                        canvasStage.initShapeBuilder(resetTargets)
                    }
                    refreshActiveTool()
                }
            ) { left ->
                val d = isDark()
                val tvHint = TextView(context).apply {
                    text = "Tap or drag across regions to merge (+) or subtract (−)"
                    textSize = 11.5f
                    setTextColor(ThemeManager.textSecondary(d))
                    setPadding(dp(2), dp(2), dp(2), dp(6))
                }
                left.addView(tvHint)

                val controlsRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(2), 0, dp(4))
                }

                fun makeModePill(
                    iconRes: Int,
                    label: String,
                    active: Boolean,
                    onClick: () -> Unit
                ): LinearLayout {
                    return LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = cardPillDrawable(active)
                        setPadding(dp(12), dp(8), dp(12), dp(8))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
                        addView(ImageView(context).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) }
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            setImageResource(iconRes)
                            setColorFilter(if (active) ThemeManager.pillTextColor(d, true) else accentBlue())
                        })
                        addView(TextView(context).apply {
                            text = label
                            textSize = 12f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(if (active) ThemeManager.pillTextColor(d, true) else accentBlue())
                        })
                        setOnClickListener { onClick() }
                    }
                }

                lateinit var mergeBtn: LinearLayout
                lateinit var subBtn: LinearLayout
                lateinit var undoBtn: TextView

                fun syncSbUi() {
                    val mode = canvasStage.getShapeBuilderMode()
                    val isMerge = mode == ShapeBuilderMode.MERGE
                    mergeBtn.background = cardPillDrawable(isMerge)
                    ((mergeBtn.getChildAt(0) as? ImageView))?.setColorFilter(
                        if (isMerge) ThemeManager.pillTextColor(d, true) else accentBlue()
                    )
                    ((mergeBtn.getChildAt(1) as? TextView))?.setTextColor(
                        if (isMerge) ThemeManager.pillTextColor(d, true) else accentBlue()
                    )

                    val isSub = mode == ShapeBuilderMode.SUBTRACT
                    subBtn.background = cardPillDrawable(isSub)
                    ((subBtn.getChildAt(0) as? ImageView))?.setColorFilter(
                        if (isSub) ThemeManager.pillTextColor(d, true) else accentBlue()
                    )
                    ((subBtn.getChildAt(1) as? TextView))?.setTextColor(
                        if (isSub) ThemeManager.pillTextColor(d, true) else accentBlue()
                    )

                    val canUndo = canvasStage.canUndoShapeBuilder()
                    undoBtn.isEnabled = canUndo
                    undoBtn.alpha = if (canUndo) 1f else 0.42f
                }

                mergeBtn = makeModePill(R.drawable.ic_boolean_unite, "Merge (+)", true) {
                    canvasStage.setShapeBuilderMode(ShapeBuilderMode.MERGE)
                    syncSbUi()
                }
                subBtn = makeModePill(R.drawable.ic_boolean_subtract, "Subtract (−)", false) {
                    canvasStage.setShapeBuilderMode(ShapeBuilderMode.SUBTRACT)
                    syncSbUi()
                }
                undoBtn = TextView(context).apply {
                    text = "Undo Step"
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(accentBlue())
                    gravity = Gravity.CENTER
                    background = cardPillDrawable(false)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
                    setOnClickListener {
                        canvasStage.undoShapeBuilder()
                        syncSbUi()
                    }
                }

                controlsRow.addView(mergeBtn)
                controlsRow.addView(subBtn)
                controlsRow.addView(undoBtn)
                left.addView(controlsRow)

                canvasStage.onShapeBuilderStateChanged = {
                    left.post {
                        if (left.isAttachedToWindow) syncSbUi()
                    }
                }
                syncSbUi()
            }
            return true
        }

        "bg_select_artboard" -> {
            canvasStage.toolMode = CanvasStageView.StageToolMode.SELECT_ARTBOARD
            buildPopupShell(body, centerVertically = false) { left ->
                val d = isDark()
                val curProj = getProject()
                val artboards = curProj.effectiveArtboards()
                val activeAb = curProj.activeArtboard()

                // Row 1: Artboard selector pills + Add button
                val abScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
                bindScrollMemory("artboard_selector", abScroll)
                val abRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(2), 0, dp(4))
                }
                for (ab in artboards) {
                    val isSel = ab.id == activeAb.id
                    abRow.addView(TextView(context).apply {
                        text = "${ab.name} (${ab.width}×${ab.height})"
                        textSize = 11.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(if (isSel) ThemeManager.pillTextColor(d, true) else accentBlue())
                        gravity = Gravity.CENTER
                        background = cardPillDrawable(isSel)
                        setPadding(dp(12), dp(7), dp(12), dp(7))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(dp(3), dp(1), dp(3), dp(1)) }
                        setOnClickListener {
                            canvasStage.suppressNextAutoFit = true
                            updateProjectLive(getProject().selectingArtboard(ab.id))
                            refreshActiveTool()
                        }
                    })
                }
                abRow.addView(TextView(context).apply {
                    text = "+ Artboard"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.accentPrimary(d))
                    gravity = Gravity.CENTER
                    background = cardPillDrawable(false)
                    setPadding(dp(12), dp(7), dp(12), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(dp(3), dp(1), dp(3), dp(1)) }
                    setOnClickListener {
                        onOpenAddArtboardDialog()
                    }
                })
                val unlocked = canvasStage.artboardTransformUnlocked
                abRow.addView(TextView(context).apply {
                    text = if (unlocked) "Move & Resize: ON" else "Move & Resize: OFF"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (unlocked) ThemeManager.pillTextColor(d, true) else ThemeManager.textSecondary(d))
                    gravity = Gravity.CENTER
                    background = cardPillDrawable(unlocked)
                    setPadding(dp(12), dp(7), dp(12), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(dp(3), dp(1), dp(3), dp(1)) }
                    setOnClickListener {
                        canvasStage.artboardTransformUnlocked = !canvasStage.artboardTransformUnlocked
                        refreshActiveTool()
                    }
                })
                abScroll.addView(abRow)
                left.addView(abScroll)

                // Row 2: Aspect ratio / size adjustments + Duplicate / Delete
                val ratioScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
                bindScrollMemory("artboard_ratios", ratioScroll)
                val ratioRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(2), 0, dp(4))
                }

                fun addRatioPill(label: String, targetW: Int, targetH: Int) {
                    val matches = activeAb.width == targetW && activeAb.height == targetH
                    ratioRow.addView(TextView(context).apply {
                        text = label
                        textSize = 11.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(if (matches) ThemeManager.pillTextColor(d, true) else accentBlue())
                        gravity = Gravity.CENTER
                        background = cardPillDrawable(matches)
                        setPadding(dp(11), dp(6), dp(11), dp(6))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(dp(3), dp(1), dp(3), dp(1)) }
                        setOnClickListener {
                            updateProjectLive(getProject().resizingArtboard(activeAb.id, targetW, targetH))
                            canvasStage.fitToScreen()
                            refreshActiveTool()
                        }
                    })
                }

                val baseLong = max(activeAb.width, activeAb.height).coerceIn(1080, 1920)
                addRatioPill("1:1", 1080, 1080)
                addRatioPill("4:5", 1080, 1350)
                addRatioPill("16:9", 1920, 1080)
                addRatioPill("9:16", 1080, 1920)
                addRatioPill("3:4", (baseLong * 0.75f).roundToInt(), baseLong)
                addRatioPill("4:3", baseLong, (baseLong * 0.75f).roundToInt())

                ratioRow.addView(TextView(context).apply {
                    text = "Custom Size"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(accentBlue())
                    gravity = Gravity.CENTER
                    background = cardPillDrawable(false)
                    setPadding(dp(11), dp(6), dp(11), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(dp(3), dp(1), dp(3), dp(1)) }
                    setOnClickListener {
                        val cur = getProject().activeArtboard()
                        Dialogs.showImageSizeDialog(context, cur.width, cur.height) { nw, nh ->
                            updateProjectLive(getProject().resizingArtboard(cur.id, nw, nh))
                            canvasStage.fitToScreen()
                            refreshActiveTool()
                        }
                    }
                })

                ratioRow.addView(TextView(context).apply {
                    text = "Duplicate"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(accentBlue())
                    gravity = Gravity.CENTER
                    background = cardPillDrawable(false)
                    setPadding(dp(11), dp(6), dp(11), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(dp(3), dp(1), dp(3), dp(1)) }
                    setOnClickListener {
                        val cur = getProject()
                        val ab = cur.activeArtboard()
                        updateProjectLive(
                            cur.addingArtboard(
                                width = ab.width,
                                height = ab.height,
                                name = "${ab.name} Copy",
                                bg = ab.background
                            )
                        )
                        canvasStage.fitToScreen()
                        refreshActiveTool()
                    }
                })

                if (artboards.size > 1) {
                    ratioRow.addView(TextView(context).apply {
                        text = "Delete"
                        textSize = 11.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(ThemeManager.dangerColor(d))
                        gravity = Gravity.CENTER
                        background = GradientDrawable().apply {
                            setColor(ThemeManager.cardElevatedBg(d))
                            cornerRadius = dp(999).toFloat()
                            setStroke(dp(1), ThemeManager.dangerColor(d))
                        }
                        setPadding(dp(11), dp(6), dp(11), dp(6))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(dp(3), dp(1), dp(3), dp(1)) }
                        setOnClickListener {
                            val cur = getProject()
                            val ab = cur.activeArtboard()
                            updateProjectLive(cur.deletingArtboard(ab.id))
                            canvasStage.fitToScreen()
                            refreshActiveTool()
                        }
                    })
                }

                ratioScroll.addView(ratioRow)
                left.addView(ratioScroll)

                left.addView(TextView(context).apply {
                    text = if (unlocked) {
                        "Unlocked: Drag artboard to move, or drag corners to resize with snap"
                    } else {
                        "Locked: Tap Move & Resize ON to move or resize artboard"
                    }
                    textSize = 11f
                    setTextColor(ThemeManager.textSecondary(d))
                    setPadding(dp(2), dp(2), dp(2), 0)
                })
            }
            return true
        }
    }
    return false
}
