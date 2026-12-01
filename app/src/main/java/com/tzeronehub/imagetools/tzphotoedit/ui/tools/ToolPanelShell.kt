package com.tzeronehub.imagetools.tzphotoedit.ui.tools

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzeronehub.imagetools.tzphotoedit.R
import com.tzeronehub.imagetools.tzphotoedit.engine.RenderCacheManager
import com.tzeronehub.imagetools.tzphotoedit.engine.ShapePathBuilder
import com.tzeronehub.imagetools.tzphotoedit.model.AppDefaults
import com.tzeronehub.imagetools.tzphotoedit.model.AppStorageManager
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.GradientDirection
import com.tzeronehub.imagetools.tzphotoedit.model.GradientFill
import com.tzeronehub.imagetools.tzphotoedit.model.JsonPresetCodec
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.ui.Dialogs
import com.tzeronehub.imagetools.tzphotoedit.ui.ThemeManager
import com.tzeronehub.imagetools.tzphotoedit.view.CanvasStageView
import com.tzeronehub.imagetools.tzphotoedit.view.LightAngleDialView
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import java.util.WeakHashMap

private data class PinnedSlotBinding(val slot: LinearLayout, val scroll: ScrollView)

private val pinnedSlotMap = WeakHashMap<LinearLayout, PinnedSlotBinding>()

internal interface ToolPanelHost {
    val context: Context
    val canvasStage: CanvasStageView
    val activeToolId: String?
    val snapshotBeforeEdit: ProjectState?
    var lastEyedropperColor: Int
    var cropFeatureEnabled: Boolean
    var cropStraightenBarOpen: Boolean
    var warpControlMode: String
    var cutoutSubPanel: String
    var cutoutModifyTab: String
    var retouchControlMode: String
    var drawEraserMode: Boolean
    var cutoutOpSyncHook: (() -> Unit)?

    fun getProject(): ProjectState
    fun getSelectedLayer(): CanvasLayer?
    fun getSelectedLayerIds(): Set<String>
    fun onSelectLayerIds(ids: Set<String>)
    fun onOpenAddArtboardDialog()
    fun pushHistory(state: ProjectState)
    fun updateProjectLive(state: ProjectState)
    fun updateSelectedLayerLive(layer: CanvasLayer)
    fun addLayer(layer: CanvasLayer)
    fun addLayerKeepSelection(layer: CanvasLayer)
    fun onPickBgImage()
    fun onPickBgPresetImage()
    fun onPickTextureImage()
    fun onRestoreSelection(id: String?)
    fun openTool(
        toolId: String,
        title: String,
        snapshotOverride: ProjectState? = null,
        selectedIdOverride: String? = null
    )
    fun refreshActiveTool()
    fun commitCurrentTool()
    fun cancelCurrentTool()
    fun syncCutoutHudVisuals()
    fun cancelHideBrushPreview()
    fun scheduleHideBrushPreview()
    fun bindScrollMemory(key: String, hs: HorizontalScrollView)
    fun getPanelView(): View
    fun animateBodyFade()
}

internal class SliderControl(val setValue: (Int) -> Unit)

internal fun ToolPanelHost.isDark(): Boolean = ThemeManager.isDark(context)
internal fun ToolPanelHost.tealColor(): Int = ThemeManager.accentPrimary(isDark())
internal fun ToolPanelHost.accentBlue(): Int = ThemeManager.accentBlue(isDark())
internal fun ToolPanelHost.sheetBg(): Int = ThemeManager.sheetBg(isDark())
internal fun ToolPanelHost.sageColBg(): Int = ThemeManager.actionColBg(isDark())
internal fun ToolPanelHost.sageDivider(): Int = ThemeManager.actionColDivider(isDark())
internal fun ToolPanelHost.dp(v: Int): Int = (v * context.resources.displayMetrics.density).roundToInt()

private class ConditionalScrollView(
    ctx: Context,
    private val preferCenter: Boolean = true
) : ScrollView(ctx) {
    var canScrollVerticallyNow: Boolean = false

    init {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        return if (canScrollVerticallyNow) super.onInterceptTouchEvent(ev) else false
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!canScrollVerticallyNow && ev.actionMasked == MotionEvent.ACTION_UP) {
            performClick()
        }
        return if (canScrollVerticallyNow) super.onTouchEvent(ev) else true
    }

    fun updateScrollability() {
        val child = getChildAt(0) as? LinearLayout ?: return
        val h = height
        if (h <= 0) return
        var contentH = child.paddingTop + child.paddingBottom
        for (i in 0 until child.childCount) {
            val c = child.getChildAt(i)
            if (c.visibility != View.GONE) {
                val lp = c.layoutParams as? LinearLayout.LayoutParams
                contentH += c.measuredHeight + (lp?.topMargin ?: 0) + (lp?.bottomMargin ?: 0)
            }
        }
        val overflow = contentH > h + 2
        val desiredGravity = if (overflow) Gravity.TOP else if (preferCenter) Gravity.CENTER_VERTICAL else Gravity.TOP
        if (child.gravity != desiredGravity) {
            child.gravity = desiredGravity
        }
        if (overflow != canScrollVerticallyNow) {
            canScrollVerticallyNow = overflow
            isVerticalScrollBarEnabled = overflow
            overScrollMode = if (overflow) View.OVER_SCROLL_IF_CONTENT_SCROLLS else View.OVER_SCROLL_NEVER
            if (!overflow && scrollY != 0) scrollTo(0, 0)
        }
    }
}

