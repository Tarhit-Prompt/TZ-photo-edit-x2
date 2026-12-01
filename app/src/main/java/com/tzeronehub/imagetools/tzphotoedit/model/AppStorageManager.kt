package com.tzeronehub.imagetools.tzphotoedit.model

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.LruCache
import androidx.core.content.ContextCompat
import com.tzeronehub.imagetools.tzphotoedit.engine.PixelLabRenderer
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Manages TZ Photo Edit's dedicated local storage hierarchy:
 *   TZ Photo Edit/
 *     My Projects/      (.tz files)
 *     My Text Styles/   (.json files)
 *     Colors/           (.json files)
 *     Gradients/        (.json files)
 *     Auto Save/        (.tz history snapshots)
 *     ZIP/              (.zip multi-artboard archives)
 *     (*.png / *.jpg / *.svg exported directly into root TZ Photo Edit/)
 *
 * Also manages an in-memory thumbnail LruCache to prevent template strip flickering.
 */
object AppStorageManager {

    const val ROOT_FOLDER_NAME = "TZ Photo Edit"
    const val DIR_MY_PROJECTS = "My Projects"
    const val DIR_MY_TEXT_STYLES = "My Text Styles"
    const val DIR_COLORS = "Colors"
    const val DIR_GRADIENTS = "Gradients"
    const val DIR_SAVED_IMAGES = "Saved Images"
    const val DIR_AUTO_SAVE = "Auto Save"
    const val DIR_MY_STICKERS = "My Stickers"
    const val DIR_MY_FONTS = "My Fonts"
    const val DIR_ZIP = "ZIP"

    const val EXT_PROJECT = "tz"
    const val EXT_LEGACY_PROJECT = "plab"
    const val MAX_BOTTOM_BAR_PROJECTS = 3
    private const val MAX_AUTO_SAVE_FILES = 10
    private const val PREFS_STORAGE = "tz_storage_prefs"
    private const val KEY_MIGRATED_PROJECTS = "migrated_legacy_projects_v1"
    private const val KEY_DISPLAYED_PROJECTS = "displayed_bottom_projects_v1"

    enum class JsonFolderType(val folderName: String, val label: String) {
        COLORS(DIR_COLORS, "Colors"),
        GRADIENTS(DIR_GRADIENTS, "Gradients"),
        TEXT_STYLES(DIR_MY_TEXT_STYLES, "My Text Styles")
    }

    data class AutoSaveEntry(
        val file: File,
        val projectName: String,
        val width: Int,
        val height: Int,
        val layerCount: Int,
        val timestamp: Long
    )

    /**
     * Activity-level bridge for SAF Import/Export JSON pickers so nested color/gradient/swatch popups
     * can let users browse any system folder in addition to the dedicated TZ Photo Edit folders.
     */
    object JsonBridge {
        var requestSystemImportJson: ((onLoaded: (String) -> Unit) -> Unit)? = null
        var requestSystemExportJson: ((suggestedFileName: String, content: String) -> Unit)? = null
    }

    object FontBridge {
        var requestSystemImportFonts: ((onImported: (List<FontEntry>) -> Unit) -> Unit)? = null
    }

    private val thumbCache = object : LruCache<String, Bitmap>(48) {}
    private val presetThumbCache = object : LruCache<String, Bitmap>(24) {}

    @Volatile
    private var lastAutoSaveHash: Int = 0

    @Volatile
    private var lastAutoSaveHistoryTimeMs: Long = 0L

    @Volatile
    private var knownHasAutoSaveHistory: Boolean = false

    @Volatile
    private var cachedRootDir: File? = null

    @Volatile
    private var cachedRootDirPerm: Boolean = false

    @Volatile
    private var cachedRootDirAtMs: Long = 0L

    @Volatile
    private var foldersEnsuredRootPath: String? = null

    private const val ROOT_CACHE_TTL_MS = 20_000L

    fun invalidateRootDirCache() {
        cachedRootDir = null
        cachedRootDirAtMs = 0L
        foldersEnsuredRootPath = null
    }

