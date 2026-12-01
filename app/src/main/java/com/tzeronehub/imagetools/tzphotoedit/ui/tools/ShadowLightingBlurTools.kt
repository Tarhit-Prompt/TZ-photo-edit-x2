package com.tzeronehub.imagetools.tzphotoedit.ui.tools

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzeronehub.imagetools.tzphotoedit.engine.BlurEngine
import com.tzeronehub.imagetools.tzphotoedit.engine.ShadowPolarMath
import com.tzeronehub.imagetools.tzphotoedit.engine.ShapePathBuilder
import com.tzeronehub.imagetools.tzphotoedit.engine.render.RenderPools
import com.tzeronehub.imagetools.tzphotoedit.model.AppDefaults
import com.tzeronehub.imagetools.tzphotoedit.model.ArrowLayer
import com.tzeronehub.imagetools.tzphotoedit.model.BezierLayer
import com.tzeronehub.imagetools.tzphotoedit.model.BlurConfig
import com.tzeronehub.imagetools.tzphotoedit.model.BlurMode
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.EmbossConfig
import com.tzeronehub.imagetools.tzphotoedit.model.FillType
import com.tzeronehub.imagetools.tzphotoedit.model.GradientDirection
import com.tzeronehub.imagetools.tzphotoedit.model.GradientFill
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.JsonPresetCodec
import com.tzeronehub.imagetools.tzphotoedit.model.ShadowConfig
import com.tzeronehub.imagetools.tzphotoedit.model.ShapeLayer
import com.tzeronehub.imagetools.tzphotoedit.model.StrokeConfig
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer
import com.tzeronehub.imagetools.tzphotoedit.model.ThreeDConfig
import com.tzeronehub.imagetools.tzphotoedit.model.ThreeDShadowConfig
import com.tzeronehub.imagetools.tzphotoedit.model.ThreeDShadowPreset
import com.tzeronehub.imagetools.tzphotoedit.model.ThreeDViewMode
import com.tzeronehub.imagetools.tzphotoedit.ui.Dialogs
import com.tzeronehub.imagetools.tzphotoedit.ui.ThemeManager
import com.tzeronehub.imagetools.tzphotoedit.view.CanvasStageView
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private fun ToolPanelHost.updateInnerShadow(transform: (ShadowConfig) -> ShadowConfig) {
    when (val cur = getSelectedLayer()) {
        is TextLayer -> updateSelectedLayerLive(cur.copy(innerShadow = transform(cur.innerShadow)))
        is ShapeLayer -> updateSelectedLayerLive(cur.copy(innerShadow = transform(cur.innerShadow)))
        is ImageLayer -> updateSelectedLayerLive(cur.copy(innerShadow = transform(cur.innerShadow)))
        else -> Unit
    }
}

private fun ToolPanelHost.updateStroke(transform: (StrokeConfig) -> StrokeConfig) {
    when (val cur = getSelectedLayer()) {
        is TextLayer -> updateSelectedLayerLive(cur.copy(stroke = transform(cur.stroke)))
        is ShapeLayer -> updateSelectedLayerLive(cur.copy(stroke = transform(cur.stroke)))
        is BezierLayer -> updateSelectedLayerLive(cur.copy(stroke = transform(cur.stroke)))
        is ArrowLayer -> updateSelectedLayerLive(cur.copy(stroke = transform(cur.stroke)))
        is ImageLayer -> updateSelectedLayerLive(cur.copy(stroke = transform(cur.stroke)))
        else -> Unit
    }
}

private fun ToolPanelHost.updateShadow(transform: (ShadowConfig) -> ShadowConfig) {
    when (val cur = getSelectedLayer()) {
        is TextLayer -> updateSelectedLayerLive(cur.copy(shadow = transform(cur.shadow)))
        is ShapeLayer -> updateSelectedLayerLive(cur.copy(shadow = transform(cur.shadow)))
        is BezierLayer -> updateSelectedLayerLive(cur.copy(shadow = transform(cur.shadow)))
        is ArrowLayer -> updateSelectedLayerLive(cur.copy(shadow = transform(cur.shadow)))
        is ImageLayer -> updateSelectedLayerLive(cur.copy(shadow = transform(cur.shadow)))
        else -> Unit
    }
}

private fun ToolPanelHost.updateThreeDShadow(transform: (ThreeDShadowConfig) -> ThreeDShadowConfig) {
    when (val cur = getSelectedLayer()) {
        is TextLayer -> updateSelectedLayerLive(cur.copy(threeDShadow = transform(cur.threeDShadow)))
        is ShapeLayer -> updateSelectedLayerLive(cur.copy(threeDShadow = transform(cur.threeDShadow)))
        is ImageLayer -> updateSelectedLayerLive(cur.copy(threeDShadow = transform(cur.threeDShadow)))
        else -> Unit
    }
}

private fun ToolPanelHost.updateEmboss(transform: (EmbossConfig) -> EmbossConfig) {
    when (val cur = getSelectedLayer()) {
        is TextLayer -> updateSelectedLayerLive(cur.copy(emboss = transform(cur.emboss)))
        is ShapeLayer -> updateSelectedLayerLive(cur.copy(emboss = transform(cur.emboss)))
        is ImageLayer -> updateSelectedLayerLive(cur.copy(emboss = transform(cur.emboss)))
        else -> Unit
    }
}

