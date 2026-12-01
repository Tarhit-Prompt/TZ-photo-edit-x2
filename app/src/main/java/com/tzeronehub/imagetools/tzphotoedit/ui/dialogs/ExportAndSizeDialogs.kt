package com.tzeronehub.imagetools.tzphotoedit.ui.dialogs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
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
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.tzeronehub.imagetools.tzphotoedit.R
import com.tzeronehub.imagetools.tzphotoedit.engine.AdvanceImageResampler
import com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzeronehub.imagetools.tzphotoedit.engine.PixelLabRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.RenderCacheManager
import com.tzeronehub.imagetools.tzphotoedit.engine.SvgVectorCodec
import com.tzeronehub.imagetools.tzphotoedit.engine.render.RenderPools
import com.tzeronehub.imagetools.tzphotoedit.model.AdvanceSizeSettings
import com.tzeronehub.imagetools.tzphotoedit.model.AppDefaults
import com.tzeronehub.imagetools.tzphotoedit.model.AppSettingsStore
import com.tzeronehub.imagetools.tzphotoedit.model.AppStorageManager
import com.tzeronehub.imagetools.tzphotoedit.model.ArtboardState
import com.tzeronehub.imagetools.tzphotoedit.model.BackgroundType
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.ui.AdvanceDialogs
import com.tzeronehub.imagetools.tzphotoedit.ui.CompactDropdown
import com.tzeronehub.imagetools.tzphotoedit.ui.ThemeManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

internal object ExportAndSizeDialogs {

    private fun isUiAlive(context: Context): Boolean {
        val act = context as? android.app.Activity ?: return true
        return !act.isDestroyed && !act.isFinishing
    }

    private data class ImageSizeOption(
        val label: String,
        val ratioText: String,
        val width: Int,
        val height: Int,
        val aspectW: Float,
        val aspectH: Float,
        val badgeColor: Int,
        val badgeChar: String? = null,
        val isYouTube: Boolean = false
    )

    private fun createRatioPreviewIcon(context: Context, opt: ImageSizeOption): BitmapDrawable {
        val density = context.resources.displayMetrics.density
        val dark = ThemeManager.isDark(context)
        val size = (28 * density).roundToInt().coerceAtLeast(28)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val maxSide = size * 0.82f
        val r = (opt.aspectW / opt.aspectH.coerceAtLeast(0.01f)).coerceIn(0.32f, 3.2f)
        val boxW: Float
        val boxH: Float
        if (r >= 1f) {
            boxW = maxSide
            boxH = (maxSide / r).coerceAtLeast(size * 0.28f)
        } else {
            boxH = maxSide
            boxW = (maxSide * r).coerceAtLeast(size * 0.28f)
        }
        val left = (size - boxW) / 2f
        val top = (size - boxH) / 2f
        val rect = RectF(left, top, left + boxW, top + boxH)

        if (opt.isYouTube) {
            val frameFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (dark) Color.parseColor("#2A181B") else Color.parseColor("#FEF2F2")
                style = Paint.Style.FILL
            }
            val frameStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#DC2626")
                style = Paint.Style.STROKE
                strokeWidth = 1.6f * density
            }
            c.drawRoundRect(rect, 3f * density, 3f * density, frameFill)
            c.drawRoundRect(rect, 3f * density, 3f * density, frameStroke)