internal fun ToolPanelHost.buildPopupShell(
    body: LinearLayout,
    centerVertically: Boolean = true,
    showActionCol: Boolean = true,
    onReset: (() -> Unit)? = null,
    buildLeft: (LinearLayout) -> Unit
) {
    val outer = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        isBaselineAligned = false
        isClickable = true
        isFocusable = false
        isSoundEffectsEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
        setBackgroundColor(sheetBg())
    }

    val leftPane = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isFocusable = false
        isSoundEffectsEnabled = false
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
    }

    val pinnedHeaderSlot = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        isClickable = true
        isFocusable = false
        isSoundEffectsEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        setPadding(dp(12), dp(6), dp(12), dp(2))
    }

    val scroll = ConditionalScrollView(context, centerVertically).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        )
    }

    val leftCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = if (centerVertically) Gravity.CENTER_VERTICAL else Gravity.TOP
        isClickable = true
        isFocusable = false
        isSoundEffectsEnabled = false
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        )
        setPadding(dp(12), dp(6), dp(12), dp(6))
    }
    pinnedSlotMap[leftCol] = PinnedSlotBinding(pinnedHeaderSlot, scroll)
    buildLeft(leftCol)
    scroll.addView(leftCol)

    val layoutListener = ViewTreeObserver.OnGlobalLayoutListener {
        scroll.updateScrollability()
    }
    scroll.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
    scroll.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            if (scroll.viewTreeObserver.isAlive) {
                scroll.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
            }
            pinnedSlotMap.remove(leftCol)
        }
    })

    leftPane.addView(pinnedHeaderSlot)
    leftPane.addView(scroll)
    outer.addView(leftPane)

    if (showActionCol) {
        val actionCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(54), LinearLayout.LayoutParams.MATCH_PARENT)
            setBackgroundColor(sageColBg())
        }
        val iconPadV = if (onReset != null) dp(9) else dp(13)
        val iconPadH = if (onReset != null) dp(12) else dp(13)
        val btnOk = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            background = null
            setImageResource(R.drawable.ic_check)
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(iconPadH, iconPadV, iconPadH, iconPadV)
            setOnClickListener { commitCurrentTool() }
        }
        actionCol.addView(btnOk)
        actionCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(sageDivider())
        })
        if (onReset != null) {
            val btnReset = ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                background = null
                setImageResource(R.drawable.ic_reset)
                setColorFilter(Color.WHITE)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(iconPadH, iconPadV, iconPadH, iconPadV)
                setOnClickListener {
                    ThemeManager.animateResetSpin(this)
                    onReset()
                }
            }
            actionCol.addView(btnReset)
            actionCol.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                setBackgroundColor(sageDivider())
            })
        }
        val btnCancel = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            background = null
            setImageResource(R.drawable.ic_close)
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(iconPadH, iconPadV, iconPadH, iconPadV)
            setOnClickListener { cancelCurrentTool() }
        }
        actionCol.addView(btnCancel)
        outer.addView(actionCol)
    }
    body.addView(outer)
}

internal fun ToolPanelHost.pinHeaderRow(
    leftCol: LinearLayout,
    headerView: View,
    horizontalPadDp: Int = 12,
    topPadDp: Int = 6
) {
    (headerView.parent as? android.view.ViewGroup)?.removeView(headerView)
    val binding = pinnedSlotMap[leftCol]
    if (binding == null) {
        leftCol.addView(headerView)
        return
    }
    val desiredH = headerView.layoutParams?.height?.let { if (it > 0) it else dp(36) } ?: dp(36)
    headerView.layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        desiredH
    )
    binding.slot.setPadding(dp(horizontalPadDp), dp(topPadDp), dp(horizontalPadDp), dp(2))
    binding.slot.addView(headerView)
    binding.slot.visibility = View.VISIBLE
    leftCol.setPadding(
        leftCol.paddingLeft,
        dp(2),
        leftCol.paddingRight,
        leftCol.paddingBottom
    )
}

internal fun ToolPanelHost.addLightAngleControl(
    parent: LinearLayout,
    initialAngle: Int,
    initialSim: Boolean,
    showSimToggle: Boolean,
    initialLightIntensity: Int? = null,
    onSimToggle: ((Boolean) -> Unit)? = null,
    onAngleChanged: (Int) -> Unit,
    onIntensityChanged: ((Int) -> Unit)? = null
) {
    val d = isDark()
    if (showSimToggle && onSimToggle != null) {
        val simRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(4))
        }
        simRow.addView(TextView(context).apply {
            text = "Simulate Lighting"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(d))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val swSim = SwitchMaterial(context).apply {
            isChecked = initialSim
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            ThemeManager.applySwitchTheme(this, d)
            setOnCheckedChangeListener { _, checked -> onSimToggle(checked) }
        }
        simRow.addView(swSim)
        parent.addView(simRow)
    }

    val dialRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(4), 0, dp(4))
    }
    val dial = LightAngleDialView(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(84), dp(84)).apply { marginEnd = dp(10) }
        angleDeg = initialAngle
    }
    val rightCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    val angleCtrl = addPixelLabSlider(rightCol, "light angle", 0, 360, ((initialAngle % 360) + 360) % 360, { "${it}°" }) { v ->
        dial.angleDeg = v
        onAngleChanged(v)
    }
    dial.onAngleChanged = { deg ->
        angleCtrl.setValue(deg)
        onAngleChanged(deg)
    }
    if (initialLightIntensity != null && onIntensityChanged != null) {
        addPixelLabSlider(rightCol, "light intensity", 10, 100, initialLightIntensity.coerceIn(10, 100), { "$it%" }) { v ->
            onIntensityChanged(v)
        }
    }
    dialRow.addView(dial)
    dialRow.addView(rightCol)
    parent.addView(dialRow)
}

