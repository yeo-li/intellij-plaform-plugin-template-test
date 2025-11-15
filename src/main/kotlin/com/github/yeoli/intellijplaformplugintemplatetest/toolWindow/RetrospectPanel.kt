package com.github.yeoli.intellijplaformplugintemplatetest.toolWindow

import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectRecord
import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectStorageService
import com.github.yeoli.intellijplaformplugintemplatetest.util.RetrospectGitUtil
import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.editor.VisualPosition
import com.intellij.openapi.editor.event.SelectionEvent
import com.intellij.openapi.editor.event.SelectionListener
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Key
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
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Toolkit
import java.awt.event.ActionEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.datatransfer.StringSelection
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.swing.AbstractAction
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.KeyStroke
import javax.swing.Timer
import javax.swing.text.JTextComponent

internal class RetrospectPanel(
    private val project: Project,
    parentDisposable: Disposable
) {

    private val storage = RetrospectStorageService.getInstance(project)
    private val palette = UiPalette()
    private val composer = RetrospectComposer(palette, ::handleSaveRequest)
    private val sharedNotes = SharedNotesPanel(palette, ::handleSharedNotesSave)
    private val linkContextPanel = LinkContextPanel(palette, ::clearPendingLink)
    private val selectionStatusPanel = SelectionStatusPanel(palette)
    private val recordDetailPanel = RecordDetailPanel(
        palette = palette,
        onRequestSave = ::handleDetailSave,
        onRequestBack = ::handleDetailBack
    )
    private val selectedRecordIds = linkedSetOf<String>()
    private val timeline = RetrospectTimelineView(
        palette,
        RetrospectTimelineView.Interactions(
            onEdit = { record, index -> openEditDialog(record, index) },
            onSnapshot = { openSnapshotInEditor(it) },
            onOpenDetail = { record -> openRecordDetail(record) },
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
    private val selectionToggleAction = ToggleSelectionAction(::selectAllRecords, ::clearSelection)
    private val exportSelectedAction = RetrospectExportAction(
        project = project,
        recordsProvider = ::getSelectedRecords,
        actionText = "Export Selected Logs",
        actionDescription = "Export checked DevLog entries as Markdown text",
        icon = AllIcons.ToolbarDecorator.Export
    )
    private val deleteSelectedAction = DeleteSelectedAction(project, ::getSelectedRecords, ::deleteSelectedRecords)
    private var currentCard: String? = null
    private var pendingLinkRecord: RetrospectRecord? = null
    private var totalRecordCount: Int = 0
    private var navigationToolbar: ActionToolbar? = null

    val component: JComponent = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        background = palette.editorBg
        border = JBUI.Borders.empty()
        add(createNavigationBar(), BorderLayout.NORTH)
        contentStack.add(createMainView(), RETROSPECTS_CARD)
        contentStack.add(sharedNotes.component, SHARED_NOTES_CARD)
        contentStack.add(recordDetailPanel.component, RECORD_DETAIL_CARD)
        add(contentStack, BorderLayout.CENTER)
        switchCard(RETROSPECTS_CARD)
    }

    init {
        refreshRecords()
        loadSharedNotes()
        setupSelectionTracking(parentDisposable)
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
        totalRecordCount = records.size
        timeline.render(records)
        refreshToolbarActions()
    }

    private fun createMainView(): JComponent {
        val timelineStack = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            background = palette.editorBg
            add(timeline.component, BorderLayout.CENTER)
            add(selectionStatusPanel.component, BorderLayout.SOUTH)
        }
        val lowerPanel = JBPanel<JBPanel<*>>(BorderLayout()).apply {
            background = palette.editorBg
            add(linkContextPanel.component, BorderLayout.NORTH)
            add(composer.component, BorderLayout.CENTER)
        }
        val splitter = JBSplitter(true, 0.8f).apply {
            dividerWidth = 5
            isOpaque = false
            firstComponent = timelineStack
            secondComponent = lowerPanel
            setHonorComponentsMinimumSize(true)
        }
        return splitter
    }

    private fun createNavigationBar(): JComponent {
        val group = DefaultActionGroup().apply {
            add(viewToggleAction)
            add(selectionToggleAction)
            add(exportSelectedAction)
            add(deleteSelectedAction)
        }
        val toolbar = ActionManager.getInstance()
            .createActionToolbar("RetrospectNavToolbar", group, true)
            .apply {
                targetComponent = null
                component.background = palette.editorBg
                component.border = JBUI.Borders.empty()
            }
        navigationToolbar = toolbar
        return JBPanel<JBPanel<*>>(BorderLayout()).apply {
            background = palette.editorBg
            border = JBUI.Borders.empty(6, 12, 4, 12)
            add(toolbar.component, BorderLayout.CENTER)
        }
    }

    private fun switchCard(card: String) {
        if (currentCard == card) return
        currentCard = card
        cards.show(contentStack, card)
        refreshToolbarActions()
    }

    private fun loadSharedNotes() {
        sharedNotes.setContent(storage.getSharedNotes())
    }

    private fun openRecordDetail(record: RetrospectRecord) {
        recordDetailPanel.displayRecord(record)
        switchCard(RECORD_DETAIL_CARD)
    }

    private fun handleDetailSave(recordId: String, updatedComment: String) {
        val records = storage.getRecords()
        val index = records.indexOfFirst { it.id == recordId }
        if (index == -1) return
        val existing = records[index]
        if (existing.comment == updatedComment) return
        storage.replaceRecord(index, existing.copy(comment = updatedComment))
    }

    private fun handleDetailBack() {
        switchCard(RETROSPECTS_CARD)
    }

    private fun setupSelectionTracking(parentDisposable: Disposable) {
        EditorFactory.getInstance().eventMulticaster.addSelectionListener(object : SelectionListener {
            override fun selectionChanged(e: SelectionEvent) {
                if (e.editor.project != project) return
                updateSelectionBanner()
            }
        }, parentDisposable)

        project.messageBus.connect(parentDisposable).subscribe(
            FileEditorManagerListener.FILE_EDITOR_MANAGER,
            object : FileEditorManagerListener {
                override fun selectionChanged(event: FileEditorManagerEvent) {
                    updateSelectionBanner()
                }
            }
        )

        updateSelectionBanner()
    }

    private fun updateSelectionBanner() {
        val editor = FileEditorManager.getInstance(project).selectedTextEditor
        val selectionModel = editor?.selectionModel
        val hasMeaningfulSelection = selectionModel?.hasSelection() == true &&
            selectionModel.selectionStart != selectionModel.selectionEnd
        if (hasMeaningfulSelection) {
            val fileName = editor?.virtualFile?.name?.takeIf { it.isNotBlank() } ?: "current file"
            selectionStatusPanel.showSelectionActive(fileName)
        } else {
            selectionStatusPanel.showIdleState()
        }
    }

    private fun handleSaveRequest(rawBody: String) {
        val body = rawBody.trim()
        if (body.isEmpty()) {
            composer.showEmptyBodyMessage()
            return
        }
        val editor = FileEditorManager.getInstance(project).selectedTextEditor
        val draft = editor?.takeIf { it.selectionModel.hasSelection() }?.let { createDraft(it) }
        val record = draft?.toRecord(body) ?: createGeneralLogRecord(editor, body)
        val linkId = pendingLinkRecord?.id
        val enrichedRecord = record.copy(linkTargetId = linkId ?: record.linkTargetId)
        storage.addRecord(enrichedRecord)
        composer.clear()
        composer.updateStatus("Saved at ${currentTimeString()}")
        clearPendingLink()
    }

    private fun handleSharedNotesSave(rawNotes: String) {
        storage.updateSharedNotes(rawNotes)
        sharedNotes.markSaved(currentTimeString())
    }

    private fun handleSelectionChanged(ids: Set<String>) {
        selectedRecordIds.clear()
        selectedRecordIds.addAll(ids)
        refreshToolbarActions()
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
        refreshToolbarActions()
    }

    private fun selectAllRecords() {
        timeline.selectAllRecords()
    }

    private fun clearSelection() {
        timeline.clearSelection()
    }

    private fun refreshToolbarActions() {
        val timelineActive = currentCard == RETROSPECTS_CARD
        selectionToggleAction.setControlsEnabled(timelineActive)
        selectionToggleAction.updateState(totalRecordCount, selectedRecordIds.size)
        exportSelectedAction.setForceDisabled(!timelineActive)
        deleteSelectedAction.setForceDisabled(!timelineActive)
        navigationToolbar?.updateActionsImmediately()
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
            "Delete DevLog entry captured at ${record.timestamp}?",
            "Delete Log Entry",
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
        StatusBar.Info.set("Copied DevLog link $link", project)
    }

    private fun buildLink(record: RetrospectRecord) = "retrospect://${record.id}"

private inner class SharedNotesToggleAction :
    ToggleAction("Memos", "Toggle Memo List / Notes", AllIcons.General.History) {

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
            e.presentation.text = "Show Memos"
            e.presentation.description = "Switch to memo list"
            e.presentation.icon = AllIcons.General.History
        } else {
            e.presentation.text = "Show Notes"
            e.presentation.description = "Switch to shared notes"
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
                    "File must be saved before capturing a DevLog entry.",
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

    private fun createGeneralLogRecord(editor: Editor?, comment: String): RetrospectRecord {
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
        val fileManager = FileEditorManager.getInstance(project)
        val existingSnapshot = fileManager.openFiles.firstOrNull {
            it.getUserData(SNAPSHOT_FILE_KEY) == record.id
        }
        if (existingSnapshot != null) {
            fileManager.openFile(existingSnapshot, true)
            return
        }
        if (record.fullCodeSnapshot.isBlank()) {
            StatusBar.Info.set("This entry does not have a captured snapshot.", project)
            return
        }
        val baseNameRaw = record.filePath.substringAfterLast('/').takeIf { it.isNotBlank() } ?: "GeneralLog.txt"
        val sanitizedBaseName = baseNameRaw.replace(Regex("[^0-9A-Za-z._-]"), "_")
        val extension = sanitizedBaseName.substringAfterLast('.', "txt")
        val fileName = if (sanitizedBaseName.contains('.')) {
            "DevLog_${sanitizedBaseName}"
        } else {
            "DevLog_${sanitizedBaseName}.$extension"
        }
        val header = buildString {
            appendLine("// DevLog entry captured ${record.timestamp}")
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
            putUserData(SNAPSHOT_FILE_KEY, record.id)
        }

        val descriptor = OpenFileDescriptor(
            project,
            virtualFile,
            (headerLength + record.caretOffset).coerceIn(0, content.length)
        )

        val editor = fileManager.openTextEditor(descriptor, true) ?: return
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
        private const val RECORD_DETAIL_CARD = "record_detail"
        private val SNAPSHOT_FILE_KEY = Key.create<String>("YEOLI_RETROSPECT_SNAPSHOT_ID")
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
        emptyText.text = "Write log entry..."
    }
    private val statusLabel = JBLabel().apply {
        foreground = JBColor.gray
    }
    private val saveButton = JButton("Save Log").apply {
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
                statusLabel.text = if (hasText) "Unsaved changes" else ""
            }
        })
        registerSaveShortcut(descriptionArea) {
            if (saveButton.isEnabled) {
                saveButton.doClick()
            }
        }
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
        statusLabel.text = "Please enter a log entry."
    }

}

