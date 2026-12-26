package com.palmace.hiai

import android.graphics.Color
import android.text.Editable
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import java.util.regex.Pattern

object HiaiSyntaxHighlighter {

    private val colorKeyword = Color.parseColor("#7FD1B9")
    private val colorType = Color.parseColor("#64B5F6")
    private val colorAnnotation = Color.parseColor("#CE93D8")
    private val colorString = Color.parseColor("#FFD54F")
    private val colorComment = Color.parseColor("#6D9488")
    private val colorNumber = Color.parseColor("#FF8A65")
    private val colorActiveLine = Color.parseColor("#16312A")
    private val colorBraceMatch = Color.parseColor("#2B5B4E")
    private val colorSearchHit = Color.parseColor("#5C4B16")

    private val keywordsPattern = Pattern.compile(
        "\\b(fun|val|var|if|else|for|while|do|when|return|class|object|interface|enum|data|sealed|override|private|public|internal|protected|suspend|inline|import|package|try|catch|finally|throw|in|is|as|true|false|null|companion|const|lateinit)\\b"
    )
    private val typesPattern = Pattern.compile(
        "\\b(String|Int|Long|Float|Double|Boolean|Unit|Any|List|MutableList|Map|Set|Array|FloatArray|IntArray|Pair|File|Intent|Bundle|View|Activity|Context|Editable|SpannableStringBuilder)\\b"
    )
    private val annotationPattern = Pattern.compile("@[A-Za-z_][A-Za-z0-9_]*")
    private val numberPattern = Pattern.compile("\\b0x[0-9A-Fa-f]+\\b|\\b\\d+(\\.\\d+)?[fFL]?\\b")
    private val stringPattern = Pattern.compile("\"\"\"[\\s\\S]*?\"\"\"|\"([^\"\\\\]|\\\\.)*\"")
    private val blockCommentPattern = Pattern.compile("/\\*[\\s\\S]*?\\*/")
    private val lineCommentPattern = Pattern.compile("//[^\\n]*")

    fun applySyntax(text: Editable) {
        clearManagedSpans(text)
        val raw = text.toString()
        if (raw.isEmpty()) return

        applyPattern(text, raw, keywordsPattern, colorKeyword)
        applyPattern(text, raw, typesPattern, colorType)
        applyPattern(text, raw, annotationPattern, colorAnnotation)
        applyPattern(text, raw, numberPattern, colorNumber)
        applyPattern(text, raw, stringPattern, colorString)
        applyPattern(text, raw, blockCommentPattern, colorComment)
        applyPattern(text, raw, lineCommentPattern, colorComment)
    }

    fun applyLineAndBraceHighlight(
        text: Editable,
        cursorPos: Int,
        searchQuery: String = "",
        searchStart: Int = -1
    ) {
        clearTransientSpans(text)
        val raw = text.toString()
        if (raw.isEmpty()) return

        val safePos = cursorPos.coerceIn(0, raw.length)
        val lineStart = raw.lastIndexOf('\n', (safePos - 1).coerceAtLeast(0)).let {
            if (it < 0) 0 else it + 1
        }
        val lineEnd = raw.indexOf('\n', safePos).let {
            if (it < 0) raw.length else it
        }
        if (lineEnd > lineStart) {
            text.setSpan(
                ActiveLineSpan(colorActiveLine),
                lineStart,
                lineEnd,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }

        val matchIdx = findMatchingBrace(raw, safePos)
        if (matchIdx in raw.indices) {
            text.setSpan(
                BraceMatchSpan(colorBraceMatch),
                matchIdx,
                matchIdx + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }

        if (searchQuery.isNotBlank() && searchStart in 0 until raw.length) {
            val end = (searchStart + searchQuery.length).coerceAtMost(raw.length)
            if (end > searchStart) {
                text.setSpan(
                    SearchHitSpan(colorSearchHit),
                    searchStart,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
    }

    fun extractIdentifiers(source: String): List<String> {
        val matcher = Pattern.compile("\\b[A-Za-z_][A-Za-z0-9_]{2,}\\b").matcher(source)
        val set = LinkedHashSet<String>()
        while (matcher.find()) {
            set.add(matcher.group())
            if (set.size >= 250) break
        }
        return set.toList()
    }

    private fun applyPattern(text: Editable, raw: String, pattern: Pattern, color: Int) {
        val matcher = pattern.matcher(raw)
        while (matcher.find()) {
            text.setSpan(
                SyntaxColorSpan(color),
                matcher.start(),
                matcher.end(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    private fun clearManagedSpans(text: Editable) {
        text.getSpans(0, text.length, SyntaxColorSpan::class.java).forEach { text.removeSpan(it) }
    }

    private fun clearTransientSpans(text: Editable) {
        text.getSpans(0, text.length, ActiveLineSpan::class.java).forEach { text.removeSpan(it) }
        text.getSpans(0, text.length, BraceMatchSpan::class.java).forEach { text.removeSpan(it) }
        text.getSpans(0, text.length, SearchHitSpan::class.java).forEach { text.removeSpan(it) }
    }

    private fun findMatchingBrace(raw: String, cursorPos: Int): Int {
        val candidates = listOf(cursorPos - 1, cursorPos).filter { it in raw.indices }
        val anchor = candidates.firstOrNull { raw[it] in setOf('{', '}', '(', ')', '[', ']') } ?: return -1
        val ch = raw[anchor]
        val pairs = mapOf('{' to '}', '(' to ')', '[' to ']')
        val reverse = mapOf('}' to '{', ')' to '(', ']' to '[')

        return if (ch in pairs) {
            val target = pairs[ch]!!
            var depth = 0
            for (i in anchor until raw.length) {
                if (raw[i] == ch) depth++
                else if (raw[i] == target) {
                    depth--
                    if (depth == 0) return i
                }
            }
            -1
        } else {
            val target = reverse[ch]!!
            var depth = 0
            for (i in anchor downTo 0) {
                if (raw[i] == ch) depth++
                else if (raw[i] == target) {
                    depth--
                    if (depth == 0) return i
                }
            }
            -1
        }
    }

    private class SyntaxColorSpan(color: Int) : ForegroundColorSpan(color)
    private class ActiveLineSpan(color: Int) : BackgroundColorSpan(color)
    private class BraceMatchSpan(color: Int) : BackgroundColorSpan(color)
    private class SearchHitSpan(color: Int) : BackgroundColorSpan(color)
}
