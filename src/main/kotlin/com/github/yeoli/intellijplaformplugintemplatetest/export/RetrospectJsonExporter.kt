package com.github.yeoli.intellijplaformplugintemplatetest.export

import com.github.yeoli.intellijplaformplugintemplatetest.export.model.RetrospectJournal
import com.github.yeoli.intellijplaformplugintemplatetest.export.model.RetrospectNote
import com.github.yeoli.intellijplaformplugintemplatetest.export.model.TimelineEntry
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class RetrospectJsonExporter(
    private val projectName: String,
    private val exportedAt: Instant,
    private val notes: List<RetrospectNote>,
    private val journal: RetrospectJournal,
    private val timeline: List<TimelineEntry>
) {

    private val formatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(ZoneId.systemDefault())

    fun build(): String {
        val builder = StringBuilder()
        builder.append("{")
        builder.append("\"project\":").append(string(projectName)).append(',')
        builder.append("\"exportedAt\":").append(string(formatter.format(exportedAt))).append(',')
        builder.append("\"notesCount\":").append(notes.size).append(',')
        builder.append("\"notes\":[")
        notes.sortedBy { it.timestamp }.forEachIndexed { index, note ->
            if (index > 0) builder.append(',')
            builder.append("{")
            builder.append("\"noteId\":").append(string(note.id)).append(',')
            builder.append("\"timestamp\":").append(string(note.timestampRaw)).append(',')
            builder.append("\"comment\":").append(string(note.comment)).append(',')
            builder.append("\"commit\":").append(string(note.commitHash ?: "")).append(',')
            builder.append("\"file\":").append(string(note.filePath)).append(',')
            builder.append("\"snippet\":").append(string(note.snippet ?: "")).append(',')
            val snapshotValue = note.fullSnapshot ?: ""
            builder.append("\"fullSnapshot\":").append(string(snapshotValue)).append(',')
            builder.append("\"diffExcerpt\":").append(string(note.diffExcerpt ?: "")).append(',')
            builder.append("\"linkedTo\":").append(string(note.linkTargetId ?: "")).append(',')
            builder.append("\"linkedFrom\":").append(array(note.linkedFrom)).append(',')
            builder.append("\"visibleLines\":").append(string(note.visibleLines?.let { "${it.first}-${it.last}" } ?: ""))
            builder.append("}")
        }
        builder.append("],")
        builder.append("\"timelineSummary\":[")
        timeline.forEachIndexed { index, entry ->
            if (index > 0) builder.append(',')
            builder.append("{\"time\":").append(string(entry.timeLabel))
                .append(",\"task\":").append(string(entry.taskLabel)).append("}")
        }
        builder.append("],")
        builder.append("\"journal\":").append(journalToJson())
        builder.append("}")
        return builder.toString()
    }

    private fun journalToJson(): String {
        val builder = StringBuilder()
        builder.append("{")
        builder.append("\"goal\":").append(string(journal.goal)).append(',')
        builder.append("\"mainWork\":").append(array(journal.mainWork)).append(',')
        builder.append("\"problemsAndInsights\":").append(array(journal.problemsAndInsights)).append(',')
        builder.append("\"learnings\":").append(array(journal.learnings)).append(',')
        builder.append("\"nextSteps\":").append(array(journal.nextSteps)).append(',')
        builder.append("\"reflection\":").append(string(journal.reflection))
        builder.append("}")
        return builder.toString()
    }

    private fun array(values: List<String>): String =
        values.joinToString(prefix = "[", postfix = "]") { string(it) }

    private fun string(value: String): String =
        "\"${value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")}\""
}
