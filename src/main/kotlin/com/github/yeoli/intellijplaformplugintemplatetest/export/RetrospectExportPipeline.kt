package com.github.yeoli.intellijplaformplugintemplatetest.export

import com.github.yeoli.intellijplaformplugintemplatetest.export.model.RetrospectJournal
import com.github.yeoli.intellijplaformplugintemplatetest.export.model.RetrospectNote
import com.github.yeoli.intellijplaformplugintemplatetest.export.model.TimelineEntry
import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectRecord
import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectStorageService
import com.intellij.openapi.project.Project
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class RetrospectExportPipeline(
    private val project: Project
) {

    data class ExportPayload(
        val content: String,
        val fileExtension: String,
        val defaultFileName: String
    )

    fun buildPayload(recordsOverride: List<RetrospectRecord>? = null): ExportPayload {
        val storage = RetrospectStorageService.getInstance(project)
        val exportedAt = Instant.now()
        val state = storage.state

        val targetRecords = recordsOverride ?: state.records
        val notes = RetrospectNotePreprocessor.prepare(targetRecords)
        val enrichedNotes = applyLinkContext(notes)
        val timeline = RetrospectTimelineSummarizer.summarize(enrichedNotes)
        val journal = RetrospectJournalGenerator.generate(enrichedNotes)
        return buildPayloadInternal(enrichedNotes, journal, timeline, exportedAt)
    }

    private fun buildPayloadInternal(
        notes: List<RetrospectNote>,
        journal: RetrospectJournal,
        timeline: List<TimelineEntry>,
        exportedAt: Instant
    ): ExportPayload {
        val projectName = project.name
        val exporter = RetrospectMarkdownExporter(
            projectName = projectName,
            exportedAt = exportedAt,
            notes = notes,
            journal = journal,
            timelineSummary = timeline
        )
        return ExportPayload(
            content = exporter.build(),
            fileExtension = "txt",
            defaultFileName = "devlog-log-${timestampSuffix(exportedAt)}.txt"
        )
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
