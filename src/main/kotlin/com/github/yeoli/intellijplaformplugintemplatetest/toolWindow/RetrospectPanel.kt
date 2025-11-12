package com.github.yeoli.intellijplaformplugintemplatetest.toolWindow

import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectRecord
import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectStorageService
import com.github.yeoli.intellijplaformplugintemplatetest.util.RetrospectGitUtil
import com.intellij.openapi.Disposable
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
import com.intellij.testFramework.LightVirtualFile
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.JBColor
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.FlowLayout
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.swing.BoxLayout
import javax.swing.ButtonGroup
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JToggleButton

internal class RetrospectPanel(
    private val project: Project,
    parentDisposable: Disposable
) : RetrospectTimelineView.Callbacks {

    private val storage = RetrospectStorageService.getInstance(project)
    private val palette = UiPalette()
    private val composer = RetrospectComposer(palette, ::handleSaveRequest)
    private val sharedNotes = SharedNotesPanel(palette, ::handleSharedNotesSave)
    private val timeline = RetrospectTimelineView(project, palette, this)
    private val cards = CardLayout()
    private val contentStack = JBPanel<JBPanel<*>>().apply {
        layout = cards
        background = palette.editorBg
    }
    private val retrospectsButton = createNavToggle("Retrospects") { switchCard(RETROSPECTS_CARD) }
    private val sharedNotesButton = createNavToggle("Shared Notes") { switchCard(SHARED_NOTES_CARD) }
    private var currentCard: String? = null

    val component: JComponent = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        background = palette.editorBg
        border = JBUI.Borders.empty()
        add(createNavigationBar(), BorderLayout.NORTH)
        contentStack.add(createMainView(), RETROSPECTS_CARD)
        contentStack.add(sharedNotes.component, SHARED_NOTES_CARD)
        add(contentStack, BorderLayout.CENTER)
        switchCard(RETROSPECTS_CARD)
    }

    init {
        refreshRecords()
        loadSharedNotes()
        project.messageBus.connect(parentDisposable).subscribe(
            RetrospectStorageService.TOPIC,
            RetrospectStorageService.RetrospectListener {
                refreshRecords()
                loadSharedNotes()
            }
        )
    }

    private fun refreshRecords() {
        timeline.render(storage.getRecords())
    }

    private fun createMainView(): JComponent {
        val timelineScroll = JBScrollPane(timeline.component).apply {
            border = JBUI.Borders.empty()
            background = JBColor.PanelBackground
            viewport.background = JBColor.PanelBackground
        }
        return JBSplitter(true, 0.8f).apply {
            dividerWidth = 5
            isOpaque = false
            firstComponent = timelineScroll
            secondComponent = composer.component
            setHonorComponentsMinimumSize(true)
        }
    }

    private fun createNavigationBar(): JComponent {
        ButtonGroup().apply {
            add(retrospectsButton)
            add(sharedNotesButton)
        }
        return JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 8, 8)).apply {
            background = palette.editorBg
            border = JBUI.Borders.empty(8, 12, 4, 12)
            add(retrospectsButton.also { it.isSelected = true })
            add(sharedNotesButton)
        }
    }

    private fun createNavToggle(text: String, action: () -> Unit) = JToggleButton(text).apply {
        isFocusPainted = false
        addActionListener { action() }
    }

    private fun switchCard(card: String) {
        if (currentCard == card) return
        currentCard = card
        cards.show(contentStack, card)
        retrospectsButton.isSelected = card == RETROSPECTS_CARD
        sharedNotesButton.isSelected = card == SHARED_NOTES_CARD
    }

    private fun loadSharedNotes() {
        sharedNotes.setContent(storage.getSharedNotes())
    }

    private fun handleSaveRequest(rawBody: String) {
        val body = rawBody.trim()
        if (body.isEmpty()) {
            composer.showEmptyBodyMessage()
            return
        }
        val editor = FileEditorManager.getInstance(project).selectedTextEditor
        val draft = editor?.takeIf { it.selectionModel.hasSelection() }?.let { createDraft(it) }
        val record = draft?.toRecord(body) ?: createGeneralNoteRecord(editor, body)
        storage.addRecord(record)
        composer.clear()
        composer.updateStatus("Saved at ${currentTimeString()}")
    }

    private fun handleSharedNotesSave(rawNotes: String) {
        val notes = rawNotes.trim()
        storage.updateSharedNotes(notes)
        sharedNotes.markSaved(currentTimeString())
    }

    private fun currentTimeString(): String =
        LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))

    private fun createDraft(editor: Editor): RecordDraft? {
        val virtualFile = FileDocumentManager.getInstance().getFile(editor.document)
            ?: run {
                Messages.showWarningDialog(
                    project,
                    "File must be saved before capturing a retrospective.",
                    "Unable To Capture"
                )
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

    private fun Editor.visibleLogicalLineRange(): Pair<Int, Int> {
        val visibleArea = scrollingModel.visibleArea
        val startVisual = yToVisualLine(visibleArea.y).coerceAtLeast(0)
        val endVisual = yToVisualLine(visibleArea.y + visibleArea.height).coerceAtLeast(startVisual)
        val logicalStart = visualToLogicalPosition(VisualPosition(startVisual, 0)).line
        val logicalEnd = visualToLogicalPosition(VisualPosition(endVisual, 0)).line
        return logicalStart to logicalEnd
    }

    companion object {
        private const val RETROSPECTS_CARD = "retrospects"
        private const val SHARED_NOTES_CARD = "shared_notes"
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

    override fun onRequestSnapshot(record: RetrospectRecord) {
        openSnapshotInEditor(record)
    }

    override fun onRequestDelete(index: Int, record: RetrospectRecord) {
        storage.removeRecordAt(index)
    }

    override fun onRequestUpdate(index: Int, updated: RetrospectRecord) {
        storage.replaceRecord(index, updated)
    }
}

private data class UiPalette(
    val editorBg: JBColor = JBColor(Color(247, 248, 250), Color(0x1E, 0x1F, 0x22)),
    val editorFg: JBColor = JBColor(Color(32, 32, 32), Color(230, 230, 230)),
    val borderColor: JBColor = JBColor(Color(0x2b, 0x2d, 0x30), Color(0x2b, 0x2d, 0x30))
)

private class RetrospectComposer(
    private val palette: UiPalette,
    private val onRequestSave: (String) -> Unit
) {
    private val descriptionArea = JBTextArea(6, 40).apply {
        lineWrap = true
        wrapStyleWord = true
        border = JBUI.Borders.empty(8, 12, 8, 12)
        background = palette.editorBg
        foreground = palette.editorFg
        caretColor = palette.editorFg
        font = font.deriveFont(14f)
    }
    private val statusLabel = JBLabel(DEFAULT_STATUS).apply {
        foreground = JBColor.gray
    }
    private val saveButton = JButton("Save Retrospect").apply {
        isEnabled = false
        background = palette.editorBg
        foreground = palette.editorFg
        addActionListener { onRequestSave(descriptionArea.text) }
    }

    val component: JComponent = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        background = palette.editorBg
        foreground = palette.editorFg
        border = JBUI.Borders.empty()
        add(descriptionArea, BorderLayout.CENTER)
        add(createControls(), BorderLayout.SOUTH)
    }

    init {
        descriptionArea.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: javax.swing.event.DocumentEvent) {
                val hasText = descriptionArea.text.isNotBlank()
                saveButton.isEnabled = hasText
                if (!hasText) {
                    statusLabel.text = DEFAULT_STATUS
                }
            }
        })
    }

    private fun createControls(): JComponent = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        background = palette.editorBg
        foreground = palette.editorFg
        border = JBUI.Borders.empty(0, 12, 8, 12)
        add(statusLabel, BorderLayout.WEST)
        val buttonPanel = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.RIGHT, 0, 0)).apply {
            background = palette.editorBg
            foreground = palette.editorFg
            add(saveButton)
        }
        add(buttonPanel, BorderLayout.EAST)
    }

    fun clear() {
        descriptionArea.text = ""
    }

    fun updateStatus(text: String) {
        statusLabel.text = text
    }

    fun showEmptyBodyMessage() {
        statusLabel.text = "Please enter a note."
    }

    companion object {
        private const val DEFAULT_STATUS = "Write a note or select code to capture."
    }
}

