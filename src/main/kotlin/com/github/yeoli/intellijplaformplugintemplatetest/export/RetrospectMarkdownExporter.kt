package com.github.yeoli.intellijplaformplugintemplatetest.export

import com.github.yeoli.intellijplaformplugintemplatetest.export.model.RetrospectNote
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class RetrospectMarkdownExporter(
    private val projectName: String,
    private val exportedAt: Instant,
    private val notes: List<RetrospectNote>
) {

    private val dateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE_TIME.withZone(ZoneId.systemDefault())

    fun build(): String {
        val builder = StringBuilder()

        val sortedNotes = notes.sortedBy { it.timestamp }
        val noteNumberMap = sortedNotes.withIndex().associate { it.value.id to it.index + 1 }
        builder.appendLine("선택한 DevLog 로그")
        builder.appendLine()
        if (sortedNotes.isEmpty()) {
            builder.appendLine("로그가 선택되지 않았습니다.")
        } else {
            sortedNotes.forEachIndexed { index, note ->
                appendNote(builder, note, index + 1, noteNumberMap)
                builder.appendLine()
                if (index != sortedNotes.lastIndex) {
                    builder.appendLine(SEPARATOR)
                    builder.appendLine()
                }
            }
        }

        appendSummary(builder)

        return builder.toString().trimEnd()
    }

    private fun appendNote(
        builder: StringBuilder,
        note: RetrospectNote,
        number: Int,
        noteNumberMap: Map<String, Int>
    ) {
        builder.appendLine("로그 $number — ${note.timestampRaw}")
        builder.appendLine("댓글: ${note.comment.ifBlank { "입력된 내용이 없습니다." }}")
        builder.appendLine("커밋: ${note.commitHash ?: "정보 없음"}")
        val fileDisplay = if (note.filePath.isBlank()) "일반 로그" else note.filePath
        builder.appendLine("파일: $fileDisplay")
        val visible = note.visibleLines?.let { "${it.first}-${it.last}" } ?: "정보 없음"
        builder.appendLine("표시된 줄: $visible")
        builder.appendLine("연결 대상: ${formatLinkedTo(note, noteNumberMap)}")
        builder.appendLine("연결 원본: ${formatLinkedFrom(note, noteNumberMap)}")
        builder.appendLine()
        builder.appendLine("코드 스니펫:")
        builder.appendLine(note.snippet?.takeIf { it.isNotBlank() } ?: "// 스니펫이 비어 있습니다.")
        builder.appendLine()
        builder.appendLine("전체 스냅샷은 노이즈를 줄이기 위해 생략했습니다.")
        note.diffExcerpt?.takeIf { it.isNotBlank() }?.let {
            builder.appendLine()
            builder.appendLine("Diff 발췌:")
            builder.appendLine(it)
            builder.appendLine()
        }
    }

    private fun formatLinkedTo(note: RetrospectNote, noteNumberMap: Map<String, Int>): String {
        val targetId = note.linkTargetId ?: return "없음"
        val label = noteNumberMap[targetId]?.let { "로그 $it" } ?: targetId
        return label
    }

    private fun formatLinkedFrom(note: RetrospectNote, noteNumberMap: Map<String, Int>): String {
        if (note.linkedFrom.isEmpty()) return "없음"
        return note.linkedFrom.joinToString(", ") { sourceId ->
            noteNumberMap[sourceId]?.let { "로그 $it" } ?: sourceId
        }
    }

    private fun appendSummary(builder: StringBuilder) {
        builder.appendLine("요약 정보")
        builder.appendLine("프로젝트: $projectName")
        builder.appendLine("내보낸 시각: ${dateTimeFormatter.format(exportedAt)}")
        builder.appendLine("로그 개수: ${notes.size}")
    }

    companion object {
        private const val SEPARATOR = "========================================"
    }
}
