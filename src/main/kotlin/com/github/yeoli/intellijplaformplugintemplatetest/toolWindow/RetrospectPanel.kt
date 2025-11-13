package com.github.yeoli.intellijplaformplugintemplatetest.toolWindow

import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectRecord
import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectStorageService
import com.github.yeoli.intellijplaformplugintemplatetest.util.RetrospectGitUtil
import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.editor.VisualPosition
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.wm.StatusBar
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
import java.awt.Point
import java.awt.datatransfer.StringSelection
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.swing.JButton
import javax.swing.JComponent

internal class RetrospectPanel(
    private val project: Project,
    parentDisposable: Disposable
) {

    private val storage = RetrospectStorageService.getInstance(project)
    private val palette = UiPalette()
    private val composer = RetrospectComposer(palette, ::handleSaveRequest)
    private val sharedNotes = SharedNotesPanel(palette, ::handleSharedNotesSave)
    private val linkContextPanel = LinkContextPanel(palette, ::clearPendingLink)
    private val selectedRecordIds = linkedSetOf<String>()
    private val timeline = RetrospectTimelineView(
        palette,
        RetrospectTimelineView.Interactions(
            onEdit = { record, index -> openEditDialog(record, index) },
            onSnapshot = { openSnapshotInEditor(it) },
            onDelete = { index, record -> deleteRecord(index, record) },
            onCopyLink = { copyLinkToClipboard(buildLink(it)) },
            onLinkTo = { record -> setPendingLink(record) },
            onSelectionChanged = ::handleSelectionChanged
        )
    )
    private val cards = CardLayout()
    private val contentStack = JBPanel<JBPanel<*>>().apply {
        layout = cards
        background = palette.editorBg
    }
    private val viewToggleAction = SharedNotesToggleAction()
    private val selectAllAction = SelectAllAction(::selectAllRecords)
    private val clearSelectionAction = ClearSelectionAction(::clearSelection)
    private val exportSelectedAction = RetrospectExportAction(
        project = project,
        recordsProvider = ::getSelectedRecords,
        actionText = "Export Selected",
        actionDescription = "Export only checked retrospectives",
        icon = AllIcons.ToolbarDecorator.Export
    )
    private val deleteSelectedAction = DeleteSelectedAction(project, ::getSelectedRecords, ::deleteSelectedRecords)
    private var currentCard: String? = null
    private var pendingLinkRecord: RetrospectRecord? = null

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
        val records = storage.getRecords()
        timeline.render(records)
    }

    private fun createMainView(): JComponent {
        val lowerPanel = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            background = palette.editorBg
            add(linkContextPanel.component, BorderLayout.NORTH)
            add(composer.component, BorderLayout.CENTER)
        }
        val splitter = JBSplitter(true, 0.8f).apply {
            dividerWidth = 5
            isOpaque = false
            firstComponent = timeline.component
            secondComponent = lowerPanel
            setHonorComponentsMinimumSize(true)
        }
        return splitter
    }

    private fun createNavigationBar(): JComponent {
        val group = DefaultActionGroup().apply {
            add(viewToggleAction)
            add(selectAllAction)
            add(clearSelectionAction)
            add(exportSelectedAction)
            add(deleteSelectedAction)
        }
        val toolbar = ActionManager.getInstance()
            .createActionToolbar("RetrospectNavToolbar", group, true)
            .apply {
                targetComponent = null
                component.background = palette.editorBg
                component.border = JBUI.Borders.empty(6, 12, 4, 12)
            }
        return toolbar.component
    }

    private fun switchCard(card: String) {
        if (currentCard == card) return
        currentCard = card
        cards.show(contentStack, card)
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
        val linkId = pendingLinkRecord?.id
        val enrichedRecord = record.copy(linkTargetId = linkId ?: record.linkTargetId)
        storage.addRecord(enrichedRecord)
        composer.clear()
        composer.updateStatus("Saved at ${currentTimeString()}")
        clearPendingLink()
    }

    private fun handleSharedNotesSave(rawNotes: String) {
        val notes = rawNotes.trim()
        storage.updateSharedNotes(notes)
        sharedNotes.markSaved(currentTimeString())
    }

    private fun handleSelectionChanged(ids: Set<String>) {
        selectedRecordIds.clear()
        selectedRecordIds.addAll(ids)
    }

    private fun getSelectedRecords(): List<RetrospectRecord> {
        if (selectedRecordIds.isEmpty()) return emptyList()
        val selected = selectedRecordIds.toSet()
        return storage.getRecords().filter { it.id in selected }
    }

    private fun deleteSelectedRecords(records: List<RetrospectRecord>) {
        if (records.isEmpty()) return
        val ids = records.map { it.id }.toSet()
        storage.removeRecordsByIds(ids)
        selectedRecordIds.removeAll(ids)
    }

    private fun selectAllRecords() {
        timeline.selectAllRecords()
    }

    private fun clearSelection() {
        timeline.clearSelection()
    }

    private fun openEditDialog(record: RetrospectRecord, index: Int) {
        val editorArea = JBTextArea(record.comment, 10, 50).apply {
            lineWrap = true
            wrapStyleWord = true
            border = JBUI.Borders.empty(8)
        }
        val panel = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            border = JBUI.Borders.empty(10)
            add(JBLabel("Update comment:"), BorderLayout.NORTH)
            add(JBScrollPane(editorArea), BorderLayout.CENTER)
        }
        val dialog = object : com.intellij.openapi.ui.DialogWrapper(project) {
            init {
                title = "Edit Retrospective"
                init()
            }

            override fun createCenterPanel(): JComponent = panel
        }
        if (dialog.showAndGet()) {
            val newComment = editorArea.text.trim()
            if (newComment != record.comment) {
                storage.replaceRecord(index, record.copy(comment = newComment))
            }
        }
    }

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

    private fun setPendingLink(record: RetrospectRecord) {
        pendingLinkRecord = record
        linkContextPanel.show(record)
    }

    private fun clearPendingLink() {
        pendingLinkRecord = null
        linkContextPanel.hide()
    }

    private fun copyLinkToClipboard(link: String) {
        CopyPasteManager.getInstance().setContents(StringSelection(link))
        StatusBar.Info.set("Copied retrospective link $link", project)
    }

    private fun buildLink(record: RetrospectRecord) = "retrospect://${record.id}"

