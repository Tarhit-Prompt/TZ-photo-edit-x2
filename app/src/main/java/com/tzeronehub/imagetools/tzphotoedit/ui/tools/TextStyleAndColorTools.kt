package com.tzeronehub.imagetools.tzphotoedit.ui.tools

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzeronehub.imagetools.tzphotoedit.R
import com.tzeronehub.imagetools.tzphotoedit.engine.EyedropperStateLogic
import com.tzeronehub.imagetools.tzphotoedit.engine.PixelLabRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.RenderCacheManager
import com.tzeronehub.imagetools.tzphotoedit.engine.ShapePathBuilder
import com.tzeronehub.imagetools.tzphotoedit.model.AppDefaults
import com.tzeronehub.imagetools.tzphotoedit.model.AppStorageManager
import com.tzeronehub.imagetools.tzphotoedit.model.ArrowLayer
import com.tzeronehub.imagetools.tzphotoedit.model.AssetRepository
import com.tzeronehub.imagetools.tzphotoedit.model.BackgroundType
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.FillType
import com.tzeronehub.imagetools.tzphotoedit.model.GradientFill
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.JsonPresetCodec
import com.tzeronehub.imagetools.tzphotoedit.model.ReflectionConfig
import com.tzeronehub.imagetools.tzphotoedit.model.ShapeLayer
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer
import com.tzeronehub.imagetools.tzphotoedit.ui.Dialogs
import com.tzeronehub.imagetools.tzphotoedit.ui.ThemeManager
import kotlin.math.min
import kotlin.math.roundToInt