private fun ToolPanelHost.updateThreeD(transform: (ThreeDConfig) -> ThreeDConfig) {
    when (val cur = getSelectedLayer()) {
        is TextLayer -> updateSelectedLayerLive(cur.copy(threeD = transform(cur.threeD)))
        is ShapeLayer -> updateSelectedLayerLive(cur.copy(threeD = transform(cur.threeD)))
        is ImageLayer -> updateSelectedLayerLive(cur.copy(threeD = transform(cur.threeD)))
        else -> Unit
    }
}

internal fun ToolPanelHost.populateShadowLightingBlurTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?
): Boolean {
    when (toolId) {
        "text_stroke", "shape_stroke" -> {
            val st = when (sel) {
                is TextLayer -> sel.stroke
                is ShapeLayer -> sel.stroke
                is BezierLayer -> sel.stroke
                is ArrowLayer -> sel.stroke
                is ImageLayer -> sel.stroke
                else -> return true
            }
            buildPopupShell(body, centerVertically = false) { left ->
                val content = addUnifiedColorSection(
                    parent = left,
                    sectionKey = activeToolId ?: "stroke",
                    showEnableToggle = true,
                    initialEnabled = st.enabled,
                    supportsGradient = true,
                    initialGradientMode = (st.fillType == FillType.GRADIENT),
                    allowImportExport = false,
                    currentColor = {
                        when (val cur = getSelectedLayer()) {
                            is TextLayer -> cur.stroke.color
                            is ShapeLayer -> cur.stroke.color
                            is BezierLayer -> cur.stroke.color
                            is ArrowLayer -> cur.stroke.color
                            is ImageLayer -> cur.stroke.color
                            else -> st.color
                        }
                    },
                    currentGradient = {
                        when (val cur = getSelectedLayer()) {
                            is TextLayer -> cur.stroke.gradient
                            is ShapeLayer -> cur.stroke.gradient
                            is BezierLayer -> cur.stroke.gradient
                            is ArrowLayer -> cur.stroke.gradient
                            is ImageLayer -> cur.stroke.gradient
                            else -> st.gradient
                        }
                    },
                    onToggleEnabled = { en ->
                        val cur = getSelectedLayer()
                        if (cur is ArrowLayer) {
                            val nextStroke = cur.stroke.copy(enabled = en)
                            updateSelectedLayerLive(
                                cur.copy(
                                    stroke = nextStroke,
                                    height = ShapePathBuilder.computeArrowBoundsHeight(
                                        cur.stemWidth, cur.headSize, cur.startStyle, cur.endStyle,
                                        if (en) nextStroke.width else 0f
                                    )
                                )
                            )
                        } else {
                            updateStroke { it.copy(enabled = en) }
                        }
                    },
                    onPickColor = { c ->
                        updateStroke { it.copy(enabled = true, fillType = FillType.COLOR, color = c) }
                    },
                    onPickGradient = { g ->
                        updateStroke { it.copy(enabled = true, fillType = FillType.GRADIENT, gradient = g) }
                    }
                )
                addPixelLabSlider(content, "stroke width", 1, 32, st.width.toInt(), { "${it}px" }) { v ->
                    val cur = getSelectedLayer()
                    if (cur is ArrowLayer) {
                        val nextStroke = cur.stroke.copy(enabled = true, width = v.toFloat())
                        updateSelectedLayerLive(
                            cur.copy(
                                stroke = nextStroke,
                                height = ShapePathBuilder.computeArrowBoundsHeight(
                                    cur.stemWidth, cur.headSize, cur.startStyle, cur.endStyle, v.toFloat()
                                )
                            )
                        )
                    } else {
                        updateStroke { it.copy(enabled = true, width = v.toFloat()) }
                    }
                }
                addPixelLabSlider(content, "opacity", 0, 100, st.opacity, { "$it%" }) { v ->
                    updateStroke { it.copy(enabled = true, opacity = v) }
                }
            }
            return true
        }

        "text_shadow", "shape_shadow" -> {
            val sh = when (sel) {
                is TextLayer -> sel.shadow
                is ShapeLayer -> sel.shadow
                is BezierLayer -> sel.shadow
                is ArrowLayer -> sel.shadow
                is ImageLayer -> sel.shadow
                else -> return true
            }
            buildPopupShell(body, centerVertically = false) { left ->
                val content = addUnifiedColorSection(
                    parent = left,
                    sectionKey = activeToolId ?: "shadow",
                    showEnableToggle = true,
                    initialEnabled = sh.enabled,
                    supportsGradient = true,
                    initialGradientMode = sh.isGradient,
                    allowImportExport = false,
                    currentColor = {
                        when (val cur = getSelectedLayer()) {
                            is TextLayer -> cur.shadow.color
                            is ShapeLayer -> cur.shadow.color
                            is BezierLayer -> cur.shadow.color
                            is ArrowLayer -> cur.shadow.color
                            is ImageLayer -> cur.shadow.color
                            else -> sh.color
                        }
                    },
                    currentGradient = {
                        when (val cur = getSelectedLayer()) {
                            is TextLayer -> cur.shadow.gradient
                            is ShapeLayer -> cur.shadow.gradient
                            is BezierLayer -> cur.shadow.gradient
                            is ArrowLayer -> cur.shadow.gradient
                            is ImageLayer -> cur.shadow.gradient
                            else -> sh.gradient
                        }
                    },
                    onToggleEnabled = { en ->
                        updateShadow { it.copy(enabled = en) }
                        canvasStage.toolMode = if (en) {
                            CanvasStageView.StageToolMode.SHADOW_OFFSET
                        } else {
                            CanvasStageView.StageToolMode.NORMAL
                        }
                    },
                    onPickColor = { c ->
                        updateShadow { it.copy(enabled = true, isGradient = false, color = c) }
                        canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                    },
                    onPickGradient = { g ->
                        updateShadow { it.copy(enabled = true, isGradient = true, gradient = g) }
                        canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                    }
                )
                addPixelLabSlider(content, "opacity", 0, 100, sh.opacity, { "$it%" }) { v ->
                    updateShadow { it.copy(enabled = true, opacity = v) }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                }
                addPixelLabSlider(content, "blur radius", 0, 50, sh.blur.toInt(), { "$it" }) { v ->
                    updateShadow { it.copy(enabled = true, blur = v.toFloat()) }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                }
                addPixelLabSlider(content, "spread", 0, 50, sh.spread.coerceIn(0, 50), { "$it%" }) { v ->
                    updateShadow { it.copy(enabled = true, spread = v) }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                }

                val initPolar = ShadowPolarMath.toPolar(sh.offsetX, sh.offsetY)
                var curAngle = initPolar.angleDeg
                var curDist = initPolar.distancePx
                var curOx = sh.offsetX
                var curOy = sh.offsetY
                lateinit var angleCtrl: SliderControl
                lateinit var distCtrl: SliderControl
                lateinit var oxCtrl: SliderControl
                lateinit var oyCtrl: SliderControl

                angleCtrl = addPixelLabSlider(content, "angle", 0, 360, curAngle, { "${it}°" }) { ang ->
                    curAngle = ang
                    val cart = ShadowPolarMath.fromPolar(curAngle, curDist)
                    curOx = cart.offsetX.coerceIn(-100f, 100f)
                    curOy = cart.offsetY.coerceIn(-100f, 100f)
                    oxCtrl.setValue(curOx.roundToInt())
                    oyCtrl.setValue(curOy.roundToInt())
                    updateShadow { it.copy(enabled = true, offsetX = curOx, offsetY = curOy) }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                }
                distCtrl = addPixelLabSlider(content, "distance", 0, 140, curDist.roundToInt().coerceIn(0, 140), { "${it}px" }) { d ->
                    curDist = d.toFloat()
                    val cart = ShadowPolarMath.fromPolar(curAngle, curDist)
                    curOx = cart.offsetX.coerceIn(-100f, 100f)
                    curOy = cart.offsetY.coerceIn(-100f, 100f)
                    oxCtrl.setValue(curOx.roundToInt())
                    oyCtrl.setValue(curOy.roundToInt())
                    updateShadow { it.copy(enabled = true, offsetX = curOx, offsetY = curOy) }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                }
                oxCtrl = addPixelLabSlider(content, "offset x", -100, 100, sh.offsetX.roundToInt(), { "$it" }) { v ->
                    curOx = v.toFloat()
                    val polar = ShadowPolarMath.toPolar(curOx, curOy)
                    curAngle = polar.angleDeg
                    curDist = polar.distancePx
                    angleCtrl.setValue(curAngle)
                    distCtrl.setValue(curDist.roundToInt().coerceIn(0, 140))
                    updateShadow { it.copy(enabled = true, offsetX = curOx) }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                }
                oyCtrl = addPixelLabSlider(content, "offset y", -100, 100, sh.offsetY.roundToInt(), { "$it" }) { v ->
                    curOy = v.toFloat()
                    val polar = ShadowPolarMath.toPolar(curOx, curOy)
                    curAngle = polar.angleDeg
                    curDist = polar.distancePx
                    angleCtrl.setValue(curAngle)
                    distCtrl.setValue(curDist.roundToInt().coerceIn(0, 140))
                    updateShadow { it.copy(enabled = true, offsetY = curOy) }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                }
                canvasStage.onShadowOffsetChanged = { ox, oy ->
                    curOx = ox
                    curOy = oy
                    val polar = ShadowPolarMath.toPolar(ox, oy)
                    curAngle = polar.angleDeg
                    curDist = polar.distancePx
                    oxCtrl.setValue(ox.roundToInt())
                    oyCtrl.setValue(oy.roundToInt())
                    angleCtrl.setValue(curAngle)
                    distCtrl.setValue(curDist.roundToInt().coerceIn(0, 140))
                }
            }
            return true
        }

        "text_inner_shadow", "shape_inner_shadow" -> {
            val sh = when (sel) {
                is TextLayer -> sel.innerShadow
                is ShapeLayer -> sel.innerShadow
                is ImageLayer -> sel.innerShadow
                else -> return true
            }
            buildPopupShell(body, centerVertically = false) { left ->
                val content = addUnifiedColorSection(
                    parent = left,
                    sectionKey = activeToolId ?: "inner_shadow",
                    showEnableToggle = true,
                    initialEnabled = sh.enabled,
                    supportsGradient = true,
                    initialGradientMode = sh.isGradient,
                    allowImportExport = false,
                    currentColor = {
                        when (val cur = getSelectedLayer()) {
                            is TextLayer -> cur.innerShadow.color
                            is ShapeLayer -> cur.innerShadow.color
                            is ImageLayer -> cur.innerShadow.color
                            else -> sh.color
                        }
                    },
                    currentGradient = {
                        when (val cur = getSelectedLayer()) {
                            is TextLayer -> cur.innerShadow.gradient
                            is ShapeLayer -> cur.innerShadow.gradient
                            is ImageLayer -> cur.innerShadow.gradient
                            else -> sh.gradient
                        }
                    },
                    onToggleEnabled = { en ->
                        updateInnerShadow { it.copy(enabled = en) }
                        canvasStage.toolMode = if (en) {
                            CanvasStageView.StageToolMode.SHADOW_OFFSET
                        } else {
                            CanvasStageView.StageToolMode.NORMAL
                        }
                    },
                    onPickColor = { c ->
                        updateInnerShadow { it.copy(enabled = true, isGradient = false, color = c) }
                        canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                    },
                    onPickGradient = { g ->
                        updateInnerShadow { it.copy(enabled = true, isGradient = true, gradient = g) }
                        canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                    }
                )
                addPixelLabSlider(content, "opacity", 0, 100, sh.opacity, { "$it%" }) { v ->
                    updateInnerShadow { it.copy(enabled = true, opacity = v) }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                }
                addPixelLabSlider(content, "blur radius", 0, 40, sh.blur.toInt(), { "$it" }) { v ->
                    updateInnerShadow { it.copy(enabled = true, blur = v.toFloat()) }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                }
                addPixelLabSlider(content, "choke / spread", 0, 50, sh.spread.coerceIn(0, 50), { "$it%" }) { v ->
                    updateInnerShadow { it.copy(enabled = true, spread = v) }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                }

                val initPolar = ShadowPolarMath.toPolar(sh.offsetX, sh.offsetY)
                var curAngle = initPolar.angleDeg
                var curDist = initPolar.distancePx
                var curOx = sh.offsetX
                var curOy = sh.offsetY
                lateinit var angleCtrl: SliderControl
                lateinit var distCtrl: SliderControl
                lateinit var oxCtrl: SliderControl
                lateinit var oyCtrl: SliderControl

                angleCtrl = addPixelLabSlider(content, "angle", 0, 360, curAngle, { "${it}°" }) { ang ->
                    curAngle = ang
                    val cart = ShadowPolarMath.fromPolar(curAngle, curDist)
                    curOx = cart.offsetX.coerceIn(-100f, 100f)
                    curOy = cart.offsetY.coerceIn(-100f, 100f)
                    oxCtrl.setValue(curOx.roundToInt())
                    oyCtrl.setValue(curOy.roundToInt())
                    updateInnerShadow { it.copy(enabled = true, offsetX = curOx, offsetY = curOy) }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                }
                distCtrl = addPixelLabSlider(content, "distance", 0, 140, curDist.roundToInt().coerceIn(0, 140), { "${it}px" }) { d ->
                    curDist = d.toFloat()
                    val cart = ShadowPolarMath.fromPolar(curAngle, curDist)
                    curOx = cart.offsetX.coerceIn(-100f, 100f)
                    curOy = cart.offsetY.coerceIn(-100f, 100f)
                    oxCtrl.setValue(curOx.roundToInt())
                    oyCtrl.setValue(curOy.roundToInt())
                    updateInnerShadow { it.copy(enabled = true, offsetX = curOx, offsetY = curOy) }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                }
                oxCtrl = addPixelLabSlider(content, "offset x", -100, 100, sh.offsetX.roundToInt(), { "$it" }) { v ->
                    curOx = v.toFloat()
                    val polar = ShadowPolarMath.toPolar(curOx, curOy)
                    curAngle = polar.angleDeg
                    curDist = polar.distancePx
                    angleCtrl.setValue(curAngle)
                    distCtrl.setValue(curDist.roundToInt().coerceIn(0, 140))
                    updateInnerShadow { it.copy(enabled = true, offsetX = curOx) }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                }
                oyCtrl = addPixelLabSlider(content, "offset y", -100, 100, sh.offsetY.roundToInt(), { "$it" }) { v ->
                    curOy = v.toFloat()
                    val polar = ShadowPolarMath.toPolar(curOx, curOy)
                    curAngle = polar.angleDeg
                    curDist = polar.distancePx
                    angleCtrl.setValue(curAngle)
                    distCtrl.setValue(curDist.roundToInt().coerceIn(0, 140))
                    updateInnerShadow { it.copy(enabled = true, offsetY = curOy) }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
                }
                canvasStage.onShadowOffsetChanged = { ox, oy ->
                    curOx = ox
                    curOy = oy
                    val polar = ShadowPolarMath.toPolar(ox, oy)
                    curAngle = polar.angleDeg
                    curDist = polar.distancePx
                    oxCtrl.setValue(ox.roundToInt())
                    oyCtrl.setValue(oy.roundToInt())
                    angleCtrl.setValue(curAngle)
                    distCtrl.setValue(curDist.roundToInt().coerceIn(0, 140))
                }
            }
            return true
        }

        "text_3d_shadow", "shape_3d_shadow", "img_3d_shadow" -> {
            val tdSh = when (sel) {
                is TextLayer -> sel.threeDShadow
                is ShapeLayer -> sel.threeDShadow
                is ImageLayer -> sel.threeDShadow
                else -> return true
            }
            fun currentThreeDShadow(): ThreeDShadowConfig = when (val cur = getSelectedLayer()) {
                is TextLayer -> cur.threeDShadow
                is ShapeLayer -> cur.threeDShadow
                is ImageLayer -> cur.threeDShadow
                else -> tdSh
            }
            fun seededShadowColorFromLayer(curLayer: CanvasLayer?): Int {
                val raw = when (curLayer) {
                    is TextLayer -> if (curLayer.fillType == FillType.GRADIENT && curLayer.gradient.stops.isNotEmpty()) {
                        curLayer.gradient.stops.first().color
                    } else {
                        curLayer.color
                    }
                    is ShapeLayer -> if (curLayer.fillType == FillType.GRADIENT && curLayer.gradient.stops.isNotEmpty()) {
                        curLayer.gradient.stops.first().color
                    } else {
                        curLayer.color
                    }
                    is ImageLayer -> if (curLayer.colorOverlayEnabled) {
                        if (curLayer.colorOverlayFillType == FillType.GRADIENT && curLayer.colorOverlayGradient.stops.isNotEmpty()) {
                            curLayer.colorOverlayGradient.stops.first().color
                        } else {
                            curLayer.colorOverlay
                        }
                    } else {
                        RenderPools.loadBitmap(context, curLayer.uriString)?.let { RenderPools.getOrSampleDominantColor(it) }
                            ?: Color.parseColor("#252B36")
                    }
                    else -> Color.parseColor("#252B36")
                }
                return RenderPools.deriveAutoShadowColor(raw)
            }
            fun seededShadowGradientFromLayer(curLayer: CanvasLayer?, fallback: GradientFill): GradientFill {
                val baseGrad = when (curLayer) {
                    is TextLayer -> if (curLayer.textureUri == null && curLayer.fillType == FillType.GRADIENT) curLayer.gradient else null
                    is ShapeLayer -> if (curLayer.textureUri == null && curLayer.fillType == FillType.GRADIENT) curLayer.gradient else null
                    is ImageLayer -> if (curLayer.colorOverlayEnabled && curLayer.colorOverlayFillType == FillType.GRADIENT) {
                        curLayer.colorOverlayGradient
                    } else null
                    else -> null
                }
                return if (baseGrad != null) {
                    RenderPools.deriveAutoShadowGradient(baseGrad)
                } else {
                    fallback
                }
            }
            buildPopupShell(
                body = body,
                centerVertically = false,
                onReset = {
                    updateThreeDShadow { ThreeDShadowConfig(enabled = false) }
                    refreshActiveTool()
                }
            ) { left ->
                val content = addAutoColorGradientSection(
                    parent = left,
                    sectionKey = "${activeToolId ?: "three_d_shadow"}_color",
                    modeHeading = "Shadow Color",
                    showEnableToggle = true,
                    initialEnabled = tdSh.enabled,
                    onToggleEnabled = { en ->
                        updateThreeDShadow { it.copy(enabled = en) }
                    },
                    isAutoMode = { currentThreeDShadow().colorAuto },
                    isGradientMode = { currentThreeDShadow().isGradient },
                    currentColor = { currentThreeDShadow().color },
                    currentGradient = { currentThreeDShadow().gradient },
                    onSelectAuto = {
                        updateThreeDShadow { it.copy(enabled = true, colorAuto = true) }
                    },
                    onSelectColorMode = {
                        val curLayer = getSelectedLayer()
                        val curSh = currentThreeDShadow()
                        val nextColor = if (curSh.colorAuto) seededShadowColorFromLayer(curLayer) else curSh.color
                        updateThreeDShadow {
                            it.copy(enabled = true, colorAuto = false, isGradient = false, color = nextColor)
                        }
                    },
                    onSelectGradientMode = {
                        val curLayer = getSelectedLayer()
                        val curSh = currentThreeDShadow()
                        val nextGrad = if (curSh.colorAuto) seededShadowGradientFromLayer(curLayer, curSh.gradient) else curSh.gradient
                        updateThreeDShadow {
                            it.copy(enabled = true, colorAuto = false, isGradient = true, gradient = nextGrad)
                        }
                    },
                    onPickColor = { c ->
                        updateThreeDShadow { it.copy(enabled = true, colorAuto = false, isGradient = false, color = c) }
                    },
                    onPickGradient = { g ->
                        updateThreeDShadow { it.copy(enabled = true, colorAuto = false, isGradient = true, gradient = g) }
                    }
                )
                val presetScroll = HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    setPadding(0, dp(4), 0, dp(6))
                }
                bindScrollMemory("td_shadow_presets_${activeToolId}", presetScroll)
                val presetRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val presets = listOf(
                    ThreeDShadowPreset.ATTACHED to "Attached",
                    ThreeDShadowPreset.EXTRUDED_PROJECTION to "3D Shape",
                    ThreeDShadowPreset.FLOOR_LINE to "Floor Line"
                )
                fun currentPreset(): ThreeDShadowPreset = currentThreeDShadow().preset
                fun rebuildPresetPills() {
                    presetRow.removeAllViews()
                    val activePreset = currentPreset()
                    for ((presetVal, label) in presets) {
                        val isAct = presetVal == activePreset
                        presetRow.addView(TextView(context).apply {
                            text = label
                            textSize = 11.5f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(ThemeManager.pillTextColor(isDark(), isAct))
                            gravity = Gravity.CENTER
                            background = cardPillDrawable(isAct)
                            setPadding(dp(12), dp(7), dp(12), dp(7))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
                            setOnClickListener {
                                updateThreeDShadow { it.copy(enabled = true, preset = presetVal) }
                                rebuildPresetPills()
                            }
                        })
                    }
                }
                rebuildPresetPills()
                presetScroll.addView(presetRow)
                content.addView(presetScroll)

                addPixelLabSlider(content, "opacity", 0, 100, tdSh.opacity, { "$it%" }) { v ->
                    updateThreeDShadow { it.copy(enabled = true, opacity = v) }
                }
                addPixelLabSlider(content, "stretch", 25, 250, tdSh.stretch.coerceIn(25, 250), { "$it%" }) { v ->
                    updateThreeDShadow { it.copy(enabled = true, stretch = v) }
                }
                addPixelLabSlider(content, "expand", 0, 100, tdSh.expand, { "$it%" }) { v ->
                    updateThreeDShadow { it.copy(enabled = true, expand = v) }
                }
                addPixelLabSlider(content, "hardness", 0, 100, tdSh.hardness.coerceIn(0, 100), { "$it%" }) { v ->
                    updateThreeDShadow { it.copy(enabled = true, hardness = v) }
                }
                addPixelLabSlider(content, "blur radius", 0, 60, tdSh.blur.roundToInt(), { "$it" }) { v ->
                    updateThreeDShadow { it.copy(enabled = true, blur = v.toFloat()) }
                }

                val initPolar = ShadowPolarMath.toPolar(tdSh.offsetX, tdSh.offsetY)
                var curAngle = initPolar.angleDeg
                var curDist = initPolar.distancePx
                var curOx = tdSh.offsetX
                var curOy = tdSh.offsetY
                lateinit var angleCtrl: SliderControl
                lateinit var distCtrl: SliderControl
                lateinit var oxCtrl: SliderControl
                lateinit var oyCtrl: SliderControl

                angleCtrl = addPixelLabSlider(content, "angle", 0, 360, curAngle, { "${it}°" }) { ang ->
                    curAngle = ang
                    val cart = ShadowPolarMath.fromPolar(curAngle, curDist)
                    curOx = cart.offsetX.coerceIn(-160f, 160f)
                    curOy = cart.offsetY.coerceIn(-500f, 500f)
                    oxCtrl.setValue(curOx.roundToInt())
                    oyCtrl.setValue(curOy.roundToInt())
                    updateThreeDShadow { it.copy(enabled = true, offsetX = curOx, offsetY = curOy) }
                }
                distCtrl = addPixelLabSlider(content, "distance", 0, 525, curDist.roundToInt().coerceIn(0, 525), { "${it}px" }) { d ->
                    curDist = d.toFloat()
                    val cart = ShadowPolarMath.fromPolar(curAngle, curDist)
                    curOx = cart.offsetX.coerceIn(-160f, 160f)
                    curOy = cart.offsetY.coerceIn(-500f, 500f)
                    oxCtrl.setValue(curOx.roundToInt())
                    oyCtrl.setValue(curOy.roundToInt())
                    updateThreeDShadow { it.copy(enabled = true, offsetX = curOx, offsetY = curOy) }
                }
                oxCtrl = addPixelLabSlider(content, "horizontal offset", -160, 160, tdSh.offsetX.roundToInt().coerceIn(-160, 160), { "${it}px" }) { v ->
                    curOx = v.toFloat()
                    val polar = ShadowPolarMath.toPolar(curOx, curOy)
                    curAngle = polar.angleDeg
                    curDist = polar.distancePx
                    angleCtrl.setValue(curAngle)
                    distCtrl.setValue(curDist.roundToInt().coerceIn(0, 525))
                    updateThreeDShadow { it.copy(enabled = true, offsetX = curOx) }
                }
                oyCtrl = addPixelLabSlider(content, "vertical offset", -500, 500, tdSh.offsetY.roundToInt().coerceIn(-500, 500), { "${it}px" }) { v ->
                    curOy = v.toFloat()
                    val polar = ShadowPolarMath.toPolar(curOx, curOy)
                    curAngle = polar.angleDeg
                    curDist = polar.distancePx
                    angleCtrl.setValue(curAngle)
                    distCtrl.setValue(curDist.roundToInt().coerceIn(0, 525))
                    updateThreeDShadow { it.copy(enabled = true, offsetY = curOy) }
                }
            }
            return true
        }

        "text_3d", "shape_3d", "img_3d" -> {
            val td = when (sel) {
                is TextLayer -> sel.threeD
                is ShapeLayer -> sel.threeD
                is ImageLayer -> sel.threeD
                else -> return true
            }
            buildPopupShell(
                body = body,
                centerVertically = false,
                onReset = {
                    updateThreeD { ThreeDConfig(enabled = false) }
                    refreshActiveTool()
                }
            ) { left ->
                val content = addEnabledSection(left, td.enabled) { en ->
                    updateThreeD { it.copy(enabled = en) }
                }
                val viewModeRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(2), 0, dp(6))
                }
                val viewModes = listOf(
                    ThreeDViewMode.PERSPECTIVE to "Perspective",
                    ThreeDViewMode.OBLIQUE to "Oblique"
                )
                fun currentViewMode(): ThreeDViewMode = when (val cur = getSelectedLayer()) {
                    is TextLayer -> cur.threeD.viewMode
                    is ShapeLayer -> cur.threeD.viewMode
                    is ImageLayer -> cur.threeD.viewMode
                    else -> td.viewMode
                }
                fun rebuildViewModePills() {
                    viewModeRow.removeAllViews()
                    val activeView = currentViewMode()
                    for ((modeVal, label) in viewModes) {
                        val isAct = modeVal == activeView
                        viewModeRow.addView(TextView(context).apply {
                            text = label
                            textSize = 11.5f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(ThemeManager.pillTextColor(isDark(), isAct))
                            gravity = Gravity.CENTER
                            background = cardPillDrawable(isAct)
                            setPadding(dp(12), dp(7), dp(12), dp(7))
                            layoutParams = LinearLayout.LayoutParams(
                                0,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                1f
                            ).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
                            setOnClickListener {
                                updateThreeD { it.copy(enabled = true, viewMode = modeVal) }
                                rebuildViewModePills()
                            }
                        })
                    }
                }
                rebuildViewModePills()
                content.addView(viewModeRow)

                addPixelLabSlider(content, "depth", 1, 45, td.depth, { "$it" }) { v ->
                    updateThreeD { it.copy(enabled = true, depth = v) }
                }
                addPixelLabSlider(content, "angle", 0, 360, td.angle, { "${it}°" }) { v ->
                    updateThreeD { it.copy(enabled = true, angle = v) }
                }
                addPixelLabSlider(content, "darken", 10, 85, td.darken, { "$it%" }) { v ->
                    updateThreeD { it.copy(enabled = true, darken = v) }
                }

                addLightAngleControl(
                    parent = content,
                    initialAngle = td.lightAngle,
                    initialSim = td.simulateLighting,
                    showSimToggle = true,
                    initialLightIntensity = td.lightIntensity,
                    onSimToggle = { sim ->
                        updateThreeD { it.copy(enabled = true, simulateLighting = sim) }
                    },
                    onAngleChanged = { ang ->
                        updateThreeD { it.copy(enabled = true, lightAngle = ang) }
                    },
                    onIntensityChanged = { intens ->
                        updateThreeD { it.copy(enabled = true, lightIntensity = intens) }
                    }
                )

                fun currentThreeD(): ThreeDConfig = when (val cur = getSelectedLayer()) {
                    is TextLayer -> cur.threeD
                    is ShapeLayer -> cur.threeD
                    is ImageLayer -> cur.threeD
                    else -> td
                }

                fun seededColorFromLayer(curLayer: CanvasLayer?, darkenPct: Int): Int {
                    val raw = when (curLayer) {
                        is TextLayer -> if (curLayer.fillType == FillType.GRADIENT && curLayer.gradient.stops.isNotEmpty()) {
                            curLayer.gradient.stops.first().color
                        } else {
                            curLayer.color
                        }
                        is ShapeLayer -> if (curLayer.fillType == FillType.GRADIENT && curLayer.gradient.stops.isNotEmpty()) {
                            curLayer.gradient.stops.first().color
                        } else {
                            curLayer.color
                        }
                        is ImageLayer -> if (curLayer.colorOverlayEnabled) {
                            if (curLayer.colorOverlayFillType == FillType.GRADIENT && curLayer.colorOverlayGradient.stops.isNotEmpty()) {
                                curLayer.colorOverlayGradient.stops.first().color
                            } else {
                                curLayer.colorOverlay
                            }
                        } else {
                            RenderPools.loadBitmap(context, curLayer.uriString)?.let { RenderPools.getOrSampleDominantColor(it) }
                                ?: Color.parseColor("#1E293B")
                        }
                        else -> Color.parseColor("#1E293B")
                    }
                    return RenderPools.darkenColor(raw, darkenPct / 100f)
                }

                fun seededGradientFromLayer(curLayer: CanvasLayer?, darkenPct: Int, fallback: GradientFill): GradientFill {
                    val baseGrad = when (curLayer) {
                        is TextLayer -> if (curLayer.fillType == FillType.GRADIENT) curLayer.gradient else null
                        is ShapeLayer -> if (curLayer.fillType == FillType.GRADIENT) curLayer.gradient else null
                        is ImageLayer -> if (curLayer.colorOverlayEnabled && curLayer.colorOverlayFillType == FillType.GRADIENT) {
                            curLayer.colorOverlayGradient
                        } else null
                        else -> null
                    }
                    return if (baseGrad != null) {
                        RenderPools.darkenGradient(baseGrad, darkenPct)
                    } else {
                        fallback
                    }
                }

                addAutoColorGradientSection(
                    parent = content,
                    sectionKey = "${activeToolId}_depth",
                    modeHeading = "Depth Color",
                    showEnableToggle = false,
                    isAutoMode = { currentThreeD().colorAuto },
                    isGradientMode = { currentThreeD().fillType == FillType.GRADIENT },
                    currentColor = { currentThreeD().color },
                    currentGradient = { currentThreeD().gradient },
                    onSelectAuto = {
                        updateThreeD { it.copy(enabled = true, colorAuto = true) }
                    },
                    onSelectColorMode = {
                        val curLayer = getSelectedLayer()
                        val curTd = currentThreeD()
                        val nextColor = if (curTd.colorAuto) seededColorFromLayer(curLayer, curTd.darken) else curTd.color
                        updateThreeD {
                            it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = nextColor)
                        }
                    },
                    onSelectGradientMode = {
                        val curLayer = getSelectedLayer()
                        val curTd = currentThreeD()
                        val nextGrad = if (curTd.colorAuto) seededGradientFromLayer(curLayer, curTd.darken, curTd.gradient) else curTd.gradient
                        updateThreeD {
                            it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = nextGrad)
                        }
                    },
                    onPickColor = { c ->
                        updateThreeD { it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = c) }
                    },
                    onPickGradient = { g ->
                        updateThreeD { it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = g) }
                    }
                )

                if (sel is ImageLayer) {
                    addPillButtonRow(
                        content,
                        listOf(
                            "3D Rotate" to { openTool("3d_rotate", "3D Rotate") },
                            "3D Shadow" to { openTool("img_3d_shadow", "3D Shadow") }
                        )
                    )
                }
            }
            return true
        }

        "text_emboss", "shape_emboss", "img_emboss" -> {
            val em = when (sel) {
                is TextLayer -> sel.emboss
                is ShapeLayer -> sel.emboss
                is ImageLayer -> sel.emboss
                else -> return true
            }
            buildPopupShell(body, centerVertically = false) { left ->
                val content = addEnabledSection(left, em.enabled) { en ->
                    updateEmboss { it.copy(enabled = en) }
                }
                addLightAngleControl(
                    parent = content,
                    initialAngle = em.lightAngle,
                    initialSim = em.simulateLighting,
                    showSimToggle = true,
                    onSimToggle = { sim ->
                        updateEmboss { it.copy(enabled = true, simulateLighting = sim) }
                    },
                    onAngleChanged = { ang ->
                        updateEmboss { it.copy(enabled = true, lightAngle = ang) }
                    }
                )
                addPixelLabSlider(content, "intensity", 10, 100, em.intensity, { "$it%" }) { v ->
                    updateEmboss { it.copy(enabled = true, intensity = v) }
                }
                addPixelLabSlider(content, "ambient light", 0, 100, em.ambient, { "$it%" }) { v ->
                    updateEmboss { it.copy(enabled = true, ambient = v) }
                }
                addPixelLabSlider(content, "specular", 0, 100, em.hardness, { "$it%" }) { v ->
                    updateEmboss { it.copy(enabled = true, hardness = v) }
                }
                addPixelLabSlider(content, "bevel", 4, 60, em.bevel, { "$it" }) { v ->
                    updateEmboss { it.copy(enabled = true, bevel = v) }
                }
            }
            return true
        }

        "img_blur" -> {
            if (sel !is ImageLayer) return true
            buildBlurToolUi(body, isBackground = false)
            return true
        }

        "bg_blur" -> {
            buildBlurToolUi(body, isBackground = true)
            return true
        }
    }
    return false
}

