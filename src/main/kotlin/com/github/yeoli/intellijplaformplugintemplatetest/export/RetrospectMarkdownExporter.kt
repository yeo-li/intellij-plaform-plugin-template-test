package com.github.yeoli.intellijplaformplugintemplatetest.export

import com.github.yeoli.intellijplaformplugintemplatetest.export.model.RetrospectJournal
import com.github.yeoli.intellijplaformplugintemplatetest.export.model.RetrospectNote
import com.github.yeoli.intellijplaformplugintemplatetest.export.model.TimelineEntry
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class RetrospectMarkdownExporter(
    private val projectName: String,
    private val exportedAt: Instant,
    private val notes: List<RetrospectNote>,
    private val journal: RetrospectJournal,
    private val timelineSummary: List<TimelineEntry>
) {

    private val dateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE_TIME.withZone(ZoneId.systemDefault())

    fun build(): String {
        val builder = StringBuilder()
        builder.appendLine("# Retrospective Export")
        builder.appendLine("- Project: $projectName")
        builder.appendLine("- Exported At: ${dateTimeFormatter.format(exportedAt)}")
        builder.appendLine("- Notes Count: ${notes.size}")
        builder.appendLine()

        val sortedNotes = notes.sortedBy { it.timestamp }
        val noteNumberMap = sortedNotes.withIndex().associate { it.value.id to it.index + 1 }
        sortedNotes.forEachIndexed { index, note ->
            appendNote(builder, note, index + 1, noteNumberMap)
            builder.appendLine()
        }

        builder.appendLine("# Timeline Summary")
        if (timelineSummary.isEmpty()) {
            builder.appendLine("- No qualifying notes.")
        } else {
            timelineSummary.forEach {
                builder.appendLine("- ${it.timeLabel} — ${it.taskLabel}")
            }
        }
        builder.appendLine()

        appendJournal(builder)

        return builder.toString().trimEnd()
    }

    private fun appendNote(
        builder: StringBuilder,
        note: RetrospectNote,
        number: Int,
        noteNumberMap: Map<String, Int>
    ) {
        builder.appendLine("## Note $number — ${note.timestampRaw}")
        builder.appendLine("<a id=\"note-${note.id}\"></a>")
        builder.appendLine("**Comment:** ${note.comment.ifBlank { "_(empty)_" }}  ")
        builder.appendLine("**Commit:** `${note.commitHash ?: "N/A"}`  ")
        val fileDisplay = if (note.filePath.isBlank()) "_General Note_" else "`${note.filePath}`"
        builder.appendLine("**File:** $fileDisplay  ")
        val visible = note.visibleLines?.let { "${it.first}-${it.last}" } ?: "N/A"
        builder.appendLine("**Visible Lines:** $visible  ")
        builder.appendLine("**Linked To:** ${formatLinkedTo(note, noteNumberMap)}  ")
        builder.appendLine("**Linked From:** ${formatLinkedFrom(note, noteNumberMap)}  ")
        builder.appendLine()
        builder.appendLine("### Code Snippet")
        val language = languageHint(note.filePath)
        builder.appendLine("```$language")
        builder.appendLine(note.snippet ?: "// No snippet captured.")
        builder.appendLine("```")
        builder.appendLine()
        builder.appendLine("<details>")
        builder.appendLine("<summary>Full Snapshot</summary>")
        builder.appendLine()
        builder.appendLine("```$language")
        builder.appendLine(note.fullSnapshot ?: "// Snapshot skipped (unchanged or filtered).")
        builder.appendLine("```")
        builder.appendLine()
        builder.appendLine("</details>")
        note.diffExcerpt?.takeIf { it.isNotBlank() }?.let {
            builder.appendLine()
            builder.appendLine("<details>")
            builder.appendLine("<summary>Diff Excerpt</summary>")
            builder.appendLine()
            builder.appendLine("```diff")
            builder.appendLine(it)
            builder.appendLine("```")
            builder.appendLine()
            builder.appendLine("</details>")
        }
    }

    private fun formatLinkedTo(note: RetrospectNote, noteNumberMap: Map<String, Int>): String {
        val targetId = note.linkTargetId ?: return "None"
        val label = noteNumberMap[targetId]?.let { "Note $it" } ?: targetId
        return if (noteNumberMap.containsKey(targetId)) "[${label}](#note-$targetId)" else targetId
    }

    private fun formatLinkedFrom(note: RetrospectNote, noteNumberMap: Map<String, Int>): String {
        if (note.linkedFrom.isEmpty()) return "None"
        return note.linkedFrom.joinToString(", ") { sourceId ->
            val label = noteNumberMap[sourceId]?.let { "Note $it" } ?: sourceId
            if (noteNumberMap.containsKey(sourceId)) "[${label}](#note-$sourceId)" else sourceId
        }
    }

    private fun appendJournal(builder: StringBuilder) {
        builder.appendLine("# Today's Goal")
        builder.appendLine(journal.goal.ifBlank { "Stabilize core features and record actionable notes." })
        builder.appendLine()

        builder.appendLine("# Main Work")
        if (journal.mainWork.isEmpty()) {
            builder.appendLine("- No grouped work items detected.")
        } else {
            journal.mainWork.forEach { builder.appendLine("- $it") }
        }
        builder.appendLine()

        builder.appendLine("# Problems & Insights")
        if (journal.problemsAndInsights.isEmpty()) {
            builder.appendLine("- No significant problems or insights recorded.")
        } else {
            journal.problemsAndInsights.forEach { builder.appendLine("- $it") }
        }
        builder.appendLine()

        builder.appendLine("# Learnings")
        if (journal.learnings.isEmpty()) {
            builder.appendLine("- Document learnings in comments to capture them here.")
        } else {
            journal.learnings.forEach { builder.appendLine("- $it") }
        }
        builder.appendLine()

        builder.appendLine("# Next Steps")
        if (journal.nextSteps.isEmpty()) {
            builder.appendLine("- No explicit next steps derived.")
        } else {
            journal.nextSteps.forEach { builder.appendLine("- $it") }
        }
        builder.appendLine()

        builder.appendLine("# General Reflection")
        builder.appendLine(journal.reflection.ifBlank { "Notes were sparse, but the pipeline executed successfully." })
    }

    private fun languageHint(filePath: String): String {
        val ext = filePath.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "kt", "kts" -> "kotlin"
            "java" -> "java"
            "xml" -> "xml"
            "js" -> "javascript"
            "ts" -> "typescript"
            "py" -> "python"
            else -> ""
        }
    }
}