internal fun ToolPanelHost.addEnabledSection(
    parent: LinearLayout,
    initialEnabled: Boolean,
    onToggle: (Boolean) -> Unit
): LinearLayout {
    val d = isDark()
    val headerRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        isSoundEffectsEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(36)
        ).apply { bottomMargin = dp(4) }
        setPadding(dp(2), 0, dp(2), 0)
    }
    val label = TextView(context).apply {
        text = "Enabled : "
        textSize = 13f
        setTextColor(ThemeManager.textSecondary(d))
    }
    val contentBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isSoundEffectsEnabled = false
        visibility = if (initialEnabled) View.VISIBLE else View.GONE
    }
    val sw = SwitchMaterial(context).apply {
        isChecked = initialEnabled
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(28)
        )
        ThemeManager.applySwitchTheme(this, d)
        setOnCheckedChangeListener { _, isChecked ->
            contentBox.visibility = if (isChecked) View.VISIBLE else View.GONE
            if (!isChecked) {
                (pinnedSlotMap[parent]?.scroll ?: parent.parent as? ScrollView)?.scrollTo(0, 0)
            }
            onToggle(isChecked)
        }
    }
    headerRow.addView(label)
    headerRow.addView(sw)
    pinHeaderRow(parent, headerRow)
    parent.addView(contentBox)
    return contentBox
}

internal fun ToolPanelHost.addPixelLabSlider(
    parent: LinearLayout,
    label: String,
    min: Int,
    max: Int,
    current: Int,
    formatValue: (Int) -> String,
    valueTransform: ((Int) -> Int)? = null,
    onStopTracking: (() -> Unit)? = null,
    onChange: (Int) -> Unit
): SliderControl {
    val d = isDark()
    val block = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isFocusable = false
        isSoundEffectsEnabled = false
        setPadding(0, dp(3), 0, dp(5))
    }

    val labelRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isSoundEffectsEnabled = false
        setPadding(dp(2), 0, dp(2), dp(2))
    }
    val tvLabel = TextView(context).apply {
        text = "$label : "
        textSize = 12.5f
        setTextColor(ThemeManager.textSecondary(d))
    }
    val tvVal = TextView(context).apply {
        text = formatValue(current.coerceIn(min, max))
        textSize = 12.5f
        setTextColor(accentBlue())
        typeface = Typeface.DEFAULT_BOLD
    }
    labelRow.addView(tvLabel)
    labelRow.addView(tvVal)
    block.addView(labelRow)

    val sliderRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isSoundEffectsEnabled = false
    }

    val range = (max - min).coerceAtLeast(1)
    var valueState = current.coerceIn(min, max)
    var programmaticSync = false

    val seek = SeekBar(context).apply {
        this.max = range
        this.progress = valueState - min
        minimumHeight = 0
        ThemeManager.applySeekBarTheme(this, d)
        layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (programmaticSync) return
                val raw = min + progress
                val v = if (fromUser && valueTransform != null) valueTransform(raw).coerceIn(min, max) else raw
                valueState = v
                tvVal.text = formatValue(v)
                if (fromUser) onChange(v)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {
                sb?.parent?.requestDisallowInterceptTouchEvent(true)
                RenderCacheManager.setInteractiveDrag(true)
            }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                sb?.parent?.requestDisallowInterceptTouchEvent(false)
                RenderCacheManager.setInteractiveDrag(false)
                onStopTracking?.invoke()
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
            val next = (valueState - 1).coerceIn(min, max)
            valueState = next
            programmaticSync = true
            seek.progress = next - min
            programmaticSync = false
            tvVal.text = formatValue(next)
            onChange(next)
            onStopTracking?.invoke()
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
            val next = (valueState + 1).coerceIn(min, max)
            valueState = next
            programmaticSync = true
            seek.progress = next - min
            programmaticSync = false
            tvVal.text = formatValue(next)
            onChange(next)
            onStopTracking?.invoke()
        }
    }

    sliderRow.addView(btnMinus)
    sliderRow.addView(seek)
    sliderRow.addView(btnPlus)
    block.addView(sliderRow)
    parent.addView(block)

    return SliderControl { newVal ->
        val clamped = newVal.coerceIn(min, max)
        valueState = clamped
        programmaticSync = true
        seek.progress = clamped - min
        programmaticSync = false
        tvVal.text = formatValue(clamped)
    }
}

internal fun ToolPanelHost.createCircleIconButton(
    iconRes: Int,
    active: Boolean = false,
    onClick: () -> Unit
): ImageButton {
    val d = isDark()
    return ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            setMargins(dp(7), dp(2), dp(7), dp(2))
        }
        background = ThemeManager.circleButtonDrawable(context, d, active)
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(iconRes)
        setColorFilter(if (active) ThemeManager.pillTextColor(d, true) else accentBlue())
        setPadding(dp(10), dp(10), dp(10), dp(10))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener { onClick() }
    }
}

internal fun ToolPanelHost.createCircleTextButton(
    label: String,
    active: Boolean,
    style: Int,
    onClick: () -> Unit
): TextView {
    val d = isDark()
    return TextView(context).apply {
        text = label
        textSize = 15.5f
        setTypeface(null, style)
        gravity = Gravity.CENTER
        setTextColor(if (active) ThemeManager.pillTextColor(d, true) else accentBlue())
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            setMargins(dp(7), dp(2), dp(7), dp(2))
        }
        background = ThemeManager.circleButtonDrawable(context, d, active)
        ThemeManager.styleOutlineCircleView(this)
        setOnClickListener { onClick() }
    }
}

internal fun ToolPanelHost.cardPillDrawable(active: Boolean): GradientDrawable {
    return ThemeManager.pillDrawable(context, isDark(), active)
}

internal fun ToolPanelHost.addPillButtonRow(parent: LinearLayout, items: List<Pair<String, () -> Unit>>) {
    val hs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
    bindScrollMemory("pills_${activeToolId}", hs)
    val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(3), 0, dp(3))
    }
    for ((title, action) in items) {
        val pill = TextView(context).apply {
            text = title
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentBlue())
            gravity = Gravity.CENTER
            background = cardPillDrawable(false)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
            setOnClickListener { action() }
        }
        row.addView(pill)
    }
    hs.addView(row)
    parent.addView(hs)
}