private class RecordDetailPanel(
    private val palette: UiPalette,
    private val onRequestSave: (String, String) -> Unit,
    private val onRequestBack: () -> Unit
) {
    private val bodyArea = JBTextArea(12, 40).apply {
        lineWrap = true
        wrapStyleWord = true
        border = JBUI.Borders.empty(8, 12, 8, 12)
        background = palette.editorBg
        foreground = palette.editorFg
        caretColor = palette.editorFg
        font = font.deriveFont(14f)
    }
    private val statusLabel = JBLabel("Autosave ready").apply {
        foreground = JBColor.gray
    }
    private val titleLabel = JBLabel("").apply {
        foreground = palette.editorFg
        border = JBUI.Borders.emptyLeft(4)
    }
    private val backButton = JButton("Back").apply {
        icon = AllIcons.Actions.Back
        addActionListener {
            triggerManualSave()
            onRequestBack()
        }
    }
    private val autoSaveTimer = Timer(AUTO_SAVE_DELAY_MS) {
        performAutoSave()
    }.apply {
        isRepeats = false
    }
    private var hasUnsavedChanges = false
    private var suppressEvent = false
    private var currentRecordId: String? = null

    val component: JComponent = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        background = palette.editorBg
        foreground = palette.editorFg
        add(createHeader(), BorderLayout.NORTH)
        add(JBScrollPane(bodyArea).apply {
            border = JBUI.Borders.empty()
            background = palette.editorBg
            viewport.background = palette.editorBg
        }, BorderLayout.CENTER)
        add(createFooter(), BorderLayout.SOUTH)
    }

    init {
        bodyArea.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: javax.swing.event.DocumentEvent) {
                if (suppressEvent) return
                hasUnsavedChanges = true
                statusLabel.text = "Auto-saving..."
                scheduleAutoSave()
            }
        })
        registerSaveShortcut(bodyArea) {
            triggerManualSave()
        }
    }

    fun displayRecord(record: RetrospectRecord) {
        currentRecordId = record.id
        titleLabel.text = buildTitle(record)
        suppressEvent = true
        bodyArea.text = record.comment
        bodyArea.caretPosition = bodyArea.text.length
        suppressEvent = false
        hasUnsavedChanges = false
        cancelAutoSave()
        statusLabel.text = "Autosave ready"
        bodyArea.requestFocusInWindow()
    }

    private fun createHeader(): JComponent =
        JBPanel<JBPanel<*>>(BorderLayout()).apply {
            background = palette.editorBg
            border = JBUI.Borders.empty(8, 12, 4, 12)
            val leftGroup = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
                background = palette.editorBg
                add(backButton)
                add(titleLabel)
            }
            add(leftGroup, BorderLayout.WEST)
        }

    private fun createFooter(): JComponent = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        background = palette.editorBg
        border = JBUI.Borders.empty(8, 12, 12, 12)
        add(statusLabel, BorderLayout.WEST)
    }

    private fun buildTitle(record: RetrospectRecord): String {
        val fileSegment = record.filePath.substringAfterLast('/').ifBlank { "General Log" }
        val formattedTime = runCatching { LocalDateTime.parse(record.timestamp) }
            .getOrNull()
            ?.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            ?: record.timestamp
        return "$fileSegment · $formattedTime"
    }

    private fun scheduleAutoSave() {
        if (!hasUnsavedChanges) return
        autoSaveTimer.restart()
    }

    private fun cancelAutoSave() {
        if (autoSaveTimer.isRunning) {
            autoSaveTimer.stop()
        }
    }

    private fun performAutoSave() {
        if (!hasUnsavedChanges) return
        val recordId = currentRecordId ?: return
        hasUnsavedChanges = false
        onRequestSave(recordId, bodyArea.text)
        statusLabel.text = "Saved"
    }

    private fun triggerManualSave() {
        if (!hasUnsavedChanges) return
        cancelAutoSave()
        performAutoSave()
    }

    companion object {
        private const val AUTO_SAVE_DELAY_MS = 1500
    }
}

