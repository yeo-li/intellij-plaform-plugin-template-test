package com.github.yeoli.intellijplaformplugintemplatetest.actions

import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectRecord
import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectStorageService
import com.github.yeoli.intellijplaformplugintemplatetest.util.RetrospectGitUtil
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.time.LocalDateTime
import javax.swing.JComponent
import javax.swing.JPanel

class OpenRetrospectInputAction : AnAction() {

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val dialog = QuickCaptureDialog(project)
        if (!dialog.showAndGet()) return
        val comment = dialog.comment.trim()
        if (comment.isEmpty()) {
            return
        }
        val editor = FileEditorManager.getInstance(project).selectedTextEditor
        val record = editor?.takeIf { it.selectionModel.hasSelection() }
            ?.let { createRecordFromSelection(project, it, comment) }
            ?: createGeneralRecord(project, editor, comment)
        RetrospectStorageService.getInstance(project).addRecord(record)
        openToolWindow(project)
    }

    private fun createRecordFromSelection(project: Project, editor: Editor, comment: String): RetrospectRecord? {
        val virtualFile = FileDocumentManager.getInstance().getFile(editor.document)
            ?: run {
                Messages.showWarningDialog(project, "File must be saved before capturing a DevLog entry.", "Unable To Capture")
                return null
            }
        val selectionModel = editor.selectionModel
        val selectedSnippet = selectionModel.selectedText ?: ""
        val (visibleStart, visibleEnd) = editor.visibleLogicalLineRange()
        return RetrospectRecord(
            timestamp = LocalDateTime.now().toString(),
            commitHash = RetrospectGitUtil.currentCommitHash(project),
            filePath = virtualFile.path,
            fullCodeSnapshot = editor.document.text,
            selectedSnippet = selectedSnippet,
            comment = comment,
            caretOffset = editor.caretModel.offset,
            selectionStart = selectionModel.selectionStart,
            selectionEnd = selectionModel.selectionEnd,
            visibleStartLine = visibleStart,
            visibleEndLine = visibleEnd
        )
    }

    private fun createGeneralRecord(project: Project, editor: Editor?, comment: String): RetrospectRecord =
        RetrospectRecord(
            timestamp = LocalDateTime.now().toString(),
            commitHash = editor?.project?.let { RetrospectGitUtil.currentCommitHash(it) },
            filePath = editor?.virtualFile?.path ?: "",
            comment = comment
        )

    private fun Editor.visibleLogicalLineRange(): Pair<Int, Int> {
        val visibleArea = scrollingModel.visibleArea
        val startVisual = yToVisualLine(visibleArea.y).coerceAtLeast(0)
        val endVisual = yToVisualLine(visibleArea.y + visibleArea.height).coerceAtLeast(startVisual)
        val logicalStart = visualToLogicalPosition(com.intellij.openapi.editor.VisualPosition(startVisual, 0)).line
        val logicalEnd = visualToLogicalPosition(com.intellij.openapi.editor.VisualPosition(endVisual, 0)).line
        return logicalStart to logicalEnd
    }

    private fun openToolWindow(project: Project) {
        val manager = ToolWindowManager.getInstance(project)
        val window = manager.getToolWindow("MyToolWindow") ?: return
        window.activate(null, true)
    }

    private class QuickCaptureDialog(project: Project) : DialogWrapper(project) {
        private val textArea = JBTextArea(6, 40).apply {
            lineWrap = true
            wrapStyleWord = true
            border = JBUI.Borders.empty(8)
        }

        val comment: String
            get() = textArea.text

        init {
            title = "Quick DevLog Entry"
            init()
        }

        override fun createCenterPanel(): JComponent =
            JPanel(BorderLayout()).apply {
                border = JBUI.Borders.empty(12)
                add(textArea, BorderLayout.CENTER)
            }
    }
}
