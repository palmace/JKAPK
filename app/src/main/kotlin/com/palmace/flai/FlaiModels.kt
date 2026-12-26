package com.palmace.flai

enum class FlaiNodeKind {
    ENTRY,
    FUNCTION,
    BRANCH,
    LOOP,
    BLOCK,
    EXIT
}

data class FlaiNode(
    val id: String,
    val label: String,
    val kind: FlaiNodeKind,
    val startLine: Int,
    val endLine: Int,
    val filePath: String = ""
)

data class FlaiEdge(
    val fromId: String,
    val toId: String,
    val label: String = ""
)

data class FlaiGraph(
    val filePath: String,
    val nodes: List<FlaiNode>,
    val edges: List<FlaiEdge>,
    val braceBalanced: Boolean = true,
    val braceSummary: String = ""
)

data class FlaiFileBlueprint(
    val relativePath: String,
    val nodeIds: List<String>,
    val summary: String = ""
)

interface FlaiBridge {
    fun onNodeSelected(node: FlaiNode)
    fun onNodeLongPress(node: FlaiNode) {
        onNodeSelected(node)
    }
    fun onActiveLineChanged(line: Int)
    fun onRequestAiFill(graph: FlaiGraph) {}
}

data class FlaiBraceIssue(
    val line: Int,
    val column: Int,
    val symbol: Char,
    val message: String
)

data class FlaiIdentifierSummary(
    val classes: Int = 0,
    val objects: Int = 0,
    val interfaces: Int = 0,
    val functions: Int = 0,
    val properties: Int = 0,
    val items: List<String> = emptyList()
)
