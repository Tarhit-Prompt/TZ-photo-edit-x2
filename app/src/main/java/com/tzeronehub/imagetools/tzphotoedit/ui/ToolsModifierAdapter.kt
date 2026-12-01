package com.tzeronehub.imagetools.tzphotoedit.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.tzeronehub.imagetools.tzphotoedit.R
import com.tzeronehub.imagetools.tzphotoedit.model.ToolArea
import com.tzeronehub.imagetools.tzphotoedit.model.ToolEntry
import com.tzeronehub.imagetools.tzphotoedit.model.ToolsModifierStore
import java.util.Collections
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

class ToolsModifierAdapter(
    private val context: Context,
    private val onToolsUpdated: () -> Unit
) : RecyclerView.Adapter<ToolsModifierAdapter.ToolRowVH>() {

    private var area: ToolArea = ToolArea.TEXT_SELECTED
    private val items = mutableListOf<ToolEntry>()
    private var darkTheme: Boolean = ThemeManager.isDark(context)
    private var itemTouchHelper: ItemTouchHelper? = null
    private var reorderTouchHelper: SmoothReorderTouchHelper? = null

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).roundToInt()

    fun setDarkTheme(dark: Boolean) {
        if (darkTheme == dark) return
        darkTheme = dark
        notifyDataSetChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun submitArea(newArea: ToolArea, tools: List<ToolEntry>) {
        area = newArea
        items.clear()
        items.addAll(tools)
        notifyDataSetChanged()
    }

    fun attachToRecyclerView(recyclerView: RecyclerView) {
        recyclerView.clipChildren = true
        recyclerView.clipToPadding = true
        (recyclerView.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        val helper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            private var dragDirty = false
            private var attachedRv: RecyclerView? = recyclerView

            override fun isLongPressDragEnabled(): Boolean = false
            override fun isItemViewSwipeEnabled(): Boolean = false

            override fun getMovementFlags(
                rv: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ): Int {
                val pos = viewHolder.bindingAdapterPosition
                val entry = items.getOrNull(pos)
                if (entry == null || entry.locked) {
                    return makeMovementFlags(0, 0)
                }
                return makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)
            }

            override fun onMove(
                rv: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from !in items.indices || to !in items.indices || from == to) return false
                if (items[from].locked || items[to].locked) return false
                val minUnlocked = if (area == ToolArea.TEXT_SELECTED) {
                    ToolsModifierStore.LOCKED_TEXT_SELECTED_IDS.size
                } else 0
                if (from < minUnlocked || to < minUnlocked) return false

                if (from < to) {
                    for (i in from until to) {
                        Collections.swap(items, i, i + 1)
                    }
                } else {
                    for (i in from downTo to + 1) {
                        Collections.swap(items, i, i - 1)
                    }
                }
                dragDirty = true
                notifyItemMoved(from, to)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun onChildDraw(
                c: android.graphics.Canvas,
                rv: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                dX: Float,
                dY: Float,
                actionState: Int,
                isCurrentlyActive: Boolean
            ) {
                val itemView = viewHolder.itemView
                val minUnlocked = if (area == ToolArea.TEXT_SELECTED) {
                    ToolsModifierStore.LOCKED_TEXT_SELECTED_IDS.size
                } else 0
                val lockedBoundaryHolder = if (minUnlocked > 0) {
                    rv.findViewHolderForAdapterPosition(minUnlocked - 1)
                } else null
                val firstMovableHolder = rv.findViewHolderForAdapterPosition(minUnlocked)
                val topBound = when {
                    lockedBoundaryHolder != null -> max(
                        rv.paddingTop.toFloat(),
                        lockedBoundaryHolder.itemView.bottom.toFloat()
                    )
                    firstMovableHolder != null -> max(
                        rv.paddingTop.toFloat(),
                        firstMovableHolder.itemView.top.toFloat()
                    )
                    else -> rv.paddingTop.toFloat()
                }
                val bottomBound = (rv.height - rv.paddingBottom).toFloat()
                val clampedDy = SmoothReorderTouchHelper.computeClampedDragDy(
                    itemTop = itemView.top,
                    itemBottom = itemView.bottom,
                    requestedDy = dY,
                    topBound = topBound,
                    bottomBound = bottomBound
                )
                super.onChildDraw(c, rv, viewHolder, 0f, clampedDy, actionState, isCurrentlyActive)
            }

            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                    val v = viewHolder.itemView
                    v.animate().cancel()
                    v.elevation = dp(4).toFloat()
                    v.background = GradientDrawable().apply {
                        setColor(ThemeManager.accentSoftBg(darkTheme))
                        cornerRadius = dp(10).toFloat()
                        setStroke(dp(2), ThemeManager.accentPrimary(darkTheme))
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

            override fun clearView(rv: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(rv, viewHolder)
                attachedRv?.parent?.requestDisallowInterceptTouchEvent(false)
                val v = viewHolder.itemView
                v.animate().cancel()
                v.scaleX = 1f
                v.scaleY = 1f
                v.translationX = 0f
                v.translationY = 0f
                v.translationZ = 0f
                v.elevation = 0f
                v.alpha = 1f
                val pos = viewHolder.bindingAdapterPosition
                val entry = items.getOrNull(pos)
                v.background = rowBackground(entry?.locked == true)
                if (dragDirty) {
                    dragDirty = false
                    ToolsModifierStore.setAreaTools(context, area, items.toList())
                    onToolsUpdated()
                }
            }
        })
        itemTouchHelper = helper
        helper.attachToRecyclerView(recyclerView)

        reorderTouchHelper?.detach()
        reorderTouchHelper = SmoothReorderTouchHelper(
            context = context,
            recyclerView = recyclerView,
            itemTouchHelper = helper,
            holdDelayMs = 300L,
            canDrag = { vh ->
                val pos = vh.bindingAdapterPosition
                val entry = items.getOrNull(pos)
                entry != null && !entry.locked
            },
            getDragHandleView = { vh -> (vh as? ToolRowVH)?.ivHandle },
            isTouchOnExcludedChild = { vh, e ->
                val tvh = vh as? ToolRowVH ?: return@SmoothReorderTouchHelper false
                SmoothReorderTouchHelper.isPointInsideDescendant(tvh.row, tvh.swToggle, e.x, e.y)
            }
        ).also { it.attach() }
    }

    private fun rowBackground(locked: Boolean): GradientDrawable {
        return GradientDrawable().apply {
            setColor(
                if (locked) ThemeManager.panelSecondaryBg(darkTheme)
                else ThemeManager.cardElevatedBg(darkTheme)
            )
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), ThemeManager.borderColor(darkTheme))
        }
    }

    override fun getItemCount(): Int = items.size

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ToolRowVH {
        val row = LinearLayout(parent.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(9), dp(12), dp(9))
            layoutParams = RecyclerView.LayoutParams(
                RecyclerView.LayoutParams.MATCH_PARENT,
                RecyclerView.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
        }

        val ivHandle = ImageView(parent.context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                marginEnd = dp(10)
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }

        val textCol = LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        val tvTitle = TextView(parent.context).apply {
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
        }
        val tvSub = TextView(parent.context).apply {
            textSize = 11f
            isSingleLine = true
        }
        textCol.addView(tvTitle)
        textCol.addView(tvSub)

        val swToggle = TzStretchSwitch(parent.context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        row.addView(ivHandle)
        row.addView(textCol)
        row.addView(swToggle)

        return ToolRowVH(row, ivHandle, tvTitle, tvSub, swToggle)
    }

    override fun onBindViewHolder(holder: ToolRowVH, position: Int) {
        val entry = items[position]
        val d = darkTheme
        val locked = entry.locked

        holder.row.animate().cancel()
        holder.row.translationX = 0f
        holder.row.translationY = 0f
        holder.row.translationZ = 0f
        holder.row.elevation = 0f
        holder.row.scaleX = 1f
        holder.row.scaleY = 1f
        holder.row.alpha = 1f
        holder.row.background = rowBackground(locked)
        holder.ivHandle.setImageResource(if (locked) R.drawable.ic_lock else R.drawable.ic_drag_handle)
        holder.ivHandle.setColorFilter(
            if (locked) ThemeManager.accentPrimary(d) else ThemeManager.textSecondary(d)
        )

        holder.tvTitle.text = formatDisplayTitle(entry.label)
        holder.tvTitle.setTextColor(ThemeManager.textPrimary(d))
        val targetName = when (area) {
            ToolArea.FOOTER -> "bottom footer"
            ToolArea.MAIN_TOOLS -> "main canvas HUD"
            else -> "toolbar"
        }
        holder.tvSub.text = when {
            locked -> "Locked at top left (always visible)"
            entry.visible -> "Visible in $targetName"
            else -> "Hidden from $targetName"
        }
        holder.tvSub.setTextColor(ThemeManager.textSecondary(d))

        holder.swToggle.applyTheme(d)
        holder.swToggle.onCheckedChangeListener = null
        if (locked) {
            holder.swToggle.isEnabled = false
            holder.swToggle.alpha = 0.48f
            holder.swToggle.setCheckedSilently(true)
        } else {
            holder.swToggle.isEnabled = true
            holder.swToggle.alpha = 1f
            holder.swToggle.setCheckedSilently(entry.visible)
            holder.swToggle.onCheckedChangeListener = { _, checked ->
                val curPos = holder.bindingAdapterPosition
                if (curPos in items.indices) {
                    val cur = items[curPos]
                    if (!cur.locked) {
                        if (area == ToolArea.FOOTER && !checked && items.count { it.visible } <= 1) {
                            holder.swToggle.setCheckedSilently(true)
                            android.widget.Toast.makeText(
                                context,
                                "Keep at least one footer tab visible",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            val updatedEntry = cur.copy(visible = checked)
                            items[curPos] = updatedEntry
                            holder.tvSub.text = if (checked) "Visible in $targetName" else "Hidden from $targetName"
                            ToolsModifierStore.setToolVisibility(context, area, cur.id, checked)
                            onToolsUpdated()
                        }
                    }
                }
            }
        }
    }

    private fun formatDisplayTitle(raw: String): String {
        return raw.split(" ").joinToString(" ") { part ->
            when {
                part == "+ text" -> "+ Text"
                part.equals("bg", ignoreCase = true) -> "BG"
                part.equals("3d", ignoreCase = true) -> "3D"
                else -> part.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.getDefault()) else ch.toString()
                }
            }
        }
    }

    class ToolRowVH(
        val row: LinearLayout,
        val ivHandle: ImageView,
        val tvTitle: TextView,
        val tvSub: TextView,
        val swToggle: TzStretchSwitch
    ) : RecyclerView.ViewHolder(row)
}
