package com.tzeronehub.imagetools.tzphotoedit.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.updateLayoutParams
import com.tzeronehub.imagetools.tzphotoedit.databinding.ActivityMainBinding
import com.tzeronehub.imagetools.tzphotoedit.engine.BezierSessionGuard
import com.tzeronehub.imagetools.tzphotoedit.engine.CutoutEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.PixelLabRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.RenderCacheManager
import com.tzeronehub.imagetools.tzphotoedit.model.ArrowLayer
import com.tzeronehub.imagetools.tzphotoedit.model.BezierLayer
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.model.ShapeLayer
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer
import com.tzeronehub.imagetools.tzphotoedit.ui.tools.ToolPanelHost
import com.tzeronehub.imagetools.tzphotoedit.ui.tools.applyCanvasCrop
import com.tzeronehub.imagetools.tzphotoedit.ui.tools.applyImageLayerCrop
import com.tzeronehub.imagetools.tzphotoedit.ui.tools.dp
import com.tzeronehub.imagetools.tzphotoedit.ui.tools.populateImageAndBgTool
import com.tzeronehub.imagetools.tzphotoedit.ui.tools.populateInteractiveCanvasTool
import com.tzeronehub.imagetools.tzphotoedit.ui.tools.populateShadowLightingBlurTool
import com.tzeronehub.imagetools.tzphotoedit.ui.tools.populateTextStyleAndColorTool
import com.tzeronehub.imagetools.tzphotoedit.ui.tools.populateTransformAndArrangeTool
import com.tzeronehub.imagetools.tzphotoedit.ui.tools.populateVectorBooleanAndArtboardTool
import com.tzeronehub.imagetools.tzphotoedit.view.CanvasStageView

