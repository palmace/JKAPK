package com.palmace.jkapk.app.domain

import com.palmace.jkapk.app.data.ProjectFileEntry

data class SemanticTreeItem(
    val entry: ProjectFileEntry,
    val role: StagingRole,
    val friendlyTitle: String,
    val friendlySubtitle: String
)

data class SemanticTreeGroup(
    val role: StagingRole,
    val icon: String,
    val title: String,
    val description: String,
    val defaultTargetPath: String,
    val items: List<SemanticTreeItem>
)

data class SemanticProjectTree(
    val projectName: String,
    val purposeSummary: String,
    val groups: List<SemanticTreeGroup>
)
