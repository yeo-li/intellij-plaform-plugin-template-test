package com.github.yeoli.intellijplaformplugintemplatetest.export

import com.github.yeoli.intellijplaformplugintemplatetest.export.model.RetrospectNote
import com.github.yeoli.intellijplaformplugintemplatetest.export.model.TimelineEntry
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object RetrospectTimelineSummarizer {

    private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")

    fun summarize(notes: List<RetrospectNote>, maxEntries: Int = 10): List<TimelineEntry> {
        if (notes.isEmpty()) return emptyList()
        return notes
            .sortedBy { it.timestamp }
            .takeLast(maxEntries)
            .map {
                val time = TIME_FORMAT.withZone(ZoneId.systemDefault()).format(it.timestamp)
                val task = inferTask(it)
                TimelineEntry(time, task)
            }
    }

    private fun inferTask(note: RetrospectNote): String {
        val comment = note.comment.lowercase(Locale.US)
        return when {
            comment.contains("fix") || comment.contains("resolve") -> "Fix ${fileStem(note.filePath)}"
            comment.contains("test") -> "Test ${fileStem(note.filePath)}"
            comment.contains("refactor") -> "Refactor ${fileStem(note.filePath)}"
            comment.contains("investigate") || comment.contains("debug") -> "Investigate ${fileStem(note.filePath)}"
            comment.contains("doc") || comment.contains("write") -> "Write docs for ${fileStem(note.filePath)}"
            else -> "Update ${fileStem(note.filePath)}"
        }
    }

    private fun fileStem(path: String): String =
        path.substringAfterLast('/').ifBlank { "general note" }
}