private class SharedNotesPanel(
    private val palette: UiPalette,
    private val onRequestSave: (String) -> Unit
) {
    private val autoSaveTimer = Timer(AUTO_SAVE_DELAY_MS) {
        performAutoSave()
    }.apply {
        isRepeats = false
    }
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
    private var hasUnsavedChanges = false
    private var suppressEvent = false

    val component: JComponent = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        background = palette.editorBg
        foreground = palette.editorFg
        border = JBUI.Borders.empty(12, 0, 0, 0)
        val header = JBLabel("Notes").apply {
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
                hasUnsavedChanges = true
                statusLabel.text = "Saving..."
                scheduleAutoSave()
            }
        })
        registerSaveShortcut(notesArea) {
            triggerManualSave()
        }
    }

    private fun createControls(): JComponent = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        background = palette.editorBg
        border = JBUI.Borders.empty(0, 12, 12, 12)
        add(statusLabel, BorderLayout.WEST)
    }

    fun setContent(value: String) {
        suppressEvent = true
        notesArea.text = value
        suppressEvent = false
        hasUnsavedChanges = false
        cancelAutoSave()
        statusLabel.text = "Saved"
    }

    fun markSaved(timestamp: String) {
        cancelAutoSave()
        hasUnsavedChanges = false
        statusLabel.text = "Saved at $timestamp"
    }

    private fun scheduleAutoSave() {
        if (!hasUnsavedChanges) return
        autoSaveTimer.restart()
    }

    private fun cancelAutoSave() {
        if (autoSaveTimer.isRunning) {
            autoSaveTimer.stop()
        }
    }

    private fun performAutoSave() {
        if (!hasUnsavedChanges) return
        statusLabel.text = "Auto-saving..."
        hasUnsavedChanges = false
        onRequestSave(notesArea.text)
    }

    private fun triggerManualSave() {
        if (!hasUnsavedChanges) return
        cancelAutoSave()
        performAutoSave()
    }

    companion object {
        private const val AUTO_SAVE_DELAY_MS = 2000
    }
}

