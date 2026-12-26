package com.palmace.hiai

enum class HiaiSegmentationMode(val label: String) {
    LOGICAL("Lógico"),
    LINES("Líneas")
}

object HiaiBlockParser {

    private val declarationRegex = Regex(
        """^\s*(?:(?:private|public|protected|internal|override|open|abstract|sealed|data|inner|inline|suspend|tailrec|operator|infix|external|lateinit|const|actual|expect)\s+)*(?:class|object|interface|enum\s+class|fun)\s+([A-Za-z0-9_]+)"""
    )

    fun parseBlocks(
        source: String,
        diagnosticLines: Set<Int> = emptySet(),
        mode: HiaiSegmentationMode = HiaiSegmentationMode.LOGICAL,
        logicDepth: Int = 1,
        lineWindowSize: Int = 25
    ): List<HiaiCodeBlock> {
        if (source.isEmpty()) return emptyList()
        val lines = source.lines()
        val safeDepth = logicDepth.coerceIn(1, 3)
        val safeWindow = lineWindowSize.coerceAtLeast(1)

        return when (mode) {
            HiaiSegmentationMode.LINES -> parseByLineWindow(lines, diagnosticLines, safeWindow)
            HiaiSegmentationMode.LOGICAL -> {
                val logicalBlocks = parseLogicalBlocks(lines, diagnosticLines, safeDepth)
                logicalBlocks.ifEmpty {
                    parseByLineWindow(lines, diagnosticLines, safeWindow)
                }
            }
        }
    }

    private fun parseByLineWindow(
        lines: List<String>,
        diagnosticLines: Set<Int>,
        windowSize: Int
    ): List<HiaiCodeBlock> {
        val result = mutableListOf<HiaiCodeBlock>()
        var idx = 0
        var sectionNum = 1
        while (idx < lines.size) {
            val endIdx = (idx + windowSize - 1).coerceAtMost(lines.lastIndex)
            val startLine = idx + 1
            val endLine = endIdx + 1
            val slice = lines.subList(idx, endIdx + 1).joinToString("\n")
            val diagCount = (startLine..endLine).count { it in diagnosticLines }
            result.add(
                HiaiCodeBlock(
                    id = "lines_${sectionNum}_$startLine",
                    title = "Sección L$startLine..$endLine",
                    kind = "lines($windowSize)",
                    code = slice,
                    startLine = startLine,
                    endLine = endLine,
                    depth = 1,
                    diagnosticCount = diagCount
                )
            )
            idx = endIdx + 1
            sectionNum++
        }
        return result
    }

    private data class OpenFrame(
        val startLine: Int,
        val depth: Int,
        val title: String,
        val kind: String
    )