internal fun ToolPanelHost.addUnifiedColorSection(
    parent: LinearLayout,
    sectionKey: String,
    showEnableToggle: Boolean,
    initialEnabled: Boolean = true,
    title: String? = null,
    supportsGradient: Boolean = false,
    initialGradientMode: Boolean = false,
    allowImportExport: Boolean = false,
    pinHeader: Boolean = (showEnableToggle || allowImportExport),
    currentColor: () -> Int,
    currentGradient: (() -> GradientFill)? = null,
    onToggleEnabled: ((Boolean) -> Unit)? = null,
    onPickColor: (Int) -> Unit,
    onPickGradient: ((GradientFill) -> Unit)? = null,
    onProvideSwatchRefresher: ((() -> Unit) -> Unit)? = null
): LinearLayout {
    val d = isDark()
    val headerTint = ThemeManager.accentPrimary(d)
    var isEnabledState = if (showEnableToggle) initialEnabled else true
    var isGradientMode = supportsGradient && initialGradientMode

    val selectableBgAttr = TypedValue().also { tv ->
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
    }.resourceId

    fun makeHeaderTextAction(labelText: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = labelText
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.03f
            setTextColor(headerTint)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(5), dp(8), dp(5))
            if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
            setOnClickListener { onClick() }
        }
    }

    val contentBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isSoundEffectsEnabled = false
        visibility = if (isEnabledState) View.VISIBLE else View.GONE
    }

    lateinit var renderSwatchesRef: () -> Unit
    lateinit var swatchScrollRef: HorizontalScrollView
    var enableSwitchRef: SwitchMaterial? = null

    val topHeaderRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(36)
        ).apply { bottomMargin = dp(4) }
        setPadding(dp(2), 0, dp(2), 0)
    }

    val btnImport = if (allowImportExport) {
        makeHeaderTextAction("IMPORT") {
            val folderType = if (isGradientMode) {
                AppStorageManager.JsonFolderType.GRADIENTS
            } else {
                AppStorageManager.JsonFolderType.COLORS
            }
            val dlgTitle = if (isGradientMode) "Import Gradients JSON" else "Import Colors JSON"
            Dialogs.showImportJsonSourceDialog(context, dlgTitle, folderType) { raw ->
                runCatching {
                    val imported = JsonPresetCodec.importColorsAndGradientsJson(context, raw)
                    when {
                        isGradientMode && imported.gradients.isNotEmpty() && onPickGradient != null -> {
                            onPickGradient(imported.gradients.first())
                            enableSwitchRef?.let { sw -> if (!sw.isChecked) sw.isChecked = true }
                            renderSwatchesRef()
                            swatchScrollRef.post { swatchScrollRef.smoothScrollTo(0, 0) }
                            Toast.makeText(context, "Imported ${imported.gradients.size} gradients", Toast.LENGTH_SHORT).show()
                        }
                        imported.colors.isNotEmpty() -> {
                            isGradientMode = false
                            onPickColor(imported.colors.first())
                            enableSwitchRef?.let { sw -> if (!sw.isChecked) sw.isChecked = true }
                            renderSwatchesRef()
                            swatchScrollRef.post { swatchScrollRef.smoothScrollTo(0, 0) }
                            Toast.makeText(context, "Imported ${imported.colors.size} colors", Toast.LENGTH_SHORT).show()
                        }
                        supportsGradient && imported.gradients.isNotEmpty() && onPickGradient != null -> {
                            isGradientMode = true
                            onPickGradient(imported.gradients.first())
                            enableSwitchRef?.let { sw -> if (!sw.isChecked) sw.isChecked = true }
                            renderSwatchesRef()
                            swatchScrollRef.post { swatchScrollRef.smoothScrollTo(0, 0) }
                            Toast.makeText(context, "Imported ${imported.gradients.size} gradients", Toast.LENGTH_SHORT).show()
                        }
                        else -> {
                            Toast.makeText(context, "No valid colors found", Toast.LENGTH_SHORT).show()
                        }
                    }
                }.onFailure {
                    Toast.makeText(context, "Invalid JSON file", Toast.LENGTH_SHORT).show()
                }
            }
        }
    } else null

    val centerSlot = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    if (showEnableToggle) {
        centerSlot.addView(TextView(context).apply {
            text = "Enabled : "
            textSize = 13f
            setTextColor(ThemeManager.textSecondary(d))
        })
        val sw = SwitchMaterial(context).apply {
            isChecked = initialEnabled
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
                isEnabledState = checked
                contentBox.visibility = if (checked) View.VISIBLE else View.GONE
                if (!checked) {
                    (pinnedSlotMap[parent]?.scroll ?: parent.parent as? ScrollView)?.scrollTo(0, 0)
                }
                onToggleEnabled?.invoke(checked)
            }
        }
        enableSwitchRef = sw
        centerSlot.addView(sw)
    } else if (!title.isNullOrBlank()) {
        centerSlot.addView(TextView(context).apply {
            text = title
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(d))
        })
    }

    val btnExport = if (allowImportExport) {
        makeHeaderTextAction("EXPORT") {
            if (isGradientMode && currentGradient != null) {
                val json = JsonPresetCodec.exportGradientsOnlyJson(context, currentGradient())
                Dialogs.showExportJsonConfirmDialog(
                    context = context,
                    title = "Export Gradients JSON",
                    defaultFileNameBase = "tz_gradients",
                    folderType = AppStorageManager.JsonFolderType.GRADIENTS,
                    jsonContent = json
                )
            } else {
                val json = JsonPresetCodec.exportColorsOnlyJson(context, currentColor())
                Dialogs.showExportJsonConfirmDialog(
                    context = context,
                    title = "Export Colors JSON",
                    defaultFileNameBase = "tz_colors",
                    folderType = AppStorageManager.JsonFolderType.COLORS,
                    jsonContent = json
                )
            }
        }
    } else null

    if (allowImportExport || showEnableToggle || !title.isNullOrBlank()) {
        if (btnImport != null) topHeaderRow.addView(btnImport)
        topHeaderRow.addView(centerSlot)
        if (btnExport != null) topHeaderRow.addView(btnExport)
        if (pinHeader) {
            pinHeaderRow(parent, topHeaderRow)
        } else {
            parent.addView(topHeaderRow)
        }
    }

    val segAccent = ThemeManager.accentPrimary(d)
    val btnSegColor = TextView(context).apply {
        text = "color"
        textSize = 12.5f
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        setPadding(0, dp(3), 0, dp(3))
    }
    val btnSegGrad = TextView(context).apply {
        text = "gradient"
        textSize = 12.5f
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        setPadding(0, dp(3), 0, dp(3))
    }
    if (supportsGradient) {
        val segWrap = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setPadding(0, dp(1), 0, dp(6))
        }
        val segBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(90), LinearLayout.LayoutParams.WRAP_CONTENT)
            background = GradientDrawable().apply {
                setColor(ThemeManager.cardBg(d))
                setStroke(dp(1), segAccent)
                cornerRadius = dp(4).toFloat()
            }
            setPadding(dp(1), dp(1), dp(1), dp(1))
            addView(btnSegColor)
            addView(btnSegGrad)
        }
        segWrap.addView(segBox)
        contentBox.addView(segWrap)
    }

    val outerStripRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4) }
    }
    val stripFrame = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            if (d) intArrayOf(Color.parseColor("#2A2A30"), Color.parseColor("#202026"))
            else intArrayOf(Color.parseColor("#BDBDBD"), Color.parseColor("#8C8C8C"))
        ).apply {
            cornerRadius = dp(4).toFloat()
        }
        setPadding(dp(5), dp(3), dp(5), dp(3))
    }
    val swatchScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }
    swatchScrollRef = swatchScroll
    val swatchRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    swatchScroll.addView(swatchRow)
    stripFrame.addView(swatchScroll)
    bindScrollMemory("unified_swatch_$sectionKey", swatchScroll)

    val plusBtn = TextView(context).apply {
        text = "+"
        textSize = 21f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(accentBlue())
        layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply {
            marginStart = dp(8)
        }
        background = ThemeManager.circleButtonDrawable(context, d)
        ThemeManager.styleOutlineCircleView(this)
        setOnClickListener {
            if (isGradientMode && currentGradient != null && onPickGradient != null) {
                val prevGrad = currentGradient()
                Dialogs.showGradientMakerDialog(
                    context = context,
                    initial = prevGrad,
                    project = getProject(),
                    onLiveChange = { liveGrad -> onPickGradient(liveGrad) },
                    onCancel = { onPickGradient(prevGrad) },
                    onConfirm = { g ->
                        JsonPresetCodec.saveCustomGradient(context, g)
                        onPickGradient(g)
                        renderSwatchesRef()
                        swatchScroll.post { swatchScroll.smoothScrollTo(0, 0) }
                    }
                )
            } else {
                val prevCol = currentColor()
                val prevEnabled = isEnabledState
                Dialogs.showColorPickerDialog(
                    context = context,
                    initialColor = prevCol,
                    project = getProject(),
                    initialEnabled = if (showEnableToggle) prevEnabled else true,
                    onDisable = if (showEnableToggle && onToggleEnabled != null) {
                        {
                            enableSwitchRef?.let { sw -> if (sw.isChecked) sw.isChecked = false else onToggleEnabled.invoke(false) }
                            renderSwatchesRef()
                        }
                    } else null,
                    onLiveChange = { liveCol -> onPickColor(liveCol) },
                    onCancel = {
                        onPickColor(prevCol)
                        if (showEnableToggle) {
                            enableSwitchRef?.let { sw -> if (sw.isChecked != prevEnabled) sw.isChecked = prevEnabled }
                        }
                    },
                    onConfirm = { picked ->
                        JsonPresetCodec.saveCustomColor(context, picked)
                        onPickColor(picked)
                        if (showEnableToggle) {
                            enableSwitchRef?.let { sw -> if (!sw.isChecked) sw.isChecked = true }
                        }
                        renderSwatchesRef()
                        swatchScroll.post { swatchScroll.smoothScrollTo(0, 0) }
                    }
                )
            }
        }
    }

    outerStripRow.addView(stripFrame)
    outerStripRow.addView(plusBtn)
    contentBox.addView(outerStripRow)

    fun createGradientDotView(g: GradientFill, isSel: Boolean, onTap: () -> Unit): View {
        val dotSize = dp(34)
        return object : View(context) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            override fun onDraw(canvas: Canvas) {
                val cx = width / 2f
                val cy = height / 2f
                val strokeW = dp(if (isSel) 3 else 1).toFloat()
                val r = (min(width, height) / 2f - strokeW).coerceAtLeast(1f)
                val s = r * 2f
                paint.shader = ShapePathBuilder.createShader(g, cx - r, cy - r, s, s)
                canvas.drawCircle(cx, cy, r, paint)
                paint.shader = null
                strokePaint.strokeWidth = strokeW
                strokePaint.color = if (isSel) Color.WHITE else Color.parseColor("#64748B")
                canvas.drawCircle(cx, cy, r, strokePaint)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                setMargins(dp(4), dp(2), dp(4), dp(2))
            }
            setOnClickListener { onTap() }
        }
    }

    fun renderSwatches() {
        if (supportsGradient) {
            val r = dp(3).toFloat()
            val segOffBg = ThemeManager.cardBg(d)
            btnSegColor.background = GradientDrawable().apply {
                setColor(if (!isGradientMode) segAccent else segOffBg)
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            btnSegColor.setTextColor(if (!isGradientMode) Color.WHITE else segAccent)
            btnSegGrad.background = GradientDrawable().apply {
                setColor(if (isGradientMode) segAccent else segOffBg)
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
            }
            btnSegGrad.setTextColor(if (isGradientMode) Color.WHITE else segAccent)
        }
        swatchRow.removeAllViews()
        if (!isGradientMode) {
            val activeCol = currentColor()
            val allColors = (JsonPresetCodec.loadCustomColors(context) + AppDefaults.defaultColors).distinct()
            for (c in allColors) {
                val isSel = activeCol == c
                val dot = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                        setMargins(dp(4), dp(2), dp(4), dp(2))
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(c)
                        setStroke(dp(if (isSel) 3 else 1), if (isSel) Color.WHITE else Color.parseColor("#64748B"))
                    }
                    setOnClickListener {
                        onPickColor(c)
                        renderSwatches()
                    }
                }
                swatchRow.addView(dot)
            }
        } else if (currentGradient != null && onPickGradient != null) {
            val allGrads = JsonPresetCodec.loadCustomGradients(context) + AppDefaults.defaultGradients
            val activeGradKey = JsonPresetCodec.gradToWebJson(currentGradient()).toString()
            for (g in allGrads) {
                val isSel = JsonPresetCodec.gradToWebJson(g).toString() == activeGradKey
                val dot = createGradientDotView(g, isSel) {
                    onPickGradient(g)
                    renderSwatches()
                }
                swatchRow.addView(dot)
            }
        }
    }
    renderSwatchesRef = ::renderSwatches

    if (supportsGradient && currentGradient != null && onPickGradient != null) {
        btnSegColor.setOnClickListener {
            isGradientMode = false
            onPickColor(currentColor())
            renderSwatches()
        }
        btnSegGrad.setOnClickListener {
            isGradientMode = true
            onPickGradient(currentGradient())
            renderSwatches()
        }
    }

    renderSwatches()
    onProvideSwatchRefresher?.invoke(::renderSwatches)
    parent.addView(contentBox)
    return contentBox
}