private class SharedNotesPanel(
    private val palette: UiPalette,
    private val onRequestSave: (String) -> Unit
) {
    private val notesArea = JBTextArea(6, 40).apply {
        lineWrap = true
        wrapStyleWord = true
        border = JBUI.Borders.empty(8, 12, 8, 12)
        background = palette.editorBg
        foreground = palette.editorFg
        caretColor = palette.editorFg
    }
    private val statusLabel = JBLabel("Saved").apply {
        foreground = JBColor.gray
    }
    private val saveButton = JButton("Save Notes").apply {
        isEnabled = false
        addActionListener { onRequestSave(notesArea.text) }
    }
    private var suppressEvent = false

    val component: JComponent = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        background = palette.editorBg
        foreground = palette.editorFg
        border = JBUI.Borders.empty(12, 0, 0, 0)
        val header = JBLabel("Shared Notes").apply {
            border = JBUI.Borders.empty(0, 12, 8, 12)
        }
        val scrollPane = JBScrollPane(notesArea).apply {
            border = JBUI.Borders.empty()
            background = palette.editorBg
            viewport.background = palette.editorBg
        }
        add(header, BorderLayout.NORTH)
        add(scrollPane, BorderLayout.CENTER)
        add(createControls(), BorderLayout.SOUTH)
    }

    init {
        notesArea.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: javax.swing.event.DocumentEvent) {
                if (suppressEvent) return
                saveButton.isEnabled = true
                statusLabel.text = "Unsaved changes"
            }
        })
    }

    private fun createControls(): JComponent = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        background = palette.editorBg
        border = JBUI.Borders.empty(0, 12, 12, 12)
        add(statusLabel, BorderLayout.WEST)
        val buttonPanel = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.RIGHT, 0, 0)).apply {
            background = palette.editorBg
            add(saveButton)
        }
        add(buttonPanel, BorderLayout.EAST)
    }

    fun setContent(value: String) {
        suppressEvent = true
        notesArea.text = value
        suppressEvent = false
        saveButton.isEnabled = false
        statusLabel.text = "Saved"
    }

    fun markSaved(timestamp: String) {
        saveButton.isEnabled = false
        statusLabel.text = "Saved at $timestamp"
    }
}