private class SelectionStatusPanel(
    private val palette: UiPalette
) {
    private val infoLabel = JBLabel().apply {
        foreground = JBColor.gray
        font = font.deriveFont(font.size2D - 1f)
        horizontalAlignment = JBLabel.LEFT
        verticalAlignment = JBLabel.CENTER
    }

    val component: JComponent = JBPanel<JBPanel<*>>(BorderLayout()).apply {
        background = palette.editorBg
        foreground = palette.editorFg
        border = JBUI.Borders.empty(4, 12, 4, 12)
        add(infoLabel, BorderLayout.CENTER)
        val fixedHeight = 30
        preferredSize = JBUI.size(0, fixedHeight)
        minimumSize = JBUI.size(0, fixedHeight)
    }

    init {
        showIdleState()
    }

    fun showSelectionActive(fileName: String) {
        infoLabel.text = "Selected $fileName"
        infoLabel.foreground = JBColor.gray
    }

    fun showIdleState() {
        infoLabel.text = "Select code to attach it to your memo."
        infoLabel.foreground = JBColor.gray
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
        val title = record.filePath.substringAfterLast('/').ifBlank { "General Log" }
        titleLabel.text = "Linking to: $title · ${record.id.take(8)}"
        component.isVisible = true
    }

    fun hide() {
        component.isVisible = false
        titleLabel.text = ""
    }
}

