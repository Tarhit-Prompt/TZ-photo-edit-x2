package com.tzeronehub.imagetools.tzphotoedit.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tzeronehub.imagetools.tzphotoedit.R
import com.tzeronehub.imagetools.tzphotoedit.engine.GridGuideMath
import com.tzeronehub.imagetools.tzphotoedit.model.AppSettingsData
import com.tzeronehub.imagetools.tzphotoedit.model.AppSettingsStore
import com.tzeronehub.imagetools.tzphotoedit.model.AppStorageManager
import com.tzeronehub.imagetools.tzphotoedit.model.GridState
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.model.SettingsBackupCodec
import com.tzeronehub.imagetools.tzphotoedit.model.ToolArea
import com.tzeronehub.imagetools.tzphotoedit.model.ToolsModifierStore
import kotlin.math.roundToInt

object SettingsDialogController {

    data class HostCallbacks(
        val getProject: () -> ProjectState,
        val onApplyTheme: () -> Unit,
        val onSettingsChanged: (AppSettingsData) -> Unit,
        val onUpdateGrid: (GridState, pushToHistory: Boolean) -> Unit,
        val onToolsModifierChanged: () -> Unit,
        val onOpenGridSnapSetup: () -> Unit,
        val onFitCanvasZoom: () -> Unit,
        val onOpenAutoSaveHistory: () -> Unit,
        val onRequestStorageFolder: () -> Unit,
        val onRequestExportJson: (suggestedName: String, content: String) -> Unit,
        val onRequestImportJson: ((String) -> Unit) -> Unit,
        val onResetAllConfirmed: () -> Unit
    )

    private enum class SettingsTab(val title: String) {
        APPEARANCE("Appearance"),
        TOOLS_MODIFIER("Tools Modifier"),
        GRID_SNAP("Grid & Snap"),
        ADVANCED("Advanced Tools"),
        BACKUP("Backup & Reset")
    }

    private enum class ToolCategory(val title: String) {
        FOOTER("Footer"),
        MAIN_TOOLS("Main Tools"),
        TEXT("Text"),
        IMAGE("Image"),
        SHAPES("Shapes"),
        BACKGROUND("Background"),
        EFFECTS("Effects")
    }

