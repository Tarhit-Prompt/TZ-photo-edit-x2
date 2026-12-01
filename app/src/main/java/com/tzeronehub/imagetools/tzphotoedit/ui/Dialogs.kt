package com.tzeronehub.imagetools.tzphotoedit.ui

import android.content.Context
import android.graphics.Bitmap
import com.tzeronehub.imagetools.tzphotoedit.model.AdvanceSizeSettings
import com.tzeronehub.imagetools.tzphotoedit.model.AppStorageManager
import com.tzeronehub.imagetools.tzphotoedit.model.AssetTextStyle
import com.tzeronehub.imagetools.tzphotoedit.model.GradientFill
import com.tzeronehub.imagetools.tzphotoedit.model.ProjectState
import com.tzeronehub.imagetools.tzphotoedit.model.SavedTextStyle
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.ArtboardDialogs
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.DialogUiHelpers
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.ExportAndSizeDialogs
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.ProjectsManagerDialogs
import com.tzeronehub.imagetools.tzphotoedit.ui.dialogs.StylesBrowserDialog
import java.io.File

object Dialogs {

    fun showColorPickerDialog(
        context: Context,
        initialColor: Int,
        project: ProjectState? = null,
        allowImportExport: Boolean = false,
        initialEnabled: Boolean = true,
        onDisable: (() -> Unit)? = null,
        onLiveChange: ((Int) -> Unit)? = null,
        onCancel: (() -> Unit)? = null,
        onConfirm: (Int) -> Unit
    ) = ColorAndGradientDialogs.showColorPickerDialog(
        context = context,
        initialColor = initialColor,
        project = project,
        allowImportExport = allowImportExport,
        initialEnabled = initialEnabled,
        onDisable = onDisable,
        onLiveChange = onLiveChange,
        onCancel = onCancel,
        onConfirm = onConfirm
    )

    fun showTextEditorDialog(
        context: Context,
        initialText: String,
        onConfirm: (String) -> Unit
    ) = DialogUiHelpers.showTextEditorDialog(context, initialText, onConfirm)

    fun showFontPickerDialog(
        context: Context,
        currentFont: String,
        sampleText: String,
        onSelect: (String) -> Unit
    ) = DialogUiHelpers.showFontPickerDialog(context, currentFont, sampleText, onSelect)

    fun showGradientMakerDialog(
        context: Context,
        initial: GradientFill,
        project: ProjectState? = null,
        allowImportExport: Boolean = false,
        onLiveChange: ((GradientFill) -> Unit)? = null,
        onCancel: (() -> Unit)? = null,
        onConfirm: (GradientFill) -> Unit
    ) = ColorAndGradientDialogs.showGradientMakerDialog(
        context = context,
        initial = initial,
        project = project,
        allowImportExport = allowImportExport,
        onLiveChange = onLiveChange,
        onCancel = onCancel,
        onConfirm = onConfirm
    )

    fun showImageSizeDialog(
        context: Context,
        currentW: Int,
        currentH: Int,
        onConfirm: (Int, Int) -> Unit
    ) = ExportAndSizeDialogs.showImageSizeDialog(context, currentW, currentH, onConfirm)

    fun showAddArtboardDialog(
        context: Context,
        fitWidth: Int,
        fitHeight: Int,
        onConfirm: (Int, Int) -> Unit
    ) = ArtboardDialogs.showAddArtboardDialog(context, fitWidth, fitHeight, onConfirm)

    fun showExportDialog(
        context: Context,
        project: ProjectState,
        initialExportScope: Int = 0,
        onAdvanceSettingsUpdated: ((AdvanceSizeSettings) -> Unit)? = null
    ) = ExportAndSizeDialogs.showExportDialog(context, project, initialExportScope, onAdvanceSettingsUpdated)

    fun loadProjectThumbnail(context: Context, projectFile: File): Bitmap? =
        ProjectsManagerDialogs.loadProjectThumbnail(context, projectFile)

    fun showSaveProjectDialog(context: Context, project: ProjectState, onSaved: (String) -> Unit) =
        ExportAndSizeDialogs.showSaveProjectDialog(context, project, onSaved)

    fun showProjectsDialog(
        context: Context,
        onRequestImportProject: ((onImported: (ProjectState) -> Unit) -> Unit)? = null,
        onDisplayedProjectsChanged: (() -> Unit)? = null,
        onLoadProject: (ProjectState) -> Unit
    ) = ProjectsManagerDialogs.showProjectsDialog(
        context = context,
        onRequestImportProject = onRequestImportProject,
        onDisplayedProjectsChanged = onDisplayedProjectsChanged,
        onLoadProject = onLoadProject
    )

    fun showAutoSaveHistoryDialog(
        context: Context,
        onRestoreProject: (ProjectState) -> Unit,
        onSwitchToProjects: (() -> Unit)? = null
    ) = ProjectsManagerDialogs.showAutoSaveHistoryDialog(context, onRestoreProject, onSwitchToProjects)

    fun showExportJsonConfirmDialog(
        context: Context,
        title: String,
        defaultFileNameBase: String,
        folderType: AppStorageManager.JsonFolderType,
        jsonContent: String,
        onExported: ((File?) -> Unit)? = null
    ) = ExportAndSizeDialogs.showExportJsonConfirmDialog(
        context, title, defaultFileNameBase, folderType, jsonContent, onExported
    )

    fun showImportJsonSourceDialog(
        context: Context,
        title: String,
        folderType: AppStorageManager.JsonFolderType,
        onJsonLoaded: (String) -> Unit
    ) = ExportAndSizeDialogs.showImportJsonSourceDialog(context, title, folderType, onJsonLoaded)

    fun showConfirmDialog(
        context: Context,
        title: String,
        message: String,
        onConfirm: () -> Unit
    ) = DialogUiHelpers.showConfirmDialog(context, title, message, onConfirm)

    fun showStylesDialog(
        context: Context,
        project: ProjectState,
        onApplySavedStyle: (SavedTextStyle) -> Unit,
        onApplyAssetStyle: (AssetTextStyle) -> Unit,
        onRequestImportStyles: (onImported: (List<SavedTextStyle>) -> Unit) -> Unit,
        onRequestExportStyles: (List<SavedTextStyle>) -> Unit
    ) = StylesBrowserDialog.showStylesDialog(
        context, project, onApplySavedStyle, onApplyAssetStyle, onRequestImportStyles, onRequestExportStyles
    )
}
