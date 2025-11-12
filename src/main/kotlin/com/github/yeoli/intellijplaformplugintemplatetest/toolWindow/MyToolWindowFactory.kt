package com.github.yeoli.intellijplaformplugintemplatetest.toolWindow

import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectRecord
import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectStorageService
import com.github.yeoli.intellijplaformplugintemplatetest.util.RetrospectGitUtil
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.editor.VisualPosition
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.testFramework.LightVirtualFile
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Color
import java.awt.CardLayout
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Dimension
import java.awt.Point
import java.awt.Toolkit
import com.intellij.ui.JBSplitter
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComponent

class MyToolWindowFactory : ToolWindowFactory {

    init {
        thisLogger().info("Yeoli Retrospect ToolWindow ready.")
    }

    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = RetrospectPanel(project, toolWindow.disposable)
        val content = ContentFactory.getInstance().createContent(panel.component, "Retrospects", false)
        toolWindow.contentManager.addContent(content)
    }

    override fun shouldBeAvailable(project: Project) = true

    private class RetrospectPanel(
        private val project: Project,
        parentDisposable: com.intellij.openapi.Disposable
    ) {
        private val storage = RetrospectStorageService.getInstance(project)
        private val editorBg = JBColor(Color(247, 248, 250), Color(0x1E, 0x1F, 0x22)) // Light/Dark versions (#1E1F22 for dark)
        private val editorFg = JBColor(Color(32, 32, 32), Color(230, 230, 230))
        // Timeline panel (list area)
        private val timelinePanel = JBPanel<JBPanel<*>>().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = JBUI.Borders.empty()
            isOpaque = false
            background = JBColor.PanelBackground
        }
        // Commit message area (bottom section)
        private val descriptionArea = JBTextArea(6, 40).apply {
            lineWrap = true
            wrapStyleWord = true
            border = JBUI.Borders.empty(8, 12, 8, 12)
            background = editorBg
            foreground = editorFg
            caretColor = editorFg
            font = font.deriveFont(14f)
        }
        private val newRetrospectStatus = JBLabel("Write a note or select code to capture.").apply {
            foreground = JBColor.gray
        }
        private val saveRetrospectButton = JButton("Save Retrospect").apply {
            isEnabled = false
            background = editorBg
            foreground = editorFg
            addActionListener { saveNewRetrospect() }
        }
        // Shared notes state (still used, but not shown in UI)
        private val sharedNotesArea = JBTextArea().apply {
            lineWrap = true
            wrapStyleWord = true
            border = JBUI.Borders.empty(8)
        }
        private val sharedNotesStatus = JBLabel(" ")
        private val sharedNotesSaveButton = JButton("Save Notes").apply {
            addActionListener { saveSharedNotes() }
            isEnabled = false
        }
        private var suppressSharedNotesEvent = false

        // The new unified panel as per Commit Tool Window layout, now with descriptionArea resizable by JBSplitter (commit style)
        val component: JComponent = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            background = editorBg
            // Top area: timeline scroll (Commit list style)
            val timelineScroll = JBScrollPane(timelinePanel).apply {
                border = JBUI.Borders.empty()
                background = JBColor.PanelBackground
                viewport.background = JBColor.PanelBackground
            }
            // Bottom area: commit message editor + controls
            val bottomPanel = JBPanel<JBPanel<*>>(BorderLayout()).apply {
                // Unified background: match descriptionArea color
                background = editorBg
                foreground = editorFg
                border = JBUI.Borders.merge(
                    JBUI.Borders.customLine(JBColor.border(), 1, 0, 0, 0), // top border line
                    JBUI.Borders.empty(0, 0, 0, 0),
                    true
                )
                // Commit message text area (with padding)
                add(descriptionArea, BorderLayout.CENTER)
                // Controls row (status label left, button right)
                val controls = JBPanel<JBPanel<*>>(BorderLayout()).apply {
                    background = editorBg
                    foreground = editorFg
                    border = JBUI.Borders.empty(0, 12, 8, 12)
                    add(newRetrospectStatus, BorderLayout.WEST)
                    val buttonPanel = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.RIGHT, 0, 0)).apply {
                        background = editorBg
                        foreground = editorFg
                        add(saveRetrospectButton)
                    }
                    add(buttonPanel, BorderLayout.EAST)
                }
                add(controls, BorderLayout.SOUTH)
            }
            // Layout: commit-style JBSplitter between timelineScroll (top) and bottomPanel (bottom)
            val splitter = JBSplitter(true, 0.8f).apply {
                dividerWidth = 5
                isOpaque = false
                firstComponent = timelineScroll
                secondComponent = bottomPanel
                setHonorComponentsMinimumSize(true)
            }
            add(splitter, BorderLayout.CENTER)
        }

        private var cachedRecords: List<RetrospectRecord> = emptyList()

        init {
            refreshList()
            loadSharedNotes()
            project.messageBus.connect(parentDisposable).subscribe(
                RetrospectStorageService.TOPIC,
                RetrospectStorageService.RetrospectListener {
                    refreshList()
                    loadSharedNotes()
                }
            )
            descriptionArea.document.addDocumentListener(object : DocumentAdapter() {
                override fun textChanged(e: javax.swing.event.DocumentEvent) {
                    val hasText = descriptionArea.text.isNotBlank()
                    saveRetrospectButton.isEnabled = hasText
                    if (!hasText) {
                        newRetrospectStatus.text = "Write a note or select code to capture."
                    }
                }
            })
            sharedNotesArea.document.addDocumentListener(object : DocumentAdapter() {
                override fun textChanged(e: javax.swing.event.DocumentEvent) {
                    if (suppressSharedNotesEvent) return
                    sharedNotesSaveButton.isEnabled = true
                    sharedNotesStatus.text = "Unsaved changes"
                }
            })
        }

        // (Removed createTimelineTab/createComposerPanel/createSharedNotesTab - replaced by new layout)

        private fun refreshList() {
            cachedRecords = storage.getRecords()
            renderTimeline()
        }

        private fun loadSharedNotes() {
            suppressSharedNotesEvent = true
            sharedNotesArea.text = storage.getSharedNotes()
            suppressSharedNotesEvent = false
            sharedNotesSaveButton.isEnabled = false
            sharedNotesStatus.text = "Saved"
        }

        private fun saveSharedNotes() {
            storage.updateSharedNotes(sharedNotesArea.text.trim())
            sharedNotesSaveButton.isEnabled = false
            sharedNotesStatus.text = "Saved at ${LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))}"
        }

        private fun saveNewRetrospect() {
            val body = descriptionArea.text.trim()
            if (body.isEmpty()) {
                newRetrospectStatus.text = "Please enter a note."
                return
            }
            val comment = body
            val editor = FileEditorManager.getInstance(project).selectedTextEditor
            val draft = editor?.takeIf { it.selectionModel.hasSelection() }?.let { createDraft(it) }
            val record = draft?.toRecord(comment) ?: createGeneralNoteRecord(editor, comment)
            storage.addRecord(record)
            descriptionArea.text = ""
            newRetrospectStatus.text = "Saved at ${LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))}"
        }

        private fun renderTimeline() {
            timelinePanel.removeAll()
            if (cachedRecords.isEmpty()) {
                timelinePanel.add(
                    JBLabel("No retrospectives recorded yet.").apply {
                        border = JBUI.Borders.empty(16)
                        horizontalAlignment = JBLabel.CENTER
                    }
                )
            } else {
                var currentDateLabel: String? = null
                cachedRecords.forEachIndexed { index, record ->
                    val recordDate = formatDate(record.timestamp)
                    if (recordDate != currentDateLabel) {
                        currentDateLabel = recordDate
                        timelinePanel.add(createDateHeader(recordDate))
                    }
                    timelinePanel.add(createTimelineEntry(record, index, false, false))
                }
            }
            timelinePanel.revalidate()
            timelinePanel.repaint()
        }

        private fun createDateHeader(date: String) = JBLabel("- $date -").apply {
            border = JBUI.Borders.empty(12, 0, 6, 0)
            horizontalAlignment = JBLabel.CENTER
        }

        private fun createTimelineEntry(record: RetrospectRecord, index: Int, isFirst: Boolean, isLast: Boolean): JComponent {
            val container = JBPanel<JBPanel<*>>(BorderLayout()).apply {
                border = JBUI.Borders.empty(8, 0)
                isOpaque = false
            }
            container.add(TimelineMarker(isFirst, isLast), BorderLayout.WEST)

            val content = JBPanel<JBPanel<*>>(BorderLayout()).apply {
                border = JBUI.Borders.empty(12, 0, 12, 12)
                background = JBColor.PanelBackground
            }

            val time = record.timestamp.takeIf { it.isNotBlank() }?.let { formatTime(it) } ?: "--:--"
            val (summaryText, bodyText) = splitComment(record.comment)
            val descriptor = if (record.filePath.isBlank()) "General Note" else record.filePath.substringAfterLast('/')
            val headline = if (summaryText.isNotBlank()) summaryText else descriptor
            val title = JBLabel("$time • $headline").apply {
                font = font.deriveFont(13f)
            }
            val commentStack = JBPanel<JBPanel<*>>().apply {
                layout = CardLayout()
                isOpaque = false
            }
            val cardLayout = commentStack.layout as CardLayout
            val commentView = JBTextArea(
                bodyText.ifBlank { summaryText.ifBlank { "(No comment provided)" } }
            ).apply {
                lineWrap = true
                wrapStyleWord = true
                isEditable = false
                background = content.background
                border = JBUI.Borders.empty(8, 0, 12, 0)
            }
            val commentEditor = JBTextArea(record.comment).apply {
                lineWrap = true
                wrapStyleWord = true
                border = JBUI.Borders.empty(8, 0, 12, 0)
            }
            commentStack.add(commentView, "view")
            commentStack.add(commentEditor, "edit")

            val saveEditButton = JButton("Save").apply { isVisible = false }
            val cancelEditButton = JButton("Cancel").apply { isVisible = false }
            lateinit var editButton: JButton

            fun enterEditMode() {
                commentEditor.text = record.comment
                cardLayout.show(commentStack, "edit")
                editButton.isEnabled = false
                saveEditButton.isVisible = true
                cancelEditButton.isVisible = true
            }

            fun exitEditMode(updateView: Boolean) {
                if (updateView) {
                    val newText = commentEditor.text.trim().ifBlank { "(No comment provided)" }
                    commentView.text = newText
                }
                cardLayout.show(commentStack, "view")
                editButton.isEnabled = true
                saveEditButton.isVisible = false
                cancelEditButton.isVisible = false
            }

            editButton = createActionButton("Edit") { enterEditMode() }

            val actions = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
                isOpaque = false
                add(editButton)
                add(saveEditButton)
                add(cancelEditButton)
                if (record.fullCodeSnapshot.isNotBlank()) {
                    add(createActionButton("View Snapshot") { openSnapshotInEditor(record) })
                }
                add(createActionButton("Delete") { deleteRecord(index, record) })
            }

            val metaPanel = JBPanel<JBPanel<*>>(BorderLayout()).apply {
                isOpaque = false
                add(title, BorderLayout.NORTH)
            }

            content.add(metaPanel, BorderLayout.NORTH)
            content.add(commentStack, BorderLayout.CENTER)
            content.add(actions, BorderLayout.SOUTH)

            container.add(content, BorderLayout.CENTER)

            saveEditButton.addActionListener {
                val newComment = commentEditor.text.trim()
                if (newComment != record.comment) {
                    storage.replaceRecord(index, record.copy(comment = newComment))
                }
                exitEditMode(true)
            }
            cancelEditButton.addActionListener { exitEditMode(false) }

            return container
        }

        private fun createDraft(editor: Editor): RecordDraft? {
            val virtualFile = FileDocumentManager.getInstance().getFile(editor.document)
                ?: run {
                    Messages.showWarningDialog(project, "File must be saved before capturing a retrospective.", "Unable To Capture")
                    return null
                }
            val selectionModel = editor.selectionModel
            val selectedSnippet = selectionModel.selectedText ?: ""
            val (visibleStart, visibleEnd) = editor.visibleLogicalLineRange()
            return RecordDraft(
                filePath = virtualFile.path,
                fullCodeSnapshot = editor.document.text,
                selectedSnippet = selectedSnippet,
                caretOffset = editor.caretModel.offset,
                selectionStart = selectionModel.selectionStart,
                selectionEnd = selectionModel.selectionEnd,
                visibleStartLine = visibleStart,
                visibleEndLine = visibleEnd,
                commitHash = RetrospectGitUtil.currentCommitHash(project)
            )
        }

        private data class RecordDraft(
            val filePath: String,
            val fullCodeSnapshot: String,
            val selectedSnippet: String,
            val caretOffset: Int,
            val selectionStart: Int,
            val selectionEnd: Int,
            val visibleStartLine: Int,
            val visibleEndLine: Int,
            val commitHash: String?
        ) {
            fun toRecord(comment: String) = RetrospectRecord(
                timestamp = LocalDateTime.now().toString(),
                commitHash = commitHash,
                filePath = filePath,
                fullCodeSnapshot = fullCodeSnapshot,
                selectedSnippet = selectedSnippet,
                comment = comment,
                caretOffset = caretOffset,
                selectionStart = selectionStart,
                selectionEnd = selectionEnd,
                visibleStartLine = visibleStartLine,
                visibleEndLine = visibleEndLine
            )
        }

        private fun createGeneralNoteRecord(editor: Editor?, comment: String): RetrospectRecord {
            val now = LocalDateTime.now().toString()
            val filePath = editor?.virtualFile?.path ?: ""
            return RetrospectRecord(
                timestamp = now,
                commitHash = editor?.project?.let { RetrospectGitUtil.currentCommitHash(it) },
                filePath = filePath,
                fullCodeSnapshot = "",
                selectedSnippet = "",
                comment = comment,
                caretOffset = editor?.caretModel?.offset ?: 0,
                selectionStart = 0,
                selectionEnd = 0,
                visibleStartLine = 0,
                visibleEndLine = 0
            )
        }

        private fun Editor.visibleLogicalLineRange(): Pair<Int, Int> {
            val visibleArea = scrollingModel.visibleArea
            val startVisual = yToVisualLine(visibleArea.y).coerceAtLeast(0)
            val endVisual = yToVisualLine(visibleArea.y + visibleArea.height).coerceAtLeast(startVisual)
            val logicalStart = visualToLogicalPosition(VisualPosition(startVisual, 0)).line
            val logicalEnd = visualToLogicalPosition(VisualPosition(endVisual, 0)).line
            return logicalStart to logicalEnd
        }


        private fun openSnapshotInEditor(record: RetrospectRecord) {
            val extension = record.filePath.substringAfterLast('.', "txt")
            val sanitizedTimestamp = record.timestamp.replace(Regex("[^0-9A-Za-z_-]"), "_")
            val fileName = "retrospect_$sanitizedTimestamp.$extension"
            val header = buildString {
                appendLine("// Retrospective captured ${record.timestamp}")
                appendLine("// Commit: ${record.commitHash ?: "N/A"}")
                appendLine("// File: ${record.filePath}")
                appendLine("// Comment: ${record.comment.replace("\n", " ")}")
                appendLine("// Visible lines: ${record.visibleStartLine}-${record.visibleEndLine}")
                appendLine()
            }
            val content = header + record.fullCodeSnapshot
            val headerLength = header.length

            val virtualFile = LightVirtualFile(fileName, content).apply {
                isWritable = false
            }

            val descriptor = OpenFileDescriptor(
                project,
                virtualFile,
                (headerLength + record.caretOffset).coerceIn(0, content.length)
            )

            val editor = FileEditorManager.getInstance(project).openTextEditor(descriptor, true) ?: return
            val docLength = editor.document.textLength
            val selectionStart = (headerLength + record.selectionStart).coerceIn(0, docLength)
            val selectionEnd = (headerLength + record.selectionEnd).coerceIn(0, docLength)
            editor.selectionModel.setSelection(
                minOf(selectionStart, selectionEnd),
                maxOf(selectionStart, selectionEnd)
            )
            editor.scrollingModel.scrollToCaret(ScrollType.CENTER)
            highlightCapturedSelection(editor, selectionStart, selectionEnd)
        }

        private fun highlightCapturedSelection(editor: Editor, start: Int, end: Int) {
            if (start == end) return
            val attributes = TextAttributes().apply {
                backgroundColor = JBColor(Color(198, 239, 206, 170), Color(60, 96, 66, 150))
            }
            editor.markupModel.addRangeHighlighter(
                start,
                end,
                HighlighterLayer.SELECTION - 1,
                attributes,
                HighlighterTargetArea.EXACT_RANGE
            )
        }
        private fun createActionButton(text: String, action: () -> Unit): JButton =
            JButton(text).apply { addActionListener { action() } }

        private fun deleteRecord(index: Int, record: RetrospectRecord) {
            val confirm = Messages.showYesNoDialog(
                project,
                "Delete retrospective created at ${record.timestamp}?",
                "Delete Retrospective",
                Messages.getQuestionIcon()
            )
            if (confirm == Messages.YES) {
                storage.removeRecordAt(index)
            }
        }

        private fun editRecord(record: RetrospectRecord, index: Int) {
            val popupComment = JBTextArea(record.comment).apply {
                lineWrap = true
                wrapStyleWord = true
                border = JBUI.Borders.empty(8)
            }
            val popupPanel = JBPanel<JBPanel<*>>(BorderLayout()).apply {
                border = JBUI.Borders.empty(10)
                add(JBLabel("Edit comment:"), BorderLayout.NORTH)
                add(JBScrollPane(popupComment), BorderLayout.CENTER)
            }
            val dialog = object : com.intellij.openapi.ui.DialogWrapper(project) {
                init {
                    title = "Edit Retrospective"
                    init()
                }

                override fun createCenterPanel(): JComponent = popupPanel
            }
            if (dialog.showAndGet()) {
                val updated = record.copy(comment = popupComment.text.trim())
                storage.replaceRecord(index, updated)
            }
        }

        private fun formatDate(timestamp: String): String =
            runCatching { LocalDate.parse(timestamp.substring(0, 10)) }
                .getOrNull()
                ?.format(DateTimeFormatter.ISO_LOCAL_DATE)
                ?: timestamp.substringBefore('T', timestamp)

        private fun formatTime(timestamp: String): String =
            runCatching { LocalDateTime.parse(timestamp) }
                .getOrNull()
                ?.format(DateTimeFormatter.ofPattern("HH:mm"))
                ?: timestamp.take(5)

        private fun splitComment(comment: String): Pair<String, String> {
            if (comment.isBlank()) return "" to ""
            val parts = comment.split("\n\n", limit = 2)
            val summary = parts[0].trim()
            val body = if (parts.size > 1) parts[1].trim() else ""
            return summary to body
        }

        private class TimelineMarker(
            private val isFirst: Boolean,
            private val isLast: Boolean
        ) : JComponent() {
            init {
                preferredSize = Dimension(32, 120)
                minimumSize = Dimension(32, 60)
                maximumSize = Dimension(32, Int.MAX_VALUE)
                isOpaque = false
            }

            override fun paintComponent(g: java.awt.Graphics) {
                val g2 = g as java.awt.Graphics2D
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
                val centerX = width / 2
                g2.color = JBColor.border()
                if (!isFirst) {
                    g2.drawLine(centerX, 0, centerX, height / 2)
                }
                if (!isLast) {
                    g2.drawLine(centerX, height / 2, centerX, height)
                }
                g2.color = JBColor(Color(76, 175, 80), Color(76, 175, 80))
                g2.fillOval(centerX - 6, height / 2 - 6, 12, 12)
                g2.color = JBColor.border()
                g2.drawOval(centerX - 6, height / 2 - 6, 12, 12)
            }
        }
    }
}

        // (JSplitPane now provides vertical resizing of the description area; no manual makeResizable needed)
