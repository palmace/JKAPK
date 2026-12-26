package com.palmace.hiai

import java.util.regex.Pattern

object HiaiMemberCatalog {

    data class Snippet(val label: String, val insertText: String)

    val snippets = listOf(
        Snippet("fun", "fun nombre() {\n    \n}"),
        Snippet("override fun", "override fun nombre() {\n    super.nombre()\n}"),
        Snippet("val", "val name = "),
        Snippet("var", "var name = "),
        Snippet("if", "if (cond) {\n    \n}"),
        Snippet("if-else", "if (cond) {\n    \n} else {\n    \n}"),
        Snippet("for", "for (item in list) {\n    \n}"),
        Snippet("while", "while (cond) {\n    \n}"),
        Snippet("when", "when (x) {\n    else -> Unit\n}"),
        Snippet("try", "try {\n    \n} catch (e: Exception) {\n    \n}"),
        Snippet("class", "class Nombre {\n    \n}"),
        Snippet("data class", "data class Nombre(val id: Int)"),
        Snippet("object", "object Nombre {\n    \n}"),
        Snippet("companion", "companion object {\n    \n}"),
        Snippet("Toast", "Toast.makeText(this, \"\", Toast.LENGTH_SHORT).show()"),
        Snippet("Log.d", "android.util.Log.d(\"JKAPK\", \"\")")
    )

    private val kotlinMathMembers = listOf(
        "sqrt()", "abs()", "max()", "min()", "pow()", "hypot()",
        "sin()", "cos()", "tan()", "asin()", "acos()", "atan()", "atan2()",
        "ceil()", "floor()", "round()", "PI", "E"
    )

    private val typeMembers: Map<String, List<String>> = mapOf(
        "math" to kotlinMathMembers,
        "kotlin.math" to kotlinMathMembers,
        "String" to listOf("length", "isEmpty()", "isNotBlank()", "trim()", "split()", "replace()", "contains()", "substring()"),
        "List" to listOf("size", "first()", "last()", "filter { }", "map { }", "any { }", "forEach { }", "isEmpty()"),
        "MutableList" to listOf("add()", "removeAt()", "clear()", "addAll()", "size", "isEmpty()"),
        "File" to listOf("exists()", "isFile", "isDirectory", "name", "absolutePath", "readText()", "writeText()", "mkdirs()"),
        "Math" to listOf("sqrt()", "abs()", "max()", "min()", "sin()", "cos()", "pow()"),
        "Intent" to listOf("putExtra()", "getStringExtra()", "getIntExtra()", "getBooleanExtra()", "setClass()"),
        "Context" to listOf("resources", "getSystemService()", "packageName", "filesDir", "cacheDir"),
        "View" to listOf("visibility", "setOnClickListener { }", "post { }", "invalidate()", "requestLayout()")
    )

    fun membersForReceiver(receiver: String, source: String): List<String> {
        val normalized = receiver.trim()
        val base = when {
            normalized == "math" || normalized.endsWith(".math") -> kotlinMathMembers.toMutableList()
            else -> typeMembers[normalized].orEmpty().toMutableList()
        }

        val fnMatcher = Pattern.compile("\\bfun\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*\\(").matcher(source)
        while (fnMatcher.find()) {
            base.add("${fnMatcher.group(1)}()")
        }
        val propMatcher = Pattern.compile("\\b(?:val|var)\\s+([A-Za-z_][A-Za-z0-9_]*)\\b").matcher(source)
        while (propMatcher.find()) {
            base.add(propMatcher.group(1)!!)
        }
        return base.distinct().take(28)
    }

    fun checkBraces(source: String): Triple<Int, Int, Int> {
        var depth = 0
        var lastBadIndex = -1
        var inString = false
        var inLineComment = false
        var inBlockComment = false
        var i = 0
        while (i < source.length) {
            val c = source[i]
            val next = if (i + 1 < source.length) source[i + 1] else '\u0000'
            if (inLineComment) {
                if (c == '\n') inLineComment = false
                i++; continue
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') { inBlockComment = false; i += 2; continue }
                i++; continue
            }
            if (inString) {
                if (c == '\\') { i += 2; continue }
                if (c == '"') inString = false
                i++; continue
            }
            if (c == '/' && next == '/') { inLineComment = true; i += 2; continue }
            if (c == '/' && next == '*') { inBlockComment = true; i += 2; continue }
            if (c == '"') { inString = true; i++; continue }

            if (c == '{') {
                depth++
            } else if (c == '}') {
                depth--
                if (depth < 0 && lastBadIndex < 0) lastBadIndex = i
            }
            i++
        }
        val lineOfBad = if (lastBadIndex >= 0) source.substring(0, lastBadIndex).count { it == '\n' } + 1 else -1
        return Triple(depth, lastBadIndex, lineOfBad)
    }
}
