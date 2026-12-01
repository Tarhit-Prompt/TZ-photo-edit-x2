package com.tzeronehub.imagetools.tzphotoedit.ui

import android.annotation.SuppressLint
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.tzeronehub.imagetools.tzphotoedit.R
import com.tzeronehub.imagetools.tzphotoedit.databinding.ActivityMainBinding
import com.tzeronehub.imagetools.tzphotoedit.databinding.ItemLayerBinding
import com.tzeronehub.imagetools.tzphotoedit.engine.LayerCopyHelper
import com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath.GroupTreePos
import com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath.LayerDrawerNode
import com.tzeronehub.imagetools.tzphotoedit.engine.PixelLabRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.VectorBooleanEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.VectorBooleanOp
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.LayerContainerKind
import com.tzeronehub.imagetools.tzphotoedit.model.LayerGroup
import com.tzeronehub.imagetools.tzphotoedit.model.MediaImportHelper
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.DialogUiHelpers
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class LayersDrawerController(
    private val context: Context,
    private val binding: ActivityMainBinding,
    private val getProject: () -> ProjectState,
    private val getSelectedId: () -> String?,
    private val onSelectLayer: (String?) -> Unit,
    private val onMutateProject: ((ProjectState) -> ProjectState) -> Unit,
    private val onUpdateProjectLive: (ProjectState) -> Unit,
    private val onPushHistory: (ProjectState) -> Unit,
    private val onMultiSelectChanged: (Set<String>) -> Unit = {},
    private val onLaunchShapeBuilder: ((List<CanvasLayer>) -> Unit)? = null,
    private val onSelectLayerGroup: (String) -> Unit = {},
    private val onEnterLayerGroup: (String?) -> Unit = {},
    private val getSelectedGroupLayerIds: () -> Set<String> = { emptySet() }
) {
    private var multiSelectMode = false
    private val checkedIds = LinkedHashSet<String>()
    private val previewCache = object : LruCache<String, Bitmap>(48) {}
    private val copySeq = AtomicInteger(0)

    private var isDragging = false
    private var projectBeforeDrag: ProjectState? = null
    private var dragStartPos = -1
    private var draggedLayerId: String? = null
    private val mergeExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val inFlightThumbKeys = Collections.synchronizedSet(HashSet<String>())
    @Volatile
    private var isMerging = false
    @Volatile
    private var isDestroyed = false
    private var markToSelectEnabled = true
    private lateinit var adapter: LayerAdapter
    private lateinit var itemTouchHelper: ItemTouchHelper
    private lateinit var reorderTouchHelper: SmoothReorderTouchHelper
    var onDrawerVisibilityChanged: ((Boolean) -> Unit)? = null

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).roundToInt()

    init {
        adapter = LayerAdapter()
        binding.layersRecycler.layoutManager = LinearLayoutManager(context)
        binding.layersRecycler.adapter = adapter
        binding.layersRecycler.setItemViewCacheSize(20)
        binding.layersDrawer.clipChildren = true
        binding.layersDrawer.clipToPadding = false
        binding.layersRecycler.clipChildren = true
        binding.layersRecycler.clipToPadding = false
        binding.layersRecycler.setPadding(dp(12), dp(8), dp(12), dp(8))
        binding.layersRecycler.overScrollMode = View.OVER_SCROLL_NEVER
        (binding.layersRecycler.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.layersRecycler.itemAnimator?.moveDuration = 110L

        val touchCallback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            override fun isLongPressDragEnabled(): Boolean = false

            override fun isItemViewSwipeEnabled(): Boolean = false

            override fun getMovementFlags(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ): Int {
                val pos = viewHolder.bindingAdapterPosition
                val node = adapter.items.getOrNull(pos) ?: return makeMovementFlags(0, 0)
                if (node !is LayerDrawerNode.LayerNode) {
                    return makeMovementFlags(0, 0)
                }
                return makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)
            }

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION || from == to) {
                    return false
                }
                if (adapter.items.getOrNull(from) !is LayerDrawerNode.LayerNode) return false
                adapter.moveItem(from, to)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun onChildDraw(
                c: android.graphics.Canvas,
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                dX: Float,
                dY: Float,
                actionState: Int,
                isCurrentlyActive: Boolean
            ) {
                val itemView = viewHolder.itemView
                val topBound = 0f
                val bottomBound = recyclerView.height.toFloat()
                val clampedDy = SmoothReorderTouchHelper.computeClampedDragDy(
                    itemTop = itemView.top,
                    itemBottom = itemView.bottom,
                    requestedDy = dY,
                    topBound = topBound,
                    bottomBound = bottomBound
                )
                super.onChildDraw(c, recyclerView, viewHolder, 0f, clampedDy, actionState, isCurrentlyActive)
            }

            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                    val pos = viewHolder.bindingAdapterPosition
                    if (!isDragging) {
                        isDragging = true
                        projectBeforeDrag = getProject()
                        dragStartPos = pos
                        draggedLayerId = (adapter.items.getOrNull(pos) as? LayerDrawerNode.LayerNode)?.layer?.id
                    }
                    val v = viewHolder.itemView
                    val dark = ThemeManager.isDark(context)
                    v.animate().cancel()
                    v.elevation = dp(4).toFloat()
                    (v.background as? GradientDrawable)?.let { bg ->
                        bg.setColor(ThemeManager.accentSoftBg(dark))
                        bg.setStroke(dp(2).coerceAtLeast(2), ThemeManager.accentPrimary(dark))
                    }
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationZ(dp(2).toFloat())
                        .alpha(0.98f)
                        .setDuration(75L)
                        .start()
                }
            }

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                binding.layersRecycler.parent?.requestDisallowInterceptTouchEvent(false)
                val v = viewHolder.itemView
                v.animate().cancel()
                v.scaleX = 1f
                v.scaleY = 1f
                v.translationX = 0f
                v.translationY = 0f
                v.translationZ = 0f
                v.elevation = 0f
                v.alpha = 1f
                if (isDragging) {
                    isDragging = false
                    val before = projectBeforeDrag
                    val startPos = dragStartPos
                    val movedId = draggedLayerId
                    projectBeforeDrag = null
                    dragStartPos = -1
                    draggedLayerId = null
                    val finalPos = viewHolder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }
                        ?: adapter.items.indexOfFirst { it is LayerDrawerNode.LayerNode && it.layer.id == movedId }
                    if (before != null && movedId != null && startPos >= 0 && finalPos >= 0 && startPos != finalPos) {
                        val reordered = MultiSelectAndArtboardMath.pruneEmptyFolders(
                            applyDragReorderToProject(before, movedId, startPos, finalPos)
                        )
                        if (reordered.layers != before.layers || reordered.layerGroups != before.layerGroups) {
                            onPushHistory(before)
                            onUpdateProjectLive(reordered)
                            val movedLayer = reordered.layers.firstOrNull { it.id == movedId }
                            onEnterLayerGroup(movedLayer?.groupId)
                        }
                    }
                    refresh()
                }
            }
        }
        itemTouchHelper = ItemTouchHelper(touchCallback)
        itemTouchHelper.attachToRecyclerView(binding.layersRecycler)

        reorderTouchHelper = SmoothReorderTouchHelper(
            context = context,
            recyclerView = binding.layersRecycler,
            itemTouchHelper = itemTouchHelper,
            holdDelayMs = 300L,
            canDrag = { vh ->
                val pos = vh.bindingAdapterPosition
                adapter.items.getOrNull(pos) is LayerDrawerNode.LayerNode
            },
            getDragHandleView = { vh -> (vh as? LayerViewHolder)?.itemBinding?.dragHandle },
            isTouchOnExcludedChild = { vh, e ->
                val item = (vh as? LayerViewHolder)?.itemBinding ?: return@SmoothReorderTouchHelper false
                val row = item.root
                SmoothReorderTouchHelper.isPointInsideDescendant(row, item.btnLayerHide, e.x, e.y) ||
                    SmoothReorderTouchHelper.isPointInsideDescendant(row, item.btnLayerLock, e.x, e.y) ||
                    SmoothReorderTouchHelper.isPointInsideDescendant(row, item.btnLayerMenu, e.x, e.y) ||
                    SmoothReorderTouchHelper.isPointInsideDescendant(row, item.btnLayerDelete, e.x, e.y) ||
                    SmoothReorderTouchHelper.isPointInsideDescendant(row, item.ivFolderChevron, e.x, e.y) ||
                    SmoothReorderTouchHelper.isPointInsideDescendant(row, item.layerCheck, e.x, e.y)
            },
            onSingleTap = { vh ->
                val pos = vh.bindingAdapterPosition
                when (val node = adapter.items.getOrNull(pos)) {
                    is LayerDrawerNode.GroupNode -> {
                        val ids = getProject().collectLayerIdsInGroup(node.group.id)
                        if (ids.isNotEmpty()) {
                            onSelectLayerGroup(node.group.id)
                        } else {
                            onUpdateProjectLive(
                                getProject().copy(
                                    layerGroups = getProject().layerGroups.map {
                                        if (it.id == node.group.id) it.copy(expanded = !it.expanded) else it
                                    }
                                )
                            )
                            refresh()
                        }
                    }
                    is LayerDrawerNode.LayerNode -> {
                        onEnterLayerGroup(node.layer.groupId)
                        onSelectLayer(node.layer.id)
                    }
                    null -> Unit
                }
            },
            onDoubleTap = { vh ->
                val pos = vh.bindingAdapterPosition
                when (val node = adapter.items.getOrNull(pos)) {
                    is LayerDrawerNode.GroupNode -> {
                        val ids = getProject().collectLayerIdsInGroup(node.group.id)
                        if (ids.isNotEmpty()) {
                            if (!markToSelectEnabled) {
                                onSelectLayerGroup(node.group.id)
                            } else {
                                if (!multiSelectMode) {
                                    multiSelectMode = true
                                    checkedIds.clear()
                                    checkedIds.addAll(ids)
                                } else {
                                    if (ids.all { it in checkedIds }) {
                                        checkedIds.removeAll(ids)
                                    } else {
                                        checkedIds.addAll(ids)
                                    }
                                    multiSelectMode = checkedIds.isNotEmpty()
                                }
                                syncMultiSelectUi()
                                onMultiSelectChanged(LinkedHashSet(checkedIds))
                            }
                        }
                    }
                    is LayerDrawerNode.LayerNode -> {
                        if (!markToSelectEnabled) {
                            onEnterLayerGroup(node.layer.groupId)
                            onSelectLayer(node.layer.id)
                        } else {
                            if (!multiSelectMode) {
                                multiSelectMode = true
                                checkedIds.clear()
                                checkedIds.add(node.layer.id)
                            } else {
                                if (!checkedIds.add(node.layer.id)) {
                                    checkedIds.remove(node.layer.id)
                                }
                                multiSelectMode = checkedIds.isNotEmpty()
                            }
                            syncMultiSelectUi()
                            onMultiSelectChanged(LinkedHashSet(checkedIds))
                        }
                    }
                    null -> Unit
                }
            }
        ).also { it.attach() }

        binding.btnCloseLayers.setOnClickListener {
            binding.layersDrawer.visibility = View.GONE
            onDrawerVisibilityChanged?.invoke(false)
        }

        binding.btnLayersNewFolder.setOnClickListener {
            handleNewFolderClick()
        }

        binding.btnLayersMultiSelect.setOnClickListener {
            if (!markToSelectEnabled) return@setOnClickListener
            if (multiSelectMode) {
                exitMultiSelectMode()
            } else {
                enterMultiSelectMode(initialLayerId = getSelectedId())
            }
        }

        binding.btnLayersSelectAll.setOnClickListener {
            val allIds = getProject().layers.map { it.id }
            if (allIds.isEmpty()) return@setOnClickListener
            if (checkedIds.size == allIds.size) {
                checkedIds.clear()
            } else {
                checkedIds.clear()
                checkedIds.addAll(allIds)
            }
            syncMultiSelectUi()
            onMultiSelectChanged(LinkedHashSet(checkedIds))
            refresh()
        }

        binding.btnBatchHide.setOnClickListener {
            if (checkedIds.isEmpty()) return@setOnClickListener
            onMutateProject { proj ->
                val anyVisible = proj.layers.any { it.id in checkedIds && !it.hidden }
                proj.copy(layers = proj.layers.map {
                    if (it.id in checkedIds) it.copyBase(hidden = anyVisible) else it
                })
            }
        }

        binding.btnBatchLock.setOnClickListener {
            if (checkedIds.isEmpty()) return@setOnClickListener
            var lockingSelected = false
            onMutateProject { proj ->
                val anyUnlocked = proj.layers.any { it.id in checkedIds && !it.locked }
                if (anyUnlocked && getSelectedId() in checkedIds) {
                    lockingSelected = true
                }
                proj.copy(layers = proj.layers.map {
                    if (it.id in checkedIds) it.copyBase(locked = anyUnlocked) else it
                })
            }
            if (lockingSelected) {
                onSelectLayer(null)
            }
        }

        binding.btnBatchCopy.setOnClickListener {
            if (checkedIds.isEmpty()) return@setOnClickListener
            val baseTime = System.currentTimeMillis()
            val newSelectedIds = LinkedHashSet<String>()
            onMutateProject { proj ->
                val wsBounds = MultiSelectAndArtboardMath.computeWorkspaceBounds(proj)
                val selectedInOrder = proj.layers.filter { it.id in checkedIds }
                val clones = selectedInOrder.map { src ->
                    val cloneId = "copy_${baseTime}_${copySeq.incrementAndGet()}"
                    newSelectedIds.add(cloneId)
                    LayerCopyHelper.duplicateAsUnlocked(
                        source = src,
                        newId = cloneId,
                        offsetX = 32f,
                        offsetY = 32f,
                        maxCenterX = wsBounds.right,
                        maxCenterY = wsBounds.bottom
                    )
                }
                proj.copy(layers = proj.layers + clones)
            }
            if (newSelectedIds.isNotEmpty()) {
                checkedIds.clear()
                checkedIds.addAll(newSelectedIds)
                syncMultiSelectUi()
                onMultiSelectChanged(LinkedHashSet(checkedIds))
                Toast.makeText(context, "Duplicated ${newSelectedIds.size} layer(s)", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnBatchGroup.setOnClickListener {
            if (checkedIds.isEmpty()) return@setOnClickListener
            val cur = getProject()
            val groupCount = cur.layerGroups.count { it.kind == LayerContainerKind.GROUP }
            val defaultName = "Group ${groupCount + 1}"
            showNamePromptDialog(
                title = "Group Selected Layers",
                initialValue = defaultName,
                hint = "Group name"
            ) { name, _ ->
                val groupId = "grp_${System.currentTimeMillis()}_${copySeq.incrementAndGet()}"
                val idsCopy = LinkedHashSet(checkedIds)
                onMutateProject { p ->
                    MultiSelectAndArtboardMath.groupLayers(p, idsCopy, groupId, name, kind = LayerContainerKind.GROUP)
                }
                exitMultiSelectMode(refreshList = false)
                onSelectLayerGroup(groupId)
                Toast.makeText(context, "Grouped \"$name\"", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnBatchFolderMove.setOnClickListener { anchor ->
            if (checkedIds.isEmpty()) return@setOnClickListener
            val cur = getProject()
            val hasFolders = cur.layerGroups.any { it.kind == LayerContainerKind.FOLDER }
            val anyGrouped = cur.layers.any { it.id in checkedIds && it.groupId != null }
            val items = buildList {
                add(CompactDropdown.ActionItem("new_group", "New Folder from Selection"))
                if (hasFolders) {
                    add(CompactDropdown.ActionItem("move_into", "Move Into Existing Folder..."))
                }
                if (anyGrouped) {
                    add(CompactDropdown.ActionItem("extract", "Extract to Root"))
                }
            }
            CompactDropdown.showActionMenu(
                context = context,
                anchor = anchor,
                items = items,
                align = CompactDropdown.PopupAlign.CENTER
            ) { item, _ ->
                when (item.id) {
                    "new_group" -> {
                        val defaultName = "Folder ${cur.layerGroups.count { it.kind == LayerContainerKind.FOLDER } + 1}"
                        showNamePromptDialog("New Folder", defaultName, "Folder name") { name, _ ->
                            val groupId = "fld_${System.currentTimeMillis()}_${copySeq.incrementAndGet()}"
                            val idsCopy = LinkedHashSet(checkedIds)
                            onMutateProject { p ->
                                MultiSelectAndArtboardMath.groupLayers(p, idsCopy, groupId, name, kind = LayerContainerKind.FOLDER)
                            }
                            exitMultiSelectMode(refreshList = false)
                            onSelectLayerGroup(groupId)
                            refresh()
                        }
                    }
                    "move_into" -> {
                        val idsCopy = LinkedHashSet(checkedIds)
                        showTargetFolderPicker(
                            anchor = anchor,
                            title = "Move ${idsCopy.size} Layer(s) Into...",
                            excludeGroupIds = emptySet(),
                            includeRoot = anyGrouped
                        ) { targetGroupId ->
                            onMutateProject { p ->
                                MultiSelectAndArtboardMath.moveLayersToGroup(p, idsCopy, targetGroupId)
                            }
                            refresh()
                        }
                    }
                    "extract" -> {
                        val idsCopy = LinkedHashSet(checkedIds)
                        onMutateProject { p ->
                            MultiSelectAndArtboardMath.moveLayersToGroup(p, idsCopy, null)
                        }
                        Toast.makeText(context, "Extracted layers to root", Toast.LENGTH_SHORT).show()
                        refresh()
                    }
                }
            }
        }

        binding.btnBatchFront.setOnClickListener {
            if (checkedIds.isEmpty()) return@setOnClickListener
            onMutateProject { proj ->
                val unselected = proj.layers.filterNot { it.id in checkedIds }
                val selected = proj.layers.filter { it.id in checkedIds }
                proj.copy(layers = unselected + selected)
            }
        }

        binding.btnBatchBack.setOnClickListener {
            if (checkedIds.isEmpty()) return@setOnClickListener
            onMutateProject { proj ->
                val selected = proj.layers.filter { it.id in checkedIds }
                val unselected = proj.layers.filterNot { it.id in checkedIds }
                proj.copy(layers = selected + unselected)
            }
        }

        binding.btnBatchAlign.setOnClickListener { anchor ->
            if (checkedIds.isEmpty()) return@setOnClickListener
            val items = listOf(
                CompactDropdown.ActionItem("1", "Align Left"),
                CompactDropdown.ActionItem("2", "Center Horizontally"),
                CompactDropdown.ActionItem("3", "Align Right"),
                CompactDropdown.ActionItem("4", "Align Top"),
                CompactDropdown.ActionItem("5", "Center Vertically"),
                CompactDropdown.ActionItem("6", "Align Bottom")
            )
            CompactDropdown.showActionMenu(
                context = context,
                anchor = anchor,
                items = items,
                align = CompactDropdown.PopupAlign.END
            ) { item, _ ->
                item.id.toIntOrNull()?.let { applyBatchAlign(it) }
            }
        }

        binding.btnBatchDelete.setOnClickListener {
            if (checkedIds.isEmpty()) return@setOnClickListener
            val deleteSet = HashSet(checkedIds)
            val prevSelected = getSelectedId()
            onMutateProject { proj ->
                MultiSelectAndArtboardMath.pruneEmptyFolders(
                    proj.copy(layers = proj.layers.filterNot { it.id in deleteSet })
                )
            }
            checkedIds.clear()
            if (prevSelected != null && prevSelected in deleteSet) {
                onSelectLayer(null)
            }
            if (getProject().layers.isEmpty()) {
                exitMultiSelectMode()
            } else {
                syncMultiSelectUi()
                refresh()
            }
        }

        binding.btnBatchMerge.setOnClickListener { anchor ->
            if (isMerging) return@setOnClickListener
            if (checkedIds.size < 2) {
                Toast.makeText(context, "Select 2 or more layers to merge", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val proj = getProject()
            val mergeIds = LinkedHashSet(checkedIds)
            val selectedLayers = proj.layers.filter { it.id in mergeIds }
            if (selectedLayers.size < 2) return@setOnClickListener

            fun runRasterMerge() {
                isMerging = true
                binding.btnBatchMerge.isEnabled = false
                val ab = proj.activeArtboard()
                val tempProject = proj.copy(layers = selectedLayers)
                val appCtx = context.applicationContext
                mergeExecutor.execute {
                    val mergeFile = try {
                        val mergedBmp = PixelLabRenderer.exportArtboardToBitmap(
                            appCtx,
                            tempProject,
                            ab,
                            ab.width,
                            ab.height,
                            includeBackground = false
                        )
                        val seq = MediaImportHelper.nextSequenceId()
                        val outFile = File(appCtx.filesDir, "media/merged_${System.currentTimeMillis()}_$seq.png").apply {
                            parentFile?.mkdirs()
                        }
                        try {
                            FileOutputStream(outFile).use { out ->
                                mergedBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                            }
                        } finally {
                            if (!mergedBmp.isRecycled) mergedBmp.recycle()
                        }
                        outFile
                    } catch (_: OutOfMemoryError) {
                        PixelLabRenderer.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                        null
                    } catch (_: Throwable) {
                        null
                    }

                    binding.layersDrawer.post {
                        if (isDestroyed) return@post
                        isMerging = false
                        binding.btnBatchMerge.isEnabled = true
                        if (mergeFile == null) {
                            Toast.makeText(context, "Failed to merge layers", Toast.LENGTH_SHORT).show()
                            return@post
                        }
                        val mergedLayer = ImageLayer(
                            id = "merged_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                            name = "Merged Layer",
                            x = ab.x + ab.width / 2f,
                            y = ab.y + ab.height / 2f,
                            width = ab.width.toFloat(),
                            height = ab.height.toFloat(),
                            uriString = mergeFile.absolutePath
                        )
                        onMutateProject { p ->
                            val topIdx = p.layers.indexOfLast { it.id in mergeIds }
                            val beforeCount = if (topIdx >= 0) {
                                p.layers.subList(0, topIdx + 1).count { it.id !in mergeIds }
                            } else {
                                p.layers.count { it.id !in mergeIds }
                            }
                            val remaining = p.layers.filterNot { it.id in mergeIds }.toMutableList()
                            remaining.add(beforeCount.coerceIn(0, remaining.size), mergedLayer)
                            MultiSelectAndArtboardMath.pruneEmptyFolders(p.copy(layers = remaining))
                        }
                        exitMultiSelectMode(refreshList = false)
                        onSelectLayer(mergedLayer.id)
                    }
                }
            }

            val allVectorCapable = selectedLayers.all { VectorBooleanEngine.isBooleanSupported(it) }
            if (allVectorCapable) {
                val items = listOf(
                    CompactDropdown.ActionItem("unite", "Pathfinder Unite (Editable Shape)"),
                    CompactDropdown.ActionItem("subtract", "Pathfinder Subtract"),
                    CompactDropdown.ActionItem("builder", "Interactive Shape Builder"),
                    CompactDropdown.ActionItem("raster", "Flatten to Image Layer")
                )
                CompactDropdown.showActionMenu(
                    context = context,
                    anchor = anchor,
                    items = items,
                    align = CompactDropdown.PopupAlign.CENTER
                ) { item, _ ->
                    when (item.id) {
                        "unite" -> {
                            val res = VectorBooleanEngine.executeBooleanOp(context, proj, mergeIds, VectorBooleanOp.UNITE)
                            val newId = res?.second
                            if (res != null && newId != null) {
                                onMutateProject { res.first }
                                exitMultiSelectMode(refreshList = false)
                                onSelectLayer(newId)
                            } else {
                                Toast.makeText(context, "Could not unite selected layers", Toast.LENGTH_SHORT).show()
                            }
                        }
                        "subtract" -> {
                            val res = VectorBooleanEngine.executeBooleanOp(context, proj, mergeIds, VectorBooleanOp.SUBTRACT)
                            val newId = res?.second
                            if (res != null && newId != null) {
                                onMutateProject { res.first }
                                exitMultiSelectMode(refreshList = false)
                                onSelectLayer(newId)
                            } else {
                                Toast.makeText(context, "Resulting shape was empty", Toast.LENGTH_SHORT).show()
                            }
                        }
                        "builder" -> {
                            binding.layersDrawer.visibility = View.GONE
                            onDrawerVisibilityChanged?.invoke(false)
                            onLaunchShapeBuilder?.invoke(selectedLayers)
                        }
                        "raster" -> runRasterMerge()
                    }
                }
                return@setOnClickListener
            }

            runRasterMerge()
        }
    }

    private fun computeDepthForGroup(project: ProjectState, groupId: String?): Int {
        if (groupId == null) return 0
        val gMap = project.groupMap()
        var depth = 0
        var cur: String? = groupId
        val seen = HashSet<String>()
        while (cur != null && seen.add(cur)) {
            val g = gMap[cur] ?: break
            depth++
            cur = g.parentGroupId
        }
        return depth
    }

    private fun applyDragReorderToProject(
        cur: ProjectState,
        movedLayerId: String,
        fromPos: Int,
        toPos: Int
    ): ProjectState {
        val movedOrig = cur.layers.firstOrNull { it.id == movedLayerId } ?: return cur
        val gMap = cur.groupMap()
        val above = adapter.items.getOrNull(toPos - 1)
        val below = adapter.items.getOrNull(toPos + 1)

        val targetGroupId: String? = when (above) {
            is LayerDrawerNode.GroupNode -> {
                if (above.group.expanded) above.group.id else above.group.parentGroupId
            }
            is LayerDrawerNode.LayerNode -> {
                val aboveGid = above.layer.groupId
                val aboveGrp = aboveGid?.let { gMap[it] }
                if (aboveGrp != null && aboveGrp.kind == LayerContainerKind.GROUP) {
                    val belowSameGroup = (below as? LayerDrawerNode.LayerNode)?.layer?.groupId == aboveGid
                    if (belowSameGroup) aboveGid else aboveGrp.parentGroupId
                } else {
                    aboveGid
                }
            }
            null -> null
        }

        val updatedMoved = movedOrig.copyBase(groupId = targetGroupId)
        val remaining = cur.layers.filterNot { it.id == movedLayerId }.toMutableList()
        val zRemaining = HashMap<String, Int>(remaining.size)
        remaining.forEachIndexed { idx, l -> zRemaining[l.id] = idx }

        var nextBelowLayerId: String? = null
        for (i in (toPos + 1) until adapter.items.size) {
            val n = adapter.items[i]
            if (n is LayerDrawerNode.LayerNode && n.layer.id != movedLayerId) {
                nextBelowLayerId = n.layer.id
                break
            } else if (n is LayerDrawerNode.GroupNode && !n.group.expanded) {
                val ids = cur.collectLayerIdsInGroup(n.group.id)
                val maxChild = remaining.withIndex()
                    .filter { it.value.id in ids }
                    .maxByOrNull { it.index }
                if (maxChild != null) {
                    nextBelowLayerId = maxChild.value.id
                    break
                }
            }
        }

        var prevAboveLayerId: String? = null
        for (i in (toPos - 1) downTo 0) {
            val n = adapter.items[i]
            if (n is LayerDrawerNode.LayerNode && n.layer.id != movedLayerId) {
                prevAboveLayerId = n.layer.id
                break
            } else if (n is LayerDrawerNode.GroupNode && !n.group.expanded) {
                val ids = cur.collectLayerIdsInGroup(n.group.id)
                val minChild = remaining.withIndex()
                    .filter { it.value.id in ids }
                    .minByOrNull { it.index }
                if (minChild != null) {
                    prevAboveLayerId = minChild.value.id
                    break
                }
            }
        }

        val insertIdx = when {
            nextBelowLayerId != null -> {
                val idx = zRemaining[nextBelowLayerId]
                if (idx != null) (idx + 1).coerceIn(0, remaining.size) else remaining.size
            }
            prevAboveLayerId != null -> {
                val idx = zRemaining[prevAboveLayerId]
                idx?.coerceIn(0, remaining.size) ?: 0
            }
            toPos < fromPos -> remaining.size
            else -> 0
        }
        remaining.add(insertIdx, updatedMoved)
        return cur.copy(layers = remaining)
    }

    private fun handleNewFolderClick() {
        val cur = getProject()
        if (cur.layers.isEmpty()) {
            Toast.makeText(context, "Add a layer before creating a folder", Toast.LENGTH_SHORT).show()
            return
        }
        val selectedMulti = if (multiSelectMode) LinkedHashSet(checkedIds) else LinkedHashSet(getSelectedGroupLayerIds())
        val singleSel = getSelectedId()
        val preselectedIds = when {
            selectedMulti.isNotEmpty() -> selectedMulti
            singleSel != null -> setOf(singleSel)
            else -> setOf(cur.layers.last().id)
        }
        val defaultName = "Folder ${cur.layerGroups.count { it.kind == LayerContainerKind.FOLDER } + 1}"
        showNamePromptDialog(
            title = "New Folder",
            initialValue = defaultName,
            hint = "Folder name",
            includeSwitchLabel = "Put ${preselectedIds.size} selected layer(s) inside",
            includeSwitchDefault = true
        ) { name, includeSelected ->
            val targetIds = if (includeSelected) preselectedIds else setOf(preselectedIds.first())
            val groupId = "fld_${System.currentTimeMillis()}_${copySeq.incrementAndGet()}"
            onMutateProject { p ->
                MultiSelectAndArtboardMath.groupLayers(p, targetIds, groupId, name, kind = LayerContainerKind.FOLDER)
            }
            if (multiSelectMode) {
                exitMultiSelectMode(refreshList = false)
            }
            onSelectLayerGroup(groupId)
            refresh()
        }
    }

    private fun showNamePromptDialog(
        title: String,
        initialValue: String,
        hint: String,
        includeSwitchLabel: String? = null,
        includeSwitchDefault: Boolean = false,
        onConfirm: (name: String, switchChecked: Boolean) -> Unit
    ) {
        val dark = ThemeManager.isDark(context)
        val edit = EditText(context).apply {
            setText(initialValue)
            this.hint = hint
            isSingleLine = true
            setSelection(text.length)
            DialogUiHelpers.styleEditText(context, this, dark)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        var switchVal = includeSwitchDefault
        val bodyBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(4))
            addView(edit)
            if (!includeSwitchLabel.isNullOrBlank()) {
                val swRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(12), 0, dp(2))
                    addView(TextView(context).apply {
                        text = includeSwitchLabel
                        textSize = 13f
                        setTextColor(ThemeManager.textPrimary(dark))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(8)
                        }
                    })
                    addView(TzStretchSwitch(context).apply {
                        applyTheme(dark)
                        setCheckedSilently(includeSwitchDefault)
                        onCheckedChangeListener = { _, checked -> switchVal = checked }
                    })
                }
                addView(swRow)
            }
        }
        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = title,
            isNested = true,
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", ThemeManager.textSecondary(dark)) { d -> d.dismiss() },
                ThemeManager.PopupFooterAction("SAVE", ThemeManager.accentPrimary(dark)) { d ->
                    val entered = edit.text?.toString()?.trim().orEmpty().ifBlank { initialValue }
                    d.dismiss()
                    onConfirm(entered, switchVal)
                }
            )
        ) { body, _ ->
            body.addView(bodyBox)
        }
        scaffold.dialog.show()
    }

    private fun showTargetFolderPicker(
        anchor: View,
        title: String,
        excludeGroupIds: Set<String>,
        includeRoot: Boolean,
        onChosen: (String?) -> Unit
    ) {
        val proj = getProject()
        val items = ArrayList<CompactDropdown.ActionItem>()
        if (includeRoot) {
            items.add(CompactDropdown.ActionItem("__ROOT__", "Root (Outside Folders)"))
        }
        val nodes = MultiSelectAndArtboardMath.buildLayerDrawerNodes(
            proj.copy(layerGroups = proj.layerGroups.map { it.copy(expanded = true) })
        )
        for (n in nodes) {
            if (n is LayerDrawerNode.GroupNode &&
                n.group.kind == LayerContainerKind.FOLDER &&
                n.group.id !in excludeGroupIds
            ) {
                val prefix = if (n.depth > 0) "  ".repeat(n.depth) + "↳ " else ""
                items.add(CompactDropdown.ActionItem(n.group.id, "$prefix${n.group.name}"))
            }
        }
        if (items.isEmpty()) {
            Toast.makeText(context, "No other folders available", Toast.LENGTH_SHORT).show()
            return
        }
        CompactDropdown.showActionMenu(
            context = context,
            anchor = anchor,
            items = items,
            align = CompactDropdown.PopupAlign.END
        ) { picked, _ ->
            onChosen(if (picked.id == "__ROOT__") null else picked.id)
        }
    }

    private fun moveGroupZOrder(groupId: String, bringForward: Boolean) {
        onMutateProject { proj ->
            val groupLayerIds = proj.collectLayerIdsInGroup(groupId)
            if (groupLayerIds.isEmpty()) return@onMutateProject proj
            val block = proj.layers.filter { it.id in groupLayerIds }
            val others = proj.layers.filterNot { it.id in groupLayerIds }
            val minIdx = proj.layers.indexOfFirst { it.id in groupLayerIds }
            val maxIdx = proj.layers.indexOfLast { it.id in groupLayerIds }
            val nextLayers = if (bringForward) {
                if (maxIdx >= proj.layers.lastIndex) proj.layers else others + block
            } else {
                if (minIdx <= 0) proj.layers else block + others
            }
            proj.copy(layers = nextLayers)
        }
    }

    private fun applyBatchAlign(mode: Int) {
        onMutateProject { proj ->
            val targets = proj.layers.filter { it.id in checkedIds }
            if (targets.isEmpty()) return@onMutateProject proj

            val minLeft: Float
            val maxRight: Float
            val minTop: Float
            val maxBottom: Float
            if (targets.size == 1) {
                val single = targets.first()
                val ab = proj.effectiveArtboards().firstOrNull {
                    single.id in MultiSelectAndArtboardMath.findContainedLayerIds(it, listOf(single))
                } ?: proj.activeArtboard()
                minLeft = ab.x
                maxRight = ab.x + ab.width.toFloat()
                minTop = ab.y
                maxBottom = ab.y + ab.height.toFloat()
            } else {
                minLeft = targets.minOf { it.x - it.width / 2f }
                maxRight = targets.maxOf { it.x + it.width / 2f }
                minTop = targets.minOf { it.y - it.height / 2f }
                maxBottom = targets.maxOf { it.y + it.height / 2f }
            }
            val centerX = (minLeft + maxRight) / 2f
            val centerY = (minTop + maxBottom) / 2f

            proj.copy(layers = proj.layers.map { l ->
                if (l.id !in checkedIds) l else {
                    when (mode) {
                        1 -> l.copyBase(x = minLeft + l.width / 2f)
                        2 -> l.copyBase(x = centerX)
                        3 -> l.copyBase(x = maxRight - l.width / 2f)
                        4 -> l.copyBase(y = minTop + l.height / 2f)
                        5 -> l.copyBase(y = centerY)
                        6 -> l.copyBase(y = maxBottom - l.height / 2f)
                        else -> l
                    }
                }
            })
        }
    }

    fun setMarkToSelectEnabled(enabled: Boolean) {
        if (markToSelectEnabled == enabled) return
        markToSelectEnabled = enabled
        if (!enabled && multiSelectMode) {
            exitMultiSelectMode(refreshList = false)
        }
        syncMultiSelectUi()
        refresh()
    }

    private fun enterMultiSelectMode(initialLayerId: String?) {
        if (!markToSelectEnabled) return
        multiSelectMode = true
        checkedIds.clear()
        val canvasMulti = getSelectedGroupLayerIds()
        if (canvasMulti.size >= 2) {
            checkedIds.addAll(canvasMulti)
        } else if (initialLayerId != null) {
            checkedIds.add(initialLayerId)
        }
        syncMultiSelectUi()
        onMultiSelectChanged(LinkedHashSet(checkedIds))
        refresh()
    }

    private fun exitMultiSelectMode(refreshList: Boolean = true) {
        multiSelectMode = false
        checkedIds.clear()
        syncMultiSelectUi()
        onMultiSelectChanged(emptySet())
        if (refreshList) refresh()
    }

    fun setExternalSelection(ids: Set<String>, refreshList: Boolean = true) {
        if (ids.isEmpty()) {
            if (multiSelectMode) {
                multiSelectMode = false
                checkedIds.clear()
                syncMultiSelectUi()
            }
            if (refreshList) refresh()
            return
        }
        if (multiSelectMode) {
            checkedIds.clear()
            checkedIds.addAll(ids)
            syncMultiSelectUi()
        }
        if (refreshList) {
            refresh()
            if (binding.layersDrawer.visibility == View.VISIBLE && !isDragging) {
                binding.layersRecycler.post { scrollToSelectedLayer(smooth = true) }
            }
        }
    }

    fun getCheckedLayerIds(): Set<String> = if (multiSelectMode) LinkedHashSet(checkedIds) else emptySet()

    private fun syncMultiSelectUi() {
        val project = getProject()
        val existingIds = project.layers.mapTo(HashSet()) { it.id }
        checkedIds.retainAll(existingIds)

        binding.layersHeaderBar.visibility = View.VISIBLE
        binding.layersBatchBar.visibility = View.VISIBLE
        val batchButtons = listOf(
            binding.btnBatchHide,
            binding.btnBatchLock,
            binding.btnBatchCopy,
            binding.btnBatchGroup,
            binding.btnBatchFolderMove,
            binding.btnBatchDelete,
            binding.btnBatchFront,
            binding.btnBatchBack,
            binding.btnBatchAlign
        )

        if (!multiSelectMode || !markToSelectEnabled) {
            binding.layersTitle.text = "Layers"
            binding.btnLayersSelectAll.visibility = View.GONE
            binding.btnLayersMultiSelect.visibility = if (markToSelectEnabled) View.VISIBLE else View.GONE
            binding.btnLayersMultiSelect.text = "Select"
            binding.tvBatchHide.text = "Hide"
            binding.tvBatchLock.text = "Lock"
            binding.ivBatchLock.setImageResource(R.drawable.ic_lock)
            for (btn in batchButtons) {
                btn.alpha = 0.38f
                btn.isEnabled = false
            }
            binding.btnBatchMerge.alpha = 0.38f
            binding.btnBatchMerge.isEnabled = false
            return
        }
        binding.btnLayersMultiSelect.visibility = View.VISIBLE

        val count = checkedIds.size
        binding.layersTitle.text = "$count selected"
        binding.btnLayersSelectAll.visibility = if (project.layers.isNotEmpty()) View.VISIBLE else View.GONE
        binding.btnLayersSelectAll.text = if (project.layers.isNotEmpty() && count == project.layers.size) "None" else "All"
        binding.btnLayersMultiSelect.text = "Done"

        val selectedLayers = project.layers.filter { it.id in checkedIds }
        val hasSelection = selectedLayers.isNotEmpty()
        val allHidden = hasSelection && selectedLayers.all { it.hidden }
        val allLocked = hasSelection && selectedLayers.all { it.locked }

        binding.tvBatchHide.text = if (allHidden) "Show" else "Hide"
        binding.tvBatchLock.text = if (allLocked) "Unlock" else "Lock"
        binding.ivBatchLock.setImageResource(if (allLocked) R.drawable.ic_unlock else R.drawable.ic_lock)

        val actionAlpha = if (hasSelection) 1f else 0.38f
        for (btn in batchButtons) {
            btn.alpha = actionAlpha
            btn.isEnabled = hasSelection
        }
        binding.btnBatchMerge.alpha = if (count >= 2 && !isMerging) 1f else 0.38f
        binding.btnBatchMerge.isEnabled = !isMerging
    }

    fun destroy() {
        isDestroyed = true
        if (::reorderTouchHelper.isInitialized) {
            reorderTouchHelper.detach()
        }
        mainHandler.removeCallbacksAndMessages(null)
        inFlightThumbKeys.clear()
        mergeExecutor.shutdownNow()
        previewCache.evictAll()
    }

    fun isDrawerOpen(): Boolean = binding.layersDrawer.visibility == View.VISIBLE

    fun closeDrawer() {
        if (binding.layersDrawer.visibility == View.VISIBLE) {
            binding.layersDrawer.visibility = View.GONE
            onDrawerVisibilityChanged?.invoke(false)
        }
    }

    fun toggleDrawer() {
        val visible = binding.layersDrawer.visibility == View.VISIBLE
        if (visible) {
            closeDrawer()
        } else {
            binding.layersDrawer.visibility = View.VISIBLE
            onDrawerVisibilityChanged?.invoke(true)
            syncMultiSelectUi()
            refresh()
            binding.layersRecycler.post {
                if (!isDestroyed) scrollToSelectedLayer(smooth = false)
            }
        }
    }

    fun scrollToSelectedLayer(smooth: Boolean = false) {
        if (binding.layersDrawer.visibility != View.VISIBLE || isDragging) return
        val targetId = getSelectedId() ?: getSelectedGroupLayerIds().firstOrNull() ?: return
        val pos = adapter.items.indexOfFirst { it is LayerDrawerNode.LayerNode && it.layer.id == targetId }
        if (pos !in adapter.items.indices) return
        val lm = binding.layersRecycler.layoutManager as? LinearLayoutManager ?: return
        val rv = binding.layersRecycler
        val rvHeight = rv.height - rv.paddingTop - rv.paddingBottom
        if (!rv.isLaidOut || rvHeight <= 0) {
            rv.post {
                if (!isDestroyed && binding.layersDrawer.visibility == View.VISIBLE && !isDragging) {
                    scrollToSelectedLayer(smooth = smooth)
                }
            }
            return
        }

        val visibleTop = rv.paddingTop
        val visibleBottom = rv.height - rv.paddingBottom
        val existingChild = lm.findViewByPosition(pos)
        if (existingChild != null) {
            if (existingChild.top >= visibleTop && existingChild.bottom <= visibleBottom) {
                return
            }
            val currentOffset = rv.computeVerticalScrollOffset()
            val maxOffset = max(0, rv.computeVerticalScrollRange() - rv.computeVerticalScrollExtent())
            val delta = SmoothReorderTouchHelper.computeClampedVisibleDelta(
                childTop = existingChild.top,
                childBottom = existingChild.bottom,
                visibleTop = visibleTop,
                visibleBottom = visibleBottom,
                currentScrollOffset = currentOffset,
                maxScrollOffset = maxOffset,
                marginPx = dp(8)
            )
            if (delta != 0) {
                if (smooth) rv.smoothScrollBy(0, delta) else rv.scrollBy(0, delta)
            }
            return
        }

        val rowHeight = rv.getChildAt(0)?.height ?: dp(64)
        val targetOffset = SmoothReorderTouchHelper.computeBottomFlushOffset(
            rvHeight = rvHeight,
            rowHeight = rowHeight,
            pos = pos,
            itemCount = adapter.itemCount
        )
        val firstVis = lm.findFirstVisibleItemPosition().coerceAtLeast(0)
        if (smooth && abs(pos - firstVis) <= 14) {
            val scroller = object : LinearSmoothScroller(context) {
                override fun calculateDtToFit(
                    viewStart: Int,
                    viewEnd: Int,
                    boxStart: Int,
                    boxEnd: Int,
                    snapPreference: Int
                ): Int {
                    val desiredStart = boxStart + targetOffset
                    return desiredStart - viewStart
                }

                override fun calculateTimeForScrolling(dx: Int): Int {
                    return super.calculateTimeForScrolling(dx).coerceIn(60, 220)
                }
            }
            scroller.targetPosition = pos
            lm.startSmoothScroll(scroller)
        } else {
            lm.scrollToPositionWithOffset(pos, targetOffset)
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun refreshTheme() {
        syncMultiSelectUi()
        if (binding.layersDrawer.visibility == View.VISIBLE && !isDragging) {
            refresh()
        } else {
            adapter.notifyDataSetChanged()
        }
    }

    fun refresh() {
        if (binding.layersDrawer.visibility != View.VISIBLE || isDragging) return
        val project = getProject()
        syncMultiSelectUi()
        val dark = ThemeManager.isDark(context)
        val nodes = MultiSelectAndArtboardMath.buildLayerDrawerNodes(project)
        adapter.submitList(
            newList = nodes,
            selectedId = getSelectedId(),
            selectedGroupIdsSnapshot = getSelectedGroupLayerIds(),
            isMultiSelect = multiSelectMode,
            checkedSnapshot = checkedIds,
            dark = dark
        )
    }

    private fun computeThumbKey(layer: CanvasLayer): String {
        val visualNorm = when (layer) {
            is com.tzeronehub.imagetools.tzphotoedit.model.TextLayer ->
                layer.copy(id = "", name = "", groupId = null, x = 0f, y = 0f, hidden = false, locked = false)
            is com.tzeronehub.imagetools.tzphotoedit.model.ShapeLayer ->
                layer.copy(id = "", name = "", groupId = null, x = 0f, y = 0f, hidden = false, locked = false)
            is com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer ->
                layer.copy(id = "", name = "", groupId = null, x = 0f, y = 0f, hidden = false, locked = false)
            is com.tzeronehub.imagetools.tzphotoedit.model.DrawingLayer ->
                layer.copy(id = "", name = "", groupId = null, x = 0f, y = 0f, hidden = false, locked = false)
            is com.tzeronehub.imagetools.tzphotoedit.model.BezierLayer ->
                layer.copy(id = "", name = "", groupId = null, x = 0f, y = 0f, hidden = false, locked = false)
            is com.tzeronehub.imagetools.tzphotoedit.model.ArrowLayer ->
                layer.copy(id = "", name = "", groupId = null, x = 0f, y = 0f, hidden = false, locked = false)
        }
        return "thumb_${visualNorm.hashCode()}"
    }

    private fun bindLayerThumbnail(item: ItemLayerBinding, layer: CanvasLayer) {
        val key = computeThumbKey(layer)
        item.layerPreview.tag = key
        val cached = previewCache.get(key)
        if (cached != null && !cached.isRecycled) {
            item.layerPreview.setImageBitmap(cached)
            return
        }
        item.layerPreview.setImageDrawable(null)
        if (isDestroyed || !inFlightThumbKeys.add(key)) return

        val appCtx = context.applicationContext
        val dispatched = runCatching {
            mergeExecutor.execute {
                val bmp = runCatching {
                    PixelLabRenderer.renderLayerPreviewBitmap(appCtx, layer, 96)
                }.getOrNull()
                if (bmp != null) {
                    previewCache.put(key, bmp)
                }
                inFlightThumbKeys.remove(key)
                if (bmp != null) {
                    mainHandler.post {
                        if (isDestroyed || bmp.isRecycled) return@post
                        if (item.layerPreview.tag == key) {
                            item.layerPreview.setImageBitmap(bmp)
                        } else {
                            for (i in 0 until binding.layersRecycler.childCount) {
                                val child = binding.layersRecycler.getChildAt(i)
                                val vh = binding.layersRecycler.getChildViewHolder(child) as? LayerViewHolder ?: continue
                                if (vh.itemBinding.layerPreview.tag == key) {
                                    vh.itemBinding.layerPreview.setImageBitmap(bmp)
                                }
                            }
                        }
                    }
                }
            }
            true
        }.getOrDefault(false)
        if (!dispatched) {
            inFlightThumbKeys.remove(key)
        }
    }

    inner class LayerViewHolder(val itemBinding: ItemLayerBinding) :
        RecyclerView.ViewHolder(itemBinding.root)

    inner class LayerAdapter : RecyclerView.Adapter<LayerViewHolder>() {
        val items = ArrayList<LayerDrawerNode>()
        private val stableIdMap = HashMap<String, Long>()
        private var nextStableId = 1L
        private var boundSelectedId: String? = null
        private var boundCanvasGroupIds: Set<String> = emptySet()
        private var boundMultiSelect: Boolean = false
        private var boundCheckedIds: Set<String> = emptySet()
        private var boundDark: Boolean? = null

        init {
            setHasStableIds(true)
        }

        private fun nodeKey(node: LayerDrawerNode): String = when (node) {
            is LayerDrawerNode.GroupNode -> "G:${node.group.id}"
            is LayerDrawerNode.LayerNode -> "L:${node.layer.id}"
        }

        override fun getItemId(position: Int): Long {
            val key = nodeKey(items[position])
            return stableIdMap.getOrPut(key) { nextStableId++ }
        }

        fun submitList(
            newList: List<LayerDrawerNode>,
            selectedId: String?,
            selectedGroupIdsSnapshot: Set<String>,
            isMultiSelect: Boolean,
            checkedSnapshot: Set<String>,
            dark: Boolean
        ) {
            val oldItems = ArrayList(items)
            val oldSelectedId = boundSelectedId
            val oldCanvasGroupIds = boundCanvasGroupIds
            val oldMultiSelect = boundMultiSelect
            val oldCheckedIds = boundCheckedIds
            val oldDark = boundDark
            val nextCheckedCopy = HashSet(checkedSnapshot)
            val nextCanvasGroupCopy = HashSet(selectedGroupIdsSnapshot)

            val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize(): Int = oldItems.size
                override fun getNewListSize(): Int = newList.size

                override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                    return nodeKey(oldItems[oldItemPosition]) == nodeKey(newList[newItemPosition])
                }

                override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                    if (oldDark != dark || oldMultiSelect != isMultiSelect) return false
                    if (oldCanvasGroupIds != nextCanvasGroupCopy) return false
                    if (oldSelectedId != selectedId) return false
                    if (isMultiSelect && oldCheckedIds != nextCheckedCopy) return false
                    return oldItems[oldItemPosition] == newList[newItemPosition]
                }
            })

            items.clear()
            items.addAll(newList)
            boundSelectedId = selectedId
            boundCanvasGroupIds = nextCanvasGroupCopy
            boundMultiSelect = isMultiSelect
            boundCheckedIds = nextCheckedCopy
            boundDark = dark
            diff.dispatchUpdatesTo(this)
        }

        fun moveItem(from: Int, to: Int) {
            if (from < to) {
                for (i in from until to) {
                    Collections.swap(items, i, i + 1)
                }
            } else {
                for (i in from downTo to + 1) {
                    Collections.swap(items, i, i - 1)
                }
            }
            notifyItemMoved(from, to)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LayerViewHolder {
            val vb = ItemLayerBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return LayerViewHolder(vb)
        }

        override fun getItemCount(): Int = items.size

        @SuppressLint("ClickableViewAccessibility")
        override fun onBindViewHolder(holder: LayerViewHolder, position: Int) {
            val node = items[position]
            val item = holder.itemBinding
            val dark = ThemeManager.isDark(context)
            val project = getProject()

            val indentPx = dp(6 + (node.depth.coerceAtMost(4) * 14))
            item.root.setPaddingRelative(indentPx, 0, dp(6), 0)

            val bg = (item.root.background as? GradientDrawable) ?: GradientDrawable().also {
                it.cornerRadius = dp(12).toFloat()
                item.root.background = it
            }
            bg.cornerRadius = dp(12).toFloat()

            when (node) {
                is LayerDrawerNode.GroupNode -> bindGroupRow(holder, node, item, bg, project, dark)
                is LayerDrawerNode.LayerNode -> bindLayerRow(holder, node, item, bg, project, dark)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        private fun bindGroupRow(
            holder: LayerViewHolder,
            node: LayerDrawerNode.GroupNode,
            item: ItemLayerBinding,
            bg: GradientDrawable,
            project: ProjectState,
            dark: Boolean
        ) {
            val group = node.group
            val descendantLayerIds = project.collectLayerIdsInGroup(group.id)
            val canvasSel = getSelectedGroupLayerIds()
            val allMembersChecked = descendantLayerIds.isNotEmpty() && descendantLayerIds.all { it in checkedIds }
            val isCanvasGroupActive = !multiSelectMode &&
                descendantLayerIds.isNotEmpty() &&
                canvasSel.isNotEmpty() &&
                descendantLayerIds.any { it in canvasSel } &&
                descendantLayerIds.all { lid ->
                    val l = project.layers.firstOrNull { it.id == lid }
                    l == null || project.isLayerEffectivelyHidden(l) || project.isLayerEffectivelyLocked(l) || lid in canvasSel
                }
            val isHighlighted = if (multiSelectMode) allMembersChecked else isCanvasGroupActive

            bg.setColor(
                if (isHighlighted) ThemeManager.accentSoftBg(dark)
                else ThemeManager.cardBg(dark)
            )
            bg.setStroke(
                if (isHighlighted) dp(2).coerceAtLeast(2) else dp(1).coerceAtLeast(1),
                if (isHighlighted) ThemeManager.accentPrimary(dark) else ThemeManager.borderColor(dark)
            )

            item.groupTreeRail.visibility = View.GONE
            item.dragHandle.visibility = View.GONE
            item.ivFolderChevron.visibility = View.VISIBLE
            item.ivFolderChevron.setImageResource(
                if (group.expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right
            )
            item.ivFolderChevron.setColorFilter(ThemeManager.textSecondary(dark))
            item.ivFolderChevron.alpha = if (node.hasChildren) 1f else 0.35f
            item.ivFolderChevron.setOnClickListener {
                onUpdateProjectLive(
                    getProject().copy(
                        layerGroups = getProject().layerGroups.map {
                            if (it.id == group.id) it.copy(expanded = !it.expanded) else it
                        }
                    )
                )
                refresh()
            }

            item.layerPreview.tag = null
            item.layerPreview.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            item.layerPreview.setPadding(dp(5), dp(5), dp(5), dp(5))
            item.layerPreview.setImageResource(R.drawable.ic_folder)
            item.layerPreview.setColorFilter(
                if (isHighlighted) ThemeManager.accentPrimary(dark) else ThemeManager.accentBlue(dark)
            )
            item.layerPreview.alpha = if (node.effectivelyHidden) 0.45f else 1f

            item.layerName.text = group.name
            item.layerName.setTextColor(ThemeManager.textPrimary(dark))
            item.layerSubText.visibility = View.VISIBLE
            item.layerSubText.text = "${node.layerCount} ${if (node.layerCount == 1) "item" else "items"}"
            item.layerSubText.setTextColor(ThemeManager.textSecondary(dark))

            item.layerCheck.visibility = if (multiSelectMode) View.VISIBLE else View.GONE
            item.layerCheck.buttonTintList =
                android.content.res.ColorStateList.valueOf(ThemeManager.accentPrimary(dark))
            item.layerCheck.setOnCheckedChangeListener(null)
            item.layerCheck.isChecked = allMembersChecked
            item.layerCheck.setOnCheckedChangeListener { _, checked ->
                val ids = getProject().collectLayerIdsInGroup(group.id)
                if (checked) checkedIds.addAll(ids) else checkedIds.removeAll(ids)
                syncMultiSelectUi()
                onMultiSelectChanged(LinkedHashSet(checkedIds))
                refresh()
            }

            val rowActionVis = if (multiSelectMode) View.GONE else View.VISIBLE
            item.btnLayerHide.visibility = rowActionVis
            item.btnLayerLock.visibility = rowActionVis
            item.btnLayerMenu.visibility = rowActionVis
            item.btnLayerDelete.visibility = rowActionVis

            item.btnLayerHide.setColorFilter(ThemeManager.iconInactive(dark))
            item.btnLayerLock.setColorFilter(
                if (group.locked || node.effectivelyLocked) ThemeManager.accentPrimary(dark) else ThemeManager.iconInactive(dark)
            )
            item.btnLayerMenu.setColorFilter(ThemeManager.textSecondary(dark))
            item.btnLayerDelete.setColorFilter(ThemeManager.dangerColor(dark))
            item.btnLayerHide.alpha = if (group.hidden) 0.35f else if (node.effectivelyHidden) 0.55f else 1f
            item.btnLayerLock.alpha = if (group.locked) 1f else 0.45f

            item.root.setOnClickListener(null)
            item.root.setOnLongClickListener(null)
            item.root.setOnTouchListener(null)
            item.root.isLongClickable = false
            item.dragHandle.setOnTouchListener(null)

            item.btnLayerHide.setOnClickListener {
                onMutateProject { p ->
                    p.copy(layerGroups = p.layerGroups.map {
                        if (it.id == group.id) it.copy(hidden = !it.hidden) else it
                    })
                }
            }

            item.btnLayerLock.setOnClickListener {
                val willLock = !group.locked
                val curProj = getProject()
                val ids = curProj.collectLayerIdsInGroup(group.id)
                onMutateProject { p ->
                    p.copy(layerGroups = p.layerGroups.map {
                        if (it.id == group.id) it.copy(locked = !it.locked) else it
                    })
                }
                if (willLock && (getSelectedId() in ids || getSelectedGroupLayerIds().any { it in ids })) {
                    onSelectLayer(null)
                }
            }

            item.btnLayerDelete.setOnClickListener { anchor ->
                val opts = listOf(
                    CompactDropdown.ActionItem("ungroup", "Remove Folder (Keep Layers)"),
                    CompactDropdown.ActionItem("delete_all", "Delete Folder & Contents")
                )
                CompactDropdown.showActionMenu(
                    context = context,
                    anchor = anchor,
                    items = opts,
                    align = CompactDropdown.PopupAlign.END
                ) { picked, _ ->
                    when (picked.id) {
                        "ungroup" -> onMutateProject { p -> MultiSelectAndArtboardMath.ungroupFolder(p, group.id) }
                        "delete_all" -> {
                            val ids = getProject().collectLayerIdsInGroup(group.id)
                            onMutateProject { p -> MultiSelectAndArtboardMath.deleteGroup(p, group.id, deleteContents = true) }
                            if (getSelectedId() in ids) onSelectLayer(null)
                        }
                    }
                }
            }

            item.btnLayerMenu.setOnClickListener { anchor ->
                val menuItems = buildList {
                    if (descendantLayerIds.isNotEmpty()) {
                        add(CompactDropdown.ActionItem("select_group", "Select Folder Contents"))
                        add(CompactDropdown.ActionItem("enter_group", "Edit Child Layers (Enter Folder)"))
                    }
                    add(CompactDropdown.ActionItem("rename", "Rename Folder"))
                    add(CompactDropdown.ActionItem("ungroup", "Remove Folder (Keep Layers)"))
                    add(CompactDropdown.ActionItem("move_parent", "Move Folder Into..."))
                    if (descendantLayerIds.isNotEmpty()) {
                        add(CompactDropdown.ActionItem("forward", "Move Folder to Front"))
                        add(CompactDropdown.ActionItem("backward", "Move Folder to Back"))
                    }
                    add(CompactDropdown.ActionItem("delete_all", "Delete Folder & Contents"))
                }
                CompactDropdown.showActionMenu(
                    context = context,
                    anchor = anchor,
                    items = menuItems,
                    align = CompactDropdown.PopupAlign.END
                ) { picked, _ ->
                    when (picked.id) {
                        "select_group" -> onSelectLayerGroup(group.id)
                        "enter_group" -> {
                            onEnterLayerGroup(group.id)
                            onUpdateProjectLive(
                                getProject().copy(
                                    layerGroups = getProject().layerGroups.map {
                                        if (it.id == group.id) it.copy(expanded = true) else it
                                    }
                                )
                            )
                            refresh()
                            Toast.makeText(context, "Entered \"${group.name}\" — tap child layers on canvas", Toast.LENGTH_SHORT).show()
                        }
                        "rename" -> {
                            showNamePromptDialog("Rename Folder", group.name, "Folder name") { newName, _ ->
                                onMutateProject { p ->
                                    p.copy(layerGroups = p.layerGroups.map {
                                        if (it.id == group.id) it.copy(name = newName) else it
                                    })
                                }
                            }
                        }
                        "ungroup" -> {
                            onMutateProject { p -> MultiSelectAndArtboardMath.ungroupFolder(p, group.id) }
                        }
                        "move_parent" -> {
                            val excluded = getProject().descendantGroupIds(group.id)
                            showTargetFolderPicker(
                                anchor = anchor,
                                title = "Move Folder Into...",
                                excludeGroupIds = excluded,
                                includeRoot = group.parentGroupId != null
                            ) { targetParent ->
                                onMutateProject { p ->
                                    MultiSelectAndArtboardMath.moveGroupToParent(p, group.id, targetParent)
                                }
                            }
                        }
                        "forward" -> moveGroupZOrder(group.id, bringForward = true)
                        "backward" -> moveGroupZOrder(group.id, bringForward = false)
                        "delete_all" -> {
                            val ids = getProject().collectLayerIdsInGroup(group.id)
                            onMutateProject { p -> MultiSelectAndArtboardMath.deleteGroup(p, group.id, deleteContents = true) }
                            if (getSelectedId() in ids) onSelectLayer(null)
                        }
                    }
                }
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        private fun bindLayerRow(
            holder: LayerViewHolder,
            node: LayerDrawerNode.LayerNode,
            item: ItemLayerBinding,
            bg: GradientDrawable,
            project: ProjectState,
            dark: Boolean
        ) {
            val layer = node.layer
            val selectedId = getSelectedId()
            val canvasMulti = getSelectedGroupLayerIds()
            val isChecked = layer.id in checkedIds
            val isHighlighted = if (multiSelectMode) {
                isChecked || layer.id == selectedId
            } else {
                layer.id == selectedId || layer.id in canvasMulti
            }

            item.ivFolderChevron.visibility = View.GONE
            when (node.groupLinkPos) {
                GroupTreePos.NONE -> {
                    item.groupTreeRail.visibility = View.GONE
                    item.layerSubText.visibility = View.GONE
                }
                else -> {
                    item.groupTreeRail.visibility = View.VISIBLE
                    val lineCol = if (isHighlighted) ThemeManager.accentPrimary(dark) else ThemeManager.accentBlue(dark)
                    item.groupTreeLineTop.setBackgroundColor(lineCol)
                    item.groupTreeLineBot.setBackgroundColor(lineCol)
                    item.groupTreeBranch.setBackgroundColor(lineCol)
                    item.groupTreeLineTop.visibility = if (node.groupLinkPos == GroupTreePos.MIDDLE || node.groupLinkPos == GroupTreePos.BOTTOM) {
                        View.VISIBLE
                    } else View.INVISIBLE
                    item.groupTreeLineBot.visibility = if (node.groupLinkPos == GroupTreePos.TOP || node.groupLinkPos == GroupTreePos.MIDDLE) {
                        View.VISIBLE
                    } else View.INVISIBLE
                    item.groupTreeBranch.visibility = View.VISIBLE
                    item.layerSubText.visibility = View.VISIBLE
                    item.layerSubText.text = "Group • ${node.visualGroupName ?: "Group"}"
                    item.layerSubText.setTextColor(ThemeManager.accentBlue(dark))
                }
            }

            item.layerName.text = when (layer) {
                is TextLayer -> layer.text.replace("\n", " ").ifBlank { "Text" }
                else -> layer.name
            }
            item.layerName.setTextColor(ThemeManager.textPrimary(dark))

            bg.setColor(if (isHighlighted) ThemeManager.accentSoftBg(dark) else ThemeManager.cardBg(dark))
            bg.setStroke(
                if (isHighlighted) dp(2).coerceAtLeast(2) else dp(1).coerceAtLeast(1),
                if (isHighlighted) ThemeManager.accentPrimary(dark) else ThemeManager.borderColor(dark)
            )

            item.layerPreview.clearColorFilter()
            item.layerPreview.setBackgroundColor(android.graphics.Color.parseColor("#64748B"))
            item.layerPreview.setPadding(dp(2), dp(2), dp(2), dp(2))
            bindLayerThumbnail(item, layer)
            item.layerPreview.alpha = if (node.effectivelyHidden) 0.45f else 1f

            item.dragHandle.setColorFilter(ThemeManager.iconInactive(dark))
            item.dragHandle.visibility = View.VISIBLE
            item.dragHandle.isClickable = false
            item.dragHandle.isFocusable = false
            item.dragHandle.setOnTouchListener(null)

            val showCheck = multiSelectMode && markToSelectEnabled
            item.layerCheck.visibility = if (showCheck) View.VISIBLE else View.GONE
            item.layerCheck.buttonTintList =
                android.content.res.ColorStateList.valueOf(ThemeManager.accentPrimary(dark))
            item.layerCheck.setOnCheckedChangeListener(null)
            item.layerCheck.isChecked = isChecked
            item.layerCheck.setOnCheckedChangeListener { _, checked ->
                if (!markToSelectEnabled) return@setOnCheckedChangeListener
                if (checked) checkedIds.add(layer.id) else checkedIds.remove(layer.id)
                val nowHighlighted = checked || layer.id == getSelectedId()
                bg.setColor(if (nowHighlighted) ThemeManager.accentSoftBg(dark) else ThemeManager.cardBg(dark))
                bg.setStroke(
                    if (nowHighlighted) dp(2).coerceAtLeast(2) else dp(1).coerceAtLeast(1),
                    if (nowHighlighted) ThemeManager.accentPrimary(dark) else ThemeManager.borderColor(dark)
                )
                syncMultiSelectUi()
                onMultiSelectChanged(LinkedHashSet(checkedIds))
            }

            val rowActionVis = if (showCheck) View.GONE else View.VISIBLE
            item.btnLayerHide.visibility = rowActionVis
            item.btnLayerLock.visibility = rowActionVis
            item.btnLayerMenu.visibility = rowActionVis
            item.btnLayerDelete.visibility = rowActionVis

            item.btnLayerHide.setColorFilter(ThemeManager.iconInactive(dark))
            item.btnLayerLock.setColorFilter(
                if (layer.locked || node.effectivelyLocked) ThemeManager.accentPrimary(dark) else ThemeManager.iconInactive(dark)
            )
            item.btnLayerMenu.setColorFilter(ThemeManager.textSecondary(dark))
            item.btnLayerDelete.setColorFilter(ThemeManager.dangerColor(dark))
            item.btnLayerHide.alpha = if (layer.hidden) 0.35f else if (node.effectivelyHidden) 0.55f else 1f
            item.btnLayerLock.alpha = if (layer.locked) 1f else 0.4f

            item.root.setOnClickListener(null)
            item.root.setOnLongClickListener(null)
            item.root.setOnTouchListener(null)
            item.root.isLongClickable = false

            item.btnLayerHide.setOnClickListener {
                onMutateProject { p ->
                    p.copy(layers = p.layers.map {
                        if (it.id == layer.id) it.copyBase(hidden = !it.hidden) else it
                    })
                }
            }

            item.btnLayerLock.setOnClickListener {
                val willLock = !layer.locked
                onMutateProject { p ->
                    p.copy(layers = p.layers.map {
                        if (it.id == layer.id) it.copyBase(locked = !it.locked) else it
                    })
                }
                if (willLock && getSelectedId() == layer.id) {
                    onSelectLayer(null)
                }
            }

            item.btnLayerMenu.setOnClickListener { anchor ->
                val hasFolders = project.layerGroups.any { it.kind == LayerContainerKind.FOLDER }
                val menuItems = buildList {
                    if (node.visualGroupId != null) {
                        add(CompactDropdown.ActionItem("ungroup_inline", "Ungroup \"${node.visualGroupName ?: "Group"}\""))
                        add(CompactDropdown.ActionItem("select_inline_group", "Select Linked Group"))
                    }
                    if (hasFolders) {
                        add(CompactDropdown.ActionItem("move_folder", "Move to Folder..."))
                    }
                    if (layer.groupId != null) {
                        add(CompactDropdown.ActionItem("extract", "Extract to Root"))
                    }
                    add(CompactDropdown.ActionItem("new_folder", "New Folder with Layer"))
                    add(CompactDropdown.ActionItem("duplicate", "Duplicate"))
                    add(CompactDropdown.ActionItem("front", "Bring to Front"))
                    add(CompactDropdown.ActionItem("back", "Send to Back"))
                }
                CompactDropdown.showActionMenu(
                    context = context,
                    anchor = anchor,
                    items = menuItems,
                    align = CompactDropdown.PopupAlign.END
                ) { picked, _ ->
                    when (picked.id) {
                        "ungroup_inline" -> {
                            node.visualGroupId?.let { gid ->
                                onMutateProject { p -> MultiSelectAndArtboardMath.ungroupFolder(p, gid) }
                            }
                        }
                        "select_inline_group" -> {
                            node.visualGroupId?.let { gid -> onSelectLayerGroup(gid) }
                        }
                        "move_folder" -> {
                            showTargetFolderPicker(
                                anchor = anchor,
                                title = "Move Layer to Folder...",
                                excludeGroupIds = emptySet(),
                                includeRoot = layer.groupId != null
                            ) { targetGroup ->
                                onMutateProject { p ->
                                    MultiSelectAndArtboardMath.moveLayersToGroup(p, setOf(layer.id), targetGroup)
                                }
                            }
                        }
                        "extract" -> {
                            onMutateProject { p ->
                                MultiSelectAndArtboardMath.moveLayersToGroup(p, setOf(layer.id), null)
                            }
                        }
                        "new_folder" -> {
                            showNamePromptDialog(
                                title = "New Folder",
                                initialValue = "Folder ${getProject().layerGroups.count { it.kind == LayerContainerKind.FOLDER } + 1}",
                                hint = "Folder name"
                            ) { name, _ ->
                                val grpId = "fld_${System.currentTimeMillis()}_${copySeq.incrementAndGet()}"
                                onMutateProject { p ->
                                    MultiSelectAndArtboardMath.groupLayers(p, setOf(layer.id), grpId, name, kind = LayerContainerKind.FOLDER)
                                }
                            }
                        }
                        "duplicate" -> {
                            val cloneId = "copy_${System.currentTimeMillis()}_${copySeq.incrementAndGet()}"
                            onMutateProject { p ->
                                val ws = MultiSelectAndArtboardMath.computeWorkspaceBounds(p)
                                val clone = LayerCopyHelper.duplicateAsUnlocked(
                                    source = layer,
                                    newId = cloneId,
                                    offsetX = 32f,
                                    offsetY = 32f,
                                    maxCenterX = ws.right,
                                    maxCenterY = ws.bottom
                                )
                                p.copy(layers = p.layers + clone)
                            }
                            onSelectLayer(cloneId)
                        }
                        "front" -> {
                            onMutateProject { p ->
                                val t = p.layers.firstOrNull { it.id == layer.id } ?: return@onMutateProject p
                                p.copy(layers = p.layers.filterNot { it.id == layer.id } + t)
                            }
                        }
                        "back" -> {
                            onMutateProject { p ->
                                val t = p.layers.firstOrNull { it.id == layer.id } ?: return@onMutateProject p
                                p.copy(layers = listOf(t) + p.layers.filterNot { it.id == layer.id })
                            }
                        }
                    }
                }
            }

            item.btnLayerDelete.setOnClickListener {
                onMutateProject { p ->
                    MultiSelectAndArtboardMath.pruneEmptyFolders(
                        p.copy(layers = p.layers.filterNot { it.id == layer.id })
                    )
                }
                if (selectedId == layer.id) onSelectLayer(null)
            }
        }
    }
}