private fun registerSaveShortcut(component: JComponent, action: () -> Unit) {
    if (GraphicsEnvironment.isHeadless()) return
    val shortcutMask = Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx
    val actionKey = "devlog.saveShortcut.${component.hashCode()}"
    val keyStrokes = listOf(
        KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, shortcutMask),
        KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, shortcutMask or KeyEvent.SHIFT_DOWN_MASK)
    )
    keyStrokes.forEach { keyStroke ->
        component.getInputMap(JComponent.WHEN_FOCUSED).put(keyStroke, actionKey)
        component.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(keyStroke, actionKey)
    }
    component.actionMap.put(actionKey, object : AbstractAction() {
        override fun actionPerformed(e: ActionEvent?) {
            action()
        }
    })
    if (component is JTextComponent) {
        component.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                val metaCombo = e.isMetaDown || e.isControlDown
                if (metaCombo && e.keyCode == KeyEvent.VK_ENTER) {
                    e.consume()
                    action()
                }
            }
        })
    }
}

private class DeleteSelectedAction(
    private val project: Project,
    private val selectionProvider: () -> List<RetrospectRecord>,
    private val onDelete: (List<RetrospectRecord>) -> Unit
) : DumbAwareAction("Delete Selected Logs", "Delete all checked DevLog entries", AllIcons.Actions.GC) {

    private var forceDisabled = false

    fun setForceDisabled(disabled: Boolean) {
        forceDisabled = disabled
    }

    override fun actionPerformed(e: AnActionEvent) {
        if (forceDisabled) return
        val selected = selectionProvider()
        if (selected.isEmpty()) {
            NotificationGroupManager.getInstance()
                .getNotificationGroup("YeoliRetrospectNotifications")
                ?.createNotification("Delete Selected Logs", "No DevLog entries are selected.", NotificationType.WARNING)
                ?.notify(project)
            return
        }
        val confirmed = Messages.showYesNoDialog(
            project,
            "Delete ${selected.size} selected DevLog entries?",
            "Delete Selected Logs",
            Messages.getQuestionIcon()
        )
        if (confirmed == Messages.YES) {
            onDelete(selected)
        }
    }

    override fun update(e: AnActionEvent) {
        super.update(e)
        e.presentation.isEnabled = !forceDisabled && selectionProvider().isNotEmpty()
    }
}

private class ToggleSelectionAction(
    private val onSelectAll: () -> Unit,
    private val onClearSelection: () -> Unit
) : DumbAwareAction("Select All Logs", "Select every DevLog entry", AllIcons.Actions.Selectall) {

    private var totalItems: Int = 0
    private var selectedItems: Int = 0
    private var controlsEnabled: Boolean = true

    fun updateState(total: Int, selected: Int) {
        totalItems = total
        selectedItems = selected
    }

    fun setControlsEnabled(enabled: Boolean) {
        controlsEnabled = enabled
    }

    override fun actionPerformed(e: AnActionEvent) {
        if (!controlsEnabled || totalItems == 0) return
        if (selectedItems == totalItems) {
            onClearSelection()
        } else {
            onSelectAll()
        }
    }

    override fun update(e: AnActionEvent) {
        super.update(e)
        val hasRecords = totalItems > 0
        val allSelected = hasRecords && selectedItems == totalItems
        e.presentation.isEnabled = controlsEnabled && hasRecords
        if (allSelected) {
            e.presentation.text = "Clear Selection"
            e.presentation.description = "Clear all DevLog selections"
            e.presentation.icon = AllIcons.Actions.Unselectall
        } else {
            e.presentation.text = "Select All"
            e.presentation.description = "Select every DevLog entry"
            e.presentation.icon = AllIcons.Actions.Selectall
        }
    }
}
