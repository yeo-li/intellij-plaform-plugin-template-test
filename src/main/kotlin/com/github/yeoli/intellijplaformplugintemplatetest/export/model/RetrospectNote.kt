package com.github.yeoli.intellijplaformplugintemplatetest.export.model

import java.time.Instant

data class RetrospectNote(
    val id: String,
    val timestamp: Instant,
    val timestampRaw: String,
    val comment: String,
    val commitHash: String?,
    val filePath: String,
    val visibleLines: IntRange?,
    val snippet: String?,
    val fullSnapshot: String?,
    val diffExcerpt: String?,
    val linkTargetId: String?,
    val linkedFrom: List<String> = emptyList()
)

data class TimelineEntry(
    val timeLabel: String,
    val taskLabel: String
)

data class RetrospectJournal(
    val goal: String,
    val mainWork: List<String>,
    val problemsAndInsights: List<String>,
    val learnings: List<String>,
    val nextSteps: List<String>,
    val reflection: String
)