internal fun ToolPanelHost.addAutoColorGradientSection(
    parent: LinearLayout,
    sectionKey: String,
    modeHeading: String,
    showEnableToggle: Boolean = false,
    initialEnabled: Boolean = true,
    onToggleEnabled: ((Boolean) -> Unit)? = null,
    isAutoMode: () -> Boolean,
    isGradientMode: () -> Boolean,
    currentColor: () -> Int,
    currentGradient: () -> GradientFill,
    onSelectAuto: () -> Unit,
    onSelectColorMode: () -> Unit,
    onSelectGradientMode: () -> Unit,
    onPickColor: (Int) -> Unit,
    onPickGradient: (GradientFill) -> Unit
): LinearLayout {
    val d = isDark()
    val segAccent = ThemeManager.accentPrimary(d)

    fun extractGradientAngle(g: GradientFill): Int {
        val sx = g.startX
        val sy = g.startY
        val ex = g.endX
        val ey = g.endY
        if (sx != null && sy != null && ex != null && ey != null) {
            val deg = (atan2((ey - sy).toDouble(), (ex - sx).toDouble()) * 180.0 / PI).toFloat()
            return (((deg % 360f) + 360f) % 360f).roundToInt() % 360
        }
        return when (g.type) {
            GradientDirection.LINEAR_H -> 0
            GradientDirection.LINEAR_V -> 90
            GradientDirection.LINEAR_DIAG -> (((g.angle % 360f) + 360f) % 360f).roundToInt() % 360
            GradientDirection.RADIAL -> (((g.angle % 360f) + 360f) % 360f).roundToInt() % 360
        }
    }

    fun withRotatedGradientAngle(g: GradientFill, angleDeg: Int): GradientFill {
        val norm = ((angleDeg % 360) + 360) % 360
        val rad = norm * PI.toFloat() / 180f
        val dx = cos(rad) * 0.5f
        val dy = sin(rad) * 0.5f
        return if (g.type == GradientDirection.RADIAL) {
            g.copy(angle = norm.toFloat(), startX = 0.5f, startY = 0.5f, endX = 0.5f + dx, endY = 0.5f + dy)
        } else {
            g.copy(
                type = GradientDirection.LINEAR_DIAG,
                angle = norm.toFloat(),
                startX = 0.5f - dx,
                startY = 0.5f - dy,
                endX = 0.5f + dx,
                endY = 0.5f + dy
            )
        }
    }

    val container = if (showEnableToggle) {
        addEnabledSection(parent, initialEnabled) { en ->
            onToggleEnabled?.invoke(en)
        }
    } else {
        parent
    }

    container.addView(TextView(context).apply {
        text = modeHeading
        textSize = 12.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.textSecondary(d))
        gravity = Gravity.CENTER
        setPadding(0, dp(6), 0, dp(4))
    })

    val segWrap = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        setPadding(0, dp(1), 0, dp(6))
    }
    val segBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(dp(106), LinearLayout.LayoutParams.WRAP_CONTENT)
        background = GradientDrawable().apply {
            setColor(ThemeManager.cardBg(d))
            setStroke(dp(1), segAccent)
            cornerRadius = dp(5).toFloat()
        }
        setPadding(dp(1), dp(1), dp(1), dp(1))
    }
    fun makeSegBtn(label: String): TextView = TextView(context).apply {
        text = label
        textSize = 12.5f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        setPadding(0, dp(4), 0, dp(4))
    }
    val btnAuto = makeSegBtn("Auto")
    val btnColor = makeSegBtn("Color")
    val btnGrad = makeSegBtn("Gradient")
    segBox.addView(btnAuto)
    segBox.addView(btnColor)
    segBox.addView(btnGrad)
    segWrap.addView(segBox)
    container.addView(segWrap)

    val colorBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = if (isAutoMode()) View.GONE else View.VISIBLE
    }
    container.addView(colorBox)

    val swatchOuterRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4) }
    }
    val stripFrame = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            if (d) intArrayOf(Color.parseColor("#2A2A30"), Color.parseColor("#202026"))
            else intArrayOf(Color.parseColor("#BDBDBD"), Color.parseColor("#8C8C8C"))
        ).apply {
            cornerRadius = dp(4).toFloat()
        }
        setPadding(dp(5), dp(3), dp(5), dp(3))
    }
    val swatchScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }
    val swatchRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    swatchScroll.addView(swatchRow)
    stripFrame.addView(swatchScroll)
    bindScrollMemory("unified_swatch_$sectionKey", swatchScroll)

    lateinit var gradAngleCtrl: SliderControl
    val gradAngleWrap = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    fun createGradDot(g: GradientFill, isSel: Boolean, onTap: () -> Unit): View {
        val dotSize = dp(34)
        return object : View(context) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            override fun onDraw(canvas: Canvas) {
                val cx = width / 2f
                val cy = height / 2f
                val strokeW = dp(if (isSel) 3 else 1).toFloat()
                val r = (min(width, height) / 2f - strokeW).coerceAtLeast(1f)
                val s = r * 2f
                paint.shader = ShapePathBuilder.createShader(g, cx - r, cy - r, s, s)
                canvas.drawCircle(cx, cy, r, paint)
                paint.shader = null
                strokePaint.strokeWidth = strokeW
                strokePaint.color = if (isSel) Color.WHITE else Color.parseColor("#64748B")
                canvas.drawCircle(cx, cy, r, strokePaint)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                setMargins(dp(4), dp(2), dp(4), dp(2))
            }
            setOnClickListener { onTap() }
        }
    }

    lateinit var refreshUi: () -> Unit

    val plusBtn = TextView(context).apply {
        text = "+"
        textSize = 21f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(accentBlue())
        layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply {
            marginStart = dp(8)
        }
        background = ThemeManager.circleButtonDrawable(context, d)
        ThemeManager.styleOutlineCircleView(this)
        setOnClickListener {
            if (!isAutoMode() && isGradientMode()) {
                val prevGrad = currentGradient()
                Dialogs.showGradientMakerDialog(
                    context = context,
                    initial = prevGrad,
                    project = getProject(),
                    onLiveChange = { liveGrad ->
                        onPickGradient(liveGrad)
                        gradAngleCtrl.setValue(extractGradientAngle(liveGrad))
                    },
                    onCancel = {
                        onPickGradient(prevGrad)
                        gradAngleCtrl.setValue(extractGradientAngle(prevGrad))
                    },
                    onConfirm = { g ->
                        JsonPresetCodec.saveCustomGradient(context, g)
                        onPickGradient(g)
                        refreshUi()
                        swatchScroll.post { swatchScroll.smoothScrollTo(0, 0) }
                    }
                )
            } else {
                val prevCol = currentColor()
                Dialogs.showColorPickerDialog(
                    context = context,
                    initialColor = prevCol,
                    project = getProject(),
                    onLiveChange = { liveCol -> onPickColor(liveCol) },
                    onCancel = { onPickColor(prevCol) },
                    onConfirm = { picked ->
                        JsonPresetCodec.saveCustomColor(context, picked)
                        onPickColor(picked)
                        refreshUi()
                        swatchScroll.post { swatchScroll.smoothScrollTo(0, 0) }
                    }
                )
            }
        }
    }

    swatchOuterRow.addView(stripFrame)
    swatchOuterRow.addView(plusBtn)
    colorBox.addView(swatchOuterRow)
    colorBox.addView(gradAngleWrap)

    gradAngleCtrl = addPixelLabSlider(
        gradAngleWrap,
        "gradient angle",
        0,
        360,
        extractGradientAngle(currentGradient()),
        { "${it}°" }
    ) { ang ->
        onPickGradient(withRotatedGradientAngle(currentGradient(), ang))
    }

    refreshUi = {
        val r = dp(4).toFloat()
        val offBg = ThemeManager.cardBg(d)
        val mode = when {
            isAutoMode() -> 0
            isGradientMode() -> 2
            else -> 1
        }
        btnAuto.background = GradientDrawable().apply {
            setColor(if (mode == 0) segAccent else offBg)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        btnAuto.setTextColor(if (mode == 0) Color.WHITE else segAccent)

        btnColor.setBackgroundColor(if (mode == 1) segAccent else offBg)
        btnColor.setTextColor(if (mode == 1) Color.WHITE else segAccent)

        btnGrad.background = GradientDrawable().apply {
            setColor(if (mode == 2) segAccent else offBg)
            cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
        }
        btnGrad.setTextColor(if (mode == 2) Color.WHITE else segAccent)

        colorBox.visibility = if (mode == 0) View.GONE else View.VISIBLE
        gradAngleWrap.visibility = if (mode == 2) View.VISIBLE else View.GONE

        swatchRow.removeAllViews()
        if (mode == 1) {
            val activeCol = currentColor()
            val allColors = (JsonPresetCodec.loadCustomColors(context) + AppDefaults.defaultColors).distinct()
            for (c in allColors) {
                val isSel = activeCol == c
                swatchRow.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                        setMargins(dp(4), dp(2), dp(4), dp(2))
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(c)
                        setStroke(dp(if (isSel) 3 else 1), if (isSel) Color.WHITE else Color.parseColor("#64748B"))
                    }
                    setOnClickListener {
                        onPickColor(c)
                        refreshUi()
                    }
                })
            }
        } else if (mode == 2) {
            val activeGrad = currentGradient()
            val activeKey = JsonPresetCodec.gradToWebJson(activeGrad).toString()
            gradAngleCtrl.setValue(extractGradientAngle(activeGrad))
            val allGrads = JsonPresetCodec.loadCustomGradients(context) + AppDefaults.defaultGradients
            for (g in allGrads) {
                val isSel = JsonPresetCodec.gradToWebJson(g).toString() == activeKey
                swatchRow.addView(createGradDot(g, isSel) {
                    onPickGradient(g)
                    refreshUi()
                })
            }
        }
    }

    btnAuto.setOnClickListener {
        onSelectAuto()
        refreshUi()
    }
    btnColor.setOnClickListener {
        onSelectColorMode()
        refreshUi()
    }
    btnGrad.setOnClickListener {
        onSelectGradientMode()
        refreshUi()
    }
    refreshUi()
    return container
}

