package com.tzeronehub.imagetools.tzphotoedit.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzeronehub.imagetools.tzphotoedit.R
import com.tzeronehub.imagetools.tzphotoedit.engine.AdvanceImageResampler
import com.tzeronehub.imagetools.tzphotoedit.engine.BrushEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.GridGuideMath
import com.tzeronehub.imagetools.tzphotoedit.engine.RenderCacheManager
import com.tzeronehub.imagetools.tzphotoedit.engine.ShapePathBuilder
import com.tzeronehub.imagetools.tzphotoedit.engine.ShapeToImageExporter
import com.tzeronehub.imagetools.tzphotoedit.model.AdvanceSizeSettings
import com.tzeronehub.imagetools.tzphotoedit.model.BoundedShapeLabel
import com.tzeronehub.imagetools.tzphotoedit.model.GridState
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object AdvanceDialogs {

    private fun accentColor(ctx: Context): Int = ThemeManager.accentPrimary(ThemeManager.isDark(ctx))
    private fun accentBlueColor(ctx: Context): Int = ThemeManager.accentBlue(ThemeManager.isDark(ctx))
    private fun slateTextColor(ctx: Context): Int = ThemeManager.textPrimary(ThemeManager.isDark(ctx))
    private fun mutedTextColor(ctx: Context): Int = ThemeManager.textSecondary(ThemeManager.isDark(ctx))
    private fun surfaceBgColor(ctx: Context): Int = ThemeManager.panelSecondaryBg(ThemeManager.isDark(ctx))
    private fun borderStrokeColor(ctx: Context): Int = ThemeManager.borderColor(ThemeManager.isDark(ctx))

    private fun dp(ctx: Context, v: Int): Int =
        (v * ctx.resources.displayMetrics.density).roundToInt()

    private fun styleBoxInput(ctx: Context): GradientDrawable =
        ThemeManager.inputDrawable(ctx, ThemeManager.isDark(ctx), 7)

    private fun applyTealSwitch(sw: SwitchMaterial) {
        ThemeManager.applySwitchTheme(sw, ThemeManager.isDark(sw.context))
    }

    // =========================================================================
    // 1. ADVANCE IMAGE SIZE DIALOG (matching reference HTML #tabImgSize)
    // =========================================================================

    fun showAdvanceImageSizeDialog(
        context: Context,
        project: ProjectState,
        applyCanvasResize: Boolean = true,
        initialSettings: AdvanceSizeSettings? = null,
        fixedHeight: Int? = null,
        onApplied: (ProjectState) -> Unit
    ) {
        val origW = project.width.coerceAtLeast(1)
        val origH = project.height.coerceAtLeast(1)
        val origDpi = project.dpi.coerceIn(1f, 99999f)
        val seedAdv = initialSettings ?: project.advanceSize

        var pw = (initialSettings?.width ?: origW).coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM).toFloat()
        var ph = (initialSettings?.height ?: origH).coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM).toFloat()
        var res = (initialSettings?.dpi ?: origDpi).coerceIn(1f, 99999f)
        var anchorPw = pw
        var anchorPh = ph
        var anchorRes = res
        var link = true
        var resample = seedAdv?.resample ?: true
        var unit = AdvanceImageResampler.SizeUnit.PX
        var resUnit = AdvanceImageResampler.ResUnit.PPI
        var method = seedAdv?.let { adv ->
            AdvanceImageResampler.ResampleMethod.entries.find { it.code == adv.methodCode }
        } ?: AdvanceImageResampler.ResampleMethod.AUTO
        var reduceNoise = (seedAdv?.reduceNoisePct ?: 0).coerceIn(0, 100)
        var fitKey = seedAdv?.fitKey ?: "orig"
        var syncing = false

        fun syncAnchorToCurrent() {
            anchorPw = pw
            anchorPh = ph
            anchorRes = res
        }

        val dark = ThemeManager.isDark(context)
        val accentBlue = accentBlueColor(context)
        val slateText = slateTextColor(context)
        val mutedText = mutedTextColor(context)
        val borderStroke = borderStrokeColor(context)
        val cardBgCol = ThemeManager.cardBg(dark)
        val bracketColW = dp(context, 36)
        val innerLabelW = dp(context, 72)
        val labelColW = bracketColW + innerLabelW
        val unitColW = dp(context, 102)
        val fieldH = dp(context, 42)

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(context, 2), 0, dp(context, 2))
        }

        fun makeRightLabel(textStr: String, widthPx: Int = labelColW, singleLine: Boolean = true): TextView {
            return TextView(context).apply {
                text = textStr
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(mutedText)
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                maxLines = if (singleLine) 1 else 2
                setPadding(0, 0, dp(context, 6), 0)
                layoutParams = LinearLayout.LayoutParams(widthPx, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
        }

        fun makeNumberEdit(): EditText = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            textSize = 13.5f
            setTextColor(slateText)
            setHintTextColor(mutedText)
            background = styleBoxInput(context)
            setPadding(dp(context, 8), dp(context, 6), dp(context, 8), dp(context, 6))
            isSingleLine = true
            maxLines = 1
            minHeight = fieldH
            minimumHeight = fieldH
            imeOptions = EditorInfo.IME_ACTION_DONE
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
        }

        lateinit var updateUiRef: (Boolean) -> Unit

        // Row 1: Image Size: [1.63M (was ...)]      [Reset Gear]
        val rowImgSize = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 10) }
        }
        val tvMbInfo = TextView(context).apply {
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnReset = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 32), dp(context, 32))
            background = ThemeManager.circleButtonDrawable(context, dark)
            setImageResource(R.drawable.ic_reset)
            setColorFilter(slateText)
            setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Reset Image Size"
            ThemeManager.styleOutlineCircleView(this)
        }
        rowImgSize.addView(makeRightLabel("Image Size:"))
        rowImgSize.addView(tvMbInfo)
        rowImgSize.addView(btnReset)
        content.addView(rowImgSize)

        // Row 2: Dimensions: [1280 × 1280 px]
        val rowDimInfo = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 10) }
        }
        val tvDimInfo = TextView(context).apply {
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        rowDimInfo.addView(makeRightLabel("Dimensions:"))
        rowDimInfo.addView(tvDimInfo)
        content.addView(rowDimInfo)

        // Row 3: Fit To: [Dropdown]
        val fitRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 12) }
        }
        val fitDropdown = CompactDropdown.create(
            context = context,
            items = AdvanceImageResampler.FIT_PRESETS.map { CompactDropdown.Item(it.key, it.label, it.label) },
            initialId = fitKey,
            triggerTextSizeSp = 13.5f
        ) { item ->
            if (syncing) return@create
            val preset = AdvanceImageResampler.FIT_PRESETS.firstOrNull { it.key == item.id } ?: return@create
            fitKey = preset.key
            when {
                preset.key == "orig" -> {
                    pw = origW.toFloat()
                    ph = origH.toFloat()
                    res = origDpi
                }
                preset.w != null && preset.h != null -> {
                    if (!resample) resample = true
                    pw = preset.w.toFloat()
                    ph = preset.h.toFloat()
                }
            }
            syncAnchorToCurrent()
            updateUiRef(true)
        }
        fitDropdown.trigger.minimumHeight = fieldH
        fitDropdown.trigger.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        fitRow.addView(makeRightLabel("Fit To:"))
        fitRow.addView(fitDropdown.trigger)
        content.addView(fitRow)

        // Grouped .grp block: Left U-Bracket + Circular Link Toggle spanning Width & Height, plus Resolution aligned below
        val grpSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 12) }
        }

        val whRowWrap = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 10) }
        }

        val bracketCol = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(bracketColW, LinearLayout.LayoutParams.MATCH_PARENT)
        }
        val bracketLineView = object : View(context) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = 1.6f * resources.displayMetrics.density
            }
            private val armPath = Path()
            override fun onDraw(canvas: Canvas) {
                val h = height.toFloat()
                val w = width.toFloat()
                if (h <= 4f || w <= 4f) return
                p.color = mutedText
                p.alpha = 185
                val leftX = w * 0.5f
                val topY = (h * 0.23f).coerceAtLeast(dp(context, 10).toFloat())
                val botY = (h * 0.77f).coerceAtLeast(topY + 8f)
                val rightX = w - dp(context, 2).toFloat()
                val rad = dp(context, 6).toFloat().coerceAtMost((rightX - leftX) * 0.5f)
                val cy = h * 0.5f
                val gapHalf = dp(context, 16).toFloat()

                armPath.reset()
                armPath.moveTo(rightX, topY)
                armPath.lineTo(leftX + rad, topY)
                armPath.quadTo(leftX, topY, leftX, topY + rad)
                armPath.lineTo(leftX, (cy - gapHalf).coerceAtLeast(topY + rad))
                canvas.drawPath(armPath, p)

                armPath.reset()
                armPath.moveTo(leftX, (cy + gapHalf).coerceAtMost(botY - rad))
                armPath.lineTo(leftX, botY - rad)
                armPath.quadTo(leftX, botY, leftX + rad, botY)
                armPath.lineTo(rightX, botY)
                canvas.drawPath(armPath, p)
            }
        }.apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val btnLink = ImageButton(context).apply {
            val sz = dp(context, 28)
            layoutParams = android.widget.FrameLayout.LayoutParams(sz, sz, Gravity.CENTER)
            setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Constrain proportions"
            ThemeManager.styleOutlineCircleView(this)
        }
        fun syncLinkButtonUi() {
            btnLink.setImageResource(if (link) R.drawable.ic_link else R.drawable.ic_link_off)
            btnLink.setColorFilter(if (link) accentBlue else mutedText)
            btnLink.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(cardBgCol)
                setStroke(dp(context, 1), if (link) accentBlue else borderStroke)
            }
        }
        syncLinkButtonUi()
        bracketCol.addView(bracketLineView)
        bracketCol.addView(btnLink)

        val whFieldsCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val etW = makeNumberEdit()
        val etH = makeNumberEdit()

        val allUnits = AdvanceImageResampler.SizeUnit.entries
        fun sizeUnitDisplayLabel(u: AdvanceImageResampler.SizeUnit): String = when (u) {
            AdvanceImageResampler.SizeUnit.CM -> "cm"
            AdvanceImageResampler.SizeUnit.MM -> "mm"
            else -> u.label
        }
        fun buildUnitItems(canResample: Boolean) = allUnits.map { u ->
            val en = canResample || (u != AdvanceImageResampler.SizeUnit.PX && u != AdvanceImageResampler.SizeUnit.PCT)
            CompactDropdown.Item(u.name, u.label, sizeUnitDisplayLabel(u), enabled = en)
        }

        val ddUnitW = CompactDropdown.create(
            context = context,
            items = buildUnitItems(resample),
            initialId = unit.name,
            align = CompactDropdown.PopupAlign.END,
            triggerTextSizeSp = 12.5f
        ) { item ->
            if (syncing) return@create
            val picked = allUnits.firstOrNull { it.name == item.id } ?: return@create
            if (!resample && (picked == AdvanceImageResampler.SizeUnit.PX || picked == AdvanceImageResampler.SizeUnit.PCT)) {
                updateUiRef(true)
                return@create
            }
            unit = picked
            updateUiRef(true)
        }
        val ddUnitH = CompactDropdown.create(
            context = context,
            items = buildUnitItems(resample),
            initialId = unit.name,
            align = CompactDropdown.PopupAlign.END,
            triggerTextSizeSp = 12.5f
        ) { item ->
            if (syncing) return@create
            val picked = allUnits.firstOrNull { it.name == item.id } ?: return@create
            if (!resample && (picked == AdvanceImageResampler.SizeUnit.PX || picked == AdvanceImageResampler.SizeUnit.PCT)) {
                updateUiRef(true)
                return@create
            }
            unit = picked
            updateUiRef(true)
        }

        fun makeGrpFieldRow(label: String, edit: EditText, unitTrigger: LinearLayout, bottomGapDp: Int): LinearLayout {
            return LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(context, bottomGapDp) }
                addView(makeRightLabel(label, innerLabelW))
                edit.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(context, 6)
                }
                addView(edit)
                unitTrigger.minimumHeight = fieldH
                unitTrigger.layoutParams = LinearLayout.LayoutParams(unitColW, LinearLayout.LayoutParams.WRAP_CONTENT)
                addView(unitTrigger)
            }
        }

        whFieldsCol.addView(makeGrpFieldRow("Width:", etW, ddUnitW.trigger, 10))
        whFieldsCol.addView(makeGrpFieldRow("Height:", etH, ddUnitH.trigger, 0))
        whRowWrap.addView(bracketCol)
        whRowWrap.addView(whFieldsCol)
        grpSection.addView(whRowWrap)

        // Resolution Row aligned in column 2 directly below Height:
        val resRowWrap = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        resRowWrap.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(bracketColW, dp(context, 1))
        })
        val etRes = makeNumberEdit()
        val resUnits = AdvanceImageResampler.ResUnit.entries
        val ddResUnit = CompactDropdown.create(
            context = context,
            items = resUnits.map {
                val shortDisp = if (it == AdvanceImageResampler.ResUnit.PPI) "Pixels/in" else "Pixels/cm"
                CompactDropdown.Item(it.name, it.label, shortDisp)
            },
            initialId = resUnit.name,
            align = CompactDropdown.PopupAlign.END,
            triggerTextSizeSp = 12.5f
        ) { item ->
            if (syncing) return@create
            resUnit = resUnits.firstOrNull { it.name == item.id } ?: return@create
            updateUiRef(true)
        }
        val resFieldsInner = makeGrpFieldRow("Resolution:", etRes, ddResUnit.trigger, 0).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        resRowWrap.addView(resFieldsInner)
        grpSection.addView(resRowWrap)
        content.addView(grpSection)

        // Row: [x] Resample: | Method Dropdown
        val resampRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 12) }
        }
        val resampLabelWrap = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(context, 6), 0)
            layoutParams = LinearLayout.LayoutParams(labelColW, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val cbResample = CheckBox(context).apply {
            isChecked = resample
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            scaleX = 0.88f
            scaleY = 0.88f
            buttonTintList = ColorStateList.valueOf(accentBlue)
            setPadding(0, 0, 0, 0)
        }
        val tvResampleLbl = TextView(context).apply {
            text = "Resample:"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            setTextColor(mutedText)
            setOnClickListener { cbResample.performClick() }
        }
        resampLabelWrap.addView(cbResample)
        resampLabelWrap.addView(tvResampleLbl)

        val methods = AdvanceImageResampler.ResampleMethod.entries
        val ddMethod = CompactDropdown.create(
            context = context,
            items = methods.map { CompactDropdown.Item(it.name, it.label, it.label) },
            initialId = method.name,
            triggerTextSizeSp = 13.5f
        ) { item ->
            if (syncing) return@create
            method = methods.firstOrNull { it.name == item.id } ?: return@create
            updateUiRef(false)
        }
        ddMethod.trigger.minimumHeight = fieldH
        ddMethod.trigger.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        resampRow.addView(resampLabelWrap)
        resampRow.addView(ddMethod.trigger)
        content.addView(resampRow)

        // Row: Reduce Noise: [SeekBar] [50] [%]
        val noiseRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 6) }
        }
        noiseRow.addView(makeRightLabel("Reduce\nNoise:", singleLine = false))

        val sbNoise = SeekBar(context).apply {
            max = 100
            progress = 0
            ThemeManager.applySeekBarTheme(this, dark)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(context, 8)
            }
        }
        val etNoise = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 13.5f
            setTextColor(slateText)
            background = styleBoxInput(context)
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            minHeight = fieldH
            minimumHeight = fieldH
            imeOptions = EditorInfo.IME_ACTION_DONE
            setText("0")
            setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
            layoutParams = LinearLayout.LayoutParams(dp(context, 52), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(context, 4)
            }
        }
        val tvNoisePct = TextView(context).apply {
            text = "%"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(mutedText)
        }
        noiseRow.addView(sbNoise)
        noiseRow.addView(etNoise)
        noiseRow.addView(tvNoisePct)
        content.addView(noiseRow)

        fun updateUiFromState(updateInputs: Boolean = true) {
            syncing = true
            val rw = pw.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
            val rh = ph.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
            val curMb = AdvanceImageResampler.formatMegabytes(rw, rh)
            val origMb = AdvanceImageResampler.formatMegabytes(origW, origH)
            tvMbInfo.text = if (rw != origW || rh != origH) {
                "$curMb (was $origMb)"
            } else {
                curMb
            }
            tvDimInfo.text = "$rw × $rh px"

            if (!resample && (unit == AdvanceImageResampler.SizeUnit.PX || unit == AdvanceImageResampler.SizeUnit.PCT)) {
                unit = AdvanceImageResampler.SizeUnit.IN
            }
            val uItems = buildUnitItems(resample)
            ddUnitW.setItems(uItems, unit.name)
            ddUnitH.setItems(uItems, unit.name)

            if (updateInputs) {
                val wDisp = AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(pw, unit, origW, res), unit)
                val hDisp = AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(ph, unit, origH, res), unit)
                if (etW.text.toString() != wDisp) etW.setText(wDisp)
                if (etH.text.toString() != hDisp) etH.setText(hDisp)

                val resDispVal = if (resUnit == AdvanceImageResampler.ResUnit.PPI) res else res / 2.54f
                val resDisp = String.format(Locale.US, "%.2f", resDispVal).trimEnd('0').trimEnd('.')
                if (etRes.text.toString() != resDisp) etRes.setText(resDisp)
            }

            fitDropdown.selectById(fitKey, notify = false)
            cbResample.isChecked = resample
            ddMethod.isEnabled = resample
            ddMethod.selectById(method.name, notify = false)
            ddResUnit.selectById(resUnit.name, notify = false)

            val noiseOn = resample
            sbNoise.isEnabled = noiseOn
            etNoise.isEnabled = noiseOn
            noiseRow.alpha = if (noiseOn) 1f else 0.45f
            if (sbNoise.progress != reduceNoise) sbNoise.progress = reduceNoise
            val noiseStr = reduceNoise.toString()
            if (etNoise.text.toString() != noiseStr) etNoise.setText(noiseStr)
            syncing = false
        }
        updateUiRef = ::updateUiFromState

        btnLink.setOnClickListener {
            link = !link
            syncLinkButtonUi()
        }

        btnReset.setOnClickListener {
            ThemeManager.animateResetSpin(btnReset)
            pw = origW.toFloat()
            ph = origH.toFloat()
            res = origDpi
            syncAnchorToCurrent()
            fitKey = "orig"
            resample = true
            method = AdvanceImageResampler.ResampleMethod.AUTO
            reduceNoise = 0
            updateUiFromState(true)
        }

        etW.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val v = s?.toString()?.toFloatOrNull() ?: return
                if (v <= 0f) return
                if (!resample) {
                    res = (pw / AdvanceImageResampler.toInches(v, unit).coerceAtLeast(1e-4f)).coerceIn(1f, 99999f)
                    syncAnchorToCurrent()
                    syncing = true
                    val hDisp = AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(ph, unit, origH, res), unit)
                    etH.setText(hDisp)
                    val resDispVal = if (resUnit == AdvanceImageResampler.ResUnit.PPI) res else res / 2.54f
                    etRes.setText(String.format(Locale.US, "%.2f", resDispVal).trimEnd('0').trimEnd('.'))
                    syncing = false
                    return
                }
                val aspect = (anchorPw / anchorPh.coerceAtLeast(1f)).takeIf { it > 0.01f }
                    ?: (origW.toFloat() / origH.toFloat())
                val rawEdited = AdvanceImageResampler.fromUnit(v, unit, origW, res)
                val (newW, newH) = AdvanceImageResampler.computeAspectLockedResize(
                    editedPx = rawEdited,
                    editIsWidth = true,
                    link = link,
                    aspect = aspect,
                    fallbackOtherPx = ph
                )
                pw = newW
                ph = newH
                syncAnchorToCurrent()
                fitKey = "custom"
                syncing = true
                val hDisp = AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(ph, unit, origH, res), unit)
                etH.setText(hDisp)
                val rw = pw.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
                val rh = ph.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
                val curMb = AdvanceImageResampler.formatMegabytes(rw, rh)
                val origMb = AdvanceImageResampler.formatMegabytes(origW, origH)
                tvMbInfo.text = if (rw != origW || rh != origH) "$curMb (was $origMb)" else curMb
                tvDimInfo.text = "$rw × $rh px"
                fitDropdown.selectById("custom", notify = false)
                syncing = false
            }
        })

        etH.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val v = s?.toString()?.toFloatOrNull() ?: return
                if (v <= 0f) return
                if (!resample) {
                    res = (ph / AdvanceImageResampler.toInches(v, unit).coerceAtLeast(1e-4f)).coerceIn(1f, 99999f)
                    syncAnchorToCurrent()
                    syncing = true
                    val wDisp = AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(pw, unit, origW, res), unit)
                    etW.setText(wDisp)
                    val resDispVal = if (resUnit == AdvanceImageResampler.ResUnit.PPI) res else res / 2.54f
                    etRes.setText(String.format(Locale.US, "%.2f", resDispVal).trimEnd('0').trimEnd('.'))
                    syncing = false
                    return
                }
                val aspect = (anchorPw / anchorPh.coerceAtLeast(1f)).takeIf { it > 0.01f }
                    ?: (origW.toFloat() / origH.toFloat())
                val rawEdited = AdvanceImageResampler.fromUnit(v, unit, origH, res)
                val (newW, newH) = AdvanceImageResampler.computeAspectLockedResize(
                    editedPx = rawEdited,
                    editIsWidth = false,
                    link = link,
                    aspect = aspect,
                    fallbackOtherPx = pw
                )
                pw = newW
                ph = newH
                syncAnchorToCurrent()
                fitKey = "custom"
                syncing = true
                val wDisp = AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(pw, unit, origW, res), unit)
                etW.setText(wDisp)
                val rw = pw.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
                val rh = ph.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
                val curMb = AdvanceImageResampler.formatMegabytes(rw, rh)
                val origMb = AdvanceImageResampler.formatMegabytes(origW, origH)
                tvMbInfo.text = if (rw != origW || rh != origH) "$curMb (was $origMb)" else curMb
                tvDimInfo.text = "$rw × $rh px"
                fitDropdown.selectById("custom", notify = false)
                syncing = false
            }
        })

        etRes.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val v = s?.toString()?.toFloatOrNull() ?: return
                if (v <= 0f) return
                val newRes = (if (resUnit == AdvanceImageResampler.ResUnit.PPI) v else v * 2.54f).coerceIn(1f, 99999f)
                var resScaledClamped = false
                if (resample) {
                    val resScaled = AdvanceImageResampler.computeResolutionChange(
                        anchorW = anchorPw,
                        anchorH = anchorPh,
                        anchorDpi = anchorRes,
                        newDpi = newRes,
                        resample = true
                    )
                    pw = resScaled.widthPx
                    ph = resScaled.heightPx
                    resScaledClamped = resScaled.clamped
                    fitKey = if (
                        pw.roundToInt() == origW &&
                        ph.roundToInt() == origH &&
                        kotlin.math.abs(newRes - origDpi) < 0.01f
                    ) "orig" else "custom"
                }
                res = newRes
                syncing = true
                if (!resample || resScaledClamped || unit == AdvanceImageResampler.SizeUnit.PX || unit == AdvanceImageResampler.SizeUnit.PCT) {
                    etW.setText(AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(pw, unit, origW, res), unit))
                    etH.setText(AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(ph, unit, origH, res), unit))
                }
                val rw = pw.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
                val rh = ph.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
                val curMb = AdvanceImageResampler.formatMegabytes(rw, rh)
                val origMb = AdvanceImageResampler.formatMegabytes(origW, origH)
                tvMbInfo.text = if (rw != origW || rh != origH) "$curMb (was $origMb)" else curMb
                tvDimInfo.text = "$rw × $rh px"
                fitDropdown.selectById(fitKey, notify = false)
                syncing = false
            }
        })

        cbResample.setOnCheckedChangeListener { _, checked ->
            if (syncing) return@setOnCheckedChangeListener
            resample = checked
            if (!checked) {
                pw = origW.toFloat()
                ph = origH.toFloat()
            }
            syncAnchorToCurrent()
            updateUiFromState(true)
        }

        sbNoise.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || syncing) return
                syncing = true
                reduceNoise = progress
                etNoise.setText(progress.toString())
                syncing = false
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {
                sb?.parent?.requestDisallowInterceptTouchEvent(true)
            }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                sb?.parent?.requestDisallowInterceptTouchEvent(false)
            }
        })

        etNoise.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val raw = s?.toString()?.trim().orEmpty()
                if (raw.isEmpty()) {
                    syncing = true
                    reduceNoise = 0
                    sbNoise.progress = 0
                    syncing = false
                    return
                }
                val parsed = raw.toIntOrNull() ?: return
                val clamped = parsed.coerceIn(0, 100)
                syncing = true
                reduceNoise = clamped
                sbNoise.progress = clamped
                if (parsed != clamped) {
                    etNoise.setText(clamped.toString())
                    etNoise.setSelection(etNoise.text.length)
                }
                syncing = false
            }
        })

        updateUiFromState(true)

        val mainHandler = Handler(Looper.getMainLooper())

        fun applyAndClose(d: Dialog) {
            val targetW = pw.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
            val targetH = ph.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
            val savedAdv = AdvanceSizeSettings(
                width = targetW,
                height = targetH,
                dpi = res,
                resample = resample,
                methodCode = method.code,
                reduceNoisePct = reduceNoise,
                fitKey = fitKey
            )
            if (!applyCanvasResize) {
                d.dismiss()
                onApplied(project.copy(advanceSize = savedAdv))
                return
            }
            if (!resample || (targetW == origW && targetH == origH && reduceNoise <= 0)) {
                d.dismiss()
                val updated = AdvanceImageResampler.applyAdvanceResize(context, project, targetW, targetH, res, resample, method, reduceNoise)
                onApplied(updated.copy(advanceSize = savedAdv))
            } else {
                d.dismiss()
                val msg = if (targetW == origW && targetH == origH) {
                    "Applying noise reduction..."
                } else {
                    "Resampling to ${targetW}×${targetH}..."
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                val appCtx = context.applicationContext
                RenderCacheManager.renderExecutor.execute {
                    val updated = AdvanceImageResampler.applyAdvanceResize(
                        appCtx,
                        project,
                        targetW,
                        targetH,
                        res,
                        resample,
                        method,
                        reduceNoise
                    )
                    mainHandler.post {
                        val act = context as? android.app.Activity
                        if (act != null && (act.isDestroyed || act.isFinishing)) return@post
                        onApplied(updated.copy(advanceSize = savedAdv))
                    }
                }
            }
        }

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = "Advanced Image Size",
            isNested = !applyCanvasResize,
            fixedHeight = fixedHeight,
            scrollableBody = true,
            maxHeightFrac = 0.88f,
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction("OK", ThemeManager.accentPrimary(dark)) { d ->
                    applyAndClose(d)
                }
            )
        ) { body, _ ->
            body.addView(content)
        }
        scaffold.dialog.show()
    }

    // =========================================================================
    // 2. GRID & MAGNETIC SNAP SETTINGS DIALOG (HTML #tabGrid)
    // =========================================================================

    fun showGridSnapSettingsDialog(
        context: Context,
        initialGrid: GridState,
        project: ProjectState,
        selectedGuideIsHorizontal: Boolean = true,
        selectedGuideIndex: Int = -1,
        initialAdvancedGrid: Boolean = false,
        onAdvancedGridChange: ((Boolean) -> Unit)? = null,
        onLiveChange: (GridState) -> Unit,
        onConfirm: (GridState) -> Unit
    ) {
        var state = initialGrid
        var advGrid = initialAdvancedGrid
        var committed = false
        lateinit var scaffold: ThemeManager.UnifiedPopupScaffold

        var curGuideHoriz = selectedGuideIsHorizontal
        var curGuideIdx = selectedGuideIndex
        fun normalizeActiveGuide() {
            val (nh, ni) = GridGuideMath.normalizeActiveGuide(state, curGuideHoriz, curGuideIdx)
            curGuideHoriz = nh
            curGuideIdx = ni
        }
        normalizeActiveGuide()

        val dark = ThemeManager.isDark(context)
        val accentBlue = accentBlueColor(context)
        val slateText = slateTextColor(context)
        val mutedText = mutedTextColor(context)
        val borderStroke = borderStrokeColor(context)
        val dangerCol = ThemeManager.dangerColor(dark)

        val btnReset = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 32), dp(context, 32))
            background = ThemeManager.circleButtonDrawable(context, dark)
            setImageResource(R.drawable.ic_reset)
            setColorFilter(slateText)
            setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            ThemeManager.styleOutlineCircleView(this)
        }

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        var syncingGridUi = false
        var syncAllControlsHook: (() -> Unit)? = null

        fun update(next: GridState, syncControls: Boolean = true) {
            state = next
            normalizeActiveGuide()
            onLiveChange(next)
            if (syncControls) syncAllControlsHook?.invoke()
        }

        fun makeSwitchRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit): SwitchMaterial {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 6))
            }
            row.addView(TextView(context).apply {
                text = label
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(slateText)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val sw = SwitchMaterial(context).apply {
                isChecked = checked
                applyTealSwitch(this)
                setOnCheckedChangeListener { _, isCh ->
                    if (!syncingGridUi) onToggle(isCh)
                }
            }
            row.addView(sw)
            content.addView(row)
            return sw
        }

        val swShowGrid = makeSwitchRow("Show Grid Overlay", state.enabled) { en -> update(state.copy(enabled = en), false) }
        val swShowGuides = makeSwitchRow("Show Guides", state.showGuides) { sg -> update(state.copy(showGuides = sg), false) }
        val swShowPixelGrid = makeSwitchRow("Show Pixel Grid Mesh", state.showPixelGrid) { pg -> update(state.copy(showPixelGrid = pg), false) }
        val swSnap = makeSwitchRow("Magnetic Snap", state.snap) { sn -> update(state.copy(snap = sn), false) }
        val swArtboardSnap = makeSwitchRow("Artboard Snap", state.artboardSnap) { asn -> update(state.copy(artboardSnap = asn), false) }
        val swAdvGrid = makeSwitchRow("Advanced Grid", advGrid) { en ->
            advGrid = en
            onAdvancedGridChange?.invoke(en)
        }

        // Quick Guide Presets + Axis Clear section (Spec 6: ×H / ×V transferred here)
        val presetSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 8))
        }
        presetSection.addView(TextView(context).apply {
            text = "Guide Presets & Clear Axis"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(mutedText)
            setPadding(0, 0, 0, dp(context, 6))
        })
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun addPresetChip(title: String, onTap: () -> Unit) {
            presetRow.addView(TextView(context).apply {
                text = title
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (title == "Clear") dangerCol else accentBlue)
                gravity = Gravity.CENTER
                isSingleLine = true
                background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
                setPadding(dp(context, 4), dp(context, 6), dp(context, 4), dp(context, 6))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply { marginEnd = dp(context, 4) }
                setOnClickListener { onTap() }
            })
        }
        fun applyPresetCount(count: Int) {
            val (nextGrid, nh, ni) = GridGuideMath.applySymmetricPreset(state, count)
            curGuideHoriz = nh
            curGuideIdx = ni
            update(nextGrid)
        }
        addPresetChip("2×2") { applyPresetCount(2) }
        addPresetChip("3×3") { applyPresetCount(3) }
        addPresetChip("4×4") { applyPresetCount(4) }
        addPresetChip("5×5") { applyPresetCount(5) }
        addPresetChip("Clear") {
            curGuideIdx = -1
            update(state.copy(hGuides = emptyList(), vGuides = emptyList()))
        }
        presetSection.addView(presetRow)

        val axisOpsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(context, 6), 0, 0)
        }
        fun makeAxisChip(label: String, col: Int, marginEndDp: Int = 4, onTap: () -> Unit): TextView {
            return TextView(context).apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(col)
                gravity = Gravity.CENTER
                isSingleLine = true
                background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
                setPadding(dp(context, 4), dp(context, 6), dp(context, 4), dp(context, 6))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(context, marginEndDp)
                }
                setOnClickListener { onTap() }
            }
        }
        val btnAddH = makeAxisChip("+H", slateText) {
            val (nextGrid, nh, ni) = GridGuideMath.applyAxisCount(
                state, horizontal = true, count = state.hGuides.size + 1,
                preferHorizontal = true, currentIndex = state.hGuides.size
            )
            curGuideHoriz = nh
            curGuideIdx = ni
            update(nextGrid)
        }
        val btnSubH = makeAxisChip("-H", slateText) {
            if (state.hGuides.isEmpty()) return@makeAxisChip
            val (nextGrid, nh, ni) = GridGuideMath.applyAxisCount(
                state, horizontal = true, count = state.hGuides.size - 1,
                preferHorizontal = curGuideHoriz, currentIndex = curGuideIdx
            )
            curGuideHoriz = nh
            curGuideIdx = ni
            update(nextGrid)
        }
        val btnClearH = makeAxisChip("×H", dangerCol) {
            if (state.hGuides.isEmpty()) return@makeAxisChip
            val (nextGrid, nh, ni) = GridGuideMath.clearAxis(
                state, horizontal = true, preferHorizontal = curGuideHoriz, currentIndex = curGuideIdx
            )
            curGuideHoriz = nh
            curGuideIdx = ni
            update(nextGrid)
        }
        val btnAddV = makeAxisChip("+V", slateText) {
            val (nextGrid, nh, ni) = GridGuideMath.applyAxisCount(
                state, horizontal = false, count = state.vGuides.size + 1,
                preferHorizontal = false, currentIndex = state.vGuides.size
            )
            curGuideHoriz = nh
            curGuideIdx = ni
            update(nextGrid)
        }
        val btnSubV = makeAxisChip("-V", slateText) {
            if (state.vGuides.isEmpty()) return@makeAxisChip
            val (nextGrid, nh, ni) = GridGuideMath.applyAxisCount(
                state, horizontal = false, count = state.vGuides.size - 1,
                preferHorizontal = curGuideHoriz, currentIndex = curGuideIdx
            )
            curGuideHoriz = nh
            curGuideIdx = ni
            update(nextGrid)
        }
        val btnClearV = makeAxisChip("×V", dangerCol, marginEndDp = 0) {
            if (state.vGuides.isEmpty()) return@makeAxisChip
            val (nextGrid, nh, ni) = GridGuideMath.clearAxis(
                state, horizontal = false, preferHorizontal = curGuideHoriz, currentIndex = curGuideIdx
            )
            curGuideHoriz = nh
            curGuideIdx = ni
            update(nextGrid)
        }
        axisOpsRow.addView(btnAddH)
        axisOpsRow.addView(btnSubH)
        axisOpsRow.addView(btnClearH)
        axisOpsRow.addView(btnAddV)
        axisOpsRow.addView(btnSubV)
        axisOpsRow.addView(btnClearV)
        presetSection.addView(axisOpsRow)
        content.addView(presetSection)

        // Guide Count section (Spec 6: Count transferred from floating bar)
        val countSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 4), dp(context, 2), dp(context, 4), dp(context, 8))
        }
        countSection.addView(TextView(context).apply {
            text = "Guide Count"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(mutedText)
            setPadding(0, 0, 0, dp(context, 4))
        })

        fun makeGuideCountControl(label: String, isHorizontal: Boolean): (Int) -> Unit {
            val maxGuides = 500
            val sliderCap = 50
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(context, 2), 0, dp(context, 6))
            }
            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(context, 4))
            }
            val tvLabel = TextView(context).apply {
                text = label
                textSize = 12.5f
                setTextColor(slateText)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val etCount = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(slateText)
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(dp(context, 6), dp(context, 2), dp(context, 6), dp(context, 2))
                background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
                layoutParams = LinearLayout.LayoutParams(dp(context, 56), dp(context, 28))
            }
            topRow.addView(tvLabel)
            topRow.addView(etCount)

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val sb = SeekBar(context).apply {
                max = sliderCap
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                ThemeManager.applySeekBarTheme(this, dark)
            }

            fun commitAxisCount(rawCount: Int, updateText: Boolean) {
                val c = rawCount.coerceIn(0, GridGuideMath.MAX_GUIDE_COUNT)
                val (nextState, nh, ni) = GridGuideMath.applyAxisCount(
                    state,
                    horizontal = isHorizontal,
                    count = c,
                    preferHorizontal = curGuideHoriz,
                    currentIndex = curGuideIdx
                )
                curGuideHoriz = nh
                curGuideIdx = ni
                syncingGridUi = true
                sb.progress = c.coerceAtMost(sliderCap)
                if (updateText && etCount.text?.toString() != c.toString()) {
                    etCount.setText(c.toString())
                    etCount.setSelection(etCount.text.length)
                }
                syncingGridUi = false
                update(nextState, syncControls = true)
            }

            val btnMinus = TextView(context).apply {
                text = "−"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(slateText)
                gravity = Gravity.CENTER
                background = ThemeManager.circleButtonDrawable(context, dark)
                ThemeManager.styleOutlineCircleView(this)
                layoutParams = LinearLayout.LayoutParams(dp(context, 30), dp(context, 30))
                setOnClickListener {
                    val cur = if (isHorizontal) state.hGuides.size else state.vGuides.size
                    commitAxisCount(cur - 1, true)
                }
            }
            val btnPlus = TextView(context).apply {
                text = "+"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(slateText)
                gravity = Gravity.CENTER
                background = ThemeManager.circleButtonDrawable(context, dark)
                ThemeManager.styleOutlineCircleView(this)
                layoutParams = LinearLayout.LayoutParams(dp(context, 30), dp(context, 30))
                setOnClickListener {
                    val cur = if (isHorizontal) state.hGuides.size else state.vGuides.size
                    commitAxisCount(cur + 1, true)
                }
            }

            etCount.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (syncingGridUi) return
                    val parsed = s?.toString()?.trim()?.toIntOrNull() ?: return
                    val clamped = parsed.coerceIn(0, maxGuides)
                    commitAxisCount(clamped, updateText = (clamped != parsed))
                }
            })
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser && !syncingGridUi) commitAxisCount(p, true)
                }
                override fun onStartTrackingTouch(s: SeekBar?) = Unit
                override fun onStopTrackingTouch(s: SeekBar?) = Unit
            })

            row.addView(btnMinus)
            row.addView(sb)
            row.addView(btnPlus)
            col.addView(topRow)
            col.addView(row)
            countSection.addView(col)

            return { actualCount: Int ->
                val clamped = actualCount.coerceIn(0, maxGuides)
                sb.progress = clamped.coerceAtMost(sliderCap)
                if (etCount.text?.toString() != clamped.toString()) {
                    etCount.setText(clamped.toString())
                }
            }
        }

        val syncHCountUi = makeGuideCountControl("Horizontal Guides", true)
        val syncVCountUi = makeGuideCountControl("Vertical Guides", false)
        content.addView(countSection)

        // Selected Guide Position section (Spec 6: Pos transferred from floating bar)
        val posSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 4), dp(context, 2), dp(context, 4), dp(context, 8))
        }
        val posHdr = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(context, 4))
        }
        val tvPosTitle = TextView(context).apply {
            text = "Guide Position"
            textSize = 12.5f
            setTextColor(slateText)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvPosVal = TextView(context).apply {
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentBlue)
        }
        val btnPrevGuide = TextView(context).apply {
            text = "‹"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            gravity = Gravity.CENTER
            background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 6)
            layoutParams = LinearLayout.LayoutParams(dp(context, 26), dp(context, 24)).apply {
                marginEnd = dp(context, 4)
            }
            setOnClickListener {
                val (nh, ni) = GridGuideMath.stepGuideSelection(state, curGuideHoriz, curGuideIdx, -1)
                curGuideHoriz = nh
                curGuideIdx = ni
                syncAllControlsHook?.invoke()
            }
        }
        val btnNextGuide = TextView(context).apply {
            text = "›"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            gravity = Gravity.CENTER
            background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 6)
            layoutParams = LinearLayout.LayoutParams(dp(context, 26), dp(context, 24)).apply {
                marginEnd = dp(context, 6)
            }
            setOnClickListener {
                val (nh, ni) = GridGuideMath.stepGuideSelection(state, curGuideHoriz, curGuideIdx, +1)
                curGuideHoriz = nh
                curGuideIdx = ni
                syncAllControlsHook?.invoke()
            }
        }
        posHdr.addView(tvPosTitle)
        posHdr.addView(btnPrevGuide)
        posHdr.addView(btnNextGuide)
        posHdr.addView(tvPosVal)
        val posRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sbPos = SeekBar(context).apply {
            max = 98
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            ThemeManager.applySeekBarTheme(this, dark)
        }
        fun applyGuidePositionPct(pct: Int) {
            normalizeActiveGuide()
            val nextState = GridGuideMath.updateGuidePositionPct(state, curGuideHoriz, curGuideIdx, pct)
            if (nextState !== state) {
                update(nextState, syncControls = true)
            }
        }
        val btnPosMinus = TextView(context).apply {
            text = "−"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            gravity = Gravity.CENTER
            background = ThemeManager.circleButtonDrawable(context, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(context, 30), dp(context, 30))
            setOnClickListener {
                val list = if (curGuideHoriz) state.hGuides else state.vGuides
                val curNorm = list.getOrNull(curGuideIdx) ?: return@setOnClickListener
                applyGuidePositionPct((curNorm * 100f).roundToInt() - 1)
            }
        }
        val btnPosPlus = TextView(context).apply {
            text = "+"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            gravity = Gravity.CENTER
            background = ThemeManager.circleButtonDrawable(context, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(context, 30), dp(context, 30))
            setOnClickListener {
                val list = if (curGuideHoriz) state.hGuides else state.vGuides
                val curNorm = list.getOrNull(curGuideIdx) ?: return@setOnClickListener
                applyGuidePositionPct((curNorm * 100f).roundToInt() + 1)
            }
        }
        sbPos.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser && !syncingGridUi) applyGuidePositionPct(p + 1)
            }
            override fun onStartTrackingTouch(s: SeekBar?) = Unit
            override fun onStopTrackingTouch(s: SeekBar?) = Unit
        })
        posRow.addView(btnPosMinus)
        posRow.addView(sbPos)
        posRow.addView(btnPosPlus)
        posSection.addView(posHdr)
        posSection.addView(posRow)
        content.addView(posSection)

        fun makeSlider(
            container: LinearLayout,
            title: String,
            minVal: Int,
            maxVal: Int,
            curVal: Int,
            suffix: String,
            onChanged: (Int) -> Unit
        ): Pair<SeekBar, TextView> {
            val block = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(context, 4), dp(context, 2), dp(context, 4), dp(context, 8))
            }
            val hdr = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            hdr.addView(TextView(context).apply {
                text = title
                textSize = 12.5f
                setTextColor(slateText)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val tvVal = TextView(context).apply {
                text = "$curVal$suffix"
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accentBlue)
            }
            hdr.addView(tvVal)
            val sb = SeekBar(context).apply {
                max = maxVal - minVal
                progress = (curVal - minVal).coerceIn(0, maxVal - minVal)
                ThemeManager.applySeekBarTheme(this, dark)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        val v = minVal + p
                        tvVal.text = "$v$suffix"
                        if (fromUser && !syncingGridUi) onChanged(v)
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) = Unit
                    override fun onStopTrackingTouch(s: SeekBar?) = Unit
                })
            }
            block.addView(hdr)
            block.addView(sb)
            container.addView(block)
            return sb to tvVal
        }

        val (sbSize, _) = makeSlider(content, "Grid Size", 8, 400, state.size, "px") { v ->
            update(state.copy(size = v), syncControls = false)
        }

        syncAllControlsHook = {
            syncingGridUi = true
            swShowGrid.isChecked = state.enabled
            swShowGuides.isChecked = state.showGuides
            swShowPixelGrid.isChecked = state.showPixelGrid
            swSnap.isChecked = state.snap
            swArtboardSnap.isChecked = state.artboardSnap
            swAdvGrid.isChecked = advGrid
            sbSize.progress = (state.size - 8).coerceIn(0, 392)

            val hCnt = state.hGuides.size
            val vCnt = state.vGuides.size
            btnSubH.alpha = if (hCnt > 0) 1f else 0.45f
            btnSubH.isEnabled = hCnt > 0
            btnClearH.alpha = if (hCnt > 0) 1f else 0.45f
            btnClearH.isEnabled = hCnt > 0

            btnSubV.alpha = if (vCnt > 0) 1f else 0.45f
            btnSubV.isEnabled = vCnt > 0
            btnClearV.alpha = if (vCnt > 0) 1f else 0.45f
            btnClearV.isEnabled = vCnt > 0

            syncHCountUi(hCnt)
            syncVCountUi(vCnt)

            normalizeActiveGuide()
            val totalGuides = hCnt + vCnt
            btnPrevGuide.isEnabled = totalGuides > 1
            btnNextGuide.isEnabled = totalGuides > 1
            btnPrevGuide.alpha = if (totalGuides > 1) 1f else 0.4f
            btnNextGuide.alpha = if (totalGuides > 1) 1f else 0.4f

            val pct = GridGuideMath.activeGuidePositionPct(state, curGuideHoriz, curGuideIdx)
            if (pct != null) {
                val axisName = if (curGuideHoriz) "H#${curGuideIdx + 1}" else "V#${curGuideIdx + 1}"
                tvPosTitle.text = "Pos ($axisName)"
                tvPosVal.text = "$pct%"
                sbPos.progress = pct - 1
                sbPos.isEnabled = true
                btnPosMinus.isEnabled = true
                btnPosPlus.isEnabled = true
                posRow.alpha = 1f
            } else {
                tvPosTitle.text = "Pos"
                tvPosVal.text = "No guide"
                sbPos.progress = 49
                sbPos.isEnabled = false
                btnPosMinus.isEnabled = false
                btnPosPlus.isEnabled = false
                posRow.alpha = 0.45f
            }
            syncingGridUi = false
        }
        syncAllControlsHook?.invoke()

        fun openSecondaryGridOptionsPopup() {
            val parentGridHeight = scaffold.rootCard.height.takeIf { it > 0 }
                ?: ThemeManager.standardPopupDialogHeight(context)
            lateinit var subScaffold: ThemeManager.UnifiedPopupScaffold
            val subBody = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            val colorRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 10))
            }
            colorRow.addView(TextView(context).apply {
                text = "Grid Color"
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(slateText)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val colorSwatch = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(context, 44), dp(context, 28))
                background = GradientDrawable().apply {
                    setColor(state.color)
                    cornerRadius = dp(context, 6).toFloat()
                    setStroke(dp(context, 1), borderStroke)
                }
            }
            colorRow.addView(colorSwatch)
            colorRow.setOnClickListener {
                ColorAndGradientDialogs.showColorPickerDialog(
                    context = context,
                    initialColor = state.color,
                    project = project,
                    isNested = true,
                    nestedMatchHeight = subScaffold.rootCard.height.takeIf { it > 0 } ?: parentGridHeight,
                    onLiveChange = { c ->
                        (colorSwatch.background as? GradientDrawable)?.setColor(c)
                        update(state.copy(color = c), syncControls = false)
                    }
                ) { c ->
                    (colorSwatch.background as? GradientDrawable)?.setColor(c)
                    update(state.copy(color = c), syncControls = false)
                }
            }
            subBody.addView(colorRow)
            makeSlider(subBody, "Grid Opacity", 5, 100, state.opacity, "%") { v ->
                update(state.copy(opacity = v), syncControls = false)
            }
            makeSlider(subBody, "Snap Strength", 0, 100, state.snapStrength, "%") { v ->
                update(state.copy(snapStrength = v), syncControls = false)
            }
            makeSlider(subBody, "Magnetic Field", 2, 60, state.magneticField, "px") { v ->
                update(state.copy(magneticField = v), syncControls = false)
            }
            subScaffold = ThemeManager.buildUnifiedPopupScaffold(
                context = context,
                title = "Grid & Snap Fine-Tuning",
                subtitle = "Appearance, Strength & Field",
                isNested = true,
                fixedHeight = parentGridHeight,
                scrollableBody = true,
                footerActions = listOf(
                    ThemeManager.PopupFooterAction("DONE", accentColor(context)) { d ->
                        d.dismiss()
                    }
                )
            ) { body, _ ->
                body.addView(subBody)
            }
            subScaffold.dialog.show()
        }

        val btnMoreGrid = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 10)
            setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(context, 4)
                bottomMargin = dp(context, 4)
            }
            addView(TextView(context).apply {
                text = "More Grid & Snap Options"
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accentBlue)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(context).apply {
                text = "Color · Opacity · Field ›"
                textSize = 11.5f
                setTextColor(mutedText)
            })
            setOnClickListener { openSecondaryGridOptionsPopup() }
        }
        content.addView(btnMoreGrid)

        btnReset.setOnClickListener {
            ThemeManager.animateResetSpin(btnReset)
            val def = GridState(enabled = state.enabled, snap = state.snap)
            curGuideHoriz = true
            curGuideIdx = 0
            advGrid = false
            onAdvancedGridChange?.invoke(false)
            update(def, syncControls = true)
        }

        scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = "Grid & Magnetic Snap",
            subtitle = "Guides, Pixel Grid & Snap Field",
            trailingHeaderView = btnReset,
            fixedHeight = ThemeManager.standardPopupDialogHeight(context),
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", accentColor(context)) { d ->
                    onLiveChange(initialGrid)
                    onAdvancedGridChange?.invoke(initialAdvancedGrid)
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction("OK", accentColor(context)) { d ->
                    committed = true
                    onConfirm(state)
                    d.dismiss()
                }
            )
        ) { body, _ ->
            body.addView(content)
        }
        scaffold.dialog.setOnDismissListener {
            if (!committed) {
                onLiveChange(initialGrid)
                onAdvancedGridChange?.invoke(initialAdvancedGrid)
            }
        }
        scaffold.dialog.show()
    }

    // =========================================================================
    // 3. BRUSH PICKER POPUP (15 HTML Procedural Brushes with curved stroke previews)
    // =========================================================================

    fun showBrushPickerDialog(
        context: Context,
        currentPresetId: String,
        brushColor: Int,
        onSelect: (BrushEngine.BrushPreset) -> Unit
    ) {
        val dark = ThemeManager.isDark(context)
        val teal = accentColor(context)
        val slateText = slateTextColor(context)
        val mutedText = mutedTextColor(context)
        val surfaceBg = surfaceBgColor(context)
        val borderStroke = borderStrokeColor(context)

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val previewColor = if (Color.alpha(brushColor) < 40) slateText else brushColor
        val categories = BrushEngine.PRESETS.groupBy { it.category }
        var dialogRef: Dialog? = null

        for ((cat, list) in categories) {
            body.addView(TextView(context).apply {
                text = cat
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(mutedText)
                setPadding(dp(context, 2), dp(context, 8), 0, dp(context, 6))
            })

            val grid = GridLayout(context).apply {
                columnCount = 3
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            for (preset in list) {
                val active = preset.id == currentPresetId
                val item = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
                    background = GradientDrawable().apply {
                        setColor(if (active) ThemeManager.accentSoftBg(dark) else surfaceBg)
                        cornerRadius = dp(context, 8).toFloat()
                        setStroke(dp(context, if (active) 2 else 1), if (active) teal else borderStroke)
                    }
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = 0
                        height = GridLayout.LayoutParams.WRAP_CONTENT
                        columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                        setMargins(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3))
                    }
                    setOnClickListener {
                        onSelect(preset)
                        dialogRef?.dismiss()
                    }
                }
                val bmp = BrushEngine.drawBrushStrokePreview(dp(context, 86), dp(context, 38), preset, previewColor)
                item.addView(ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(context, 86), dp(context, 38))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageBitmap(bmp)
                })
                item.addView(TextView(context).apply {
                    text = preset.name
                    textSize = 11f
                    typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    setTextColor(if (active) teal else slateText)
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(context, 3), 0, 0)
                })
                grid.addView(item)
            }
            body.addView(grid)
        }

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = "Brushes",
            subtitle = "15 Procedural Tip & Texture Brushes",
            maxHeightFrac = 0.85f,
            scrollableBody = true,
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CLOSE", teal) { d ->
                    d.dismiss()
                }
            )
        ) { b, d ->
            dialogRef = d
            b.addView(body)
        }
        dialogRef = scaffold.dialog
        scaffold.dialog.show()
    }

    // =========================================================================
    // 4. SHAPE CREATOR DIALOG (11 HTML shapes -> PNG ImageLayer, ZERO color controls)
    // =========================================================================

    fun showShapeCreatorDialog(
        context: Context,
        @Suppress("UNUSED_PARAMETER") project: ProjectState,
        onAddShapeImage: (ShapeToImageExporter.HtmlShapeKind, Int, Int, Boolean) -> Unit
    ) {
        val dark = ThemeManager.isDark(context)
        val teal = accentColor(context)
        val accentBlue = accentBlueColor(context)
        val slateText = slateTextColor(context)
        val surfaceBg = surfaceBgColor(context)
        val borderStroke = borderStrokeColor(context)

        var selectedShape = ShapeToImageExporter.HtmlShapeKind.RECT
        var lockedRatio = false
        var widthPct = (selectedShape.defaultWidthRatio * 100f).roundToInt()
        var heightPct = (selectedShape.defaultHeightRatio * 100f).roundToInt()
        var lockedAspect = (widthPct.toFloat() / heightPct.coerceAtLeast(1).toFloat()).coerceAtLeast(0.05f)
        var syncing = false

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val itemCards = mutableMapOf<ShapeToImageExporter.HtmlShapeKind, LinearLayout>()
        val grid = GridLayout(context).apply {
            columnCount = 3
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 8) }
        }

        lateinit var btnFreeMode: TextView
        lateinit var btnLockMode: TextView
        lateinit var sbW: SeekBar
        lateinit var sbH: SeekBar
        lateinit var tvW: TextView
        lateinit var tvH: TextView

        fun syncModePills() {
            btnFreeMode.setTextColor(ThemeManager.pillTextColor(dark, !lockedRatio))
            btnFreeMode.background = ThemeManager.pillDrawable(context, dark, !lockedRatio, radiusDp = 7)
            btnLockMode.setTextColor(ThemeManager.pillTextColor(dark, lockedRatio))
            btnLockMode.background = ThemeManager.pillDrawable(context, dark, lockedRatio, radiusDp = 7)
        }

        fun syncSliders() {
            syncing = true
            sbW.progress = (widthPct - 5).coerceIn(0, 245)
            sbH.progress = (heightPct - 5).coerceIn(0, 245)
            tvW.text = "${widthPct}%"
            tvH.text = "${heightPct}%"
            syncing = false
        }

        fun refreshCardHighlights() {
            for ((k, box) in itemCards) {
                val active = k == selectedShape
                box.background = GradientDrawable().apply {
                    setColor(if (active) ThemeManager.accentSoftBg(dark) else surfaceBg)
                    cornerRadius = dp(context, 8).toFloat()
                    setStroke(dp(context, if (active) 2 else 1), if (active) teal else borderStroke)
                }
            }
        }

        for (kind in ShapeToImageExporter.HtmlShapeKind.entries) {
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(context, 6), dp(context, 8), dp(context, 6), dp(context, 8))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = GridLayout.LayoutParams.WRAP_CONTENT
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3))
                }
                setOnClickListener {
                    selectedShape = kind
                    lockedRatio = kind.isSquareOrCircle
                    widthPct = (kind.defaultWidthRatio * 100f).roundToInt()
                    heightPct = if (lockedRatio) widthPct else (kind.defaultHeightRatio * 100f).roundToInt()
                    lockedAspect = (widthPct.toFloat() / heightPct.coerceAtLeast(1).toFloat()).coerceAtLeast(0.05f)
                    refreshCardHighlights()
                    syncModePills()
                    syncSliders()
                }
            }
            itemCards[kind] = item
            val previewBmp = ShapeToImageExporter.renderPreviewBitmap(kind, dp(context, 42))
            item.addView(ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(context, 42), dp(context, 42))
                setImageBitmap(previewBmp)
                scaleType = ImageView.ScaleType.FIT_CENTER
            })
            item.addView(TextView(context).apply {
                text = kind.label
                textSize = 11f
                setTextColor(slateText)
                gravity = Gravity.CENTER
                isSingleLine = true
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(context, 4), 0, 0)
            })
            grid.addView(item)
        }
        body.addView(grid)
        refreshCardHighlights()

        // Relative Size section (Free Resizing vs Locked-Ratio 1:1) — ZERO color options
        val sizeBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(ThemeManager.cardElevatedBg(dark))
                cornerRadius = dp(context, 8).toFloat()
                setStroke(dp(context, 1), borderStroke)
            }
            setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8))
        }
        sizeBox.addView(TextView(context).apply {
            text = "Relative Size Mode"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            setPadding(0, 0, 0, dp(context, 6))
        })

        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 8) }
        }
        btnFreeMode = TextView(context).apply {
            text = "Free Resizing"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(context, 8), dp(context, 7), dp(context, 8), dp(context, 7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(context, 6)
            }
            setOnClickListener {
                lockedRatio = false
                syncModePills()
            }
        }
        btnLockMode = TextView(context).apply {
            text = "Locked-Ratio (1:1)"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(context, 8), dp(context, 7), dp(context, 8), dp(context, 7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                lockedRatio = true
                if (selectedShape.isSquareOrCircle) {
                    heightPct = widthPct
                    lockedAspect = 1f
                    syncSliders()
                } else {
                    lockedAspect = (widthPct.toFloat() / heightPct.coerceAtLeast(1).toFloat()).coerceAtLeast(0.05f)
                }
                syncModePills()
            }
        }
        modeRow.addView(btnFreeMode)
        modeRow.addView(btnLockMode)
        sizeBox.addView(modeRow)
        syncModePills()

        fun buildPctBar(label: String, onChanged: (Int) -> Unit): Pair<SeekBar, TextView> {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(context, 2), 0, dp(context, 4))
            }
            val hdr = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            hdr.addView(TextView(context).apply {
                text = label
                textSize = 12f
                setTextColor(slateText)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val tv = TextView(context).apply {
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accentBlue)
            }
            hdr.addView(tv)
            val sb = SeekBar(context).apply {
                max = 245 // 5%..250%
                ThemeManager.applySeekBarTheme(this, dark)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        if (!fromUser || syncing) return
                        onChanged(5 + p)
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) = Unit
                    override fun onStopTrackingTouch(s: SeekBar?) = Unit
                })
            }
            row.addView(hdr)
            row.addView(sb)
            sizeBox.addView(row)
            return sb to tv
        }

        val wPair = buildPctBar("Width Relative Size") { v ->
            widthPct = v
            if (lockedRatio) {
                heightPct = if (selectedShape.isSquareOrCircle) v else (v / lockedAspect).roundToInt().coerceIn(5, 250)
            } else {
                lockedAspect = (widthPct.toFloat() / heightPct.coerceAtLeast(1).toFloat()).coerceAtLeast(0.05f)
            }
            syncSliders()
        }
        sbW = wPair.first
        tvW = wPair.second

        val hPair = buildPctBar("Height Relative Size") { v ->
            heightPct = v
            if (lockedRatio) {
                widthPct = if (selectedShape.isSquareOrCircle) v else (v * lockedAspect).roundToInt().coerceIn(5, 250)
            } else {
                lockedAspect = (widthPct.toFloat() / heightPct.coerceAtLeast(1).toFloat()).coerceAtLeast(0.05f)
            }
            syncSliders()
        }
        sbH = hPair.first
        tvH = hPair.second
        syncSliders()
        body.addView(sizeBox)

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = "Shapes",
            subtitle = "High-Res Vector Shape",
            maxHeightFrac = 0.78f,
            scrollableBody = true,
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", teal) { d ->
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction("ADD SHAPE", teal) { d ->
                    d.dismiss()
                    onAddShapeImage(selectedShape, widthPct, heightPct, lockedRatio)
                }
            )
        ) { b, _ ->
            b.addView(body)
        }
        scaffold.dialog.show()
    }

    // =========================================================================
    // 5. REFERENCE-STYLED VECTOR SHAPE PICKER POPUP
    // =========================================================================

    data class ShapePickerChoice(
        val id: String,
        val label: String,
        val shapeLabel: BoundedShapeLabel,
        val heightRatioToWidth: Float,
        val defaultCornerRadius: Int = 0,
        val isSquareVariant: Boolean = false
    )

    val shapePickerChoices: List<ShapePickerChoice> = listOf(
        ShapePickerChoice("rect", "Rectangle", BoundedShapeLabel.RECT, 0.64f, 0),
        ShapePickerChoice("rrect", "Round Rect", BoundedShapeLabel.RECT, 0.64f, 24),
        ShapePickerChoice("square", "Square", BoundedShapeLabel.RECT, 1.0f, 0, isSquareVariant = true),
        ShapePickerChoice("rsquare", "Round Square", BoundedShapeLabel.RECT, 1.0f, 24, isSquareVariant = true),
        ShapePickerChoice("circle", "Circle", BoundedShapeLabel.OVAL, 1.0f, 0, isSquareVariant = true),
        ShapePickerChoice("ellipse", "Ellipse", BoundedShapeLabel.OVAL, 0.64f, 0),
        ShapePickerChoice("triangle", "Triangle", BoundedShapeLabel.TRI1, 0.90f, 0),
        ShapePickerChoice("hexagon", "Hexagon", BoundedShapeLabel.HEX, 0.92f, 0),
        ShapePickerChoice("star", "Star", BoundedShapeLabel.STAR, 0.96f, 0),
        ShapePickerChoice("line", "Line", BoundedShapeLabel.LINE, 0.08f, 100),
        ShapePickerChoice("arrow", "Arrow", BoundedShapeLabel.ARROW, 0.36f, 0),
        ShapePickerChoice("tri2", "Right Tri", BoundedShapeLabel.TRI2, 1.0f, 0),
        ShapePickerChoice("diamond", "Diamond", BoundedShapeLabel.DIAMOND, 1.0f, 0),
        ShapePickerChoice("pentagon", "Pentagon", BoundedShapeLabel.PENT, 1.0f, 0),
        ShapePickerChoice("octagon", "Octagon", BoundedShapeLabel.OCT, 1.0f, 0),
        ShapePickerChoice("heart", "Heart", BoundedShapeLabel.HEART, 0.95f, 0),
        ShapePickerChoice("bolt", "Bolt", BoundedShapeLabel.LIGHTNING, 1.05f, 0),
        ShapePickerChoice("drop", "Drop", BoundedShapeLabel.DROP, 1.05f, 0),
        ShapePickerChoice("arc", "Arc", BoundedShapeLabel.ARC, 0.60f, 0),
        ShapePickerChoice("darrow", "Double Arrow", BoundedShapeLabel.DARROW, 0.38f, 0),
        ShapePickerChoice("varrow", "Up Arrow", BoundedShapeLabel.VARROW, 1.0f, 0),
        ShapePickerChoice("bubble1", "Speech", BoundedShapeLabel.BUBBLE1, 0.85f, 0),
        ShapePickerChoice("bubble2", "Callout", BoundedShapeLabel.BUBBLE2, 0.85f, 0),
        ShapePickerChoice("bubble3", "Thought", BoundedShapeLabel.BUBBLE3, 0.85f, 0),
        ShapePickerChoice("exit", "Ribbon", BoundedShapeLabel.EXIT, 0.64f, 0),
        ShapePickerChoice("post", "Badge", BoundedShapeLabel.POST, 0.64f, 0),
        ShapePickerChoice("cpost", "Banner", BoundedShapeLabel.CPOST, 0.64f, 0)
    )

    fun resolveActiveChoiceId(
        shapeLabel: BoundedShapeLabel,
        width: Float,
        height: Float,
        cornerRadius: Int
    ): String {
        return when (shapeLabel) {
            BoundedShapeLabel.RECT -> {
                val isSquare = abs(width - height) <= max(4f, max(width, height) * 0.04f)
                when {
                    isSquare && cornerRadius > 0 -> "rsquare"
                    isSquare -> "square"
                    cornerRadius > 0 -> "rrect"
                    else -> "rect"
                }
            }
            BoundedShapeLabel.OVAL -> {
                val isCircle = abs(width - height) <= max(4f, max(width, height) * 0.04f)
                if (isCircle) "circle" else "ellipse"
            }
            else -> shapePickerChoices.firstOrNull { it.shapeLabel == shapeLabel }?.id ?: "rect"
        }
    }

    fun drawVectorShapeIcon(
        canvas: Canvas,
        availW: Float,
        availH: Float,
        choiceId: String?,
        shapeLabel: BoundedShapeLabel,
        width: Float,
        height: Float,
        cornerRadiusPct: Int,
        fillColor: Int
    ) {
        if (availW <= 2f || availH <= 2f) return
        val cx = availW * 0.5f
        val cy = availH * 0.5f
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = fillColor
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        if (choiceId == "line" || shapeLabel == BoundedShapeLabel.LINE) {
            val len = availW * 0.68f
            strokePaint.strokeWidth = max(3f, min(availW, availH) * 0.12f)
            canvas.drawLine(cx - len * 0.5f, cy, cx + len * 0.5f, cy, strokePaint)
            return
        }

        if (choiceId == "arrow") {
            val len = availW * 0.64f
            val sw = max(3f, min(availW, availH) * 0.11f)
            strokePaint.strokeWidth = sw
            val sx = cx - len * 0.5f
            val ex = cx + len * 0.5f
            val head = min(len * 0.42f, availH * 0.28f)
            canvas.drawLine(sx, cy, ex, cy, strokePaint)
            val p = Path().apply {
                moveTo(ex - head, cy - head)
                lineTo(ex, cy)
                lineTo(ex - head, cy + head)
            }
            canvas.drawPath(p, strokePaint)
            return
        }

        val iconW: Float
        val iconH: Float
        val cornerPct: Int
        when (choiceId) {
            "rect" -> {
                iconW = availW * 0.72f
                iconH = availH * 0.64f
                cornerPct = 0
            }
            "rrect" -> {
                iconW = availW * 0.72f
                iconH = availH * 0.64f
                cornerPct = 34
            }
            "square" -> {
                val side = min(availW, availH) * 0.84f
                iconW = side
                iconH = side
                cornerPct = 0
            }
            "rsquare" -> {
                val side = min(availW, availH) * 0.84f
                iconW = side
                iconH = side
                cornerPct = 36
            }
            "circle" -> {
                val side = min(availW, availH) * 0.84f
                iconW = side
                iconH = side
                cornerPct = 0
            }
            "ellipse" -> {
                iconW = availW * 0.74f
                iconH = availH * 0.62f
                cornerPct = 0
            }
            else -> {
                val aspect = (width.coerceAtLeast(1f) / height.coerceAtLeast(1f)).coerceIn(0.35f, 2.2f)
                val maxBoxW = availW * 0.80f
                val maxBoxH = availH * 0.84f
                if (aspect >= 1f) {
                    iconW = min(maxBoxW, maxBoxH * aspect)
                    iconH = iconW / aspect
                } else {
                    iconH = min(maxBoxH, maxBoxW / aspect)
                    iconW = iconH * aspect
                }
                cornerPct = cornerRadiusPct
            }
        }

        val path = ShapePathBuilder.buildBoundedShapePath(shapeLabel, iconW, iconH, cornerPct)
        canvas.save()
        canvas.translate(cx, cy)
        canvas.drawPath(path, fillPaint)
        canvas.restore()
    }

    fun showShapePickerDialog(
        context: Context,
        currentLabel: BoundedShapeLabel,
        currentWidth: Float,
        currentHeight: Float,
        currentCornerRadius: Int,
        onSelect: (ShapePickerChoice) -> Unit
    ) {
        val dark = ThemeManager.isDark(context)
        val fixedDialogH = ThemeManager.standardPopupDialogHeight(context)

        val itemUnselectedBg = if (dark) ThemeManager.panelSecondaryBg(true) else Color.parseColor("#F1F5F9")
        val itemUnselectedBorder = if (dark) ThemeManager.borderColor(true) else Color.parseColor("#CBD5E1")
        val itemSelectedBg = if (dark) ThemeManager.accentSoftBg(true) else Color.parseColor("#DDF7FA")
        val itemSelectedBorder = if (dark) ThemeManager.accentPrimary(true) else Color.parseColor("#009688")
        val iconFillCol = if (dark) Color.parseColor("#CBD5E1") else Color.parseColor("#425265")
        val labelCol = if (dark) ThemeManager.textPrimary(true) else Color.parseColor("#0F172A")

        val grid = GridLayout(context).apply {
            columnCount = 3
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        var dialogRef: Dialog? = null
        val activeId = resolveActiveChoiceId(currentLabel, currentWidth, currentHeight, currentCornerRadius)
        for (choice in shapePickerChoices) {
            val isSelected = choice.id == activeId
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(context, 4), dp(context, 12), dp(context, 4), dp(context, 10))
                background = GradientDrawable().apply {
                    setColor(if (isSelected) itemSelectedBg else itemUnselectedBg)
                    cornerRadius = dp(context, 11).toFloat()
                    setStroke(dp(context, if (isSelected) 2 else 1), if (isSelected) itemSelectedBorder else itemUnselectedBorder)
                }
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = GridLayout.LayoutParams.WRAP_CONTENT
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4))
                }
                setOnClickListener {
                    dialogRef?.dismiss()
                    onSelect(choice)
                }
            }

            val iconView = object : View(context) {
                override fun onDraw(canvas: Canvas) {
                    super.onDraw(canvas)
                    drawVectorShapeIcon(
                        canvas = canvas,
                        availW = width.toFloat(),
                        availH = height.toFloat(),
                        choiceId = choice.id,
                        shapeLabel = choice.shapeLabel,
                        width = 100f,
                        height = 100f * choice.heightRatioToWidth,
                        cornerRadiusPct = choice.defaultCornerRadius,
                        fillColor = iconFillCol
                    )
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(dp(context, 48), dp(context, 36))
            }
            cell.addView(iconView)

            cell.addView(TextView(context).apply {
                text = choice.label
                textSize = 12f
                setTextColor(labelCol)
                gravity = Gravity.CENTER
                isSingleLine = true
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(context, 7), 0, 0)
            })
            grid.addView(cell)
        }

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = "Shapes",
            subtitle = "High-Res Vector Shape",
            fixedHeight = fixedDialogH,
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", accentColor(context)) { d ->
                    d.dismiss()
                }
            )
        ) { body, d ->
            dialogRef = d
            body.addView(grid)
        }
        dialogRef = scaffold.dialog
        scaffold.dialog.show()
    }
}
