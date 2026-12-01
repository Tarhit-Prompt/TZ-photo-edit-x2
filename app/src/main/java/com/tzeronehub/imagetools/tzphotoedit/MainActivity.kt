package com.tzeronehub.imagetools.tzphotoedit

import android.Manifest
import android.app.Activity
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updateLayoutParams
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzeronehub.imagetools.tzphotoedit.databinding.ActivityMainBinding
import com.tzeronehub.imagetools.tzphotoedit.engine.LayerCopyHelper
import com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzeronehub.imagetools.tzphotoedit.engine.PixelLabRenderer
import com.tzeronehub.imagetools.tzphotoedit.engine.RenderCacheManager
import com.tzeronehub.imagetools.tzphotoedit.engine.SvgVectorCodec
import com.tzeronehub.imagetools.tzphotoedit.engine.TextToShapeConverter
import com.tzeronehub.imagetools.tzphotoedit.model.AppSettingsData
import com.tzeronehub.imagetools.tzphotoedit.model.AppSettingsStore
import com.tzeronehub.imagetools.tzphotoedit.model.AppStorageManager
import com.tzeronehub.imagetools.tzphotoedit.model.ArrowLayer
import com.tzeronehub.imagetools.tzphotoedit.model.AssetRepository
import com.tzeronehub.imagetools.tzphotoedit.model.BackgroundType
import com.tzeronehub.imagetools.tzphotoedit.model.BezierLayer
import com.tzeronehub.imagetools.tzphotoedit.model.BoundedShapeLabel
import com.tzeronehub.imagetools.tzphotoedit.model.CanvasLayer
import com.tzeronehub.imagetools.tzphotoedit.model.DrawingLayer
import com.tzeronehub.imagetools.tzphotoedit.model.FontEntry
import com.tzeronehub.imagetools.tzphotoedit.model.GridState
import com.tzeronehub.imagetools.tzphotoedit.model.ImageLayer
import com.tzeronehub.imagetools.tzphotoedit.model.JsonPresetCodec
import com.tzeronehub.imagetools.tzphotoedit.model.LayerGroup
import com.tzeronehub.imagetools.tzphotoedit.model.MediaImportHelper
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.model.SavedBackgroundPreset
import com.tzeronehub.imagetools.tzphotoedit.model.SavedTextStyle
import com.tzeronehub.imagetools.tzphotoedit.model.ShapeLayer
import com.tzeronehub.imagetools.tzphotoedit.model.StickerRepository
import com.tzeronehub.imagetools.tzphotoedit.model.StudioTab
import com.tzeronehub.imagetools.tzphotoedit.model.TextLayer
import com.tzeronehub.imagetools.tzphotoedit.model.ToolArea
import com.tzeronehub.imagetools.tzphotoedit.model.ToolsModifierStore
import com.tzeronehub.imagetools.tzphotoedit.ui.AdvanceDialogs
import com.tzeronehub.imagetools.tzphotoedit.ui.BottomStripCallbacks
import com.tzeronehub.imagetools.tzphotoedit.ui.BottomStripController
import com.tzeronehub.imagetools.tzphotoedit.ui.CompactDropdown
import com.tzeronehub.imagetools.tzphotoedit.ui.Dialogs
import com.tzeronehub.imagetools.tzphotoedit.ui.LayersDrawerController
import com.tzeronehub.imagetools.tzphotoedit.ui.OptionExpandController
import com.tzeronehub.imagetools.tzphotoedit.ui.SettingsDialogController
import com.tzeronehub.imagetools.tzphotoedit.ui.StickerDialog
import com.tzeronehub.imagetools.tzphotoedit.ui.ThemeManager
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.DialogUiHelpers
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.LayoutPresetDialog
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.StartupRecoveryDialog
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.SvgInputDialogs
import com.tzeronehub.imagetools.tzphotoedit.undo.HistoryManager
import com.tzeronehub.imagetools.tzphotoedit.view.CanvasStageView
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val history = HistoryManager()

    private var project: ProjectState = createInitialProject()
    private var selectedLayerId: String? = project.layers.firstOrNull()?.id
    private var selectedLayerIds: Set<String> = emptySet()
    private var activeTab: StudioTab = StudioTab.TEXT
    private var lastNonEffectsTab: StudioTab = StudioTab.TEXT
    private var isFullscreen: Boolean = false

    private lateinit var layersDrawerController: LayersDrawerController
    private lateinit var optionExpandController: OptionExpandController
    private lateinit var bottomStripController: BottomStripController

    private var reselectingImageLayerId: String? = null
    private var pendingExportJson: String? = null
    private var pendingImportCallback: ((String) -> Unit)? = null
    private var pendingProjectImportCallback: ((ProjectState) -> Unit)? = null
    private var cachedBorderlessBgRes: Int? = null
    private var pendingStickerRefresh: (() -> Unit)? = null
    private var activeLayerQuickPopup: PopupWindow? = null
    private var lastFooterTabWidth: Int = -1

    private class PickSingleRasterImageContract : ActivityResultContract<Unit, Uri?>() {
        private val photoPicker = ActivityResultContracts.PickVisualMedia()
        override fun createIntent(context: Context, input: Unit): Intent {
            return if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)) {
                photoPicker.createIntent(
                    context,
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            } else {
                Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/jpeg"
                    putExtra(Intent.EXTRA_MIME_TYPES, MediaImportHelper.RASTER_MIME_TYPES)
                }
            }
        }
        override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
            if (resultCode != Activity.RESULT_OK || intent == null) return null
            return intent.data
        }
    }

    private class PickMultipleRasterImagesContract(maxItems: Int = 20) : ActivityResultContract<Unit, List<Uri>>() {
        private val photoPickerMulti = ActivityResultContracts.PickMultipleVisualMedia(maxItems)
        override fun createIntent(context: Context, input: Unit): Intent {
            return if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)) {
                photoPickerMulti.createIntent(
                    context,
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            } else {
                Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/jpeg"
                    putExtra(Intent.EXTRA_MIME_TYPES, MediaImportHelper.RASTER_MIME_TYPES)
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
            }
        }
        override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
            if (resultCode != Activity.RESULT_OK || intent == null) return emptyList()
            val out = LinkedHashSet<Uri>()
            intent.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { out.add(it) }
                }
            }
            intent.data?.let { out.add(it) }
            return out.toList()
        }
    }

    private class PickSvgFromGalleryContract : ActivityResultContract<Unit, Uri?>() {
        override fun createIntent(context: Context, input: Unit): Intent {
            return Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/svg+xml"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/svg+xml"))
            }
        }
        override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
            if (resultCode != Activity.RESULT_OK || intent == null) return null
            return intent.data
        }
    }
    private var pendingFontImportCallback: ((List<FontEntry>) -> Unit)? = null
    private var waitingForStorageGrant: Boolean = false
    private var recoveryPromptPending: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val autosaveExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val autosaveRunnable = Runnable {
        if (recoveryPromptPending) return@Runnable
        val snapshotProject = project
        val appCtx = applicationContext
        runCatching {
            autosaveExecutor.execute {
                val snapshotJson = runCatching { snapshotProject.toJson().toString() }.getOrNull() ?: return@execute
                AppStorageManager.writeAutoSaveSnapshot(appCtx, snapshotJson, forceHistory = false)
            }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private val requestLegacyStoragePermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            AppStorageManager.invalidateRootDirCache()
            val appCtx = applicationContext
            RenderCacheManager.ioExecutor.execute {
                AppStorageManager.ensureAllFolders(appCtx)
                AppStorageManager.migrateLegacyFilesIfNeeded(appCtx)
                RenderCacheManager.postMain {
                    if (isDestroyed || isFinishing) return@postMain
                    if (::bottomStripController.isInitialized) {
                        bottomStripController.invalidateThemesCache()
                    }
                    if (activeTab == StudioTab.THEMES && !optionExpandController.isOpen()) {
                        renderBottomOptionsStrip()
                    }
                }
            }
        }

    private val importProjectLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val cb = pendingProjectImportCallback
            pendingProjectImportCallback = null
            if (uri != null) {
                val appCtx = applicationContext
                RenderCacheManager.ioExecutor.execute {
                    val result = runCatching {
                        val rawBytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: throw IllegalStateException("Empty file")
                        val fallbackName = MediaImportHelper.resolveUriDisplayName(appCtx, uri)
                        AppStorageManager.importProjectFromBytes(appCtx, rawBytes, fallbackName)
                    }
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        result.onSuccess { imported ->
                            if (::bottomStripController.isInitialized) {
                                bottomStripController.invalidateThemesCache()
                            }
                            if (cb != null) {
                                cb(imported)
                            } else {
                                optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
                                history.push(project)
                                project = imported
                                selectedLayerId = imported.layers.lastOrNull()?.id
                                syncUi()
                            }
                            Toast.makeText(this, "Imported project: ${imported.name}", Toast.LENGTH_SHORT).show()
                        }.onFailure {
                            Toast.makeText(this, "Invalid .tz / project file", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }

    private fun openImportProjectPicker(onImported: (ProjectState) -> Unit) {
        pendingProjectImportCallback = onImported
        importProjectLauncher.launch(arrayOf("*/*"))
    }

    private val exportJsonLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            val payload = pendingExportJson
            pendingExportJson = null
            if (uri != null && payload != null) {
                RenderCacheManager.ioExecutor.execute {
                    val res = runCatching {
                        contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.toByteArray(Charsets.UTF_8))
                        }
                    }
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        res.onSuccess {
                            Toast.makeText(this, "Exported JSON", Toast.LENGTH_SHORT).show()
                        }.onFailure {
                            Toast.makeText(this, "Failed to export JSON", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }

    private val importJsonLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val cb = pendingImportCallback
            pendingImportCallback = null
            if (uri != null && cb != null) {
                RenderCacheManager.ioExecutor.execute {
                    val res = runCatching {
                        contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    }
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        res.onSuccess { text ->
                            if (!text.isNullOrBlank()) {
                                cb(text)
                            } else {
                                Toast.makeText(this, "Selected file is empty", Toast.LENGTH_SHORT).show()
                            }
                        }.onFailure {
                            Toast.makeText(this, "Failed to read JSON file", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }

    private fun requestExportJson(suggestedName: String, content: String) {
        pendingExportJson = content
        exportJsonLauncher.launch(suggestedName)
    }

    private fun requestImportJson(onLoaded: (String) -> Unit) {
        pendingImportCallback = onLoaded
        importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
    }

    private val importCustomFontsLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            val cb = pendingFontImportCallback
            pendingFontImportCallback = null
            if (uris.isNullOrEmpty()) {
                cb?.invoke(emptyList())
                return@registerForActivityResult
            }
            val appCtx = applicationContext
            RenderCacheManager.ioExecutor.execute {
                val imported = AppStorageManager.importCustomFontUris(appCtx, uris)
                RenderCacheManager.postMain {
                    if (isDestroyed || isFinishing) return@postMain
                    if (imported.isNotEmpty()) {
                        Toast.makeText(
                            this,
                            if (imported.size == 1) "Imported font: ${imported.first().displayName}"
                            else "Imported ${imported.size} fonts to My Fonts",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(
                            this,
                            "Select valid .ttf, .otf, or .ttc font files",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    cb?.invoke(imported)
                }
            }
        }

    private fun requestImportCustomFonts(onImported: (List<FontEntry>) -> Unit) {
        pendingFontImportCallback = onImported
        importCustomFontsLauncher.launch(
            arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream", "*/*")
        )
    }

    private val pickLayerImageLauncher = registerForActivityResult(PickSingleRasterImageContract()) { uri ->
        val reselectId = reselectingImageLayerId
        reselectingImageLayerId = null
        if (uri != null) {
            if (reselectId != null) {
                RenderCacheManager.ioExecutor.execute {
                    val localPath = MediaImportHelper.copyUriToLocalCache(applicationContext, uri, "layer_img")
                    val dims = localPath?.let { MediaImportHelper.readBitmapDimensions(it) }
                    mainHandler.post {
                        if (isDestroyed || isFinishing) return@post
                        if (localPath == null || dims == null) {
                            Toast.makeText(this, "Please select a PNG/JPG raster image", Toast.LENGTH_SHORT).show()
                            return@post
                        }
                        val maxSide = 520f
                        val scale = min(
                            maxSide / dims.first.coerceAtLeast(1),
                            maxSide / dims.second.coerceAtLeast(1)
                        ).coerceAtMost(1f)
                        val w = (dims.first * scale).coerceAtLeast(120f)
                        val h = (dims.second * scale).coerceAtLeast(120f)
                        mutateProject(pushToHistory = true) { p ->
                            p.copy(layers = p.layers.map { l ->
                                if (l is ImageLayer && l.id == reselectId) {
                                    l.copy(uriString = localPath, width = w, height = h)
                                } else l
                            })
                        }
                    }
                }
            } else {
                importMultipleLayerImages(listOf(uri))
            }
        }
    }

    private val pickMultipleLayerImagesLauncher =
        registerForActivityResult(PickMultipleRasterImagesContract()) { uris ->
            reselectingImageLayerId = null
            if (uris.isNotEmpty()) {
                importMultipleLayerImages(uris)
            }
        }

    private val importSvgGalleryLauncher =
        registerForActivityResult(PickSvgFromGalleryContract()) { uri ->
            if (uri != null) {
                handleImportedSvgUri(uri)
            }
        }

    private val importSvgFilesLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                handleImportedSvgUri(uri)
            }
        }

    private fun handleImportedSvgUri(uri: Uri) {
        val ab = project.activeArtboard()
        val cx = ab.x + ab.width / 2f
        val cy = ab.y + ab.height / 2f
        val maxDim = (min(ab.width, ab.height) * 0.45f).coerceIn(140f, 520f)
        val appCtx = applicationContext
        RenderCacheManager.ioExecutor.execute {
            val result = runCatching {
                val maxBytes = 5 * 1024 * 1024
                val bytes = appCtx.contentResolver.openInputStream(uri)?.use { stream ->
                    val buf = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val read = stream.read(chunk)
                        if (read <= 0) break
                        total += read
                        if (total > maxBytes) throw IllegalStateException("SVG file too large (>5 MB)")
                        buf.write(chunk, 0, read)
                    }
                    buf.toByteArray()
                } ?: throw IllegalStateException("Unable to read SVG file")
                val raw = String(bytes, Charsets.UTF_8)
                val parsed = SvgVectorCodec.parseSvgToResult(raw, cx, cy, maxDim)
                if (parsed.layers.isEmpty()) throw IllegalStateException("Selected file is not a valid SVG vector")
                parsed
            }
            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                result.onSuccess { parsed ->
                    applyImportedSvgResult(parsed)
                }.onFailure { err ->
                    Toast.makeText(
                        this,
                        err.message?.takeIf { it.isNotBlank() } ?: "Selected file is not a valid SVG vector",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun importSvgMarkupToCanvas(rawSvg: String, errorMsg: String = "Invalid or empty SVG markup") {
        val ab = project.activeArtboard()
        val cx = ab.x + ab.width / 2f
        val cy = ab.y + ab.height / 2f
        val maxDim = (min(ab.width, ab.height) * 0.45f).coerceIn(140f, 520f)
        RenderCacheManager.ioExecutor.execute {
            val parsed = runCatching {
                SvgVectorCodec.parseSvgToResult(rawSvg, cx, cy, maxDim)
            }.getOrDefault(SvgVectorCodec.ParsedSvgResult(emptyList()))
            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                if (parsed.layers.isEmpty()) {
                    Toast.makeText(this, errorMsg, Toast.LENGTH_SHORT).show()
                    return@post
                }
                applyImportedSvgResult(parsed)
            }
        }
    }

    private fun applyImportedSvgResult(parsed: SvgVectorCodec.ParsedSvgResult) {
        val layers = parsed.layers
        if (layers.isEmpty()) return
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        mutateProject(pushToHistory = true) { p ->
            p.copy(
                layers = p.layers + layers,
                layerGroups = p.layerGroups + parsed.groups
            )
        }
        binding.canvasStage.activeEnteredGroupId = null
        if (isTabVisibleInFooter(StudioTab.SHAPES, AppSettingsStore.get(this))) {
            activeTab = StudioTab.SHAPES
            lastNonEffectsTab = StudioTab.SHAPES
        }
        if (layers.size == 1) {
            selectedLayerIds = emptySet()
            if (::layersDrawerController.isInitialized) {
                layersDrawerController.setExternalSelection(emptySet())
            }
            selectLayer(layers.first().id)
            Toast.makeText(this, "Imported editable SVG shape", Toast.LENGTH_SHORT).show()
        } else {
            val ids = layers.mapTo(LinkedHashSet()) { it.id }
            setMultiSelection(ids, updateDrawer = true)
            Toast.makeText(this, "Imported ${layers.size} editable SVG shapes", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openPasteSvgDialog() {
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        SvgInputDialogs.showPasteSvgDialog(this) { code ->
            importSvgMarkupToCanvas(code, "Invalid or empty SVG markup")
        }
    }

    private fun openLayoutPresetsDialog() {
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        LayoutPresetDialog.show(
            context = this,
            onAddFrames = { specs ->
                if (specs.isEmpty()) return@show
                mutateProject(pushToHistory = true) { p ->
                    var next = p
                    for (spec in specs) {
                        next = next.addingArtboard(spec.width, spec.height, name = spec.name)
                    }
                    next
                }
                binding.canvasStage.fitToScreen()
                if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
                    optionExpandController.refreshActiveTool()
                }
                val msg = if (specs.size > 1) {
                    "Added ${specs.size} layout frames"
                } else {
                    "Added frame: ${specs.first().name}"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            },
            onResizeCurrentArtboard = { spec ->
                val ab = project.activeArtboard()
                mutateProject(pushToHistory = true) { p ->
                    p.resizingArtboard(ab.id, spec.width, spec.height).withActiveArtboardUpdated { cur ->
                        cur.copy(name = spec.name)
                    }
                }
                binding.canvasStage.fitToScreen()
                if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
                    optionExpandController.refreshActiveTool()
                }
                Toast.makeText(this, "Resized artboard to ${spec.width}×${spec.height}", Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun importMultipleLayerImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val total = uris.size
        val activeAb = project.activeArtboard()
        val canvasW = activeAb.width.toFloat()
        val canvasH = activeAb.height.toFloat()
        val abX = activeAb.x
        val abY = activeAb.y
        if (total > 3) {
            Toast.makeText(this, "Importing $total images...", Toast.LENGTH_SHORT).show()
        }
        val appCtx = applicationContext
        RenderCacheManager.ioExecutor.execute {
            val newLayers = ArrayList<ImageLayer>(total)
            for ((idx, uri) in uris.withIndex()) {
                val localPath = MediaImportHelper.copyUriToLocalCache(appCtx, uri, "layer_img") ?: continue
                val dims = MediaImportHelper.readBitmapDimensions(localPath)
                val maxSide = 520f
                val scale = min(
                    maxSide / dims.first.coerceAtLeast(1),
                    maxSide / dims.second.coerceAtLeast(1)
                ).coerceAtMost(1f)
                val w = (dims.first * scale).coerceAtLeast(120f)
                val h = (dims.second * scale).coerceAtLeast(120f)

                val posX: Float
                val posY: Float
                if (total == 1) {
                    posX = abX + canvasW / 2f
                    posY = abY + canvasH / 2f
                } else {
                    val col = (idx % 5) - 2
                    val row = ((idx / 5) % 5) - 2
                    posX = abX + (canvasW / 2f + col * 28f).coerceIn(w / 4f, (canvasW - w / 4f).coerceAtLeast(w / 4f))
                    posY = abY + (canvasH / 2f + row * 28f).coerceIn(h / 4f, (canvasH - h / 4f).coerceAtLeast(h / 4f))
                }

                val displayName = MediaImportHelper.resolveUriDisplayName(appCtx, uri)
                    ?: if (total == 1) "Image" else "Image ${idx + 1}"

                newLayers.add(
                    ImageLayer(
                        id = "img_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                        name = displayName,
                        x = posX,
                        y = posY,
                        width = w,
                        height = h,
                        uriString = localPath
                    )
                )
            }

            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                if (newLayers.isEmpty()) {
                    Toast.makeText(this, "Failed to load selected images", Toast.LENGTH_SHORT).show()
                    return@post
                }
                if (::optionExpandController.isInitialized &&
                    optionExpandController.isOpen() &&
                    !optionExpandController.isCommittingTool
                ) {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                }
                mutateProject(pushToHistory = true) { p ->
                    p.copy(layers = p.layers + newLayers)
                }
                selectLayer(newLayers.last().id)
                if (newLayers.size > 1) {
                    Toast.makeText(this, "Added ${newLayers.size} images", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private val pickCustomStickersLauncher =
        registerForActivityResult(PickMultipleRasterImagesContract()) { uris ->
            val refresh = pendingStickerRefresh
            pendingStickerRefresh = null
            if (uris.isNotEmpty()) {
                val appCtx = applicationContext
                RenderCacheManager.ioExecutor.execute {
                    val imported = runCatching {
                        StickerRepository.importStickerUris(appCtx, uris)
                    }.getOrDefault(emptyList())
                    mainHandler.post {
                        if (isDestroyed || isFinishing) return@post
                        if (imported.isNotEmpty()) {
                            Toast.makeText(
                                this@MainActivity,
                                if (imported.size == 1) "Sticker added" else "${imported.size} stickers added",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        refresh?.invoke()
                    }
                }
            } else {
                refresh?.invoke()
            }
        }

    private val pickBgImageLauncher = registerForActivityResult(PickSingleRasterImageContract()) { uri ->
        if (uri != null) {
            RenderCacheManager.ioExecutor.execute {
                val localPath = MediaImportHelper.copyUriToLocalCache(applicationContext, uri, "bg_img")
                val dims = localPath?.let { MediaImportHelper.readBitmapDimensions(it) }
                mainHandler.post {
                    if (isDestroyed || isFinishing) return@post
                    if (localPath != null && dims != null) {
                        applyBackgroundImageToArtboardWithDims(localPath, dims)
                    } else {
                        Toast.makeText(this, "Please select a PNG/JPG raster image", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private val pickBgPresetImageLauncher =
        registerForActivityResult(PickMultipleRasterImagesContract()) { uris ->
            if (uris.isEmpty()) return@registerForActivityResult
            val appCtx = applicationContext
            RenderCacheManager.ioExecutor.execute {
                val imported = ArrayList<Triple<String, String, String>>(uris.size)
                for (uri in uris) {
                    if (MediaImportHelper.isSvgUri(appCtx, uri)) continue
                    val seq = MediaImportHelper.nextSequenceId()
                    val savedPath = MediaImportHelper.copyUriToLocalDir(appCtx, uri, "bg_presets", "preset")

                    if (savedPath != null) {
                        val presetId = "bg_img_${System.currentTimeMillis()}_${seq}"
                        val presetName = MediaImportHelper.resolveUriDisplayName(appCtx, uri) ?: "Custom Image"
                        imported.add(Triple(presetId, presetName, savedPath))
                    }
                }

                mainHandler.post {
                    if (isDestroyed || isFinishing) return@post
                    var lastSavedPath: String? = null
                    for ((presetId, presetName, savedPath) in imported) {
                        lastSavedPath = savedPath
                        JsonPresetCodec.saveBgPreset(
                            this,
                            SavedBackgroundPreset(
                                id = presetId,
                                name = presetName,
                                type = BackgroundType.IMAGE,
                                imageUri = savedPath,
                                isCustom = true
                            )
                        )
                    }

                    if (lastSavedPath != null) {
                        if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_presets") {
                            applyProjectLive(
                                project.withActiveArtboardUpdated { ab ->
                                    ab.copy(
                                        background = ab.background.copy(
                                            type = BackgroundType.IMAGE,
                                            imageUri = lastSavedPath
                                        )
                                    )
                                }
                            )
                            optionExpandController.refreshActiveTool()
                        } else {
                            mutateProject(pushToHistory = true) { p ->
                                p.withActiveArtboardUpdated { ab ->
                                    ab.copy(
                                        background = ab.background.copy(
                                            type = BackgroundType.IMAGE,
                                            imageUri = lastSavedPath
                                        )
                                    )
                                }
                            }
                        }
                        val msg = if (imported.size > 1) "${imported.size} background presets added" else "Background preset added"
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Failed to load image", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

    private val quotesLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val quote = res.data?.getStringExtra(QuotesActivity.EXTRA_QUOTE) ?: return@registerForActivityResult
            val selText = getSelectedLayer() as? TextLayer
            if (selText != null) {
                mutateProject(pushToHistory = true) { p ->
                    val updated = selText.copy(text = quote)
                    val (nw, nh) = PixelLabRenderer.measureTextBounds(updated, this)
                    p.copy(layers = p.layers.map { if (it.id == selText.id) updated.copy(width = nw, height = nh) else it })
                }
            } else {
                val ab = project.activeArtboard()
                val tl = TextLayer(
                    id = "txt_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                    name = quote.take(18),
                    x = ab.x + ab.width / 2f,
                    y = ab.y + ab.height / 2f,
                    text = quote,
                    fontSize = 68f
                )
                val (nw, nh) = PixelLabRenderer.measureTextBounds(tl, this)
                addLayer(tl.copy(width = nw, height = nh))
            }
        }
    }

    private var pendingCameraFile: File? = null
    private var pendingCameraForBg: Boolean = false

    private val takePictureLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = pendingCameraFile
        val forBg = pendingCameraForBg
        pendingCameraFile = null
        if (success && file != null && file.exists() && file.length() > 0L) {
            RenderCacheManager.ioExecutor.execute {
                val path = MediaImportHelper.normalizeCapturedCameraImage(file)
                val dims = MediaImportHelper.readBitmapDimensions(path)
                mainHandler.post {
                    if (isDestroyed || isFinishing) return@post
                    if (forBg) {
                        applyBackgroundImageToArtboardWithDims(path, dims)
                    } else {
                        val ab = project.activeArtboard()
                        val maxSide = 520f
                        val scale = min(maxSide / dims.first.coerceAtLeast(1), maxSide / dims.second.coerceAtLeast(1)).coerceAtMost(1f)
                        addLayer(
                            ImageLayer(
                                id = "cam_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                                name = "Camera Photo",
                                x = ab.x + ab.width / 2f,
                                y = ab.y + ab.height / 2f,
                                width = (dims.first * scale).coerceAtLeast(120f),
                                height = (dims.second * scale).coerceAtLeast(120f),
                                uriString = path
                            )
                        )
                    }
                }
            }
        }
    }

    private val pickTextureLauncher = registerForActivityResult(PickSingleRasterImageContract()) { uri ->
        if (uri != null) {
            val targetId = selectedLayerId
            RenderCacheManager.ioExecutor.execute {
                val localPath = MediaImportHelper.copyUriToLocalCache(applicationContext, uri, "tex_img") ?: return@execute
                mainHandler.post {
                    if (isDestroyed || isFinishing) return@post
                    mutateProject(pushToHistory = true) { p ->
                        p.copy(layers = p.layers.map { l ->
                            when {
                                l is TextLayer && l.id == targetId -> l.copy(textureUri = localPath)
                                l is ShapeLayer && l.id == targetId -> l.copy(textureUri = localPath)
                                else -> l
                            }
                        })
                    }
                }
            }
        }
    }

    private fun launchCamera(forBackground: Boolean) {
        runCatching {
            val dir = File(filesDir, "media").apply { mkdirs() }
            val file = File(dir, "cam_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.jpg")
            pendingCameraFile = file
            pendingCameraForBg = forBackground
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
            takePictureLauncher.launch(uri)
        }.onFailure {
            Toast.makeText(this, "Camera unavailable", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestHighRefreshRate() {
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        } ?: return
        val supported = display.supportedModes
        val active = display.mode
        val bestMode = supported
            .filter { it.physicalWidth == active.physicalWidth && it.physicalHeight == active.physicalHeight }
            .maxByOrNull { it.refreshRate }
        if (bestMode != null && bestMode.modeId != active.modeId) {
            window.attributes = window.attributes.apply {
                preferredDisplayModeId = bestMode.modeId
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.statusBarColor = Color.BLACK
            window.navigationBarColor = Color.BLACK
        }
        requestHighRefreshRate()
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupWindowInsets()

        AppStorageManager.JsonBridge.requestSystemImportJson = { cb -> requestImportJson(cb) }
        AppStorageManager.JsonBridge.requestSystemExportJson = { name, json -> requestExportJson(name, json) }
        AppStorageManager.FontBridge.requestSystemImportFonts = { cb -> requestImportCustomFonts(cb) }
        AppStorageManager.ensureAllFolders(this)
        AppStorageManager.migrateLegacyFilesIfNeeded(this)

        val launchHasShare = savedInstanceState == null && isIncomingShareIntent(intent)
        val recoveryCandidate = if (savedInstanceState == null && !launchHasShare) loadRecoverableAutoSaveCandidate() else null
        if (recoveryCandidate != null) {
            recoveryPromptPending = true
        }
        val initSettings = AppSettingsStore.get(this)
        project = createDefaultPresetProject().let {
            it.copy(
                grid = it.grid.copy(
                    snap = initSettings.snapEnabled,
                    artboardSnap = initSettings.artboardSnapEnabled
                )
            )
        }
        selectedLayerId = project.layers.firstOrNull()?.id
        if (savedInstanceState != null) {
            savedInstanceState.getString(STATE_ACTIVE_TAB)?.let { tabName ->
                runCatching { StudioTab.valueOf(tabName) }.getOrNull()?.let { activeTab = it }
            }
            val savedSel = savedInstanceState.getString(STATE_SELECTED_LAYER_ID)
            if (savedSel != null && project.layers.any { it.id == savedSel }) {
                selectedLayerId = savedSel
            }
        }

        layersDrawerController = LayersDrawerController(
            context = this,
            binding = binding,
            getProject = { project },
            getSelectedId = { selectedLayerId },
            onSelectLayer = { id ->
                if (optionExpandController.isOpen()) {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                }
                binding.canvasStage.activeEnteredGroupId =
                    project.layers.firstOrNull { it.id == id }?.groupId
                selectedLayerIds = emptySet()
                selectLayer(id)
            },
            onMutateProject = { transform -> mutateProject(pushToHistory = true, transform = transform) },
            onUpdateProjectLive = { updated -> applyProjectLive(updated) },
            onPushHistory = { snapshot ->
                history.push(snapshot)
                syncHistoryButtons()
            },
            onMultiSelectChanged = { ids ->
                setMultiSelection(ids, updateDrawer = false)
            },
            onLaunchShapeBuilder = { layers ->
                if (layers.size >= 2) {
                    setMultiSelection(layers.mapTo(LinkedHashSet()) { it.id }, updateDrawer = false)
                    optionExpandController.openTool("shape_builder", "Shape Builder")
                }
            },
            onSelectLayerGroup = { groupId ->
                if (optionExpandController.isOpen()) {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                }
                val gMap = project.groupMap()
                val ids = project.collectLayerIdsInGroup(groupId).filterTo(LinkedHashSet()) { lid ->
                    val l = project.layers.firstOrNull { it.id == lid }
                    l != null && !project.isLayerEffectivelyHidden(l, gMap) && !project.isLayerEffectivelyLocked(l, gMap)
                }
                binding.canvasStage.activeEnteredGroupId = null
                if (ids.size >= 2) {
                    setMultiSelection(ids, updateDrawer = false)
                } else if (ids.size == 1) {
                    selectedLayerIds = emptySet()
                    selectLayer(ids.first())
                } else {
                    Toast.makeText(this, "Folder has no unlocked visible layers", Toast.LENGTH_SHORT).show()
                }
            },
            onEnterLayerGroup = { gid ->
                binding.canvasStage.activeEnteredGroupId = gid
            },
            getSelectedGroupLayerIds = { selectedLayerIds }
        ).also { controller ->
            controller.onDrawerVisibilityChanged = { syncLayersButtonUi() }
            controller.setMarkToSelectEnabled(AppSettingsStore.get(this).markToSelectEnabled)
        }

        optionExpandController = OptionExpandController(
            context = this,
            binding = binding,
            canvasStage = binding.canvasStage,
            getProject = { project },
            getSelectedLayer = { getSelectedLayer() },
            pushHistory = { snapshot ->
                history.push(snapshot)
                syncHistoryButtons()
            },
            updateProjectLive = { updated -> applyProjectLive(updated) },
            updateSelectedLayerLive = { updatedLayer ->
                applyProjectLive(
                    project.copy(layers = project.layers.map { if (it.id == updatedLayer.id) updatedLayer else it })
                )
            },
            addLayer = { layer -> addLayer(layer) },
            onPickBgImage = { pickBgImageLauncher.launch(Unit) },
            onPickBgPresetImage = { pickBgPresetImageLauncher.launch(Unit) },
            onPickTextureImage = { pickTextureLauncher.launch(Unit) },
            onRequestImportJson = { cb -> requestImportJson(cb) },
            onRequestExportJson = { name, json -> requestExportJson(name, json) },
            onToolClosed = { renderBottomOptionsStrip() },
            onRestoreSelection = { prevSelId ->
                selectedLayerId = prevSelId
                syncUi()
            },
            addLayerKeepSelection = { layer ->
                mutateProject(pushToHistory = true) { p -> p.copy(layers = p.layers + layer) }
            },
            getSelectedLayerIds = { selectedLayerIds },
            onSelectLayerIds = { ids -> setMultiSelection(ids, updateDrawer = true) },
            onOpenAddArtboardDialog = { openAddArtboardDialog() }
        )
        optionExpandController.onFloatingToolVisibilityChanged = {
            syncFloatingGridBar()
        }
        optionExpandController.onCutoutHistoryChanged = {
            syncHistoryButtons()
        }
        optionExpandController.onToolOpened = {
            dismissLayerQuickContextPopup()
        }

        bottomStripController = BottomStripController(
            context = this,
            binding = binding,
            optionExpandController = optionExpandController,
            callbacks = object : BottomStripCallbacks {
                override fun isUiAlive(): Boolean = !isDestroyed && !isFinishing
                override fun getActiveTab(): StudioTab = activeTab
                override fun getProject(): ProjectState = project
                override fun getSelectedLayer(): CanvasLayer? = this@MainActivity.getSelectedLayer()
                override fun getSelectedLayerIds(): Set<String> = selectedLayerIds
                override fun onSelectLayerIds(ids: Set<String>) = this@MainActivity.setMultiSelection(ids, updateDrawer = true)
                override fun selectLayer(id: String?) = this@MainActivity.selectLayer(id)
                override fun setActiveTab(tab: StudioTab) { activeTab = tab }
                override fun pushHistory(snapshot: ProjectState) { history.push(snapshot) }
                override fun setProjectAndSync(project: ProjectState, selectedId: String?) {
                    this@MainActivity.project = project
                    this@MainActivity.selectedLayerId = selectedId
                    this@MainActivity.selectedLayerIds = emptySet()
                    if (::layersDrawerController.isInitialized) {
                        layersDrawerController.setExternalSelection(emptySet())
                    }
                    syncUi()
                }
                override fun mutateProject(pushToHistory: Boolean, transform: (ProjectState) -> ProjectState) {
                    this@MainActivity.mutateProject(pushToHistory, transform)
                }
                override fun addLayer(layer: CanvasLayer) = this@MainActivity.addLayer(layer)
                override fun duplicateSelectedLayer() {
                    if (selectedLayerIds.size >= 2) {
                        this@MainActivity.duplicateMultiSelectedLayers()
                    } else {
                        this@MainActivity.duplicateSelectedLayer()
                    }
                }
                override fun bringSelectedToFront() {
                    if (selectedLayerIds.size >= 2) {
                        val ids = selectedLayerIds
                        this@MainActivity.mutateProject(pushToHistory = true) { p ->
                            val unselected = p.layers.filterNot { it.id in ids }
                            val selected = p.layers.filter { it.id in ids }
                            p.copy(layers = unselected + selected)
                        }
                    } else {
                        this@MainActivity.bringSelectedToFront()
                    }
                }
                override fun sendSelectedToBack() {
                    if (selectedLayerIds.size >= 2) {
                        val ids = selectedLayerIds
                        this@MainActivity.mutateProject(pushToHistory = true) { p ->
                            val selected = p.layers.filter { it.id in ids }
                            val unselected = p.layers.filterNot { it.id in ids }
                            p.copy(layers = selected + unselected)
                        }
                    } else {
                        this@MainActivity.sendSelectedToBack()
                    }
                }
                override fun deleteSelectedLayer() {
                    if (selectedLayerIds.size >= 2) {
                        this@MainActivity.deleteMultiSelectedLayers()
                    } else {
                        this@MainActivity.deleteSelectedLayer()
                    }
                }
                override fun rasterizeSelectedLayer() = this@MainActivity.rasterizeSelectedLayer()
                override fun openTextEditorFor(layer: TextLayer) = this@MainActivity.openTextEditorFor(layer)
                override fun addNewText(initial: String) = this@MainActivity.addNewText(initial)
                override fun openQuotesActivity() = quotesLauncher.launch(Intent(this@MainActivity, QuotesActivity::class.java))
                override fun openStickersDialog() = this@MainActivity.openStickersDialog()
                override fun openShapeCreator() = this@MainActivity.openShapeCreator()
                override fun startNewBezier() = this@MainActivity.startNewBezier()
                override fun openAdvanceImageSize() = this@MainActivity.openAdvanceImageSize()
                override fun openImportProjectPicker(onImported: (ProjectState) -> Unit) =
                    this@MainActivity.openImportProjectPicker(onImported)
                override fun launchReselectImage(layerId: String) {
                    reselectingImageLayerId = layerId
                    pickLayerImageLauncher.launch(Unit)
                }
                override fun launchPickMultipleImages() {
                    reselectingImageLayerId = null
                    pickMultipleLayerImagesLauncher.launch(Unit)
                }
                override fun launchPickBgImage() = pickBgImageLauncher.launch(Unit)
                override fun launchCameraForBg() = launchCamera(forBackground = true)
                override fun openAddArtboardDialog() = this@MainActivity.openAddArtboardDialog()
                override fun launchImportSvgFromGallery() {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                    importSvgGalleryLauncher.launch(Unit)
                }
                override fun launchImportSvgFromFiles() {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                    importSvgFilesLauncher.launch(
                        arrayOf("image/svg+xml", "text/xml", "application/xml", "text/plain", "*/*")
                    )
                }
                override fun openPasteSvgDialog() = this@MainActivity.openPasteSvgDialog()
                override fun openLayoutPresetsDialog() = this@MainActivity.openLayoutPresetsDialog()
                override fun toggleLockSelectedLayer() = this@MainActivity.toggleLockSelectedLayer()
                override fun toggleHideSelectedLayer() = this@MainActivity.toggleHideSelectedLayer()
                override fun deleteSelectedArtboard() = this@MainActivity.deleteSelectedArtboard()
                override fun toggleStylesPopup() = this@MainActivity.toggleStylesPopup()
                override fun hideStylesPopup() = this@MainActivity.hideStylesPopup()
                override fun syncUi() = this@MainActivity.syncUi()
                override fun mergeMultiSelectedLayers() = this@MainActivity.mergeMultiSelectedLayers()
                override fun convertSelectedTextToShapes() = this@MainActivity.convertSelectedTextToShapes()
            }
        )

        setupCanvasStage()
        setupTopBar()
        setupFloatingGridBar()
        setupStylesPopup()
        setupTabs()

        applyAppSettings(AppSettingsStore.get(this))
        applyAppTheme()
        syncUi()

        if (recoveryCandidate != null) {
            showStartupRecoveryDialog(recoveryCandidate)
        } else {
            promptStoragePermissionIfNeeded()
        }
        if (launchHasShare) {
            handleIncomingShareIntent(intent)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    activeLayerQuickPopup?.isShowing == true -> dismissLayerQuickContextPopup()
                    binding.stylesPopup.visibility == View.VISIBLE -> hideStylesPopup()
                    isFullscreen -> setFullscreen(false)
                    ::layersDrawerController.isInitialized && layersDrawerController.isDrawerOpen() ->
                        layersDrawerController.closeDrawer()
                    ::optionExpandController.isInitialized && optionExpandController.isOpen() ->
                        optionExpandController.cancelCurrentTool()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })

        val appCtx = applicationContext
        runCatching {
            RenderCacheManager.ioExecutor.execute {
                runCatching { AssetRepository.loadFonts(appCtx) }
                runCatching {
                    val presets = AssetRepository.loadPresets(appCtx)
                    for (preset in presets) {
                        val uri = preset.thumbUri ?: continue
                        if (AppStorageManager.getCachedPresetThumb(uri) == null) {
                            PixelLabRenderer.loadBitmap(appCtx, uri)?.let {
                                AppStorageManager.putCachedPresetThumb(uri, it)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun createDefaultPresetProject(): ProjectState {
        return runCatching {
            AssetRepository.loadDefaultPreset(this)
        }.getOrNull() ?: createInitialProject()
    }

    private fun createInitialProject(): ProjectState {
        val defaultText = TextLayer(
            id = "txt_default",
            name = "New Text",
            x = 640f,
            y = 640f,
            text = "New Text",
            fontSize = 112f
        )
        val (w, h) = PixelLabRenderer.measureTextBounds(defaultText)
        return ProjectState(
            id = "proj_default",
            name = "Untitled Design",
            width = 1280,
            height = 1280,
            layers = listOf(defaultText.copy(width = w, height = h))
        )
    }

    private fun setupCanvasStage() {
        binding.canvasStage.project = project
        binding.canvasStage.selectedLayerId = selectedLayerId
        binding.canvasStage.selectedLayerIds = selectedLayerIds
        binding.canvasStage.grid = project.grid
        binding.canvasStage.isDarkTheme = ThemeManager.isDark(this)

        binding.canvasStage.onViewportOrGridChanged = {
            syncGridOverlayState()
        }
        binding.canvasStage.onActiveSnapGuidesChanged = { gx, gy ->
            binding.gridOverlayView.setActiveSnapGuides(gx, gy)
        }
        binding.canvasStage.onGridChanged = { g ->
            project = project.copy(grid = g)
            binding.canvasStage.project = project
            syncFloatingGridBar()
            syncGridOverlayState()
            saveAutoSave()
        }
        binding.canvasStage.onGuideSelected = { _, _, _ ->
            syncFloatingGridBar()
        }

        binding.canvasStage.onEnteredGroupChanged = { _ ->
            if (::layersDrawerController.isInitialized) {
                layersDrawerController.refresh()
            }
        }
        binding.canvasStage.onLayerSelected = { id ->
            hideStylesPopup()
            if ((id != null && optionExpandController.isOpen() && binding.canvasStage.toolMode == CanvasStageView.StageToolMode.NORMAL) ||
                (id == null && optionExpandController.isLayerBoundNormalToolOpen())
            ) {
                optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
            }
            val wasSameSingle = (id != null && selectedLayerId == id && selectedLayerIds.isEmpty())
            if (id == null) {
                dismissLayerQuickContextPopup()
                binding.canvasStage.activeEnteredGroupId = null
                selectedLayerIds = emptySet()
                selectedLayerId = null
                layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
                syncUi()
            } else {
                selectedLayerIds = emptySet()
                layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
                if (!wasSameSingle) {
                    selectLayer(id)
                    if (binding.layersDrawer.visibility == View.VISIBLE) {
                        binding.layersRecycler.post {
                            if (!isDestroyed && !isFinishing && ::layersDrawerController.isInitialized) {
                                layersDrawerController.scrollToSelectedLayer(smooth = true)
                            }
                        }
                    }
                } else {
                    binding.canvasStage.selectedLayerId = id
                    binding.canvasStage.selectedLayerIds = emptySet()
                    binding.canvasStage.invalidate()
                }
            }
        }
        binding.canvasStage.onMultiLayerSelected = { ids ->
            hideStylesPopup()
            if ((ids.isNotEmpty() && optionExpandController.isOpen() && binding.canvasStage.toolMode == CanvasStageView.StageToolMode.NORMAL) ||
                (ids.isEmpty() && optionExpandController.isLayerBoundNormalToolOpen())
            ) {
                optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
            }
            if (ids == selectedLayerIds && !(ids.isEmpty() && selectedLayerId != null)) {
                binding.canvasStage.invalidate()
            } else {
                setMultiSelection(ids, updateDrawer = true)
                if (ids.isEmpty()) {
                    dismissLayerQuickContextPopup()
                } else if (binding.layersDrawer.visibility == View.VISIBLE) {
                    binding.layersRecycler.post {
                        if (!isDestroyed && !isFinishing && ::layersDrawerController.isInitialized) {
                            layersDrawerController.scrollToSelectedLayer(smooth = true)
                        }
                    }
                }
            }
        }
        binding.canvasStage.onMultiLayersMoved = { moves ->
            project = project.copy(
                layers = project.layers.map { l ->
                    val pos = moves[l.id]
                    if (pos != null) l.copyBase(x = pos.first, y = pos.second) else l
                }
            )
            binding.canvasStage.project = project
        }
        binding.canvasStage.onMultiLayersTransformed = { updatedLayers ->
            project = project.copy(layers = updatedLayers)
            binding.canvasStage.project = project
        }
        binding.canvasStage.onArtboardSelected = { abId ->
            dismissLayerQuickContextPopup()
            hideStylesPopup()
            project = project.selectingArtboard(abId)
            syncUi()
            if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
                optionExpandController.refreshActiveTool()
            }
        }
        binding.canvasStage.onArtboardMoved = { abId, nx, ny, containedIds ->
            project = project.movingArtboard(
                artboardId = abId,
                newX = nx,
                newY = ny,
                moveContainedLayers = true,
                precomputedContainedIds = containedIds
            )
            binding.canvasStage.project = project
        }
        binding.canvasStage.onArtboardBoundsChanged = { abId, nx, ny, nw, nh ->
            project = project.resizingArtboardBounds(abId, nx, ny, nw, nh)
            binding.canvasStage.project = project
        }
        binding.canvasStage.onBeforeTransform = {
            dismissLayerQuickContextPopup()
            hideStylesPopup()
            if (::optionExpandController.isInitialized &&
                optionExpandController.isOpen() &&
                binding.canvasStage.toolMode == CanvasStageView.StageToolMode.NORMAL
            ) {
                optionExpandController.flushPendingSnapshotBeforeExternalTransform()
            }
            history.push(project)
            syncHistoryButtons()
        }
        binding.canvasStage.onLayerTransform = { updatedLayer ->
            project = project.copy(
                layers = project.layers.map { if (it.id == updatedLayer.id) updatedLayer else it }
            )
            binding.canvasStage.project = project
        }
        binding.canvasStage.onTransformEnd = {
            saveAutoSave()
            layersDrawerController.refresh()
            if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
                optionExpandController.refreshActiveTool()
            }
        }
        binding.canvasStage.onDoubleTapText = { textLayer ->
            dismissLayerQuickContextPopup()
            hideStylesPopup()
            openTextEditorFor(textLayer)
        }
        binding.canvasStage.onLayerLongPressContextMenu = { _, _ ->
            hideStylesPopup()
            binding.canvasStage.post { showLayerQuickContextPopup() }
        }
        binding.canvasStage.onZoomChanged = { pct, _ ->
            dismissLayerQuickContextPopup()
            binding.zoomIndicatorPill.text = "$pct%"
        }
        binding.btnZoomOut.setOnClickListener {
            hideStylesPopup()
            binding.canvasStage.zoomOut()
        }
        binding.zoomIndicatorPill.setOnClickListener {
            hideStylesPopup()
            binding.canvasStage.resetZoomToFit()
        }
        binding.btnZoomIn.setOnClickListener {
            hideStylesPopup()
            binding.canvasStage.zoomIn()
        }
    }

    private fun setupTopBar() {
        binding.btnSave.setOnClickListener { anchor ->
            hideStylesPopup()
            val items = buildList {
                add(CompactDropdown.ActionItem("1", getString(R.string.save_project)))
                add(CompactDropdown.ActionItem("2", getString(R.string.save_image)))
                if (project.effectiveArtboards().size > 1) {
                    add(CompactDropdown.ActionItem("5", "Export All Artboards (Images)"))
                    add(CompactDropdown.ActionItem("6", "Export All as ZIP"))
                }
            }
            CompactDropdown.showActionMenu(
                context = this,
                anchor = anchor,
                items = items,
                align = CompactDropdown.PopupAlign.END
            ) { item, _ ->
                when (item.id) {
                    "1" -> Dialogs.showSaveProjectDialog(this, project) { name ->
                        project = project.copy(name = name)
                        bottomStripController.invalidateThemesCache()
                        if (activeTab == StudioTab.THEMES && !optionExpandController.isOpen()) {
                            renderBottomOptionsStrip()
                        }
                    }
                    "2" -> Dialogs.showExportDialog(this, project, initialExportScope = 0) { adv ->
                        project = project.copy(advanceSize = adv)
                    }
                    "5" -> Dialogs.showExportDialog(this, project, initialExportScope = 1) { adv ->
                        project = project.copy(advanceSize = adv)
                    }
                    "6" -> Dialogs.showExportDialog(this, project, initialExportScope = 2) { adv ->
                        project = project.copy(advanceSize = adv)
                    }
                }
            }
        }

        syncHandToolUi()
        binding.btnHandTool.setOnClickListener {
            hideStylesPopup()
            val next = !binding.canvasStage.zoomModeEnabled
            binding.canvasStage.zoomModeEnabled = next
            syncHandToolUi()
        }

        binding.btnMore.setOnClickListener { anchor ->
            hideStylesPopup()
            val items = listOf(
                CompactDropdown.ActionItem("10", "Settings"),
                CompactDropdown.ActionItem("theme", "Dark Mode", isSwitch = true, isChecked = ThemeManager.isDark(this)),
                CompactDropdown.ActionItem("1", "Image Size"),
                CompactDropdown.ActionItem("2", "Advance Image Size"),
                CompactDropdown.ActionItem("3", "Grid & Snap"),
                CompactDropdown.ActionItem("5", getString(R.string.save_project)),
                CompactDropdown.ActionItem("6", getString(R.string.my_projects)),
                CompactDropdown.ActionItem("11", getString(R.string.auto_save_history)),
                CompactDropdown.ActionItem("7", "Fullscreen"),
                CompactDropdown.ActionItem("8", "Reset Canvas")
            )
            CompactDropdown.showActionMenu(
                context = this,
                anchor = anchor,
                items = items,
                align = CompactDropdown.PopupAlign.END
            ) { item, nextChecked ->
                when (item.id) {
                    "10" -> openSettingsDialog()
                    "theme" -> {
                        ThemeManager.setDark(this, nextChecked)
                        bottomStripController.invalidateThemesCache()
                        applyAppTheme()
                    }
                    "1" -> {
                        val ab = project.activeArtboard()
                        Dialogs.showImageSizeDialog(this, ab.width, ab.height) { nw, nh ->
                            mutateProject(pushToHistory = true) { p ->
                                p.resizingArtboard(p.activeArtboard().id, nw, nh)
                            }
                            binding.canvasStage.fitToScreen()
                        }
                    }
                    "2" -> openAdvanceImageSize()
                    "3" -> openGridSnapSettings()
                    "5" -> Dialogs.showSaveProjectDialog(this, project) { name ->
                        project = project.copy(name = name)
                        bottomStripController.invalidateThemesCache()
                        if (activeTab == StudioTab.THEMES && !optionExpandController.isOpen()) {
                            renderBottomOptionsStrip()
                        }
                    }
                    "6" -> openProjectsManagerDialog()
                    "11" -> openAutoSaveHistoryDialog()
                    "7" -> setFullscreen(true)
                    "8" -> {
                        Dialogs.showConfirmDialog(
                            context = this,
                            title = "Confirmation :",
                            message = "Are you sure you want to reset the canvas? All unsaved edits will be lost."
                        ) {
                            optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
                            val resetSettings = AppSettingsStore.get(this)
                            val defaultProj = createDefaultPresetProject().let {
                                it.copy(
                                    grid = it.grid.copy(
                                        snap = resetSettings.snapEnabled,
                                        artboardSnap = resetSettings.artboardSnapEnabled
                                    )
                                )
                            }
                            mutateProject(pushToHistory = true) { defaultProj }
                            selectedLayerId = project.layers.firstOrNull()?.id
                            selectedLayerIds = emptySet()
                            layersDrawerController.setExternalSelection(emptySet())
                            activeTab = StudioTab.TEXT
                            binding.canvasStage.zoomModeEnabled = false
                            binding.canvasStage.gridEditMode = false
                            syncHandToolUi()
                            binding.canvasStage.resetZoom()
                            binding.canvasStage.grid = project.grid
                            binding.layersDrawer.visibility = View.GONE
                            syncLayersButtonUi()
                            syncUi()
                            saveAutoSave(immediate = true)
                        }
                    }
                }
            }
        }

        binding.btnUndo.setOnClickListener {
            hideStylesPopup()
            if (optionExpandController.activeToolId == "img_cutout" && binding.canvasStage.canUndoCutout()) {
                if (binding.canvasStage.undoCutoutStep()) {
                    syncHistoryButtons()
                    return@setOnClickListener
                }
            }
            if (optionExpandController.activeToolId == "shape_builder" && binding.canvasStage.canUndoShapeBuilder()) {
                if (binding.canvasStage.undoShapeBuilder()) {
                    optionExpandController.refreshActiveTool()
                    syncHistoryButtons()
                    return@setOnClickListener
                }
            }
            optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
            val prev = history.undo(project)
            if (prev != null) {
                project = prev
                if (project.layers.none { it.id == selectedLayerId }) {
                    selectedLayerId = project.layers.lastOrNull()?.id
                }
                val validIds = project.layers.mapTo(HashSet()) { it.id }
                selectedLayerIds = selectedLayerIds.filterTo(LinkedHashSet()) { it in validIds }
                syncUi()
                saveAutoSave()
            } else {
                Toast.makeText(this, "Nothing to undo", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnRedo.setOnClickListener {
            hideStylesPopup()
            if (optionExpandController.activeToolId == "img_cutout" && binding.canvasStage.canRedoCutout()) {
                if (binding.canvasStage.redoCutoutStep()) {
                    syncHistoryButtons()
                    return@setOnClickListener
                }
            }
            optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
            val next = history.redo(project)
            if (next != null) {
                project = next
                if (project.layers.none { it.id == selectedLayerId }) {
                    selectedLayerId = project.layers.lastOrNull()?.id
                }
                val validIds = project.layers.mapTo(HashSet()) { it.id }
                selectedLayerIds = selectedLayerIds.filterTo(LinkedHashSet()) { it in validIds }
                syncUi()
                saveAutoSave()
            } else {
                Toast.makeText(this, "Nothing to redo", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnGrid.setOnClickListener {
            hideStylesPopup()
            val nextGrid = project.grid.copy(enabled = !project.grid.enabled)
            project = project.copy(grid = nextGrid)
            binding.canvasStage.project = project
            binding.canvasStage.grid = nextGrid
            if (!nextGrid.enabled) {
                binding.canvasStage.gridEditMode = false
            }
            syncFloatingGridBar()
            saveAutoSave()
        }

        binding.btnExitFullscreen.setOnClickListener {
            setFullscreen(false)
        }

        binding.btnLayers.setOnClickListener {
            dismissLayerQuickContextPopup()
            hideStylesPopup()
            layersDrawerController.toggleDrawer()
        }
    }

    private fun setupStylesPopup() {
        binding.btnPopupBrowse.setOnClickListener {
            hideStylesPopup()
            Dialogs.showStylesDialog(
                context = this,
                project = project,
                onApplySavedStyle = { savedStyle ->
                    applySavedTextStyle(savedStyle)
                },
                onApplyAssetStyle = { assetStyle ->
                    applyTemplateTextLayer(assetStyle.template)
                },
                onRequestImportStyles = { onImported ->
                    Dialogs.showImportJsonSourceDialog(
                        context = this,
                        title = "Import Text Styles JSON",
                        folderType = AppStorageManager.JsonFolderType.TEXT_STYLES
                    ) { raw ->
                        runCatching {
                            val imported = JsonPresetCodec.importStylesJson(raw)
                            if (imported.isEmpty()) {
                                Toast.makeText(this, "No valid styles found in JSON", Toast.LENGTH_SHORT).show()
                            } else {
                                onImported(imported)
                            }
                        }.onFailure {
                            Toast.makeText(this, "Invalid styles JSON file", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onRequestExportStyles = { toExport ->
                    val json = JsonPresetCodec.exportStylesJson(toExport)
                    Dialogs.showExportJsonConfirmDialog(
                        context = this,
                        title = "Export Text Styles JSON",
                        defaultFileNameBase = "tz_text_styles",
                        folderType = AppStorageManager.JsonFolderType.TEXT_STYLES,
                        jsonContent = json
                    )
                }
            )
        }

        binding.btnPopupSave.setOnClickListener {
            hideStylesPopup()
            val sel = getSelectedLayer() as? TextLayer ?: return@setOnClickListener
            Dialogs.showConfirmDialog(
                context = this,
                title = "Confirmation :",
                message = "Save the current text as a new style ?"
            ) {
                val style = SavedTextStyle.fromTextLayer(sel)
                JsonPresetCodec.appendMyStyle(this, style)
                Toast.makeText(this, "Saved to My Styles!", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun toggleStylesPopup() {
        if (binding.stylesPopup.visibility == View.VISIBLE) {
            hideStylesPopup()
        } else {
            binding.stylesPopup.animate().cancel()
            binding.stylesPopup.clearAnimation()
            binding.stylesPopup.visibility = View.VISIBLE
            binding.stylesPopup.alpha = 0f
            binding.stylesPopup.translationY = dp(8).toFloat()
            binding.stylesPopup.scaleX = 0.94f
            binding.stylesPopup.scaleY = 0.94f
            binding.stylesPopup.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(170L)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
                .withLayer()
                .start()
        }
    }

    private fun hideStylesPopup() {
        activeLayerQuickPopup?.dismiss()
        activeLayerQuickPopup = null
        if (binding.stylesPopup.visibility == View.VISIBLE) {
            binding.stylesPopup.animate().cancel()
            binding.stylesPopup.clearAnimation()
            binding.stylesPopup.animate()
                .alpha(0f)
                .translationY(dp(6).toFloat())
                .scaleX(0.95f)
                .scaleY(0.95f)
                .setDuration(115L)
                .withLayer()
                .withEndAction {
                    if (isDestroyed || isFinishing) return@withEndAction
                    binding.stylesPopup.visibility = View.GONE
                    binding.stylesPopup.alpha = 1f
                    binding.stylesPopup.translationY = 0f
                    binding.stylesPopup.scaleX = 1f
                    binding.stylesPopup.scaleY = 1f
                }
                .start()
        }
    }

    private fun applySavedTextStyle(s: SavedTextStyle) {
        val sel = getSelectedLayer() as? TextLayer ?: return
        mutateProject(pushToHistory = true) { p ->
            val applied = s.applyTo(sel)
            val (nw, nh) = PixelLabRenderer.measureTextBounds(applied, this)
            p.copy(layers = p.layers.map { if (it.id == sel.id) applied.copy(width = nw, height = nh) else it })
        }
    }

    private fun applyTemplateTextLayer(template: TextLayer) {
        val sel = getSelectedLayer() as? TextLayer ?: return
        mutateProject(pushToHistory = true) { p ->
            val applied = sel.copy(
                fontName = template.fontName,
                bold = template.bold,
                italic = template.italic,
                underline = template.underline,
                strikethrough = template.strikethrough,
                letterSpacing = template.letterSpacing,
                fillType = template.fillType,
                colorEnabled = template.colorEnabled,
                color = template.color,
                gradient = template.gradient,
                textureUri = template.textureUri,
                stroke = template.stroke,
                shadow = template.shadow,
                innerShadow = template.innerShadow,
                emboss = template.emboss,
                background = template.background,
                threeD = template.threeD,
                threeDShadow = template.threeDShadow,
                reflection = template.reflection
            )
            val (nw, nh) = PixelLabRenderer.measureTextBounds(applied, this)
            p.copy(layers = p.layers.map { if (it.id == sel.id) applied.copy(width = nw, height = nh) else it })
        }
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val sysBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            if (!isFullscreen) {
                binding.statusBarSpacer.visibility = if (sysBars.top > 0) View.VISIBLE else View.GONE
                binding.statusBarSpacer.updateLayoutParams { height = sysBars.top }
                binding.navBarSpacer.visibility = if (sysBars.bottom > 0) View.VISIBLE else View.GONE
                binding.navBarSpacer.updateLayoutParams { height = sysBars.bottom }
            }
            binding.root.setPadding(sysBars.left, 0, sysBars.right, 0)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun setFullscreen(full: Boolean) {
        isFullscreen = full
        binding.topBar.visibility = if (full) View.GONE else View.VISIBLE
        binding.bottomDockContainer.visibility = if (full) View.GONE else View.VISIBLE
        binding.bottomControls.visibility = if (full) View.GONE else View.VISIBLE
        binding.statusBarSpacer.visibility = if (full) View.GONE else View.VISIBLE
        binding.navBarSpacer.visibility = if (full) View.GONE else View.VISIBLE
        binding.zoomControlPill.visibility = if (full) View.GONE else View.VISIBLE
        binding.btnLayers.visibility = if (full) View.GONE else View.VISIBLE
        binding.historyHudPill.visibility = if (full) View.GONE else View.VISIBLE
        binding.canvasToolsHudPill.visibility = if (full) View.GONE else View.VISIBLE
        binding.btnExitFullscreen.visibility = if (full) View.VISIBLE else View.GONE
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (full) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            hideStylesPopup()
            optionExpandController.closePanel(immediate = true)
            binding.layersDrawer.visibility = View.GONE
        } else {
            binding.bottomDockContainer.visibility = View.VISIBLE
            binding.bottomControls.visibility = View.VISIBLE
            binding.bottomControls.translationY = 0f
            binding.bottomControls.alpha = 1f
            applyMainToolsLayout()
            controller.show(WindowInsetsCompat.Type.systemBars())
            ViewCompat.requestApplyInsets(binding.root)
        }
        syncLayersButtonUi()
        syncFloatingGridBar()
    }

    private fun duplicateSelectedLayer() {
        val sel = getSelectedLayer() ?: return
        val clone = LayerCopyHelper.duplicateAsUnlocked(
            source = sel,
            newId = "copy_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
            offsetX = 40f,
            offsetY = 40f
        )
        addLayer(clone)
    }

    private fun bringSelectedToFront() {
        val selId = selectedLayerId ?: return
        mutateProject(pushToHistory = true) { p ->
            val target = p.layers.firstOrNull { it.id == selId } ?: return@mutateProject p
            p.copy(layers = p.layers.filterNot { it.id == selId } + target)
        }
    }

    private fun sendSelectedToBack() {
        val selId = selectedLayerId ?: return
        mutateProject(pushToHistory = true) { p ->
            val target = p.layers.firstOrNull { it.id == selId } ?: return@mutateProject p
            p.copy(layers = listOf(target) + p.layers.filterNot { it.id == selId })
        }
    }

    private fun deleteSelectedLayer() {
        val sel = getSelectedLayer() ?: return
        if (AppSettingsStore.get(this).confirmBeforeDeleteLayer) {
            Dialogs.showConfirmDialog(
                context = this,
                title = "Delete Layer",
                message = "Are you sure you want to delete \"${sel.name.ifBlank { "this layer" }}\"?"
            ) {
                performDeleteLayer(sel.id)
            }
        } else {
            performDeleteLayer(sel.id)
        }
    }

    private fun performDeleteLayer(selId: String) {
        mutateProject(pushToHistory = true) { p ->
            MultiSelectAndArtboardMath.pruneEmptyFolders(
                p.copy(layers = p.layers.filterNot { it.id == selId })
            )
        }
        selectedLayerIds = selectedLayerIds - selId
        selectedLayerId = null
        syncUi()
    }

    private fun duplicateMultiSelectedLayers() {
        val gMap = project.groupMap()
        val targets = project.layers.filter {
            it.id in selectedLayerIds && !project.isLayerEffectivelyLocked(it, gMap)
        }
        if (targets.isEmpty()) {
            duplicateSelectedLayer()
            return
        }
        val baseTs = System.currentTimeMillis()
        val copies = targets.mapIndexed { idx, src ->
            LayerCopyHelper.duplicateAsUnlocked(
                source = src,
                newId = "copy_${baseTs}_${idx}_${MediaImportHelper.nextSequenceId()}",
                offsetX = 40f,
                offsetY = 40f
            )
        }
        mutateProject(pushToHistory = true) { p ->
            p.copy(layers = p.layers + copies)
        }
        val newIds = copies.mapTo(LinkedHashSet()) { it.id }
        if (newIds.size >= 2) {
            setMultiSelection(newIds, updateDrawer = true)
        } else if (newIds.size == 1) {
            selectedLayerIds = emptySet()
            selectLayer(newIds.first())
        }
    }

    private fun deleteMultiSelectedLayers() {
        val targetIds = selectedLayerIds.toHashSet()
        if (targetIds.isEmpty()) {
            deleteSelectedLayer()
            return
        }
        val runDelete = {
            mutateProject(pushToHistory = true) { p ->
                MultiSelectAndArtboardMath.pruneEmptyFolders(
                    p.copy(layers = p.layers.filterNot { it.id in targetIds })
                )
            }
            selectedLayerIds = emptySet()
            selectedLayerId = null
            if (::layersDrawerController.isInitialized) {
                layersDrawerController.setExternalSelection(emptySet())
            }
            syncUi()
        }
        if (AppSettingsStore.get(this).confirmBeforeDeleteLayer) {
            Dialogs.showConfirmDialog(
                context = this,
                title = "Delete Layers",
                message = "Are you sure you want to delete ${targetIds.size} selected layers?"
            ) { runDelete() }
        } else {
            runDelete()
        }
    }

    private fun mergeMultiSelectedLayers() {
        val mergeIds = LinkedHashSet(selectedLayerIds)
        if (mergeIds.size < 2) {
            Toast.makeText(this, "Select 2 or more layers to merge", Toast.LENGTH_SHORT).show()
            return
        }
        val curProject = project
        val selectedLayers = curProject.layers.filter { it.id in mergeIds }
        if (selectedLayers.size < 2) return
        val ab = curProject.activeArtboard()
        val tempProject = curProject.copy(layers = selectedLayers)
        val appCtx = applicationContext
        RenderCacheManager.renderExecutor.execute {
            val mergeFile = try {
                val mergedBmp = PixelLabRenderer.exportArtboardToBitmap(
                    appCtx,
                    tempProject,
                    ab,
                    ab.width,
                    ab.height,
                    includeBackground = false
                )
                val outFile = File(appCtx.filesDir, "media/merged_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.png").apply {
                    parentFile?.mkdirs()
                }
                try {
                    FileOutputStream(outFile).use { out ->
                        mergedBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                } finally {
                    if (!mergedBmp.isRecycled) mergedBmp.recycle()
                }
                outFile
            } catch (_: OutOfMemoryError) {
                PixelLabRenderer.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                null
            } catch (_: Throwable) {
                null
            }

            RenderCacheManager.postMain {
                if (isDestroyed || isFinishing) return@postMain
                if (mergeFile == null) {
                    Toast.makeText(this, "Failed to merge layers", Toast.LENGTH_SHORT).show()
                    return@postMain
                }
                val mergedLayer = ImageLayer(
                    id = "merged_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                    name = "Merged Layer",
                    x = ab.x + ab.width / 2f,
                    y = ab.y + ab.height / 2f,
                    width = ab.width.toFloat(),
                    height = ab.height.toFloat(),
                    uriString = mergeFile.absolutePath
                )
                mutateProject(pushToHistory = true) { p ->
                    val topIdx = p.layers.indexOfLast { it.id in mergeIds }
                    val beforeCount = if (topIdx >= 0) {
                        p.layers.subList(0, topIdx + 1).count { it.id !in mergeIds }
                    } else {
                        p.layers.count { it.id !in mergeIds }
                    }
                    val remaining = p.layers.filterNot { it.id in mergeIds }.toMutableList()
                    remaining.add(beforeCount.coerceIn(0, remaining.size), mergedLayer)
                    MultiSelectAndArtboardMath.pruneEmptyFolders(p.copy(layers = remaining))
                }
                selectedLayerIds = emptySet()
                if (::layersDrawerController.isInitialized) {
                    layersDrawerController.setExternalSelection(emptySet())
                }
                selectLayer(mergedLayer.id)
                Toast.makeText(this, "Merged ${selectedLayers.size} layers", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun toggleLockSelectedLayer() {
        val sel = getSelectedLayer() ?: return
        dismissLayerQuickContextPopup()
        val willLock = !sel.locked
        mutateProject(pushToHistory = true) { p ->
            p.copy(layers = p.layers.map {
                if (it.id == sel.id) it.copyBase(locked = willLock) else it
            })
        }
        if (willLock && selectedLayerId == sel.id) {
            selectedLayerId = null
            syncUi()
        }
        Toast.makeText(this, if (willLock) "Layer locked" else "Layer unlocked", Toast.LENGTH_SHORT).show()
    }

    private fun toggleHideSelectedLayer() {
        val sel = getSelectedLayer() ?: return
        dismissLayerQuickContextPopup()
        val willHide = !sel.hidden
        mutateProject(pushToHistory = true) { p ->
            p.copy(layers = p.layers.map {
                if (it.id == sel.id) it.copyBase(hidden = willHide) else it
            })
        }
        if (willHide && selectedLayerId == sel.id) {
            selectedLayerId = null
            syncUi()
        }
        Toast.makeText(this, if (willHide) "Layer hidden" else "Layer visible", Toast.LENGTH_SHORT).show()
    }

    private fun deleteSelectedArtboard() {
        val artboards = project.effectiveArtboards()
        if (artboards.size <= 1) {
            Toast.makeText(this, "Cannot delete the last remaining artboard", Toast.LENGTH_SHORT).show()
            return
        }
        val activeAb = project.activeArtboard()
        dismissLayerQuickContextPopup()
        mutateProject(pushToHistory = true) { p -> p.deletingArtboard(activeAb.id) }
        if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
            optionExpandController.refreshActiveTool()
        }
    }

    private fun dismissLayerQuickContextPopup() {
        activeLayerQuickPopup?.dismiss()
        activeLayerQuickPopup = null
    }

    private fun showLayerQuickContextPopup() {
        if (isDestroyed || isFinishing || isFullscreen) return
        dismissLayerQuickContextPopup()
        if (binding.canvasStage.toolMode != CanvasStageView.StageToolMode.NORMAL) return
        if (optionExpandController.isOpen()) return
        if (binding.layersDrawer.visibility == View.VISIBLE) return

        val viewBounds = binding.canvasStage.computeSelectionViewBoundsRect() ?: return

        val isMulti = selectedLayerIds.size >= 2
        val singleSel = getSelectedLayer()
        if (!isMulti && singleSel == null) return

        val dark = ThemeManager.isDark(this)
        val borderlessRes = getBorderlessBgRes()

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ThemeManager.floatingBarDrawable(this@MainActivity, dark, radiusDp = 12)
            elevation = dp(10).toFloat()
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }

        val btnCopy = ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(36))
            if (borderlessRes != 0) setBackgroundResource(borderlessRes)
            setImageResource(R.drawable.ic_copy)
            setColorFilter(ThemeManager.textPrimary(dark))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Copy"
        }

        val divider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(20)).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            setBackgroundColor(ThemeManager.dividerColor(dark))
        }

        val btnDelete = ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(36))
            if (borderlessRes != 0) setBackgroundResource(borderlessRes)
            setImageResource(R.drawable.ic_delete)
            setColorFilter(ThemeManager.dangerColor(dark))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Delete"
        }

        card.addView(btnCopy)
        card.addView(divider)
        card.addView(btnDelete)

        card.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popW = card.measuredWidth.coerceAtLeast(dp(96))
        val popH = card.measuredHeight.coerceAtLeast(dp(44))

        val popup = PopupWindow(card, popW, popH, false).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = false
            elevation = dp(10).toFloat()
            setOnDismissListener {
                if (activeLayerQuickPopup === this) activeLayerQuickPopup = null
            }
        }
        activeLayerQuickPopup = popup

        btnCopy.setOnClickListener {
            popup.dismiss()
            if (selectedLayerIds.size >= 2) {
                duplicateMultiSelectedLayers()
            } else {
                duplicateSelectedLayer()
            }
        }
        btnDelete.setOnClickListener {
            popup.dismiss()
            if (selectedLayerIds.size >= 2) {
                deleteMultiSelectedLayers()
            } else {
                deleteSelectedLayer()
            }
        }

        val stageLoc = IntArray(2)
        binding.canvasStage.getLocationInWindow(stageLoc)
        val rootW = (binding.root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels).toFloat()
        val rootH = (binding.root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels).toFloat()
        val margin = dp(10).toFloat()
        val minTop = (stageLoc[1] + dp(8)).toFloat()
        val elemBounds = MultiSelectAndArtboardMath.BoundsRect(
            left = stageLoc[0] + viewBounds.left,
            top = stageLoc[1] + viewBounds.top - (minTop - margin),
            right = stageLoc[0] + viewBounds.right,
            bottom = stageLoc[1] + viewBounds.bottom - (minTop - margin)
        )
        val rawOffset = MultiSelectAndArtboardMath.computeAboveElementPopupPosition(
            elementBounds = elemBounds,
            popupWidth = popW.toFloat(),
            popupHeight = popH.toFloat(),
            viewportWidth = rootW,
            viewportHeight = (rootH - (minTop - margin)).coerceAtLeast(popH.toFloat() + margin * 2f),
            gapPx = dp(8).toFloat(),
            edgeMarginPx = margin
        )
        val popX = rawOffset.x.roundToInt()
        val popY = (rawOffset.y + (minTop - margin)).roundToInt()
        if (isDestroyed || isFinishing || !binding.canvasStage.isAttachedToWindow) return
        popup.showAtLocation(binding.canvasStage, Gravity.NO_GRAVITY, popX, popY)
    }

    private fun setupTabs() {
        binding.tabThemes.setOnClickListener { switchTab(StudioTab.THEMES) }
        binding.tabText.setOnClickListener { switchTab(StudioTab.TEXT) }
        binding.tabImage.setOnClickListener { switchTab(StudioTab.IMAGE) }
        binding.tabShapes.setOnClickListener { switchTab(StudioTab.SHAPES) }
        binding.tabBg.setOnClickListener { switchTab(StudioTab.BG) }
        binding.tabEffects.setOnClickListener { switchTab(StudioTab.EFFECTS) }

        binding.tabsBarScroll.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val newWidth = right - left
            if (newWidth > 0 && newWidth != lastFooterTabWidth) {
                lastFooterTabWidth = newWidth
                binding.tabsBarScroll.post {
                    if (!isDestroyed && !isFinishing) rebuildFooterTabs()
                }
            }
        }
        rebuildFooterTabs()
    }

    private fun footerTabForToolId(toolId: String): Pair<StudioTab, View>? = when (toolId) {
        "footer_themes" -> StudioTab.THEMES to binding.tabThemes
        "footer_text" -> StudioTab.TEXT to binding.tabText
        "footer_image" -> StudioTab.IMAGE to binding.tabImage
        "footer_shapes" -> StudioTab.SHAPES to binding.tabShapes
        "footer_bg" -> StudioTab.BG to binding.tabBg
        "footer_effects" -> StudioTab.EFFECTS to binding.tabEffects
        else -> null
    }

    private fun rebuildFooterTabs(settings: AppSettingsData = AppSettingsStore.get(this)) {
        if (!::binding.isInitialized) return
        val entries = ToolsModifierStore.getTools(this, ToolArea.FOOTER)
        val orderedTabs = ArrayList<Triple<StudioTab, View, Boolean>>(entries.size)
        val seenIds = HashSet<String>(entries.size)
        for (entry in entries) {
            val pair = footerTabForToolId(entry.id) ?: continue
            seenIds.add(entry.id)
            val visible = isTabVisibleInFooter(pair.first, settings)
            orderedTabs.add(Triple(pair.first, pair.second, visible))
        }
        for (fallbackId in listOf(
            "footer_themes",
            "footer_text",
            "footer_image",
            "footer_shapes",
            "footer_bg",
            "footer_effects"
        )) {
            if (fallbackId !in seenIds) {
                footerTabForToolId(fallbackId)?.let { pair ->
                    orderedTabs.add(Triple(pair.first, pair.second, isTabVisibleInFooter(pair.first, settings)))
                }
            }
        }

        val visibleCount = orderedTabs.count { it.third }.coerceAtLeast(1)
        val slotsInViewport = visibleCount.coerceAtMost(5)
        val availW = binding.tabsBarScroll.width.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        val baseTabW = (availW / slotsInViewport).coerceAtLeast(dp(56))
        val remPx = availW % slotsInViewport

        binding.tabsBar.removeAllViews()
        var visibleIdx = 0
        for ((_, view, isVisible) in orderedTabs) {
            val w = if (isVisible) {
                val extra = if (visibleIdx < remPx) 1 else 0
                visibleIdx++
                baseTabW + extra
            } else {
                baseTabW
            }
            val lp = LinearLayout.LayoutParams(w, LinearLayout.LayoutParams.MATCH_PARENT)
            view.visibility = if (isVisible) View.VISIBLE else View.GONE
            binding.tabsBar.addView(view, lp)
        }
        syncTabHighlight()
    }

    private fun isTabVisibleInFooter(tab: StudioTab, settings: AppSettingsData): Boolean {
        val footerVisibility = ToolsModifierStore.getTools(this, ToolArea.FOOTER).associate { it.id to it.visible }
        return when (tab) {
            StudioTab.THEMES -> footerVisibility["footer_themes"] ?: settings.footerShowTemplates
            StudioTab.TEXT -> footerVisibility["footer_text"] ?: settings.footerShowText
            StudioTab.IMAGE -> footerVisibility["footer_image"] ?: settings.footerShowImage
            StudioTab.SHAPES -> footerVisibility["footer_shapes"] ?: settings.footerShowShapes
            StudioTab.BG -> footerVisibility["footer_bg"] ?: settings.footerShowBg
            StudioTab.EFFECTS -> settings.effectsEnabled && (footerVisibility["footer_effects"] ?: settings.footerShowEffectsTab)
        }
    }

    private fun fallbackVisibleFooterTab(settings: AppSettingsData, preferred: StudioTab? = null): StudioTab {
        if (preferred != null && preferred != StudioTab.EFFECTS && isTabVisibleInFooter(preferred, settings)) {
            return preferred
        }
        for (entry in ToolsModifierStore.getTools(this, ToolArea.FOOTER)) {
            val tab = footerTabForToolId(entry.id)?.first ?: continue
            if (isTabVisibleInFooter(tab, settings)) return tab
        }
        val order = listOf(StudioTab.TEXT, StudioTab.THEMES, StudioTab.IMAGE, StudioTab.SHAPES, StudioTab.BG)
        return order.firstOrNull { isTabVisibleInFooter(it, settings) } ?: StudioTab.TEXT
    }

    private fun switchTab(tab: StudioTab) {
        val settings = AppSettingsStore.get(this)
        val resolvedTab = if (tab == StudioTab.EFFECTS && !settings.effectsEnabled) {
            Toast.makeText(this, "Effects drawer is disabled in Settings", Toast.LENGTH_SHORT).show()
            return
        } else tab
        if (resolvedTab != StudioTab.EFFECTS) {
            lastNonEffectsTab = resolvedTab
        }
        activeTab = resolvedTab
        hideStylesPopup()
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        syncTabHighlight()
        renderBottomOptionsStrip()
    }

    private fun syncTabHighlight() {
        val dark = ThemeManager.isDark(this)
        val activeColor = ThemeManager.tabActiveColor(dark)
        val inactiveColor = ThemeManager.tabInactiveColor(dark)
        val items = listOf(
            Triple(StudioTab.THEMES, binding.ivTabThemes, binding.tvTabThemes),
            Triple(StudioTab.TEXT, binding.ivTabText, binding.tvTabText),
            Triple(StudioTab.IMAGE, binding.ivTabImage, binding.tvTabImage),
            Triple(StudioTab.SHAPES, binding.ivTabShapes, binding.tvTabShapes),
            Triple(StudioTab.BG, binding.ivTabBg, binding.tvTabBg),
            Triple(StudioTab.EFFECTS, binding.ivTabEffects, binding.tvTabEffects)
        )
        for ((tab, iv, tv) in items) {
            val selected = tab == activeTab
            val tint = if (selected) activeColor else inactiveColor
            iv.alpha = 1f
            tv.alpha = 1f
            iv.setColorFilter(tint)
            tv.setTextColor(tint)
            tv.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun getBorderlessBgRes(): Int {
        cachedBorderlessBgRes?.let { return it }
        val outVal = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outVal, true)
        return outVal.resourceId.also { cachedBorderlessBgRes = it }
    }

    private fun renderBottomOptionsStrip() {
        if (::bottomStripController.isInitialized) {
            bottomStripController.render()
        }
    }

    private fun openStickersDialog() {
        StickerDialog.show(
            context = this,
            onRequestAddStickers = { onAdded ->
                pendingStickerRefresh = onAdded
                pickCustomStickersLauncher.launch(Unit)
            },
            onStickerSelected = { file, label ->
                val path = file.absolutePath
                val dims = MediaImportHelper.readBitmapDimensions(path)
                val ab = project.activeArtboard()
                val maxSide = (min(ab.width, ab.height) * 0.42f).coerceIn(180f, 440f)
                val scale = min(
                    maxSide / dims.first.coerceAtLeast(1),
                    maxSide / dims.second.coerceAtLeast(1)
                ).coerceAtMost(1f)
                val w = (dims.first * scale).coerceAtLeast(72f)
                val h = (dims.second * scale).coerceAtLeast(72f)
                activeTab = StudioTab.IMAGE
                lastNonEffectsTab = StudioTab.IMAGE
                addLayer(
                    ImageLayer(
                        id = "sticker_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                        name = label.ifBlank { "Sticker" },
                        x = ab.x + ab.width / 2f,
                        y = ab.y + ab.height / 2f,
                        width = w,
                        height = h,
                        uriString = path
                    )
                )
            }
        )
    }

    private fun startNewBezier() {
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        val prevProject = project
        val prevSelectedId = selectedLayerId
        val ab = project.activeArtboard()
        val bz = BezierLayer(
            id = "bezier_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
            name = "Bezier Curve",
            x = ab.x + ab.width / 2f,
            y = ab.y + ab.height / 2f,
            width = ab.width * 0.7f,
            height = ab.height * 0.7f
        )
        selectedLayerId = bz.id
        applyProjectLive(project.copy(layers = project.layers + bz))
        syncUi()
        optionExpandController.openTool(
            toolId = "bezier_edit",
            title = "Bezier (Tap to add points)",
            snapshotOverride = prevProject,
            selectedIdOverride = prevSelectedId
        )
    }

    private fun openTextEditorFor(layer: TextLayer) {
        dismissLayerQuickContextPopup()
        Dialogs.showTextEditorDialog(this, layer.text) { newText ->
            mutateProject(pushToHistory = true) { p ->
                val updated = layer.copy(text = newText, name = newText.take(18))
                val (nw, nh) = PixelLabRenderer.measureTextBounds(updated, this)
                p.copy(layers = p.layers.map { if (it.id == layer.id) updated.copy(width = nw, height = nh) else it })
            }
        }
    }

    private fun openAdvanceImageSize() {
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        AdvanceDialogs.showAdvanceImageSizeDialog(this, project) { updated ->
            mutateProject(pushToHistory = true) {
                if (updated.artboards.isNotEmpty()) {
                    updated.resizingArtboard(updated.activeArtboard().id, updated.width, updated.height)
                } else {
                    updated
                }
            }
            binding.canvasStage.fitToScreen()
        }
    }

    private fun openGridSnapSettings() {
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        val curSettings = AppSettingsStore.get(this)
        AdvanceDialogs.showGridSnapSettingsDialog(
            context = this,
            initialGrid = project.grid,
            project = project,
            selectedGuideIsHorizontal = binding.canvasStage.selectedGuideIsHorizontal,
            selectedGuideIndex = binding.canvasStage.selectedGuideIndex,
            initialAdvancedGrid = curSettings.advancedGridTool,
            onAdvancedGridChange = { en ->
                binding.canvasStage.advancedGridTool = en
                syncGridOverlayState()
            },
            onLiveChange = { g ->
                binding.canvasStage.grid = g
                project = project.copy(grid = g)
                syncFloatingGridBar()
            },
            onConfirm = { g ->
                AppSettingsStore.update(this) {
                    it.copy(
                        snapEnabled = g.snap,
                        artboardSnapEnabled = g.artboardSnap,
                        advancedGridTool = binding.canvasStage.advancedGridTool
                    )
                }
                mutateProject(pushToHistory = true) { p -> p.copy(grid = g) }
                syncFloatingGridBar()
            }
        )
    }

    private fun setupFloatingGridBar() {
        binding.btnGridMagnet.setOnClickListener {
            val nextSnap = !project.grid.snap
            val next = project.grid.copy(snap = nextSnap)
            AppSettingsStore.update(this) { it.copy(snapEnabled = nextSnap) }
            project = project.copy(grid = next)
            binding.canvasStage.project = project
            binding.canvasStage.grid = next
            syncFloatingGridBar()
            saveAutoSave()
        }
        binding.btnGridEditToggle.setOnClickListener {
            binding.canvasStage.gridEditMode = !binding.canvasStage.gridEditMode
            syncFloatingGridBar()
        }
        binding.btnGridAddH.setOnClickListener {
            binding.canvasStage.addGuide(horizontal = true)
            syncFloatingGridBar()
        }
        binding.btnGridSubH.setOnClickListener {
            binding.canvasStage.removeGuide(horizontal = true)
            syncFloatingGridBar()
        }
        binding.btnGridClearH.setOnClickListener {
            binding.canvasStage.clearAxisGuides(horizontal = true)
            syncFloatingGridBar()
        }
        binding.btnGridAddV.setOnClickListener {
            binding.canvasStage.addGuide(horizontal = false)
            syncFloatingGridBar()
        }
        binding.btnGridSubV.setOnClickListener {
            binding.canvasStage.removeGuide(horizontal = false)
            syncFloatingGridBar()
        }
        binding.btnGridClearV.setOnClickListener {
            binding.canvasStage.clearAxisGuides(horizontal = false)
            syncFloatingGridBar()
        }
        binding.btnGridPos.setOnClickListener {
            showGuidePositionDialog()
        }
        binding.btnGridDelGuide.setOnClickListener {
            val res = binding.canvasStage.deleteSelectedGuide()
            if (res == null) {
                Toast.makeText(this, "Tap a guide line to select it first", Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnGridCount.setOnClickListener {
            showGuideCountDialog()
        }
        binding.btnGridSettings.setOnClickListener {
            openGridSnapSettings()
        }
        syncFloatingGridBar()
    }

    private fun syncFloatingGridBar() {
        val dark = ThemeManager.isDark(this)
        val gridOn = project.grid.enabled
        binding.btnGrid.alpha = 1f
        val borderlessRes = getBorderlessBgRes()
        if (borderlessRes != 0) {
            binding.btnGrid.setBackgroundResource(borderlessRes)
        }
        binding.btnGrid.setColorFilter(
            if (gridOn) ThemeManager.accentBlue(dark) else ThemeManager.textPrimary(dark)
        )
        val showBar = gridOn && !isFullscreen && (!optionExpandController.isOpen() || optionExpandController.activeToolId == "pick_shape")
        binding.floatingGridBar.visibility = if (showBar) View.VISIBLE else View.GONE
        if (!showBar) return

        binding.floatingGridBarCard.background = ThemeManager.floatingBarDrawable(this, dark, 14)
        binding.gridEditDivider.setBackgroundColor(ThemeManager.dividerColor(dark))

        val snapOn = project.grid.snap
        val editOn = binding.canvasStage.gridEditMode
        val accent = ThemeManager.accentPrimary(dark)
        val txtPri = ThemeManager.textPrimary(dark)
        val danger = ThemeManager.dangerColor(dark)

        binding.btnGridMagnet.background = if (snapOn) {
            ThemeManager.pillDrawable(this, dark, active = true, radiusDp = 8)
        } else null
        binding.btnGridMagnet.setColorFilter(if (snapOn) accent else txtPri)

        binding.btnGridEditToggle.background = if (editOn) {
            ThemeManager.pillDrawable(this, dark, active = true, radiusDp = 8)
        } else null
        binding.btnGridEditToggle.setColorFilter(if (editOn) accent else txtPri)

        binding.gridEditDivider.visibility = if (editOn) View.VISIBLE else View.GONE
        binding.gridEditControlsGroup.visibility = if (editOn) View.VISIBLE else View.GONE

        if (editOn) {
            fun boxBg() = ThemeManager.pillDrawable(this, dark, active = false, radiusDp = 8)
            val hasH = project.grid.hGuides.isNotEmpty()
            val hasV = project.grid.vGuides.isNotEmpty()

            binding.btnGridAddH.background = boxBg()
            binding.btnGridAddH.setTextColor(txtPri)
            binding.btnGridSubH.background = boxBg()
            binding.btnGridSubH.setTextColor(txtPri)
            binding.btnGridSubH.alpha = if (hasH) 1f else 0.45f
            binding.btnGridClearH.background = boxBg()
            binding.btnGridClearH.setTextColor(danger)
            binding.btnGridClearH.alpha = if (hasH) 1f else 0.45f

            binding.btnGridAddV.background = boxBg()
            binding.btnGridAddV.setTextColor(txtPri)
            binding.btnGridSubV.background = boxBg()
            binding.btnGridSubV.setTextColor(txtPri)
            binding.btnGridSubV.alpha = if (hasV) 1f else 0.45f
            binding.btnGridClearV.background = boxBg()
            binding.btnGridClearV.setTextColor(danger)
            binding.btnGridClearV.alpha = if (hasV) 1f else 0.45f

            binding.btnGridPos.background = boxBg()
            binding.btnGridPos.setTextColor(txtPri)
            binding.btnGridDelGuide.background = boxBg()
            binding.btnGridDelGuide.setColorFilter(danger)
            binding.btnGridDelGuide.alpha = if (binding.canvasStage.selectedGuideIndex >= 0) 1f else 0.45f
            binding.btnGridCount.background = boxBg()
            binding.btnGridCount.setTextColor(txtPri)
            binding.btnGridSettings.background = boxBg()
            binding.btnGridSettings.setColorFilter(txtPri)
        }
    }

    private fun showGuidePositionDialog() {
        val curPos = binding.canvasStage.getSelectedGuidePosition()
        if (curPos == null) {
            Toast.makeText(this, "Tap a guide line on canvas first", Toast.LENGTH_SHORT).show()
            return
        }
        val dark = ThemeManager.isDark(this)
        val initPct = (curPos * 100f).roundToInt().coerceIn(1, 99)
        var curPct = initPct
        var committed = false

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(8))
        }
        val tvVal = TextView(this).apply {
            val axis = if (binding.canvasStage.selectedGuideIsHorizontal) "Horizontal Guide" else "Vertical Guide"
            text = "$axis : $curPct%"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            setPadding(0, 0, 0, dp(8))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sb = SeekBar(this).apply {
            max = 98
            progress = curPct - 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            ThemeManager.applySeekBarTheme(this, dark)
        }
        fun applyPct(p: Int) {
            curPct = p.coerceIn(1, 99)
            val axis = if (binding.canvasStage.selectedGuideIsHorizontal) "Horizontal Guide" else "Vertical Guide"
            tvVal.text = "$axis : $curPct%"
            sb.progress = curPct - 1
            binding.canvasStage.setSelectedGuidePosition(curPct / 100f)
        }
        val btnMinus = TextView(this).apply {
            text = "−"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            gravity = Gravity.CENTER
            background = ThemeManager.circleButtonDrawable(this@MainActivity, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { applyPct(curPct - 1) }
        }
        val btnPlus = TextView(this).apply {
            text = "+"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            gravity = Gravity.CENTER
            background = ThemeManager.circleButtonDrawable(this@MainActivity, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { applyPct(curPct + 1) }
        }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) applyPct(p + 1)
            }
            override fun onStartTrackingTouch(s: SeekBar?) = Unit
            override fun onStopTrackingTouch(s: SeekBar?) = Unit
        })
        row.addView(btnMinus)
        row.addView(sb)
        row.addView(btnPlus)
        root.addView(tvVal)
        root.addView(row)

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = this,
            title = "Guide Position",
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                    binding.canvasStage.setSelectedGuidePosition(curPos)
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction("OK", ThemeManager.accentPrimary(dark)) { d ->
                    committed = true
                    d.dismiss()
                }
            )
        ) { body, _ ->
            root.setPadding(dp(2), dp(4), dp(2), dp(4))
            body.addView(root)
        }
        scaffold.dialog.setOnDismissListener {
            if (!committed) binding.canvasStage.setSelectedGuidePosition(curPos)
        }
        scaffold.dialog.show()
    }

    private fun showGuideCountDialog() {
        val dark = ThemeManager.isDark(this)
        val maxGuides = 500
        var hCount = project.grid.hGuides.size.coerceIn(0, maxGuides)
        var vCount = project.grid.vGuides.size.coerceIn(0, maxGuides)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(6))
        }

        fun makeStepper(label: String, initial: Int, onChange: (Int) -> Unit): Pair<LinearLayout, (Int) -> Unit> {
            var count = initial.coerceIn(0, maxGuides)
            var syncing = false
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(4), 0, dp(10))
            }
            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(6))
            }
            val tv = TextView(this).apply {
                text = label
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textPrimary(dark))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val etCount = EditText(this).apply {
                setText(count.toString())
                inputType = InputType.TYPE_CLASS_NUMBER
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textPrimary(dark))
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(dp(8), dp(2), dp(8), dp(2))
                background = ThemeManager.pillDrawable(this@MainActivity, dark, active = false, radiusDp = 8)
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(32)).apply {
                    marginEnd = dp(6)
                }
            }
            val sb = SeekBar(this).apply {
                max = maxGuides
                progress = count
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                ThemeManager.applySeekBarTheme(this, dark)
            }
            fun update(v: Int, syncText: Boolean = true) {
                count = v.coerceIn(0, maxGuides)
                syncing = true
                sb.progress = count
                if (syncText && etCount.text?.toString() != count.toString()) {
                    etCount.setText(count.toString())
                    etCount.setSelection(etCount.text.length)
                }
                syncing = false
                onChange(count)
            }
            val btnClearAxis = TextView(this).apply {
                text = "×"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.dangerColor(dark))
                gravity = Gravity.CENTER
                background = ThemeManager.pillDrawable(this@MainActivity, dark, active = false, radiusDp = 8)
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                setOnClickListener { update(0) }
            }
            topRow.addView(tv)
            topRow.addView(etCount)
            topRow.addView(btnClearAxis)

            etCount.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (syncing) return
                    val parsed = s?.toString()?.trim()?.toIntOrNull() ?: return
                    val clamped = parsed.coerceIn(0, maxGuides)
                    if (clamped != parsed) {
                        update(clamped, syncText = true)
                    } else {
                        update(clamped, syncText = false)
                    }
                }
            })

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val btnMinus = TextView(this).apply {
                text = "−"
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textPrimary(dark))
                gravity = Gravity.CENTER
                background = ThemeManager.circleButtonDrawable(this@MainActivity, dark)
                ThemeManager.styleOutlineCircleView(this)
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                setOnClickListener { update(count - 1) }
            }
            val btnPlus = TextView(this).apply {
                text = "+"
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textPrimary(dark))
                gravity = Gravity.CENTER
                background = ThemeManager.circleButtonDrawable(this@MainActivity, dark)
                ThemeManager.styleOutlineCircleView(this)
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                setOnClickListener { update(count + 1) }
            }
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser && !syncing) update(p)
                }
                override fun onStartTrackingTouch(s: SeekBar?) = Unit
                override fun onStopTrackingTouch(s: SeekBar?) = Unit
            })
            row.addView(btnMinus)
            row.addView(sb)
            row.addView(btnPlus)
            col.addView(topRow)
            col.addView(row)
            return col to { v: Int -> update(v, syncText = true) }
        }

        val (hView, setH) = makeStepper("Horizontal Guides", hCount) { hCount = it }
        val (vView, setV) = makeStepper("Vertical Guides", vCount) { vCount = it }
        root.addView(hView)
        root.addView(vView)

        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, 0)
        }
        fun addQuick(lbl: String, h: Int, v: Int, isLast: Boolean = false) {
            quickRow.addView(TextView(this).apply {
                text = lbl
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (h == 0 && v == 0) ThemeManager.dangerColor(dark) else ThemeManager.textPrimary(dark))
                gravity = Gravity.CENTER
                isSingleLine = true
                background = ThemeManager.pillDrawable(this@MainActivity, dark, active = false, radiusDp = 8)
                setPadding(dp(4), dp(7), dp(4), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (!isLast) marginEnd = dp(5)
                }
                setOnClickListener {
                    setH(h)
                    setV(v)
                }
            })
        }
        addQuick("2×2", 2, 2)
        addQuick("3×3", 3, 3)
        addQuick("4×4", 4, 4)
        addQuick("5×5", 5, 5)
        addQuick("Clear", 0, 0, isLast = true)
        root.addView(quickRow)

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = this,
            title = "Guide Count",
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction("OK", ThemeManager.accentPrimary(dark)) { d ->
                    d.dismiss()
                    binding.canvasStage.applyGuideCount(hCount, vCount)
                }
            )
        ) { body, _ ->
            root.setPadding(dp(2), dp(4), dp(2), dp(4))
            body.addView(root)
        }
        scaffold.dialog.show()
    }

    private fun applyAppSettings(settings: AppSettingsData) {
        binding.canvasStage.advancedGridTool = settings.advancedGridTool
        binding.canvasStage.cutoutHighContrastAnts = settings.cutoutHighContrastAnts
        binding.canvasStage.dragToSelectEnabled = settings.dragToSelectEnabled
        if (::layersDrawerController.isInitialized) {
            layersDrawerController.setMarkToSelectEnabled(settings.markToSelectEnabled)
        }
        rebuildFooterTabs(settings)
        applyMainToolsLayout()

        if (!isTabVisibleInFooter(activeTab, settings)) {
            activeTab = fallbackVisibleFooterTab(settings, preferred = lastNonEffectsTab)
            lastNonEffectsTab = activeTab
            syncTabHighlight()
            if (::optionExpandController.isInitialized && !optionExpandController.isOpen()) {
                renderBottomOptionsStrip()
            }
        }
        syncGridOverlayState()
    }

    private fun syncGridOverlayState() {
        if (!::binding.isInitialized) return
        val settings = AppSettingsStore.get(this)
        val metrics = binding.canvasStage.getViewportMetrics()
        val dark = ThemeManager.isDark(this)
        binding.gridOverlayView.updateState(
            grid = project.grid,
            advancedGridTool = settings.advancedGridTool,
            stageLeft = metrics[0],
            stageTop = metrics[1],
            baseScale = metrics[2],
            artboardWidth = metrics[3],
            artboardHeight = metrics[4],
            guideHighlightColor = ThemeManager.accentPrimary(dark)
        )
    }

    private fun openSettingsDialog() {
        SettingsDialogController.show(
            context = this,
            callbacks = SettingsDialogController.HostCallbacks(
                getProject = { project },
                onApplyTheme = {
                    bottomStripController.invalidateThemesCache()
                    applyAppTheme()
                },
                onSettingsChanged = { updated ->
                    applyAppSettings(updated)
                },
                onUpdateGrid = { nextGrid, pushHistory ->
                    if (pushHistory) {
                        history.push(project)
                    }
                    project = project.copy(grid = nextGrid)
                    binding.canvasStage.project = project
                    binding.canvasStage.grid = nextGrid
                    if (!nextGrid.enabled) {
                        binding.canvasStage.gridEditMode = false
                    }
                    syncFloatingGridBar()
                    syncGridOverlayState()
                    syncHistoryButtons()
                    saveAutoSave()
                },
                onToolsModifierChanged = {
                    rebuildFooterTabs(AppSettingsStore.get(this))
                    applyMainToolsLayout()
                    if (!optionExpandController.isOpen()) {
                        renderBottomOptionsStrip()
                    }
                },
                onOpenGridSnapSetup = {
                    openGridSnapSettings()
                },
                onFitCanvasZoom = {
                    binding.canvasStage.resetZoomToFit()
                },
                onOpenAutoSaveHistory = {
                    openAutoSaveHistoryDialog()
                },
                onRequestStorageFolder = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        if (AppStorageManager.hasDirectRootStorageAccess(this)) {
                            Toast.makeText(this, "Active folder: ${AppStorageManager.getDisplayRootPath(this)}", Toast.LENGTH_LONG).show()
                        } else {
                            waitingForStorageGrant = true
                            runCatching { startActivity(AppStorageManager.buildManageStorageIntent(this)) }
                        }
                    } else {
                        if (AppStorageManager.hasDirectRootStorageAccess(this)) {
                            Toast.makeText(this, "Active folder: ${AppStorageManager.getDisplayRootPath(this)}", Toast.LENGTH_LONG).show()
                        } else {
                            requestLegacyStoragePermLauncher.launch(
                                arrayOf(
                                    Manifest.permission.READ_EXTERNAL_STORAGE,
                                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                                )
                            )
                        }
                    }
                },
                onRequestExportJson = { name, content ->
                    requestExportJson(name, content)
                },
                onRequestImportJson = { cb ->
                    requestImportJson(cb)
                },
                onResetAllConfirmed = {
                    val defaultSettings = AppSettingsStore.get(this)
                    val defaultGrid = GridState(
                        snap = defaultSettings.snapEnabled,
                        artboardSnap = defaultSettings.artboardSnapEnabled
                    )
                    project = project.copy(grid = defaultGrid)
                    binding.canvasStage.project = project
                    binding.canvasStage.grid = defaultGrid
                    binding.canvasStage.gridEditMode = false
                    binding.canvasStage.resetZoomToFit()
                    applyAppSettings(defaultSettings)
                    bottomStripController.invalidateThemesCache()
                    applyAppTheme()
                    syncUi()
                    saveAutoSave()
                }
            )
        )
    }

    private fun promptStoragePermissionIfNeeded() {
        val prefs = getSharedPreferences("tz_storage_prefs", MODE_PRIVATE)
        if (AppStorageManager.hasDirectRootStorageAccess(this)) return
        if (prefs.getBoolean("prompted_storage_v1", false)) return
        prefs.edit().putBoolean("prompted_storage_v1", true).apply()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val dark = ThemeManager.isDark(this)
            val scaffold = ThemeManager.buildUnifiedPopupScaffold(
                context = this,
                title = "Enable TZ Photo Edit Storage",
                footerActions = listOf(
                    ThemeManager.PopupFooterAction("NOT NOW", ThemeManager.textSecondary(dark)) { d ->
                        d.dismiss()
                    },
                    ThemeManager.PopupFooterAction("GRANT ACCESS", ThemeManager.accentPrimary(dark)) { d ->
                        d.dismiss()
                        waitingForStorageGrant = true
                        runCatching { startActivity(AppStorageManager.buildManageStorageIntent(this)) }
                    }
                )
            ) { body, _ ->
                body.addView(TextView(this).apply {
                    text = "Allow file access so TZ Photo Edit can create and manage your dedicated " +
                        "\"TZ Photo Edit\" folder (My Projects, My Text Styles, Colors, Gradients, ZIP, Auto Save) " +
                        "directly in Internal Storage."
                    textSize = 13.5f
                    setLineSpacing(0f, 1.25f)
                    setTextColor(ThemeManager.textSecondary(dark))
                    setPadding(dp(2), dp(6), dp(2), dp(6))
                })
            }
            scaffold.dialog.show()
        } else {
            val needsRead = androidx.core.content.ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
            val needsWrite = androidx.core.content.ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
            if (needsRead || needsWrite) {
                requestLegacyStoragePermLauncher.launch(
                    arrayOf(
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    )
                )
            }
        }
    }

    private fun rasterizeSelectedLayer() {
        val sel = getSelectedLayer() ?: return
        if (sel is ImageLayer) return
        val appCtx = applicationContext
        RenderCacheManager.renderExecutor.execute {
            val rast = try {
                PixelLabRenderer.rasterizeLayerToImageLayer(appCtx, sel)
            } catch (_: OutOfMemoryError) {
                PixelLabRenderer.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
                null
            } catch (_: Throwable) {
                null
            }
            RenderCacheManager.postMain {
                if (isDestroyed || isFinishing) return@postMain
                if (rast == null) {
                    Toast.makeText(this, "Unable to rasterize layer", Toast.LENGTH_SHORT).show()
                    return@postMain
                }
                mutateProject(pushToHistory = true) { p ->
                    p.copy(layers = p.layers.map { if (it.id == sel.id) rast else it })
                }
                selectLayer(rast.id)
                Toast.makeText(this, "Converted to Image layer", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun hudCardBackground(dark: Boolean): GradientDrawable {
        return GradientDrawable().apply {
            setColor(if (dark) Color.parseColor("#EB1E1E22") else Color.WHITE)
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), if (dark) Color.parseColor("#36363E") else Color.parseColor("#CBD5E1"))
        }
    }

    private fun syncLayersButtonUi() {
        if (!::binding.isInitialized) return
        val dark = ThemeManager.isDark(this)
        val drawerOpen = binding.layersDrawer.visibility == View.VISIBLE
        if (drawerOpen) {
            binding.btnLayers.background = GradientDrawable().apply {
                setColor(Color.parseColor("#1D85F7"))
                cornerRadius = dp(12).toFloat()
            }
            binding.btnLayers.setColorFilter(Color.WHITE)
        } else {
            binding.btnLayers.background = hudCardBackground(dark)
            binding.btnLayers.setColorFilter(ThemeManager.textPrimary(dark))
        }
    }

    @Suppress("DEPRECATION")
    private fun applyAppTheme() {
        val dark = ThemeManager.isDark(this)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.statusBarColor = ThemeManager.statusBarBg(dark)
            window.navigationBarColor = ThemeManager.statusBarBg(dark)
        }
        binding.root.setBackgroundColor(ThemeManager.workspaceBg(dark))
        binding.statusBarSpacer.setBackgroundColor(ThemeManager.statusBarBg(dark))
        binding.navBarSpacer.setBackgroundColor(ThemeManager.statusBarBg(dark))
        binding.topBar.setBackgroundColor(ThemeManager.headerBg(dark))
        binding.tvHeaderTitle.setTextColor(Color.WHITE)
        binding.btnSave.setColorFilter(Color.WHITE)
        binding.btnMore.setColorFilter(Color.WHITE)

        // Floating HUD Cards
        val hudIconTint = ThemeManager.textPrimary(dark)
        binding.zoomControlPill.background = hudCardBackground(dark)
        binding.btnZoomOut.setColorFilter(hudIconTint)
        binding.zoomIndicatorPill.setTextColor(hudIconTint)
        binding.btnZoomIn.setColorFilter(hudIconTint)

        binding.historyHudPill.background = hudCardBackground(dark)
        binding.btnUndo.setColorFilter(hudIconTint)
        binding.btnRedo.setColorFilter(hudIconTint)
        binding.historyHudDivider.setBackgroundColor(ThemeManager.dividerColor(dark))

        binding.canvasToolsHudPill.background = hudCardBackground(dark)
        binding.canvasToolsHudDivider.setBackgroundColor(ThemeManager.dividerColor(dark))
        syncLayersButtonUi()

        binding.canvasStage.isDarkTheme = dark

        binding.bottomControls.setBackgroundColor(ThemeManager.panelBg(dark))
        binding.optionsStripScroll.setBackgroundColor(ThemeManager.panelBg(dark))
        binding.bottomControlsDivider.setBackgroundColor(ThemeManager.dividerColor(dark))
        binding.optionExpandPanel.setBackgroundColor(ThemeManager.sheetBg(dark))
        binding.optionExpandDivider.setBackgroundColor(ThemeManager.dividerColor(dark))
        binding.tabsTopDivider.setBackgroundColor(ThemeManager.dividerColor(dark))
        binding.tabsBar.setBackgroundColor(ThemeManager.tabsBarBg(dark))

        // Layers Drawer (Floating Panel with rounded left corners, strict outline clipping, sticky header & footer)
        val drawerRadius = dp(16).toFloat()
        val drawerRadii = floatArrayOf(drawerRadius, drawerRadius, 0f, 0f, 0f, 0f, drawerRadius, drawerRadius)
        binding.layersDrawer.background = GradientDrawable().apply {
            setColor(ThemeManager.panelBg(dark))
            cornerRadii = drawerRadii
        }
        binding.layersDrawer.foreground = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadii = drawerRadii
            setStroke(dp(1), ThemeManager.borderColor(dark))
        }
        binding.layersDrawer.setPadding(0, 0, 0, 0)
        binding.layersDrawer.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width > 0 && view.height > 0) {
                    outline.setRoundRect(0, 0, view.width + dp(16), view.height, drawerRadius)
                }
            }
        }
        binding.layersDrawer.clipToOutline = true
        binding.layersHeaderBar.setBackgroundColor(ThemeManager.cardBg(dark))
        binding.layersHeaderBar.elevation = 0f
        binding.layersHeaderBar.stateListAnimator = null
        binding.layersHeaderBar.outlineProvider = null
        binding.layersHeaderDivider.setBackgroundColor(ThemeManager.dividerColor(dark))
        binding.layersTitle.setTextColor(ThemeManager.textPrimary(dark))
        binding.btnLayersNewFolder.setColorFilter(ThemeManager.accentPrimary(dark))
        binding.btnLayersSelectAll.setTextColor(ThemeManager.accentPrimary(dark))
        binding.btnLayersMultiSelect.setTextColor(ThemeManager.accentPrimary(dark))
        binding.btnCloseLayers.setColorFilter(ThemeManager.textPrimary(dark))
        binding.layersBatchBar.setBackgroundColor(ThemeManager.cardBg(dark))
        binding.layersBatchBar.elevation = 0f
        binding.layersBatchBar.stateListAnimator = null
        binding.layersBatchBar.outlineProvider = null
        if (binding.layersBatchBar.childCount > 0) {
            binding.layersBatchBar.getChildAt(0)?.setBackgroundColor(ThemeManager.dividerColor(dark))
        }
        val batchTint = ThemeManager.textPrimary(dark)
        binding.ivBatchHide.setColorFilter(batchTint)
        binding.tvBatchHide.setTextColor(batchTint)
        binding.ivBatchLock.setColorFilter(batchTint)
        binding.tvBatchLock.setTextColor(batchTint)
        for (btn in listOf(
            binding.btnBatchCopy,
            binding.btnBatchFolderMove,
            binding.btnBatchFront,
            binding.btnBatchBack,
            binding.btnBatchAlign
        )) {
            (btn.getChildAt(0) as? ImageView)?.setColorFilter(batchTint)
            (btn.getChildAt(1) as? TextView)?.setTextColor(batchTint)
        }
        (binding.btnBatchGroup.getChildAt(0) as? ImageView)?.setColorFilter(ThemeManager.accentBlue(dark))
        (binding.btnBatchGroup.getChildAt(1) as? TextView)?.setTextColor(ThemeManager.accentBlue(dark))
        (binding.btnBatchMerge.getChildAt(0) as? ImageView)?.setColorFilter(ThemeManager.accentBlue(dark))
        (binding.btnBatchMerge.getChildAt(1) as? TextView)?.setTextColor(ThemeManager.accentBlue(dark))
        (binding.btnBatchDelete.getChildAt(0) as? ImageView)?.setColorFilter(ThemeManager.dangerColor(dark))
        (binding.btnBatchDelete.getChildAt(1) as? TextView)?.setTextColor(ThemeManager.dangerColor(dark))

        // Styles Popup
        binding.stylesPopup.background = ThemeManager.dialogCardDrawable(this, dark, 14)
        if (binding.stylesPopup.childCount >= 3) {
            binding.stylesPopup.getChildAt(1)?.setBackgroundColor(ThemeManager.dividerColor(dark))
        }
        for (pBtn in listOf(binding.btnPopupBrowse, binding.btnPopupSave)) {
            (pBtn.getChildAt(0) as? ImageView)?.setColorFilter(ThemeManager.iconInactive(dark))
            (pBtn.getChildAt(1) as? TextView)?.setTextColor(ThemeManager.textPrimary(dark))
        }

        syncTabHighlight()
        syncHandToolUi()
        syncFloatingGridBar()
        syncGridOverlayState()
        if (::layersDrawerController.isInitialized) {
            layersDrawerController.refreshTheme()
        }
        if (::optionExpandController.isInitialized) {
            optionExpandController.applyTheme()
            if (!optionExpandController.isOpen()) {
                renderBottomOptionsStrip()
            }
        }
    }

    private fun openProjectsManagerDialog() {
        Dialogs.showProjectsDialog(
            context = this,
            onRequestImportProject = { onImported -> openImportProjectPicker(onImported) },
            onDisplayedProjectsChanged = {
                bottomStripController.invalidateThemesCache()
                if (activeTab == StudioTab.THEMES && !optionExpandController.isOpen()) {
                    renderBottomOptionsStrip()
                }
            }
        ) { loaded ->
            if (isDestroyed || isFinishing) return@showProjectsDialog
            optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
            history.push(project)
            project = loaded
            selectedLayerId = loaded.layers.firstOrNull()?.id
            bottomStripController.invalidateThemesCache()
            syncUi()
        }
    }

    private fun openAutoSaveHistoryDialog() {
        Dialogs.showAutoSaveHistoryDialog(
            context = this,
            onRestoreProject = { restored ->
                if (isDestroyed || isFinishing) return@showAutoSaveHistoryDialog
                optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
                history.push(project)
                project = restored
                selectedLayerId = restored.layers.lastOrNull()?.id
                syncUi()
            },
            onSwitchToProjects = {
                if (!isDestroyed && !isFinishing) openProjectsManagerDialog()
            }
        )
    }

    private fun openAddArtboardDialog() {
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        val ab = project.activeArtboard()
        Dialogs.showAddArtboardDialog(this, ab.width, ab.height) { w, h ->
            mutateProject(pushToHistory = true) { p ->
                p.addingArtboard(w, h)
            }
            binding.canvasStage.fitToScreen()
            if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
                optionExpandController.refreshActiveTool()
            }
        }
    }

    private fun preferredTabForLayer(layer: CanvasLayer): StudioTab = when (layer) {
        is TextLayer -> StudioTab.TEXT
        is ImageLayer, is DrawingLayer -> StudioTab.IMAGE
        is ShapeLayer, is BezierLayer, is ArrowLayer -> StudioTab.SHAPES
    }

    private fun routeTabForLayerSelection(layer: CanvasLayer, @Suppress("UNUSED_PARAMETER") forceSwitch: Boolean = false) {
        val preferred = preferredTabForLayer(layer)
        if (activeTab != preferred) {
            activeTab = preferred
            lastNonEffectsTab = preferred
        }
    }

    private fun setMultiSelection(ids: Set<String>, updateDrawer: Boolean) {
        val validIds = project.layers.mapTo(HashSet()) { it.id }
        val clean = ids.filterTo(LinkedHashSet()) { it in validIds }
        selectedLayerIds = clean
        if (clean.isNotEmpty()) {
            if (selectedLayerId == null || selectedLayerId !in clean) {
                selectedLayerId = clean.firstOrNull()
            }
            val sel = getSelectedLayer()
            if (sel != null) {
                routeTabForLayerSelection(sel)
            }
        }
        if (updateDrawer && ::layersDrawerController.isInitialized) {
            layersDrawerController.setExternalSelection(clean, refreshList = false)
        }
        syncUi()
    }

    private fun openShapeCreator() {
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        val prevProject = project
        val prevSelectedId = selectedLayerId
        val ab = project.activeArtboard()
        val side = (min(ab.width, ab.height) * 0.36f).coerceIn(160f, 440f)
        val shapeLayer = ShapeLayer(
            id = "shape_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
            name = "Square",
            x = ab.x + ab.width / 2f,
            y = ab.y + ab.height / 2f,
            width = side,
            height = side,
            shapeLabel = BoundedShapeLabel.RECT,
            color = Color.WHITE,
            fillOpacity = 100
        )
        activeTab = StudioTab.SHAPES
        lastNonEffectsTab = StudioTab.SHAPES
        selectedLayerId = shapeLayer.id
        applyProjectLive(project.copy(layers = project.layers + shapeLayer))
        syncUi()
        optionExpandController.openTool(
            toolId = "pick_shape",
            title = "Shapes",
            snapshotOverride = prevProject,
            selectedIdOverride = prevSelectedId
        )
    }

    private fun addNewText(initial: String) {
        val ab = project.activeArtboard()
        val tl = TextLayer(
            id = "txt_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
            name = initial.take(18),
            x = ab.x + ab.width / 2f,
            y = ab.y + ab.height / 2f,
            text = initial
        )
        val (nw, nh) = PixelLabRenderer.measureTextBounds(tl, this)
        addLayer(tl.copy(width = nw, height = nh))
    }

    private fun addLayer(layer: CanvasLayer) {
        if (::optionExpandController.isInitialized &&
            optionExpandController.isOpen() &&
            !optionExpandController.isCommittingTool
        ) {
            optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        }
        history.push(project)
        project = project.copy(layers = project.layers + layer)
        selectedLayerIds = emptySet()
        selectedLayerId = layer.id
        if (::layersDrawerController.isInitialized) {
            layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
        }
        routeTabForLayerSelection(layer, forceSwitch = true)
        syncUi()
        saveAutoSave()
    }

    private fun selectLayer(id: String?) {
        selectedLayerId = id
        val sel = getSelectedLayer()
        if (sel != null) {
            routeTabForLayerSelection(sel)
        }
        syncUi()
    }

    private fun getSelectedLayer(): CanvasLayer? {
        return project.layers.firstOrNull { it.id == selectedLayerId }
    }

    private fun mutateProject(pushToHistory: Boolean, transform: (ProjectState) -> ProjectState) {
        if (pushToHistory) {
            history.push(project)
        }
        project = transform(project)
        syncUi()
        saveAutoSave()
    }

    private fun applyProjectLive(updated: ProjectState) {
        project = updated
        binding.canvasStage.project = project
        saveAutoSave()
    }

    private fun syncHandToolUi() {
        val active = binding.canvasStage.zoomModeEnabled
        val dark = ThemeManager.isDark(this)
        if (active) {
            binding.btnHandTool.background = GradientDrawable().apply {
                setColor(ThemeManager.accentSoftBg(dark))
                cornerRadius = dp(8).toFloat()
            }
            binding.btnHandTool.setColorFilter(ThemeManager.accentBlue(dark))
            binding.btnHandTool.alpha = 1f
        } else {
            val borderlessRes = getBorderlessBgRes()
            if (borderlessRes != 0) {
                binding.btnHandTool.setBackgroundResource(borderlessRes)
            }
            binding.btnHandTool.setColorFilter(ThemeManager.textPrimary(dark))
            binding.btnHandTool.alpha = 1f
        }
    }

    private fun syncHistoryButtons() {
        val inCutout = ::optionExpandController.isInitialized && optionExpandController.activeToolId == "img_cutout"
        val inShapeBuilder = ::optionExpandController.isInitialized && optionExpandController.activeToolId == "shape_builder"
        val canUndo = when {
            inCutout -> binding.canvasStage.canUndoCutout() || history.canUndo()
            inShapeBuilder -> binding.canvasStage.canUndoShapeBuilder() || history.canUndo()
            else -> history.canUndo()
        }
        val canRedo = if (inCutout) {
            binding.canvasStage.canRedoCutout() || history.canRedo()
        } else {
            history.canRedo()
        }
        binding.btnUndo.isEnabled = canUndo
        binding.btnUndo.alpha = if (canUndo) 1f else 0.4f
        binding.btnRedo.isEnabled = canRedo
        binding.btnRedo.alpha = if (canRedo) 1f else 0.4f
    }

    private fun syncUi() {
        binding.canvasStage.project = project
        binding.canvasStage.selectedLayerId = selectedLayerId
        binding.canvasStage.selectedLayerIds = selectedLayerIds
        binding.canvasStage.grid = project.grid
        syncFloatingGridBar()
        syncGridOverlayState()
        syncHistoryButtons()

        syncTabHighlight()
        if (!optionExpandController.isOpen()) {
            renderBottomOptionsStrip()
        }
        layersDrawerController.refresh()
    }

    private fun applyBackgroundImageToArtboardWithDims(path: String, dims: Pair<Int, Int>) {
        val rawW = dims.first.coerceAtLeast(1)
        val rawH = dims.second.coerceAtLeast(1)
        val maxCanvasSide = 8192f
        val scale = min(maxCanvasSide / rawW, maxCanvasSide / rawH).coerceAtMost(1f)
        val artW = (rawW * scale).roundToInt().coerceIn(64, 8192)
        val artH = (rawH * scale).roundToInt().coerceIn(64, 8192)

        mutateProject(pushToHistory = true) { p ->
            val ab = p.activeArtboard()
            val oldW = ab.width.toFloat().coerceAtLeast(1f)
            val oldH = ab.height.toFloat().coerceAtLeast(1f)
            val containedIds = com.tzeronehub.imagetools.tzphotoedit.engine.MultiSelectAndArtboardMath
                .findContainedLayerIds(ab, p.layers)
            val scaledLayers = if (ab.width != artW || ab.height != artH) {
                p.layers.map { l ->
                    if (l.id in containedIds) {
                        l.copyBase(
                            x = ab.x + ((l.x - ab.x) / oldW) * artW,
                            y = ab.y + ((l.y - ab.y) / oldH) * artH
                        )
                    } else l
                }
            } else {
                p.layers
            }
            p.copy(layers = scaledLayers)
                .resizingArtboard(ab.id, artW, artH)
                .withActiveArtboardUpdated { curAb ->
                    curAb.copy(
                        background = curAb.background.copy(
                            type = BackgroundType.IMAGE,
                            imageUri = path,
                            imageRotation = 0,
                            flipH = false,
                            flipV = false
                        )
                    )
                }
        }
        binding.canvasStage.fitToScreen()
    }

    private fun saveAutoSave(immediate: Boolean = false) {
        if (recoveryPromptPending) return
        mainHandler.removeCallbacks(autosaveRunnable)
        if (immediate) {
            val snapshotProject = project
            val appCtx = applicationContext
            val dispatched = runCatching {
                autosaveExecutor.execute {
                    val snapshotJson = runCatching { snapshotProject.toJson().toString() }.getOrNull() ?: return@execute
                    AppStorageManager.writeAutoSaveSnapshot(appCtx, snapshotJson, forceHistory = true)
                }
                true
            }.getOrDefault(false)
            if (!dispatched) {
                val snapshotJson = runCatching { snapshotProject.toJson().toString() }.getOrNull() ?: return
                AppStorageManager.writeAutoSaveSnapshot(appCtx, snapshotJson, forceHistory = true)
            }
        } else {
            mainHandler.postDelayed(autosaveRunnable, 400L)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isIncomingShareIntent(intent)) {
            handleIncomingShareIntent(intent)
        }
    }

    private fun applyMainToolsLayout() {
        if (!::binding.isInitialized || isFullscreen) return
        val entries = ToolsModifierStore.getTools(this, ToolArea.MAIN_TOOLS)
        val visMap = entries.associate { it.id to it.visible }
        val orderMap = entries.mapIndexed { i, e -> e.id to i }.toMap()

        val showUndo = visMap["main_undo"] ?: true
        val showRedo = visMap["main_redo"] ?: true
        val showGrid = visMap["main_grid"] ?: true
        val showHand = visMap["main_hand_tool"] ?: true
        val showLayers = visMap["main_layers"] ?: true
        val showZoom = visMap["main_zoom_pill"] ?: true

        binding.btnUndo.visibility = if (showUndo) View.VISIBLE else View.GONE
        binding.btnRedo.visibility = if (showRedo) View.VISIBLE else View.GONE
        binding.historyHudDivider.visibility = if (showUndo && showRedo) View.VISIBLE else View.GONE
        binding.historyHudPill.visibility = if (showUndo || showRedo) View.VISIBLE else View.GONE

        val undoIdx = orderMap["main_undo"] ?: 0
        val redoIdx = orderMap["main_redo"] ?: 1
        binding.historyHudPill.removeAllViews()
        if (undoIdx <= redoIdx) {
            binding.historyHudPill.addView(binding.btnUndo)
            binding.historyHudPill.addView(binding.historyHudDivider)
            binding.historyHudPill.addView(binding.btnRedo)
        } else {
            binding.historyHudPill.addView(binding.btnRedo)
            binding.historyHudPill.addView(binding.historyHudDivider)
            binding.historyHudPill.addView(binding.btnUndo)
        }

        binding.btnGrid.visibility = if (showGrid) View.VISIBLE else View.GONE
        binding.btnHandTool.visibility = if (showHand) View.VISIBLE else View.GONE
        binding.canvasToolsHudDivider.visibility = if (showGrid && showHand) View.VISIBLE else View.GONE
        binding.canvasToolsHudPill.visibility = if (showGrid || showHand) View.VISIBLE else View.GONE

        val gridIdx = orderMap["main_grid"] ?: 2
        val handIdx = orderMap["main_hand_tool"] ?: 3
        binding.canvasToolsHudPill.removeAllViews()
        if (gridIdx <= handIdx) {
            binding.canvasToolsHudPill.addView(binding.btnGrid)
            binding.canvasToolsHudPill.addView(binding.canvasToolsHudDivider)
            binding.canvasToolsHudPill.addView(binding.btnHandTool)
        } else {
            binding.canvasToolsHudPill.addView(binding.btnHandTool)
            binding.canvasToolsHudPill.addView(binding.canvasToolsHudDivider)
            binding.canvasToolsHudPill.addView(binding.btnGrid)
        }

        binding.btnLayers.visibility = if (showLayers) View.VISIBLE else View.GONE
        binding.zoomControlPill.visibility = if (showZoom) View.VISIBLE else View.GONE
        binding.zoomControlPill.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
            gravity = Gravity.TOP or Gravity.LEFT
            leftMargin = dp(12)
            rightMargin = 0
        }
        binding.btnLayers.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
            gravity = Gravity.TOP or Gravity.RIGHT
            leftMargin = 0
            rightMargin = dp(12)
        }
    }

    private fun convertSelectedTextToShapes() {
        val sel = getSelectedLayer() as? TextLayer ?: run {
            Toast.makeText(this, "Select a Text layer first", Toast.LENGTH_SHORT).show()
            return
        }
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        val result = TextToShapeConverter.convertTextLayer(this, sel)
        if (result.shapes.isEmpty()) {
            Toast.makeText(this, "Unable to extract vector shapes from this text", Toast.LENGTH_SHORT).show()
            return
        }
        mutateProject(pushToHistory = true) { p ->
            val idx = p.layers.indexOfFirst { it.id == sel.id }
            val nextLayers = if (idx >= 0) {
                ArrayList<CanvasLayer>(p.layers.size + result.shapes.size).apply {
                    addAll(p.layers.subList(0, idx))
                    addAll(result.shapes)
                    addAll(p.layers.subList(idx + 1, p.layers.size))
                }
            } else {
                p.layers + result.shapes
            }
            MultiSelectAndArtboardMath.pruneEmptyFolders(
                p.copy(
                    layers = nextLayers,
                    layerGroups = p.layerGroups + result.groups
                )
            )
        }
        if (isTabVisibleInFooter(StudioTab.SHAPES, AppSettingsStore.get(this))) {
            activeTab = StudioTab.SHAPES
            lastNonEffectsTab = StudioTab.SHAPES
        }
        val firstShape = result.shapes.first()
        selectedLayerIds = emptySet()
        binding.canvasStage.activeEnteredGroupId = firstShape.groupId
        if (::layersDrawerController.isInitialized) {
            layersDrawerController.setExternalSelection(emptySet())
        }
        selectLayer(firstShape.id)
        Toast.makeText(this, "Converted to ${result.shapes.size} vector shape(s)", Toast.LENGTH_SHORT).show()
    }

    private fun isIncomingShareIntent(intent: Intent?): Boolean {
        val action = intent?.action ?: return false
        return action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE
    }

    private fun extractSharedImageUris(intent: Intent): List<Uri> {
        val out = ArrayList<Uri>()
        val seen = HashSet<String>()
        fun addUnique(uri: Uri?) {
            if (uri != null && seen.add(uri.toString())) {
                out.add(uri)
            }
        }
        when (intent.action) {
            Intent.ACTION_SEND -> {
                addUnique(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.forEach { addUnique(it) }
            }
        }
        if (out.isEmpty()) {
            intent.clipData?.let { cd ->
                for (i in 0 until cd.itemCount) {
                    addUnique(cd.getItemAt(i).uri)
                }
            }
        }
        return out
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null || !isIncomingShareIntent(intent)) return
        val uris = extractSharedImageUris(intent)
        if (uris.isEmpty()) {
            Toast.makeText(this, "No image received from share", Toast.LENGTH_SHORT).show()
            return
        }
        recoveryPromptPending = false
        if (::optionExpandController.isInitialized) {
            optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        }
        val asArtboard = intent.component?.className?.endsWith("ShareImportAsArtboardAlias") == true
        if (asArtboard) {
            importSharedImagesAsArtboards(uris)
        } else {
            val mime = intent.type.orEmpty().lowercase()
            val single = uris.singleOrNull()
            if (single != null && (mime == "image/svg+xml" || single.toString().lowercase().endsWith(".svg"))) {
                handleImportedSvgUri(single)
            } else {
                importMultipleLayerImages(uris)
            }
        }
    }

    private fun importSharedImagesAsArtboards(uris: List<Uri>) {
        val appCtx = applicationContext
        RenderCacheManager.ioExecutor.execute {
            val entries = ArrayList<Triple<String, Pair<Int, Int>, String>>(uris.size)
            for (uri in uris) {
                val localPath = MediaImportHelper.copyUriToLocalCache(appCtx, uri, "ab_share") ?: continue
                val dims = MediaImportHelper.readBitmapDimensions(localPath)
                val title = MediaImportHelper.resolveUriDisplayName(appCtx, uri)?.take(24) ?: "Shared Artboard"
                entries.add(Triple(localPath, dims, title))
            }
            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                if (entries.isEmpty()) {
                    Toast.makeText(this, "Failed to import shared image as artboard", Toast.LENGTH_SHORT).show()
                    return@post
                }
                mutateProject(pushToHistory = true) { p ->
                    var next = p
                    for ((path, dims, title) in entries) {
                        val rawW = dims.first.coerceAtLeast(1)
                        val rawH = dims.second.coerceAtLeast(1)
                        val scale = min(8192f / rawW, 8192f / rawH).coerceAtMost(1f)
                        val artW = (rawW * scale).roundToInt().coerceIn(64, 8192)
                        val artH = (rawH * scale).roundToInt().coerceIn(64, 8192)
                        val abBg = com.tzeronehub.imagetools.tzphotoedit.model.BackgroundState(
                            type = BackgroundType.IMAGE,
                            imageUri = path,
                            imageRotation = 0,
                            flipH = false,
                            flipV = false
                        )
                        next = next.addingArtboard(artW, artH, name = title, bg = abBg)
                    }
                    next
                }
                binding.canvasStage.fitToScreen()
                if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
                    optionExpandController.refreshActiveTool()
                }
                val msg = if (entries.size == 1) {
                    "Imported shared image as Artboard"
                } else {
                    "Created ${entries.size} artboards from shared images"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (ThemeManager.getThemeMode(this) == ThemeManager.ThemeMode.SYSTEM) {
            if (::bottomStripController.isInitialized) {
                bottomStripController.invalidateThemesCache()
            }
            applyAppTheme()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_ACTIVE_TAB, activeTab.name)
        outState.putString(STATE_SELECTED_LAYER_ID, selectedLayerId)
    }

    override fun onResume() {
        super.onResume()
        requestHighRefreshRate()
        if (waitingForStorageGrant) {
            waitingForStorageGrant = false
            AppStorageManager.invalidateRootDirCache()
            val appCtx = applicationContext
            RenderCacheManager.ioExecutor.execute {
                AppStorageManager.ensureAllFolders(appCtx)
                AppStorageManager.migrateLegacyFilesIfNeeded(appCtx)
                RenderCacheManager.postMain {
                    if (isDestroyed || isFinishing) return@postMain
                    if (::bottomStripController.isInitialized) {
                        bottomStripController.invalidateThemesCache()
                    }
                    if (activeTab == StudioTab.THEMES && !optionExpandController.isOpen()) {
                        renderBottomOptionsStrip()
                    }
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        saveAutoSave(immediate = true)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        PixelLabRenderer.trimMemory(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        PixelLabRenderer.clearCache()
    }

    override fun onDestroy() {
        activeLayerQuickPopup?.dismiss()
        activeLayerQuickPopup = null
        AppStorageManager.JsonBridge.requestSystemImportJson = null
        AppStorageManager.JsonBridge.requestSystemExportJson = null
        AppStorageManager.FontBridge.requestSystemImportFonts = null
        mainHandler.removeCallbacksAndMessages(null)
        autosaveExecutor.shutdown()
        RenderCacheManager.endInteractiveDragImmediate()
        if (::optionExpandController.isInitialized) {
            optionExpandController.destroy()
        }
        if (::layersDrawerController.isInitialized) {
            layersDrawerController.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val STATE_ACTIVE_TAB = "tz_state_active_tab"
        private const val STATE_SELECTED_LAYER_ID = "tz_state_selected_layer_id"
    }

    private data class RecoverableAutoSave(
        val file: File,
        val project: ProjectState,
        val modifiedAtMs: Long
    )

    private fun loadRecoverableAutoSaveCandidate(): RecoverableAutoSave? {
        return runCatching {
            val f = AppStorageManager.getLatestAutosaveFile(this)
            if (f.exists() && f.isFile && f.length() > 0L) {
                val restored = ProjectState.fromJson(JSONObject(f.readText()))
                RecoverableAutoSave(
                    file = f,
                    project = restored,
                    modifiedAtMs = f.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                )
            } else {
                null
            }
        }.getOrNull()
    }

    private fun showStartupRecoveryDialog(candidate: RecoverableAutoSave) {
        StartupRecoveryDialog.show(
            context = this,
            project = candidate.project,
            modifiedAtMs = candidate.modifiedAtMs,
            onRecover = {
                recoveryPromptPending = false
                project = candidate.project
                selectedLayerId = candidate.project.layers.lastOrNull()?.id
                history.clear()
                syncUi()
                binding.canvasStage.fitToScreen()
                saveAutoSave(immediate = false)
                if (!isDestroyed && !isFinishing) {
                    promptStoragePermissionIfNeeded()
                }
            },
            onDiscard = {
                recoveryPromptPending = false
                AppStorageManager.clearLatestAutosave(this)
                syncUi()
                if (!isDestroyed && !isFinishing) {
                    promptStoragePermissionIfNeeded()
                }
            }
        )
    }
}