internal fun ToolPanelHost.buildCompactSliderBar(
    label: String,
    min: Int,
    max: Int,
    current: Int,
    defaultVal: Int,
    formatValue: (Int) -> String,
    onLiveChange: (Int) -> Unit,
    onStopTracking: (() -> Unit)? = null,
    compactInline: Boolean = false
): LinearLayout {
    val d = isDark()
    val accent = Color.parseColor("#2F6BFF")
    val row = LinearLayout(context).apply {
        orientation = if (compactInline) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(if (compactInline) 0 else 2), dp(4), dp(if (compactInline) 0 else 2))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
    }

    val tvLabel = TextView(context).apply {
        text = label
        textSize = if (compactInline) 11f else 11.5f
        setTextColor(ThemeManager.textSecondary(d))
        if (!compactInline) {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        } else {
            setPadding(dp(2), 0, dp(6), 0)
        }
    }
    val tvVal = TextView(context).apply {
        text = formatValue(current.coerceIn(min, max))
        textSize = if (compactInline) 11.5f else 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(accent)
        if (compactInline) {
            setPadding(dp(4), 0, dp(2), 0)
        }
    }
    if (!compactInline) {
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(2))
        }
        headerRow.addView(tvLabel)
        headerRow.addView(tvVal)
        row.addView(headerRow)
    }

    val ctrlRow = if (compactInline) row else LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val range = (max - min).coerceAtLeast(1)
    var valueState = current.coerceIn(min, max)

    val seek = SeekBar(context).apply {
        this.max = range
        this.progress = valueState - min
        minimumHeight = 0
        thumbTintList = ColorStateList.valueOf(accent)
        progressTintList = ColorStateList.valueOf(accent)
        progressBackgroundTintList = ColorStateList.valueOf(ThemeManager.seekTrackColor(d))
        layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f)
    }

    val btnMinus = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
        background = ThemeManager.circleButtonDrawable(context, d)
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(R.drawable.ic_minus)
        setColorFilter(ThemeManager.textPrimary(d))
        setPadding(dp(6), dp(6), dp(6), dp(6))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener {
            val next = (valueState - 1).coerceIn(min, max)
            valueState = next
            seek.progress = next - min
            tvVal.text = formatValue(next)
            onLiveChange(next)
            onStopTracking?.invoke()
        }
    }

    val btnPlus = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
        background = ThemeManager.circleButtonDrawable(context, d)
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(R.drawable.ic_plus_simple)
        setColorFilter(ThemeManager.textPrimary(d))
        setPadding(dp(6), dp(6), dp(6), dp(6))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener {
            val next = (valueState + 1).coerceIn(min, max)
            valueState = next
            seek.progress = next - min
            tvVal.text = formatValue(next)
            onLiveChange(next)
            onStopTracking?.invoke()
        }
    }

    val btnResetVal = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginStart = dp(4) }
        background = ThemeManager.circleButtonDrawable(context, d)
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(R.drawable.ic_reset)
        setColorFilter(ThemeManager.textPrimary(d))
        setPadding(dp(6), dp(6), dp(6), dp(6))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener {
            ThemeManager.animateResetSpin(this)
            val next = defaultVal.coerceIn(min, max)
            valueState = next
            seek.progress = next - min
            tvVal.text = formatValue(next)
            onLiveChange(next)
            onStopTracking?.invoke()
        }
    }

    seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
            val v = min + progress
            valueState = v
            tvVal.text = formatValue(v)
            if (fromUser) onLiveChange(v)
        }
        override fun onStartTrackingTouch(sb: SeekBar?) {
            sb?.parent?.requestDisallowInterceptTouchEvent(true)
            RenderCacheManager.setInteractiveDrag(true)
        }
        override fun onStopTrackingTouch(sb: SeekBar?) {
            sb?.parent?.requestDisallowInterceptTouchEvent(false)
            RenderCacheManager.setInteractiveDrag(false)
            onStopTracking?.invoke()
        }
    })

    if (compactInline) {
        ctrlRow.addView(tvLabel)
        ctrlRow.addView(btnMinus)
        ctrlRow.addView(seek)
        ctrlRow.addView(btnPlus)
        ctrlRow.addView(tvVal)
        ctrlRow.addView(btnResetVal)
    } else {
        ctrlRow.addView(btnMinus)
        ctrlRow.addView(seek)
        ctrlRow.addView(btnPlus)
        ctrlRow.addView(btnResetVal)
        row.addView(ctrlRow)
    }
    return row
}