    fun show(context: Context, callbacks: HostCallbacks) {
        (context as? Activity)?.let { act ->
            if (act.isFinishing || act.isDestroyed) return
        }
        val initialDark = ThemeManager.isDark(context)
        val dm = context.resources.displayMetrics
        fun dp(v: Int): Int = (v * dm.density).roundToInt()

        val fixedDialogHeight = ThemeManager.standardPopupDialogHeight(context)
        val cornerRad = dp(14).toFloat()

        val rootCard = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(ThemeManager.cardBg(initialDark))
                cornerRadius = cornerRad
                if (initialDark) setStroke(dp(1), ThemeManager.dividerColor(true))
            }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    if (view.width > 0 && view.height > 0) {
                        outline.setRoundRect(0, 0, view.width, view.height, cornerRad)
                    }
                }
            }
        }

        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rootCard.addView(outer)

        val tvHeaderTitle = TextView(context).apply {
            text = "Settings"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(13), dp(16), dp(4))
        }
        outer.addView(tvHeaderTitle)

        // Scrollable underline tab bar
        val tabScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(18))
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(dp(10), 0, dp(10), 0)
        }
        val tabRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabScroll.addView(tabRow)
        outer.addView(tabScroll)

        val tabBarDivider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        }
        outer.addView(tabBarDivider)

        val contentStack = FrameLayout(context).apply {
            clipChildren = true
            clipToPadding = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        outer.addView(contentStack)

        val footerDivider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        }
        outer.addView(footerDivider)

        val selectableBorderlessBg = TypedValue().also { tv ->
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        }.resourceId

        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(54)
            )
            setPadding(dp(16), 0, dp(16), 0)
        }
        footer.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        val btnDone = TextView(context).apply {
            text = "DONE"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), dp(8), dp(10), dp(8))
            if (selectableBorderlessBg != 0) setBackgroundResource(selectableBorderlessBg)
        }
        footer.addView(btnDone)
        outer.addView(footer)

        var activeTab = SettingsTab.APPEARANCE
        var tmCategory = ToolCategory.FOOTER
        var tmSubEmpty = false // false = Selected, true = Empty

        data class TabUi(
            val tab: SettingsTab,
            val wrap: LinearLayout,
            val tv: TextView,
            val indicator: View
        )
        val tabUis = mutableListOf<TabUi>()
        val pageViews = LinkedHashMap<SettingsTab, View>()
        val themeRefreshHooks = mutableListOf<(Boolean) -> Unit>()
        var syncControlsFromStateHook: (() -> Unit)? = null

        fun makeSectionLabel(textStr: String): TextView {
            return TextView(context).apply {
                text = textStr
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.08f
                setPadding(dp(2), dp(6), dp(2), dp(6))
            }.also { tv ->
                themeRefreshHooks.add { d -> tv.setTextColor(ThemeManager.textSecondary(d)) }
            }
        }

        fun makeSectionCard(): LinearLayout {
            return LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(4), dp(12), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }.also { card ->
                themeRefreshHooks.add { d ->
                    card.background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 12)
                }
            }
        }

        fun addSwitchRow(
            card: LinearLayout,
            titleText: String,
            descText: String,
            initialChecked: Boolean,
            addDivider: Boolean,
            onToggle: (Boolean) -> Unit
        ): TzStretchSwitch {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(10), dp(2), dp(10))
            }
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(12)
                }
            }
            val tvTitle = TextView(context).apply {
                text = titleText
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
            }
            val tvDesc = TextView(context).apply {
                text = descText
                textSize = 11f
                setPadding(0, dp(2), 0, 0)
            }
            col.addView(tvTitle)
            col.addView(tvDesc)

            val sw = TzStretchSwitch(context).apply {
                setCheckedSilently(initialChecked)
                onCheckedChangeListener = { _, checked -> onToggle(checked) }
            }
            row.setOnClickListener { sw.toggle() }
            row.addView(col)
            row.addView(sw)
            card.addView(row)

            val div = if (addDivider) {
                View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                }.also { card.addView(it) }
            } else null

            themeRefreshHooks.add { d ->
                tvTitle.setTextColor(ThemeManager.textPrimary(d))
                tvDesc.setTextColor(ThemeManager.textSecondary(d))
                sw.applyTheme(d)
                div?.setBackgroundColor(ThemeManager.dividerColor(d))
            }
            return sw
        }

        fun makeActionButton(
            label: String,
            isDanger: Boolean = false,
            bottomMarginDp: Int = 8,
            onClick: () -> Unit
        ): TextView {
            return TextView(context).apply {
                text = label
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(11), dp(14), dp(11))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(bottomMarginDp) }
                setOnClickListener { onClick() }
            }.also { tv ->
                themeRefreshHooks.add { d ->
                    tv.background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 10)
                    tv.setTextColor(if (isDanger) ThemeManager.dangerColor(d) else ThemeManager.textPrimary(d))
                }
            }
        }

        fun wrapInScrollPage(build: (LinearLayout) -> Unit): ScrollView {
            val sv = ScrollView(context).apply {
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            val inner = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(14))
            }
            build(inner)
            sv.addView(inner)
            return sv
        }

        // =========================================================================
        // TAB 1: APPEARANCE
        // =========================================================================
        data class ThemeBoxRefs(
            val mode: ThemeManager.ThemeMode,
            val card: LinearLayout,
            val swatchFrame: LinearLayout,
            val icon: ImageView,
            val title: TextView,
            val subtitle: TextView
        )
        val themeBoxes = mutableListOf<ThemeBoxRefs>()

        val pageAppearance = wrapInScrollPage { root ->
            root.addView(makeSectionLabel("APPEARANCE THEME"))
            val themeRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }

            fun buildThemeBox(
                mode: ThemeManager.ThemeMode,
                iconRes: Int,
                titleText: String,
                marginEndDp: Int
            ): ThemeBoxRefs {
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(8), dp(10), dp(8), dp(10))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (marginEndDp > 0) marginEnd = dp(marginEndDp)
                    }
                }
                val swatch = LinearLayout(context).apply {
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(42), dp(34)).apply {
                        bottomMargin = dp(6)
                    }
                }
                val iv = ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
                    setImageResource(iconRes)
                }
                swatch.addView(iv)
                val tvTitle = TextView(context).apply {
                    text = titleText
                    textSize = 12.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                }
                val tvSub = TextView(context).apply {
                    textSize = 10f
                    gravity = Gravity.CENTER
                    setPadding(0, dp(2), 0, 0)
                }
                card.addView(swatch)
                card.addView(tvTitle)
                card.addView(tvSub)
                themeRow.addView(card)
                return ThemeBoxRefs(mode, card, swatch, iv, tvTitle, tvSub)
            }

            themeBoxes.add(buildThemeBox(ThemeManager.ThemeMode.LIGHT, R.drawable.ic_brightness, "Light", 8))
            themeBoxes.add(buildThemeBox(ThemeManager.ThemeMode.DARK, R.drawable.ic_dark_mode, "Dark", 8))
            themeBoxes.add(buildThemeBox(ThemeManager.ThemeMode.SYSTEM, R.drawable.ic_theme_system, "System", 0))
            root.addView(themeRow)

            themeRefreshHooks.add { d ->
                val activeMode = ThemeManager.getThemeMode(context)
                val sysNight = ThemeManager.isSystemNight(context)
                val accent = ThemeManager.accentPrimary(d)
                val txtPri = ThemeManager.textPrimary(d)
                val txtSec = ThemeManager.textSecondary(d)
                for (box in themeBoxes) {
                    val isSel = box.mode == activeMode
                    box.card.background = ThemeManager.pillDrawable(context, d, active = isSel, radiusDp = 12)
                    box.title.setTextColor(if (isSel) accent else txtPri)
                    box.subtitle.text = when (box.mode) {
                        ThemeManager.ThemeMode.LIGHT -> if (isSel) "Active" else "Bright UI"
                        ThemeManager.ThemeMode.DARK -> if (isSel) "Active" else "Studio Dark"
                        ThemeManager.ThemeMode.SYSTEM -> if (sysNight) "Auto (Dark)" else "Auto (Light)"
                    }
                    box.subtitle.setTextColor(if (isSel) accent else txtSec)
                    val swatchBg = when (box.mode) {
                        ThemeManager.ThemeMode.LIGHT -> ThemeManager.cardBg(false)
                        ThemeManager.ThemeMode.DARK -> ThemeManager.tabsBarBg(true)
                        ThemeManager.ThemeMode.SYSTEM -> ThemeManager.panelSecondaryBg(sysNight)
                    }
                    val iconTint = when (box.mode) {
                        ThemeManager.ThemeMode.LIGHT -> ThemeManager.accentBlue(false)
                        ThemeManager.ThemeMode.DARK -> ThemeManager.accentBlue(true)
                        ThemeManager.ThemeMode.SYSTEM -> accent
                    }
                    box.swatchFrame.background = GradientDrawable().apply {
                        setColor(swatchBg)
                        cornerRadius = dp(8).toFloat()
                        setStroke(dp(1), if (isSel) accent else ThemeManager.borderColor(d))
                    }
                    box.icon.setColorFilter(iconTint)
                }
            }

        }
        pageViews[SettingsTab.APPEARANCE] = pageAppearance

        // =========================================================================
        // TAB 2: TOOLS MODIFIER
        // =========================================================================
        fun currentToolArea(): ToolArea = when (tmCategory) {
            ToolCategory.FOOTER -> ToolArea.FOOTER
            ToolCategory.MAIN_TOOLS -> ToolArea.MAIN_TOOLS
            ToolCategory.TEXT -> if (tmSubEmpty) ToolArea.TEXT_EMPTY else ToolArea.TEXT_SELECTED
            ToolCategory.IMAGE -> if (tmSubEmpty) ToolArea.IMAGE_EMPTY else ToolArea.IMAGE_SELECTED
            ToolCategory.SHAPES -> if (tmSubEmpty) ToolArea.SHAPES_EMPTY else ToolArea.SHAPES_SELECTED
            ToolCategory.BACKGROUND -> ToolArea.BACKGROUND
            ToolCategory.EFFECTS -> ToolArea.EFFECTS
        }

        val tmAdapter = ToolsModifierAdapter(context) {
            if (currentToolArea() == ToolArea.FOOTER) {
                val footerEntries = ToolsModifierStore.getTools(context, ToolArea.FOOTER).associateBy { it.id }
                val updated = AppSettingsStore.update(context) { s ->
                    s.copy(
                        footerShowTemplates = footerEntries["footer_themes"]?.visible ?: s.footerShowTemplates,
                        footerShowText = footerEntries["footer_text"]?.visible ?: s.footerShowText,
                        footerShowImage = footerEntries["footer_image"]?.visible ?: s.footerShowImage,
                        footerShowShapes = footerEntries["footer_shapes"]?.visible ?: s.footerShowShapes,
                        footerShowBg = footerEntries["footer_bg"]?.visible ?: s.footerShowBg,
                        footerShowEffectsTab = footerEntries["footer_effects"]?.visible ?: s.footerShowEffectsTab
                    )
                }
                callbacks.onSettingsChanged(updated)
            }
            callbacks.onToolsModifierChanged()
        }

        val pageToolsModifier = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }

        val catScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val catRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        catScroll.addView(catRow)
        val catBtns = mutableMapOf<ToolCategory, TextView>()
        val subRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val btnSubSelected = TextView(context)
        val btnSubEmpty = TextView(context)
        val tvDragHint = TextView(context).apply {
            text = "Hold (~0.3s) and drag any tool (or handle) directly to reorder."
            textSize = 11.5f
            setPadding(dp(2), dp(2), dp(2), dp(6))
        }

        fun refreshToolsModifierList() {
            val d = ThemeManager.isDark(context)
            for ((cat, tv) in catBtns) {
                val active = cat == tmCategory
                tv.background = ThemeManager.pillDrawable(context, d, active = active, radiusDp = 8)
                tv.setTextColor(ThemeManager.pillTextColor(d, active))
            }
            val showSub = tmCategory == ToolCategory.TEXT || tmCategory == ToolCategory.IMAGE || tmCategory == ToolCategory.SHAPES
            subRow.visibility = if (showSub) View.VISIBLE else View.GONE
            if (showSub) {
                btnSubSelected.background = ThemeManager.pillDrawable(context, d, active = !tmSubEmpty, radiusDp = 8)
                btnSubSelected.setTextColor(ThemeManager.pillTextColor(d, !tmSubEmpty))
                btnSubEmpty.background = ThemeManager.pillDrawable(context, d, active = tmSubEmpty, radiusDp = 8)
                btnSubEmpty.setTextColor(ThemeManager.pillTextColor(d, tmSubEmpty))
            }
            val area = currentToolArea()
            tmAdapter.setDarkTheme(d)
            tmAdapter.submitArea(area, ToolsModifierStore.getTools(context, area))
        }

        ToolCategory.values().forEachIndexed { idx, cat ->
            val tv = TextView(context).apply {
                text = cat.title
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(dp(12), dp(7), dp(12), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < ToolCategory.values().lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (tmCategory != cat) {
                        tmCategory = cat
                        refreshToolsModifierList()
                    }
                }
            }
            catBtns[cat] = tv
            catRow.addView(tv)
        }
        pageToolsModifier.addView(catScroll)

        fun setupSubPill(tv: TextView, label: String, emptyState: Boolean, endMarginDp: Int) {
            tv.apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(dp(8), dp(6), dp(8), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (endMarginDp > 0) marginEnd = dp(endMarginDp)
                }
                setOnClickListener {
                    if (tmSubEmpty != emptyState) {
                        tmSubEmpty = emptyState
                        refreshToolsModifierList()
                    }
                }
            }
        }
        setupSubPill(btnSubSelected, "Layer Selected", false, 6)
        setupSubPill(btnSubEmpty, "No Layer Selected", true, 0)
        subRow.addView(btnSubSelected)
        subRow.addView(btnSubEmpty)
        pageToolsModifier.addView(subRow)
        pageToolsModifier.addView(tvDragHint)

        val rvToolsPadV = dp(6)
        val toolsCardRadius = dp(12).toFloat()

        val rvTools = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = tmAdapter
            clipChildren = true
            clipToPadding = false
            setPadding(dp(8), rvToolsPadV, dp(8), rvToolsPadV)
            overScrollMode = View.OVER_SCROLL_NEVER
            (itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        tmAdapter.attachToRecyclerView(rvTools)

        val rvToolsCard = FrameLayout(context).apply {
            clipChildren = true
            clipToPadding = false
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    if (view.width > 0 && view.height > 0) {
                        outline.setRoundRect(0, 0, view.width, view.height, toolsCardRadius)
                    }
                }
            }
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { bottomMargin = dp(8) }
            addView(rvTools)
        }
        pageToolsModifier.addView(rvToolsCard)

        val btnResetOrder = makeActionButton("Reset to default order", isDanger = false, bottomMarginDp = 0) {
            val area = currentToolArea()
            com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.DialogUiHelpers.showConfirmDialog(
                context = context,
                title = "Confirmation :",
                message = "Are you sure you want to reset the tool order and visibility for ${area.displayTitle} to default?"
            ) {
                ToolsModifierStore.resetArea(context, area)
                if (area == ToolArea.FOOTER) {
                    val updated = AppSettingsStore.update(context) { s ->
                        s.copy(
                            footerShowTemplates = true,
                            footerShowText = true,
                            footerShowImage = true,
                            footerShowShapes = true,
                            footerShowBg = true,
                            footerShowEffectsTab = true
                        )
                    }
                    callbacks.onSettingsChanged(updated)
                }
                refreshToolsModifierList()
                callbacks.onToolsModifierChanged()
                Toast.makeText(context, "Restored default order for ${area.displayTitle}", Toast.LENGTH_SHORT).show()
            }
        }
        pageToolsModifier.addView(btnResetOrder)
        themeRefreshHooks.add { d ->
            tvDragHint.setTextColor(ThemeManager.textSecondary(d))
            rvToolsCard.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(d))
                cornerRadius = toolsCardRadius
            }
            rvToolsCard.foreground = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = toolsCardRadius
                setStroke(dp(1), ThemeManager.borderColor(d))
            }
            refreshToolsModifierList()
        }
        pageViews[SettingsTab.TOOLS_MODIFIER] = pageToolsModifier

        // =========================================================================
        // TAB 3: GRID & SNAP
        // =========================================================================
        lateinit var swAdvGrid: TzStretchSwitch
        lateinit var swGridOverlay: TzStretchSwitch
        lateinit var swSnapGuides: TzStretchSwitch
        lateinit var swArtboardSnap: TzStretchSwitch
        lateinit var swCustomGuides: TzStretchSwitch
        lateinit var gridColorSwatch: View
        lateinit var setGridSizeSlider: (Int) -> Unit
        lateinit var setGridOpacitySlider: (Int) -> Unit
        lateinit var setSnapStrengthSlider: (Int) -> Unit
        lateinit var setMagneticFieldSlider: (Int) -> Unit
        lateinit var syncGuidesCardUi: (GridState) -> Unit
        var syncingGridUi = false

        val pageGridSnap = wrapInScrollPage { root ->
            val curAppSettings = AppSettingsStore.get(context)
            val curGrid = callbacks.getProject().grid

            root.addView(makeSectionLabel("SNAP"))
            val snapCard = makeSectionCard()
            swSnapGuides = addSwitchRow(
                snapCard,
                "Snap",
                "Enable snapping for shapes, position, rotation & guides",
                curGrid.snap,
                addDivider = true
            ) { checked ->
                if (!syncingGridUi) {
                    val updated = AppSettingsStore.update(context) { it.copy(snapEnabled = checked) }
                    callbacks.onSettingsChanged(updated)
                    callbacks.onUpdateGrid(callbacks.getProject().grid.copy(snap = checked), false)
                }
            }
            swArtboardSnap = addSwitchRow(
                snapCard,
                "Artboard Snap",
                "Snap artboards and elements cleanly to artboard edges & guides",
                curGrid.artboardSnap,
                addDivider = false
            ) { checked ->
                if (!syncingGridUi) {
                    val updated = AppSettingsStore.update(context) { it.copy(artboardSnapEnabled = checked) }
                    callbacks.onSettingsChanged(updated)
                    callbacks.onUpdateGrid(callbacks.getProject().grid.copy(artboardSnap = checked), false)
                }
            }
            root.addView(snapCard)

            root.addView(makeSectionLabel("GRID OVERLAY & GUIDES"))
            val toggleCard = makeSectionCard()
            swAdvGrid = addSwitchRow(
                toggleCard,
                "Advanced Grid Tool",
                "Crisp half-pixel overlay grid & live snap lines",
                curAppSettings.advancedGridTool,
                addDivider = true
            ) { checked ->
                val updated = AppSettingsStore.update(context) { it.copy(advancedGridTool = checked) }
                callbacks.onSettingsChanged(updated)
            }
            swGridOverlay = addSwitchRow(
                toggleCard,
                "Grid Overlay",
                "Show canvas grid and quick toolbar",
                curGrid.enabled,
                addDivider = true
            ) { checked ->
                if (!syncingGridUi) {
                    callbacks.onUpdateGrid(callbacks.getProject().grid.copy(enabled = checked), false)
                }
            }
            swCustomGuides = addSwitchRow(
                toggleCard,
                "Custom Guide Lines",
                "Display draggable horizontal & vertical guides",
                curGrid.showGuides,
                addDivider = false
            ) { checked ->
                if (!syncingGridUi) {
                    callbacks.onUpdateGrid(callbacks.getProject().grid.copy(showGuides = checked), false)
                }
            }
            root.addView(toggleCard)

            root.addView(makeSectionLabel("GUIDES, COUNT & POSITION"))
            val guidesCard = makeSectionCard()
            var guideSelHoriz = true
            var guideSelIdx = 0

            val axisRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(8), dp(2), dp(8))
            }
            fun applyGuideUpdate(nextGrid: GridState, nh: Boolean, ni: Int) {
                guideSelHoriz = nh
                guideSelIdx = ni
                callbacks.onUpdateGrid(nextGrid, true)
                syncGuidesCardUi(nextGrid)
                syncingGridUi = true
                swGridOverlay.setCheckedSilently(nextGrid.enabled)
                swCustomGuides.setCheckedSilently(nextGrid.showGuides)
                syncingGridUi = false
            }
            fun makeGuideAxisChip(label: String, isDanger: Boolean = false, marginEndDp: Int = 4, onTap: () -> Unit): TextView {
                return TextView(context).apply {
                    text = label
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    setPadding(dp(4), dp(6), dp(4), dp(6))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(marginEndDp)
                    }
                    setOnClickListener { onTap() }
                }.also { tv ->
                    themeRefreshHooks.add { d ->
                        tv.background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 8)
                        tv.setTextColor(if (isDanger) ThemeManager.dangerColor(d) else ThemeManager.textPrimary(d))
                    }
                }
            }
            val btnAxisAddH = makeGuideAxisChip("+H") {
                val g = callbacks.getProject().grid
                val (ng, nh, ni) = GridGuideMath.applyAxisCount(g, true, g.hGuides.size + 1, true, g.hGuides.size)
                applyGuideUpdate(ng, nh, ni)
            }
            val btnAxisSubH = makeGuideAxisChip("-H") {
                val g = callbacks.getProject().grid
                if (g.hGuides.isEmpty()) return@makeGuideAxisChip
                val (ng, nh, ni) = GridGuideMath.applyAxisCount(g, true, g.hGuides.size - 1, guideSelHoriz, guideSelIdx)
                applyGuideUpdate(ng, nh, ni)
            }
            val btnAxisClearH = makeGuideAxisChip("×H", isDanger = true) {
                val g = callbacks.getProject().grid
                if (g.hGuides.isEmpty()) return@makeGuideAxisChip
                val (ng, nh, ni) = GridGuideMath.clearAxis(g, true, guideSelHoriz, guideSelIdx)
                applyGuideUpdate(ng, nh, ni)
            }
            val btnAxisAddV = makeGuideAxisChip("+V") {
                val g = callbacks.getProject().grid
                val (ng, nh, ni) = GridGuideMath.applyAxisCount(g, false, g.vGuides.size + 1, false, g.vGuides.size)
                applyGuideUpdate(ng, nh, ni)
            }
            val btnAxisSubV = makeGuideAxisChip("-V") {
                val g = callbacks.getProject().grid
                if (g.vGuides.isEmpty()) return@makeGuideAxisChip
                val (ng, nh, ni) = GridGuideMath.applyAxisCount(g, false, g.vGuides.size - 1, guideSelHoriz, guideSelIdx)
                applyGuideUpdate(ng, nh, ni)
            }
            val btnAxisClearV = makeGuideAxisChip("×V", isDanger = true, marginEndDp = 0) {
                val g = callbacks.getProject().grid
                if (g.vGuides.isEmpty()) return@makeGuideAxisChip
                val (ng, nh, ni) = GridGuideMath.clearAxis(g, false, guideSelHoriz, guideSelIdx)
                applyGuideUpdate(ng, nh, ni)
            }
            axisRow.addView(btnAxisAddH)
            axisRow.addView(btnAxisSubH)
            axisRow.addView(btnAxisClearH)
            axisRow.addView(btnAxisAddV)
            axisRow.addView(btnAxisSubV)
            axisRow.addView(btnAxisClearV)
            guidesCard.addView(axisRow)

            val axisDiv = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            }
            guidesCard.addView(axisDiv)
            themeRefreshHooks.add { d -> axisDiv.setBackgroundColor(ThemeManager.dividerColor(d)) }

            fun addCountBlock(label: String, isHorizontal: Boolean): (Int) -> Unit {
                val sliderCap = 50
                val box = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(2), dp(8), dp(2), dp(8))
                }
                val top = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val tvLbl = TextView(context).apply {
                    text = label
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val etCnt = EditText(context).apply {
                    inputType = InputType.TYPE_CLASS_NUMBER
                    textSize = 12.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                    layoutParams = LinearLayout.LayoutParams(dp(54), dp(28))
                }
                top.addView(tvLbl)
                top.addView(etCnt)

                val sbRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, 0)
                }
                val sb = SeekBar(context).apply {
                    max = sliderCap
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                fun commitCount(raw: Int, updateText: Boolean) {
                    val g = callbacks.getProject().grid
                    val c = raw.coerceIn(0, GridGuideMath.MAX_GUIDE_COUNT)
                    val (ng, nh, ni) = GridGuideMath.applyAxisCount(g, isHorizontal, c, guideSelHoriz, guideSelIdx)
                    syncingGridUi = true
                    sb.progress = c.coerceAtMost(sliderCap)
                    if (updateText && etCnt.text?.toString() != c.toString()) {
                        etCnt.setText(c.toString())
                        etCnt.setSelection(etCnt.text.length)
                    }
                    syncingGridUi = false
                    applyGuideUpdate(ng, nh, ni)
                }
                val btnM = TextView(context).apply {
                    text = "−"
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                    setOnClickListener {
                        val g = callbacks.getProject().grid
                        val cur = if (isHorizontal) g.hGuides.size else g.vGuides.size
                        commitCount(cur - 1, true)
                    }
                }
                val btnP = TextView(context).apply {
                    text = "+"
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                    setOnClickListener {
                        val g = callbacks.getProject().grid
                        val cur = if (isHorizontal) g.hGuides.size else g.vGuides.size
                        commitCount(cur + 1, true)
                    }
                }
                etCnt.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: Editable?) {
                        if (syncingGridUi) return
                        val parsed = s?.toString()?.trim()?.toIntOrNull() ?: return
                        val clamped = parsed.coerceIn(0, GridGuideMath.MAX_GUIDE_COUNT)
                        commitCount(clamped, updateText = (clamped != parsed))
                    }
                })
                sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser && !syncingGridUi) commitCount(p, true)
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) = Unit
                    override fun onStopTrackingTouch(s: SeekBar?) = Unit
                })
                sbRow.addView(btnM)
                sbRow.addView(sb)
                sbRow.addView(btnP)
                box.addView(top)
                box.addView(sbRow)
                guidesCard.addView(box)

                val div = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                }
                guidesCard.addView(div)

                themeRefreshHooks.add { d ->
                    tvLbl.setTextColor(ThemeManager.textPrimary(d))
                    etCnt.setTextColor(ThemeManager.textPrimary(d))
                    etCnt.background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 8)
                    btnM.setTextColor(ThemeManager.textPrimary(d))
                    btnM.background = ThemeManager.circleButtonDrawable(context, d)
                    ThemeManager.styleOutlineCircleView(btnM)
                    btnP.setTextColor(ThemeManager.textPrimary(d))
                    btnP.background = ThemeManager.circleButtonDrawable(context, d)
                    ThemeManager.styleOutlineCircleView(btnP)
                    ThemeManager.applySeekBarTheme(sb, d)
                    div.setBackgroundColor(ThemeManager.dividerColor(d))
                }

                return { actualCount: Int ->
                    val clamped = actualCount.coerceIn(0, GridGuideMath.MAX_GUIDE_COUNT)
                    sb.progress = clamped.coerceAtMost(sliderCap)
                    if (etCnt.text?.toString() != clamped.toString()) {
                        etCnt.setText(clamped.toString())
                    }
                }
            }

            val setHCountUi = addCountBlock("Horizontal Count", true)
            val setVCountUi = addCountBlock("Vertical Count", false)

            // Active Guide Pos block
            val posBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(2), dp(8), dp(2), dp(8))
            }
            val posTop = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val tvPosLbl = TextView(context).apply {
                text = "Pos"
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val btnPrevG = TextView(context).apply {
                text = "‹"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(24)).apply { marginEnd = dp(4) }
                setOnClickListener {
                    val g = callbacks.getProject().grid
                    val (nh, ni) = GridGuideMath.stepGuideSelection(g, guideSelHoriz, guideSelIdx, -1)
                    guideSelHoriz = nh
                    guideSelIdx = ni
                    syncGuidesCardUi(g)
                }
            }
            val btnNextG = TextView(context).apply {
                text = "›"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(24)).apply { marginEnd = dp(6) }
                setOnClickListener {
                    val g = callbacks.getProject().grid
                    val (nh, ni) = GridGuideMath.stepGuideSelection(g, guideSelHoriz, guideSelIdx, +1)
                    guideSelHoriz = nh
                    guideSelIdx = ni
                    syncGuidesCardUi(g)
                }
            }
            val tvPosPct = TextView(context).apply {
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
            }
            posTop.addView(tvPosLbl)
            posTop.addView(btnPrevG)
            posTop.addView(btnNextG)
            posTop.addView(tvPosPct)

            val posSbRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, 0)
            }
            val sbPos = SeekBar(context).apply {
                max = 98
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            fun applyPosPct(pct: Int) {
                val g = callbacks.getProject().grid
                val (nh, ni) = GridGuideMath.normalizeActiveGuide(g, guideSelHoriz, guideSelIdx)
                guideSelHoriz = nh
                guideSelIdx = ni
                val ng = GridGuideMath.updateGuidePositionPct(g, nh, ni, pct)
                if (ng !== g) {
                    applyGuideUpdate(ng, nh, ni)
                }
            }
            val btnPosM = TextView(context).apply {
                text = "−"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                setOnClickListener {
                    val pct = GridGuideMath.activeGuidePositionPct(callbacks.getProject().grid, guideSelHoriz, guideSelIdx)
                        ?: return@setOnClickListener
                    applyPosPct(pct - 1)
                }
            }
            val btnPosP = TextView(context).apply {
                text = "+"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                setOnClickListener {
                    val pct = GridGuideMath.activeGuidePositionPct(callbacks.getProject().grid, guideSelHoriz, guideSelIdx)
                        ?: return@setOnClickListener
                    applyPosPct(pct + 1)
                }
            }
            sbPos.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser && !syncingGridUi) applyPosPct(p + 1)
                }
                override fun onStartTrackingTouch(s: SeekBar?) = Unit
                override fun onStopTrackingTouch(s: SeekBar?) = Unit
            })
            posSbRow.addView(btnPosM)
            posSbRow.addView(sbPos)
            posSbRow.addView(btnPosP)
            posBox.addView(posTop)
            posBox.addView(posSbRow)
            guidesCard.addView(posBox)

            themeRefreshHooks.add { d ->
                tvPosLbl.setTextColor(ThemeManager.textPrimary(d))
                tvPosPct.setTextColor(ThemeManager.accentPrimary(d))
                btnPrevG.setTextColor(ThemeManager.textPrimary(d))
                btnPrevG.background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 6)
                btnNextG.setTextColor(ThemeManager.textPrimary(d))
                btnNextG.background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 6)
                btnPosM.setTextColor(ThemeManager.textPrimary(d))
                btnPosM.background = ThemeManager.circleButtonDrawable(context, d)
                ThemeManager.styleOutlineCircleView(btnPosM)
                btnPosP.setTextColor(ThemeManager.textPrimary(d))
                btnPosP.background = ThemeManager.circleButtonDrawable(context, d)
                ThemeManager.styleOutlineCircleView(btnPosP)
                ThemeManager.applySeekBarTheme(sbPos, d)
            }

            syncGuidesCardUi = { g ->
                val wasSync = syncingGridUi
                syncingGridUi = true
                val hCnt = g.hGuides.size
                val vCnt = g.vGuides.size
                btnAxisSubH.isEnabled = hCnt > 0
                btnAxisSubH.alpha = if (hCnt > 0) 1f else 0.45f
                btnAxisClearH.isEnabled = hCnt > 0
                btnAxisClearH.alpha = if (hCnt > 0) 1f else 0.45f
                btnAxisSubV.isEnabled = vCnt > 0
                btnAxisSubV.alpha = if (vCnt > 0) 1f else 0.45f
                btnAxisClearV.isEnabled = vCnt > 0
                btnAxisClearV.alpha = if (vCnt > 0) 1f else 0.45f

                setHCountUi(hCnt)
                setVCountUi(vCnt)

                val (nh, ni) = GridGuideMath.normalizeActiveGuide(g, guideSelHoriz, guideSelIdx)
                guideSelHoriz = nh
                guideSelIdx = ni
                val totalG = hCnt + vCnt
                btnPrevG.isEnabled = totalG > 1
                btnNextG.isEnabled = totalG > 1
                btnPrevG.alpha = if (totalG > 1) 1f else 0.4f
                btnNextG.alpha = if (totalG > 1) 1f else 0.4f

                val pct = GridGuideMath.activeGuidePositionPct(g, nh, ni)
                if (pct != null) {
                    val axisName = if (nh) "H#${ni + 1}" else "V#${ni + 1}"
                    tvPosLbl.text = "Pos ($axisName)"
                    tvPosPct.text = "$pct%"
                    sbPos.progress = pct - 1
                    sbPos.isEnabled = true
                    btnPosM.isEnabled = true
                    btnPosP.isEnabled = true
                    posSbRow.alpha = 1f
                } else {
                    tvPosLbl.text = "Pos"
                    tvPosPct.text = "No guide"
                    sbPos.progress = 49
                    sbPos.isEnabled = false
                    btnPosM.isEnabled = false
                    btnPosP.isEnabled = false
                    posSbRow.alpha = 0.45f
                }
                syncingGridUi = wasSync
            }
            syncGuidesCardUi(curGrid)
            root.addView(guidesCard)

            root.addView(makeSectionLabel("GRID APPEARANCE & MAGNETIC SNAP"))
            val tuneCard = makeSectionCard()

            // Grid color row
            val colorRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(10), dp(2), dp(10))
            }
            val colorTitleCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val tvColorTitle = TextView(context).apply {
                text = "Grid Color"
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
            }
            val tvColorDesc = TextView(context).apply {
                text = "Tap swatch to choose grid line tint"
                textSize = 11f
            }
            colorTitleCol.addView(tvColorTitle)
            colorTitleCol.addView(tvColorDesc)

            gridColorSwatch = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(26))
            }
            fun updateColorSwatch(color: Int, d: Boolean) {
                gridColorSwatch.background = GradientDrawable().apply {
                    setColor(color)
                    cornerRadius = dp(7).toFloat()
                    setStroke(dp(1), ThemeManager.borderColor(d))
                }
            }
            colorRow.addView(colorTitleCol)
            colorRow.addView(gridColorSwatch)
            tuneCard.addView(colorRow)

            val colorDiv = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            }
            tuneCard.addView(colorDiv)

            themeRefreshHooks.add { d ->
                tvColorTitle.setTextColor(ThemeManager.textPrimary(d))
                tvColorDesc.setTextColor(ThemeManager.textSecondary(d))
                colorDiv.setBackgroundColor(ThemeManager.dividerColor(d))
                updateColorSwatch(callbacks.getProject().grid.color, d)
            }

            colorRow.setOnClickListener {
                val prevGrid = callbacks.getProject().grid
                ColorAndGradientDialogs.showColorPickerDialog(
                    context = context,
                    initialColor = prevGrid.color,
                    project = callbacks.getProject(),
                    allowImportExport = false,
                    onLiveChange = { liveCol ->
                        updateColorSwatch(liveCol, ThemeManager.isDark(context))
                        callbacks.onUpdateGrid(callbacks.getProject().grid.copy(color = liveCol), false)
                    },
                    onCancel = {
                        updateColorSwatch(prevGrid.color, ThemeManager.isDark(context))
                        callbacks.onUpdateGrid(prevGrid, false)
                    },
                    isNested = true,
                    nestedMatchHeight = fixedDialogHeight
                ) { picked ->
                    updateColorSwatch(picked, ThemeManager.isDark(context))
                    AppSettingsStore.update(context) { it.copy(defaultGridColor = picked) }
                    callbacks.onUpdateGrid(callbacks.getProject().grid.copy(color = picked), false)
                }
            }

            fun addTuneSlider(
                label: String,
                minVal: Int,
                maxVal: Int,
                initialVal: Int,
                suffix: String,
                hasDivider: Boolean,
                onChanged: (Int) -> Unit
            ): (Int) -> Unit {
                val box = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(2), dp(8), dp(2), dp(8))
                }
                val top = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val tvLbl = TextView(context).apply {
                    text = label
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val tvVal = TextView(context).apply {
                    text = "${initialVal.coerceIn(minVal, maxVal)}$suffix"
                    textSize = 12.5f
                    typeface = Typeface.DEFAULT_BOLD
                }
                top.addView(tvLbl)
                top.addView(tvVal)
                box.addView(top)

                val sb = SeekBar(context).apply {
                    max = (maxVal - minVal).coerceAtLeast(1)
                    progress = (initialVal.coerceIn(minVal, maxVal) - minVal)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(4) }
                }
                sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        val v = minVal + p
                        tvVal.text = "$v$suffix"
                        if (fromUser && !syncingGridUi) {
                            onChanged(v)
                        }
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) = Unit
                    override fun onStopTrackingTouch(s: SeekBar?) = Unit
                })
                box.addView(sb)
                tuneCard.addView(box)

                val div = if (hasDivider) {
                    View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                    }.also { tuneCard.addView(it) }
                } else null

                themeRefreshHooks.add { d ->
                    tvLbl.setTextColor(ThemeManager.textPrimary(d))
                    tvVal.setTextColor(ThemeManager.accentPrimary(d))
                    ThemeManager.applySeekBarTheme(sb, d)
                    div?.setBackgroundColor(ThemeManager.dividerColor(d))
                }

                return { newVal: Int ->
                    val clamped = newVal.coerceIn(minVal, maxVal)
                    sb.progress = clamped - minVal
                    tvVal.text = "$clamped$suffix"
                }
            }

            setGridSizeSlider = addTuneSlider("Grid Size", 8, 400, curGrid.size, " px", true) { v ->
                AppSettingsStore.update(context) { it.copy(defaultGridSize = v) }
                callbacks.onUpdateGrid(callbacks.getProject().grid.copy(size = v), false)
            }
            setGridOpacitySlider = addTuneSlider("Grid Opacity", 5, 100, curGrid.opacity, "%", true) { v ->
                AppSettingsStore.update(context) { it.copy(defaultGridOpacity = v) }
                callbacks.onUpdateGrid(callbacks.getProject().grid.copy(opacity = v), false)
            }
            setSnapStrengthSlider = addTuneSlider("Snap Strength", 0, 100, curGrid.snapStrength, "%", true) { v ->
                AppSettingsStore.update(context) { it.copy(defaultSnapStrength = v) }
                callbacks.onUpdateGrid(callbacks.getProject().grid.copy(snapStrength = v), false)
            }
            setMagneticFieldSlider = addTuneSlider("Magnetic Field", 2, 60, curGrid.magneticField, " px", false) { v ->
                AppSettingsStore.update(context) { it.copy(defaultMagneticField = v) }
                callbacks.onUpdateGrid(callbacks.getProject().grid.copy(magneticField = v), false)
            }
            root.addView(tuneCard)

            val quickRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            val btnSetup = makeActionButton("Grid & Snap Setup", bottomMarginDp = 0) {
                // Handled below after dlg creation via reference
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            val btnFit = makeActionButton("Fit Canvas Zoom", bottomMarginDp = 0) {
                callbacks.onFitCanvasZoom()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            quickRow.addView(btnSetup)
            quickRow.addView(btnFit)
            root.addView(quickRow)

            // Store click tag so dialog reference can dismiss cleanly
            btnSetup.tag = "open_grid_setup"
        }
        pageViews[SettingsTab.GRID_SNAP] = pageGridSnap

        // =========================================================================
        // TAB 4: ADVANCED TOOLS
        // =========================================================================
        lateinit var swDragToSelect: TzStretchSwitch
        lateinit var swMarkToSelect: TzStretchSwitch
        lateinit var swHighContrastAnts: TzStretchSwitch
        lateinit var swConfirmDelete: TzStretchSwitch
        lateinit var btnStorageFolder: TextView
        lateinit var btnAutoSaveHistory: TextView

        val pageAdvanced = wrapInScrollPage { root ->
            val curAppSettings = AppSettingsStore.get(context)
            root.addView(makeSectionLabel("CANVAS SELECTION"))
            val selectionCard = makeSectionCard()
            swDragToSelect = addSwitchRow(
                selectionCard,
                "Drag-to-Select (Marquee)",
                "Drag on empty canvas space to draw a selection box around multiple items",
                curAppSettings.dragToSelectEnabled,
                addDivider = true
            ) { checked ->
                val updated = AppSettingsStore.update(context) { it.copy(dragToSelectEnabled = checked) }
                callbacks.onSettingsChanged(updated)
            }
            swMarkToSelect = addSwitchRow(
                selectionCard,
                "Mark to Select",
                "Show multi-select checkboxes and Select toggle inside the Layers panel",
                curAppSettings.markToSelectEnabled,
                addDivider = false
            ) { checked ->
                val updated = AppSettingsStore.update(context) { it.copy(markToSelectEnabled = checked) }
                callbacks.onSettingsChanged(updated)
            }
            root.addView(selectionCard)

            root.addView(makeSectionLabel("CUTOUT & LAYER SAFETY"))
            val safetyCard = makeSectionCard()
            swHighContrastAnts = addSwitchRow(
                safetyCard,
                "High-Contrast Cutout Marching Ants",
                "Highlight selection outlines sharply over busy images",
                curAppSettings.cutoutHighContrastAnts,
                addDivider = true
            ) { checked ->
                val updated = AppSettingsStore.update(context) { it.copy(cutoutHighContrastAnts = checked) }
                callbacks.onSettingsChanged(updated)
            }
            swConfirmDelete = addSwitchRow(
                safetyCard,
                "Confirm Before Deleting Layer",
                "Ask confirmation before deleting any canvas layer",
                curAppSettings.confirmBeforeDeleteLayer,
                addDivider = false
            ) { checked ->
                val updated = AppSettingsStore.update(context) { it.copy(confirmBeforeDeleteLayer = checked) }
                callbacks.onSettingsChanged(updated)
            }
            root.addView(safetyCard)

            root.addView(makeSectionLabel("STORAGE & HISTORY"))
            val hasFullAccess = AppStorageManager.hasDirectRootStorageAccess(context)
            btnStorageFolder = makeActionButton(
                if (hasFullAccess) "Storage Folder: TZ Photo Edit (Active)" else "Storage Folder: Grant Internal Storage Access"
            ) {
                callbacks.onRequestStorageFolder()
            }
            btnAutoSaveHistory = makeActionButton(context.getString(R.string.auto_save_history), bottomMarginDp = 0) {
                // Handled below to dismiss settings first
            }
            btnAutoSaveHistory.tag = "open_autosave_history"
            root.addView(btnStorageFolder)
            root.addView(btnAutoSaveHistory)
        }
        pageViews[SettingsTab.ADVANCED] = pageAdvanced

        // =========================================================================
        // TAB 5: BACKUP & RESET
        // =========================================================================
        val pageBackup = wrapInScrollPage { root ->
            root.addView(makeSectionLabel("SETTINGS BACKUP (JSON)"))
            val btnExport = makeActionButton("Export Settings JSON") {
                val payload = SettingsBackupCodec.exportFromApp(context, callbacks.getProject().grid)
                callbacks.onRequestExportJson("tz_settings_backup.json", payload)
            }
            val btnImport = makeActionButton("Import Settings JSON", bottomMarginDp = 14) {
                callbacks.onRequestImportJson { rawJson ->
                    val parsed = SettingsBackupCodec.parseAndValidateBackupJson(rawJson)
                    parsed.onSuccess { backup ->
                        ThemeManager.setThemeMode(context, backup.themeMode)
                        AppSettingsStore.replace(context, backup.appSettings)
                        ToolsModifierStore.importJson(context, ToolsModifierStore.encodeToJson(backup.toolsModifier))
                        callbacks.onUpdateGrid(backup.grid, true)
                        callbacks.onApplyTheme()
                        callbacks.onSettingsChanged(backup.appSettings)
                        callbacks.onToolsModifierChanged()
                        syncControlsFromStateHook?.invoke()
                        Toast.makeText(context, "Settings imported successfully", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(
                            context,
                            err.message ?: "Invalid settings backup file",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            root.addView(btnExport)
            root.addView(btnImport)

            root.addView(makeSectionLabel("RESET TO DEFAULTS"))
            val btnResetAll = makeActionButton("Reset All Settings", isDanger = true, bottomMarginDp = 0) {
                // Wired below with dialog theme refresh
            }
            btnResetAll.tag = "reset_all_settings"
            root.addView(btnResetAll)
        }
        pageViews[SettingsTab.BACKUP] = pageBackup

        // Mount tabs & pages
        for (tab in SettingsTab.values()) {
            val wrap = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(10), dp(10), dp(10), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(4) }
            }
            val tv = TextView(context).apply {
                text = tab.title
                textSize = 13f
                isSingleLine = true
                setPadding(dp(2), 0, dp(2), dp(8))
            }
            val indicator = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(3)
                )
            }
            wrap.addView(tv)
            wrap.addView(indicator)
            tabRow.addView(wrap)
            tabUis.add(TabUi(tab, wrap, tv, indicator))

            pageViews[tab]?.let { pv ->
                pv.visibility = if (tab == activeTab) View.VISIBLE else View.GONE
                contentStack.addView(pv)
            }
        }

        val popupW = ThemeManager.standardPopupWidth(context)
        val dlg = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(rootCard, ViewGroup.LayoutParams(popupW, fixedDialogHeight))
            setCanceledOnTouchOutside(true)
        }
        btnDone.setOnClickListener { dlg.dismiss() }

        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            setWindowAnimations(R.style.TzDialogWindowAnim)
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setGravity(Gravity.CENTER)
            setDimAmount(if (initialDark) 0.62f else 0.45f)
            setLayout(popupW, fixedDialogHeight)
        }
        dlg.show()

        fun refreshTabStrip(d: Boolean) {
            val accent = ThemeManager.accentPrimary(d)
            val txtSec = ThemeManager.textSecondary(d)
            for (item in tabUis) {
                val isSel = item.tab == activeTab
                item.tv.setTextColor(if (isSel) accent else txtSec)
                item.tv.typeface = if (isSel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                item.indicator.setBackgroundColor(if (isSel) accent else 0x00000000)
            }
        }

        fun refreshDialogTheme(d: Boolean) {
            dlg.window?.apply {
                setDimAmount(if (d) 0.62f else 0.45f)
                setLayout(ThemeManager.standardPopupWidth(context), fixedDialogHeight)
            }
            rootCard.background = GradientDrawable().apply {
                setColor(ThemeManager.cardBg(d))
                cornerRadius = cornerRad
                if (d) setStroke(dp(1), ThemeManager.dividerColor(true))
            }
            tvHeaderTitle.setBackgroundColor(ThemeManager.panelSecondaryBg(d))
            tvHeaderTitle.setTextColor(ThemeManager.textPrimary(d))
            tabScroll.setBackgroundColor(ThemeManager.panelSecondaryBg(d))
            tabBarDivider.setBackgroundColor(ThemeManager.dividerColor(d))
            footerDivider.setBackgroundColor(ThemeManager.dividerColor(d))
            footer.setBackgroundColor(ThemeManager.cardBg(d))
            btnDone.setTextColor(ThemeManager.accentPrimary(d))
            refreshTabStrip(d)
            for (hook in themeRefreshHooks) {
                hook(d)
            }
        }

        syncControlsFromStateHook = {
            val s = AppSettingsStore.get(context)
            val g = callbacks.getProject().grid
            syncingGridUi = true
            swAdvGrid.setCheckedSilently(s.advancedGridTool)
            swDragToSelect.setCheckedSilently(s.dragToSelectEnabled)
            swMarkToSelect.setCheckedSilently(s.markToSelectEnabled)
            swHighContrastAnts.setCheckedSilently(s.cutoutHighContrastAnts)
            swConfirmDelete.setCheckedSilently(s.confirmBeforeDeleteLayer)
            swGridOverlay.setCheckedSilently(g.enabled)
            swSnapGuides.setCheckedSilently(g.snap)
            swArtboardSnap.setCheckedSilently(g.artboardSnap)
            swCustomGuides.setCheckedSilently(g.showGuides)
            setGridSizeSlider(g.size)
            setGridOpacitySlider(g.opacity)
            setSnapStrengthSlider(g.snapStrength)
            setMagneticFieldSlider(g.magneticField)
            syncGuidesCardUi(g)
            syncingGridUi = false
            refreshDialogTheme(ThemeManager.isDark(context))
        }

        for (item in tabUis) {
            item.wrap.setOnClickListener {
                if (activeTab == item.tab) return@setOnClickListener
                pageViews[activeTab]?.visibility = View.GONE
                activeTab = item.tab
                pageViews[activeTab]?.visibility = View.VISIBLE
                refreshTabStrip(ThemeManager.isDark(context))
                if (activeTab == SettingsTab.TOOLS_MODIFIER) {
                    refreshToolsModifierList()
                }
            }
        }

        for (box in themeBoxes) {
            box.card.setOnClickListener {
                ThemeManager.setThemeMode(context, box.mode)
                callbacks.onApplyTheme()
                refreshDialogTheme(ThemeManager.isDark(context))
            }
        }

        pageGridSnap.findViewWithTag<View>("open_grid_setup")?.setOnClickListener {
            dlg.dismiss()
            callbacks.onOpenGridSnapSetup()
        }
        pageAdvanced.findViewWithTag<View>("open_autosave_history")?.setOnClickListener {
            dlg.dismiss()
            callbacks.onOpenAutoSaveHistory()
        }
        pageBackup.findViewWithTag<View>("reset_all_settings")?.setOnClickListener {
            val d = ThemeManager.isDark(context)
            val scaffold = ThemeManager.buildUnifiedPopupScaffold(
                context = context,
                title = "Reset All Settings",
                isNested = false,
                footerActions = listOf(
                    ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(d)) { cd ->
                        cd.dismiss()
                    },
                    ThemeManager.PopupFooterAction("OK", ThemeManager.dangerColor(d)) { cd ->
                        cd.dismiss()
                        ThemeManager.resetToDefault(context)
                        AppSettingsStore.reset(context)
                        ToolsModifierStore.resetAll(context)
                        callbacks.onResetAllConfirmed()
                        syncControlsFromStateHook?.invoke()
                        Toast.makeText(context, "All settings reset to defaults", Toast.LENGTH_SHORT).show()
                    }
                )
            ) { body, _ ->
                body.addView(TextView(context).apply {
                    text = "Restore theme, toolbar order, grid & snap settings, and workspace preferences to defaults?"
                    textSize = 13.5f
                    setLineSpacing(0f, 1.25f)
                    setTextColor(ThemeManager.textSecondary(d))
                    setPadding(dp(2), dp(4), dp(2), dp(4))
                })
            }
            scaffold.dialog.show()
        }

        refreshDialogTheme(initialDark)
    }
}
