package com.github.yeoli.intellijplaformplugintemplatetest.toolWindow

import com.github.yeoli.intellijplaformplugintemplatetest.comment.RetrospectCommentHandler
import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectRecord
import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectStorageService
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.Disposable
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JSplitPane
import javax.swing.JTextArea

class MyToolWindowFactory : ToolWindowFactory {

    init {
        thisLogger().warn("Instantiate only the code you really need for production.")
    }

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val retrospectPanel = RetrospectPanel(project, toolWindow.disposable)
        val content = ContentFactory.getInstance().createContent(retrospectPanel.component, "Retrospects", false)
        toolWindow.contentManager.addContent(content)
    }

    override fun shouldBeAvailable(project: Project) = true

    private class RetrospectPanel(
        private val project: Project,
        private val parentDisposable: Disposable
    ) {
        private val storage = RetrospectStorageService.getInstance(project)
        private val listModel = DefaultListModel<String>()
        private val list = JBList(listModel)
        private val detailArea = JTextArea("Select a retrospective to view its details.").apply {
            lineWrap = true
            wrapStyleWord = true
            isEditable = false
            border = JBUI.Borders.empty(8)
        }
        private val addButton = JButton("Add Retrospect (⌘+Shift+R)").apply {
            toolTipText = "Select text in the editor, then click to add a retrospective note."
            addActionListener { openCommentPopupFromToolWindow() }
        }
        private val deleteButton = JButton("Delete Selected").apply {
            isEnabled = false
            toolTipText = "Remove the selected retrospective entry."
            addActionListener { deleteSelectedRecord() }
        }
        private val header = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            border = JBUI.Borders.emptyBottom(8)
            add(JBLabel("Recorded retrospectives"), BorderLayout.WEST)
            val controls = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.RIGHT, 8, 0))
            controls.isOpaque = false
            controls.add(deleteButton)
            controls.add(addButton)
            add(controls, BorderLayout.EAST)
        }
        val component: JComponent = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            border = JBUI.Borders.empty(10)
            val split = JSplitPane(
                JSplitPane.VERTICAL_SPLIT,
                JBScrollPane(list),
                JBScrollPane(detailArea)
            ).apply {
                resizeWeight = 0.6
                isOneTouchExpandable = true
            }
            add(header, BorderLayout.NORTH)
            add(split, BorderLayout.CENTER)
        }

        private var cachedRecords: List<RetrospectRecord> = emptyList()

        init {
            refreshList()
            list.addListSelectionListener {
                if (!it.valueIsAdjusting) {
                    updateDetail(list.selectedIndex)
                    deleteButton.isEnabled = list.selectedIndex in cachedRecords.indices
                }
            }
            project.messageBus.connect(parentDisposable).subscribe(
                RetrospectStorageService.TOPIC,
                RetrospectStorageService.RetrospectListener {
                    refreshList()
                }
            )
        }

        private fun refreshList() {
            listModel.clear()
            cachedRecords = storage.getRecords()
            cachedRecords.forEach {
                listModel.addElement("${it.timestamp} | ${it.comment}")
            }
            if (listModel.size() > 0) {
                list.selectedIndex = listModel.size() - 1
                updateDetail(list.selectedIndex)
                deleteButton.isEnabled = true
            } else {
                detailArea.text = "No retrospectives recorded yet."
                list.clearSelection()
                deleteButton.isEnabled = false
            }
        }

        private fun updateDetail(index: Int) {
            if (index !in cachedRecords.indices) {
                detailArea.text = "Select a retrospective to view its details."
                return
            }
            val record = cachedRecords[index]
            detailArea.text = buildString {
                appendLine("Timestamp: ${record.timestamp}")
                appendLine("Commit: ${record.commitHash}")
                appendLine()
                appendLine("Comment:")
                appendLine(record.comment)
                appendLine()
                appendLine("Code:")
                appendLine(record.codeData)
            }
        }

        private fun openCommentPopupFromToolWindow() {
            val editor = FileEditorManager.getInstance(project).selectedTextEditor
            if (editor == null) {
                JBPopupFactory.getInstance()
                    .createMessage("Open an editor and select code to add a retrospective.")
                    .showInFocusCenter()
                return
            }
            RetrospectCommentHandler.showCommentPopup(project, editor)
        }

        private fun deleteSelectedRecord() {
            val index = list.selectedIndex
            if (index !in cachedRecords.indices) return
            val record = cachedRecords[index]
            val result = Messages.showYesNoDialog(
                project,
                "Delete the retrospective created at ${record.timestamp}?",
                "Delete Retrospective",
                Messages.getQuestionIcon()
            )
            if (result == Messages.YES) {
                storage.removeRecordAt(index)
            }
        }
    }
}