internal fun ToolPanelHost.styleStripTile(tile: LinearLayout, active: Boolean, enabled: Boolean = true) {
    val d = isDark()
    val accent = if (d) Color.parseColor("#2F6BFF") else Color.parseColor("#1677E8")
    val inactiveTint = ThemeManager.iconInactive(d)
    val activeTint = if (d) Color.WHITE else accent
    tile.alpha = if (enabled) 1f else 0.4f
    tile.isEnabled = enabled
    tile.isClickable = enabled
    tile.background = if (active) {
        GradientDrawable().apply {
            setColor(ThemeManager.selectedStripBubble(d))
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), accent)
        }
    } else null
    (tile.getChildAt(0) as? ImageView)?.setColorFilter(if (active) activeTint else inactiveTint)
    (tile.getChildAt(1) as? TextView)?.setTextColor(if (active) activeTint else inactiveTint)
}

internal fun ToolPanelHost.buildStripTile(
    iconRes: Int,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
): LinearLayout {
    val tile = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        minimumWidth = dp(70)
        setPadding(dp(10), dp(7), dp(10), dp(6))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(64)
        ).apply { marginEnd = dp(5) }

        addView(ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(iconRes)
        })
        addView(TextView(context).apply {
            text = label
            textSize = 10.5f
            isSingleLine = true
            maxLines = 1
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        })
        setOnClickListener {
            if (isEnabled) onClick()
        }
    }
    styleStripTile(tile, active, enabled)
    return tile
}
