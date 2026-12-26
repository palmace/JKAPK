package com.palmace.jkapk.app.data

import com.palmace.jkapk.app.domain.AiStagingBundle
import com.palmace.jkapk.app.domain.LibraryMode
import com.palmace.jkapk.app.domain.ProjectWorkspace
import java.io.File

data class StagingApplyResult(
    val writtenFiles: List<String>,
    val skippedItems: Int,
    val addedDependencies: List<String>,
    val canUndo: Boolean
)

class StagingBatchApplier {

    fun applyBundle(bundle: AiStagingBundle, workspace: ProjectWorkspace): StagingApplyResult {
        val selectedItems = bundle.items.filter { it.selected && !it.effectivePath.isNullOrBlank() }
        val skipped = bundle.items.size - selectedItems.size

        val backupDir = File(workspace.rootDir, ".jkapk_ai_backup")
        if (backupDir.exists()) backupDir.deleteRecursively()
        backupDir.mkdirs()

        val written = mutableListOf<String>()
        for (item in selectedItems) {
            val relPath = item.effectivePath!!.trim().removePrefix("/")
            val targetFile = File(workspace.rootDir, relPath)
            if (targetFile.exists() && targetFile.isFile) {
                val backupFile = File(backupDir, relPath)
                backupFile.parentFile?.mkdirs()
                targetFile.copyTo(backupFile, overwrite = true)
            }
            targetFile.parentFile?.mkdirs()
            targetFile.writeText(item.content, Charsets.UTF_8)
            written += relPath
        }

        val newDeps = bundle.suggestedDependencies
            .map { it.trim() }
            .filter { it.isNotBlank() && it !in workspace.dependencies }

        var updatedWorkspace = workspace
        if (newDeps.isNotEmpty() || written.isNotEmpty()) {
            val mergedDeps = (workspace.dependencies + newDeps).distinct()
            val nextMode = if (newDeps.isNotEmpty() && workspace.libraryMode == LibraryMode.LOCAL_LIBS) {
                LibraryMode.MAVEN_DOSIFIED
            } else {
                workspace.libraryMode
            }
            updatedWorkspace = workspace.copy(
                libraryMode = nextMode,
                dependencies = mergedDeps
            )
            updatedWorkspace.saveMetadata()
        }

        return StagingApplyResult(
            writtenFiles = written,
            skippedItems = skipped,
            addedDependencies = newDeps,
            canUndo = backupDir.listFiles()?.isNotEmpty() == true
        )
    }

    fun hasUndoSnapshot(workspace: ProjectWorkspace): Boolean {
        val backupDir = File(workspace.rootDir, ".jkapk_ai_backup")
        return backupDir.exists() && backupDir.isDirectory && backupDir.walkTopDown().any { it.isFile }
    }

    fun undoLastBatch(workspace: ProjectWorkspace): Int {
        val backupDir = File(workspace.rootDir, ".jkapk_ai_backup")
        if (!backupDir.exists() || !backupDir.isDirectory) return 0

        var restored = 0
        backupDir.walkTopDown().filter { it.isFile }.forEach { backupFile ->
            val rel = backupFile.relativeTo(backupDir).invariantSeparatorsPath
            val target = File(workspace.rootDir, rel)
            target.parentFile?.mkdirs()
            backupFile.copyTo(target, overwrite = true)
            restored++
        }
        backupDir.deleteRecursively()
        return restored
    }
}
