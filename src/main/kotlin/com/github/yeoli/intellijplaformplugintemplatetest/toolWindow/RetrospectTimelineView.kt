package com.github.yeoli.intellijplaformplugintemplatetest.toolWindow

import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectRecord
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.swing.JComponent
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JScrollPane
import javax.swing.SwingUtilities

private const val MAX_SNIPPET_LENGTH = 160

class RetrospectTimelineView(
    private val palette: UiPalette,
    private val interactions: Interactions
) {

    data class Interactions(
        val onEdit: (RetrospectRecord, Int) -> Unit,
        val onSnapshot: (RetrospectRecord) -> Unit,
        val onDelete: (Int, RetrospectRecord) -> Unit,
        val onCopyLink: (RetrospectRecord) -> Unit,
        val onLinkTo: (RetrospectRecord) -> Unit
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
        addMouseWheelListener { e ->
            val scrollBar = verticalScrollBar
            val delta = e.unitsToScroll * scrollBar.unitIncrement
            scrollBar.value = (scrollBar.value + delta).coerceIn(scrollBar.minimum, scrollBar.maximum)
        }
    }
    val component: JComponent = scrollPane

    private val rowByIndex = mutableMapOf<Int, ListRow>()
    private var selectedIndex: Int? = null
    private var records: List<RetrospectRecord> = emptyList()

    fun render(records: List<RetrospectRecord>) {
        this.records = records
        listPanel.removeAll()
        rowByIndex.clear()
        selectedIndex = null

        if (records.isEmpty()) {
            val placeholder = JBLabel("No retrospectives recorded yet.").apply {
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
                            insets = Insets(12, 4, 4, 4)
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

    private fun createDateLabel(date: String) = JBLabel(date).apply {
        font = JBFont.medium()
        foreground = JBColor.gray
        border = JBUI.Borders.empty(4, 12, 4, 12)
    }

    private inner class ListRow(
        private val record: RetrospectRecord,
        private val recordIndex: Int
    ) : JBPanel<JBPanel<*>>(BorderLayout()) {

        private val defaultBorder = JBUI.Borders.empty(10, 12)
        private val selectedBorder = JBUI.Borders.merge(
            JBUI.Borders.customLine(palette.borderColor, 1),
            JBUI.Borders.empty(8, 10),
            true
        )

        init {
            isOpaque = true
            background = palette.listRowBg
            border = defaultBorder

            val title = record.filePath.substringAfterLast('/').ifBlank { "General Note" }
            val header = JBPanel<JBPanel<*>>(BorderLayout()).apply {
                isOpaque = false
                val timeLabel = JBLabel(formatTime(record.timestamp)).apply {
                    foreground = JBColor.gray
                    font = JBFont.small()
                }
                val titleLabel = JBLabel(title).apply {
                    font = JBFont.medium()
                    border = JBUI.Borders.empty(0, 8, 0, 0)
                }
                add(timeLabel, BorderLayout.WEST)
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
                if (record.selectedSnippet.isNotBlank()) {
                    add(JBLabel("Snippet captured").apply {
                        foreground = JBColor.gray
                        font = JBFont.small()
                    })
                }
            }

            add(header, BorderLayout.NORTH)
            add(snippet, BorderLayout.CENTER)
            add(meta, BorderLayout.SOUTH)

            componentPopupMenu = createPopupMenu()
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        selectRow(recordIndex)
                        if (e.clickCount == 2) {
                            interactions.onSnapshot(record)
                        }
                    } else if (SwingUtilities.isRightMouseButton(e)) {
                        selectRow(recordIndex)
                    }
                }
            })
        }

        fun setSelected(selected: Boolean) {
            background = if (selected) palette.listRowSelectedBg else palette.listRowBg
            border = if (selected) selectedBorder else defaultBorder
        }

        private fun createPopupMenu() = JPopupMenu().apply {
            add(JMenuItem("Edit Comment").apply {
                addActionListener {
                    selectRow(recordIndex, ensureVisible = true)
                    interactions.onEdit(record, recordIndex)
                }
            })
            add(JMenuItem("Copy Link").apply {
                addActionListener { interactions.onCopyLink(record) }
            })
            add(JMenuItem("Link To This Comment").apply {
                addActionListener {
                    selectRow(recordIndex, ensureVisible = true)
                    interactions.onLinkTo(record)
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
    }

    private fun truncate(value: String): String =
        if (value.length <= MAX_SNIPPET_LENGTH) value else value.take(MAX_SNIPPET_LENGTH - 1).trimEnd() + "…"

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
