package com.palmace.flai

import com.palmace.hiai.HiaiBraceAnalyzer

object FlaiAnalyzer {
    private val fnStartRegex = Regex("""^\s*(?:suspend\s+|private\s+|internal\s+|override\s+|protected\s+)?fun\s+([A-Za-z0-9_]+)""")
    private val branchRegex = Regex("""\b(if|when)\b""")
    private val loopRegex = Regex("""\b(for|while)\b""")

    private data class OpenBlock(
        val nodeIndex: Int,
        val id: String,
        val kind: FlaiNodeKind,
        val startLine: Int,
        val targetDepth: Int
    )

    private data class PendingFn(
        val nodeIndex: Int,
        val id: String,
        val startLine: Int,
        val depthAtStart: Int
    )

    fun analyzeSource(
        source: String,
        filePath: String = "",
        lineRange: IntRange? = null
    ): FlaiGraph {
        val allLines = source.lines()
        val nodes = mutableListOf<FlaiNode>()
        val edges = mutableListOf<FlaiEdge>()

        if (allLines.isEmpty()) {
            val report = HiaiBraceAnalyzer.analyze(source)
            return FlaiGraph(filePath, emptyList(), emptyList(), report.isBalanced, report.summary())
        }

        val startIdx = ((lineRange?.first ?: 1) - 1).coerceIn(0, allLines.lastIndex)
        val endIdx = ((lineRange?.last ?: allLines.size) - 1).coerceIn(startIdx, allLines.lastIndex)

        var prevId: String? = null
        var depth = 0
        var inBlockComment = false
        val stack = ArrayDeque<OpenBlock>()
        var pendingFn: PendingFn? = null

        for (i in 0..endIdx) {
            val lineNumber = i + 1
            val raw = allLines[i]
            val codeOnly = stripCommentsAndStrings(raw, inBlockComment).let { (cleaned, nextComment) ->
                inBlockComment = nextComment
                cleaned
            }
            val trimmed = codeOnly.trim()

            val opensInLine = codeOnly.count { it == '{' }
            val closesInLine = codeOnly.count { it == '}' }
            val depthBefore = depth
            val depthAfter = (depth + opensInLine - closesInLine).coerceAtLeast(0)

            val inRange = i >= startIdx
            if (inRange && trimmed.isNotEmpty()) {
                val fnMatch = fnStartRegex.find(raw)
                val kindAndLabel: Pair<FlaiNodeKind, String>? = when {
                    fnMatch != null -> FlaiNodeKind.FUNCTION to "fun ${fnMatch.groupValues[1]}()"
                    branchRegex.containsMatchIn(trimmed) -> FlaiNodeKind.BRANCH to trimmed.take(48)
                    loopRegex.containsMatchIn(trimmed) -> FlaiNodeKind.LOOP to trimmed.take(48)
                    else -> null
                }

                if (kindAndLabel != null) {
                    if (nodes.isEmpty()) {
                        val entryId = "n_entry_$lineNumber"
                        nodes += FlaiNode(
                            id = entryId,
                            label = "Inicio",
                            kind = FlaiNodeKind.ENTRY,
                            startLine = lineNumber,
                            endLine = lineNumber,
                            filePath = filePath
                        )
                        prevId = entryId
                    }

                    val (kind, label) = kindAndLabel
                    val id = "n_${kind.name.lowercase()}_$lineNumber"
                    val nodeIdx = nodes.size
                    nodes += FlaiNode(
                        id = id,
                        label = label,
                        kind = kind,
                        startLine = lineNumber,
                        endLine = lineNumber,
                        filePath = filePath
                    )
                    val fromId = prevId ?: id
                    if (prevId != null) {
                        val edgeLabel = when (kind) {
                            FlaiNodeKind.BRANCH -> "?"
                            FlaiNodeKind.LOOP -> "do"
                            else -> ""
                        }
                        edges += FlaiEdge(fromId = fromId, toId = id, label = edgeLabel)
                    }
                    prevId = id

                    if (kind == FlaiNodeKind.FUNCTION) {
                        if (opensInLine > 0) {
                            stack.addLast(OpenBlock(nodeIdx, id, kind, lineNumber, depthBefore))
                        } else {
                            pendingFn = PendingFn(nodeIdx, id, lineNumber, depthBefore)
                        }
                    } else if (opensInLine > 0) {
                        stack.addLast(OpenBlock(nodeIdx, id, kind, lineNumber, depthBefore))
                    }
                } else if (pendingFn != null && opensInLine > 0) {
                    stack.addLast(
                        OpenBlock(
                            nodeIndex = pendingFn.nodeIndex,
                            id = pendingFn.id,
                            kind = FlaiNodeKind.FUNCTION,
                            startLine = pendingFn.startLine,
                            targetDepth = pendingFn.depthAtStart
                        )
                    )
                    pendingFn = null
                }
            }

            while (stack.isNotEmpty() && depthAfter <= stack.last().targetDepth) {
                val closed = stack.removeLast()
                val currentNode = nodes[closed.nodeIndex]
                val resolvedEnd = lineNumber.coerceAtLeast(currentNode.startLine)
                nodes[closed.nodeIndex] = currentNode.copy(endLine = resolvedEnd)
                if (closed.kind == FlaiNodeKind.LOOP) {
                    edges += FlaiEdge(fromId = closed.id, toId = closed.id, label = "loop")
                }
            }

            depth = depthAfter
        }

        while (stack.isNotEmpty()) {
            val closed = stack.removeLast()
            val currentNode = nodes[closed.nodeIndex]
            nodes[closed.nodeIndex] = currentNode.copy(endLine = (endIdx + 1).coerceAtLeast(currentNode.startLine))
        }

        if (nodes.isNotEmpty() && prevId != null) {
            val exitLine = nodes.maxOf { it.endLine }.coerceAtLeast(endIdx + 1)
            val exitId = "n_exit_$exitLine"
            nodes += FlaiNode(
                id = exitId,
                label = "Fin",
                kind = FlaiNodeKind.EXIT,
                startLine = exitLine,
                endLine = exitLine,
                filePath = filePath
            )
            edges += FlaiEdge(fromId = prevId, toId = exitId)
        }

        val braceReport = HiaiBraceAnalyzer.analyze(source)
        return FlaiGraph(
            filePath = filePath,
            nodes = nodes,
            edges = edges,
            braceBalanced = braceReport.isBalanced,
            braceSummary = braceReport.summary()
        )
    }

