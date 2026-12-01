package com.tzeronehub.imagetools.tzphotoedit.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzeronehub.imagetools.tzphotoedit.R
import com.tzeronehub.imagetools.tzphotoedit.engine.EyedropperStateLogic
import com.tzeronehub.imagetools.tzphotoedit.engine.PixelLabRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.RenderCacheManager
import com.tzeronehub.imagetools.tzphotoedit.model.AppStorageManager
import com.tzeronehub.imagetools.tzphotoedit.model.GradientDirection
import com.tzeronehub.imagetools.tzphotoedit.model.GradientFill
import com.tzeronehub.imagetools.tzphotoedit.model.GradientStop
import com.tzeronehub.imagetools.tzphotoedit.model.JsonPresetCodec
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.ColorWheelView
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.EyedropperCanvasView
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.GradientPreviewBox
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.GradientRangeBar
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.GradientStopsBar
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.GradientThumbView
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.makeCheckerShader
import java.util.Locale
import java.util.Collections
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

object ColorAndGradientDialogs {

    private fun dp(ctx: Context, v: Int): Int =
        (v * ctx.resources.displayMetrics.density).roundToInt()

    private fun isUiAlive(context: Context): Boolean {
        val act = context as? android.app.Activity ?: return true
        return !act.isDestroyed && !act.isFinishing
    }

    private fun formatHexArgbText(color: Int): String {
        val a = Color.alpha(color)
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return String.format(Locale.US, "#%02X%02X%02X - (%d,%d,%d,%d)", r, g, b, a, r, g, b)
    }

    private fun unifiedPopupSize(context: Context): Pair<Int, Int> {
        val dm = context.resources.displayMetrics
        val w = ThemeManager.standardPopupWidth(context)
        val wheelSize = (w - dp(context, 64)).coerceIn(dp(context, 190), dp(context, 250))
        val naturalH = wheelSize + dp(context, 328)
        val maxSafeH = (dm.heightPixels * 0.86f).roundToInt()
        val h = min(naturalH, maxSafeH).coerceAtLeast(dp(context, 380))
        return w to h
    }

