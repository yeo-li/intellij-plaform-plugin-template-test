package com.github.yeoli.intellijplaformplugintemplatetest.export

import com.github.yeoli.intellijplaformplugintemplatetest.export.model.RetrospectNote
import com.github.yeoli.intellijplaformplugintemplatetest.services.RetrospectRecord
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.math.min

object RetrospectNotePreprocessor {

    fun prepare(records: List<RetrospectRecord>): List<RetrospectNote> {
        val sortedRecords = records.sortedBy { parseTimestamp(it.timestamp).second }
        val lastSnapshotByFile = mutableMapOf<String, String>()
        val seenSnapshotHashes = mutableSetOf<Int>()
        val prepared = mutableListOf<RetrospectNote>()

        for (record in sortedRecords) {
            if (!isEligible(record)) continue
            val sanitizedPath = record.filePath.replace('\\', '/')
            val (timestampRaw, instantTimestamp) = parseTimestamp(record.timestamp)
            val snippet = record.selectedSnippet.trim().takeIf { it.isNotBlank() }
            val visibleLines = resolveVisibleLines(record)

            var snapshot = record.fullCodeSnapshot.trim()
            val previousSnapshot = lastSnapshotByFile[sanitizedPath]
            var diffExcerpt: String? = null

            if (snapshot.isNotBlank()) {
                if (previousSnapshot != null) {
                    if (previousSnapshot == snapshot) {
                        snapshot = ""
                    } else {
                        diffExcerpt = buildDiffExcerpt(previousSnapshot, snapshot)
                    }
                }
                val hash = snapshot.hashCode()
                if (hash in seenSnapshotHashes) {
                    snapshot = ""
                } else if (snapshot.isNotBlank()) {
                    seenSnapshotHashes.add(hash)
                    lastSnapshotByFile[sanitizedPath] = snapshot
                }
            }

            val fullSnapshot = snapshot.takeIf { it.isNotBlank() }

            prepared += RetrospectNote(
                id = record.id,
                timestamp = instantTimestamp,
                timestampRaw = timestampRaw,
                comment = record.comment.trim(),
                commitHash = record.commitHash,
                filePath = sanitizedPath,
                visibleLines = visibleLines,
                snippet = snippet,
                fullSnapshot = fullSnapshot,
                diffExcerpt = diffExcerpt,
                linkTargetId = record.linkTargetId
            )
        }

        return prepared
    }

    private fun resolveVisibleLines(record: RetrospectRecord): IntRange? {
        val start = record.visibleStartLine
        val end = record.visibleEndLine
        if (start <= 0 && end <= 0) return null
        val safeEnd = if (end < start) start else end
        return start..safeEnd
    }

    private fun isEligible(record: RetrospectRecord): Boolean {
        if (record.linkTargetId != null) return true
        if (record.comment.isNotBlank()) return true
        if (record.selectedSnippet.isNotBlank()) return true
        if (record.fullCodeSnapshot.isNotBlank()) return true
        return false
    }

    private fun parseTimestamp(raw: String): Pair<String, Instant> {
        if (raw.isBlank()) {
            val now = Instant.now()
            return now.toString() to now
        }
        val trimmed = raw.trim()
        val instant = try {
            Instant.parse(trimmed)
        } catch (_: DateTimeParseException) {
            runCatching {
                LocalDateTime.parse(trimmed, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
            }.getOrElse { Instant.now() }
        }
        return trimmed to instant
    }

    private fun buildDiffExcerpt(previous: String, current: String): String {
        val previousLines = previous.lines()
        val currentLines = current.lines()

        val maxLines = min(previousLines.size, currentLines.size)
        val excerpt = StringBuilder()
        var changes = 0
        for (index in 0 until maxLines) {
            val before = previousLines.getOrNull(index)
            val after = currentLines.getOrNull(index)
            if (before == after) continue
            if (before != null) {
                excerpt.appendLine("- $before")
            }
            if (after != null) {
                excerpt.appendLine("+ $after")
            }
            changes++
            if (changes >= DIFF_LINE_LIMIT) break
        }

        if (changes < DIFF_LINE_LIMIT) {
            val remainingAfter = currentLines.drop(maxLines).take(DIFF_LINE_LIMIT - changes)
            remainingAfter.forEach {
                excerpt.appendLine("+ $it")
            }
        }

        return excerpt.toString().trim()
    }

    private const val DIFF_LINE_LIMIT = 20
}
