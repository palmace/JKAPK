package com.palmace.hiai

data class BraceIssue(
    val line: Int,
    val column: Int,
    val symbol: Char,
    val message: String
)

data class BraceAnalysisReport(
    val isBalanced: Boolean,
    val braceDepth: Int,
    val parenDepth: Int,
    val bracketDepth: Int,
    val issues: List<BraceIssue>
) {
    fun summary(): String {
        if (isBalanced && issues.isEmpty()) {
            return "Llaves/paréntesis/corchetes balanceados (profundidad llaves=$braceDepth)."
        }
        val first = issues.firstOrNull()
        val detail = if (first != null) {
            " Primer detalle en L${first.line}:C${first.column} (${first.symbol}) -> ${first.message}"
        } else {
            ""
        }
        return "Desbalance detectado: {}=$braceDepth, ()$parenDepth, []=$bracketDepth.$detail"
    }
}

object HiaiBraceAnalyzer {

    fun analyze(source: String): BraceAnalysisReport {
        var braceDepth = 0
        var parenDepth = 0
        var bracketDepth = 0

        var line = 1
        var col = 0
        var inString = false
        var inChar = false
        var inLineComment = false
        var inBlockComment = false
        var escaped = false

        val issues = mutableListOf<BraceIssue>()
        val openStack = ArrayDeque<Triple<Char, Int, Int>>()

        var i = 0
        while (i < source.length) {
            val ch = source[i]
            val next = if (i + 1 < source.length) source[i + 1] else 0.toChar()

            if (ch == '\n') {
                line++
                col = 0
                inLineComment = false
                inString = false
                inChar = false
                escaped = false
                i++
                continue
            }

            col++

            if (inLineComment) {
                i++
                continue
            }

            if (inBlockComment) {
                if (ch == '*' && next == '/') {
                    inBlockComment = false
                    col++
                    i += 2
                    continue
                }
                i++
                continue
            }

            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                i++
                continue
            }

            if (inChar) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '\'') {
                    inChar = false
                }
                i++
                continue
            }

            if (ch == '/' && next == '/') {
                inLineComment = true
                col++
                i += 2
                continue
            }

            if (ch == '/' && next == '*') {
                inBlockComment = true
                col++
                i += 2
                continue
            }

            if (ch == '"') {
                inString = true
                i++
                continue
            }

            if (ch == '\'') {
                inChar = true
                i++
                continue
            }

            when (ch) {
                '{' -> {
                    braceDepth++
                    openStack.addLast(Triple('{', line, col))
                }
                '}' -> {
                    braceDepth--
                    if (braceDepth < 0) {
                        issues.add(BraceIssue(line, col, ch, "Llave de cierre sin apertura previa"))
                        braceDepth = 0
                    } else if (openStack.lastOrNull()?.first == '{') {
                        openStack.removeLast()
                    }
                }
                '(' -> {
                    parenDepth++
                    openStack.addLast(Triple('(', line, col))
                }
                ')' -> {
                    parenDepth--
                    if (parenDepth < 0) {
                        issues.add(BraceIssue(line, col, ch, "Paréntesis de cierre sin apertura previa"))
                        parenDepth = 0
                    } else if (openStack.lastOrNull()?.first == '(') {
                        openStack.removeLast()
                    }
                }
                '[' -> {
                    bracketDepth++
                    openStack.addLast(Triple('[', line, col))
                }
                ']' -> {
                    bracketDepth--
                    if (bracketDepth < 0) {
                        issues.add(BraceIssue(line, col, ch, "Corchete de cierre sin apertura previa"))
                        bracketDepth = 0
                    } else if (openStack.lastOrNull()?.first == '[') {
                        openStack.removeLast()
                    }
                }
            }

            i++
        }

        while (openStack.isNotEmpty()) {
            val open = openStack.removeLast()
            issues.add(
                BraceIssue(
                    line = open.second,
                    column = open.third,
                    symbol = open.first,
                    message = "Símbolo de apertura sin cerrar al final del archivo"
                )
            )
        }

        val isBalanced = braceDepth == 0 && parenDepth == 0 && bracketDepth == 0 && issues.isEmpty()
        return BraceAnalysisReport(
            isBalanced = isBalanced,
            braceDepth = braceDepth,
            parenDepth = parenDepth,
            bracketDepth = bracketDepth,
            issues = issues.sortedBy { it.line }
        )
    }
}