    private fun configureUnifiedDialogWindow(
        dialog: Dialog,
        dialogW: Int,
        dialogH: Int,
        isNested: Boolean
    ) {
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            setWindowAnimations(com.tzeronehub.imagetools.tzphotoedit.R.style.TzDialogWindowAnim)
            if (isNested) {
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0f)
            } else {
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(if (ThemeManager.isDark(dialog.context)) 0.62f else 0.45f)
            }
            setGravity(Gravity.CENTER)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
            setLayout(dialogW, dialogH)
        }
    }

    private fun makeUnifiedCardContainer(context: Context): Triple<FrameLayout, LinearLayout, LinearLayout> {
        val dark = ThemeManager.isDark(context)
        val cornerRad = dp(context, 14).toFloat()
        val rootFrame = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(ThemeManager.cardBg(dark))
                cornerRadius = cornerRad
            }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerRad)
                }
            }
        }
        val contentCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val bodyCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        contentCol.addView(bodyCol)
        rootFrame.addView(contentCol)
        if (dark) {
            rootFrame.addView(View(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                isClickable = false
                isFocusable = false
                background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    cornerRadius = cornerRad
                    setStroke(dp(context, 1), ThemeManager.dividerColor(true))
                }
            })
        }
        return Triple(rootFrame, contentCol, bodyCol)
    }

    private fun makeUnifiedHeaderBar(context: Context, title: String): LinearLayout {
        val dark = ThemeManager.isDark(context)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(ThemeManager.panelSecondaryBg(dark))
                setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 11))
                addView(TextView(context).apply {
                    text = title
                    textSize = 16.5f
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(ThemeManager.textPrimary(dark))
                })
            })
            addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1))
                setBackgroundColor(ThemeManager.dividerColor(dark))
            })
        }
    }

    private fun makeFooterButtonsRow(
        context: Context,
        onImportClick: (() -> Unit)? = null,
        onExportClick: (() -> Unit)? = null,
        onCancelClick: () -> Unit,
        onOkClick: () -> Unit
    ): LinearLayout {
        val dark = ThemeManager.isDark(context)
        val teal = ThemeManager.accentPrimary(dark)
        val blue = ThemeManager.accentBlue(dark)
        val selectableBgAttr = TypedValue().also { tv ->
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        }.resourceId
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1))
                setBackgroundColor(ThemeManager.dividerColor(dark))
            })
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(ThemeManager.cardBg(dark))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(context, 54)
                )
                setPadding(dp(context, 12), 0, dp(context, 12), 0)
                if (onImportClick != null) {
                    addView(TextView(context).apply {
                        text = "IMPORT"
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(blue)
                        if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
                        setPadding(dp(context, 6), dp(context, 8), dp(context, 10), dp(context, 8))
                        setOnClickListener { onImportClick() }
                    })
                }
                if (onExportClick != null) {
                    addView(TextView(context).apply {
                        text = "EXPORT"
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(teal)
                        if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
                        setPadding(dp(context, 8), dp(context, 8), dp(context, 10), dp(context, 8))
                        setOnClickListener { onExportClick() }
                    })
                }
                addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })
                addView(TextView(context).apply {
                    text = "CANCEL"
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(teal)
                    if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
                    setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
                    setOnClickListener { onCancelClick() }
                })
                addView(TextView(context).apply {
                    text = "OK"
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(teal)
                    if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
                    setPadding(dp(context, 12), dp(context, 8), dp(context, 8), dp(context, 8))
                    setOnClickListener { onOkClick() }
                })
            }
            addView(row)
        }
    }

    // =========================================================================
    // 1. HSV Color Wheel + 3 Sliders + Eyedropper + Manual Input Dialog
    // =========================================================================

    fun showColorPickerDialog(
        context: Context,
        initialColor: Int,
        project: ProjectState? = null,
        allowImportExport: Boolean = false,
        initialEnabled: Boolean = true,
        onDisable: (() -> Unit)? = null,
        onLiveChange: ((Int) -> Unit)? = null,
        onCancel: (() -> Unit)? = null,
        isNested: Boolean = false,
        nestedMatchHeight: Int? = null,
        onConfirm: (Int) -> Unit
    ) {
        if (!isUiAlive(context)) return
        val hsv = FloatArray(3)
        Color.colorToHSV(initialColor, hsv)
        var alpha = Color.alpha(initialColor)
        var committed = false
        var disabledViaEyedropper = false
        var subDialogShowing = false

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val (dialogW, defaultH) = unifiedPopupSize(context)
        val dialogH = nestedMatchHeight?.takeIf { it > 0 } ?: defaultH
        val (rootFrame, contentCol, card) = makeUnifiedCardContainer(context)
        contentCol.addView(makeUnifiedHeaderBar(context, "Color Picker"), 0)

        fun currentColor(): Int = Color.HSVToColor(alpha, hsv)

        val dark = ThemeManager.isDark(context)
        val previewCircle = object : View(context) {
            private val checkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = makeCheckerShader(context)
            }
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(context, 1).toFloat()
                color = ThemeManager.borderColor(dark)
            }
            override fun onDraw(canvas: Canvas) {
                val r = min(width, height) / 2f - strokePaint.strokeWidth
                val cx = width / 2f
                val cy = height / 2f
                canvas.drawCircle(cx, cy, r, checkerPaint)
                fillPaint.color = currentColor()
                canvas.drawCircle(cx, cy, r, fillPaint)
                canvas.drawCircle(cx, cy, r, strokePaint)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 38), dp(context, 38)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(context, 8)
            }
        }
        card.addView(previewCircle)

        val hexBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(dark))
                cornerRadius = dp(context, 6).toFloat()
                if (dark) setStroke(dp(context, 1), ThemeManager.borderColor(dark))
            }
            setPadding(dp(context, 10), dp(context, 5), dp(context, 8), dp(context, 5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 8) }
        }

        val tvHexInfo = TextView(context).apply {
            text = formatHexArgbText(currentColor())
            textSize = 13f
            setTextColor(ThemeManager.textPrimary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(context, 6)
            }
        }

        fun makeCircleToolBtn(iconRes: Int, desc: String): ImageButton {
            return ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(context, 32), dp(context, 32)).apply {
                    marginStart = dp(context, 6)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (dark) ThemeManager.cardElevatedBg(true) else Color.parseColor("#9CA3AF"))
                    if (dark) setStroke(dp(context, 1), ThemeManager.borderColor(true))
                }
                setImageResource(iconRes)
                setColorFilter(if (dark) ThemeManager.textPrimary(true) else Color.WHITE)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(context, 7), dp(context, 7), dp(context, 7), dp(context, 7))
                contentDescription = desc
                ThemeManager.styleOutlineCircleView(this)
            }
        }

        val btnEyedropper = makeCircleToolBtn(R.drawable.ic_eyedropper, "Eyedropper")
        val btnPencil = makeCircleToolBtn(R.drawable.ic_edit, "Manual Color Input")
        hexBar.addView(tvHexInfo)
        hexBar.addView(btnEyedropper)
        hexBar.addView(btnPencil)
        card.addView(hexBar)

        lateinit var wheelView: ColorWheelView
        lateinit var satBar: GradientRangeBar
        lateinit var valBar: GradientRangeBar
        lateinit var alphaBar: GradientRangeBar

        fun syncAllControls(fireLive: Boolean) {
            val col = currentColor()
            previewCircle.invalidate()
            tvHexInfo.text = formatHexArgbText(col)
            wheelView.setHueSat(hsv[0], hsv[1])
            satBar.setProgress(hsv[1])
            valBar.setProgress(hsv[2])
            alphaBar.setProgress(alpha / 255f)
            satBar.invalidate()
            valBar.invalidate()
            alphaBar.invalidate()
            if (fireLive) {
                onLiveChange?.invoke(col)
            }
        }

        val wheelSize = (dialogW - dp(context, 64)).coerceIn(dp(context, 190), dp(context, 250))
        val wheelSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                bottomMargin = dp(context, 8)
            }
        }
        wheelView = ColorWheelView(context, wheelSize).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            setHueSat(hsv[0], hsv[1])
            onChange = { h, s ->
                hsv[0] = h
                hsv[1] = s
                syncAllControls(fireLive = true)
            }
        }
        wheelSlot.addView(wheelView)
        card.addView(wheelSlot)

        val barH = dp(context, 24)
        val barLp = { bottomDp: Int ->
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, barH).apply {
                bottomMargin = dp(context, bottomDp)
            }
        }

        satBar = GradientRangeBar(context, useChecker = false) {
            val leftCol = Color.HSVToColor(floatArrayOf(hsv[0], 0f, hsv[2]))
            val rightCol = Color.HSVToColor(floatArrayOf(hsv[0], 1f, hsv[2]))
            leftCol to rightCol
        }.apply {
            layoutParams = barLp(8)
            onValueChange = { frac ->
                hsv[1] = frac
                syncAllControls(fireLive = true)
            }
        }

        valBar = GradientRangeBar(context, useChecker = false) {
            val rightCol = Color.HSVToColor(floatArrayOf(hsv[0], hsv[1], 1f))
            Color.BLACK to rightCol
        }.apply {
            layoutParams = barLp(8)
            onValueChange = { frac ->
                hsv[2] = frac
                syncAllControls(fireLive = true)
            }
        }

        alphaBar = GradientRangeBar(context, useChecker = true) {
            val rgb = Color.HSVToColor(hsv) and 0x00FFFFFF
            rgb to (rgb or (0xFF shl 24))
        }.apply {
            layoutParams = barLp(6)
            onValueChange = { frac ->
                alpha = (frac * 255f).roundToInt().coerceIn(0, 255)
                syncAllControls(fireLive = true)
            }
        }

        card.addView(satBar)
        card.addView(valBar)
        card.addView(alphaBar)

        contentCol.addView(
            makeFooterButtonsRow(
                context = context,
                onImportClick = if (allowImportExport) {
                    {
                        Dialogs.showImportJsonSourceDialog(
                            context = context,
                            title = "Import Colors JSON",
                            folderType = AppStorageManager.JsonFolderType.COLORS
                        ) { raw ->
                            runCatching {
                                val imported = JsonPresetCodec.importColorsAndGradientsJson(context, raw)
                                when {
                                    imported.colors.isNotEmpty() -> {
                                        val firstCol = imported.colors.first()
                                        Color.colorToHSV(firstCol, hsv)
                                        alpha = Color.alpha(firstCol)
                                        syncAllControls(fireLive = true)
                                        Toast.makeText(context, "Imported ${imported.colors.size} color(s)", Toast.LENGTH_SHORT).show()
                                    }
                                    imported.gradients.isNotEmpty() -> {
                                        val c = imported.gradients.first().stops.firstOrNull()?.color ?: currentColor()
                                        Color.colorToHSV(c, hsv)
                                        alpha = Color.alpha(c)
                                        syncAllControls(fireLive = true)
                                        Toast.makeText(context, "Imported ${imported.gradients.size} gradient(s)", Toast.LENGTH_SHORT).show()
                                    }
                                    else -> {
                                        Toast.makeText(context, "No colors found in JSON file", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }.onFailure {
                                Toast.makeText(context, "Invalid JSON file", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                } else null,
                onExportClick = if (allowImportExport) {
                    {
                        val json = JsonPresetCodec.exportColorsOnlyJson(context, currentColor())
                        Dialogs.showExportJsonConfirmDialog(
                            context = context,
                            title = "Export Colors JSON",
                            defaultFileNameBase = "tz_colors",
                            folderType = AppStorageManager.JsonFolderType.COLORS,
                            jsonContent = json
                        )
                    }
                } else null,
                onCancelClick = { dialog.dismiss() },
                onOkClick = {
                    committed = true
                    onConfirm(currentColor())
                    dialog.dismiss()
                }
            )
        )

        btnEyedropper.setOnClickListener {
            if (subDialogShowing) return@setOnClickListener
            if (project == null) {
                Toast.makeText(context, "Canvas unavailable for eyedropper", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            subDialogShowing = true
            showEyedropperDialog(
                context = context,
                project = project,
                initialColor = currentColor(),
                initialEnabled = initialEnabled,
                onDisable = if (onDisable != null) {
                    {
                        disabledViaEyedropper = true
                        committed = true
                        onDisable.invoke()
                        dialog.dismiss()
                    }
                } else null,
                isNested = true,
                nestedMatchHeight = dialogH,
                onFinished = { subDialogShowing = false }
            ) { picked ->
                Color.colorToHSV(picked, hsv)
                alpha = Color.alpha(picked)
                syncAllControls(fireLive = true)
            }
        }

        btnPencil.setOnClickListener {
            if (subDialogShowing) return@setOnClickListener
            subDialogShowing = true
            showManualColorInputDialog(
                context = context,
                initialColor = currentColor(),
                onFinished = { subDialogShowing = false }
            ) { picked ->
                Color.colorToHSV(picked, hsv)
                alpha = Color.alpha(picked)
                syncAllControls(fireLive = true)
            }
        }

        dialog.setOnDismissListener {
            if (!committed && !disabledViaEyedropper) {
                onCancel?.invoke()
            }
        }

        syncAllControls(fireLive = false)
        dialog.setContentView(rootFrame, ViewGroup.LayoutParams(dialogW, dialogH))
        configureUnifiedDialogWindow(dialog, dialogW, dialogH, isNested = isNested)
        dialog.show()
        dialog.window?.setLayout(dialogW, dialogH)
    }

    // =========================================================================
    // 2. Manual Hex + R/G/B Input Modal
    // =========================================================================

    private fun showManualColorInputDialog(
        context: Context,
        initialColor: Int,
        onFinished: (() -> Unit)? = null,
        onConfirm: (Int) -> Unit
    ) {
        if (!isUiAlive(context)) {
            onFinished?.invoke()
            return
        }
        var r = Color.red(initialColor)
        var g = Color.green(initialColor)
        var b = Color.blue(initialColor)
        val a = Color.alpha(initialColor)
        var syncing = false

        val dark = ThemeManager.isDark(context)
        val dm = context.resources.displayMetrics
        val dialogW = min(dm.widthPixels - dp(context, 48), dp(context, 340))
        val cornerRad = dp(context, 14).toFloat()

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            setWindowAnimations(R.style.TzDialogWindowAnim)
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0f)
            setGravity(Gravity.CENTER)
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }

        val rootFrame = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(ThemeManager.cardBg(dark))
                cornerRadius = cornerRad
            }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerRad)
                }
            }
        }
        val contentCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        rootFrame.addView(contentCol)
        if (dark) {
            rootFrame.addView(View(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                isClickable = false
                isFocusable = false
                background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    cornerRadius = cornerRad
                    setStroke(dp(context, 1), ThemeManager.dividerColor(true))
                }
            })
        }

        val hdrRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ThemeManager.panelSecondaryBg(dark))
            setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 11))
            addView(TextView(context).apply {
                text = "Color Input"
                textSize = 16.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textPrimary(dark))
            })
        }
        contentCol.addView(hdrRow)
        contentCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1))
            setBackgroundColor(ThemeManager.dividerColor(dark))
        })

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 10))
        }
        contentCol.addView(card)

        val preview = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 36), dp(context, 36)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(context, 10)
            }
        }
        fun updatePreview() {
            val col = Color.argb(a, r, g, b)
            preview.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(col)
                setStroke(dp(context, 1), ThemeManager.borderColor(dark))
            }
        }
        updatePreview()
        card.addView(preview)

        lateinit var etHex: EditText
        lateinit var etR: EditText
        lateinit var etG: EditText
        lateinit var etB: EditText

        fun makeRow(label: String, prefix: String?, inputType: Int, initial: String): Pair<LinearLayout, EditText> {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(context, 4), 0, dp(context, 4))
            }
            row.addView(TextView(context).apply {
                text = label
                textSize = 13.5f
                setTextColor(ThemeManager.textSecondary(dark))
                layoutParams = LinearLayout.LayoutParams(dp(context, 62), LinearLayout.LayoutParams.WRAP_CONTENT)
            })
            if (prefix != null) {
                row.addView(TextView(context).apply {
                    text = prefix
                    textSize = 15f
                    setTextColor(ThemeManager.textPrimary(dark))
                    setPadding(dp(context, 4), 0, dp(context, 4), 0)
                })
            }
            val et = EditText(context).apply {
                setText(initial)
                this.inputType = inputType
                isSingleLine = true
                maxLines = 1
                textSize = 15f
                setTextColor(ThemeManager.textPrimary(dark))
                gravity = Gravity.CENTER_HORIZONTAL
                background = ThemeManager.inputDrawable(context, dark, 6)
                setPadding(dp(context, 8), dp(context, 6), dp(context, 8), dp(context, 6))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(et)
            return row to et
        }

        val hexInit = String.format(Locale.US, "%02X%02X%02X", r, g, b)
        val (rowHex, hexInput) = makeRow("Hex :", "#", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, hexInit)
        etHex = hexInput
        etHex.filters = arrayOf(InputFilter.LengthFilter(8))

        val (rowR, rInput) = makeRow("red :", null, InputType.TYPE_CLASS_NUMBER, r.toString())
        val (rowG, gInput) = makeRow("green :", null, InputType.TYPE_CLASS_NUMBER, g.toString())
        val (rowB, bInput) = makeRow("blue :", null, InputType.TYPE_CLASS_NUMBER, b.toString())
        etR = rInput
        etG = gInput
        etB = bInput

        etHex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val raw = s?.toString()?.trim()?.removePrefix("#") ?: return
                if (raw.length == 6 || raw.length == 8) {
                    val parsed = runCatching { Color.parseColor("#$raw") }.getOrNull() ?: return
                    syncing = true
                    r = Color.red(parsed)
                    g = Color.green(parsed)
                    b = Color.blue(parsed)
                    etR.setText(r.toString())
                    etG.setText(g.toString())
                    etB.setText(b.toString())
                    updatePreview()
                    syncing = false
                }
            }
        })

        fun attachChannelWatcher(et: EditText, setter: (Int) -> Unit) {
            et.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (syncing) return
                    val v = s?.toString()?.toIntOrNull()?.coerceIn(0, 255) ?: return
                    syncing = true
                    setter(v)
                    if (s.toString().toIntOrNull() != v) {
                        et.setText(v.toString())
                        et.setSelection(et.text.length)
                    }
                    etHex.setText(String.format(Locale.US, "%02X%02X%02X", r, g, b))
                    updatePreview()
                    syncing = false
                }
            })
        }
        attachChannelWatcher(etR) { r = it }
        attachChannelWatcher(etG) { g = it }
        attachChannelWatcher(etB) { b = it }

        card.addView(rowHex)
        card.addView(rowR)
        card.addView(rowG)
        card.addView(rowB)

        contentCol.addView(
            makeFooterButtonsRow(
                context = context,
                onCancelClick = { dialog.dismiss() },
                onOkClick = {
                    onConfirm(Color.argb(a, r, g, b))
                    dialog.dismiss()
                }
            )
        )

        dialog.setOnDismissListener { onFinished?.invoke() }
        dialog.setContentView(rootFrame, ViewGroup.LayoutParams(dialogW, ViewGroup.LayoutParams.WRAP_CONTENT))
        dialog.window?.setLayout(dialogW, ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
        dialog.window?.setLayout(dialogW, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    // =========================================================================
    // 3. Layer-by-Layer Eyedropper Popup Modal with Pinch Zoom
    // =========================================================================

    private class EyedropperSourceSpec(
        val thumbLoader: () -> Bitmap?,
        val fullLoader: () -> Bitmap?
    ) {
        @Volatile var thumbBmp: Bitmap? = null
        @Volatile var fullBmp: Bitmap? = null
        fun getOrLoadFull(): Bitmap? {
            fullBmp?.let { if (!it.isRecycled) return it }
            return (fullLoader() ?: thumbBmp)?.also { fullBmp = it }
        }
    }

    private fun showEyedropperDialog(
        context: Context,
        project: ProjectState,
        initialColor: Int,
        initialEnabled: Boolean = true,
        onDisable: (() -> Unit)? = null,
        isNested: Boolean = false,
        nestedMatchHeight: Int? = null,
        onFinished: (() -> Unit)? = null,
        onConfirm: (Int) -> Unit
    ) {
        if (!isUiAlive(context)) {
            onFinished?.invoke()
            return
        }
        val bitmapsToRecycle = Collections.synchronizedSet(HashSet<Bitmap>())
        val appCtx = context.applicationContext
        val specs = ArrayList<EyedropperSourceSpec>()
        val visibleLayers = project.layers.filter { !it.hidden }

        if (visibleLayers.isNotEmpty()) {
            specs.add(
                EyedropperSourceSpec(
                    thumbLoader = {
                        runCatching { PixelLabRenderer.renderProjectPreviewBitmap(appCtx, project, maxDim = 128) }
                            .getOrNull()?.also { bitmapsToRecycle.add(it) }
                    },
                    fullLoader = {
                        val compScale = min(1f, 2048f / max(project.width, project.height).coerceAtLeast(1))
                        val compW = (project.width * compScale).roundToInt().coerceAtLeast(64)
                        val compH = (project.height * compScale).roundToInt().coerceAtLeast(64)
                        runCatching {
                            PixelLabRenderer.exportToBitmap(appCtx, project, compW, compH, includeBackground = true)
                        }.recoverCatching {
                            val fbScale = min(1f, 1280f / max(project.width, project.height).coerceAtLeast(1))
                            val fw = (project.width * fbScale).roundToInt().coerceAtLeast(64)
                            val fh = (project.height * fbScale).roundToInt().coerceAtLeast(64)
                            PixelLabRenderer.exportToBitmap(appCtx, project, fw, fh, includeBackground = true)
                        }.getOrNull()?.also { bitmapsToRecycle.add(it) }
                    }
                )
            )
        }

        specs.add(
            EyedropperSourceSpec(
                thumbLoader = {
                    runCatching { PixelLabRenderer.renderProjectPreviewBitmap(appCtx, project.copy(layers = emptyList()), maxDim = 128) }
                        .getOrNull()?.also { bitmapsToRecycle.add(it) }
                },
                fullLoader = {
                    runCatching {
                        PixelLabRenderer.renderBackgroundHighResBitmap(appCtx, project, 2048)
                    }.recoverCatching {
                        PixelLabRenderer.renderBackgroundHighResBitmap(appCtx, project, 1280)
                    }.getOrNull()?.also { bitmapsToRecycle.add(it) }
                }
            )
        )

        for (layer in visibleLayers) {
            specs.add(
                EyedropperSourceSpec(
                    thumbLoader = {
                        runCatching { PixelLabRenderer.renderLayerPreviewBitmap(appCtx, layer, 128) }
                            .getOrNull()?.also { bitmapsToRecycle.add(it) }
                    },
                    fullLoader = {
                        runCatching { PixelLabRenderer.renderLayerHighResBitmap(appCtx, layer, 1600) }
                            .getOrNull()?.also { bitmapsToRecycle.add(it) }
                    }
                )
            )
        }

        if (specs.isEmpty()) {
            onFinished?.invoke()
            Toast.makeText(context, "Nothing on canvas to sample", Toast.LENGTH_SHORT).show()
            return
        }

        val dismissed = java.util.concurrent.atomic.AtomicBoolean(false)
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val dark = ThemeManager.isDark(context)
        val (dialogW, defaultH) = unifiedPopupSize(context)
        val dialogH = nestedMatchHeight?.takeIf { it > 0 } ?: defaultH
        var sampledColor = initialColor
        val (rootFrame, contentCol, card) = makeUnifiedCardContainer(context)
        contentCol.addView(makeUnifiedHeaderBar(context, "Eyedropper"), 0)

        // Top Sampled Color Preview Dot + Enable Toggle (matching tool enable switches)
        val previewDot = object : View(context) {
            private val checkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = makeCheckerShader(context)
            }
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(context, 1).toFloat()
                color = ThemeManager.borderColor(dark)
            }
            override fun onDraw(canvas: Canvas) {
                val r = min(width, height) / 2f - strokePaint.strokeWidth
                val cx = width / 2f
                val cy = height / 2f
                canvas.drawCircle(cx, cy, r, checkerPaint)
                fillPaint.color = sampledColor
                canvas.drawCircle(cx, cy, r, fillPaint)
                canvas.drawCircle(cx, cy, r, strokePaint)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 36), dp(context, 36)).apply {
                marginEnd = dp(context, 12)
            }
        }
        val swEyedropperEnable = SwitchMaterial(context).apply {
            isChecked = initialEnabled
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            ThemeManager.applySwitchTheme(this, dark)
        }
        val tvEnableStatus = TextView(context).apply {
            text = "Enabled : "
            textSize = 13f
            setTextColor(ThemeManager.textSecondary(dark))
        }
        val topPreviewHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 8) }
            addView(previewDot)
            addView(tvEnableStatus)
            addView(swEyedropperEnable)
        }
        card.addView(topPreviewHeader)

        // Hex + Zoom Pill + Hand Tool Bar
        val infoBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(dark))
                cornerRadius = dp(context, 6).toFloat()
                if (dark) setStroke(dp(context, 1), ThemeManager.borderColor(true))
            }
            setPadding(dp(context, 10), dp(context, 5), dp(context, 8), dp(context, 5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 8) }
        }
        val tvSampledHex = TextView(context).apply {
            text = formatHexArgbText(sampledColor)
            textSize = 12f
            setTextColor(ThemeManager.textPrimary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(context, 6)
            }
        }
        val zoomPillBg = GradientDrawable().apply {
            setColor(ThemeManager.cardElevatedBg(dark))
            cornerRadius = dp(context, 14).toFloat()
            if (dark) setStroke(dp(context, 1), ThemeManager.borderColor(true))
        }
        val zoomPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            minimumWidth = dp(context, 32)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(context, 32)
            )
            setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4))
            background = zoomPillBg
        }
        val ivZoomIcon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 16), dp(context, 16))
            setImageResource(R.drawable.ic_zoom)
            setColorFilter(ThemeManager.textPrimary(dark))
        }
        val tvZoomPct = TextView(context).apply {
            text = "100%"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            setPadding(dp(context, 4), 0, 0, 0)
            visibility = View.GONE
        }
        zoomPill.addView(ivZoomIcon)
        zoomPill.addView(tvZoomPct)

        val handToolBg = GradientDrawable().apply {
            cornerRadius = dp(context, 10).toFloat()
        }
        val btnHandTool = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 32), dp(context, 32)).apply {
                marginStart = dp(context, 6)
            }
            background = handToolBg
            setImageResource(R.drawable.ic_hand)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
            contentDescription = "Hand Tool"
        }

        infoBar.addView(tvSampledHex)
        infoBar.addView(zoomPill)
        infoBar.addView(btnHandTool)
        card.addView(infoBar)

        // Layer Thumbnails Strip
        val thumbStripBg = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                setColor(if (dark) Color.parseColor("#141416") else Color.parseColor("#3B3B3B"))
                cornerRadius = dp(context, 6).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(context, 54)
            ).apply { bottomMargin = dp(context, 8) }
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 6), dp(context, 5), dp(context, 6), dp(context, 5))
        }
        val thumbScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val thumbRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        thumbScroll.addView(thumbRow)
        thumbStripBg.addView(thumbScroll)
        card.addView(thumbStripBg)

        // Zoomable Canvas Sampling Box fills remaining vertical space in fixed container
        val canvasContainer = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { bottomMargin = dp(context, 6) }
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#262626"))
                cornerRadius = dp(context, 6).toFloat()
                setStroke(dp(context, 1), ThemeManager.borderColor(dark))
            }
            clipToOutline = true
        }
        val canvasView = EyedropperCanvasView(context).apply {
            pickingEnabled = initialEnabled
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        canvasContainer.addView(canvasView)
        card.addView(canvasContainer)

        fun syncHandToolUi() {
            val active = canvasView.handToolEnabled
            if (active) {
                handToolBg.setColor(ThemeManager.accentPrimary(dark))
                handToolBg.setStroke(dp(context, 1), ThemeManager.accentBlue(dark))
                btnHandTool.setColorFilter(Color.WHITE)
                btnHandTool.alpha = 1f
            } else {
                handToolBg.setColor(ThemeManager.cardElevatedBg(dark))
                handToolBg.setStroke(dp(context, 1), ThemeManager.borderColor(dark))
                btnHandTool.setColorFilter(ThemeManager.textPrimary(dark))
                btnHandTool.alpha = 0.85f
            }
            btnHandTool.invalidate()
        }
        fun syncEnableStatusUi(checked: Boolean) {
            previewDot.alpha = if (checked) 1f else 0.45f
            tvSampledHex.text = if (checked || onDisable == null) {
                formatHexArgbText(sampledColor)
            } else {
                "Disabled — tap OK to clear"
            }
        }
        syncHandToolUi()
        syncEnableStatusUi(initialEnabled)
        swEyedropperEnable.setOnCheckedChangeListener { _, checked ->
            canvasView.pickingEnabled = checked
            canvasView.invalidate()
            syncEnableStatusUi(checked)
        }
        btnHandTool.setOnClickListener {
            canvasView.handToolEnabled = !canvasView.handToolEnabled
            syncHandToolUi()
        }

        var selectedIdx = 0
        val thumbFrames = ArrayList<FrameLayout>()
        val thumbImageViews = ArrayList<ImageView>()

        fun refreshThumbBorders() {
            for (i in thumbFrames.indices) {
                val frame = thumbFrames[i]
                frame.background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1E293B"))
                    cornerRadius = dp(context, 4).toFloat()
                    setStroke(
                        dp(context, if (i == selectedIdx) 2 else 1),
                        if (i == selectedIdx) Color.WHITE else Color.parseColor("#64748B")
                    )
                }
            }
        }

        for (i in specs.indices) {
            val spec = specs[i]
            val frame = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(context, 42), dp(context, 42)).apply {
                    marginEnd = dp(context, 6)
                }
                setPadding(dp(context, 2), dp(context, 2), dp(context, 2), dp(context, 2))
            }
            val iv = ImageView(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            frame.addView(iv)
            thumbImageViews.add(iv)
            frame.setOnClickListener {
                if (i == selectedIdx) return@setOnClickListener
                selectedIdx = i
                refreshThumbBorders()
                val reqIdx = i
                RenderCacheManager.renderExecutor.execute {
                    if (dismissed.get()) return@execute
                    val full = spec.getOrLoadFull() ?: return@execute
                    canvasView.post {
                        if (!dismissed.get() && isUiAlive(context) && dialog.isShowing && selectedIdx == reqIdx && !full.isRecycled) {
                            canvasView.setTargetBitmap(full)
                        }
                    }
                }
            }
            thumbFrames.add(frame)
            thumbRow.addView(frame)

            RenderCacheManager.renderExecutor.execute {
                if (dismissed.get()) return@execute
                val tb = spec.thumbLoader()?.also { spec.thumbBmp = it } ?: return@execute
                iv.post {
                    if (!dismissed.get() && isUiAlive(context) && dialog.isShowing && !tb.isRecycled) {
                        iv.setImageBitmap(tb)
                    }
                }
            }
        }
        refreshThumbBorders()

        canvasView.onColorSampled = { col ->
            sampledColor = col
            previewDot.invalidate()
            if (swEyedropperEnable.isChecked || onDisable == null) {
                tvSampledHex.text = formatHexArgbText(col)
            }
        }
        canvasView.onSampleCommitted = { col ->
            sampledColor = col
            previewDot.invalidate()
            if (!swEyedropperEnable.isChecked) {
                swEyedropperEnable.isChecked = true
            }
            onConfirm(col)
            dialog.dismiss()
        }
        canvasView.onZoomStateChanged = { zoom ->
            val pct = (zoom * 100f).roundToInt()
            if (pct > 101) {
                tvZoomPct.text = "$pct%"
                tvZoomPct.visibility = View.VISIBLE
                zoomPillBg.setColor(ThemeManager.accentPrimary(dark))
                ivZoomIcon.setColorFilter(Color.WHITE)
                tvZoomPct.setTextColor(Color.WHITE)
            } else {
                tvZoomPct.text = "100%"
                tvZoomPct.visibility = View.GONE
                zoomPillBg.setColor(ThemeManager.cardElevatedBg(dark))
                ivZoomIcon.setColorFilter(ThemeManager.textPrimary(dark))
                tvZoomPct.setTextColor(ThemeManager.textPrimary(dark))
            }
            zoomPill.invalidate()
        }
        zoomPill.setOnClickListener {
            canvasView.cycleZoom()
        }
        zoomPill.setOnLongClickListener {
            canvasView.resetZoom()
            true
        }

        // Load initial full-res sampling bitmap asynchronously
        RenderCacheManager.renderExecutor.execute {
            if (dismissed.get()) return@execute
            val initBmp = specs[0].getOrLoadFull() ?: return@execute
            canvasView.post {
                if (!dismissed.get() && isUiAlive(context) && dialog.isShowing && selectedIdx == 0 && !initBmp.isRecycled) {
                    canvasView.setTargetBitmap(initBmp)
                }
            }
        }

        // Bottom CANCEL / OK row (matching Unified 54dp footer bar)
        contentCol.addView(
            makeFooterButtonsRow(
                context = context,
                onCancelClick = { dialog.dismiss() },
                onOkClick = {
                    val effectiveEnabled = swEyedropperEnable.isChecked || onDisable == null
                    EyedropperStateLogic.commitDialogChoice(
                        isEnabled = effectiveEnabled,
                        sampledColor = sampledColor,
                        onApplyColor = onConfirm,
                        onDisable = onDisable
                    )
                    dialog.dismiss()
                }
            )
        )

        lateinit var dialogRoot: FrameLayout
        val loupeOverlay = object : View(context) {
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                canvasView.drawExternalLoupeOverlay(canvas, dialogRoot)
            }
        }.apply {
            isClickable = false
            isFocusable = false
        }
        dialogRoot = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }
        dialogRoot.addView(
            rootFrame,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        canvasView.onLoupeOverlayInvalidated = { loupeOverlay.invalidate() }
        dialogRoot.addView(
            loupeOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        dialog.setOnDismissListener {
            dismissed.set(true)
            canvasView.clearTargetBitmap()
            for (iv in thumbImageViews) {
                iv.setImageDrawable(null)
            }
            synchronized(bitmapsToRecycle) {
                for (b in bitmapsToRecycle) {
                    if (!b.isRecycled) b.recycle()
                }
                bitmapsToRecycle.clear()
            }
            onFinished?.invoke()
        }

        dialog.setContentView(dialogRoot, ViewGroup.LayoutParams(dialogW, dialogH))
        configureUnifiedDialogWindow(dialog, dialogW, dialogH, isNested = isNested)
        dialog.show()
        dialog.window?.setLayout(dialogW, dialogH)
    }

    // =========================================================================
    // 4. Visual Gradient Editor Dialog (Presets, Handles, Stops, 6 Action Buttons)
    // =========================================================================

    fun showGradientMakerDialog(
        context: Context,
        initial: GradientFill,
        project: ProjectState? = null,
        allowImportExport: Boolean = false,
        onLiveChange: ((GradientFill) -> Unit)? = null,
        onCancel: (() -> Unit)? = null,
        isNested: Boolean = false,
        nestedMatchHeight: Int? = null,
        onConfirm: (GradientFill) -> Unit
    ) {
        if (!isUiAlive(context)) return
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val (dialogW, defaultH) = unifiedPopupSize(context)
        val dialogH = nestedMatchHeight?.takeIf { it > 0 } ?: defaultH
        var committed = false
        var subDialogShowing = false

        var curType = initial.type
        val stops = initial.stops
            .map { GradientStop(it.offset.coerceIn(0f, 1f), it.color) }
            .sortedBy { it.offset }
            .toMutableList()
            .apply {
                if (size < 2) {
                    clear()
                    add(GradientStop(0f, Color.parseColor("#388DFF")))
                    add(GradientStop(1f, Color.parseColor("#FFFFFF")))
                }
            }
        var selectedStopIdx = 0

        fun defaultCoordsFor(dir: GradientDirection, angle: Float): FloatArray {
            return when (dir) {
                GradientDirection.LINEAR_H -> floatArrayOf(0f, 0.5f, 1f, 0.5f)
                GradientDirection.LINEAR_V -> floatArrayOf(0.5f, 0f, 0.5f, 1f)
                GradientDirection.LINEAR_DIAG -> {
                    val norm = ((angle % 360f) + 360f) % 360f
                    if (norm in 20f..80f) floatArrayOf(1f, 0f, 0f, 1f)
                    else floatArrayOf(0f, 0f, 1f, 1f)
                }
                GradientDirection.RADIAL -> floatArrayOf(0.5f, 0.5f, 1f, 0.5f)
            }
        }

        val initCoords = if (
            initial.startX != null && initial.startY != null &&
            initial.endX != null && initial.endY != null
        ) {
            floatArrayOf(initial.startX, initial.startY, initial.endX, initial.endY)
        } else {
            defaultCoordsFor(initial.type, initial.angle)
        }

        var sx = initCoords[0]
        var sy = initCoords[1]
        var ex = initCoords[2]
        var ey = initCoords[3]

        fun buildCurrentGradient(): GradientFill {
            val angleDeg = ((Math.toDegrees(atan2((ey - sy).toDouble(), (ex - sx).toDouble())) + 90.0 + 360.0) % 360.0).toFloat()
            val sortedStops = stops.map { GradientStop(it.offset.coerceIn(0f, 1f), it.color) }.sortedBy { it.offset }
            return GradientFill(
                type = curType,
                angle = if (curType == GradientDirection.RADIAL) 0f else angleDeg,
                stops = sortedStops,
                startX = sx,
                startY = sy,
                endX = ex,
                endY = ey
            )
        }

        val (rootFrame, contentCol, card) = makeUnifiedCardContainer(context)
        contentCol.addView(makeUnifiedHeaderBar(context, "Gradient Editor"), 0)

        // Preset geometry definitions (6 thumbnails matching Video 2)
        data class GradGeomPreset(
            val dir: GradientDirection,
            val angle: Float,
            val sx: Float,
            val sy: Float,
            val ex: Float,
            val ey: Float
        )
        val presets = listOf(
            GradGeomPreset(GradientDirection.LINEAR_H, 90f, 0f, 0.5f, 1f, 0.5f),
            GradGeomPreset(GradientDirection.LINEAR_V, 180f, 0.5f, 0f, 0.5f, 1f),
            GradGeomPreset(GradientDirection.LINEAR_DIAG, 135f, 0f, 0f, 1f, 1f),
            GradGeomPreset(GradientDirection.LINEAR_DIAG, 45f, 1f, 0f, 0f, 1f),
            GradGeomPreset(GradientDirection.RADIAL, 0f, 0.5f, 0.5f, 1f, 0.5f),
            GradGeomPreset(GradientDirection.RADIAL, 0f, 0.5f, 0.5f, 0.96f, 0.96f)
        )
        var activePresetIdx = presets.indexOfFirst { p ->
            p.dir == curType &&
                kotlin.math.abs(p.sx - sx) < 0.08f &&
                kotlin.math.abs(p.sy - sy) < 0.08f &&
                kotlin.math.abs(p.ex - ex) < 0.08f &&
                kotlin.math.abs(p.ey - ey) < 0.08f
        }

        // 1. Row of 6 preset thumbnails
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 8) }
        }
        val presetViews = ArrayList<GradientThumbView>(presets.size)

        lateinit var previewBox: GradientPreviewBox
        lateinit var stopsBar: GradientStopsBar

        fun syncAll(fireLive: Boolean) {
            previewBox.updateState(curType, stops, sx, sy, ex, ey)
            stopsBar.updateState(stops, selectedStopIdx)
            for (i in presetViews.indices) {
                presetViews[i].updateStops(stops, selected = (i == activePresetIdx))
            }
            if (fireLive) {
                onLiveChange?.invoke(buildCurrentGradient())
            }
        }

        for ((idx, preset) in presets.withIndex()) {
            val tv = GradientThumbView(
                ctx = context,
                dir = preset.dir,
                sx = preset.sx,
                sy = preset.sy,
                ex = preset.ex,
                ey = preset.ey
            ).apply {
                val size = dp(context, 36)
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    setMargins(dp(context, 3), 0, dp(context, 3), 0)
                }
                setOnClickListener {
                    activePresetIdx = idx
                    curType = preset.dir
                    sx = preset.sx
                    sy = preset.sy
                    ex = preset.ex
                    ey = preset.ey
                    syncAll(fireLive = true)
                }
            }
            presetViews.add(tv)
            presetRow.addView(tv)
        }
        card.addView(presetRow)

        // 2. Large live gradient preview box fills remaining vertical space in fixed container
        val previewSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { bottomMargin = dp(context, 8) }
        }
        previewBox = GradientPreviewBox(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            onHandlesChanged = { nsx, nsy, nex, ney ->
                sx = nsx
                sy = nsy
                ex = nex
                ey = ney
                activePresetIdx = -1
                syncAll(fireLive = true)
            }
        }
        previewSlot.addView(previewBox)
        card.addView(previewSlot)

        // 3. Gradient bar + stop markers
        stopsBar = GradientStopsBar(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(context, 48)
            ).apply { bottomMargin = dp(context, 8) }
            onSelectStop = { idx ->
                selectedStopIdx = idx.coerceIn(0, stops.lastIndex)
                syncAll(fireLive = false)
            }
            onMoveStop = { idx, newOffset ->
                val targetStop = stops[idx].copy(offset = newOffset.coerceIn(0f, 1f))
                stops[idx] = targetStop
                // Keep stops sorted while keeping selectedStopIdx pointing to the moved stop
                val indexed = stops.mapIndexed { i, st -> i to st }.sortedBy { it.second.offset }
                stops.clear()
                indexed.forEachIndexed { newPos, pair ->
                    stops.add(pair.second)
                    if (pair.first == idx) selectedStopIdx = newPos
                }
                syncAll(fireLive = true)
            }
        }
        card.addView(stopsBar)

        // 4. Row of 6 round blue buttons: +, -, <, reverse, >, paint-bucket
        val actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 6) }
        }
        val dark = ThemeManager.isDark(context)
        val blueBg = if (dark) ThemeManager.accentPrimary(true) else Color.parseColor("#1E88E5")

        fun makeBlueCircleIconBtn(iconRes: Int, desc: String, onClick: () -> Unit): ImageButton {
            return ImageButton(context).apply {
                val sz = dp(context, 38)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                    setMargins(dp(context, 4), 0, dp(context, 4), 0)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(blueBg)
                }
                setImageResource(iconRes)
                setColorFilter(Color.WHITE)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(context, 9), dp(context, 9), dp(context, 9), dp(context, 9))
                contentDescription = desc
                ThemeManager.styleOutlineCircleView(this)
                setOnClickListener { onClick() }
            }
        }

        // "+" Add stop
        actionsRow.addView(makeBlueCircleIconBtn(R.drawable.ic_plus_simple, "Add Stop") {
            val curStop = stops[selectedStopIdx]
            val neighborIdx = if (selectedStopIdx < stops.lastIndex) selectedStopIdx + 1 else selectedStopIdx - 1
            val neighbor = stops.getOrElse(neighborIdx) { curStop }
            val newOff = ((curStop.offset + neighbor.offset) / 2f).coerceIn(0f, 1f)
            val newCol = blendArgb(curStop.color, neighbor.color, 0.5f)
            val newStop = GradientStop(newOff, newCol)
            stops.add(newStop)
            stops.sortBy { it.offset }
            selectedStopIdx = stops.indexOf(newStop).coerceAtLeast(0)
            syncAll(fireLive = true)
        })

        // "-" Remove stop
        actionsRow.addView(makeBlueCircleIconBtn(R.drawable.ic_minus, "Remove Stop") {
            if (stops.size <= 2) {
                Toast.makeText(context, "At least 2 stops required", Toast.LENGTH_SHORT).show()
                return@makeBlueCircleIconBtn
            }
            stops.removeAt(selectedStopIdx)
            selectedStopIdx = selectedStopIdx.coerceIn(0, stops.lastIndex)
            syncAll(fireLive = true)
        })

        // "<" Move stop left
        actionsRow.addView(makeBlueCircleIconBtn(R.drawable.ic_chevron_left, "Move Stop Left") {
            val idx = selectedStopIdx
            val moved = stops[idx].copy(offset = (stops[idx].offset - 0.03f).coerceIn(0f, 1f))
            stops[idx] = moved
            val indexed = stops.mapIndexed { i, st -> i to st }.sortedBy { it.second.offset }
            stops.clear()
            indexed.forEachIndexed { newPos, pair ->
                stops.add(pair.second)
                if (pair.first == idx) selectedStopIdx = newPos
            }
            syncAll(fireLive = true)
        })

        // "◉" Reverse stops
        val btnReverse = object : View(context) {
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = blueBg }
            private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = dp(context, 2).toFloat()
            }
            private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            override fun onDraw(canvas: Canvas) {
                val cx = width / 2f
                val cy = height / 2f
                val r = min(width, height) / 2f
                canvas.drawCircle(cx, cy, r, fillPaint)
                canvas.drawCircle(cx, cy, r * 0.44f, ringPaint)
                canvas.drawCircle(cx, cy, r * 0.19f, dotPaint)
            }
        }.apply {
            val sz = dp(context, 38)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                setMargins(dp(context, 4), 0, dp(context, 4), 0)
            }
            contentDescription = "Reverse Stops"
            ThemeManager.styleOutlineCircleView(this)
            setOnClickListener {
                val selectedObj = stops[selectedStopIdx]
                val flipped = stops.map { st ->
                    GradientStop((1f - st.offset).coerceIn(0f, 1f), st.color)
                }.reversed()
                val targetIdx = stops.size - 1 - selectedStopIdx
                stops.clear()
                stops.addAll(flipped)
                selectedStopIdx = targetIdx.coerceIn(0, stops.lastIndex)
                if (stops[selectedStopIdx].color != selectedObj.color) {
                    selectedStopIdx = stops.indexOfFirst { it.color == selectedObj.color }.coerceAtLeast(0)
                }
                syncAll(fireLive = true)
            }
        }
        actionsRow.addView(btnReverse)

        // ">" Move stop right
        actionsRow.addView(makeBlueCircleIconBtn(R.drawable.ic_chevron_right, "Move Stop Right") {
            val idx = selectedStopIdx
            val moved = stops[idx].copy(offset = (stops[idx].offset + 0.03f).coerceIn(0f, 1f))
            stops[idx] = moved
            val indexed = stops.mapIndexed { i, st -> i to st }.sortedBy { it.second.offset }
            stops.clear()
            indexed.forEachIndexed { newPos, pair ->
                stops.add(pair.second)
                if (pair.first == idx) selectedStopIdx = newPos
            }
            syncAll(fireLive = true)
        })

        // Paint-bucket: edit selected stop color via Color Picker Dialog
        actionsRow.addView(makeBlueCircleIconBtn(R.drawable.ic_color_fill, "Edit Stop Color") {
            if (subDialogShowing) return@makeBlueCircleIconBtn
            subDialogShowing = true
            val editIdx = selectedStopIdx.coerceIn(0, stops.lastIndex)
            val prevCol = stops[editIdx].color
            showColorPickerDialog(
                context = context,
                initialColor = prevCol,
                project = project,
                onLiveChange = { c ->
                    stops[editIdx] = stops[editIdx].copy(color = c)
                    syncAll(fireLive = true)
                },
                onCancel = {
                    subDialogShowing = false
                    stops[editIdx] = stops[editIdx].copy(color = prevCol)
                    syncAll(fireLive = true)
                },
                isNested = true,
                nestedMatchHeight = dialogH,
                onConfirm = { c ->
                    subDialogShowing = false
                    stops[editIdx] = stops[editIdx].copy(color = c)
                    syncAll(fireLive = true)
                }
            )
        })
        card.addView(actionsRow)

        // 5. IMPORT / EXPORT (only for primary color tools) / CANCEL / OK
        contentCol.addView(
            makeFooterButtonsRow(
                context = context,
                onImportClick = if (allowImportExport) {
                    {
                        Dialogs.showImportJsonSourceDialog(
                            context = context,
                            title = "Import Gradients JSON",
                            folderType = AppStorageManager.JsonFolderType.GRADIENTS
                        ) { raw ->
                            runCatching {
                                val imported = JsonPresetCodec.importColorsAndGradientsJson(context, raw)
                                when {
                                    imported.gradients.isNotEmpty() -> {
                                        val g = imported.gradients.first()
                                        curType = g.type
                                        stops.clear()
                                        stops.addAll(g.stops.map { GradientStop(it.offset.coerceIn(0f, 1f), it.color) }.sortedBy { it.offset })
                                        val coords = if (g.startX != null && g.startY != null && g.endX != null && g.endY != null) {
                                            floatArrayOf(g.startX, g.startY, g.endX, g.endY)
                                        } else {
                                            defaultCoordsFor(g.type, g.angle)
                                        }
                                        sx = coords[0]
                                        sy = coords[1]
                                        ex = coords[2]
                                        ey = coords[3]
                                        selectedStopIdx = 0
                                        activePresetIdx = -1
                                        syncAll(fireLive = true)
                                        Toast.makeText(context, "Imported ${imported.gradients.size} gradient(s)", Toast.LENGTH_SHORT).show()
                                    }
                                    imported.colors.size >= 2 -> {
                                        stops.clear()
                                        val n = (imported.colors.size - 1).coerceAtLeast(1)
                                        imported.colors.forEachIndexed { idx, col ->
                                            stops.add(GradientStop(idx.toFloat() / n.toFloat(), col))
                                        }
                                        selectedStopIdx = 0
                                        syncAll(fireLive = true)
                                        Toast.makeText(context, "Imported gradient from ${imported.colors.size} colors", Toast.LENGTH_SHORT).show()
                                    }
                                    else -> {
                                        Toast.makeText(context, "No gradients found in JSON file", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }.onFailure {
                                Toast.makeText(context, "Invalid JSON file", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                } else null,
                onExportClick = if (allowImportExport) {
                    {
                        val json = JsonPresetCodec.exportGradientsOnlyJson(context, buildCurrentGradient())
                        Dialogs.showExportJsonConfirmDialog(
                            context = context,
                            title = "Export Gradients JSON",
                            defaultFileNameBase = "tz_gradients",
                            folderType = AppStorageManager.JsonFolderType.GRADIENTS,
                            jsonContent = json
                        )
                    }
                } else null,
                onCancelClick = { dialog.dismiss() },
                onOkClick = {
                    committed = true
                    onConfirm(buildCurrentGradient())
                    dialog.dismiss()
                }
            )
        )

        dialog.setOnDismissListener {
            if (!committed) {
                onCancel?.invoke()
            }
        }

        syncAll(fireLive = false)
        dialog.setContentView(rootFrame, ViewGroup.LayoutParams(dialogW, dialogH))
        configureUnifiedDialogWindow(dialog, dialogW, dialogH, isNested = isNested)
        dialog.show()
        dialog.window?.setLayout(dialogW, dialogH)
    }

    private fun blendArgb(c1: Int, c2: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val a = (Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * f).roundToInt()
        val r = (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * f).roundToInt()
        val g = (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * f).roundToInt()
        val b = (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * f).roundToInt()
        return Color.argb(a, r, g, b)
    }

}
