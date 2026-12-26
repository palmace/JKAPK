package com.palmace.flai

data class FlaiIndentNode(
    val id: String,
    val kind: String,
    val name: String,
    val startLine: Int,
    val endLine: Int,
    val indentLevel: Int,
    val parentId: String? = null,
    val childrenIds: List<String> = emptyList()
) {
    val spanLines: Int get() = (endLine - startLine).coerceAtLeast(0)
    val rangeLabel: String get() = if (endLine > startLine) "L${startLine}..${endLine}" else "L${startLine}"
}

object FlaiIndentAnalyzer {

    private data class OpenFrame(
        val id: String,
        val kind: String,
        val name: String,
        val startLine: Int,
        val indentLevel: Int,
        val braceDepthAtOpen: Int,
        val parentId: String?,
        val children: MutableList<String> = mutableListOf()
    )

    private val declRegex = Regex(
        """^\s*(?:private\s+|internal\s+|protected\s+|open\s+|abstract\s+|data\s+|sealed\s+|enum\s+|suspend\s+|override\s+)*""" +
            """(class|object|interface|fun)\s+([A-Za-z_][A-Za-z0-9_]*)"""
    )
    private val controlRegex = Regex("""^\s*(if|else\s+if|when|for|while|do|try|catch|finally)\b""")

    fun analyze(source: String): List<FlaiIndentNode> {
        val normalized = source.replace("\r\n", "\n").replace("\r", "\n")
        val lines = normalized.split('\n')
        val stack = ArrayDeque<OpenFrame>()
        val completed = mutableListOf<FlaiIndentNode>()
        var braceDepth = 0
        var counter = 0

        fun closeFrame(frame: OpenFrame, endLine: Int) {
            val safeEnd = endLine.coerceAtLeast(frame.startLine)
            completed += FlaiIndentNode(
                id = frame.id,
                kind = frame.kind,
                name = frame.name,
                startLine = frame.startLine,
                endLine = safeEnd,
                indentLevel = frame.indentLevel,
                parentId = frame.parentId,
                childrenIds = frame.children.toList()
            )
        }

        lines.forEachIndexed { idx, rawLine ->
            val lineNum = idx + 1
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("//")) return@forEachIndexed

            val indentSpaces = rawLine.takeWhile { it == ' ' || it == '\t' }
                .sumOf { if (it == '\t') 4 else 1 }
            val indentLevel = indentSpaces / 4

            val openBraces = rawLine.count { it == '{' }
            val closeBraces = rawLine.count { it == '}' }

            var matchedKind: String? = null
            var matchedName: String? = null

            val declMatch = declRegex.find(rawLine)
            if (declMatch != null) {
                matchedKind = declMatch.groupValues[1].uppercase()
                matchedName = declMatch.groupValues[2]
            } else {
                val ctrlMatch = controlRegex.find(rawLine)
                if (ctrlMatch != null) {
                    val kw = ctrlMatch.groupValues[1]
                    matchedKind = if (kw.startsWith("for") || kw.startsWith("while") || kw == "do") "LOOP" else "BRANCH"
                    matchedName = trimmed.take(48)
                }
            }

            val nextBraceDepth = (braceDepth + openBraces - closeBraces).coerceAtLeast(0)

            if (matchedKind != null && matchedName != null) {
                val parent = stack.lastOrNull { it.indentLevel < indentLevel } ?: stack.lastOrNull()
                val id = "n_${++counter}_$lineNum"
                parent?.children?.add(id)
                val frame = OpenFrame(
                    id = id,
                    kind = matchedKind,
                    name = matchedName,
                    startLine = lineNum,
                    indentLevel = indentLevel,
                    braceDepthAtOpen = braceDepth,
                    parentId = parent?.id
                )
                if (openBraces > 0 || matchedKind in setOf("CLASS", "OBJECT", "INTERFACE", "FUN")) {
                    stack.addLast(frame)
                } else {
                    closeFrame(frame, lineNum)
                }
            }

            braceDepth = nextBraceDepth

            while (stack.isNotEmpty() && stack.last().braceDepthAtOpen >= braceDepth && closeBraces > 0) {
                val frame = stack.removeLast()
                closeFrame(frame, lineNum)
            }
        }

        val lastLine = lines.size.coerceAtLeast(1)
        while (stack.isNotEmpty()) {
            val frame = stack.removeLast()
            closeFrame(frame, lastLine)
        }

        return completed.sortedBy { it.startLine }
    }
}