    private fun parseLogicalBlocks(
        lines: List<String>,
        diagnosticLines: Set<Int>,
        maxDepth: Int
    ): List<HiaiCodeBlock> {
        val blocks = mutableListOf<HiaiCodeBlock>()
        val stack = ArrayDeque<OpenFrame>()
        var braceDepth = 0
        var inBlockComment = false
        var pendingHeader: Pair<String, String>? = null
        var pendingStartLine: Int? = null

        for (i in lines.indices) {
            val lineNum = i + 1
            val line = lines[i]

            val declMatch = declarationRegex.find(line)
            if (declMatch != null && pendingHeader == null) {
                val symbolName = declMatch.groupValues.getOrElse(1) { "bloque" }
                val rawKind = when {
                    line.contains("interface ") -> "interface"
                    line.contains("object ") -> "object"
                    line.contains("class ") -> "class"
                    line.contains("fun ") -> if (braceDepth > 0) "method" else "fun"
                    else -> "block"
                }
                pendingHeader = symbolName to rawKind
                pendingStartLine = lineNum
            }

            var inString = false
            var stringChar = '"'
            var escaped = false
            var j = 0

            while (j < line.length) {
                val c = line[j]
                val next = if (j + 1 < line.length) line[j + 1] else '\u0000'

                if (inBlockComment) {
                    if (c == '*' && next == '/') {
                        inBlockComment = false
                        j += 2
                        continue
                    }
                    j++
                    continue
                }

                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == stringChar) {
                        inString = false
                    }
                    j++
                    continue
                }

                if (c == '/' && next == '/') {
                    break
                }
                if (c == '/' && next == '*') {
                    inBlockComment = true
                    j += 2
                    continue
                }
                if (c == '"' || c == '\'') {
                    inString = true
                    stringChar = c
                    escaped = false
                    j++
                    continue
                }

                if (c == '{') {
                    braceDepth++
                    val currentDepth = braceDepth
                    val startForFrame = pendingStartLine ?: lineNum
                    val (title, kind) = if (pendingHeader != null) {
                        val h = pendingHeader!!
                        pendingHeader = null
                        pendingStartLine = null
                        h
                    } else {
                        inferSubBlockLabel(line.trim(), currentDepth)
                    }

                    if (currentDepth <= maxDepth) {
                        stack.addLast(
                            OpenFrame(
                                startLine = startForFrame,
                                depth = currentDepth,
                                title = title,
                                kind = kind
                            )
                        )
                    }
                } else if (c == '}') {
                    val closingDepth = braceDepth
                    if (stack.isNotEmpty() && stack.last().depth == closingDepth) {
                        val closed = stack.removeLast()
                        val snippet = lines.subList(closed.startLine - 1, lineNum).joinToString("\n")
                        val diagCount = (closed.startLine..lineNum).count { it in diagnosticLines }
                        blocks.add(
                            HiaiCodeBlock(
                                id = "logic_${closed.depth}_${closed.startLine}_$lineNum",
                                title = closed.title,
                                kind = closed.kind,
                                code = snippet,
                                startLine = closed.startLine,
                                endLine = lineNum,
                                depth = closed.depth,
                                diagnosticCount = diagCount
                            )
                        )
                    }
                    braceDepth = (braceDepth - 1).coerceAtLeast(0)
                }
                j++
            }

            if (pendingHeader != null && line.contains("=") && !line.trimEnd().endsWith("{")) {
                val (title, kind) = pendingHeader!!
                val startL = pendingStartLine ?: lineNum
                pendingHeader = null
                pendingStartLine = null
                if (1 <= maxDepth) {
                    val snippet = lines.subList(startL - 1, lineNum).joinToString("\n")
                    val diagCount = (startL..lineNum).count { it in diagnosticLines }
                    blocks.add(
                        HiaiCodeBlock(
                            id = "expr_${startL}_$lineNum",
                            title = title,
                            kind = kind,
                            code = snippet,
                            startLine = startL,
                            endLine = lineNum,
                            depth = 1,
                            diagnosticCount = diagCount
                        )
                    )
                }
            }
        }

        return blocks.sortedBy { it.startLine }
    }

    private fun inferSubBlockLabel(trimmedLine: String, depth: Int): Pair<String, String> {
        val clean = trimmedLine.removeSuffix("{").trim()
        return when {
            clean.startsWith("if ") || clean.startsWith("if(") -> "if (d$depth)" to "if"
            clean.startsWith("else if") -> "else if (d$depth)" to "else-if"
            clean.startsWith("else") -> "else (d$depth)" to "else"
            clean.startsWith("when") -> "when (d$depth)" to "when"
            clean.startsWith("for ") || clean.startsWith("for(") -> "for (d$depth)" to "loop"
            clean.startsWith("while ") || clean.startsWith("while(") -> "while (d$depth)" to "loop"
            clean.startsWith("try") -> "try (d$depth)" to "try"
            clean.startsWith("catch") -> "catch (d$depth)" to "catch"
            clean.contains("Column") -> "Column (d$depth)" to "compose"
            clean.contains("Row") -> "Row (d$depth)" to "compose"
            clean.contains("Box") -> "Box (d$depth)" to "compose"
            clean.contains("LazyColumn") || clean.contains("LazyRow") -> "LazyList (d$depth)" to "compose"
            clean.isNotEmpty() -> clean.take(28) to "block"
            else -> "Bloque L$depth" to "block"
        }
    }
}
