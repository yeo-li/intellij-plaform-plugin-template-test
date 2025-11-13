package com.github.yeoli.intellijplaformplugintemplatetest.toolWindow

import com.github.yeoli.intellijplaformplugintemplatetest.export.RetrospectExportPipeline
import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectRecord
import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import java.awt.datatransfer.StringSelection
import javax.swing.Icon

class RetrospectExportAction(
    private val project: Project,
    private val recordsProvider: (() -> List<RetrospectRecord>)? = null,
    actionText: String = "Download JSON",
    actionDescription: String = "Download retrospective notes as JSON",
    icon: Icon = AllIcons.Actions.Download
) : DumbAwareAction(actionText, actionDescription, icon) {

    override fun actionPerformed(e: AnActionEvent) {
        val recordsOverride = recordsProvider?.invoke()
        if (recordsProvider != null && (recordsOverride == null || recordsOverride.isEmpty())) {
            notify("No notes selected to export.", NotificationType.WARNING)
            return
        }
        val pipeline = RetrospectExportPipeline(project)
        val payload = pipeline.buildPayload(recordsOverride)

        CopyPasteManager.getInstance().setContents(StringSelection(payload.content))

        val descriptor = FileSaverDescriptor(
            "Download Retrospective JSON",
            "Choose where to save the retrospective export.",
            payload.fileExtension
        )
        val dialog = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project)
        val wrapper = dialog.save(null as VirtualFile?, payload.defaultFileName)

        if (wrapper == null) {
            notify("Download cancelled. JSON remains copied to clipboard.", NotificationType.WARNING)
            return
        }

        try {
            FileUtil.writeToFile(wrapper.file, payload.content)
            wrapper.virtualFile?.refresh(false, false)
            notify("Saved retrospective JSON to ${wrapper.file.path} and copied to clipboard.")
        } catch (ex: Exception) {
            notify("Failed to save file: ${ex.message}", NotificationType.ERROR)
        }
    }

    override fun update(e: AnActionEvent) {
        super.update(e)
        if (recordsProvider != null) {
            e.presentation.isEnabled = recordsProvider.invoke().isNotEmpty()
        }
    }

    private fun notify(message: String, type: NotificationType = NotificationType.INFORMATION) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            ?.createNotification("Retrospective Export", message, type)
            ?.notify(project)
    }

    companion object {
        private const val NOTIFICATION_GROUP_ID = "YeoliRetrospectNotifications"
    }
}