internal fun ToolPanelHost.populateTextStyleAndColorTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?
): Boolean {
    when (toolId) {
        "text_styles" -> {
            val tl = sel as? TextLayer ?: return true
            buildPopupShell(body) { left ->
                val hs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val holder = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(holder)
                hs.addView(row)
                left.addView(hs)

                // Async asset loading & thumbnail decode off main thread
                val appCtx = context.applicationContext
                RenderCacheManager.ioExecutor.execute {
                    val assetStyles = AssetRepository.loadTextStyles(appCtx)
                    holder.post {
                        if (!holder.isAttachedToWindow) return@post
                        holder.removeAllViews()
                        for (style in assetStyles) {
                            val iv = ImageView(context).apply {
                                layoutParams = LinearLayout.LayoutParams(dp(76), dp(46)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
                                scaleType = ImageView.ScaleType.FIT_CENTER
                                background = cardPillDrawable(false)
                                setPadding(dp(4), dp(4), dp(4), dp(4))
                                setOnClickListener {
                                    (getSelectedLayer() as? TextLayer)?.let { cur ->
                                        val s = style.template
                                        val applied = cur.copy(
                                            fontName = s.fontName,
                                            bold = s.bold,
                                            italic = s.italic,
                                            underline = s.underline,
                                            strikethrough = s.strikethrough,
                                            letterSpacing = s.letterSpacing,
                                            fillType = s.fillType,
                                            color = s.color,
                                            gradient = s.gradient,
                                            textureUri = s.textureUri,
                                            stroke = s.stroke,
                                            shadow = s.shadow,
                                            innerShadow = s.innerShadow,
                                            emboss = s.emboss,
                                            background = s.background,
                                            threeD = s.threeD,
                                            threeDShadow = s.threeDShadow,
                                            reflection = s.reflection
                                        )
                                        val (nw, nh) = PixelLabRenderer.measureTextBounds(applied, context)
                                        updateSelectedLayerLive(applied.copy(width = nw, height = nh))
                                    }
                                }
                            }
                            holder.addView(iv)
                            val uri = style.thumbUri
                            if (uri != null) {
                                RenderCacheManager.submitAsyncTask("style_thumb_$uri") {
                                    val bmp = PixelLabRenderer.loadBitmap(appCtx, uri)
                                    if (bmp != null) {
                                        iv.post {
                                            if (iv.isAttachedToWindow && !bmp.isRecycled) {
                                                iv.setImageBitmap(bmp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                addPillButtonRow(
                    left,
                    listOf(
                        "Default" to {
                            val reset = tl.copy(
                                fontName = "Sans Regular",
                                bold = false,
                                italic = false,
                                underline = false,
                                strikethrough = false,
                                fillType = FillType.COLOR,
                                color = Color.WHITE,
                                textureUri = null,
                                stroke = tl.stroke.copy(enabled = false),
                                shadow = tl.shadow.copy(enabled = false),
                                innerShadow = tl.innerShadow.copy(enabled = false),
                                emboss = tl.emboss.copy(enabled = false),
                                background = tl.background.copy(enabled = false),
                                threeD = tl.threeD.copy(enabled = false),
                                threeDShadow = tl.threeDShadow.copy(enabled = false),
                                reflection = tl.reflection.copy(enabled = false)
                            )
                            val (nw, nh) = PixelLabRenderer.measureTextBounds(reset, context)
                            updateSelectedLayerLive(reset.copy(width = nw, height = nh))
                        },
                        "Gradient Pop" to {
                            updateSelectedLayerLive(
                                tl.copy(
                                    fillType = FillType.GRADIENT,
                                    gradient = AppDefaults.defaultGradients[8],
                                    stroke = tl.stroke.copy(enabled = true, color = Color.BLACK, width = 5f)
                                )
                            )
                        },
                        "3D Block" to {
                            updateSelectedLayerLive(
                                tl.copy(threeD = tl.threeD.copy(enabled = true, depth = 18, colorAuto = true))
                            )
                        },
                        "Neon" to {
                            updateSelectedLayerLive(
                                tl.copy(
                                    fillType = FillType.COLOR,
                                    color = Color.parseColor("#F0ABFC"),
                                    shadow = tl.shadow.copy(
                                        enabled = true, color = Color.parseColor("#E879F9"),
                                        blur = 28f, offsetX = 0f, offsetY = 0f
                                    )
                                )
                            )
                        }
                    )
                )
            }
            return true
        }

        "text_size" -> {
            val tl = sel as? TextLayer ?: return true
            buildPopupShell(body) { left ->
                addPixelLabSlider(left, "size", 16, 450, tl.fontSize.toInt(), { "${it}px" }) { v ->
                    (getSelectedLayer() as? TextLayer)?.let { cur ->
                        val updated = cur.copy(fontSize = v.toFloat())
                        val (nw, nh) = PixelLabRenderer.measureTextBounds(updated, context)
                        updateSelectedLayerLive(updated.copy(width = nw, height = nh))
                    }
                }
            }
            return true
        }

        "text_padding" -> {
            val tl = sel as? TextLayer ?: return true
            buildPopupShell(body) { left ->
                addPixelLabSlider(left, "left padding", 0, 100, tl.paddingLeft.toInt(), { "${it}px" }) { v ->
                    (getSelectedLayer() as? TextLayer)?.let { cur ->
                        val updated = cur.copy(paddingLeft = v.toFloat())
                        val (nw, nh) = PixelLabRenderer.measureTextBounds(updated, context)
                        updateSelectedLayerLive(updated.copy(width = nw, height = nh))
                    }
                }
                addPixelLabSlider(left, "right padding", 0, 100, tl.paddingRight.toInt(), { "${it}px" }) { v ->
                    (getSelectedLayer() as? TextLayer)?.let { cur ->
                        val updated = cur.copy(paddingRight = v.toFloat())
                        val (nw, nh) = PixelLabRenderer.measureTextBounds(updated, context)
                        updateSelectedLayerLive(updated.copy(width = nw, height = nh))
                    }
                }
            }
            return true
        }

        "text_color", "shape_color" -> {
            openFillSheet(body, isBackground = false)
            return true
        }

        "bg_color" -> {
            openFillSheet(body, isBackground = true)
            return true
        }

        "text_style" -> {
            if (sel !is TextLayer) return true
            buildPopupShell(body) { left ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                fun applyStyleUpdate(transform: (TextLayer) -> TextLayer) {
                    (getSelectedLayer() as? TextLayer)?.let { cur ->
                        val updated = transform(cur)
                        val (nw, nh) = PixelLabRenderer.measureTextBounds(updated, context)
                        updateSelectedLayerLive(updated.copy(width = nw, height = nh))
                    }
                }
                fun rebuild() {
                    row.removeAllViews()
                    val cur = getSelectedLayer() as? TextLayer ?: return
                    row.addView(createCircleTextButton("B", cur.bold, Typeface.BOLD) {
                        applyStyleUpdate { it.copy(bold = !it.bold) }
                        rebuild()
                    })
                    row.addView(createCircleTextButton("I", cur.italic, Typeface.ITALIC) {
                        applyStyleUpdate { it.copy(italic = !it.italic) }
                        rebuild()
                    })
                    row.addView(createCircleTextButton("U", cur.underline, Typeface.NORMAL) {
                        applyStyleUpdate { it.copy(underline = !it.underline) }
                        rebuild()
                    })
                    row.addView(createCircleTextButton("S", cur.strikethrough, Typeface.NORMAL) {
                        applyStyleUpdate { it.copy(strikethrough = !it.strikethrough) }
                        rebuild()
                    })
                }
                rebuild()
                left.addView(row)
            }
            return true
        }

        "text_curve" -> {
            val tl = sel as? TextLayer ?: return true
            buildPopupShell(body) { left ->
                addPixelLabSlider(left, "bending", -100, 100, tl.curve, { "${it}°" }) { v ->
                    (getSelectedLayer() as? TextLayer)?.let { updateSelectedLayerLive(it.copy(curve = v)) }
                }
            }
            return true
        }

        "text_bg" -> {
            val tl = sel as? TextLayer ?: return true
            buildPopupShell(body, centerVertically = false) { left ->
                val content = addUnifiedColorSection(
                    parent = left,
                    sectionKey = "text_bg",
                    showEnableToggle = true,
                    initialEnabled = tl.background.enabled,
                    supportsGradient = true,
                    initialGradientMode = tl.background.fillType == FillType.GRADIENT,
                    currentColor = { (getSelectedLayer() as? TextLayer)?.background?.color ?: tl.background.color },
                    currentGradient = { (getSelectedLayer() as? TextLayer)?.background?.gradient ?: tl.background.gradient },
                    onToggleEnabled = { en ->
                        (getSelectedLayer() as? TextLayer)?.let {
                            updateSelectedLayerLive(it.copy(background = it.background.copy(enabled = en)))
                        }
                    },
                    onPickColor = { c ->
                        (getSelectedLayer() as? TextLayer)?.let {
                            updateSelectedLayerLive(it.copy(background = it.background.copy(enabled = true, fillType = FillType.COLOR, color = c)))
                        }
                    },
                    onPickGradient = { g ->
                        (getSelectedLayer() as? TextLayer)?.let {
                            updateSelectedLayerLive(it.copy(background = it.background.copy(enabled = true, fillType = FillType.GRADIENT, gradient = g)))
                        }
                    }
                )
                addPixelLabSlider(content, "corner radius", 0, 60, tl.background.radius.toInt(), { "${it}px" }) { v ->
                    (getSelectedLayer() as? TextLayer)?.let { updateSelectedLayerLive(it.copy(background = it.background.copy(enabled = true, radius = v.toFloat()))) }
                }
                addPixelLabSlider(content, "background size", 0, 300, tl.background.size.coerceIn(0, 300), { "$it%" }) { v ->
                    (getSelectedLayer() as? TextLayer)?.let { updateSelectedLayerLive(it.copy(background = it.background.copy(enabled = true, size = v))) }
                }
            }
            return true
        }

        "text_align" -> {
            if (sel !is TextLayer) return true
            buildPopupShell(body) { left ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                fun rebuild() {
                    row.removeAllViews()
                    val cur = getSelectedLayer() as? TextLayer ?: return
                    row.addView(createCircleIconButton(R.drawable.ic_align_edge_left, cur.align == 0) {
                        (getSelectedLayer() as? TextLayer)?.let { updateSelectedLayerLive(it.copy(align = 0)) }
                        rebuild()
                    })
                    row.addView(createCircleIconButton(R.drawable.ic_align_center_h, cur.align == 1) {
                        (getSelectedLayer() as? TextLayer)?.let { updateSelectedLayerLive(it.copy(align = 1)) }
                        rebuild()
                    })
                    row.addView(createCircleIconButton(R.drawable.ic_align_edge_right, cur.align == 2) {
                        (getSelectedLayer() as? TextLayer)?.let { updateSelectedLayerLive(it.copy(align = 2)) }
                        rebuild()
                    })
                }
                rebuild()
                left.addView(row)
            }
            return true
        }

        "text_spacing" -> {
            val tl = sel as? TextLayer ?: return true
            buildPopupShell(body) { left ->
                addPixelLabSlider(left, "letter spacing", -10, 80, (tl.letterSpacing * 100f).roundToInt(), { "$it" }) { v ->
                    (getSelectedLayer() as? TextLayer)?.let { cur ->
                        val updated = cur.copy(letterSpacing = v / 100f)
                        val (nw, nh) = PixelLabRenderer.measureTextBounds(updated, context)
                        updateSelectedLayerLive(updated.copy(width = nw, height = nh))
                    }
                }
                addPixelLabSlider(left, "line spacing", 70, 220, (tl.lineSpacing * 100f).roundToInt(), { "$it" }) { v ->
                    (getSelectedLayer() as? TextLayer)?.let { cur ->
                        val updated = cur.copy(lineSpacing = v / 100f)
                        val (nw, nh) = PixelLabRenderer.measureTextBounds(updated, context)
                        updateSelectedLayerLive(updated.copy(width = nw, height = nh))
                    }
                }
            }
            return true
        }

        "text_reflection", "img_reflection" -> {
            val refl = when (sel) {
                is TextLayer -> sel.reflection
                is ImageLayer -> sel.reflection
                else -> return true
            }
            fun updateRefl(transform: (ReflectionConfig) -> ReflectionConfig) {
                when (val cur = getSelectedLayer()) {
                    is TextLayer -> updateSelectedLayerLive(cur.copy(reflection = transform(cur.reflection)))
                    is ImageLayer -> updateSelectedLayerLive(cur.copy(reflection = transform(cur.reflection)))
                    else -> Unit
                }
            }
            buildPopupShell(body, centerVertically = false) { left ->
                val content = addEnabledSection(left, refl.enabled) { en ->
                    updateRefl { it.copy(enabled = en) }
                }
                addPixelLabSlider(content, "vertical offset", -60, 120, refl.offset.roundToInt(), { "${it}px" }) { v ->
                    updateRefl { it.copy(enabled = true, offset = v.toFloat()) }
                }
                addPixelLabSlider(content, "opacity", 0, 100, refl.opacity.coerceIn(0, 100), { "$it%" }) { v ->
                    updateRefl { it.copy(enabled = true, opacity = v) }
                }
                addPixelLabSlider(content, "stretch", 10, 200, refl.stretch.coerceIn(10, 200), { "$it%" }) { v ->
                    updateRefl { it.copy(enabled = true, stretch = v) }
                }
                addPixelLabSlider(content, "gradient", 0, 100, refl.gradient.coerceIn(0, 100), { "$it%" }) { v ->
                    updateRefl { it.copy(enabled = true, gradient = v) }
                }
                val d = isDark()
                val revRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(2), dp(4), dp(2), dp(4))
                }
                revRow.addView(TextView(context).apply {
                    text = "Gradient Reverse"
                    textSize = 13f
                    setTextColor(ThemeManager.textSecondary(d))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                val swRev = SwitchMaterial(context).apply {
                    isChecked = refl.gradientReverse
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = 0
                    ThemeManager.applySwitchTheme(this, d)
                    setOnCheckedChangeListener { _, checked ->
                        updateRefl { it.copy(enabled = true, gradientReverse = checked) }
                    }
                }
                revRow.addView(swRev)
                content.addView(revRow)
            }
            return true
        }

        "text_texture", "shape_texture" -> {
            if (sel !is TextLayer && sel !is ShapeLayer) return true
            buildPopupShell(body) { left ->
                addPillButtonRow(
                    left,
                    listOf(
                        "Pick Texture Image" to { onPickTextureImage() },
                        "Remove Texture" to {
                            when (val cur = getSelectedLayer()) {
                                is TextLayer -> updateSelectedLayerLive(cur.copy(textureUri = null))
                                is ShapeLayer -> updateSelectedLayerLive(cur.copy(textureUri = null))
                                else -> Unit
                            }
                        }
                    )
                )
            }
            return true
        }
    }
    return false
}

internal fun ToolPanelHost.openFillSheet(body: LinearLayout, isBackground: Boolean) {
    val sel = if (isBackground) null else getSelectedLayer() ?: return
    val proj = getProject()
    val activeBg = proj.activeArtboard().background

    var isGradientMode = when {
        isBackground -> activeBg.type == BackgroundType.GRADIENT
        sel is TextLayer -> sel.effectiveFillType() == FillType.GRADIENT
        sel is ShapeLayer -> sel.effectiveFillType() == FillType.GRADIENT
        sel is ArrowLayer -> sel.fillType == FillType.GRADIENT
        sel is ImageLayer -> sel.colorOverlayFillType == FillType.GRADIENT
        else -> false
    }

    var tintEnabled = when {
        isBackground -> getProject().activeArtboard().background.type != BackgroundType.TRANSPARENT
        sel is ImageLayer -> sel.colorOverlayEnabled
        sel is TextLayer -> sel.colorEnabled
        sel is ShapeLayer -> sel.colorEnabled
        else -> true
    }
    val hasEnableToggle = sel is ImageLayer || sel is TextLayer || sel is ShapeLayer || isBackground

    fun currentColor(): Int = when {
        isBackground -> getProject().activeArtboard().background.color
        sel is TextLayer -> (getSelectedLayer() as? TextLayer)?.color ?: sel.color
        sel is ShapeLayer -> (getSelectedLayer() as? ShapeLayer)?.color ?: sel.color
        sel is ArrowLayer -> (getSelectedLayer() as? ArrowLayer)?.color ?: sel.color
        sel is ImageLayer -> (getSelectedLayer() as? ImageLayer)?.colorOverlay ?: sel.colorOverlay
        else -> Color.WHITE
    }

    fun currentGrad(): GradientFill = when {
        isBackground -> getProject().activeArtboard().background.gradient
        sel is TextLayer -> (getSelectedLayer() as? TextLayer)?.gradient ?: sel.gradient
        sel is ShapeLayer -> (getSelectedLayer() as? ShapeLayer)?.gradient ?: sel.gradient
        sel is ArrowLayer -> (getSelectedLayer() as? ArrowLayer)?.gradient ?: sel.gradient
        sel is ImageLayer -> (getSelectedLayer() as? ImageLayer)?.colorOverlayGradient ?: sel.colorOverlayGradient
        else -> GradientFill()
    }

    var tintEnableSwitch: SwitchMaterial? = null
    var suppressSwitchEvent = false
    var tintBodyRef: LinearLayout? = null

    fun setTintEnabledUi(checked: Boolean) {
        tintEnabled = checked
        tintBodyRef?.visibility = if (checked) View.VISIBLE else View.GONE
        tintEnableSwitch?.let { sw ->
            if (sw.isChecked != checked) {
                suppressSwitchEvent = true
                sw.isChecked = checked
                suppressSwitchEvent = false
            }
        }
    }

    fun applyColor(c: Int) {
        setTintEnabledUi(true)
        if (isBackground) {
            val p = getProject()
            updateProjectLive(p.withActiveArtboardUpdated { ab ->
                ab.copy(background = EyedropperStateLogic.applyPickedColorToBackground(ab.background, c))
            })
        } else {
            val cur = getSelectedLayer() ?: return
            updateSelectedLayerLive(EyedropperStateLogic.applyPickedColorToLayer(cur, c))
        }
    }

    fun applyGradient(g: GradientFill) {
        setTintEnabledUi(true)
        if (isBackground) {
            val p = getProject()
            updateProjectLive(p.withActiveArtboardUpdated { ab ->
                ab.copy(background = ab.background.copy(type = BackgroundType.GRADIENT, gradient = g))
            })
        } else {
            when (val cur = getSelectedLayer()) {
                is TextLayer -> updateSelectedLayerLive(cur.copy(colorEnabled = true, fillType = FillType.GRADIENT, gradient = g))
                is ShapeLayer -> updateSelectedLayerLive(cur.copy(colorEnabled = true, fillType = FillType.GRADIENT, gradient = g))
                is ArrowLayer -> updateSelectedLayerLive(cur.copy(fillType = FillType.GRADIENT, gradient = g))
                is ImageLayer -> updateSelectedLayerLive(
                    cur.copy(colorOverlayEnabled = true, colorOverlayFillType = FillType.GRADIENT, colorOverlayGradient = g)
                )
                else -> Unit
            }
        }
    }

    fun disableAppliedFill() {
        setTintEnabledUi(false)
        if (isBackground) {
            val p = getProject()
            updateProjectLive(p.withActiveArtboardUpdated { ab ->
                ab.copy(background = EyedropperStateLogic.disableBackgroundColor(ab.background))
            })
        } else {
            val cur = getSelectedLayer() ?: return
            updateSelectedLayerLive(EyedropperStateLogic.disableLayerColor(cur))
        }
    }

    fun createGradientDotView(g: GradientFill, isSel: Boolean, onTap: () -> Unit): View {
        val dotSize = dp(34)
        return object : View(context) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
            }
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

    buildPopupShell(body, centerVertically = false) { leftCol ->
        val tintBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (!hasEnableToggle || tintEnabled) View.VISIBLE else View.GONE
        }
        tintBodyRef = tintBody

        lateinit var renderSwatchesRef: () -> Unit
        lateinit var swatchScrollRef: HorizontalScrollView

        val d = isDark()
        val headerTint = ThemeManager.accentPrimary(d)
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

        val topHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply { bottomMargin = dp(4) }
            setPadding(dp(2), 0, dp(2), 0)
        }

        val btnFillImport = makeHeaderTextAction("IMPORT") {
            val folderType = if (isGradientMode) {
                AppStorageManager.JsonFolderType.GRADIENTS
            } else {
                AppStorageManager.JsonFolderType.COLORS
            }
            val title = if (isGradientMode) "Import Gradients JSON" else "Import Colors JSON"
            Dialogs.showImportJsonSourceDialog(context, title, folderType) { raw ->
                runCatching {
                    val imported = JsonPresetCodec.importColorsAndGradientsJson(context, raw)
                    if (isGradientMode && imported.gradients.isNotEmpty()) {
                        applyGradient(imported.gradients.first())
                        renderSwatchesRef()
                        swatchScrollRef.post { swatchScrollRef.smoothScrollTo(0, 0) }
                        Toast.makeText(context, "Imported ${imported.gradients.size} gradients", Toast.LENGTH_SHORT).show()
                    } else if (!isGradientMode && imported.colors.isNotEmpty()) {
                        applyColor(imported.colors.first())
                        renderSwatchesRef()
                        swatchScrollRef.post { swatchScrollRef.smoothScrollTo(0, 0) }
                        Toast.makeText(context, "Imported ${imported.colors.size} colors", Toast.LENGTH_SHORT).show()
                    } else if (imported.gradients.isNotEmpty() || imported.colors.isNotEmpty()) {
                        if (imported.gradients.isNotEmpty()) {
                            isGradientMode = true
                            applyGradient(imported.gradients.first())
                        } else {
                            isGradientMode = false
                            applyColor(imported.colors.first())
                        }
                        renderSwatchesRef()
                        swatchScrollRef.post { swatchScrollRef.smoothScrollTo(0, 0) }
                        Toast.makeText(
                            context,
                            "Imported ${imported.colors.size} colors, ${imported.gradients.size} gradients",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(context, "No valid colors or gradients found", Toast.LENGTH_SHORT).show()
                    }
                }.onFailure {
                    Toast.makeText(context, "Invalid JSON file", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val btnFillExport = makeHeaderTextAction("EXPORT") {
            if (isGradientMode) {
                val json = JsonPresetCodec.exportGradientsOnlyJson(context, currentGrad())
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

        val centerSlot = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        if (hasEnableToggle) {
            centerSlot.addView(TextView(context).apply {
                text = "Enabled : "
                textSize = 13f
                setTextColor(ThemeManager.textSecondary(d))
            })
            val sw = SwitchMaterial(context).apply {
                isChecked = tintEnabled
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
                    if (suppressSwitchEvent) return@setOnCheckedChangeListener
                    tintEnabled = checked
                    tintBody.visibility = if (checked) View.VISIBLE else View.GONE
                    if (!checked) {
                        (leftCol.parent as? android.widget.ScrollView)?.scrollTo(0, 0)
                    }
                    if (isBackground) {
                        val p = getProject()
                        val targetType = if (checked) {
                            if (isGradientMode) BackgroundType.GRADIENT else BackgroundType.COLOR
                        } else {
                            BackgroundType.TRANSPARENT
                        }
                        updateProjectLive(p.withActiveArtboardUpdated { ab ->
                            ab.copy(background = ab.background.copy(type = targetType))
                        })
                    } else {
                        when (val cur = getSelectedLayer()) {
                            is ImageLayer -> updateSelectedLayerLive(cur.copy(colorOverlayEnabled = checked))
                            is TextLayer -> updateSelectedLayerLive(cur.copy(colorEnabled = checked))
                            is ShapeLayer -> updateSelectedLayerLive(cur.copy(colorEnabled = checked))
                            else -> Unit
                        }
                    }
                    renderSwatchesRef()
                }
            }
            tintEnableSwitch = sw
            centerSlot.addView(sw)
        }

        topHeaderRow.addView(btnFillImport)
        topHeaderRow.addView(centerSlot)
        topHeaderRow.addView(btnFillExport)
        pinHeaderRow(leftCol, topHeaderRow)

        val segAccent = ThemeManager.accentPrimary(d)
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
            layoutParams = LinearLayout.LayoutParams(dp(90), LinearLayout.LayoutParams.WRAP_CONTENT)
            background = GradientDrawable().apply {
                setColor(ThemeManager.cardBg(d))
                setStroke(dp(1), segAccent)
                cornerRadius = dp(4).toFloat()
            }
            setPadding(dp(1), dp(1), dp(1), dp(1))
        }
        val btnSegColor = TextView(context).apply {
            text = "color"
            textSize = 12.5f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, dp(3), 0, dp(3))
        }
        val btnSegGrad = TextView(context).apply {
            text = "gradient"
            textSize = 12.5f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, dp(3), 0, dp(3))
        }
        segBox.addView(btnSegColor)
        segBox.addView(btnSegGrad)
        segWrap.addView(segBox)
        tintBody.addView(segWrap)

        val outerStripRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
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
        swatchScrollRef = swatchScroll
        val swatchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        swatchScroll.addView(swatchRow)
        stripFrame.addView(swatchScroll)
        bindScrollMemory("fill_${activeToolId}_${isGradientMode}", swatchScroll)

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
                if (isGradientMode) {
                    val prevGrad = currentGrad()
                    Dialogs.showGradientMakerDialog(
                        context = context,
                        initial = prevGrad,
                        project = getProject(),
                        allowImportExport = true,
                        onLiveChange = { liveGrad ->
                            applyGradient(liveGrad)
                        },
                        onCancel = {
                            applyGradient(prevGrad)
                        },
                        onConfirm = { g ->
                            JsonPresetCodec.saveCustomGradient(context, g)
                            applyGradient(g)
                            renderSwatchesRef()
                            swatchScroll.post { swatchScroll.smoothScrollTo(0, 0) }
                        }
                    )
                } else {
                    val prevCol = currentColor()
                    val prevEnabled = tintEnabled
                    Dialogs.showColorPickerDialog(
                        context = context,
                        initialColor = prevCol,
                        project = getProject(),
                        allowImportExport = true,
                        initialEnabled = if (hasEnableToggle) prevEnabled else true,
                        onDisable = if (hasEnableToggle) {
                            {
                                disableAppliedFill()
                                renderSwatchesRef()
                            }
                        } else null,
                        onLiveChange = { liveCol ->
                            applyColor(liveCol)
                        },
                        onCancel = {
                            if (prevEnabled || !hasEnableToggle) {
                                applyColor(prevCol)
                            } else {
                                disableAppliedFill()
                            }
                            renderSwatchesRef()
                        },
                        onConfirm = { picked ->
                            JsonPresetCodec.saveCustomColor(context, picked)
                            applyColor(picked)
                            renderSwatchesRef()
                            swatchScroll.post { swatchScroll.smoothScrollTo(0, 0) }
                        }
                    )
                }
            }
        }

        outerStripRow.addView(stripFrame)
        outerStripRow.addView(plusBtn)
        tintBody.addView(outerStripRow)

        fun renderSwatches() {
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
                            applyColor(c)
                            renderSwatches()
                        }
                    }
                    swatchRow.addView(dot)
                }
            } else {
                val allGrads = JsonPresetCodec.loadCustomGradients(context) + AppDefaults.defaultGradients
                val activeGradKey = JsonPresetCodec.gradToWebJson(currentGrad()).toString()
                for (g in allGrads) {
                    val isSel = JsonPresetCodec.gradToWebJson(g).toString() == activeGradKey
                    val dot = createGradientDotView(g, isSel) {
                        applyGradient(g)
                        renderSwatches()
                    }
                    swatchRow.addView(dot)
                }
            }
        }
        renderSwatchesRef = ::renderSwatches

        btnSegColor.setOnClickListener {
            isGradientMode = false
            applyColor(currentColor())
            renderSwatches()
        }
        btnSegGrad.setOnClickListener {
            isGradientMode = true
            applyGradient(currentGrad())
            renderSwatches()
        }

        leftCol.addView(tintBody)
        renderSwatches()
    }
}