class OptionExpandController(
    private val context: Context,
    private val binding: ActivityMainBinding,
    private val canvasStage: CanvasStageView,
    private val getProject: () -> ProjectState,
    private val getSelectedLayer: () -> CanvasLayer?,
    private val pushHistory: (ProjectState) -> Unit,
    private val updateProjectLive: (ProjectState) -> Unit,
    private val updateSelectedLayerLive: (CanvasLayer) -> Unit,
    private val addLayer: (CanvasLayer) -> Unit,
    private val onPickBgImage: () -> Unit,
    private val onPickBgPresetImage: () -> Unit,
    private val onPickTextureImage: () -> Unit,
    @Suppress("UNUSED_PARAMETER") private val onRequestImportJson: ((String) -> Unit) -> Unit,
    @Suppress("UNUSED_PARAMETER") private val onRequestExportJson: (String, String) -> Unit,
    private val onToolClosed: () -> Unit,
    private val onRestoreSelection: (String?) -> Unit,
    private val addLayerKeepSelection: ((CanvasLayer) -> Unit)? = null,
    private val getSelectedLayerIds: () -> Set<String> = { emptySet() },
    private val onSelectLayerIds: (Set<String>) -> Unit = {},
    private val onOpenAddArtboardDialog: () -> Unit = {}
) {

    var activeToolId: String? = null
        private set

    var isCommittingTool: Boolean = false
        private set

    var onFloatingToolVisibilityChanged: ((Boolean) -> Unit)? = null
    var onCutoutHistoryChanged: (() -> Unit)? = null
    var onToolOpened: (() -> Unit)? = null

    private var snapshotBeforeEdit: ProjectState? = null
    private var snapshotSelectedId: String? = null
    private var snapshotSelectedIds: Set<String> = emptySet()
    private var lastEyedropperColor: Int = Color.WHITE
    private var animGen: Int = 0
    private var cropFeatureEnabled: Boolean = true
    private var cropStraightenBarOpen: Boolean = false
    private var warpControlMode: String = "size"
    private var cutoutSubPanel: String = "op"
    private var cutoutModifyTab: String = "feather"
    private var retouchControlMode: String = "size"
    private var drawEraserMode: Boolean = false
    private var cutoutOpSyncHook: (() -> Unit)? = null
    private var hidePreviewToken: Runnable? = null
    private val stripScrollPositions = mutableMapOf<String, Int>()

    private val toolHost: ToolPanelHost = object : ToolPanelHost {
        override val context: Context get() = this@OptionExpandController.context
        override val canvasStage: CanvasStageView get() = this@OptionExpandController.canvasStage
        override val activeToolId: String? get() = this@OptionExpandController.activeToolId
        override val snapshotBeforeEdit: ProjectState? get() = this@OptionExpandController.snapshotBeforeEdit
        override var lastEyedropperColor: Int
            get() = this@OptionExpandController.lastEyedropperColor
            set(value) { this@OptionExpandController.lastEyedropperColor = value }
        override var cropFeatureEnabled: Boolean
            get() = this@OptionExpandController.cropFeatureEnabled
            set(value) { this@OptionExpandController.cropFeatureEnabled = value }
        override var cropStraightenBarOpen: Boolean
            get() = this@OptionExpandController.cropStraightenBarOpen
            set(value) { this@OptionExpandController.cropStraightenBarOpen = value }
        override var warpControlMode: String
            get() = this@OptionExpandController.warpControlMode
            set(value) { this@OptionExpandController.warpControlMode = value }
        override var cutoutSubPanel: String
            get() = this@OptionExpandController.cutoutSubPanel
            set(value) { this@OptionExpandController.cutoutSubPanel = value }
        override var cutoutModifyTab: String
            get() = this@OptionExpandController.cutoutModifyTab
            set(value) { this@OptionExpandController.cutoutModifyTab = value }
        override var retouchControlMode: String
            get() = this@OptionExpandController.retouchControlMode
            set(value) { this@OptionExpandController.retouchControlMode = value }
        override var drawEraserMode: Boolean
            get() = this@OptionExpandController.drawEraserMode
            set(value) { this@OptionExpandController.drawEraserMode = value }
        override var cutoutOpSyncHook: (() -> Unit)?
            get() = this@OptionExpandController.cutoutOpSyncHook
            set(value) { this@OptionExpandController.cutoutOpSyncHook = value }

        override fun getProject(): ProjectState = this@OptionExpandController.getProject()
        override fun getSelectedLayer(): CanvasLayer? = this@OptionExpandController.getSelectedLayer()
        override fun getSelectedLayerIds(): Set<String> = this@OptionExpandController.getSelectedLayerIds()
        override fun onSelectLayerIds(ids: Set<String>) = this@OptionExpandController.onSelectLayerIds(ids)
        override fun onOpenAddArtboardDialog() = this@OptionExpandController.onOpenAddArtboardDialog()
        override fun pushHistory(state: ProjectState) = this@OptionExpandController.pushHistory(state)
        override fun updateProjectLive(state: ProjectState) = this@OptionExpandController.updateProjectLive(state)
        override fun updateSelectedLayerLive(layer: CanvasLayer) = this@OptionExpandController.updateSelectedLayerLive(layer)
        override fun addLayer(layer: CanvasLayer) = this@OptionExpandController.addLayer(layer)
        override fun addLayerKeepSelection(layer: CanvasLayer) {
            val cb = this@OptionExpandController.addLayerKeepSelection
            if (cb != null) {
                cb.invoke(layer)
            } else {
                val cur = getProject()
                pushHistory(cur)
                updateProjectLive(cur.copy(layers = cur.layers + layer))
            }
        }
        override fun onPickBgImage() = this@OptionExpandController.onPickBgImage()
        override fun onPickBgPresetImage() = this@OptionExpandController.onPickBgPresetImage()
        override fun onPickTextureImage() = this@OptionExpandController.onPickTextureImage()
        override fun onRestoreSelection(id: String?) = this@OptionExpandController.onRestoreSelection(id)
        override fun openTool(
            toolId: String,
            title: String,
            snapshotOverride: ProjectState?,
            selectedIdOverride: String?
        ) = this@OptionExpandController.openTool(toolId, title, snapshotOverride, selectedIdOverride)
        override fun refreshActiveTool() = this@OptionExpandController.refreshActiveTool()
        override fun commitCurrentTool() = this@OptionExpandController.commitCurrentTool()
        override fun cancelCurrentTool() = this@OptionExpandController.cancelCurrentTool()
        override fun syncCutoutHudVisuals() = this@OptionExpandController.syncCutoutHudVisuals()
        override fun cancelHideBrushPreview() = this@OptionExpandController.cancelHideBrushPreview()
        override fun scheduleHideBrushPreview() = this@OptionExpandController.scheduleHideBrushPreview()
        override fun bindScrollMemory(key: String, hs: HorizontalScrollView) =
            this@OptionExpandController.bindScrollMemory(key, hs)
        override fun getPanelView(): View = binding.optionExpandPanel
        override fun animateBodyFade() {
            binding.optionExpandBody.animate().cancel()
            binding.optionExpandBody.alpha = 0.86f
            binding.optionExpandBody.animate()
                .alpha(1f)
                .setDuration(110L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private fun bindScrollMemory(key: String, hs: HorizontalScrollView) {
        hs.post { hs.scrollTo(stripScrollPositions[key] ?: 0, 0) }
        hs.setOnScrollChangeListener { _, scrollX, _, _, _ ->
            stripScrollPositions[key] = scrollX
        }
    }

    private fun isDark(): Boolean = ThemeManager.isDark(context)
    private fun dp(v: Int): Int = toolHost.dp(v)
    private fun isDrawTool(id: String?): Boolean = id == "draw" || id == "draw_eraser"

    private fun cancelHideBrushPreview() {
        hidePreviewToken?.let { binding.optionExpandPanel.removeCallbacks(it) }
        hidePreviewToken = null
    }

    private fun scheduleHideBrushPreview() {
        hidePreviewToken?.let { binding.optionExpandPanel.removeCallbacks(it) }
        val r = Runnable {
            canvasStage.hideBrushCenterPreview()
        }
        hidePreviewToken = r
        binding.optionExpandPanel.postDelayed(r, 900L)
    }

    fun isLayerBoundNormalToolOpen(): Boolean {
        val id = activeToolId ?: return false
        if (!isOpen()) return false
        if (canvasStage.toolMode != CanvasStageView.StageToolMode.NORMAL) return false
        return !id.startsWith("bg_") && !id.startsWith("fx_") && !isDrawTool(id)
    }

    fun flushPendingSnapshotBeforeExternalTransform() {
        val prev = snapshotBeforeEdit ?: return
        if (prev != getProject()) {
            pushHistory(prev)
        }
        snapshotBeforeEdit = null
        snapshotSelectedId = null
        snapshotSelectedIds = emptySet()
    }

    fun discardOrFinishForExternalAction(commitLiveEdits: Boolean) {
        RenderCacheManager.endInteractiveDragImmediate()
        if (!isOpen() && activeToolId == null) return
        val tool = activeToolId
        val prevSel = snapshotSelectedId
        val prevSelIds = snapshotSelectedIds
        if (isDrawTool(tool)) {
            if (commitLiveEdits) {
                val drawing = canvasStage.finishDrawingLayer()
                if (drawing != null) {
                    addLayer(drawing)
                }
            } else {
                canvasStage.clearPendingDrawing()
            }
        } else if (tool == "bezier_edit") {
            val curBez = getSelectedLayer() as? BezierLayer
            val discardEmpty = curBez != null && BezierSessionGuard.shouldDiscardEmptyBezier(
                isNewLayer = BezierSessionGuard.isNewBezierLayer(snapshotBeforeEdit, curBez.id),
                anchorCount = curBez.anchors.size
            )
            if (discardEmpty) {
                val restored = BezierSessionGuard.resolveDiscardedProject(getProject(), snapshotBeforeEdit, curBez.id)
                updateProjectLive(restored)
                onRestoreSelection(prevSel)
            } else if (commitLiveEdits) {
                val prev = snapshotBeforeEdit
                if (prev != null && prev != getProject()) {
                    pushHistory(prev)
                }
            } else {
                snapshotBeforeEdit?.let { prev -> updateProjectLive(prev) }
                onRestoreSelection(prevSel)
            }
        } else if (tool == "img_crop" || tool == "bg_crop") {
            canvasStage.clearCropState()
            if (commitLiveEdits) {
                val prev = snapshotBeforeEdit
                if (prev != null && prev != getProject()) {
                    pushHistory(prev)
                }
            } else {
                snapshotBeforeEdit?.let { prev -> updateProjectLive(prev) }
            }
        } else if (tool == "img_warp") {
            if (commitLiveEdits) {
                val res = canvasStage.commitWarp()
                if (res != null) {
                    val curImg = getSelectedLayer() as? ImageLayer
                    if (curImg != null) {
                        PixelLabRenderer.clearCache()
                        snapshotBeforeEdit?.let { prev -> pushHistory(prev) }
                        updateSelectedLayerLive(
                            curImg.copy(
                                uriString = res.uriString,
                                x = res.newX,
                                y = res.newY,
                                width = res.newW,
                                height = res.newH
                            )
                        )
                    }
                }
            } else {
                canvasStage.clearWarpState()
                snapshotBeforeEdit?.let { prev -> updateProjectLive(prev) }
            }
        } else if (tool == "img_cutout") {
            if (commitLiveEdits) {
                val res = canvasStage.commitCutout()
                if (res != null) {
                    val curImg = getSelectedLayer() as? ImageLayer
                    if (curImg != null) {
                        PixelLabRenderer.clearCache()
                        snapshotBeforeEdit?.let { prev -> pushHistory(prev) }
                        updateSelectedLayerLive(
                            curImg.copy(
                                uriString = res.uriString,
                                x = res.newX,
                                y = res.newY,
                                width = res.newW,
                                height = res.newH
                            )
                        )
                    }
                }
            } else {
                canvasStage.clearCutoutState()
                snapshotBeforeEdit?.let { prev -> updateProjectLive(prev) }
            }
        } else if (tool == "img_retouch") {
            if (commitLiveEdits) {
                val savedPath = canvasStage.commitRetouch()
                if (savedPath != null) {
                    val curImg = getSelectedLayer() as? ImageLayer
                    if (curImg != null) {
                        PixelLabRenderer.clearCache()
                        snapshotBeforeEdit?.let { prev -> pushHistory(prev) }
                        updateSelectedLayerLive(curImg.copy(uriString = savedPath))
                    }
                }
            } else {
                canvasStage.clearRetouchState()
                snapshotBeforeEdit?.let { prev -> updateProjectLive(prev) }
            }
        } else if (tool == "shape_builder") {
            val hadEdits = canvasStage.getShapeBuilderSession()?.hasEdited == true
            if (commitLiveEdits && hadEdits) {
                val res = canvasStage.commitShapeBuilder()
                if (res != null) {
                    snapshotBeforeEdit?.let { prev -> pushHistory(prev) }
                    updateProjectLive(res.first)
                    onSelectLayerIds(res.second)
                    onRestoreSelection(res.second.firstOrNull())
                }
            } else {
                canvasStage.clearShapeBuilderState()
                snapshotBeforeEdit?.let { prev -> updateProjectLive(prev) }
                if (prevSelIds.size >= 2) {
                    onSelectLayerIds(prevSelIds)
                }
            }
        } else if (commitLiveEdits) {
            val prev = snapshotBeforeEdit
            if (prev != null && prev != getProject()) {
                pushHistory(prev)
            }
        } else if (tool == "pick_shape") {
            snapshotBeforeEdit?.let { prev -> updateProjectLive(prev) }
            onRestoreSelection(prevSel)
        }
        snapshotBeforeEdit = null
        snapshotSelectedId = null
        snapshotSelectedIds = emptySet()
        closePanel(immediate = true)
    }

    internal fun cancelCurrentTool() {
        if (activeToolId == "pick_shape") {
            Dialogs.showConfirmDialog(
                context = context,
                title = "Confirmation",
                message = "Are you sure you want to cancel the current operation ?"
            ) {
                performCancelCurrentTool()
            }
            return
        }
        performCancelCurrentTool()
    }

    private fun performCancelCurrentTool() {
        val prevSel = snapshotSelectedId
        val prevSelIds = snapshotSelectedIds
        if (isDrawTool(activeToolId)) {
            canvasStage.clearPendingDrawing()
        } else {
            when (activeToolId) {
                "img_crop", "bg_crop" -> canvasStage.clearCropState()
                "img_warp" -> canvasStage.clearWarpState()
                "img_cutout" -> canvasStage.clearCutoutState()
                "img_retouch" -> canvasStage.clearRetouchState()
                "shape_builder" -> canvasStage.clearShapeBuilderState()
            }
            snapshotBeforeEdit?.let { prev ->
                updateProjectLive(prev)
            }
        }
        canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
        if (prevSelIds.size >= 2) {
            onSelectLayerIds(prevSelIds)
            onRestoreSelection(prevSel ?: prevSelIds.firstOrNull())
        } else {
            onRestoreSelection(prevSel)
        }
        snapshotSelectedId = null
        snapshotSelectedIds = emptySet()
        closePanel()
    }

    private fun commitCurrentTool() {
        isCommittingTool = true
        try {
            val tool = activeToolId
            val prevSel = snapshotSelectedId
            if (isDrawTool(tool)) {
            val drawing = canvasStage.finishDrawingLayer()
            canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            if (drawing != null) {
                addLayer(drawing)
            }
        } else if (tool == "img_warp") {
            val res = canvasStage.commitWarp()
            canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            if (res != null) {
                val curImg = getSelectedLayer() as? ImageLayer
                if (curImg != null) {
                    PixelLabRenderer.clearCache()
                    snapshotBeforeEdit?.let { prev -> pushHistory(prev) }
                    updateSelectedLayerLive(
                        curImg.copy(
                            uriString = res.uriString,
                            x = res.newX,
                            y = res.newY,
                            width = res.newW,
                            height = res.newH
                        )
                    )
                }
            } else {
                val prev = snapshotBeforeEdit
                if (prev != null && prev != getProject()) {
                    pushHistory(prev)
                }
            }
        } else if (tool == "img_cutout") {
            val res = canvasStage.commitCutout()
            canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            if (res != null) {
                val curImg = getSelectedLayer() as? ImageLayer
                if (curImg != null) {
                    PixelLabRenderer.clearCache()
                    snapshotBeforeEdit?.let { prev -> pushHistory(prev) }
                    updateSelectedLayerLive(
                        curImg.copy(
                            uriString = res.uriString,
                            x = res.newX,
                            y = res.newY,
                            width = res.newW,
                            height = res.newH
                        )
                    )
                }
            } else {
                val prev = snapshotBeforeEdit
                if (prev != null && prev != getProject()) {
                    pushHistory(prev)
                }
            }
        } else if (tool == "img_retouch") {
            val savedPath = canvasStage.commitRetouch()
            canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            if (savedPath != null) {
                val curImg = getSelectedLayer() as? ImageLayer
                if (curImg != null) {
                    PixelLabRenderer.clearCache()
                    snapshotBeforeEdit?.let { prev -> pushHistory(prev) }
                    updateSelectedLayerLive(curImg.copy(uriString = savedPath))
                }
            } else {
                val prev = snapshotBeforeEdit
                if (prev != null && prev != getProject()) {
                    pushHistory(prev)
                }
            }
        } else if (tool == "img_crop") {
            val applied = if (cropFeatureEnabled) toolHost.applyImageLayerCrop() else false
            canvasStage.clearCropState()
            if (!applied) {
                val prev = snapshotBeforeEdit
                if (prev != null && prev != getProject()) {
                    pushHistory(prev)
                }
            }
        } else if (tool == "bg_crop") {
            val applied = if (cropFeatureEnabled) toolHost.applyCanvasCrop() else false
            canvasStage.clearCropState()
            if (!applied) {
                val prev = snapshotBeforeEdit
                if (prev != null && prev != getProject()) {
                    pushHistory(prev)
                }
            }
        } else if (tool == "bezier_edit") {
            val curBez = getSelectedLayer() as? BezierLayer
            val discardEmpty = curBez != null && BezierSessionGuard.shouldDiscardEmptyBezier(
                isNewLayer = BezierSessionGuard.isNewBezierLayer(snapshotBeforeEdit, curBez.id),
                anchorCount = curBez.anchors.size
            )
            if (discardEmpty) {
                val restored = BezierSessionGuard.resolveDiscardedProject(getProject(), snapshotBeforeEdit, curBez.id)
                updateProjectLive(restored)
                canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
                onRestoreSelection(prevSel)
            } else {
                val prev = snapshotBeforeEdit
                if (prev != null && prev != getProject()) {
                    pushHistory(prev)
                }
            }
        } else if (tool == "shape_builder") {
            val hadEdits = canvasStage.getShapeBuilderSession()?.hasEdited == true
            val res = if (hadEdits) canvasStage.commitShapeBuilder() else null.also { canvasStage.clearShapeBuilderState() }
            canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            if (res != null) {
                snapshotBeforeEdit?.let { prev -> pushHistory(prev) }
                updateProjectLive(res.first)
                onSelectLayerIds(res.second)
                onRestoreSelection(res.second.firstOrNull())
            }
        } else {
            val prev = snapshotBeforeEdit
            if (prev != null && prev != getProject()) {
                pushHistory(prev)
            }
        }
            snapshotBeforeEdit = null
            snapshotSelectedId = null
            snapshotSelectedIds = emptySet()
            closePanel()
        } finally {
            isCommittingTool = false
        }
    }

    fun isOpen(): Boolean = binding.optionExpandPanel.visibility == View.VISIBLE

    fun refreshActiveTool() {
        val id = activeToolId ?: return
        if (!isOpen()) return
        binding.optionExpandBody.removeAllViews()
        syncFloatingBars(id)
        populateTool(id)
    }

    fun applyTheme() {
        if (isOpen()) {
            refreshActiveTool()
        } else {
            syncFloatingBars(null)
        }
    }

    private fun syncFloatingBars(toolId: String?) {
        val dark = isDark()

        if (toolId == "img_cutout") {
            binding.floatingCutoutHudCard.background = ThemeManager.floatingBarDrawable(context, dark, radiusDp = 14)
            binding.hudClearDivider.setBackgroundColor(ThemeManager.dividerColor(dark))
            syncCutoutHudVisuals()

            binding.btnHudClosePoly.setOnClickListener {
                if (canvasStage.closePolygonCutoutSelection()) {
                    syncCutoutHudVisuals()
                    onCutoutHistoryChanged?.invoke()
                }
            }
            binding.btnHudKeepIn.setOnClickListener {
                if (canvasStage.keepInsideCutout()) {
                    syncCutoutHudVisuals()
                    onCutoutHistoryChanged?.invoke()
                }
            }
            binding.btnHudEraseIn.setOnClickListener {
                if (canvasStage.eraseInsideCutout()) {
                    syncCutoutHudVisuals()
                    onCutoutHistoryChanged?.invoke()
                }
            }
            binding.btnHudCopyLayer.setOnClickListener {
                val extracted = canvasStage.extractCutoutAsNewImageLayer()
                if (extracted != null) {
                    toolHost.addLayerKeepSelection(extracted)
                    Toast.makeText(context, "Copied selection to new layer", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Make a selection first", Toast.LENGTH_SHORT).show()
                }
            }
            binding.btnHudCutLayer.setOnClickListener {
                val extracted = canvasStage.cutToNewImageLayer()
                if (extracted != null) {
                    toolHost.addLayerKeepSelection(extracted)
                    syncCutoutHudVisuals()
                    onCutoutHistoryChanged?.invoke()
                    Toast.makeText(context, "Cut selection to new layer", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Make a selection first", Toast.LENGTH_SHORT).show()
                }
            }
            binding.btnHudInvert.setOnClickListener {
                canvasStage.invertCutoutSelection()
                syncCutoutHudVisuals()
                onCutoutHistoryChanged?.invoke()
            }
            binding.btnHudClear.setOnClickListener {
                canvasStage.clearCutoutSelection()
                syncCutoutHudVisuals()
                onCutoutHistoryChanged?.invoke()
            }
        } else {
            binding.floatingCutoutHud.visibility = View.GONE
            binding.btnHudClosePoly.visibility = View.GONE
        }
    }

    private fun syncCutoutHudVisuals() {
        val dark = isDark()
        val isCutoutActive = activeToolId == "img_cutout"
        val hasMask = canvasStage.hasCutoutSelection()
        val polyCount = canvasStage.cutoutPolyPointCount()
        val accent = ThemeManager.accentPrimary(dark)
        val danger = ThemeManager.dangerColor(dark)
        val textPri = ThemeManager.textPrimary(dark)
        val textMuted = ThemeManager.textSecondary(dark)

        // Visibility rule: #selHud only shows during cutout when mask exists OR polygon points exist
        val showHud = isCutoutActive && (hasMask || polyCount > 0)
        if (showHud) {
            if (binding.floatingCutoutHud.visibility != View.VISIBLE) {
                binding.floatingCutoutHud.animate().cancel()
                binding.floatingCutoutHud.alpha = 0f
                binding.floatingCutoutHud.translationY = -dp(8).toFloat()
                binding.floatingCutoutHud.visibility = View.VISIBLE
                binding.floatingCutoutHud.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(140L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        } else {
            binding.floatingCutoutHud.animate().cancel()
            binding.floatingCutoutHud.visibility = View.GONE
        }

        fun styleHudIcon(
            btn: ImageButton,
            enabled: Boolean,
            primaryAccent: Boolean = false,
            dangerTint: Boolean = false
        ) {
            btn.isEnabled = enabled
            btn.alpha = if (enabled) 1f else 0.35f
            if (primaryAccent && enabled) {
                btn.background = GradientDrawable().apply {
                    setColor(accent)
                    cornerRadius = dp(10).toFloat()
                }
                btn.setColorFilter(Color.WHITE)
            } else {
                btn.background = null
                btn.setColorFilter(
                    when {
                        !enabled -> textMuted
                        dangerTint -> danger
                        else -> textPri
                    }
                )
            }
        }

        val showClosePoly = isCutoutActive &&
            canvasStage.cutoutMode == CutoutEngine.CutoutMode.POLYGON &&
            polyCount >= 3
        binding.btnHudClosePoly.visibility = if (showClosePoly) View.VISIBLE else View.GONE
        if (showClosePoly) {
            binding.btnHudClosePoly.isEnabled = true
            binding.btnHudClosePoly.setTextColor(Color.WHITE)
            binding.btnHudClosePoly.background = GradientDrawable().apply {
                setColor(accent)
                cornerRadius = dp(999).toFloat()
            }
        }

        val canOperateOnShape = hasMask ||
            (canvasStage.cutoutMode == CutoutEngine.CutoutMode.POLYGON && polyCount >= 3)
        styleHudIcon(binding.btnHudInvert, enabled = canOperateOnShape)
        styleHudIcon(binding.btnHudEraseIn, enabled = canOperateOnShape, dangerTint = true)
        styleHudIcon(binding.btnHudKeepIn, enabled = canOperateOnShape, primaryAccent = true)
        styleHudIcon(binding.btnHudCopyLayer, enabled = canOperateOnShape)
        styleHudIcon(binding.btnHudCutLayer, enabled = canOperateOnShape)
        styleHudIcon(binding.btnHudClear, enabled = hasMask || polyCount > 0, dangerTint = true)
    }

    fun destroy() {
        animGen++
        hidePreviewToken?.let { binding.optionExpandPanel.removeCallbacks(it) }
        hidePreviewToken = null
        binding.optionExpandPanel.animate().cancel()
        binding.optionExpandBody.animate().cancel()
        binding.bottomControls.animate().cancel()
        binding.floatingCutoutHud.animate().cancel()
        canvasStage.clearPendingDrawing()
        RenderCacheManager.endInteractiveDragImmediate()
    }

    fun closePanel(immediate: Boolean = false) {
        RenderCacheManager.endInteractiveDragImmediate()
        hidePreviewToken?.let { binding.optionExpandPanel.removeCallbacks(it) }
        hidePreviewToken = null
        cutoutOpSyncHook = null
        canvasStage.hideBrushCenterPreview()
        canvasStage.clearCropState()
        canvasStage.clearWarpState()
        canvasStage.clearCutoutState()
        canvasStage.clearRetouchState()
        canvasStage.clearShapeBuilderState()
        canvasStage.onCutoutStateChanged = null
        canvasStage.onPolygonPointsChanged = null
        canvasStage.onShapeBuilderStateChanged = null
        canvasStage.shadowDragTarget = CanvasStageView.ShadowDragTarget.NONE
        canvasStage.onShadowOffsetChanged = null
        canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
        canvasStage.onEyedropperColor = null
        canvasStage.onEyedropperCommit = null
        canvasStage.onEyedropperSampled = null
        activeToolId = null
        snapshotBeforeEdit = null
        cropFeatureEnabled = true
        cropStraightenBarOpen = false
        drawEraserMode = false
        syncFloatingBars(null)
        onCutoutHistoryChanged?.invoke()
        onFloatingToolVisibilityChanged?.invoke(false)
        val gen = ++animGen
        binding.optionExpandPanel.animate().cancel()
        binding.bottomControls.animate().cancel()

        if (immediate || binding.optionExpandPanel.visibility != View.VISIBLE) {
            binding.optionExpandBody.removeAllViews()
            binding.optionExpandPanel.visibility = View.GONE
            binding.optionExpandPanel.translationY = 0f
            binding.optionExpandPanel.alpha = 1f
            binding.bottomControls.visibility = View.VISIBLE
            binding.bottomControls.translationY = 0f
            binding.bottomControls.alpha = 1f
            onToolClosed()
            return
        }

        val targetHeight = binding.optionExpandPanel.height.takeIf { it > 0 }
            ?: binding.bottomControls.height.takeIf { it > 0 }
            ?: dp(146)
        binding.optionExpandPanel.translationY = 0f
        binding.optionExpandPanel.alpha = 1f
        binding.bottomControls.visibility = View.VISIBLE
        binding.bottomControls.translationY = targetHeight.toFloat()
        binding.bottomControls.alpha = 1f
        binding.bottomControls.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        binding.bottomControls.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(150L)
            .setInterpolator(DecelerateInterpolator(1.35f))
            .withEndAction {
                binding.bottomControls.setLayerType(View.LAYER_TYPE_NONE, null)
                if (animGen == gen) {
                    binding.optionExpandBody.removeAllViews()
                    binding.optionExpandPanel.visibility = View.GONE
                    binding.optionExpandPanel.translationY = 0f
                    binding.optionExpandPanel.alpha = 1f
                }
            }
            .start()

        onToolClosed()
    }

    fun openTool(
        toolId: String,
        @Suppress("UNUSED_PARAMETER") title: String,
        snapshotOverride: ProjectState? = null,
        selectedIdOverride: String? = null
    ) {
        onToolOpened?.invoke()
        if (toolId == "img_crop" && getSelectedLayer() !is ImageLayer) return
        if (toolId == "img_warp" && getSelectedLayer() !is ImageLayer) return
        if (toolId == "img_cutout" && getSelectedLayer() !is ImageLayer) return
        if (toolId == "img_retouch" && getSelectedLayer() !is ImageLayer) return
        if (toolId == "img_retouch_opacity" && getSelectedLayer() !is ImageLayer) return
        if (toolId == "img_eyedropper_pos" && getSelectedLayer() !is ImageLayer) return

        val wasOpen = isOpen() && activeToolId != null
        val normalizedToolId = if (isDrawTool(toolId)) "draw" else toolId
        val sameCropTool = wasOpen && activeToolId == normalizedToolId && (normalizedToolId == "img_crop" || normalizedToolId == "bg_crop")
        val sameWarpTool = wasOpen && activeToolId == "img_warp" && normalizedToolId == "img_warp"
        val sameCutoutTool = wasOpen && activeToolId == "img_cutout" && normalizedToolId == "img_cutout"
        val sameRetouchTool = wasOpen && activeToolId == "img_retouch" && normalizedToolId == "img_retouch"
        val sameDrawTool = wasOpen && activeToolId == "draw" && normalizedToolId == "draw"
        if (!sameDrawTool) {
            drawEraserMode = (toolId == "draw_eraser")
        }
        if (!wasOpen) {
            snapshotBeforeEdit = snapshotOverride ?: getProject()
            snapshotSelectedId = selectedIdOverride ?: getSelectedLayer()?.id
            snapshotSelectedIds = LinkedHashSet(getSelectedLayerIds())
        }

        binding.optionExpandPanel.animate().cancel()
        binding.bottomControls.animate().cancel()

        val targetHeight = binding.bottomControls.height.takeIf { it > 0 } ?: dp(146)
        binding.optionExpandPanel.updateLayoutParams { height = targetHeight }

        if (toolId == "img_crop" || toolId == "bg_crop") {
            canvasStage.clearWarpState()
            canvasStage.clearCutoutState()
            canvasStage.clearRetouchState()
            if (!sameCropTool) {
                cropFeatureEnabled = true
                cropStraightenBarOpen = false
                canvasStage.initCrop(
                    if (toolId == "img_crop") CanvasStageView.CropTarget.IMAGE_LAYER
                    else CanvasStageView.CropTarget.CANVAS
                )
            }
        } else if (toolId == "img_warp") {
            cropFeatureEnabled = true
            cropStraightenBarOpen = false
            canvasStage.clearCropState()
            canvasStage.clearCutoutState()
            canvasStage.clearRetouchState()
            if (!sameWarpTool) {
                val img = getSelectedLayer() as? ImageLayer ?: return
                if (!canvasStage.initWarp(img)) {
                    Toast.makeText(context, "Unable to decode image for Warp", Toast.LENGTH_SHORT).show()
                    return
                }
                warpControlMode = "size"
            }
        } else if (toolId == "img_cutout") {
            cropFeatureEnabled = true
            cropStraightenBarOpen = false
            canvasStage.clearCropState()
            canvasStage.clearWarpState()
            canvasStage.clearRetouchState()
            if (!sameCutoutTool) {
                val img = getSelectedLayer() as? ImageLayer ?: return
                if (!canvasStage.initCutout(img)) {
                    Toast.makeText(context, "Unable to decode image for Cutout", Toast.LENGTH_SHORT).show()
                    return
                }
                cutoutSubPanel = when (canvasStage.cutoutMode) {
                    CutoutEngine.CutoutMode.QUICK_SELECT,
                    CutoutEngine.CutoutMode.MAGIC_WAND,
                    CutoutEngine.CutoutMode.COLOR_RANGE,
                    CutoutEngine.CutoutMode.AUTO_SELECT -> "param"
                    else -> "op"
                }
            }
        } else if (toolId == "img_retouch") {
            cropFeatureEnabled = true
            cropStraightenBarOpen = false
            canvasStage.clearCropState()
            canvasStage.clearWarpState()
            canvasStage.clearCutoutState()
            if (!sameRetouchTool) {
                val img = getSelectedLayer() as? ImageLayer ?: return
                if (!canvasStage.initRetouch(img)) {
                    Toast.makeText(context, "Unable to decode image for Retouch", Toast.LENGTH_SHORT).show()
                    return
                }
                retouchControlMode = "size"
            }
        } else {
            cropFeatureEnabled = true
            cropStraightenBarOpen = false
            canvasStage.clearCropState()
            canvasStage.clearWarpState()
            canvasStage.clearCutoutState()
            canvasStage.clearRetouchState()
        }

        if (toolId == "bezier_edit") {
            val bl = getSelectedLayer() as? BezierLayer
            canvasStage.bezierActionMode = if (bl == null || bl.anchors.isEmpty()) 0 else 1
        }

        activeToolId = normalizedToolId
        binding.optionExpandBody.setPadding(0, 0, 0, 0)
        binding.optionExpandBody.removeAllViews()

        if (!wasOpen) {
            val gen = ++animGen
            binding.optionExpandPanel.visibility = View.VISIBLE
            binding.optionExpandPanel.translationY = 0f
            binding.optionExpandPanel.alpha = 1f

            binding.bottomControls.visibility = View.VISIBLE
            binding.bottomControls.translationY = 0f
            binding.bottomControls.alpha = 1f
            binding.bottomControls.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            binding.bottomControls.animate()
                .translationY(targetHeight.toFloat())
                .alpha(1f)
                .setDuration(150L)
                .setInterpolator(DecelerateInterpolator(1.35f))
                .withEndAction {
                    binding.bottomControls.setLayerType(View.LAYER_TYPE_NONE, null)
                    if (animGen == gen && binding.optionExpandPanel.visibility == View.VISIBLE) {
                        binding.bottomControls.visibility = View.INVISIBLE
                    }
                }
                .start()
        } else {
            binding.optionExpandPanel.visibility = View.VISIBLE
            binding.optionExpandPanel.translationY = 0f
            binding.optionExpandPanel.alpha = 1f
            binding.bottomControls.visibility = View.INVISIBLE
        }

        if (normalizedToolId == "draw") {
            canvasStage.brushConfig.eraser = drawEraserMode
        }
        canvasStage.onShadowOffsetChanged = null
        canvasStage.onEyedropperColor = null
        canvasStage.onEyedropperCommit = null
        canvasStage.onEyedropperSampled = null
        canvasStage.shadowDragTarget = when (toolId) {
            "text_shadow", "shape_shadow" -> CanvasStageView.ShadowDragTarget.DROP_SHADOW
            "text_inner_shadow", "shape_inner_shadow" -> CanvasStageView.ShadowDragTarget.INNER_SHADOW
            else -> CanvasStageView.ShadowDragTarget.NONE
        }

        val initShadowEnabled = when (toolId) {
            "text_shadow", "shape_shadow" -> when (val s = getSelectedLayer()) {
                is TextLayer -> s.shadow.enabled
                is ShapeLayer -> s.shadow.enabled
                is BezierLayer -> s.shadow.enabled
                is ArrowLayer -> s.shadow.enabled
                is ImageLayer -> s.shadow.enabled
                else -> false
            }
            "text_inner_shadow", "shape_inner_shadow" -> when (val s = getSelectedLayer()) {
                is TextLayer -> s.innerShadow.enabled
                is ShapeLayer -> s.innerShadow.enabled
                is ImageLayer -> s.innerShadow.enabled
                else -> false
            }
            else -> false
        }

        canvasStage.toolMode = when (toolId) {
            "draw", "draw_eraser" -> CanvasStageView.StageToolMode.DRAW
            "layer_perspective" -> CanvasStageView.StageToolMode.PERSPECTIVE
            "layer_mask" -> CanvasStageView.StageToolMode.MASK
            "bezier_edit" -> CanvasStageView.StageToolMode.BEZIER
            "img_eraser" -> CanvasStageView.StageToolMode.BITMAP_ERASER
            "img_warp" -> CanvasStageView.StageToolMode.WARP
            "img_cutout" -> CanvasStageView.StageToolMode.CUTOUT
            "img_retouch" -> CanvasStageView.StageToolMode.RETOUCH
            "img_eyedropper_pos", "eyedropper", "bg_eyedropper" -> CanvasStageView.StageToolMode.NORMAL
            "text_shadow", "shape_shadow", "text_inner_shadow", "shape_inner_shadow" ->
                if (initShadowEnabled) CanvasStageView.StageToolMode.SHADOW_OFFSET else CanvasStageView.StageToolMode.NORMAL
            "img_crop", "bg_crop" -> if (cropFeatureEnabled) CanvasStageView.StageToolMode.CROP else CanvasStageView.StageToolMode.NORMAL
            "shape_builder" -> CanvasStageView.StageToolMode.SHAPE_BUILDER
            "bg_select_artboard" -> CanvasStageView.StageToolMode.SELECT_ARTBOARD
            else -> CanvasStageView.StageToolMode.NORMAL
        }

        if (toolId == "img_cutout") {
            canvasStage.onCutoutStateChanged = { _, _ ->
                syncCutoutHudVisuals()
                onCutoutHistoryChanged?.invoke()
            }
            canvasStage.onPolygonPointsChanged = { _ -> syncCutoutHudVisuals() }
        } else {
            canvasStage.onCutoutStateChanged = null
            canvasStage.onPolygonPointsChanged = null
        }

        syncFloatingBars(toolId)
        onCutoutHistoryChanged?.invoke()
        onFloatingToolVisibilityChanged?.invoke(true)
        populateTool(toolId)
    }

    private fun populateTool(toolId: String) {
        val body = binding.optionExpandBody
        val sel = getSelectedLayer()
        val proj = getProject()

        if (toolHost.populateVectorBooleanAndArtboardTool(toolId, body, sel, proj)) return
        if (toolHost.populateTextStyleAndColorTool(toolId, body, sel)) return
        if (toolHost.populateTransformAndArrangeTool(toolId, body, sel, proj)) return
        if (toolHost.populateShadowLightingBlurTool(toolId, body, sel)) return
        if (toolHost.populateImageAndBgTool(toolId, body, sel, proj)) return
        toolHost.populateInteractiveCanvasTool(toolId, body, sel)
    }
}
