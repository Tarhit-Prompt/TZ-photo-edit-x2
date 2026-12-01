package com.tzeronehub.imagetools.tzphotoedit.ui.dialogs

import android.app.Activity
import android.app.Dialog
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.tzeronehub.imagetools.tzphotoedit.R
import com.tzeronehub.imagetools.tzphotoedit.engine.PixelLabRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.RenderCacheManager
import com.tzeronehub.imagetools.tzphotoedit.model.AssetRepository
import com.tzeronehub.imagetools.tzphotoedit.model.AssetTextStyle
import com.tzeronehub.imagetools.tzphotoedit.model.BackgroundType
import com.tzeronehub.imagetools.tzphotoedit.model.EffectsState
import com.tzeronehub.imagetools.tzphotoedit.model.JsonPresetCodec
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.model.SavedTextStyle
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer
import com.tzeronehub.imagetools.tzphotoedit.ui.ThemeManager
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

internal object StylesBrowserDialog {

    fun showStylesDialog(
        context: Context,
        project: ProjectState,
        onApplySavedStyle: (SavedTextStyle) -> Unit,
        onApplyAssetStyle: (AssetTextStyle) -> Unit,
        onRequestImportStyles: (onImported: (List<SavedTextStyle>) -> Unit) -> Unit,
        onRequestExportStyles: (List<SavedTextStyle>) -> Unit
    ) {
        fun isActAlive(): Boolean = (context as? Activity)?.let { !it.isDestroyed && !it.isFinishing } ?: true
        if (!isActAlive()) return
        val dark = ThemeManager.isDark(context)
        val dp = context.resources.displayMetrics.density
        fun dpPx(v: Int) = (v * dp).roundToInt()

        var activeTab = 0 // 0 = DEFAULT, 1 = MY STYLES
        val selectedIds = LinkedHashSet<String>()

        val tileW = 320
        val tileH = 128
        val cachedBgBmp = java.util.concurrent.atomic.AtomicReference<Bitmap?>(null)
        val dismissed = java.util.concurrent.atomic.AtomicBoolean(false)
        var renderGen = 0
        val generatedSampleCache = ConcurrentHashMap<String, Bitmap>()

        fun ensureBgBitmap(appCtx: Context): Bitmap? {
            cachedBgBmp.get()?.let { if (!it.isRecycled) return it }
            return synchronized(cachedBgBmp) {
                cachedBgBmp.get()?.let { if (!it.isRecycled) return@synchronized it }
                try {
                    val bmp = Bitmap.createBitmap(tileW, tileH, Bitmap.Config.ARGB_8888)
                    val bgCanvas = Canvas(bmp)
                    if (project.background.type == BackgroundType.TRANSPARENT) {
                        bgCanvas.drawColor(if (dark) Color.parseColor("#2A2A30") else Color.parseColor("#E5E7EB"))
                    } else {
                        PixelLabRenderer.renderBackground(appCtx, bgCanvas, project, tileW.toFloat(), tileH.toFloat())
                    }
                    cachedBgBmp.set(bmp)
                    bmp
                } catch (_: OutOfMemoryError) {
                    PixelLabRenderer.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                    null
                } catch (_: Throwable) {
                    null
                }
            }
        }

        fun getOrRenderSampleBitmap(appCtx: Context, cacheKey: String, sampleLayer: TextLayer): Bitmap? {
            generatedSampleCache[cacheKey]?.let { if (!it.isRecycled) return it }
            if (dismissed.get()) return null
            val baseBg = ensureBgBitmap(appCtx) ?: return null
            if (baseBg.isRecycled || dismissed.get()) return null
            var bmp: Bitmap? = null
            return try {
                bmp = baseBg.copy(Bitmap.Config.ARGB_8888, true) ?: return null
                val c = Canvas(bmp)
                var fitLayer = sampleLayer
                var (nw, nh) = PixelLabRenderer.measureTextBounds(fitLayer, appCtx)
                val extraW = (if (fitLayer.stroke.enabled) fitLayer.stroke.width * 2f else 0f) +
                    (if (fitLayer.shadow.enabled) kotlin.math.abs(fitLayer.shadow.offsetX) + fitLayer.shadow.blur * 1.2f else 0f) +
                    (if (fitLayer.threeD.enabled) fitLayer.threeD.depth.toFloat() else 0f)
                val extraH = (if (fitLayer.stroke.enabled) fitLayer.stroke.width * 2f else 0f) +
                    (if (fitLayer.shadow.enabled) kotlin.math.abs(fitLayer.shadow.offsetY) + fitLayer.shadow.blur * 1.2f else 0f) +
                    (if (fitLayer.threeD.enabled) fitLayer.threeD.depth.toFloat() else 0f) +
                    (if (fitLayer.reflection.enabled) 16f else 0f)
                val availW = (tileW - 28f - extraW).coerceAtLeast(80f)
                val availH = (tileH - 22f - extraH).coerceAtLeast(36f)
                if (nw > availW || nh > availH) {
                    val fitScale = kotlin.math.min(availW / nw.coerceAtLeast(1f), availH / nh.coerceAtLeast(1f))
                    fitLayer = fitLayer.copy(fontSize = (fitLayer.fontSize * fitScale).coerceAtLeast(16f))
                    val measured = PixelLabRenderer.measureTextBounds(fitLayer, appCtx)
                    nw = measured.first
                    nh = measured.second
                }
                val previewProj = ProjectState(
                    id = "sty_preview",
                    width = tileW,
                    height = tileH,
                    effects = EffectsState(vignetteEnabled = false),
                    layers = listOf(fitLayer.copy(width = nw, height = nh))
                )
                PixelLabRenderer.renderProject(appCtx, c, previewProj, skipTransparentBg = true)
                if (dismissed.get()) {
                    if (!bmp.isRecycled) bmp.recycle()
                    null
                } else {
                    generatedSampleCache[cacheKey] = bmp
                    bmp
                }
            } catch (_: OutOfMemoryError) {
                bmp?.let { if (!it.isRecycled) it.recycle() }
                PixelLabRenderer.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                null
            } catch (_: Throwable) {
                bmp?.let { if (!it.isRecycled) it.recycle() }
                null
            }
        }

        val cornerRad = dpPx(14).toFloat()
        val fixedDialogHeight = ThemeManager.standardPopupDialogHeight(context)

        val root = FrameLayout(context).apply {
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
        root.addView(contentCol)

        val tabsHeaderHost = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpPx(48))
        }