private class RetrospectTimelineView(
    private val project: Project,
    private val palette: UiPalette,
    private val callbacks: Callbacks
) {
    val component: JBPanel<JBPanel<*>> = JBPanel<JBPanel<*>>().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        border = JBUI.Borders.empty()
        isOpaque = false
        background = JBColor.PanelBackground
    }

    fun render(records: List<RetrospectRecord>) {
        component.removeAll()
        if (records.isEmpty()) {
            component.add(
                JBLabel("No retrospectives recorded yet.").apply {
                    border = JBUI.Borders.empty(16)
                    horizontalAlignment = JBLabel.CENTER
                }
            )
        } else {
            var currentDateLabel: String? = null
            records.forEachIndexed { index, record ->
                val isFirst = index == 0
                val isLast = index == records.lastIndex
                val recordDate = formatDate(record.timestamp)
                if (recordDate != currentDateLabel) {
                    currentDateLabel = recordDate
                    component.add(createDateHeader(recordDate))
                }
                component.add(createTimelineEntry(record, index, isFirst, isLast))
            }
        }
        component.revalidate()
        component.repaint()
    }

    private fun createDateHeader(date: String) = JBLabel("- $date -").apply {
        border = JBUI.Borders.empty(12, 0, 6, 0)
        horizontalAlignment = JBLabel.CENTER
    }

    private fun createTimelineEntry(
        record: RetrospectRecord,
        index: Int,
        isFirst: Boolean,
        isLast: Boolean
    ): JComponent {
        val container = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            border = JBUI.Borders.empty(8, 0)
            isOpaque = false
        }
        container.add(TimelineMarker(isFirst, isLast, palette.borderColor), BorderLayout.WEST)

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
                add(createActionButton("View Snapshot") { callbacks.onRequestSnapshot(record) })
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
                callbacks.onRequestUpdate(index, record.copy(comment = newComment))
            }
            exitEditMode(true)
        }
        cancelEditButton.addActionListener { exitEditMode(false) }

        return container
    }

    private fun deleteRecord(index: Int, record: RetrospectRecord) {
        val confirm = Messages.showYesNoDialog(
            project,
            "Delete retrospective created at ${record.timestamp}?",
            "Delete Retrospective",
            Messages.getQuestionIcon()
        )
        if (confirm == Messages.YES) {
            callbacks.onRequestDelete(index, record)
        }
    }

    private fun createActionButton(text: String, action: () -> Unit): JButton =
        JButton(text).apply { addActionListener { action() } }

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

    interface Callbacks {
        fun onRequestSnapshot(record: RetrospectRecord)
        fun onRequestDelete(index: Int, record: RetrospectRecord)
        fun onRequestUpdate(index: Int, updated: RetrospectRecord)
    }
}

private class TimelineMarker(
    private val isFirst: Boolean,
    private val isLast: Boolean,
    private val borderColor: JBColor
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
        g2.color = borderColor
        if (!isFirst) {
            g2.drawLine(centerX, 0, centerX, height / 2)
        }
        if (!isLast) {
            g2.drawLine(centerX, height / 2, centerX, height)
        }
        g2.color = JBColor(Color(76, 175, 80), Color(76, 175, 80))
        g2.fillOval(centerX - 6, height / 2 - 6, 12, 12)
        g2.color = borderColor
        g2.drawOval(centerX - 6, height / 2 - 6, 12, 12)
    }
}