            val ytW = boxW * 0.68f
            val ytH = boxH * 0.72f
            val ytRect = RectF(
                rect.centerX() - ytW / 2f,
                rect.centerY() - ytH / 2f,
                rect.centerX() + ytW / 2f,
                rect.centerY() + ytH / 2f
            )
            val ytPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FF0000")
                style = Paint.Style.FILL
            }
            c.drawRoundRect(ytRect, 2.5f * density, 2.5f * density, ytPaint)

            val triHalfH = ytH * 0.28f
            val triHalfW = ytW * 0.19f
            val cx = ytRect.centerX()
            val cy = ytRect.centerY()
            val triPath = Path().apply {
                moveTo(cx - triHalfW * 0.7f, cy - triHalfH)
                lineTo(cx + triHalfW * 1.1f, cy)
                lineTo(cx - triHalfW * 0.7f, cy + triHalfH)
                close()
            }
            val triPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            c.drawPath(triPath, triPaint)
            return BitmapDrawable(context.resources, bmp)
        }

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when {
                opt.badgeChar != null -> opt.badgeColor
                dark -> Color.parseColor("#1E293B")
                else -> Color.parseColor("#EBF4FF")
            }
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = opt.badgeColor
            style = Paint.Style.STROKE
            strokeWidth = 1.8f * density
        }
        val rad = 3f * density
        c.drawRoundRect(rect, rad, rad, fillPaint)
        c.drawRoundRect(rect, rad, rad, strokePaint)

        if (opt.badgeChar != null) {
            val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = (minOf(boxW, boxH) * 0.62f).coerceAtLeast(9f * density)
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
            }
            val fm = txtPaint.fontMetrics
            val ty = rect.centerY() - (fm.ascent + fm.descent) / 2f
            c.drawText(opt.badgeChar, rect.centerX(), ty, txtPaint)
        }
        return BitmapDrawable(context.resources, bmp)
    }

    fun showImageSizeDialog(
        context: Context,
        currentW: Int,
        currentH: Int,
        onConfirm: (Int, Int) -> Unit
    ) {
        if (!isUiAlive(context)) return
        val dark = ThemeManager.isDark(context)
        val dp = context.resources.displayMetrics.density
        fun dpPx(v: Int) = (v * dp).roundToInt()

        val socialPresets = listOf(
            ImageSizeOption("Custom", "${currentW}×${currentH}", currentW, currentH, 1f, 1f, Color.parseColor("#64748B")),
            ImageSizeOption("Square", "1:1", 1280, 1280, 1f, 1f, Color.parseColor("#2693B5")),
            ImageSizeOption("Profile Picture (Square)", "1:1", 1024, 1024, 1f, 1f, Color.parseColor("#3B82F6"), "P"),
            ImageSizeOption("YouTube Channel Banner", "16:9", 2560, 1440, 16f, 9f, Color.parseColor("#DC2626"), isYouTube = true),
            ImageSizeOption("YouTube Thumbnail", "16:9", 1280, 720, 16f, 9f, Color.parseColor("#EF4444"), isYouTube = true),
            ImageSizeOption("Facebook Cover Art", "2.7:1", 851, 315, 2.7f, 1f, Color.parseColor("#1877F2"), "f"),
            ImageSizeOption("Google+ Cover Photo", "16:9", 2120, 1192, 16f, 9f, Color.parseColor("#EA4335"), "G"),
            ImageSizeOption("Twitter Header Size", "3:1", 1500, 500, 3f, 1f, Color.parseColor("#0EA5E9"), "t")
        )

        val universalRatios = listOf(
            ImageSizeOption("Custom", "Free", currentW, currentH, currentW.toFloat(), currentH.toFloat(), Color.parseColor("#64748B")),
            ImageSizeOption("1 : 1", "Square", 1280, 1280, 1f, 1f, Color.parseColor("#2693B5")),
            ImageSizeOption("2 : 1", "Wide", 1600, 800, 2f, 1f, Color.parseColor("#2693B5")),
            ImageSizeOption("1 : 2", "Tall", 800, 1600, 1f, 2f, Color.parseColor("#2693B5")),
            ImageSizeOption("3 : 4", "Portrait", 960, 1280, 3f, 4f, Color.parseColor("#2693B5")),
            ImageSizeOption("4 : 3", "Standard", 1280, 960, 4f, 3f, Color.parseColor("#2693B5")),
            ImageSizeOption("16 : 9", "Landscape", 1920, 1080, 16f, 9f, Color.parseColor("#2693B5")),
            ImageSizeOption("9 : 16", "Portrait", 1080, 1920, 9f, 16f, Color.parseColor("#2693B5"))
        )

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(2), dpPx(4), dpPx(2), dpPx(4))
        }

        var updatingProgrammatically = false
        var activeRatioFactor: Float? = null

        val etW = EditText(context).apply {
            hint = "Width"
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            maxLines = 1
            minimumHeight = dpPx(44)
            gravity = Gravity.CENTER_VERTICAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            setText(currentW.toString())
            DialogUiHelpers.styleEditText(context, this, dark)
        }
        val etH = EditText(context).apply {
            hint = "Height"
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            maxLines = 1
            minimumHeight = dpPx(44)
            gravity = Gravity.CENTER_VERTICAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            setText(currentH.toString())
            DialogUiHelpers.styleEditText(context, this, dark)
        }

        val socialItems = socialPresets.mapIndexed { idx, opt ->
            CompactDropdown.Item(
                id = idx.toString(),
                label = "${opt.label} (${opt.ratioText})",
                displayLabel = "${opt.label} — ${opt.ratioText}",
                icon = createRatioPreviewIcon(context, opt)
            )
        }
        val ratioItems = universalRatios.mapIndexed { idx, opt ->
            CompactDropdown.Item(
                id = idx.toString(),
                label = "${opt.label} (${opt.ratioText})",
                displayLabel = "${opt.label} — ${opt.ratioText}",
                icon = createRatioPreviewIcon(context, opt)
            )
        }

        lateinit var socialDropdown: CompactDropdown.Controller
        lateinit var ratioDropdown: CompactDropdown.Controller

        socialDropdown = CompactDropdown.create(context, socialItems, "0") { item ->
            val pos = item.id.toIntOrNull() ?: 0
            if (updatingProgrammatically || pos == 0) return@create
            val opt = socialPresets[pos]
            updatingProgrammatically = true
            activeRatioFactor = null
            ratioDropdown.selectById("0", notify = false)
            etW.setText(opt.width.toString())
            etH.setText(opt.height.toString())
            updatingProgrammatically = false
        }

        ratioDropdown = CompactDropdown.create(context, ratioItems, "0") { item ->
            val pos = item.id.toIntOrNull() ?: 0
            if (updatingProgrammatically) return@create
            if (pos == 0) {
                activeRatioFactor = null
                return@create
            }
            val opt = universalRatios[pos]
            updatingProgrammatically = true
            activeRatioFactor = opt.aspectW / opt.aspectH.coerceAtLeast(0.01f)
            socialDropdown.selectById("0", notify = false)
            etW.setText(opt.width.toString())
            etH.setText(opt.height.toString())
            updatingProgrammatically = false
        }

        etW.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (updatingProgrammatically) return
                val ratio = activeRatioFactor ?: return
                val wVal = s?.toString()?.toIntOrNull() ?: return
                updatingProgrammatically = true
                etH.setText((wVal / ratio).roundToInt().coerceIn(64, 4096).toString())
                updatingProgrammatically = false
            }
        })

        etH.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (updatingProgrammatically) return
                val ratio = activeRatioFactor ?: return
                val hVal = s?.toString()?.toIntOrNull() ?: return
                updatingProgrammatically = true
                etW.setText((hVal * ratio).roundToInt().coerceIn(64, 4096).toString())
                updatingProgrammatically = false
            }
        })

        root.addView(TextView(context).apply {
            text = "Preset"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(0, 0, 0, dpPx(4))
        })
        root.addView(socialDropdown.trigger)

        root.addView(TextView(context).apply {
            text = "Aspect Ratio"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(0, dpPx(10), 0, dpPx(4))
        })
        root.addView(ratioDropdown.trigger)

        val dimsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dpPx(12), 0, 0)
        }
        val colW = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(context).apply {
                text = "Width"
                textSize = 11.5f
                setTextColor(ThemeManager.textSecondary(dark))
                setPadding(0, 0, 0, dpPx(3))
            })
            addView(etW)
        }
        val swapBtn = TextView(context).apply {
            text = "⇄"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.accentBlue(dark))
            gravity = Gravity.CENTER
            setPadding(dpPx(10), dpPx(16), dpPx(10), dpPx(4))
            setOnClickListener {
                val curWStr = etW.text.toString()
                val curHStr = etH.text.toString()
                updatingProgrammatically = true
                activeRatioFactor = activeRatioFactor?.let { 1f / it }
                etW.setText(curHStr)
                etH.setText(curWStr)
                updatingProgrammatically = false
            }
        }
        val colH = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(context).apply {
                text = "Height"
                textSize = 11.5f
                setTextColor(ThemeManager.textSecondary(dark))
                setPadding(0, 0, 0, dpPx(3))
            })
            addView(etH)
        }
        dimsRow.addView(colW)
        dimsRow.addView(swapBtn)
        dimsRow.addView(colH)
        root.addView(dimsRow)

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = "Image Size",
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction("OK", ThemeManager.accentPrimary(dark)) { d ->
                    d.dismiss()
                    val nw = etW.text.toString().toIntOrNull()?.coerceIn(120, 4096) ?: currentW
                    val nh = etH.text.toString().toIntOrNull()?.coerceIn(120, 4096) ?: currentH
                    onConfirm(nw, nh)
                }
            )
        ) { body, _ ->
            body.addView(root)
        }
        scaffold.dialog.show()
    }

    fun showExportDialog(
        context: Context,
        project: ProjectState,
        initialExportScope: Int = 0,
        onAdvanceSettingsUpdated: ((AdvanceSizeSettings) -> Unit)? = null
    ) {
        if (!isUiAlive(context)) return
        val dark = ThemeManager.isDark(context)
        val artboards = project.effectiveArtboards()
        val activeAb = project.activeArtboard()
        val hasMultiArtboards = artboards.size > 1
        var exportScope = if (hasMultiArtboards) initialExportScope.coerceIn(0, 2) else 0 // 0 = Active Artboard, 1 = All Artboards (Images), 2 = All Artboards (ZIP)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            requestFocus()
            setPadding(DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 4), DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 4))
        }
        lateinit var exportScaffold: ThemeManager.UnifiedPopupScaffold
        val parentExportHeight: () -> Int = {
            exportScaffold.rootCard.height.takeIf { it > 0 } ?: ThemeManager.standardPopupDialogHeight(context)
        }

        var activeAdv = project.advanceSize ?: AdvanceSizeSettings(
            width = activeAb.width.coerceAtLeast(1),
            height = activeAb.height.coerceAtLeast(1),
            dpi = project.dpi.coerceIn(1f, 99999f),
            resample = true,
            methodCode = AdvanceImageResampler.ResampleMethod.AUTO.code,
            reduceNoisePct = 0,
            fitKey = "orig"
        )
        var isAdvancedSelected = false

        val initSettings = AppSettingsStore.get(context)
        fun presetKeyForLabel(label: String): String = when {
            label.equals("Original", ignoreCase = true) -> "original"
            label.startsWith("Default", ignoreCase = true) -> "default"
            label.equals("Custom", ignoreCase = true) -> "custom"
            label.startsWith("Low", ignoreCase = true) -> "low"
            label.startsWith("1K", ignoreCase = true) -> "1k"
            label.startsWith("Medium", ignoreCase = true) -> "medium"
            label.startsWith("High", ignoreCase = true) -> "high"
            label.startsWith("2K", ignoreCase = true) -> "2k"
            label.startsWith("Very High", ignoreCase = true) -> "very_high"
            label.startsWith("Ultra", ignoreCase = true) -> "ultra"
            label.startsWith("4K", ignoreCase = true) -> "4k"
            label.startsWith("8K", ignoreCase = true) -> "8k"
            label.equals("Advanced", ignoreCase = true) -> "advanced"
            else -> "default"
        }
        fun presetIdForSetting(code: String): String = when (code.uppercase(Locale.US)) {
            "ORIGINAL" -> "original"
            "1K" -> "1k"
            "2K" -> "2k"
            "4K" -> "4k"
            "8K" -> "8k"
            else -> "default"
        }
        fun formatIdForSetting(code: String): String = when (code.uppercase(Locale.US)) {
            "JPG" -> "0"
            "PNG" -> "1"
            "SVG" -> "2"
            else -> if (activeAb.background.type == BackgroundType.TRANSPARENT) "1" else "0"
        }
        fun readRawUriDims(uri: String?): Pair<Int, Int>? {
            if (uri.isNullOrBlank()) return null
            return runCatching {
                val appCtx = context.applicationContext
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                RenderPools.openUriStream(appCtx, uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
                if (opts.outWidth <= 0 || opts.outHeight <= 0) return@runCatching null
                val orient = runCatching {
                    RenderPools.openUriStream(appCtx, uri)?.use { s ->
                        android.media.ExifInterface(s).getAttributeInt(
                            android.media.ExifInterface.TAG_ORIENTATION,
                            android.media.ExifInterface.ORIENTATION_NORMAL
                        )
                    }
                }.getOrNull() ?: android.media.ExifInterface.ORIENTATION_NORMAL
                val swapped = orient == android.media.ExifInterface.ORIENTATION_ROTATE_90 ||
                    orient == android.media.ExifInterface.ORIENTATION_ROTATE_270 ||
                    orient == android.media.ExifInterface.ORIENTATION_TRANSPOSE ||
                    orient == android.media.ExifInterface.ORIENTATION_TRANSVERSE
                if (swapped) opts.outHeight to opts.outWidth else opts.outWidth to opts.outHeight
            }.getOrNull()
        }
        fun resolveOriginalDimsForArtboard(ab: ArtboardState): Pair<Int, Int> {
            val bgDims = if (ab.background.type == BackgroundType.IMAGE) readRawUriDims(ab.background.imageUri) else null
            val abLayers = if (artboards.size <= 1) {
                project.layers
            } else {
                val containedIds = MultiSelectAndArtboardMath.findContainedLayerIds(ab, project.layers)
                project.layers.filter { it.id in containedIds }
            }
            val primaryImgLayer = abLayers
                .filterIsInstance<ImageLayer>()
                .filter { !project.isLayerEffectivelyHidden(it) && it.uriString.isNotBlank() }
                .maxByOrNull { it.width * it.height }
            val primaryImgDims = primaryImgLayer?.let { readRawUriDims(it.uriString) }
            return MultiSelectAndArtboardMath.computeOriginalExportDimensions(
                abW = ab.width,
                abH = ab.height,
                bgImageW = bgDims?.first ?: 0,
                bgImageH = bgDims?.second ?: 0,
                bgRotationDeg = ab.background.imageRotation,
                primaryImgW = primaryImgDims?.first ?: 0,
                primaryImgH = primaryImgDims?.second ?: 0,
                maxDim = AdvanceImageResampler.MAX_DIM
            )
        }

        val formats = context.resources.getStringArray(R.array.image_format)
        val formatItems = formats.mapIndexed { idx, label ->
            CompactDropdown.Item(id = idx.toString(), label = label, displayLabel = label)
        }
        val initFmtId = formatIdForSetting(initSettings.exportDefaultFormat)
        lateinit var svgToolsRow: LinearLayout
        val formatDropdown = CompactDropdown.create(context, formatItems, initFmtId) { item ->
            svgToolsRow.visibility = if (item.id == "2") View.VISIBLE else View.GONE
        }

        val etW = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            maxLines = 1
            minimumHeight = DialogUiHelpers.dp(context, 44)
            gravity = Gravity.CENTER_VERTICAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            setText(activeAb.width.toString())
            DialogUiHelpers.styleEditText(context, this, dark)
        }
        val etH = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            maxLines = 1
            minimumHeight = DialogUiHelpers.dp(context, 44)
            gravity = Gravity.CENTER_VERTICAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            setText(activeAb.height.toString())
            DialogUiHelpers.styleEditText(context, this, dark)
        }

        val tvAdvSummary = TextView(context).apply {
            textSize = 11.5f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ThemeManager.textSecondary(dark))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = DialogUiHelpers.dp(context, 8)
            }
        }
        val btnEditAdv = TextView(context).apply {
            text = "Edit"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            setTextColor(ThemeManager.accentPrimary(dark))
            gravity = Gravity.CENTER
            background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
            setPadding(DialogUiHelpers.dp(context, 12), DialogUiHelpers.dp(context, 6), DialogUiHelpers.dp(context, 12), DialogUiHelpers.dp(context, 6))
        }
        val advInfoRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(dark))
                cornerRadius = DialogUiHelpers.dp(context, 8).toFloat()
                if (dark) setStroke(DialogUiHelpers.dp(context, 1), ThemeManager.borderColor(true))
            }
            setPadding(DialogUiHelpers.dp(context, 10), DialogUiHelpers.dp(context, 7), DialogUiHelpers.dp(context, 10), DialogUiHelpers.dp(context, 7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = DialogUiHelpers.dp(context, 8) }
            visibility = View.GONE
            addView(tvAdvSummary)
            addView(btnEditAdv)
        }

        fun syncAdvSummaryText() {
            val m = AdvanceImageResampler.ResampleMethod.entries.find { it.code == activeAdv.methodCode }
                ?: AdvanceImageResampler.ResampleMethod.AUTO
            val dpiInt = activeAdv.dpi.roundToInt()
            val modeLbl = if (activeAdv.resample) m.label else "No Resample"
            val noiseSuffix = if (activeAdv.resample && activeAdv.reduceNoisePct > 0) " • Noise ${activeAdv.reduceNoisePct}%" else ""
            tvAdvSummary.text = "${activeAdv.width}×${activeAdv.height} px • $dpiInt DPI • $modeLbl$noiseSuffix"
        }
        syncAdvSummaryText()

        btnEditAdv.setOnClickListener {
            AdvanceDialogs.showAdvanceImageSizeDialog(
                context = context,
                project = project.copy(advanceSize = activeAdv),
                applyCanvasResize = false,
                initialSettings = activeAdv,
                fixedHeight = parentExportHeight()
            ) { updated ->
                val saved = updated.advanceSize ?: return@showAdvanceImageSizeDialog
                activeAdv = saved
                etW.setText(saved.width.toString())
                etH.setText(saved.height.toString())
                syncAdvSummaryText()
                onAdvanceSettingsUpdated?.invoke(saved)
            }
        }

        val presets = context.resources.getStringArray(R.array.quality_presets)
        val qualityItems = presets.map { label ->
            val key = presetKeyForLabel(label)
            CompactDropdown.Item(id = key, label = label, displayLabel = label)
        }
        fun applyQualitySelection(presetKey: String) {
            isAdvancedSelected = (presetKey == "advanced")
            advInfoRow.visibility = if (isAdvancedSelected) View.VISIBLE else View.GONE
            if (isAdvancedSelected) {
                val adv = project.advanceSize ?: activeAdv
                activeAdv = adv
                etW.setText(adv.width.toString())
                etH.setText(adv.height.toString())
                syncAdvSummaryText()
                return
            }
            if (presetKey == "original") {
                val (w, h) = resolveOriginalDimsForArtboard(activeAb)
                etW.setText(w.toString())
                etH.setText(h.toString())
                return
            }
            if (presetKey == "default") {
                etW.setText(activeAb.width.toString())
                etH.setText(activeAb.height.toString())
                return
            }
            val targetBase = when (presetKey) {
                "low" -> AppDefaults.DIM_PRESET_LOW
                "1k" -> 1024
                "medium" -> AppDefaults.DIM_PRESET_DEFAULT
                "high" -> AppDefaults.DIM_PRESET_HIGH
                "2k" -> 2048
                "very_high" -> AppDefaults.DIM_PRESET_VERY_HIGH
                "ultra" -> AppDefaults.DIM_PRESET_ULTRA
                "4k" -> 3840
                "8k" -> 7680
                else -> null
            }
            if (targetBase != null) {
                val (w, h) = MultiSelectAndArtboardMath.computePresetExportDimensions(
                    activeAb.width,
                    activeAb.height,
                    targetBase,
                    AdvanceImageResampler.MAX_DIM
                )
                etW.setText(w.toString())
                etH.setText(h.toString())
            }
        }
        val initQualityId = presetIdForSetting(initSettings.exportDefaultPreset)
        val qualityDropdown = CompactDropdown.create(context, qualityItems, initQualityId) { item ->
            applyQualitySelection(item.id)
        }
        applyQualitySelection(initQualityId)

        fun makeFieldLabel(textStr: String, topDp: Int = 0): TextView {
            return TextView(context).apply {
                text = textStr
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textSecondary(dark))
                setPadding(0, DialogUiHelpers.dp(context, topDp), 0, DialogUiHelpers.dp(context, 4))
            }
        }

        val tvScopeNote = TextView(context).apply {
            textSize = 11f
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(0, DialogUiHelpers.dp(context, 4), 0, 0)
            visibility = if (hasMultiArtboards) View.VISIBLE else View.GONE
        }

        if (hasMultiArtboards) {
            root.addView(makeFieldLabel("Export Scope (${artboards.size} Artboards)", 0))
            val scopeRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, DialogUiHelpers.dp(context, 2), 0, DialogUiHelpers.dp(context, 6))
            }
            val scopeLabels = listOf("Active", "All Images", "All (ZIP)")
            val scopeViews = ArrayList<TextView>(scopeLabels.size)
            fun syncScopePills() {
                scopeViews.forEachIndexed { idx, tv ->
                    val on = idx == exportScope
                    tv.background = ThemeManager.pillDrawable(context, dark, active = on, radiusDp = 8)
                    tv.setTextColor(if (on) ThemeManager.accentPrimary(dark) else ThemeManager.textPrimary(dark))
                }
                tvScopeNote.text = when (exportScope) {
                    0 -> "Exports active artboard (${activeAb.name}: ${activeAb.width}×${activeAb.height} px)."
                    1 -> "Exports all ${artboards.size} artboards as separate image files preserving each artboard's aspect ratio."
                    else -> "Bundles all ${artboards.size} artboards into a single compressed .zip archive in TZ Photo Edit/ZIP/."
                }
            }
            scopeLabels.forEachIndexed { idx, lbl ->
                val pill = TextView(context).apply {
                    text = lbl
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    setPadding(DialogUiHelpers.dp(context, 6), DialogUiHelpers.dp(context, 8), DialogUiHelpers.dp(context, 6), DialogUiHelpers.dp(context, 8))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < scopeLabels.lastIndex) marginEnd = DialogUiHelpers.dp(context, 6)
                    }
                    setOnClickListener {
                        exportScope = idx
                        syncScopePills()
                    }
                }
                scopeViews.add(pill)
                scopeRow.addView(pill)
            }
            syncScopePills()
            root.addView(scopeRow)
            root.addView(tvScopeNote)
        }

        root.addView(makeFieldLabel("Image Format", if (hasMultiArtboards) 8 else 0))
        root.addView(formatDropdown.trigger)

        val btnCopySvg = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = ThemeManager.pillDrawable(context, dark, active = true, radiusDp = 8)
            setPadding(DialogUiHelpers.dp(context, 12), DialogUiHelpers.dp(context, 8), DialogUiHelpers.dp(context, 12), DialogUiHelpers.dp(context, 8))
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_code)
                setColorFilter(ThemeManager.accentPrimary(dark))
                layoutParams = LinearLayout.LayoutParams(DialogUiHelpers.dp(context, 16), DialogUiHelpers.dp(context, 16)).apply {
                    marginEnd = DialogUiHelpers.dp(context, 6)
                }
            })
            addView(TextView(context).apply {
                text = "COPY SVG CODE"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.accentPrimary(dark))
            })
            setOnClickListener {
                val elig = SvgVectorCodec.checkSvgExportEligibility(project, listOf(activeAb))
                if (!elig.eligible) {
                    SvgInputDialogs.showSvgExportWarningDialog(context, elig.reasonTitle, elig.reasonMessage) {
                        formatDropdown.selectById("1", notify = true)
                    }
                    return@setOnClickListener
                }
                val w = etW.text.toString().toIntOrNull()?.coerceIn(64, AdvanceImageResampler.MAX_DIM) ?: activeAb.width
                val h = etH.text.toString().toIntOrNull()?.coerceIn(64, AdvanceImageResampler.MAX_DIM) ?: activeAb.height
                val svgMarkup = SvgVectorCodec.generateSvgForArtboard(project, activeAb, w, h)
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("SVG Code", svgMarkup))
                Toast.makeText(context, "SVG code copied to clipboard", Toast.LENGTH_SHORT).show()
            }
        }
        svgToolsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(dark))
                cornerRadius = DialogUiHelpers.dp(context, 8).toFloat()
                if (dark) setStroke(DialogUiHelpers.dp(context, 1), ThemeManager.borderColor(true))
            }
            setPadding(DialogUiHelpers.dp(context, 10), DialogUiHelpers.dp(context, 7), DialogUiHelpers.dp(context, 10), DialogUiHelpers.dp(context, 7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = DialogUiHelpers.dp(context, 8) }
            visibility = if (initFmtId == "2") View.VISIBLE else View.GONE
            addView(TextView(context).apply {
                text = "Vector SVG output"
                textSize = 11.5f
                setTextColor(ThemeManager.textSecondary(dark))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = DialogUiHelpers.dp(context, 8)
                }
            })
            addView(btnCopySvg)
        }
        root.addView(svgToolsRow)

        root.addView(makeFieldLabel("Quality / Dimensions", 10))
        root.addView(qualityDropdown.trigger)
        root.addView(advInfoRow)
        val dimsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, DialogUiHelpers.dp(context, 12), 0, 0)
        }
        val colW = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = DialogUiHelpers.dp(context, 10)
            }
            addView(makeFieldLabel("Width (px)", 0))
            addView(etW)
        }
        val colH = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(makeFieldLabel("Height (px)", 0))
            addView(etH)
        }
        dimsRow.addView(colW)
        dimsRow.addView(colH)
        root.addView(dimsRow)

        fun scaledDimsForArtboard(ab: ArtboardState, requestedActiveW: Int, requestedActiveH: Int): Pair<Int, Int> {
            return if (ab.id == activeAb.id) {
                requestedActiveW.coerceIn(64, AdvanceImageResampler.MAX_DIM) to requestedActiveH.coerceIn(64, AdvanceImageResampler.MAX_DIM)
            } else if (qualityDropdown.selectedId == "original") {
                resolveOriginalDimsForArtboard(ab)
            } else {
                val scale = requestedActiveW.toFloat() / activeAb.width.toFloat().coerceAtLeast(1f)
                (ab.width * scale).roundToInt().coerceIn(64, AdvanceImageResampler.MAX_DIM) to
                    (ab.height * scale).roundToInt().coerceIn(64, AdvanceImageResampler.MAX_DIM)
            }
        }

        fun renderOutputForArtboard(
            ab: ArtboardState,
            isPng: Boolean,
            requestedActiveW: Int,
            requestedActiveH: Int
        ): Bitmap {
            val (outW, outH) = scaledDimsForArtboard(ab, requestedActiveW, requestedActiveH)
            val rawBmp = try {
                val nativeBmp = PixelLabRenderer.exportArtboardToBitmap(
                    context.applicationContext,
                    project,
                    ab,
                    outW,
                    outH,
                    includeBackground = true
                )
                if (isAdvancedSelected && activeAdv.resample && activeAdv.reduceNoisePct > 0) {
                    val method = AdvanceImageResampler.ResampleMethod.entries.find { it.code == activeAdv.methodCode }
                        ?: AdvanceImageResampler.ResampleMethod.AUTO
                    val resampled = AdvanceImageResampler.resampleBitmap(
                        src = nativeBmp,
                        nw = outW,
                        nh = outH,
                        method = method,
                        reduceNoisePct = activeAdv.reduceNoisePct
                    )
                    if (resampled !== nativeBmp && !nativeBmp.isRecycled) nativeBmp.recycle()
                    resampled
                } else {
                    nativeBmp
                }
            } catch (oom: OutOfMemoryError) {
                PixelLabRenderer.clearCache()
                System.gc()
                throw IllegalStateException("Requested dimensions ($outW×$outH) exceed device memory", oom)
            }
            if (!isPng && ab.background.type == BackgroundType.TRANSPARENT) {
                val flat = try {
                    Bitmap.createBitmap(rawBmp.width, rawBmp.height, Bitmap.Config.ARGB_8888)
                } catch (oom: OutOfMemoryError) {
                    if (!rawBmp.isRecycled) rawBmp.recycle()
                    PixelLabRenderer.clearCache()
                    throw IllegalStateException("Export bitmap exceeds device memory", oom)
                }
                val c = Canvas(flat)
                c.drawColor(Color.WHITE)
                c.drawBitmap(rawBmp, 0f, 0f, null)
                if (!rawBmp.isRecycled) rawBmp.recycle()
                return flat
            }
            return rawBmp
        }

        fun safeFilePart(raw: String, fallback: String): String {
            return raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").trim('_').ifBlank { fallback }
        }

        fun openExportDefaultsPopup() {
            val cur = AppSettingsStore.get(context)
            val d = ThemeManager.isDark(context)
            val presetOptions = listOf(
                CompactDropdown.Item("ORIGINAL", "Original (Source Quality)"),
                CompactDropdown.Item("DEFAULT", "Default (Artboard Size)"),
                CompactDropdown.Item("1K", "1K (1024 px)"),
                CompactDropdown.Item("2K", "2K (2048 px)"),
                CompactDropdown.Item("4K", "4K (3840 px)"),
                CompactDropdown.Item("8K", "8K (7680 px)")
            )
            val fmtOptions = listOf(
                CompactDropdown.Item("AUTO", "Auto (JPG / PNG for Transparent)"),
                CompactDropdown.Item("JPG", "JPG (No Transparency)"),
                CompactDropdown.Item("PNG", "PNG (Transparent Supported)"),
                CompactDropdown.Item("SVG", "SVG (Vector)")
            )
            val presetDrop = CompactDropdown.create(context, presetOptions, cur.exportDefaultPreset) {}
            val fmtDrop = CompactDropdown.create(context, fmtOptions, cur.exportDefaultFormat) {}

            val defBody = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(
                    DialogUiHelpers.dp(context, 2),
                    DialogUiHelpers.dp(context, 4),
                    DialogUiHelpers.dp(context, 2),
                    DialogUiHelpers.dp(context, 4)
                )
                addView(makeFieldLabel("Default Resolution / Preset", 0))
                addView(presetDrop.trigger)
                addView(makeFieldLabel("Default Image Format", 12))
                addView(fmtDrop.trigger)
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(
                        DialogUiHelpers.dp(context, 12),
                        DialogUiHelpers.dp(context, 10),
                        DialogUiHelpers.dp(context, 12),
                        DialogUiHelpers.dp(context, 10)
                    )
                    background = GradientDrawable().apply {
                        setColor(ThemeManager.panelSecondaryBg(d))
                        cornerRadius = DialogUiHelpers.dp(context, 10).toFloat()
                        setStroke(DialogUiHelpers.dp(context, 1), ThemeManager.borderColor(d))
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = DialogUiHelpers.dp(context, 14) }
                    addView(TextView(context).apply {
                        text = "These defaults pre-populate the Export Design screen every time you export your work."
                        textSize = 11.5f
                        setLineSpacing(0f, 1.25f)
                        setTextColor(ThemeManager.textSecondary(d))
                    })
                })
            }
            val defScaffold = ThemeManager.buildUnifiedPopupScaffold(
                context = context,
                title = "Export Defaults",
                subtitle = "Applied automatically when opening Export Design",
                fixedHeight = parentExportHeight(),
                scrollableBody = true,
                isNested = true,
                footerActions = listOf(
                    ThemeManager.PopupFooterAction("CANCEL", ThemeManager.textSecondary(d)) { cd -> cd.dismiss() },
                    ThemeManager.PopupFooterAction("SAVE", ThemeManager.accentPrimary(d)) { cd ->
                        val nextPreset = presetDrop.selectedId
                        val nextFmt = fmtDrop.selectedId
                        AppSettingsStore.update(context) {
                            it.copy(exportDefaultPreset = nextPreset, exportDefaultFormat = nextFmt)
                        }
                        val nextFmtId = formatIdForSetting(nextFmt)
                        formatDropdown.selectById(nextFmtId, notify = true)
                        val nextQId = presetIdForSetting(nextPreset)
                        qualityDropdown.selectById(nextQId, notify = true)
                        Toast.makeText(context, "Export defaults saved", Toast.LENGTH_SHORT).show()
                        cd.dismiss()
                    }
                )
            ) { body, _ ->
                body.addView(defBody)
            }
            defScaffold.dialog.show()
        }

        val btnExportSettings = ImageButton(context).apply {
            val sz = DialogUiHelpers.dp(context, 32)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            background = ThemeManager.circleButtonDrawable(context, dark)
            setImageResource(R.drawable.ic_settings)
            setColorFilter(ThemeManager.textPrimary(dark))
            val pad = DialogUiHelpers.dp(context, 6)
            setPadding(pad, pad, pad, pad)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Export Defaults"
            ThemeManager.styleOutlineCircleView(this)
            setOnClickListener { openExportDefaultsPopup() }
        }

        val mainHandler = Handler(Looper.getMainLooper())
        exportScaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = if (hasMultiArtboards) "Export Design" else "Export Image",
            trailingHeaderView = btnExportSettings,
            scrollableBody = true,
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN,
            footerActions = listOf(
                ThemeManager.PopupFooterAction("SHARE", ThemeManager.accentBlue(dark), alignLeft = true) { d ->
                    val isSvg = formatDropdown.selectedId == "2"
                    val isPng = formatDropdown.selectedId == "1"
                    val chosenScope = exportScope
                    val targetAbs = if (chosenScope == 0) listOf(activeAb) else artboards
                    if (isSvg) {
                        val elig = SvgVectorCodec.checkSvgExportEligibility(project, targetAbs)
                        if (!elig.eligible) {
                            SvgInputDialogs.showSvgExportWarningDialog(context, elig.reasonTitle, elig.reasonMessage) {
                                formatDropdown.selectById("1", notify = true)
                            }
                            return@PopupFooterAction
                        }
                    }
                    d.dismiss()
                    val maxCap = AdvanceImageResampler.MAX_DIM
                    val w = etW.text.toString().toIntOrNull()?.coerceIn(64, maxCap) ?: activeAb.width
                    val h = etH.text.toString().toIntOrNull()?.coerceIn(64, maxCap) ?: activeAb.height
                    val appCtx = context.applicationContext
                    RenderCacheManager.renderExecutor.execute {
                        val intentRes = runCatching {
                            when (chosenScope) {
                                0 -> {
                                    if (isSvg) {
                                        val dir = File(appCtx.cacheDir, "exports").apply { mkdirs() }
                                        val f = File(dir, "share_${System.currentTimeMillis()}.svg")
                                        val svgText = SvgVectorCodec.generateSvgForArtboard(project, activeAb, w, h)
                                        f.writeText(svgText, Charsets.UTF_8)
                                        val uri = FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", f)
                                        Intent(Intent.ACTION_SEND).apply {
                                            type = "image/svg+xml"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                    } else {
                                        val bmp = renderOutputForArtboard(activeAb, isPng, w, h)
                                        val shareIntent = createShareBitmapIntent(appCtx, bmp, isPng)
                                        if (!bmp.isRecycled) bmp.recycle()
                                        shareIntent
                                    }
                                }
                                1 -> {
                                    val dir = File(appCtx.cacheDir, "exports").apply { mkdirs() }
                                    val ext = when {
                                        isSvg -> "svg"
                                        isPng -> "png"
                                        else -> "jpg"
                                    }
                                    val format = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                                    val uris = ArrayList<Uri>(artboards.size)
                                    val stamp = System.currentTimeMillis()
                                    artboards.forEachIndexed { idx, ab ->
                                        val f = File(dir, "share_${stamp}_${idx + 1}_${safeFilePart(ab.name, "artboard_${idx + 1}")}.$ext")
                                        if (isSvg) {
                                            val (abW, abH) = scaledDimsForArtboard(ab, w, h)
                                            f.writeText(SvgVectorCodec.generateSvgForArtboard(project, ab, abW, abH), Charsets.UTF_8)
                                        } else {
                                            val bmp = renderOutputForArtboard(ab, isPng, w, h)
                                            FileOutputStream(f).use { out -> bmp.compress(format, 100, out) }
                                            if (!bmp.isRecycled) bmp.recycle()
                                        }
                                        uris.add(FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", f))
                                    }
                                    Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                                        type = when {
                                            isSvg -> "image/svg+xml"
                                            isPng -> "image/png"
                                            else -> "image/jpeg"
                                        }
                                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                }
                                else -> {
                                    val dir = File(appCtx.cacheDir, "exports").apply { mkdirs() }
                                    val ext = when {
                                        isSvg -> "svg"
                                        isPng -> "png"
                                        else -> "jpg"
                                    }
                                    val format = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                                    val projPart = safeFilePart(project.name, "TZ_Design")
                                    val zipFile = File(dir, "${projPart}_artboards_${System.currentTimeMillis()}.zip")
                                    ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                                        artboards.forEachIndexed { idx, ab ->
                                            val entryName = "${String.format(Locale.US, "%02d", idx + 1)}_${safeFilePart(ab.name, "Artboard_${idx + 1}")}.$ext"
                                            val bytes = if (isSvg) {
                                                val (abW, abH) = scaledDimsForArtboard(ab, w, h)
                                                SvgVectorCodec.generateSvgForArtboard(project, ab, abW, abH).toByteArray(Charsets.UTF_8)
                                            } else {
                                                val bmp = renderOutputForArtboard(ab, isPng, w, h)
                                                val baos = ByteArrayOutputStream()
                                                bmp.compress(format, 100, baos)
                                                if (!bmp.isRecycled) bmp.recycle()
                                                baos.toByteArray()
                                            }
                                            zos.putNextEntry(ZipEntry(entryName))
                                            zos.write(bytes)
                                            zos.closeEntry()
                                        }
                                        zos.finish()
                                    }
                                    val uri = FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", zipFile)
                                    Intent(Intent.ACTION_SEND).apply {
                                        type = "application/zip"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                }
                            }
                        }
                        mainHandler.post {
                            if (!isUiAlive(context)) return@post
                            val shareIntent = intentRes.getOrNull()
                            if (shareIntent != null) {
                                runCatching {
                                    context.startActivity(Intent.createChooser(shareIntent, "Share Design"))
                                }.onFailure {
                                    Toast.makeText(appCtx, "Unable to share export", Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                Toast.makeText(appCtx, "Unable to export artboards", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                },
                ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction("SAVE TO GALLERY", ThemeManager.accentPrimary(dark)) { d ->
                    val isSvg = formatDropdown.selectedId == "2"
                    val isPng = formatDropdown.selectedId == "1"
                    val chosenScope = exportScope
                    val targetAbs = if (chosenScope == 0) listOf(activeAb) else artboards
                    if (isSvg) {
                        val elig = SvgVectorCodec.checkSvgExportEligibility(project, targetAbs)
                        if (!elig.eligible) {
                            SvgInputDialogs.showSvgExportWarningDialog(context, elig.reasonTitle, elig.reasonMessage) {
                                formatDropdown.selectById("1", notify = true)
                            }
                            return@PopupFooterAction
                        }
                    }
                    d.dismiss()
                    val maxCap = AdvanceImageResampler.MAX_DIM
                    val w = etW.text.toString().toIntOrNull()?.coerceIn(64, maxCap) ?: activeAb.width
                    val h = etH.text.toString().toIntOrNull()?.coerceIn(64, maxCap) ?: activeAb.height
                    Toast.makeText(
                        context,
                        when {
                            isSvg && chosenScope == 0 -> "Saving SVG vector…"
                            isSvg && chosenScope == 1 -> "Saving ${artboards.size} SVG files…"
                            chosenScope == 1 -> "Saving ${artboards.size} artboards…"
                            chosenScope == 2 -> "Creating ZIP archive…"
                            else -> "Saving image…"
                        },
                        Toast.LENGTH_SHORT
                    ).show()
                    val appCtx = context.applicationContext
                    RenderCacheManager.renderExecutor.execute {
                        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                        val result = runCatching {
                            when (chosenScope) {
                                0 -> {
                                    if (isSvg) {
                                        val svgText = SvgVectorCodec.generateSvgForArtboard(project, activeAb, w, h)
                                        val base = "TZ_${stamp}_${safeFilePart(activeAb.name, "Vector")}"
                                        AppStorageManager.saveExportedSvg(appCtx, svgText, base)
                                    } else {
                                        val bmp = renderOutputForArtboard(activeAb, isPng, w, h)
                                        val saved = AppStorageManager.saveExportedBitmap(appCtx, bmp, isPng)
                                        if (!bmp.isRecycled) bmp.recycle()
                                        saved
                                    }
                                }
                                1 -> {
                                    var savedCount = 0
                                    artboards.forEachIndexed { idx, ab ->
                                        val base = "TZ_${stamp}_${idx + 1}_${safeFilePart(ab.name, "Artboard_${idx + 1}")}"
                                        val (ok, _) = if (isSvg) {
                                            val (abW, abH) = scaledDimsForArtboard(ab, w, h)
                                            val svgText = SvgVectorCodec.generateSvgForArtboard(project, ab, abW, abH)
                                            AppStorageManager.saveExportedSvg(appCtx, svgText, base)
                                        } else {
                                            val bmp = renderOutputForArtboard(ab, isPng, w, h)
                                            val resPair = AppStorageManager.saveExportedBitmap(appCtx, bmp, isPng, fileNameBase = base)
                                            if (!bmp.isRecycled) bmp.recycle()
                                            resPair
                                        }
                                        if (ok) savedCount++
                                    }
                                    (savedCount > 0) to if (savedCount == artboards.size) {
                                        "Saved $savedCount artboards to ${AppStorageManager.ROOT_FOLDER_NAME}/"
                                    } else {
                                        "Saved $savedCount of ${artboards.size} artboards"
                                    }
                                }
                                else -> {
                                    val ext = when {
                                        isSvg -> "svg"
                                        isPng -> "png"
                                        else -> "jpg"
                                    }
                                    val format = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                                    val entries = ArrayList<Pair<String, ByteArray>>(artboards.size)
                                    artboards.forEachIndexed { idx, ab ->
                                        val entryName = "${String.format(Locale.US, "%02d", idx + 1)}_${safeFilePart(ab.name, "Artboard_${idx + 1}")}.$ext"
                                        val bytes = if (isSvg) {
                                            val (abW, abH) = scaledDimsForArtboard(ab, w, h)
                                            SvgVectorCodec.generateSvgForArtboard(project, ab, abW, abH).toByteArray(Charsets.UTF_8)
                                        } else {
                                            val bmp = renderOutputForArtboard(ab, isPng, w, h)
                                            val baos = ByteArrayOutputStream()
                                            bmp.compress(format, 100, baos)
                                            if (!bmp.isRecycled) bmp.recycle()
                                            baos.toByteArray()
                                        }
                                        entries.add(entryName to bytes)
                                    }
                                    val zipBase = "${safeFilePart(project.name, "TZ_Design")}_Artboards_$stamp"
                                    AppStorageManager.saveExportedZip(appCtx, zipBase, entries)
                                }
                            }
                        }
                        mainHandler.post {
                            val msg = result.fold(
                                onSuccess = { (_, label) -> label },
                                onFailure = { "Image too large for device memory" }
                            )
                            Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            )
        ) { body, _ ->
            body.addView(root)
        }
        exportScaffold.dialog.show()
    }

    private fun createShareBitmapIntent(context: Context, bmp: Bitmap, isPng: Boolean): Intent {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val ext = if (isPng) "png" else "jpg"
        val file = File(dir, "share_${System.currentTimeMillis()}.$ext")
        FileOutputStream(file).use { out ->
            bmp.compress(if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 100, out)
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = if (isPng) "image/png" else "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun showSaveProjectDialog(context: Context, project: ProjectState, onSaved: (String) -> Unit) {
        if (!isUiAlive(context)) return
        val dark = ThemeManager.isDark(context)
        val mainHandler = Handler(Looper.getMainLooper())
        val appCtx = context.applicationContext
        val isDefaultName = AppStorageManager.isDefaultProjectName(project.name)

        fun showDialogWithDefaultName(defaultName: String) {
            if (!isUiAlive(context)) return
            val et = EditText(context).apply {
                setText(defaultName)
                setSelection(text.length)
                hint = "My project 1"
                isSingleLine = true
                maxLines = 1
                minimumHeight = DialogUiHelpers.dp(context, 44)
                gravity = Gravity.CENTER_VERTICAL
                imeOptions = EditorInfo.IME_ACTION_DONE
                DialogUiHelpers.styleEditText(context, this, dark)
            }
            val wrap = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                isFocusableInTouchMode = true
                requestFocus()
                setPadding(DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 4), DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 4))
                addView(TextView(context).apply {
                    text = "Project Name"
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.textSecondary(dark))
                    setPadding(0, 0, 0, DialogUiHelpers.dp(context, 4))
                })
                addView(et, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ))
                addView(TextView(context).apply {
                    text = "Saved as .tz in TZ Photo Edit/My Projects"
                    textSize = 11.5f
                    setTextColor(ThemeManager.textSecondary(dark))
                    setPadding(DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 8), 0, 0)
                })
            }
            val scaffold = ThemeManager.buildUnifiedPopupScaffold(
                context = context,
                title = context.getString(R.string.save_project),
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN,
                footerActions = listOf(
                    ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                        d.dismiss()
                    },
                    ThemeManager.PopupFooterAction("OK", ThemeManager.accentPrimary(dark)) { d ->
                        d.dismiss()
                        val rawName = et.text.toString().trim()
                        RenderCacheManager.ioExecutor.execute {
                            val name = rawName.ifBlank { AppStorageManager.suggestNextDefaultProjectName(appCtx) }
                            val existing = AppStorageManager.findExistingProjectFile(appCtx, name)
                            mainHandler.post {
                                if (!isUiAlive(context)) return@post
                                if (existing != null) {
                                    val dupScaffold = ThemeManager.buildUnifiedPopupScaffold(
                                        context = context,
                                        title = "Project Already Exists",
                                        footerActions = listOf(
                                            ThemeManager.PopupFooterAction("SAVE COPY", ThemeManager.accentBlue(dark), alignLeft = true) { dd ->
                                                dd.dismiss()
                                                RenderCacheManager.ioExecutor.execute {
                                                    val copyName = AppStorageManager.generateUniqueCopyName(appCtx, name)
                                                    AppStorageManager.saveProjectToMyProjects(
                                                        context = appCtx,
                                                        project = project,
                                                        targetName = copyName
                                                    )
                                                    mainHandler.post {
                                                        Toast.makeText(appCtx, "Saved copy: $copyName", Toast.LENGTH_SHORT).show()
                                                        if (isUiAlive(context)) onSaved(copyName)
                                                    }
                                                }
                                            },
                                            ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { dd ->
                                                dd.dismiss()
                                            },
                                            ThemeManager.PopupFooterAction("OVERWRITE", ThemeManager.dangerColor(dark)) { dd ->
                                                dd.dismiss()
                                                RenderCacheManager.ioExecutor.execute {
                                                    AppStorageManager.saveProjectToMyProjects(
                                                        context = appCtx,
                                                        project = project,
                                                        targetName = name,
                                                        existingFileToOverwrite = existing
                                                    )
                                                    mainHandler.post {
                                                        Toast.makeText(appCtx, "Project overwritten: $name", Toast.LENGTH_SHORT).show()
                                                        if (isUiAlive(context)) onSaved(name)
                                                    }
                                                }
                                            }
                                        )
                                    ) { dupBody, _ ->
                                        dupBody.addView(TextView(context).apply {
                                            text = "\"$name\" already exists in My Projects. Overwrite existing project or save as a copy?"
                                            textSize = 13.5f
                                            setLineSpacing(0f, 1.25f)
                                            setTextColor(ThemeManager.textSecondary(dark))
                                            setPadding(DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 4), DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 4))
                                        })
                                    }
                                    dupScaffold.dialog.show()
                                } else {
                                    RenderCacheManager.ioExecutor.execute {
                                        AppStorageManager.saveProjectToMyProjects(
                                            context = appCtx,
                                            project = project,
                                            targetName = name
                                        )
                                        mainHandler.post {
                                            Toast.makeText(appCtx, "Project saved: $name.tz", Toast.LENGTH_SHORT).show()
                                            if (isUiAlive(context)) onSaved(name)
                                        }
                                    }
                                }
                            }
                        }
                    }
                )
            ) { body, _ ->
                body.addView(wrap)
            }
            scaffold.dialog.show()
        }

        if (isDefaultName) {
            RenderCacheManager.ioExecutor.execute {
                val suggested = AppStorageManager.suggestNextDefaultProjectName(appCtx)
                mainHandler.post { showDialogWithDefaultName(suggested) }
            }
        } else {
            showDialogWithDefaultName(project.name)
        }
    }

    fun showExportJsonConfirmDialog(
        context: Context,
        title: String,
        defaultFileNameBase: String,
        folderType: AppStorageManager.JsonFolderType,
        jsonContent: String,
        onExported: ((File?) -> Unit)? = null
    ) {
        if (!isUiAlive(context)) return
        val dark = ThemeManager.isDark(context)
        val mainHandler = Handler(Looper.getMainLooper())
        val wrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 4), DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 4))
        }
        wrap.addView(TextView(context).apply {
            text = "Export JSON file to:\nTZ Photo Edit/${folderType.folderName}/"
            textSize = 12.5f
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(0, 0, 0, DialogUiHelpers.dp(context, 8))
        })
        val etName = EditText(context).apply {
            setText(defaultFileNameBase)
            setSelection(text.length)
            hint = "File name (without .json)"
            isSingleLine = true
            maxLines = 1
            minimumHeight = DialogUiHelpers.dp(context, 44)
            gravity = Gravity.CENTER_VERTICAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            DialogUiHelpers.styleEditText(context, this, dark)
        }
        wrap.addView(etName)

        val safExporter = AppStorageManager.JsonBridge.requestSystemExportJson
        val actions = ArrayList<ThemeManager.PopupFooterAction>().apply {
            if (safExporter != null) {
                add(ThemeManager.PopupFooterAction("SAVE COPY...", ThemeManager.accentBlue(dark), alignLeft = true) { d ->
                    d.dismiss()
                    val base = etName.text.toString().trim().removeSuffix(".json").ifBlank { defaultFileNameBase }
                    val safe = AppStorageManager.sanitizeFileName(base, defaultFileNameBase)
                    val appCtx = context.applicationContext
                    RenderCacheManager.ioExecutor.execute {
                        AppStorageManager.saveJsonToFolder(appCtx, folderType, safe, jsonContent)
                    }
                    safExporter("$safe.json", jsonContent)
                })
            }
            add(ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                d.dismiss()
            })
            add(ThemeManager.PopupFooterAction("EXPORT", ThemeManager.accentPrimary(dark)) { d ->
                d.dismiss()
                val base = etName.text.toString().trim().removeSuffix(".json").ifBlank { defaultFileNameBase }
                val appCtx = context.applicationContext
                RenderCacheManager.ioExecutor.execute {
                    val saved = AppStorageManager.saveJsonToFolder(appCtx, folderType, base, jsonContent)
                    mainHandler.post {
                        Toast.makeText(
                            appCtx,
                            "Exported to TZ Photo Edit/${folderType.folderName}/${AppStorageManager.sanitizeFileName(base, defaultFileNameBase)}.json",
                            Toast.LENGTH_SHORT
                        ).show()
                        if (isUiAlive(context)) {
                            onExported?.invoke(saved)
                        }
                    }
                }
            })
        }

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = title,
            footerActions = actions
        ) { body, _ ->
            body.addView(wrap)
        }
        scaffold.dialog.show()
    }

    fun showImportJsonSourceDialog(
        context: Context,
        title: String,
        folderType: AppStorageManager.JsonFolderType,
        onJsonLoaded: (String) -> Unit
    ) {
        if (!isUiAlive(context)) return
        val dark = ThemeManager.isDark(context)
        val dp = context.resources.displayMetrics.density
        fun dpPx(v: Int) = (v * dp).roundToInt()
        val safImporter = AppStorageManager.JsonBridge.requestSystemImportJson

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(2), dpPx(4), dpPx(2), dpPx(4))
        }
        root.addView(TextView(context).apply {
            text = "Saved in TZ Photo Edit/${folderType.folderName}/"
            textSize = 12f
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(0, 0, 0, dpPx(8))
        })

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            DialogUiHelpers.attachAdaptiveMaxHeightScroll(context, this, 0.45f)
        }
        val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        listCol.addView(TextView(context).apply {
            text = "Scanning files…"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(dpPx(8), dpPx(20), dpPx(8), dpPx(20))
        })
        scroll.addView(listCol)
        root.addView(scroll)

        var dismissed = false
        val actions = ArrayList<ThemeManager.PopupFooterAction>().apply {
            if (safImporter != null) {
                add(ThemeManager.PopupFooterAction("BROWSE FILE...", ThemeManager.accentBlue(dark), alignLeft = true) { d ->
                    d.dismiss()
                    safImporter(onJsonLoaded)
                })
            }
            add(ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                d.dismiss()
            })
        }
        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = title,
            footerActions = actions
        ) { body, _ ->
            body.addView(root)
        }
        val dlg = scaffold.dialog
        dlg.setOnDismissListener { dismissed = true }
        dlg.show()

        val appCtx = context.applicationContext
        RenderCacheManager.ioExecutor.execute {
            val files = AppStorageManager.listJsonFiles(appCtx, folderType)
            root.post {
                if (dismissed || !dlg.isShowing || !isUiAlive(context)) return@post
                if (files.isEmpty() && safImporter != null) {
                    dlg.dismiss()
                    safImporter(onJsonLoaded)
                    return@post
                }
                listCol.removeAllViews()
                if (files.isEmpty()) {
                    listCol.addView(TextView(context).apply {
                        text = "No .json files in TZ Photo Edit/${folderType.folderName} yet."
                        textSize = 13f
                        gravity = Gravity.CENTER
                        setTextColor(ThemeManager.textSecondary(dark))
                        setPadding(dpPx(8), dpPx(24), dpPx(8), dpPx(24))
                    })
                } else {
                    val fmt = SimpleDateFormat("MMM dd, hh:mm a", Locale.getDefault())
                    for (f in files) {
                        val card = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = GradientDrawable().apply {
                                setColor(ThemeManager.cardElevatedBg(dark))
                                cornerRadius = dpPx(8).toFloat()
                                setStroke(dpPx(1), ThemeManager.borderColor(dark))
                            }
                            setPadding(dpPx(12), dpPx(10), dpPx(12), dpPx(10))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = dpPx(6) }
                            setOnClickListener {
                                RenderCacheManager.ioExecutor.execute {
                                    val readRes = runCatching { f.readText(Charsets.UTF_8) }
                                    root.post {
                                        if (dismissed || !isUiAlive(context)) return@post
                                        readRes.onSuccess { raw ->
                                            if (dlg.isShowing) dlg.dismiss()
                                            onJsonLoaded(raw)
                                        }.onFailure {
                                            Toast.makeText(context, "Failed to read ${f.name}", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                        }
                        val info = LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        }
                        info.addView(TextView(context).apply {
                            text = f.name
                            textSize = 13.5f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(ThemeManager.textPrimary(dark))
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        })
                        info.addView(TextView(context).apply {
                            text = fmt.format(Date(f.lastModified()))
                            textSize = 11f
                            setTextColor(ThemeManager.textSecondary(dark))
                        })
                        card.addView(info)
                        listCol.addView(card)
                    }
                }
            }
        }
    }
}