    private fun stripCommentsAndStrings(line: String, startInBlockComment: Boolean): Pair<String, Boolean> {
        val sb = StringBuilder(line.length)
        var inBlock = startInBlockComment
        var inString = false
        var inChar = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            val next = if (i + 1 < line.length) line[i + 1] else '\u0000'
            if (inBlock) {
                if (c == '*' && next == '/') {
                    inBlock = false
                    i += 2
                    continue
                }
                i++
                continue
            }
            if (inString) {
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (c == '"') inString = false
                i++
                continue
            }
            if (inChar) {
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (c == '\'') inChar = false
                i++
                continue
            }
            if (c == '/' && next == '/') break
            if (c == '/' && next == '*') {
                inBlock = true
                i += 2
                continue
            }
            if (c == '"') {
                inString = true
                i++
                continue
            }
            if (c == '\'') {
                inChar = true
                i++
                continue
            }
            sb.append(c)
            i++
        }
        return sb.toString() to inBlock
    }

    fun analyzeBraces(source: String): List<FlaiBraceIssue> {
        val issues = mutableListOf<FlaiBraceIssue>()
        data class Frame(val ch: Char, val line: Int, val col: Int)
        val stack = ArrayDeque<Frame>()
        var inBlockComment = false
        var inString = false
        var escape = false
        var line = 1
        var col = 0
        var i = 0
        while (i < source.length) {
            val ch = source[i]
            val next = if (i + 1 < source.length) source[i + 1] else Char(0)
            col++
            if (ch == '\n') {
                line++; col = 0
                if (!escape) inString = false
                escape = false; i++; continue
            }
            if (inBlockComment) {
                if (ch == '*' && next == '/') { inBlockComment = false; i += 2; col++; continue }
                i++; continue
            }
            if (inString) {
                if (escape) { escape = false; i++; continue }
                if (ch == '\\') { escape = true; i++; continue }
                if (ch == '"') inString = false
                i++; continue
            }
            if (ch == '/' && next == '/') {
                while (i < source.length && source[i] != '\n') i++
                continue
            }
            if (ch == '/' && next == '*') { inBlockComment = true; i += 2; col++; continue }
            if (ch == '"') { inString = true; i++; continue }
            when (ch) {
                '{', '(', '[' -> stack.addLast(Frame(ch, line, col))
                '}', ')', ']' -> {
                    val expected = when (ch) { '}' -> '{'; ')' -> '('; else -> '[' }
                    val top = stack.lastOrNull()
                    if (top == null || top.ch != expected) {
                        issues += FlaiBraceIssue(line, col, ch, "Cierre '$ch' sin apertura valida")
                    } else {
                        stack.removeLast()
                    }
                }
            }
            i++
        }
        while (stack.isNotEmpty()) {
            val rem = stack.removeLast()
            issues += FlaiBraceIssue(rem.line, rem.col, rem.ch, "Apertura '${rem.ch}' sin cerrar")
        }
        return issues
    }

    fun summarizeIdentifiers(source: String): FlaiIdentifierSummary {
        var classes = 0; var objects = 0; var interfaces = 0; var functions = 0; var properties = 0
        val items = mutableListOf<String>()
        val classRe = Regex("\\b(?:data\\s+|sealed\\s+|abstract\\s+|inner\\s+)?class\\s+([A-Za-z0-9_]+)")
        val objRe = Regex("\\bobject\\s+([A-Za-z0-9_]+)")
        val ifaceRe = Regex("\\binterface\\s+([A-Za-z0-9_]+)")
        val funRe = Regex("\\bfun\\s+(?:<[^>]+>\\s*)?([A-Za-z0-9_]+)")
        val propRe = Regex("\\b(?:val|var)\\s+([A-Za-z0-9_]+)")
        source.lines().forEachIndexed { idx, raw ->
            val clean = raw.substringBefore("//").trim()
            if (clean.isEmpty()) return@forEachIndexed
            val ln = idx + 1
            classRe.findAll(clean).forEach { classes++; items += "L$ln · class ${it.groupValues[1]}" }
            objRe.findAll(clean).forEach { objects++; items += "L$ln · object ${it.groupValues[1]}" }
            ifaceRe.findAll(clean).forEach { interfaces++; items += "L$ln · interface ${it.groupValues[1]}" }
            funRe.findAll(clean).forEach { functions++; items += "L$ln · fun ${it.groupValues[1]}" }
            propRe.findAll(clean).forEach { properties++; items += "L$ln · prop ${it.groupValues[1]}" }
        }
        return FlaiIdentifierSummary(classes, objects, interfaces, functions, properties, items.take(120))
    }
}
