package com.github.yeoli.intellijplaformplugintemplatetest.export

import com.github.yeoli.intellijplaformplugintemplatetest.export.model.RetrospectJournal
import com.github.yeoli.intellijplaformplugintemplatetest.export.model.RetrospectNote
import java.time.Duration
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object RetrospectJournalGenerator {

    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
    private val issueKeywords = listOf("fail", "error", "issue", "bug", "block", "crash")
    private val fixKeywords = listOf("fix", "resolve", "pass", "handled", "mitigate")
    private val insightKeywords = listOf("learn", "realize", "note", "insight", "understand")
    private val nextKeywords = listOf("todo", "next", "follow", "pending", "plan")

    fun generate(notes: List<RetrospectNote>): RetrospectJournal {
        if (notes.isEmpty()) {
            return RetrospectJournal(
                goal = "No source-linked notes were captured today.",
                mainWork = emptyList(),
                problemsAndInsights = emptyList(),
                learnings = emptyList(),
                nextSteps = listOf("Capture more retrospectives to build a useful journal."),
                reflection = "The log is empty; nothing to reflect on."
            )
        }

        val clusters = clusterNotes(notes)
        val goal = buildGoal(clusters)
        val mainWork = clusters.map { describeCluster(it) }
        val problems = clusters.mapNotNull { it.summary.issue?.let { issue -> "${it.title}: $issue" } }
        val insights = clusters.mapNotNull { it.summary.insight?.let { insight -> "${it.title}: $insight" } }
        val learnings = if (insights.isEmpty()) emptyList() else insights
        val nextSteps = deriveNextSteps(clusters)
        val reflection = buildReflection(notes, clusters, problems.isNotEmpty())

        return RetrospectJournal(
            goal = goal,
            mainWork = mainWork,
            problemsAndInsights = if (problems.isEmpty()) insights else problems + insights,
            learnings = learnings,
            nextSteps = nextSteps,
            reflection = reflection
        )
    }

    private fun buildGoal(clusters: List<TaskCluster>): String =
        clusters.take(2).joinToString(separator = "; ") { it.title }
            .ifBlank { "Stabilize and extend the codebase." }

    private fun describeCluster(cluster: TaskCluster): String {
        val window = "${timeFormatter.format(cluster.windowStart)}-${timeFormatter.format(cluster.windowEnd)}"
        val attempt = cluster.summary.attempt
        val fix = cluster.summary.fix?.let { "Outcome: $it" } ?: "Outcome pending."
        return "$window · ${cluster.title} — $attempt $fix"
    }

    private fun deriveNextSteps(clusters: List<TaskCluster>): List<String> {
        val steps = mutableListOf<String>()
        clusters.forEach { cluster ->
            cluster.summary.nextStep?.let { steps += it }
            if (cluster.summary.issue != null && cluster.summary.fix == null) {
                steps += "Follow up on ${cluster.title}: unresolved issue persists."
            }
        }
        return steps.distinct()
    }

    private fun buildReflection(notes: List<RetrospectNote>, clusters: List<TaskCluster>, hadIssues: Boolean): String {
        val hours = Duration.between(notes.first().timestamp, notes.last().timestamp).toMinutes() / 60.0
        val formattedHours = String.format(Locale.US, "%.1f", hours.coerceAtLeast(0.1))
        val mood = if (hadIssues) "Mixed progress with outstanding fixes." else "Steady progress without major blockers."
        return "Processed ${notes.size} notes across ${clusters.size} tasks (~$formattedHours h window). $mood"
    }

    private fun clusterNotes(notes: List<RetrospectNote>): List<TaskCluster> {
        if (notes.isEmpty()) return emptyList()
        val sorted = notes.sortedBy { it.timestamp }
        val clusters = mutableListOf<TaskCluster>()
        var current = mutableListOf<RetrospectNote>()

        for (note in sorted) {
            if (current.isEmpty()) {
                current.add(note)
                continue
            }
            val last = current.last()
            val sameFile = last.filePath == note.filePath
            val closeInTime = Duration.between(last.timestamp, note.timestamp).abs() <= Duration.ofHours(2)
            val similarComment = commentsRelated(last.comment, note.comment)
            if (sameFile && (closeInTime || similarComment)) {
                current.add(note)
            } else {
                clusters += buildCluster(current)
                current = mutableListOf(note)
            }
        }
        if (current.isNotEmpty()) {
            clusters += buildCluster(current)
        }
        return clusters
    }

    private fun buildCluster(notes: List<RetrospectNote>): TaskCluster {
        val summary = summarizeCluster(notes)
        val title = inferTitle(notes.first(), summary)
        return TaskCluster(
            title = title,
            notes = notes,
            summary = summary,
            windowStart = notes.first().timestamp,
            windowEnd = notes.last().timestamp
        )
    }

    private fun summarizeCluster(notes: List<RetrospectNote>): ClusterSummary {
        var attempt = notes.first().comment
        var issue: String? = null
        var fix: String? = null
        var insight: String? = null
        var nextStep: String? = null

        for (note in notes) {
            val comment = note.comment.trim()
            val lower = comment.lowercase(Locale.US)
            if (attempt.isBlank()) attempt = comment
            if (issue == null && issueKeywords.any { lower.contains(it) }) {
                issue = comment
            }
            if (fix == null && fixKeywords.any { lower.contains(it) }) {
                fix = comment
            }
            if (insight == null && insightKeywords.any { lower.contains(it) }) {
                insight = comment
            }
            if (nextStep == null && nextKeywords.any { lower.contains(it) }) {
                nextStep = comment
            }
        }

        return ClusterSummary(
            attempt = attempt.ifBlank { "Investigated ${notes.first().filePath.substringAfterLast('/')}." },
            issue = issue,
            fix = fix,
            insight = insight,
            nextStep = nextStep
        )
    }

    private fun inferTitle(note: RetrospectNote, summary: ClusterSummary): String {
        val lower = summary.attempt.lowercase(Locale.US)
        val fileName = note.filePath.substringAfterLast('/').ifBlank { "General Note" }
        val keyword = when {
            lower.contains("refactor") -> "Refactor"
            lower.contains("fix") || lower.contains("resolve") -> "Fix"
            lower.contains("implement") -> "Implement"
            lower.contains("add") -> "Add"
            lower.contains("test") -> "Test"
            lower.contains("investigate") || lower.contains("debug") -> "Investigate"
            else -> "Update"
        }
        return "$keyword $fileName"
    }

    private fun commentsRelated(first: String, second: String): Boolean {
        val normalizedFirst = normalizeTokens(first)
        val normalizedSecond = normalizeTokens(second)
        if (normalizedFirst.isEmpty() || normalizedSecond.isEmpty()) return false
        return normalizedFirst.intersect(normalizedSecond).isNotEmpty()
    }

    private fun normalizeTokens(comment: String): Set<String> =
        comment.lowercase(Locale.US)
            .split(Regex("\\W+"))
            .filter { it.length > 3 }
            .toSet()

    private data class TaskCluster(
        val title: String,
        val notes: List<RetrospectNote>,
        val summary: ClusterSummary,
        val windowStart: java.time.Instant,
        val windowEnd: java.time.Instant
    )

    private data class ClusterSummary(
        val attempt: String,
        val issue: String?,
        val fix: String?,
        val insight: String?,
        val nextStep: String?
    )
}