        val tabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(ThemeManager.panelSecondaryBg(dark))
        }

        val accentBlue = ThemeManager.accentBlue(dark)
        val accentTeal = ThemeManager.accentPrimary(dark)

        fun buildTabView(label: String): Triple<LinearLayout, TextView, View> {
            val tab = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            }
            val tv = TextView(context).apply {
                text = label
                textSize = 13f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(ThemeManager.textSecondary(dark))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            }
            val line = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpPx(3))
                setBackgroundColor(accentBlue)
            }
            tab.addView(tv)
            tab.addView(line)
            return Triple(tab, tv, line)
        }

        val (tabDefault, tvDefault, lineDefault) = buildTabView("DEFAULT")
        val (tabMine, tvMine, lineMine) = buildTabView("MY STYLES")
        tabsRow.addView(tabDefault)
        tabsRow.addView(tabMine)
        tabsHeaderHost.addView(tabsRow)

        val selectionBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(ThemeManager.accentSoftBg(dark))
            setPadding(dpPx(12), 0, dpPx(12), 0)
            visibility = View.GONE
        }
        val tvSelectionCount = TextView(context).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentBlue)
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnSelectAll = TextView(context).apply {
            text = "ALL"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentTeal)
            setPadding(dpPx(10), dpPx(4), dpPx(10), dpPx(4))
        }
        val btnDeleteSelected = TextView(context).apply {
            text = "DELETE"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.dangerColor(dark))
            setPadding(dpPx(10), dpPx(4), dpPx(10), dpPx(4))
        }
        val btnClearSelection = TextView(context).apply {
            text = "CANCEL"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(dpPx(10), dpPx(4), dpPx(4), dpPx(4))
        }
        selectionBar.addView(tvSelectionCount)
        selectionBar.addView(btnSelectAll)
        selectionBar.addView(btnDeleteSelected)
        selectionBar.addView(btnClearSelection)
        tabsHeaderHost.addView(selectionBar)
        contentCol.addView(tabsHeaderHost)

        contentCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpPx(1))
            setBackgroundColor(ThemeManager.dividerColor(dark))
        })

        val scroll = ScrollView(context).apply {
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val grid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(12), dpPx(12), dpPx(12), dpPx(12))
        }
        scroll.addView(grid)
        contentCol.addView(scroll)

        contentCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpPx(1))
            setBackgroundColor(ThemeManager.dividerColor(dark))
        })
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpPx(54)
            )
            setBackgroundColor(ThemeManager.cardBg(dark))
            setPadding(dpPx(16), 0, dpPx(16), 0)
        }
        val btnImport = TextView(context).apply {
            text = "IMPORT"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentTeal)
            setPadding(dpPx(8), dpPx(8), dpPx(14), dpPx(8))
        }
        val btnExport = TextView(context).apply {
            text = "EXPORT"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentTeal)
            setPadding(dpPx(14), dpPx(8), dpPx(14), dpPx(8))
        }
        val footerSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        val btnOk = TextView(context).apply {
            text = "OK"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentTeal)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dpPx(14), dpPx(8), dpPx(8), dpPx(8))
        }
        footer.addView(btnImport)
        footer.addView(btnExport)
        footer.addView(footerSpacer)
        footer.addView(btnOk)
        contentCol.addView(footer)

        if (dark) {
            root.addView(View(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                isClickable = false
                isFocusable = false
                background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    cornerRadius = cornerRad
                    setStroke(dpPx(1), ThemeManager.dividerColor(true))
                }
            })
        }

        val popupW = ThemeManager.standardPopupWidth(context)
        val dialog = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(root, ViewGroup.LayoutParams(popupW, fixedDialogHeight))
        }

        lateinit var renderGrid: () -> Unit

        fun buildAsyncTile(
            cacheKey: String,
            isSelected: Boolean,
            showDeleteBadge: Boolean,
            loadBitmapAsync: (Context) -> Bitmap?,
            onTap: () -> Unit,
            onLongPress: (() -> Unit)? = null,
            onDelete: (() -> Unit)? = null
        ): FrameLayout {
            val frame = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, dpPx(68), 1f).apply {
                    setMargins(dpPx(4), dpPx(4), dpPx(4), dpPx(4))
                }
                background = GradientDrawable().apply {
                    setColor(ThemeManager.panelSecondaryBg(dark))
                    setStroke(
                        dpPx(if (isSelected) 3 else 1),
                        if (isSelected) accentBlue else ThemeManager.borderColor(dark)
                    )
                }
                setPadding(dpPx(4), dpPx(4), dpPx(4), dpPx(4))
            }
            val iv = ImageView(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
                tag = cacheKey
            }
            val cached = generatedSampleCache[cacheKey]
            if (cached != null && !cached.isRecycled) {
                iv.setImageBitmap(cached)
            } else {
                val appCtx = context.applicationContext
                val myGen = renderGen
                RenderCacheManager.renderExecutor.execute {
                    if (dismissed.get() || myGen != renderGen) return@execute
                    val bmp = loadBitmapAsync(appCtx) ?: return@execute
                    iv.post {
                        if (!dismissed.get() && myGen == renderGen && dialog.isShowing && iv.tag == cacheKey && !bmp.isRecycled) {
                            iv.setImageBitmap(bmp)
                        }
                    }
                }
            }
            frame.addView(iv)

            if (isSelected) {
                val badge = TextView(context).apply {
                    text = "✓"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setBackgroundColor(accentBlue)
                    layoutParams = FrameLayout.LayoutParams(dpPx(22), dpPx(22), Gravity.TOP or Gravity.END)
                }
                frame.addView(badge)
            }

            if (showDeleteBadge && onDelete != null) {
                val delBtn = TextView(context).apply {
                    text = "×"
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setBackgroundColor(Color.parseColor("#CC111111"))
                    layoutParams = FrameLayout.LayoutParams(dpPx(24), dpPx(24), Gravity.BOTTOM or Gravity.END)
                    setOnClickListener { onDelete() }
                }
                frame.addView(delBtn)
            }

            frame.setOnClickListener { onTap() }
            if (onLongPress != null) {
                frame.setOnLongClickListener {
                    onLongPress()
                    true
                }
            }
            return frame
        }

        renderGrid = {
            val gen = ++renderGen
            lineDefault.visibility = if (activeTab == 0) View.VISIBLE else View.INVISIBLE
            lineMine.visibility = if (activeTab == 1) View.VISIBLE else View.INVISIBLE
            tvDefault.setTextColor(if (activeTab == 0) ThemeManager.textPrimary(dark) else ThemeManager.textSecondary(dark))
            tvMine.setTextColor(if (activeTab == 1) ThemeManager.textPrimary(dark) else ThemeManager.textSecondary(dark))

            val isMine = activeTab == 1
            btnImport.visibility = if (isMine) View.VISIBLE else View.GONE
            btnExport.visibility = if (isMine) View.VISIBLE else View.GONE
            if (!isMine) selectedIds.clear()

            val showSelBar = isMine && selectedIds.isNotEmpty()
            selectionBar.visibility = if (showSelBar) View.VISIBLE else View.GONE
            tabsRow.visibility = if (showSelBar) View.INVISIBLE else View.VISIBLE
            if (showSelBar) {
                tvSelectionCount.text = "${selectedIds.size} selected"
            }

            grid.removeAllViews()
            grid.addView(TextView(context).apply {
                text = "Loading styles…"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(ThemeManager.textSecondary(dark))
                setPadding(dpPx(16), dpPx(32), dpPx(16), dpPx(32))
            })

            val appCtx = context.applicationContext
            RenderCacheManager.ioExecutor.execute {
                if (dismissed.get() || gen != renderGen) return@execute
                if (!isMine) {
                    val defaultStyles = JsonPresetCodec.referenceDefaultStyles
                    val assetStyles = AssetRepository.loadTextStyles(appCtx)
                    root.post {
                        if (dismissed.get() || gen != renderGen || !dialog.isShowing || !isActAlive()) return@post
                        grid.removeAllViews()
                        val tileSpecs = mutableListOf<Triple<String, (Context) -> Bitmap?, () -> Unit>>()
                        for (st in defaultStyles) {
                            val sample = st.applyTo(
                                TextLayer(
                                    id = st.id,
                                    name = "SAMPLE",
                                    x = tileW / 2f,
                                    y = tileH / 2f,
                                    text = "SAMPLE",
                                    fontSize = 46f
                                )
                            )
                            val key = "def_${st.id}"
                            tileSpecs.add(Triple(key, { c -> getOrRenderSampleBitmap(c, key, sample) }) {
                                onApplySavedStyle(st)
                                dialog.dismiss()
                            })
                        }
                        for (ast in assetStyles) {
                            val key = "ast_${ast.id}"
                            tileSpecs.add(Triple(key, { c ->
                                val thumb = ast.thumbUri?.let { PixelLabRenderer.loadBitmap(c, it) }
                                thumb ?: getOrRenderSampleBitmap(
                                    c,
                                    key,
                                    ast.template.copy(
                                        x = tileW / 2f,
                                        y = tileH / 2f,
                                        text = "SAMPLE",
                                        fontSize = 44f
                                    )
                                )
                            }) {
                                onApplyAssetStyle(ast)
                                dialog.dismiss()
                            })
                        }
                        for (i in tileSpecs.indices step 2) {
                            val row = LinearLayout(context).apply {
                                orientation = LinearLayout.HORIZONTAL
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                )
                            }
                            val first = tileSpecs[i]
                            row.addView(buildAsyncTile(first.first, isSelected = false, showDeleteBadge = false, loadBitmapAsync = first.second, onTap = first.third))
                            if (i + 1 < tileSpecs.size) {
                                val second = tileSpecs[i + 1]
                                row.addView(buildAsyncTile(second.first, isSelected = false, showDeleteBadge = false, loadBitmapAsync = second.second, onTap = second.third))
                            } else {
                                row.addView(View(context).apply {
                                    layoutParams = LinearLayout.LayoutParams(0, dpPx(68), 1f).apply {
                                        setMargins(dpPx(4), dpPx(4), dpPx(4), dpPx(4))
                                    }
                                })
                            }
                            grid.addView(row)
                        }
                    }
                } else {
                    val myStyles = JsonPresetCodec.loadMyStyles(appCtx)
                    root.post {
                        if (dismissed.get() || gen != renderGen || !dialog.isShowing || !isActAlive()) return@post
                        grid.removeAllViews()
                        if (myStyles.isEmpty()) {
                            grid.addView(TextView(context).apply {
                                text = "No saved styles yet.\nUse Styles -> save to save a style or tap IMPORT to load a .json file."
                                textSize = 13f
                                gravity = Gravity.CENTER
                                setTextColor(ThemeManager.textSecondary(dark))
                                setPadding(dpPx(16), dpPx(40), dpPx(16), dpPx(40))
                            })
                        } else {
                            for (i in myStyles.indices step 2) {
                                val row = LinearLayout(context).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    layoutParams = LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.MATCH_PARENT,
                                        LinearLayout.LayoutParams.WRAP_CONTENT
                                    )
                                }
                                for (col in 0..1) {
                                    val idx = i + col
                                    if (idx < myStyles.size) {
                                        val st = myStyles[idx]
                                        val sample = st.applyTo(
                                            TextLayer(
                                                id = st.id,
                                                name = "SAMPLE",
                                                x = tileW / 2f,
                                                y = tileH / 2f,
                                                text = "SAMPLE",
                                                fontSize = 46f
                                            )
                                        )
                                        val key = "my_${st.id}_${st.hashCode()}"
                                        val isSel = selectedIds.contains(st.id)
                                        row.addView(
                                            buildAsyncTile(
                                                cacheKey = key,
                                                isSelected = isSel,
                                                showDeleteBadge = true,
                                                loadBitmapAsync = { c -> getOrRenderSampleBitmap(c, key, sample) },
                                                onTap = {
                                                    if (selectedIds.isNotEmpty()) {
                                                        if (!selectedIds.add(st.id)) selectedIds.remove(st.id)
                                                        renderGrid()
                                                    } else {
                                                        onApplySavedStyle(st)
                                                        dialog.dismiss()
                                                    }
                                                },
                                                onLongPress = {
                                                    if (!selectedIds.add(st.id)) selectedIds.remove(st.id)
                                                    renderGrid()
                                                },
                                                onDelete = {
                                                    selectedIds.remove(st.id)
                                                    RenderCacheManager.ioExecutor.execute {
                                                        val remaining = JsonPresetCodec.loadMyStyles(appCtx).filterNot { it.id == st.id }
                                                        JsonPresetCodec.saveMyStyles(appCtx, remaining)
                                                        root.post {
                                                            if (!dismissed.get() && dialog.isShowing && isActAlive()) renderGrid()
                                                        }
                                                    }
                                                }
                                            )
                                        )
                                    } else {
                                        row.addView(View(context).apply {
                                            layoutParams = LinearLayout.LayoutParams(0, dpPx(68), 1f).apply {
                                                setMargins(dpPx(4), dpPx(4), dpPx(4), dpPx(4))
                                            }
                                        })
                                    }
                                }
                                grid.addView(row)
                            }
                        }
                    }
                }
            }
        }

        tabDefault.setOnClickListener {
            if (activeTab == 0) return@setOnClickListener
            activeTab = 0
            renderGrid()
        }
        tabMine.setOnClickListener {
            if (activeTab == 1) return@setOnClickListener
            activeTab = 1
            renderGrid()
        }
        btnSelectAll.setOnClickListener {
            val all = JsonPresetCodec.loadMyStyles(context)
            selectedIds.clear()
            selectedIds.addAll(all.map { it.id })
            renderGrid()
        }
        btnDeleteSelected.setOnClickListener {
            if (selectedIds.isNotEmpty()) {
                val appCtx = context.applicationContext
                val toDelete = selectedIds.toSet()
                selectedIds.clear()
                RenderCacheManager.ioExecutor.execute {
                    val remaining = JsonPresetCodec.loadMyStyles(appCtx).filterNot { toDelete.contains(it.id) }
                    JsonPresetCodec.saveMyStyles(appCtx, remaining)
                    root.post {
                        if (!dismissed.get() && dialog.isShowing && isActAlive()) renderGrid()
                    }
                }
            }
        }
        btnClearSelection.setOnClickListener {
            selectedIds.clear()
            renderGrid()
        }
        btnImport.setOnClickListener {
            onRequestImportStyles { imported ->
                if (imported.isNotEmpty()) {
                    val appCtx = context.applicationContext
                    RenderCacheManager.ioExecutor.execute {
                        val merged = JsonPresetCodec.loadMyStyles(appCtx) + imported
                        JsonPresetCodec.saveMyStyles(appCtx, merged)
                        root.post {
                            if (dismissed.get() || !dialog.isShowing || !isActAlive()) return@post
                            activeTab = 1
                            renderGrid()
                            Toast.makeText(context, "Imported ${imported.size} style(s)", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
        btnExport.setOnClickListener {
            val myStyles = JsonPresetCodec.loadMyStyles(context)
            if (myStyles.isEmpty()) {
                Toast.makeText(context, "No styles in My Styles to export", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val toExport = if (selectedIds.isNotEmpty()) {
                myStyles.filter { selectedIds.contains(it.id) }
            } else {
                myStyles
            }
            onRequestExportStyles(toExport)
        }
        btnOk.setOnClickListener { dialog.dismiss() }

        dialog.setOnDismissListener {
            dismissed.set(true)
            renderGen++
            generatedSampleCache.clear()
            cachedBgBmp.set(null)
        }

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            setWindowAnimations(com.tzeronehub.imagetools.tzphotoedit.R.style.TzDialogWindowAnim)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(if (dark) 0.62f else 0.45f)
            setGravity(Gravity.CENTER)
            setLayout(popupW, fixedDialogHeight)
        }
        // Open immediately and render style thumbnails on background threads
        dialog.show()
        renderGrid()
    }
}
