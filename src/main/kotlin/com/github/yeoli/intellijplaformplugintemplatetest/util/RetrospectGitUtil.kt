package com.github.yeoli.intellijplaformplugintemplatetest.util

import com.intellij.openapi.project.Project
import git4idea.repo.GitRepositoryManager

object RetrospectGitUtil {
    fun currentCommitHash(project: Project): String? {
        val repository = GitRepositoryManager.getInstance(project).repositories.firstOrNull()
        return repository?.currentRevision
    }
}
