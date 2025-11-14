package com.github.yeoli.intellijplaformplugintemplatetest.toolWindow

import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectRecord
import com.intellij.icons.AllIcons
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.AWTEvent
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.Color
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.swing.JComponent
import javax.swing.JCheckBox
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JScrollPane
import javax.swing.SwingUtilities

private const val MAX_SNIPPET_LENGTH = 160
private val ACTIVATED_ROW_COLOR = JBColor(Color(0x2e, 0x43, 0x6e), Color(0x2e, 0x43, 0x6e))
private val SELECTED_ROW_COLOR = JBColor(Color(0x43, 0x45, 0x4a), Color(0x43, 0x45, 0x4a))
private val TITLE_MUTED_COLOR = JBColor(Color(0x88, 0x88, 0x88), Color(0xc0, 0xc0, 0xc0))
private val DATE_LABEL_BG = JBColor(Color(0xf5, 0xf6, 0xf8), Color(0x1e, 0x1f, 0x22))
private val DATE_LABEL_BORDER = JBColor(Color(0xe3, 0xe6, 0xed), Color(0x33, 0x34, 0x38))
private val DATE_LABEL_TEXT = JBColor(Color(0x4d5160), Color(0xb8bcc9))

class RetrospectTimelineView(
    private val palette: UiPalette,
    private val interactions: Interactions
) {

    data class Interactions(
        val onEdit: (RetrospectRecord, Int) -> Unit,
        val onSnapshot: (RetrospectRecord) -> Unit,
        val onDelete: (Int, RetrospectRecord) -> Unit,
        val onCopyLink: (RetrospectRecord) -> Unit,
        val onLinkTo: (RetrospectRecord) -> Unit,
        val onSelectionChanged: (Set<String>) -> Unit
    )

    private val listPanel = JBPanel<JBPanel<*>>(GridBagLayout()).apply {
        border = JBUI.Borders.empty(8)
        isOpaque = false
        background = JBColor.PanelBackground
    }
    private val scrollPane = JScrollPane(listPanel).apply {
        border = JBUI.Borders.empty()
        background = JBColor.PanelBackground
        viewport.background = JBColor.PanelBackground
        horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
        verticalScrollBar.unitIncrement = 24
    }
    val component: JComponent = scrollPane

    private val rowByIndex = mutableMapOf<Int, ListRow>()
    private var selectedIndex: Int? = null
    private var records: List<RetrospectRecord> = emptyList()
    private val selectedRecordIds = linkedSetOf<String>()
    private var activatedRecordId: String? = null

    fun render(records: List<RetrospectRecord>) {
        this.records = records
        listPanel.removeAll()
        rowByIndex.clear()
        selectedIndex = null
        val existingIds = records.map { it.id }.toSet()
        selectedRecordIds.retainAll(existingIds)

        if (records.isEmpty()) {
            val placeholder = JBLabel("No DevLog entries recorded yet.").apply {
                border = JBUI.Borders.empty(32)
                horizontalAlignment = JBLabel.CENTER
                foreground = JBColor.gray
            }
            listPanel.add(
                placeholder,
                GridBagConstraints().apply {
                    gridx = 0
                    gridy = 0
                    weightx = 1.0
                    fill = GridBagConstraints.HORIZONTAL
                }
            )
        } else {
            var gridY = 0
            var currentDate: String? = null
            records.forEachIndexed { index, record ->
                val recordDate = formatDate(record.timestamp)
                if (recordDate != currentDate) {
                    currentDate = recordDate
                    listPanel.add(
                        createDateLabel(recordDate),
                        GridBagConstraints().apply {
                            gridx = 0
                            gridy = gridY++
                            weightx = 1.0
                            fill = GridBagConstraints.HORIZONTAL
                            insets = Insets(12, 0, 6, 0)
                        }
                    )
                }
                val row = ListRow(record, index)
                rowByIndex[index] = row
                listPanel.add(
                    row,
                    GridBagConstraints().apply {
                        gridx = 0
                        gridy = gridY++
                        weightx = 1.0
                        fill = GridBagConstraints.HORIZONTAL
                        insets = Insets(2, 0, 2, 0)
                    }
                )
            }
            listPanel.add(
                JPanel(),
                GridBagConstraints().apply {
                    gridx = 0
                    gridy = gridY
                    weightx = 1.0
                    weighty = 1.0
                    fill = GridBagConstraints.BOTH
                }
            )
        }

        listPanel.revalidate()
        listPanel.repaint()
        interactions.onSelectionChanged(selectedRecordIds.toSet())
    }

    fun selectAllRecords() {
        selectedRecordIds.clear()
        selectedRecordIds.addAll(records.map { it.id })
        rowByIndex.values.forEach { it.setChecked(true) }
        interactions.onSelectionChanged(selectedRecordIds.toSet())
    }

    fun clearSelection() {
        if (selectedRecordIds.isEmpty()) return
        selectedRecordIds.clear()
        rowByIndex.values.forEach { it.setChecked(false) }
        interactions.onSelectionChanged(emptySet())
    }

    private fun selectRow(index: Int, ensureVisible: Boolean = false) {
        if (selectedIndex == index) return
        selectedIndex?.let { rowByIndex[it]?.setSelected(false) }
        selectedIndex = index
        rowByIndex[index]?.let {
            it.setSelected(true)
            if (ensureVisible) {
                SwingUtilities.invokeLater { it.scrollIntoView() }
            }
        }
    }

    fun navigateToRecord(recordId: String): Boolean {
        val index = records.indexOfFirst { it.id == recordId }
        if (index == -1) return false
        selectRow(index, ensureVisible = true)
        return true
    }

    private fun createDateLabel(date: String): JComponent =
        JBPanel<JBPanel<*>>(BorderLayout()).apply {
            isOpaque = true

            // 1) 날짜 배경색을 더 어둡게 조정
            background = JBColor(
                Color(0x1e1f22),  // 라이트 모드용 더 어두운 회색
                Color(0x1e1f22)   // 다크 모드용 더 어두운 톤
            )

            // 2) 좌우 패딩 없이 border를 간단하게
            border = JBUI.Borders.empty(6, 0, 6, 0)

            // 3) 날짜 텍스트 패딩 추가 및 시각적으로 더 명확하게
            add(
                JBLabel(date).apply {
                    foreground = JBColor(Color(0xd0d3d8), Color(0xd0d3d8)) // 더 밝은 텍스트
                    font = JBFont.medium()
                    border = JBUI.Borders.empty(0, 12, 0, 12) // ← 텍스트 좌우 간격
                },
                BorderLayout.WEST
            )
        }

    private inner class ListRow(
        private val record: RetrospectRecord,
        private val recordIndex: Int
    ) : JBPanel<JBPanel<*>>(BorderLayout()) {

        private val defaultBorder = JBUI.Borders.empty(10, 12)
        private var isRowSelected = false
        private lateinit var rowContainer: JBPanel<JBPanel<*>>
        private lateinit var timeLabel: JBLabel
        private lateinit var titleLabel: JBLabel
        private val checkBox: JCheckBox
        private var suppressToggle = false

        init {
            isOpaque = true
            background = palette.listRowBg
            border = defaultBorder

            checkBox = JCheckBox().apply {
                isOpaque = false
                isSelected = selectedRecordIds.contains(record.id)
                addActionListener {
                    if (!suppressToggle) {
                        toggleSelection(record.id, isSelected)
                    }
                }
            }

            val content = JBPanel<JBPanel<*>>(BorderLayout()).apply {
                isOpaque = false
            }

            val title = record.filePath.substringAfterLast('/').ifBlank { "General Log" }
            val timePanel = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
                isOpaque = false
            }
            timeLabel = JBLabel(formatTime(record.timestamp)).apply {
                foreground = JBColor.gray
                font = JBFont.small()
            }
            timePanel.add(timeLabel)
            if (record.fullCodeSnapshot.isNotBlank()) {
                timePanel.add(JBLabel(AllIcons.Actions.Preview).apply {
                    toolTipText = "Snapshot included"
                })
            }
            val header = JBPanel<JBPanel<*>>(BorderLayout()).apply {
                isOpaque = false
                titleLabel = JBLabel(title).apply {
                    font = JBFont.medium()
                    foreground = TITLE_MUTED_COLOR
                    border = JBUI.Borders.empty(0, 8, 0, 0)
                }
                add(timePanel, BorderLayout.WEST)
                add(titleLabel, BorderLayout.CENTER)
            }

            val snippet = JBTextArea(
                truncate(record.comment.replace("\n", " ").ifBlank { "(No comment provided)" })
            ).apply {
                lineWrap = true
                wrapStyleWord = true
                isEditable = false
                isOpaque = false
                border = JBUI.Borders.empty(6, 0, 4, 0)
            }

            val meta = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 12, 0)).apply {
                isOpaque = false
                foreground = JBColor.gray
            }

            val footer = meta
            content.add(header, BorderLayout.NORTH)
            content.add(snippet, BorderLayout.CENTER)
            content.add(footer, BorderLayout.SOUTH)

            rowContainer = JBPanel<JBPanel<*>>(BorderLayout()).apply {
                isOpaque = true
                background = palette.listRowBg
                add(checkBox, BorderLayout.WEST)
                add(content, BorderLayout.CENTER)
            }

            add(rowContainer, BorderLayout.CENTER)
            updateBackground()
            propagateClicks(content)
            propagateClicks(snippet)
            propagateClicks(meta)

            componentPopupMenu = createPopupMenu()
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        selectRow(recordIndex)
                        if (e.clickCount == 2) {
                            interactions.onSnapshot(record)
                            markActivated(record.id)
                        }
                    } else if (SwingUtilities.isRightMouseButton(e)) {
                        selectRow(recordIndex)
                    }
                }

            })
        }

        fun setSelected(selected: Boolean) {
            isRowSelected = selected
            border = defaultBorder
            updateBackground()
        }

        private fun createPopupMenu() = JPopupMenu().apply {
            add(JMenuItem("Edit Comment").apply {
                addActionListener {
                    selectRow(recordIndex, ensureVisible = true)
                    interactions.onEdit(record, recordIndex)
                }
            })
            add(JMenuItem("Delete").apply {
                addActionListener { interactions.onDelete(recordIndex, record) }
            })
        }

        fun scrollIntoView() {
            SwingUtilities.invokeLater {
                val container = parent as? JComponent ?: return@invokeLater
                container.scrollRectToVisible(bounds)
            }
        }

        private fun updateBackground() {
            val base = when {
                record.id == activatedRecordId -> ACTIVATED_ROW_COLOR
                isRowSelected -> SELECTED_ROW_COLOR
                else -> palette.listRowBg
            }
            background = base
            rowContainer.background = base
        }

        fun setChecked(checked: Boolean) {
            suppressToggle = true
            checkBox.isSelected = checked
            suppressToggle = false
        }

        fun refreshVisualState() = updateBackground()

        private fun propagateClicks(component: JComponent) {
            component.addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    when {
                        SwingUtilities.isLeftMouseButton(e) -> {
                            this@ListRow.dispatchEvent(SwingUtilities.convertMouseEvent(component, e, this@ListRow))
                        }

                        SwingUtilities.isRightMouseButton(e) -> {
                            selectRow(recordIndex)
                            showPopup(e)
                        }
                    }
                }

                override fun mousePressed(e: MouseEvent) = showPopup(e)

                override fun mouseReleased(e: MouseEvent) = showPopup(e)

                private fun showPopup(e: MouseEvent) {
                    if (e.isPopupTrigger) {
                        selectRow(recordIndex)
                        this@ListRow.componentPopupMenu?.show(e.component, e.x, e.y)
                    }
                }
            })
        }
    }

    private fun truncate(value: String): String =
        if (value.length <= MAX_SNIPPET_LENGTH) value else value.take(MAX_SNIPPET_LENGTH - 1).trimEnd() + "…"

    private fun toggleSelection(recordId: String, selected: Boolean) {
        val changed = if (selected) {
            selectedRecordIds.add(recordId)
        } else {
            selectedRecordIds.remove(recordId)
        }
        if (changed) {
            interactions.onSelectionChanged(selectedRecordIds.toSet())
        }
    }

    private fun markActivated(recordId: String) {
        if (activatedRecordId == recordId) return
        activatedRecordId = recordId
        rowByIndex.values.forEach { it.refreshVisualState() }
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
}