    fun hasDirectRootStorageAccess(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun buildManageStorageIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                )
            }.getOrElse {
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            }
        } else {
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
        }
    }

    fun getRootDir(context: Context): File {
        val now = System.currentTimeMillis()
        val hasPerm = hasDirectRootStorageAccess(context)
        val cached = cachedRootDir
        if (cached != null && cachedRootDirPerm == hasPerm && (now - cachedRootDirAtMs) < ROOT_CACHE_TTL_MS && cached.exists()) {
            return cached
        }

        val resolved: File = run {
            val extRoot = runCatching {
                @Suppress("DEPRECATION")
                Environment.getExternalStorageDirectory()
            }.getOrNull()

            if (extRoot != null && isDirWritable(extRoot)) {
                val publicRoot = File(extRoot, ROOT_FOLDER_NAME)
                if (publicRoot.exists() || publicRoot.mkdirs()) {
                    if (isDirWritable(publicRoot)) {
                        return@run publicRoot
                    }
                }
            }

            val appExt = context.getExternalFilesDir(null)
            if (appExt != null) {
                val appExtRoot = File(appExt, ROOT_FOLDER_NAME)
                if (appExtRoot.exists() || appExtRoot.mkdirs()) {
                    return@run appExtRoot
                }
            }

            File(context.filesDir, ROOT_FOLDER_NAME).apply { mkdirs() }
        }

        cachedRootDir = resolved
        cachedRootDirPerm = hasPerm
        cachedRootDirAtMs = now
        return resolved
    }

    private fun isDirWritable(dir: File): Boolean {
        if (!dir.exists() && !dir.mkdirs()) return false
        if (!dir.canWrite()) return false
        return runCatching {
            val probe = File(dir, ".tz_probe_${System.nanoTime()}")
            if (probe.createNewFile()) {
                probe.delete()
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    fun getDisplayRootPath(context: Context): String {
        val root = getRootDir(context)
        val ext = runCatching {
            @Suppress("DEPRECATION")
            Environment.getExternalStorageDirectory()
        }.getOrNull()
        return if (ext != null && root.absolutePath.startsWith(ext.absolutePath)) {
            val rel = root.absolutePath.removePrefix(ext.absolutePath).trimStart('/')
            "Internal Storage/$rel"
        } else {
            root.absolutePath
        }
    }

    fun getMyProjectsDir(context: Context): File =
        File(getRootDir(context), DIR_MY_PROJECTS).apply { mkdirs() }

    fun getAutoSaveDir(context: Context): File =
        File(getRootDir(context), DIR_AUTO_SAVE).apply { mkdirs() }

    fun getSavedImagesDir(context: Context): File =
        getRootDir(context)

    fun getZipDir(context: Context): File =
        File(getRootDir(context), DIR_ZIP).apply { mkdirs() }

    fun getMyStickersDir(context: Context): File =
        File(getRootDir(context), DIR_MY_STICKERS).apply { mkdirs() }

    fun getMyFontsDir(context: Context): File =
        File(getRootDir(context), DIR_MY_FONTS).apply { mkdirs() }

    fun getJsonFolderDir(context: Context, type: JsonFolderType): File =
        File(getRootDir(context), type.folderName).apply { mkdirs() }

    fun getLatestAutosaveFile(context: Context): File {
        val tz = File(context.filesDir, "autosave.tz")
        if (tz.exists()) return tz
        val legacy = File(context.filesDir, "autosave.plab")
        return if (legacy.exists()) legacy else tz
    }

    fun clearLatestAutosave(context: Context) {
        runCatching { File(context.filesDir, "autosave.tz").delete() }
        runCatching { File(context.filesDir, "autosave.plab").delete() }
    }

    fun importCustomFontUris(context: Context, uris: List<Uri>): List<FontEntry> {
        if (uris.isEmpty()) return emptyList()
        ensureAllFolders(context)
        val dir = getMyFontsDir(context)
        val imported = ArrayList<FontEntry>(uris.size)
        for (uri in uris) {
            runCatching {
                val displayName = resolveUriDisplayName(context, uri)
                val rawExt = displayName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
                val validExt = when (rawExt) {
                    "ttf", "otf", "ttc" -> rawExt
                    else -> null
                }
                val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@runCatching
                if (rawBytes.size < 16 || rawBytes.size > 25 * 1024 * 1024) return@runCatching
                val ext = validExt ?: detectFontExtension(rawBytes) ?: return@runCatching
                val rawStem = displayName?.substringBeforeLast('.') ?: "custom_font_${System.currentTimeMillis()}"
                val safeStem = sanitizeFileName(rawStem, "custom_font")
                var target = File(dir, "$safeStem.$ext")
                var suffix = 2
                while (target.exists()) {
                    target = File(dir, "${safeStem}_$suffix.$ext")
                    suffix++
                }
                val tmp = File(context.cacheDir, "font_probe_${System.nanoTime()}.$ext")
                try {
                    tmp.writeBytes(rawBytes)
                    // Verify Android can parse this font before permanently keeping it
                    Typeface.createFromFile(tmp)
                    tmp.copyTo(target, overwrite = true)
                    target.setLastModified(System.currentTimeMillis())
                    imported.add(
                        FontEntry(
                            displayName = AssetRepository.buildFontDisplayName(target.name, false),
                            fontKey = target.absolutePath,
                            category = "My Fonts",
                            filePath = target.absolutePath
                        )
                    )
                } finally {
                    runCatching { tmp.delete() }
                }
            }
        }
        if (imported.isNotEmpty()) {
            AssetRepository.invalidateFontsCache()
        }
        return imported
    }

    private fun detectFontExtension(bytes: ByteArray): String? {
        if (bytes.size < 4) return null
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        return when {
            b0 == 0x4F && b1 == 0x54 && b2 == 0x54 && b3 == 0x4F -> "otf" // "OTTO"
            b0 == 0x74 && b1 == 0x74 && b2 == 0x63 && b3 == 0x66 -> "ttc" // "ttcf"
            b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00 -> "ttf" // TrueType sfnt
            b0 == 0x74 && b1 == 0x72 && b2 == 0x75 && b3 == 0x65 -> "ttf" // "true"
            else -> null
        }
    }

    private fun resolveUriDisplayName(context: Context, uri: Uri): String? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    fun ensureAllFolders(context: Context) {
        runCatching {
            val root = getRootDir(context)
            if (foldersEnsuredRootPath == root.absolutePath && root.exists()) return
            getMyProjectsDir(context)
            getJsonFolderDir(context, JsonFolderType.TEXT_STYLES)
            getJsonFolderDir(context, JsonFolderType.COLORS)
            getJsonFolderDir(context, JsonFolderType.GRADIENTS)
            getZipDir(context)
            getAutoSaveDir(context)
            getMyStickersDir(context)
            getMyFontsDir(context)
            foldersEnsuredRootPath = root.absolutePath
        }
    }

    fun migrateLegacyFilesIfNeeded(context: Context) {
        ensureAllFolders(context)
        val legacyProjectsDir = File(context.filesDir, "projects")
        val targetProjectsDir = getMyProjectsDir(context)
        if (legacyProjectsDir.exists()) {
            val legacyFiles = legacyProjectsDir.listFiles { f ->
                f.isFile && (f.extension.equals(EXT_LEGACY_PROJECT, true) || f.extension.equals(EXT_PROJECT, true))
            }.orEmpty()
            for (src in legacyFiles) {
                val dest = File(targetProjectsDir, "${src.nameWithoutExtension}.$EXT_PROJECT")
                if (!dest.exists()) {
                    runCatching {
                        src.copyTo(dest, overwrite = false)
                        dest.setLastModified(src.lastModified())
                    }
                }
                val legacyThumb = File(legacyProjectsDir, "${src.nameWithoutExtension}.png")
                if (legacyThumb.exists()) {
                    val thumbDest = getThumbnailCacheFile(context, dest)
                    if (!thumbDest.exists()) {
                        runCatching { legacyThumb.copyTo(thumbDest, overwrite = false) }
                    }
                }
            }
        }
        // Also migrate any old app-internal root projects if user later granted root storage permission
        val appExtRoot = context.getExternalFilesDir(null)?.let { File(it, ROOT_FOLDER_NAME) }
        val activeRoot = getRootDir(context)
        if (appExtRoot != null && appExtRoot.exists() && appExtRoot.absolutePath != activeRoot.absolutePath) {
            copyFolderContentsIfMissing(File(appExtRoot, DIR_MY_PROJECTS), getMyProjectsDir(context))
            copyFolderContentsIfMissing(File(appExtRoot, DIR_AUTO_SAVE), getAutoSaveDir(context))
            copyFolderContentsIfMissing(File(appExtRoot, DIR_COLORS), getJsonFolderDir(context, JsonFolderType.COLORS))
            copyFolderContentsIfMissing(File(appExtRoot, DIR_GRADIENTS), getJsonFolderDir(context, JsonFolderType.GRADIENTS))
            copyFolderContentsIfMissing(File(appExtRoot, DIR_MY_TEXT_STYLES), getJsonFolderDir(context, JsonFolderType.TEXT_STYLES))
        }
        context.getSharedPreferences(PREFS_STORAGE, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_MIGRATED_PROJECTS, true).apply()
    }

    private fun copyFolderContentsIfMissing(srcDir: File, dstDir: File) {
        if (!srcDir.exists() || !srcDir.isDirectory) return
        dstDir.mkdirs()
        srcDir.listFiles()?.forEach { src ->
            if (src.isFile) {
                val dst = File(dstDir, src.name)
                if (!dst.exists()) {
                    runCatching {
                        src.copyTo(dst, overwrite = false)
                        dst.setLastModified(src.lastModified())
                    }
                }
            }
        }
    }

    fun sanitizeFileName(raw: String, fallback: String): String {
        val cleaned = raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim('.', ' ')
        return cleaned.ifBlank { fallback }
    }

    // =========================================================================
    // My Projects (.tz) + Duplicate Name Resolution + Import
    // =========================================================================

    fun listProjectFiles(context: Context): List<File> {
        ensureAllFolders(context)
        val dir = getMyProjectsDir(context)
        val rawFiles = dir.listFiles { f ->
            f.isFile && (f.extension.equals(EXT_PROJECT, true) || f.extension.equals(EXT_LEGACY_PROJECT, true))
        }.orEmpty()
        // If both foo.tz and foo.plab exist, prefer .tz
        val byBase = LinkedHashMap<String, File>()
        for (f in rawFiles.sortedByDescending { if (it.extension.equals(EXT_PROJECT, true)) 1 else 0 }) {
            val key = f.nameWithoutExtension.lowercase(Locale.ROOT)
            if (!byBase.containsKey(key)) {
                byBase[key] = f
            }
        }
        return byBase.values.sortedByDescending { it.lastModified() }
    }

    fun findExistingProjectFile(context: Context, projectName: String): File? {
        val safeBase = sanitizeFileName(projectName, "")
        if (safeBase.isEmpty()) return null
        val files = listProjectFiles(context)
        val exactMatch = files.firstOrNull {
            it.nameWithoutExtension.equals(safeBase, ignoreCase = true) ||
                it.nameWithoutExtension.equals(projectName.trim(), ignoreCase = true)
        }
        if (exactMatch != null) return exactMatch
        return files.firstOrNull { f ->
            runCatching {
                val pName = JSONObject(f.readText()).optString("name", "")
                pName.equals(projectName.trim(), ignoreCase = true)
            }.getOrDefault(false)
        }
    }

    private val MY_PROJECT_NUM_REGEX = Regex("^my\\s+project(?:\\s+(\\d+))?$", RegexOption.IGNORE_CASE)

    fun isDefaultProjectName(name: String?): Boolean {
        val t = name.orEmpty().trim()
        return t.isEmpty() ||
            t.equals("Default", ignoreCase = true) ||
            t.equals("Untitled Design", ignoreCase = true) ||
            t.equals("Default project", ignoreCase = true) ||
            t.equals("New Project", ignoreCase = true)
    }

    fun suggestNextDefaultProjectName(
        existingNames: Iterable<String>,
        baseName: String = "My project"
    ): String {
        val takenLower = HashSet<String>()
        var maxNum = 0
        for (raw in existingNames) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val low = trimmed.lowercase(Locale.ROOT)
            takenLower.add(low)
            takenLower.add(sanitizeFileName(trimmed, trimmed).lowercase(Locale.ROOT))
            val m = MY_PROJECT_NUM_REGEX.matchEntire(trimmed)
            if (m != null) {
                val n = m.groupValues.getOrNull(1)?.toIntOrNull() ?: 1
                if (n > maxNum) maxNum = n
            }
        }
        var nextNum = maxOf(1, maxNum + 1)
        while (nextNum < 10_000) {
            val cand = "$baseName $nextNum"
            val low = cand.lowercase(Locale.ROOT)
            val safe = sanitizeFileName(cand, cand).lowercase(Locale.ROOT)
            if (!takenLower.contains(low) && !takenLower.contains(safe)) {
                return cand
            }
            nextNum++
        }
        return "$baseName ${System.currentTimeMillis()}"
    }

    fun suggestNextDefaultProjectName(context: Context, baseName: String = "My project"): String {
        val files = listProjectFiles(context)
        val names = ArrayList<String>(files.size * 2)
        for (f in files) {
            names.add(f.nameWithoutExtension)
            runCatching {
                val jName = JSONObject(f.readText()).optString("name", "").trim()
                if (jName.isNotEmpty()) names.add(jName)
            }
        }
        return suggestNextDefaultProjectName(names, baseName)
    }

    fun generateUniqueCopyName(context: Context, projectName: String): String {
        val trimmed = projectName.trim().ifBlank { "My project" }
        val files = listProjectFiles(context)
        val existingNames = files.mapTo(HashSet(files.size)) {
            it.nameWithoutExtension.lowercase(Locale.ROOT)
        }
        val existingJsonNames = files.mapNotNullTo(HashSet(files.size)) { f ->
            runCatching { JSONObject(f.readText()).optString("name", "").trim().lowercase(Locale.ROOT) }.getOrNull()
        }

        if (MY_PROJECT_NUM_REGEX.matches(trimmed)) {
            val allNames = files.map { it.nameWithoutExtension } + existingJsonNames
            return suggestNextDefaultProjectName(allNames, "My project")
        }

        fun isTaken(candidate: String): Boolean {
            val safe = sanitizeFileName(candidate, candidate).lowercase(Locale.ROOT)
            val low = candidate.lowercase(Locale.ROOT)
            return existingNames.contains(safe) || existingNames.contains(low) || existingJsonNames.contains(low)
        }

        val firstCopy = "$trimmed copy"
        if (!isTaken(firstCopy)) return firstCopy
        var idx = 2
        while (idx < 999) {
            val cand = "$trimmed copy $idx"
            if (!isTaken(cand)) return cand
            idx++
        }
        return "${trimmed}_${System.currentTimeMillis()}"
    }

    fun saveProjectToMyProjects(
        context: Context,
        project: ProjectState,
        targetName: String = project.name,
        existingFileToOverwrite: File? = null
    ): File {
        ensureAllFolders(context)
        val finalName = targetName.trim().ifBlank { "Untitled Design" }
        val updated = project.copy(name = finalName, updatedAt = System.currentTimeMillis())
        val dir = getMyProjectsDir(context)
        val safeBase = sanitizeFileName(finalName, "project_${System.currentTimeMillis()}")
        val outFile = if (existingFileToOverwrite != null) {
            if (existingFileToOverwrite.extension.equals(EXT_PROJECT, true)) {
                existingFileToOverwrite
            } else {
                File(dir, "${existingFileToOverwrite.nameWithoutExtension}.$EXT_PROJECT")
            }
        } else {
            File(dir, "$safeBase.$EXT_PROJECT")
        }
        outFile.writeText(updated.toJson().toString(), Charsets.UTF_8)
        if (existingFileToOverwrite != null && existingFileToOverwrite.absolutePath != outFile.absolutePath) {
            runCatching { existingFileToOverwrite.delete() }
        }
        runCatching {
            val thumbBmp = PixelLabRenderer.renderProjectPreviewBitmap(context, updated, 220)
            saveThumbnailForProject(context, outFile, thumbBmp)
        }
        return outFile
    }

    fun getDisplayedBottomBarProjectPaths(context: Context): Set<String> {
        return getDisplayedBottomBarProjects(context).mapTo(LinkedHashSet()) { it.absolutePath }
    }

    fun getDisplayedBottomBarProjects(context: Context): List<File> {
        val allProjects = listProjectFiles(context)
        if (allProjects.isEmpty()) return emptyList()
        val byPath = LinkedHashMap<String, File>(allProjects.size)
        for (f in allProjects) {
            byPath[f.absolutePath] = f
        }
        val prefs = context.getSharedPreferences(PREFS_STORAGE, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_DISPLAYED_PROJECTS, null)
        val result = ArrayList<File>(MAX_BOTTOM_BAR_PROJECTS)
        val seen = HashSet<String>(MAX_BOTTOM_BAR_PROJECTS)
        if (!raw.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    if (result.size >= MAX_BOTTOM_BAR_PROJECTS) break
                    val p = arr.optString(i)
                    val matched = byPath[p]
                    if (matched != null && seen.add(matched.absolutePath)) {
                        result.add(matched)
                    }
                }
            }
        }
        for (f in allProjects) {
            if (result.size >= MAX_BOTTOM_BAR_PROJECTS) break
            if (seen.add(f.absolutePath)) {
                result.add(f)
            }
        }
        return result.take(MAX_BOTTOM_BAR_PROJECTS)
    }

    fun pinProjectToBottomBar(context: Context, file: File) {
        val allProjects = listProjectFiles(context)
        val byPath = LinkedHashMap<String, File>(allProjects.size)
        for (f in allProjects) {
            byPath[f.absolutePath] = f
        }
        val targetPath = byPath[file.absolutePath]?.absolutePath ?: file.absolutePath
        val prefs = context.getSharedPreferences(PREFS_STORAGE, Context.MODE_PRIVATE)
        val existingRaw = prefs.getString(KEY_DISPLAYED_PROJECTS, null)
        val ordered = ArrayList<String>(MAX_BOTTOM_BAR_PROJECTS)
        ordered.add(targetPath)
        if (!existingRaw.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(existingRaw)
                for (i in 0 until arr.length()) {
                    if (ordered.size >= MAX_BOTTOM_BAR_PROJECTS) break
                    val p = arr.optString(i)
                    if (p.isNotBlank() && p != targetPath && byPath.containsKey(p) && !ordered.contains(p)) {
                        ordered.add(p)
                    }
                }
            }
        }
        for (f in allProjects) {
            if (ordered.size >= MAX_BOTTOM_BAR_PROJECTS) break
            if (!ordered.contains(f.absolutePath)) {
                ordered.add(f.absolutePath)
            }
        }
        val outArr = JSONArray()
        ordered.take(MAX_BOTTOM_BAR_PROJECTS).forEach { outArr.put(it) }
        prefs.edit().putString(KEY_DISPLAYED_PROJECTS, outArr.toString()).commit()
    }

    private fun removePinnedProjectPath(context: Context, path: String) {
        val prefs = context.getSharedPreferences(PREFS_STORAGE, Context.MODE_PRIVATE)
        val existingRaw = prefs.getString(KEY_DISPLAYED_PROJECTS, null) ?: return
        runCatching {
            val arr = JSONArray(existingRaw)
            val next = JSONArray()
            for (i in 0 until arr.length()) {
                val p = arr.optString(i)
                if (p.isNotBlank() && p != path) next.put(p)
            }
            prefs.edit().putString(KEY_DISPLAYED_PROJECTS, next.toString()).commit()
        }
    }

    fun deleteProjectFile(context: Context, file: File) {
        runCatching {
            removePinnedProjectPath(context, file.absolutePath)
            val legacySidecar = File(file.parentFile, "${file.nameWithoutExtension}.png")
            if (legacySidecar.exists()) legacySidecar.delete()
            getThumbnailCacheFile(context, file).delete()
            thumbCache.remove(thumbCacheKey(file))
            file.delete()
        }
    }

    fun isZipBytes(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte()) &&
            (bytes[3] == 0x04.toByte() || bytes[3] == 0x06.toByte())
    }

    fun collectReferencedLocalMediaPaths(project: ProjectState): List<String> {
        val out = LinkedHashSet<String>()
        fun addIfLocal(path: String?) {
            if (!path.isNullOrBlank() && path.startsWith("/")) {
                out.add(path)
            }
        }
        addIfLocal(project.background.imageUri)
        for (ab in project.artboards) {
            addIfLocal(ab.background.imageUri)
        }
        for (layer in project.layers) {
            when (layer) {
                is ImageLayer -> addIfLocal(layer.uriString)
                is TextLayer -> addIfLocal(layer.textureUri)
                is ShapeLayer -> addIfLocal(layer.textureUri)
                else -> Unit
            }
        }
        return out.toList()
    }

    fun rewriteProjectMediaPaths(project: ProjectState, pathMap: Map<String, String>): ProjectState {
        if (pathMap.isEmpty()) return project
        fun mapUri(u: String?): String? = if (u != null) pathMap[u] ?: u else null
        val mappedLayers = project.layers.map { layer ->
            when (layer) {
                is ImageLayer -> {
                    val mapped = pathMap[layer.uriString]
                    if (mapped != null) layer.copy(uriString = mapped) else layer
                }
                is TextLayer -> {
                    val mapped = layer.textureUri?.let { pathMap[it] }
                    if (mapped != null) layer.copy(textureUri = mapped) else layer
                }
                is ShapeLayer -> {
                    val mapped = layer.textureUri?.let { pathMap[it] }
                    if (mapped != null) layer.copy(textureUri = mapped) else layer
                }
                else -> layer
            }
        }
        val mappedArtboards = project.artboards.map { ab ->
            val mappedBg = mapUri(ab.background.imageUri)
            if (mappedBg != ab.background.imageUri) {
                ab.copy(background = ab.background.copy(imageUri = mappedBg))
            } else ab
        }
        val mappedRootBgUri = mapUri(project.background.imageUri)
        val mappedRootBg = if (mappedRootBgUri != project.background.imageUri) {
            project.background.copy(imageUri = mappedRootBgUri)
        } else project.background

        return project.copy(
            background = mappedRootBg,
            artboards = mappedArtboards,
            layers = mappedLayers
        )
    }

    fun buildPortableTzBytes(project: ProjectState, readFileBytes: (String) -> ByteArray?): ByteArray {
        val localPaths = collectReferencedLocalMediaPaths(project)
        val pathToAsset = LinkedHashMap<String, String>(localPaths.size)
        val assetEntries = ArrayList<Pair<String, ByteArray>>(localPaths.size)
        var assetIdx = 0
        for (path in localPaths) {
            val rawBytes = readFileBytes(path) ?: continue
            val rawName = path.substringAfterLast('/').ifBlank { "asset_${assetIdx}.png" }
            val cleanName = sanitizeFileName(rawName.substringBeforeLast('.'), "asset_$assetIdx")
            val ext = rawName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                .takeIf { it.isNotBlank() && it.length <= 8 } ?: "png"
            val entryPath = "media/asset_${assetIdx}_${cleanName}.$ext"
            pathToAsset[path] = "tz_asset://$entryPath"
            assetEntries.add(entryPath to rawBytes)
            assetIdx++
        }
        val portableProject = rewriteProjectMediaPaths(project, pathToAsset)
        val jsonBytes = portableProject.toJson().toString().toByteArray(Charsets.UTF_8)
        val baos = ByteArrayOutputStream(jsonBytes.size + 4096)
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("project.json"))
            zos.write(jsonBytes)
            zos.closeEntry()
            for ((entryName, bytes) in assetEntries) {
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(bytes)
                zos.closeEntry()
            }
            zos.finish()
        }
        return baos.toByteArray()
    }

    fun readProjectStateFromBytes(
        context: Context?,
        bytes: ByteArray,
        extractAssetsToLocalDir: Boolean = true
    ): ProjectState {
        if (!isZipBytes(bytes)) {
            return ProjectState.fromJson(JSONObject(String(bytes, Charsets.UTF_8)))
        }
        var projectJsonText: String? = null
        val extractedAssets = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val entryBytes = zis.readBytes()
                    if (entry.name == "project.json") {
                        projectJsonText = String(entryBytes, Charsets.UTF_8)
                    } else if (entry.name.startsWith("media/") && extractAssetsToLocalDir) {
                        extractedAssets.add(entry.name to entryBytes)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        val jsonStr = projectJsonText ?: throw IllegalStateException("Missing project.json in .tz archive")
        val parsed = ProjectState.fromJson(JSONObject(jsonStr))
        if (!extractAssetsToLocalDir || context == null || extractedAssets.isEmpty()) {
            return parsed
        }
        val mediaDir = File(context.filesDir, "media").apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        val restoreMap = HashMap<String, String>(extractedAssets.size)
        for ((entryName, assetBytes) in extractedAssets) {
            val rawLeaf = entryName.substringAfterLast('/')
            val stem = sanitizeFileName(rawLeaf.substringBeforeLast('.'), "media")
            val ext = rawLeaf.substringAfterLast('.', "").lowercase(Locale.ROOT)
                .takeIf { it.isNotBlank() && it.length <= 8 } ?: "png"
            val seq = MediaImportHelper.nextSequenceId()
            val target = File(mediaDir, "imp_${stamp}_${seq}_${stem}.$ext")
            FileOutputStream(target).use { out -> out.write(assetBytes) }
            restoreMap["tz_asset://$entryName"] = target.absolutePath
        }
        return rewriteProjectMediaPaths(parsed, restoreMap)
    }

    fun readProjectStateFromFile(context: Context?, file: File, extractAssetsToLocalDir: Boolean = true): ProjectState {
        return readProjectStateFromBytes(context, file.readBytes(), extractAssetsToLocalDir)
    }

    fun readProjectMetaFromFile(file: File): Triple<String, Int, Int>? {
        return runCatching {
            val bytes = file.readBytes()
            val jsonStr = if (isZipBytes(bytes)) {
                var found: String? = null
                ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name == "project.json") {
                            found = String(zis.readBytes(), Charsets.UTF_8)
                            break
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                found ?: return null
            } else {
                String(bytes, Charsets.UTF_8)
            }
            val obj = JSONObject(jsonStr)
            val pName = obj.optString("name").ifBlank { file.nameWithoutExtension }
            val w = obj.optInt("width", 1280)
            val h = obj.optInt("height", 1280)
            val lCount = obj.optJSONArray("layers")?.length() ?: 0
            Triple("$pName\u0000$w", h, lCount)
        }.getOrNull()
    }

    fun exportPortableTzToCacheFile(context: Context, projectFile: File): File {
        val project = readProjectStateFromFile(context, projectFile, extractAssetsToLocalDir = true)
        val tzBytes = buildPortableTzBytes(project) { path ->
            runCatching {
                val f = File(path)
                if (f.exists() && f.isFile) f.readBytes() else null
            }.getOrNull()
        }
        val shareDir = File(context.cacheDir, "shared_tz").apply { mkdirs() }
        val safeBase = sanitizeFileName(project.name, projectFile.nameWithoutExtension.ifBlank { "project" })
        val outFile = File(shareDir, "$safeBase.$EXT_PROJECT")
        outFile.writeBytes(tzBytes)
        return outFile
    }

    fun importProjectFromBytes(context: Context, bytes: ByteArray, fallbackName: String? = null): ProjectState {
        val parsed = readProjectStateFromBytes(context, bytes, extractAssetsToLocalDir = true)
        val candidateName = parsed.name.takeIf { it.isNotBlank() && it != "Untitled Design" }
            ?: fallbackName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
            ?: "Imported Project"
        val uniqueName = if (findExistingProjectFile(context, candidateName) != null) {
            generateUniqueCopyName(context, candidateName)
        } else {
            candidateName
        }
        val toSave = parsed.copy(name = uniqueName, updatedAt = System.currentTimeMillis())
        saveProjectToMyProjects(context, toSave, uniqueName)
        return toSave
    }

    fun importProjectFromRawText(context: Context, rawText: String, fallbackName: String? = null): ProjectState {
        return importProjectFromBytes(context, rawText.toByteArray(Charsets.UTF_8), fallbackName)
    }

    // =========================================================================
    // Thumbnail Caching (Anti-Flicker)
    // =========================================================================

    private fun thumbCacheKey(file: File): String = "${file.absolutePath}:${file.lastModified()}"

    private fun getThumbnailCacheFile(context: Context, projectFile: File): File {
        val dir = File(context.filesDir, "project_thumbs").apply { mkdirs() }
        val hash = projectFile.absolutePath.hashCode().toUInt().toString(16)
        return File(dir, "${sanitizeFileName(projectFile.nameWithoutExtension, "p")}_${hash}.png")
    }

    fun getCachedThumbnail(file: File): Bitmap? {
        val bmp = thumbCache.get(thumbCacheKey(file)) ?: return null
        return if (!bmp.isRecycled) bmp else null
    }

    fun getCachedPresetThumb(uri: String): Bitmap? {
        val bmp = presetThumbCache.get(uri) ?: return null
        return if (!bmp.isRecycled) bmp else null
    }

    fun putCachedPresetThumb(uri: String, bmp: Bitmap) {
        if (!bmp.isRecycled) {
            presetThumbCache.put(uri, bmp)
        }
    }

    fun saveThumbnailForProject(context: Context, projectFile: File, bmp: Bitmap) {
        if (bmp.isRecycled) return
        val thumbFile = getThumbnailCacheFile(context, projectFile)
        runCatching {
            FileOutputStream(thumbFile).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
            }
            thumbFile.setLastModified(projectFile.lastModified())
        }
        thumbCache.put(thumbCacheKey(projectFile), bmp)
    }

    fun loadOrRenderThumbnail(context: Context, projectFile: File): Bitmap? {
        getCachedThumbnail(projectFile)?.let { return it }

        val thumbFile = getThumbnailCacheFile(context, projectFile)
        if (thumbFile.exists() && thumbFile.lastModified() >= projectFile.lastModified()) {
            BitmapFactory.decodeFile(thumbFile.absolutePath)?.let { decoded ->
                thumbCache.put(thumbCacheKey(projectFile), decoded)
                return decoded
            }
        }

        // Legacy sidecar support
        val legacyThumb = File(projectFile.parentFile, "${projectFile.nameWithoutExtension}.png")
        if (legacyThumb.exists() && legacyThumb.lastModified() >= projectFile.lastModified()) {
            BitmapFactory.decodeFile(legacyThumb.absolutePath)?.let { decoded ->
                thumbCache.put(thumbCacheKey(projectFile), decoded)
                return decoded
            }
        }

        return runCatching {
            val proj = readProjectStateFromFile(context, projectFile, extractAssetsToLocalDir = false)
            val bmp = PixelLabRenderer.renderProjectPreviewBitmap(context, proj, 220)
            saveThumbnailForProject(context, projectFile, bmp)
            bmp
        }.getOrNull()
    }

    // =========================================================================
    // Auto Save & Auto Save History (.tz snapshots)
    // =========================================================================

    @Synchronized
    fun writeAutoSaveSnapshot(context: Context, snapshotJson: String, forceHistory: Boolean = false) {
        runCatching {
            File(context.filesDir, "autosave.tz").writeText(snapshotJson, Charsets.UTF_8)
        }
        val hash = snapshotJson.hashCode()
        val now = System.currentTimeMillis()
        val elapsed = now - lastAutoSaveHistoryTimeMs
        val dir = getAutoSaveDir(context)
        val hasAnyHistory = if (knownHasAutoSaveHistory) {
            true
        } else {
            val found = dir.listFiles { f -> f.isFile && f.extension.equals(EXT_PROJECT, true) }?.isNotEmpty() == true
            if (found) knownHasAutoSaveHistory = true
            found
        }
        val shouldRecordHistory = forceHistory || !hasAnyHistory || (hash != lastAutoSaveHash && elapsed >= 4500L)
        if (shouldRecordHistory && hash != lastAutoSaveHash) {
            lastAutoSaveHash = hash
            lastAutoSaveHistoryTimeMs = now
            runCatching {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(now))
                var outFile = File(dir, "AutoSave_${stamp}.$EXT_PROJECT")
                var suffix = 1
                while (outFile.exists()) {
                    outFile = File(dir, "AutoSave_${stamp}_${suffix}.$EXT_PROJECT")
                    suffix++
                }
                outFile.writeText(snapshotJson, Charsets.UTF_8)
                outFile.setLastModified(now)
                knownHasAutoSaveHistory = true
                pruneAutoSaveHistory(context, dir)
            }
        }
    }

    private fun deleteProjectArtifacts(context: Context?, file: File) {
        runCatching {
            val legacySidecar = File(file.parentFile, "${file.nameWithoutExtension}.png")
            if (legacySidecar.exists()) legacySidecar.delete()
            if (context != null) {
                getThumbnailCacheFile(context, file).delete()
            }
            thumbCache.remove(thumbCacheKey(file))
            file.delete()
        }
    }

    internal fun sortAutoSaveFilesNewestFirst(files: List<File>): List<File> {
        return files.sortedWith(
            compareByDescending<File> { it.lastModified() }
                .thenByDescending { it.name }
        )
    }

    internal fun selectExpiredAutoSaveFilesFifo(
        files: List<File>,
        maxEntries: Int = MAX_AUTO_SAVE_FILES
    ): List<File> {
        val sorted = sortAutoSaveFilesNewestFirst(files)
        return if (sorted.size > maxEntries) sorted.drop(maxEntries) else emptyList()
    }

    private fun pruneAutoSaveHistory(context: Context?, dir: File) {
        val rawFiles = dir.listFiles { f ->
            f.isFile && (f.extension.equals(EXT_PROJECT, true) || f.extension.equals(EXT_LEGACY_PROJECT, true))
        }?.toList() ?: return
        selectExpiredAutoSaveFilesFifo(rawFiles, MAX_AUTO_SAVE_FILES).forEach { oldFile ->
            deleteProjectArtifacts(context, oldFile)
        }
    }

    fun listAutoSaveEntries(context: Context): List<AutoSaveEntry> {
        ensureAllFolders(context)
        val dir = getAutoSaveDir(context)
        pruneAutoSaveHistory(context, dir)
        val rawFiles = dir.listFiles { f ->
            f.isFile && (f.extension.equals(EXT_PROJECT, true) || f.extension.equals(EXT_LEGACY_PROJECT, true))
        }?.toList().orEmpty()
        val files = sortAutoSaveFilesNewestFirst(rawFiles).take(MAX_AUTO_SAVE_FILES)
        knownHasAutoSaveHistory = files.isNotEmpty()
        return files.map { f ->
            runCatching {
                val obj = JSONObject(f.readText())
                AutoSaveEntry(
                    file = f,
                    projectName = obj.optString("name").ifBlank { f.nameWithoutExtension },
                    width = obj.optInt("width", 1280),
                    height = obj.optInt("height", 1280),
                    layerCount = obj.optJSONArray("layers")?.length() ?: 0,
                    timestamp = f.lastModified()
                )
            }.getOrElse {
                AutoSaveEntry(f, f.nameWithoutExtension, 1280, 1280, 0, f.lastModified())
            }
        }
    }

    fun deleteAutoSaveFile(context: Context, file: File) {
        deleteProjectArtifacts(context, file)
        val remaining = getAutoSaveDir(context).listFiles { f ->
            f.isFile && (f.extension.equals(EXT_PROJECT, true) || f.extension.equals(EXT_LEGACY_PROJECT, true))
        }?.isNotEmpty() == true
        knownHasAutoSaveHistory = remaining
    }

    fun clearAutoSaveHistory(context: Context) {
        getAutoSaveDir(context).listFiles()?.forEach { file ->
            deleteProjectArtifacts(context, file)
        }
        lastAutoSaveHash = 0
        knownHasAutoSaveHistory = false
    }

    // =========================================================================
    // JSON Files (Colors, Gradients, My Text Styles) & Saved Images
    // =========================================================================

    fun listJsonFiles(context: Context, type: JsonFolderType): List<File> {
        ensureAllFolders(context)
        val dir = getJsonFolderDir(context, type)
        return dir.listFiles { f -> f.isFile && f.extension.equals("json", true) }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    fun saveJsonToFolder(
        context: Context,
        type: JsonFolderType,
        rawFileName: String,
        jsonContent: String
    ): File? {
        ensureAllFolders(context)
        val safeBase = sanitizeFileName(rawFileName.removeSuffix(".json"), "${type.name.lowercase(Locale.ROOT)}_${System.currentTimeMillis()}")
        val fileName = "$safeBase.json"
        val dir = getJsonFolderDir(context, type)
        val outFile = File(dir, fileName)
        val directOk = runCatching {
            outFile.writeText(jsonContent, Charsets.UTF_8)
            true
        }.getOrDefault(false)

        // If external root wasn't directly writable, also publish to Documents/TZ Photo Edit/<Folder>
        if (!hasDirectRootStorageAccess(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$ROOT_FOLDER_NAME/${type.folderName}")
                }
                val uri = context.contentResolver.insert(MediaStore.Files.getContentUri("external"), values)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(jsonContent.toByteArray(Charsets.UTF_8))
                    }
                }
            }
        }
        return if (directOk) outFile else null
    }

    fun saveExportedBitmap(
        context: Context,
        bmp: Bitmap,
        isPng: Boolean,
        fileNameBase: String? = null
    ): Pair<Boolean, String> {
        ensureAllFolders(context)
        val ext = if (isPng) "png" else "jpg"
        val mime = if (isPng) "image/png" else "image/jpeg"
        val format = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val base = fileNameBase?.let { sanitizeFileName(it, "TZ_$stamp") } ?: "TZ_$stamp"
        val fileName = "$base.$ext"

        // 1. Write directly into root TZ Photo Edit/ directory (never in a Saved Images subfolder)
        val rootDir = getRootDir(context)
        val localSaved = runCatching {
            val outFile = File(rootDir, fileName)
            FileOutputStream(outFile).use { out -> bmp.compress(format, 100, out) }
            true
        }.getOrDefault(false)

        // 2. Register in MediaStore / Gallery directly under Pictures/TZ Photo Edit (no extra subfolder)
        val gallerySaved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$ROOT_FOLDER_NAME")
                }
                val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching false
                val ok = context.contentResolver.openOutputStream(uri)?.use { out ->
                    bmp.compress(format, 100, out)
                } ?: false
                if (!ok) runCatching { context.contentResolver.delete(uri, null, null) }
                ok
            } else {
                @Suppress("DEPRECATION")
                val pics = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), ROOT_FOLDER_NAME)
                if (pics.exists() || pics.mkdirs()) {
                    val f = File(pics, fileName)
                    FileOutputStream(f).use { out -> bmp.compress(format, 100, out) }
                    true
                } else false
            }
        }.getOrDefault(false)

        val ok = localSaved || gallerySaved
        val msg = if (ok) "Saved to $ROOT_FOLDER_NAME/" else "Failed to save image"
        return ok to msg
    }

    fun saveExportedSvg(
        context: Context,
        svgContent: String,
        fileNameBase: String? = null
    ): Pair<Boolean, String> {
        ensureAllFolders(context)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val base = fileNameBase?.let { sanitizeFileName(it, "TZ_$stamp") } ?: "TZ_$stamp"
        val fileName = "$base.svg"

        val rootDir = getRootDir(context)
        val localSaved = runCatching {
            File(rootDir, fileName).writeText(svgContent, Charsets.UTF_8)
            true
        }.getOrDefault(false)

        val docsSaved = if (!hasDirectRootStorageAccess(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/svg+xml")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$ROOT_FOLDER_NAME")
                }
                val uri = context.contentResolver.insert(MediaStore.Files.getContentUri("external"), values)
                    ?: return@runCatching false
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(svgContent.toByteArray(Charsets.UTF_8))
                } ?: return@runCatching false
                true
            }.getOrDefault(false)
        } else false

        val ok = localSaved || docsSaved
        val msg = if (ok) "Saved $fileName to $ROOT_FOLDER_NAME/" else "Failed to save SVG"
        return ok to msg
    }

    fun saveExportedZip(
        context: Context,
        zipFileNameBase: String,
        entries: List<Pair<String, ByteArray>>
    ): Pair<Boolean, String> {
        ensureAllFolders(context)
        if (entries.isEmpty()) return false to "Nothing to archive"
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val base = sanitizeFileName(zipFileNameBase, "TZ_Artboards_$stamp")
        val fileName = "$base.zip"

        fun writeZipTo(stream: java.io.OutputStream) {
            ZipOutputStream(stream).use { zos ->
                for ((entryName, bytes) in entries) {
                    zos.putNextEntry(ZipEntry(entryName))
                    zos.write(bytes)
                    zos.closeEntry()
                }
                zos.finish()
            }
        }

        // Write strictly inside TZ Photo Edit/ZIP/ (never cluttering Download)
        val zipDir = getZipDir(context)
        val localSaved = runCatching {
            val outFile = File(zipDir, fileName)
            FileOutputStream(outFile).use { out -> writeZipTo(out) }
            outFile.exists() && outFile.length() > 0L
        }.getOrDefault(false)

        // If external root isn't directly writable, publish to Documents/TZ Photo Edit/ZIP/ instead of Downloads
        val scopedDocsSaved = if (!hasDirectRootStorageAccess(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$ROOT_FOLDER_NAME/$DIR_ZIP")
                }
                val uri = context.contentResolver.insert(MediaStore.Files.getContentUri("external"), values)
                    ?: return@runCatching false
                context.contentResolver.openOutputStream(uri)?.use { out -> writeZipTo(out) }
                    ?: return@runCatching false
                true
            }.getOrDefault(false)
        } else false

        val ok = localSaved || scopedDocsSaved
        val msg = if (ok) "Saved $fileName to $ROOT_FOLDER_NAME/$DIR_ZIP/" else "Failed to save ZIP archive"
        return ok to msg
    }
}