private inner class SharedNotesToggleAction :
    ToggleAction("Timeline", "Toggle Timeline / Shared Notes", AllIcons.General.History) {

    override fun isSelected(e: com.intellij.openapi.actionSystem.AnActionEvent): Boolean =
        currentCard == SHARED_NOTES_CARD

    override fun setSelected(e: com.intellij.openapi.actionSystem.AnActionEvent, state: Boolean) {
        val target = if (state) SHARED_NOTES_CARD else RETROSPECTS_CARD
        switchCard(target)
    }

    override fun update(e: com.intellij.openapi.actionSystem.AnActionEvent) {
        super.update(e)
        val showingShared = currentCard == SHARED_NOTES_CARD
        if (showingShared) {
            e.presentation.text = "Show Timeline"
            e.presentation.description = "Convert view to Timeline"
            e.presentation.icon = AllIcons.General.History
        } else {
            e.presentation.text = "Show Shared Notes"
            e.presentation.description = "Convert view to Shared Notes"
            e.presentation.icon = AllIcons.Toolwindows.Documentation
        }
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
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
        if (record.fullCodeSnapshot.isBlank()) {
            StatusBar.Info.set("This entry does not have a captured snapshot.", project)
            return
        }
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

}

data class UiPalette(
    val editorBg: JBColor = JBColor(Color(247, 248, 250), Color(0x1E, 0x1F, 0x22)),
    val editorFg: JBColor = JBColor(Color(32, 32, 32), Color(230, 230, 230)),
    val borderColor: JBColor = JBColor(Color(0x2b, 0x2d, 0x30), Color(0x2b, 0x2d, 0x30)),
    val listRowBg: JBColor = JBColor(Color(0xF7, 0xF8, 0xFA), Color(0x2B, 0x2D, 0x30)),
    val listRowSelectedBg: JBColor = JBColor(Color(0xE3, 0xF2, 0xFD), Color(0x1F, 0x3B, 0x4D))
)


private class RetrospectComposer(
    private val palette: UiPalette,
    private val onRequestSave: (String) -> Unit
) {
    private val descriptionArea = object : JBTextArea(6, 40) {
        override fun getLocationOnScreen(): Point =
            if (isShowing) super.getLocationOnScreen() else Point(0, 0)
    }.apply {
        lineWrap = true
        wrapStyleWord = true
        border = JBUI.Borders.empty(8, 12, 8, 12)
        background = palette.editorBg
        foreground = palette.editorFg
        caretColor = palette.editorFg
        font = font.deriveFont(14f)
        emptyText.text = "Write comment..."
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

private class LinkContextPanel(
    private val palette: UiPalette,
    private val onClear: () -> Unit
) {
    private val titleLabel = JBLabel("").apply {
        foreground = JBColor.gray
    }
    private val clearButton = JButton("Cancel Link").apply {
        addActionListener { onClear() }
    }
    val component: JComponent = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        background = palette.editorBg
        border = JBUI.Borders.merge(
            JBUI.Borders.customLine(palette.borderColor, 0, 0, 1, 0),
            JBUI.Borders.empty(6, 12),
            true
        )
        add(titleLabel, BorderLayout.CENTER)
        add(clearButton, BorderLayout.EAST)
        isVisible = false
    }

    fun show(record: RetrospectRecord) {
        val title = record.filePath.substringAfterLast('/').ifBlank { "General Note" }
        titleLabel.text = "Linking to: $title · ${record.id.take(8)}"
        component.isVisible = true
    }

    fun hide() {
        component.isVisible = false
        titleLabel.text = ""
    }
}

private class DeleteSelectedAction(
    private val project: Project,
    private val selectionProvider: () -> List<RetrospectRecord>,
    private val onDelete: (List<RetrospectRecord>) -> Unit
) : DumbAwareAction("Delete Selected", "Delete all checked retrospectives", AllIcons.General.Remove) {

    override fun actionPerformed(e: AnActionEvent) {
        val selected = selectionProvider()
        if (selected.isEmpty()) {
            NotificationGroupManager.getInstance()
                .getNotificationGroup("YeoliRetrospectNotifications")
                ?.createNotification("Delete Selected", "No retrospectives are selected.", NotificationType.WARNING)
                ?.notify(project)
            return
        }
        val confirmed = Messages.showYesNoDialog(
            project,
            "Delete ${selected.size} selected retrospectives?",
            "Delete Selected",
            Messages.getQuestionIcon()
        )
        if (confirmed == Messages.YES) {
            onDelete(selected)
        }
    }

    override fun update(e: AnActionEvent) {
        super.update(e)
        e.presentation.isEnabled = selectionProvider().isNotEmpty()
    }
}

private class SelectAllAction(
    private val onSelectAll: () -> Unit
) : DumbAwareAction("Select All", "Select every retrospective entry", AllIcons.Actions.Selectall) {
    override fun actionPerformed(e: AnActionEvent) = onSelectAll()
}

private class ClearSelectionAction(
    private val onClear: () -> Unit
) : DumbAwareAction("Clear Selection", "Clear all retrospective selections", AllIcons.Actions.Unselectall) {
    override fun actionPerformed(e: AnActionEvent) = onClear()
}