internal fun ToolPanelHost.buildBlurToolUi(body: LinearLayout, isBackground: Boolean) {
    val initialBlur = if (isBackground) {
        getProject().activeArtboard().background.blur
    } else {
        (getSelectedLayer() as? ImageLayer)?.blur ?: return
    }

    fun applyBlurUpdate(transform: (BlurConfig) -> BlurConfig) {
        if (isBackground) {
            val p = getProject()
            updateProjectLive(p.withActiveArtboardUpdated { ab ->
                ab.copy(background = ab.background.copy(blur = transform(ab.background.blur)))
            })
        } else {
            (getSelectedLayer() as? ImageLayer)?.let { cur ->
                updateSelectedLayerLive(cur.copy(blur = transform(cur.blur)))
            }
        }
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            applyBlurUpdate { BlurConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, initialBlur.enabled) { en ->
            applyBlurUpdate { it.copy(enabled = en) }
        }
        val d = isDark()
        val modeHs = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(2), 0, dp(4))
        }
        val modeKey = if (isBackground) "blur_modes_bg" else "blur_modes_img"
        bindScrollMemory(modeKey, modeHs)
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val focalBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (initialBlur.mode == BlurMode.RADIAL || initialBlur.mode == BlurMode.ZOOM) View.VISIBLE else View.GONE
        }

        fun rebuildModePills() {
            modeRow.removeAllViews()
            val curMode = if (isBackground) {
                getProject().background.blur.mode
            } else {
                (getSelectedLayer() as? ImageLayer)?.blur?.mode ?: BlurMode.NORMAL
            }
            for (m in BlurMode.entries) {
                val active = (m == curMode)
                val pill = TextView(context).apply {
                    text = m.label
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.pillTextColor(isDark(), active))
                    gravity = Gravity.CENTER
                    background = cardPillDrawable(active)
                    setPadding(dp(12), dp(7), dp(12), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
                    setOnClickListener {
                        applyBlurUpdate { it.copy(enabled = true, mode = m) }
                        focalBox.visibility = if (m == BlurMode.RADIAL || m == BlurMode.ZOOM) View.VISIBLE else View.GONE
                        rebuildModePills()
                    }
                }
                modeRow.addView(pill)
            }
        }
        rebuildModePills()
        modeHs.addView(modeRow)
        content.addView(modeHs)

        addPixelLabSlider(content, "blur radius", 1, 60, initialBlur.radius.coerceIn(1, 60), { "${it}px" }) { v ->
            applyBlurUpdate { it.copy(enabled = true, radius = v) }
        }
        addPixelLabSlider(content, "intensity", 10, 100, initialBlur.intensity.coerceIn(10, 100), { "$it%" }) { v ->
            applyBlurUpdate { it.copy(enabled = true, intensity = v) }
        }
        addPixelLabSlider(focalBox, "center x", 5, 95, (initialBlur.centerX * 100f).roundToInt().coerceIn(5, 95), { "$it%" }) { v ->
            applyBlurUpdate { it.copy(enabled = true, centerX = BlurEngine.clampFocal(v / 100f)) }
        }
        addPixelLabSlider(focalBox, "center y", 5, 95, (initialBlur.centerY * 100f).roundToInt().coerceIn(5, 95), { "$it%" }) { v ->
            applyBlurUpdate { it.copy(enabled = true, centerY = BlurEngine.clampFocal(v / 100f)) }
        }
        content.addView(focalBox)

        val noteTv = TextView(context).apply {
            text = if (d) "Tip: Lens gives bokeh highlights; Radial & Zoom adjust focal center." else "Lens gives bokeh; Radial & Zoom unlock focal X/Y."
            textSize = 10.5f
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        content.addView(noteTv)
    }
}
