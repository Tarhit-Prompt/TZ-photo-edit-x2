package com.tzeronehub.imagetools.tzphotoedit.ui.dialogs

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath.FigmaLayoutCategory
import com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath.FigmaLayoutPreset
import com.tzeronehub.imagetools.tzphotoedit.ui.ThemeManager
import kotlin.math.roundToInt

/**
 * Advanced Figma-style Layout & Frame Preset system supporting phones, tablets,
 * desktop/PC screens, social/app frames, and multi-frame responsive layout packs.
 */
internal object LayoutPresetDialog {

    fun show(
        context: Context,
        onAddFrames: (List<MultiSelectAndArtboardMath.FrameSpec>) -> Unit,
        onResizeCurrentArtboard: (MultiSelectAndArtboardMath.FrameSpec) -> Unit
    ) {
        val dark = ThemeManager.isDark(context)
        fun dp(v: Int) = (v * context.resources.displayMetrics.density).roundToInt()

        val categories = FigmaLayoutCategory.entries
        var activeCategory = FigmaLayoutCategory.PHONE
        var selectedPreset: FigmaLayoutPreset =
            MultiSelectAndArtboardMath.figmaLayoutPresets.first { it.category == activeCategory }

        val catRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(6))
        }
        val catScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(catRow)
        }

        val listCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(4))
        }
        val listScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            addView(listCol)
        }

        val catViews = LinkedHashMap<FigmaLayoutCategory, TextView>()
        var btnResizeRef: TextView? = null
        var btnAddRef: TextView? = null

        fun updateFooterButtons() {
            val isSingle = selectedPreset.frames.size == 1
            btnResizeRef?.apply {
                isEnabled = isSingle
                alpha = if (isSingle) 1f else 0.35f
            }
            btnAddRef?.text = if (selectedPreset.frames.size > 1) {
                "ADD ${selectedPreset.frames.size} FRAMES"
            } else {
                "ADD FRAME"
            }
        }

        fun rebuildPresetList() {
            listCol.removeAllViews()
            val items = MultiSelectAndArtboardMath.figmaLayoutPresets.filter { it.category == activeCategory }
            if (items.none { it.id == selectedPreset.id } && items.isNotEmpty()) {
                selectedPreset = items.first()
            }
            val activeStroke = ThemeManager.accentPrimary(dark)
            val activeBg = ThemeManager.accentSoftBg(dark)
            val inactiveBg = ThemeManager.cardElevatedBg(dark)
            val inactiveBorder = ThemeManager.borderColor(dark)

            for (preset in items) {
                val isSel = preset.id == selectedPreset.id
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8) }
                    background = GradientDrawable().apply {
                        setColor(if (isSel) activeBg else inactiveBg)
                        cornerRadius = dp(10).toFloat()
                        setStroke(dp(if (isSel) 2 else 1), if (isSel) activeStroke else inactiveBorder)
                    }
                }

                // Aspect ratio wireframe preview uniformly scaled to fit multi-frame packs without clipping
                val previewWrap = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    clipChildren = false
                    clipToPadding = false
                    layoutParams = LinearLayout.LayoutParams(dp(56), dp(42)).apply {
                        marginEnd = dp(12)
                    }
                }
                val previewSpecs = preset.frames.take(3)
                val previewBoxes = MultiSelectAndArtboardMath.computeLayoutPreviewBoxes(
                    frames = previewSpecs,
                    maxTotalWidthDp = 46f,
                    maxTotalHeightDp = 34f,
                    gapDp = 3f,
                    minSideDp = 5f
                )
                for ((idx, box) in previewBoxes.withIndex()) {
                    val pw = dp(box.widthDp.roundToInt()).coerceAtLeast(dp(5))
                    val ph = dp(box.heightDp.roundToInt()).coerceAtLeast(dp(5))
                    previewWrap.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(pw, ph).apply {
                            if (idx > 0) marginStart = dp(3)
                        }
                        background = GradientDrawable().apply {
                            setColor(if (dark) Color.parseColor("#2A2A32") else Color.WHITE)
                            cornerRadius = dp(3).toFloat()
                            setStroke(dp(1), if (isSel) activeStroke else Color.parseColor("#94A3B8"))
                        }
                    })
                }
                row.addView(previewWrap)

                val textCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    addView(TextView(context).apply {
                        text = preset.title
                        textSize = 13.5f
                        typeface = Typeface.DEFAULT_BOLD
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(ThemeManager.textPrimary(dark))
                    })
                    addView(TextView(context).apply {
                        text = preset.subtitle
                        textSize = 11.5f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(ThemeManager.textSecondary(dark))
                        setPadding(0, dp(2), 0, 0)
                    })
                }
                row.addView(textCol)

                row.addView(TextView(context).apply {
                    text = if (preset.frames.size > 1) "${preset.frames.size}x" else "Frame"
                    textSize = 10.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (isSel) activeStroke else ThemeManager.textSecondary(dark))
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    background = ThemeManager.pillDrawable(context, dark, active = isSel, radiusDp = 8)
                })

                row.setOnClickListener {
                    selectedPreset = preset
                    rebuildPresetList()
                    updateFooterButtons()
                }
                listCol.addView(row)
            }
            updateFooterButtons()
        }

        fun updateCatTabs() {
            for ((cat, tv) in catViews) {
                val active = cat == activeCategory
                tv.background = ThemeManager.pillDrawable(context, dark, active = active, radiusDp = 10)
                tv.setTextColor(
                    if (active) ThemeManager.textPrimary(dark) else ThemeManager.textSecondary(dark)
                )
            }
        }

        for (cat in categories) {
            val tab = TextView(context).apply {
                text = cat.label
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
                setPadding(dp(12), dp(7), dp(12), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener {
                    activeCategory = cat
                    updateCatTabs()
                    rebuildPresetList()
                }
            }
            catViews[cat] = tab
            catRow.addView(tab)
        }
        updateCatTabs()

        val dm = context.resources.displayMetrics
        val dialogHeight = (dm.heightPixels * 0.70f).roundToInt().coerceIn(dp(360), dp(620))

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = "Layout Frames",
            subtitle = "Devices, Desktop, Social & Multi-Frame Packs",
            fixedHeight = dialogHeight,
            maxWidthDp = 392,
            scrollableFixedBody = false,
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", ThemeManager.textSecondary(dark), alignLeft = true) { d ->
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction("RESIZE CURRENT", ThemeManager.accentBlue(dark)) { d ->
                    if (selectedPreset.frames.size == 1) {
                        val f = selectedPreset.frames.first()
                        d.dismiss()
                        onResizeCurrentArtboard(f)
                    }
                },
                ThemeManager.PopupFooterAction("ADD FRAME", ThemeManager.accentPrimary(dark)) { d ->
                    val frames = selectedPreset.frames
                    d.dismiss()
                    onAddFrames(frames)
                }
            )
        ) { body, _ ->
            body.addView(catScroll)
            body.addView(listScroll)
        }

        // Capture footer buttons to toggle Resize availability dynamically
        val footer = scaffold.footerRow
        var rightIdx = 0
        for (i in 0 until footer.childCount) {
            val child = footer.getChildAt(i)
            if (child is TextView) {
                if (child.text == "RESIZE CURRENT") btnResizeRef = child
                if (child.text == "ADD FRAME") btnAddRef = child
                rightIdx++
            }
        }

        rebuildPresetList()
        scaffold.dialog.show()
    }
}
