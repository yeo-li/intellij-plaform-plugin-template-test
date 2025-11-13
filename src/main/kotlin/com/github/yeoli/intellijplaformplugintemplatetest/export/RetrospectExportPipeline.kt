package com.github.yeoli.intellijplaformplugintemplatetest.export

import com.github.yeoli.intellijplaformplugintemplatetest.export.model.RetrospectJournal
import com.github.yeoli.intellijplaformplugintemplatetest.export.model.RetrospectNote
import com.github.yeoli.intellijplaformplugintemplatetest.export.model.TimelineEntry
import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectStorageService
import com.intellij.openapi.project.Project
import com.intellij.util.xmlb.XmlSerializer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class RetrospectExportPipeline(
    private val project: Project
) {

    data class ExportPayload(
        val content: String,
        val fileExtension: String,
        val defaultFileName: String,
        val description: String
    )

    fun buildPayload(mode: RetrospectExportMode): ExportPayload {
        val storage = RetrospectStorageService.getInstance(project)
        val exportedAt = Instant.now()
        val state = storage.state

        return when (mode) {
            RetrospectExportMode.DEVELOPER -> {
                val element = XmlSerializer.serialize(state)
                ExportPayload(
                    content = element.toString(),
                    fileExtension = "xml",
                    defaultFileName = "retrospective-developer-${timestampSuffix(exportedAt)}.xml",
                    description = "Developer XML export"
                )
            }
            else -> {
                val notes = RetrospectNotePreprocessor.prepare(state.records)
                val enrichedNotes = applyLinkContext(notes)
                val timeline = RetrospectTimelineSummarizer.summarize(enrichedNotes)
                val journal = RetrospectJournalGenerator.generate(enrichedNotes)
                buildRichPayload(mode, enrichedNotes, journal, timeline, exportedAt)
            }
        }
    }

    private fun buildRichPayload(
        mode: RetrospectExportMode,
        notes: List<RetrospectNote>,
        journal: RetrospectJournal,
        timeline: List<TimelineEntry>,
        exportedAt: Instant
    ): ExportPayload {
        val projectName = project.name
        return when (mode) {
            RetrospectExportMode.WRITER -> {
                val exporter = RetrospectMarkdownExporter(projectName, exportedAt, notes, journal, timeline)
                ExportPayload(
                    content = exporter.build(),
                    fileExtension = "md",
                    defaultFileName = "retrospective-writer-${timestampSuffix(exportedAt)}.md",
                    description = "Writer-friendly Markdown export"
                )
            }
            RetrospectExportMode.AI -> {
                val exporter = RetrospectJsonExporter(projectName, exportedAt, notes, journal, timeline)
                ExportPayload(
                    content = exporter.build(),
                    fileExtension = "json",
                    defaultFileName = "retrospective-ai-${timestampSuffix(exportedAt)}.json",
                    description = "AI-ready JSON export"
                )
            }
            RetrospectExportMode.DEVELOPER -> error("Handled earlier")
        }
    }

    private fun applyLinkContext(notes: List<RetrospectNote>): List<RetrospectNote> {
        val inbound = mutableMapOf<String, MutableList<String>>()
        notes.forEach { note ->
            note.linkTargetId?.let { target ->
                inbound.computeIfAbsent(target) { mutableListOf() }.add(note.id)
            }
        }
        return notes.map { note ->
            note.copy(linkedFrom = inbound[note.id]?.toList() ?: emptyList())
        }
    }

    private fun timestampSuffix(instant: Instant): String =
        FILE_NAME_FORMATTER.format(instant)

    companion object {
        private val FILE_NAME_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault())
    }
}
