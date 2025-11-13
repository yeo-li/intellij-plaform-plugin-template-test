package com.github.yeoli.intellijplaformplugintemplatetest.services

import com.intellij.util.xmlb.annotations.Tag
import java.util.UUID

@Tag("RetrospectRecord")
data class RetrospectRecord(
    var id: String = UUID.randomUUID().toString(),
    var linkTargetId: String? = null,
    var timestamp: String = "",
    var commitHash: String? = null,
    var filePath: String = "",
    var fullCodeSnapshot: String = "",
    var selectedSnippet: String = "",
    var comment: String = "",
    var caretOffset: Int = 0,
    var selectionStart: Int = 0,
    var selectionEnd: Int = 0,
    var visibleStartLine: Int = 0,
    var visibleEndLine: Int = 0
)
