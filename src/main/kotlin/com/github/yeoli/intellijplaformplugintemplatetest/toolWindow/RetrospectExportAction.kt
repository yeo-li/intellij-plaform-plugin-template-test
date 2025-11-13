package com.github.yeoli.intellijplaformplugintemplatetest.toolWindow

import com.github.yeoli.intellijplaformplugintemplatetest.export.RetrospectExportMode
import com.github.yeoli.intellijplaformplugintemplatetest.export.RetrospectExportPipeline
import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import java.awt.datatransfer.StringSelection

class RetrospectExportAction(
    private val project: Project
) : DumbAwareAction(
    "Export Retrospective",
    "Export retrospective notes in Developer / Writer / AI modes",
    AllIcons.Actions.Download
) {

    override fun actionPerformed(e: AnActionEvent) {
        val mode = askMode() ?: run {
            notify("Export cancelled.", NotificationType.WARNING)
            return
        }
        val pipeline = RetrospectExportPipeline(project)
        val payload = pipeline.buildPayload(mode)

        CopyPasteManager.getInstance().setContents(StringSelection(payload.content))

        val descriptor = FileSaverDescriptor(
            "Export Retrospective",
            "Choose where to save the ${mode.name.lowercase()} export.",
            payload.fileExtension
        )
        val dialog = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project)
        val wrapper = dialog.save(null as VirtualFile?, payload.defaultFileName)

        if (wrapper == null) {
            notify("Export cancelled. ${mode.label()} output copied to clipboard.", NotificationType.WARNING)
            return
        }

        try {
            FileUtil.writeToFile(wrapper.file, payload.content)
            wrapper.virtualFile?.refresh(false, false)
            notify("Saved ${mode.label()} export to ${wrapper.file.path} and copied to clipboard.")
        } catch (ex: Exception) {
            notify("Failed to save file: ${ex.message}", NotificationType.ERROR)
        }
    }

    private fun askMode(): RetrospectExportMode? {
        val optionLabels = MODE_OPTIONS.map { it.second }.toTypedArray()
        val defaultSelection = optionLabels[0]
        val choiceIndex = Messages.showChooseDialog(
            project,
            "Select export mode:",
            "Retrospective Export",
            null,
            optionLabels,
            defaultSelection
        )
        if (choiceIndex < 0 || choiceIndex >= MODE_OPTIONS.size) return null
        return MODE_OPTIONS[choiceIndex].first
    }

    private fun notify(message: String, type: NotificationType = NotificationType.INFORMATION) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            ?.createNotification("Retrospective Export", message, type)
            ?.notify(project)
    }

    companion object {
        private const val NOTIFICATION_GROUP_ID = "YeoliRetrospectNotifications"
        private val MODE_OPTIONS = listOf(
            RetrospectExportMode.WRITER to "Writer (Markdown)",
            RetrospectExportMode.DEVELOPER to "Developer (XML)",
            RetrospectExportMode.AI to "AI (JSON)"
        )

        private fun RetrospectExportMode.label(): String = when (this) {
            RetrospectExportMode.WRITER -> "Writer mode"
            RetrospectExportMode.DEVELOPER -> "Developer mode"
            RetrospectExportMode.AI -> "AI mode"
        }
    }
}
