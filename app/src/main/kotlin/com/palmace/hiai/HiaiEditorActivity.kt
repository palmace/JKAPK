package com.palmace.hiai

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListPopupWindow
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.regex.Pattern

class HiaiEditorActivity : Activity() {

    companion object {
        const val EXTRA_FILE_PATH = "extra_file_path"
        const val EXTRA_TARGET_LINE = "extra_target_line"
        const val EXTRA_NODE_ID = "extra_node_id"
        const val RESULT_LAST_LINE = "result_last_line"
        const val RESULT_NODE_ID = "result_node_id"
        const val RESULT_MODIFIED = "result_modified"

        fun newIntent(
            context: Context,
            filePath: String,
            targetLine: Int = 1,
            nodeId: String? = null
        ): Intent = Intent(context, HiaiEditorActivity::class.java).apply {
            putExtra(EXTRA_FILE_PATH, filePath)
            putExtra(EXTRA_TARGET_LINE, targetLine.coerceAtLeast(1))
            putExtra(EXTRA_NODE_ID, nodeId)
        }
    }

    private lateinit var verticalScroll: NoBarScrollView
    private lateinit var hScroll: NoBarHorizontalScrollView
    private lateinit var gutterView: TextView
    private lateinit var editorView: NoBarEditText
    private lateinit var titleView: TextView
    private lateinit var findBar: LinearLayout
    private lateinit var findInput: EditText
    private lateinit var chkCaseSensitive: CheckBox
    private lateinit var chkWholeWord: CheckBox

    private var filePath: String = ""
    private var nodeId: String? = null
    private var originalText: String = ""
    private var savedText: String = ""
    private var modified: Boolean = false
    private var applyingHistory: Boolean = false
    private var lastRequestedLine: Int = 1
    private var autoClosePairs: Boolean = true
    private var highlightJobRunnable: Runnable? = null
    private var candidateWords: List<String> = emptyList()
    private var lastSearchQuery: String = ""
    private var lastSearchStart: Int = -1

    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        filePath = intent.getStringExtra(EXTRA_FILE_PATH).orEmpty()
        nodeId = intent.getStringExtra(EXTRA_NODE_ID)
        val targetLine = intent.getIntExtra(EXTRA_TARGET_LINE, 1).coerceAtLeast(1)
        lastRequestedLine = targetLine

        val file = File(filePath)
        originalText = if (file.exists() && file.isFile) file.readText(Charsets.UTF_8) else ""
        savedText = originalText
        candidateWords = HiaiSyntaxHighlighter.extractIdentifiers(originalText)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B1613"))
            fitsSystemWindows = true
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#10231E"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        val btnBack = Button(this).apply {
            text = "← Volver"
            textSize = 12f
            maxLines = 1
            setTextColor(Color.parseColor("#ECF6F2"))
            setBackgroundColor(Color.parseColor("#1A3830"))
            setOnClickListener { confirmAndFinish() }
        }

        titleView = TextView(this).apply {
            text = formatTitle(file.name.ifBlank { "HiaiCode" }, targetLine, targetLine)
            textSize = 12f
            setTextColor(Color.parseColor("#7FD1B9"))
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnSave = Button(this).apply {
            text = "Guardar"
            textSize = 12f
            maxLines = 1
            setTextColor(Color.parseColor("#0B1613"))
            setBackgroundColor(Color.parseColor("#7FD1B9"))
            setOnClickListener { saveFile(file) }
        }

        topBar.addView(btnBack)
        topBar.addView(titleView)
        topBar.addView(btnSave)
        root.addView(topBar)

        fun makeToolBtn(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(9), dp(6), dp(9), dp(6))
            setTextColor(Color.parseColor("#ECF6F2"))
            setBackgroundColor(Color.parseColor("#163029"))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.rightMargin = dp(5)
            layoutParams = lp
            setOnClickListener { onClick() }
        }

        val toolBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0D1C18"))
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        toolBar.addView(makeToolBtn("Undo") { undo() })
        toolBar.addView(makeToolBtn("Redo") { redo() })
        toolBar.addView(makeToolBtn("Ir a línea") { showGotoLineDialog() })
        toolBar.addView(makeToolBtn("Buscar") { toggleFindBar() })
        toolBar.addView(makeToolBtn("Llaves") { verifyBraces() })
        root.addView(toolBar)

        findBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#1E3F35"))
            setPadding(dp(8), dp(7), dp(8), dp(7))
        }
        val findRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        findInput = EditText(this).apply {
            hint = "Buscar..."
            textSize = 12f
            setTextColor(Color.parseColor("#FFFFFF"))
            setHintTextColor(Color.parseColor("#B8DDD1"))
            setBackgroundColor(Color.parseColor("#132A23"))
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        findRow.addView(findInput)
        findRow.addView(makeToolBtn("Anterior") { findOccurrence(forward = false) })
        findRow.addView(makeToolBtn("Siguiente") { findOccurrence(forward = true) })
        findRow.addView(makeToolBtn("Cerrar") { findBar.visibility = View.GONE })
        findBar.addView(findRow)

        val optRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chkCaseSensitive = CheckBox(this).apply {
            text = "Aa"
            textSize = 11f
            setTextColor(Color.parseColor("#FFFFFF"))
        }
        chkWholeWord = CheckBox(this).apply {
            text = "Palabra completa"
            textSize = 11f
            setTextColor(Color.parseColor("#FFFFFF"))
        }
        optRow.addView(chkCaseSensitive)
        optRow.addView(chkWholeWord)
        findBar.addView(optRow)
        root.addView(findBar)

        fun makeEditBtn(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            textSize = 10.5f
            maxLines = 1
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(7), dp(4), dp(7), dp(4))
            setTextColor(Color.parseColor("#9FC0B5"))
            setBackgroundColor(Color.parseColor("#132822"))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.rightMargin = dp(4)
            layoutParams = lp
            setOnClickListener { onClick() }
        }

        val editBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0A1512"))
            setPadding(dp(6), dp(3), dp(6), dp(4))
        }
        editBar.addView(makeEditBtn("Duplicar") { duplicateCurrentLine() })
        editBar.addView(makeEditBtn("//") { toggleCommentCurrentLine() })
        editBar.addView(makeEditBtn("+Tab") { indentCurrentLine(true) })
        editBar.addView(makeEditBtn("-Tab") { indentCurrentLine(false) })
        editBar.addView(makeEditBtn("Snip") { showSnippetMenu() })
        editBar.addView(makeEditBtn("Auto()") {
            autoClosePairs = !autoClosePairs
            Toast.makeText(this, if (autoClosePairs) "Auto-cierre ON" else "Auto-cierre OFF", Toast.LENGTH_SHORT).show()
        })
        root.addView(editBar)

        verticalScroll = NoBarScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
            clipToPadding = false
            setPadding(0, 0, 0, dp(72))
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = ViewGroup.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        gutterView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setTextColor(Color.parseColor("#6D9488"))
            setBackgroundColor(Color.parseColor("#0E1D19"))
            setPadding(dp(8), dp(12), dp(8), dp(12))
            gravity = Gravity.END
        }

        hScroll = NoBarHorizontalScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            isFillViewport = true
            clipToPadding = false
        }

        editorView = NoBarEditText(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setTextColor(Color.parseColor("#ECF6F2"))
            setBackgroundColor(Color.parseColor("#0B1613"))
            setPadding(dp(12), dp(12), dp(24), dp(24))
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isFocusable = true
            isFocusableInTouchMode = true
            isCursorVisible = true
            setHorizontallyScrolling(false)
            setText(originalText)
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        editorView.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                if (!applyingHistory && s != null) {
                    pushUndo(s.toString())
                    redoStack.clear()
                }
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (applyingHistory) return
                val current = s?.toString().orEmpty()
                modified = current != savedText
                val line = currentLineNumber()
                highlightGutterLine(line)
                titleView.text = formatTitle(file.name.ifBlank { "HiaiCode" }, line, lastRequestedLine)

                val editable = editorView.text as? Editable ?: return
                if (count == 1 && before == 0) {
                    val inserted = current.getOrNull(start)
                    if (inserted == '.') {
                        showDotMembersPopup(editable, start)
                    } else {
                        if (autoClosePairs) {
                            val closing = when (inserted) {
                                '(' -> ')'
                                '[' -> ']'
                                '{' -> '}'
                                '"' -> '"'
                                else -> null
                            }
                            if (closing != null && (inserted != '"' || current.count { it == '"' } % 2 == 1)) {
                                applyingHistory = true
                                editable.insert(start + 1, closing.toString())
                                editorView.setSelection((start + 1).coerceAtMost(editable.length))
                                applyingHistory = false
                            }
                        }
                        showAutocompletePopup(editable, start + 1)
                    }
                }
                scheduleSyntaxRefresh(editable)
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        highlightGutterLine(targetLine)
        hScroll.addView(editorView)
        row.addView(gutterView)
        row.addView(hScroll)
        verticalScroll.addView(row)
        root.addView(verticalScroll)
        setContentView(root)

        jumpToLineCentered(targetLine)
    }

    private fun formatTitle(name: String, currentLine: Int, requestedLine: Int): String {
        val dirty = if (modified) "*" else ""
        return "$name$dirty · L$currentLine (req L$requestedLine)"
    }

    private fun pushUndo(snapshot: String) {
        if (undoStack.lastOrNull() == snapshot) return
        if (undoStack.size >= 80) undoStack.removeFirst()
        undoStack.addLast(snapshot)
    }

    private fun undo() {
        if (undoStack.isEmpty()) {
            Toast.makeText(this, "Nada para deshacer", Toast.LENGTH_SHORT).show()
            return
        }
        val current = editorView.text?.toString().orEmpty()
        redoStack.addLast(current)
        val prev = undoStack.removeLast()
        applyingHistory = true
        editorView.setText(prev)
        editorView.setSelection(prev.length.coerceAtMost(editorView.selectionStart.coerceAtLeast(0)))
        applyingHistory = false
        modified = prev != savedText
        (editorView.text as? Editable)?.let { scheduleSyntaxRefresh(it) }
    }

    private fun redo() {
        if (redoStack.isEmpty()) {
            Toast.makeText(this, "Nada para rehacer", Toast.LENGTH_SHORT).show()
            return
        }
        val current = editorView.text?.toString().orEmpty()
        undoStack.addLast(current)
        val next = redoStack.removeLast()
        applyingHistory = true
        editorView.setText(next)
        editorView.setSelection(next.length.coerceAtMost(editorView.selectionStart.coerceAtLeast(0)))
        applyingHistory = false
        modified = next != savedText
        (editorView.text as? Editable)?.let { scheduleSyntaxRefresh(it) }
    }

    private fun toggleFindBar() {
        if (findBar.visibility == View.VISIBLE) {
            findBar.visibility = View.GONE
        } else {
            findBar.visibility = View.VISIBLE
            findInput.requestFocus()
        }
    }

    private fun findOccurrence(forward: Boolean) {
        val query = findInput.text?.toString().orEmpty()
        if (query.isBlank()) return
        val text = editorView.text?.toString().orEmpty()
        if (text.isEmpty()) return
        val caseSensitive = chkCaseSensitive.isChecked
        val wholeWord = chkWholeWord.isChecked

        fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_'
        fun matchAt(idx: Int, strictWord: Boolean): Boolean {
            if (!strictWord) return true
            val beforeOk = idx == 0 || !isWordChar(text[idx - 1])
            val endIdx = idx + query.length
            val afterOk = endIdx >= text.length || !isWordChar(text[endIdx])
            return beforeOk && afterOk
        }

        fun searchWithMode(strictWord: Boolean): Int {
            val anchor = if (lastSearchStart in text.indices && lastSearchQuery == query) {
                lastSearchStart
            } else {
                editorView.selectionStart.coerceIn(0, text.length)
            }
            if (forward) {
                val startFrom = (anchor + 1).coerceAtMost(text.length)
                var idx = text.indexOf(query, startFrom, ignoreCase = !caseSensitive)
                while (idx >= 0 && !matchAt(idx, strictWord)) {
                    idx = text.indexOf(query, idx + 1, ignoreCase = !caseSensitive)
                }
                if (idx >= 0) return idx
                idx = text.indexOf(query, 0, ignoreCase = !caseSensitive)
                while (idx >= 0 && !matchAt(idx, strictWord)) {
                    idx = text.indexOf(query, idx + 1, ignoreCase = !caseSensitive)
                }
                return idx
            } else {
                val searchText = if (caseSensitive) text else text.lowercase()
                val needle = if (caseSensitive) query else query.lowercase()
                val limit = (anchor - 1).coerceAtMost(text.length - 1)
                var idx = if (limit >= 0) searchText.lastIndexOf(needle, limit) else -1
                while (idx >= 0 && !matchAt(idx, strictWord)) {
                    idx = if (idx > 0) searchText.lastIndexOf(needle, idx - 1) else -1
                }
                if (idx >= 0) return idx
                idx = searchText.lastIndexOf(needle, text.length - 1)
                while (idx >= 0 && !matchAt(idx, strictWord)) {
                    idx = if (idx > 0) searchText.lastIndexOf(needle, idx - 1) else -1
                }
                return idx
            }
        }

        var idx = searchWithMode(wholeWord)
        if (idx < 0 && wholeWord) {
            Toast.makeText(this, "Sin palabra completa; mostrando coincidencia parcial", Toast.LENGTH_SHORT).show()
            idx = searchWithMode(false)
        }

        if (idx >= 0) {
            lastSearchQuery = query
            lastSearchStart = idx
            editorView.requestFocus()
            editorView.setSelection(idx, (idx + query.length).coerceAtMost(text.length))
            val line = (editorView.layout?.getLineForOffset(idx) ?: 0) + 1
            jumpToLineCentered(line)
        } else {
            Toast.makeText(this, "Sin coincidencias", Toast.LENGTH_SHORT).show()
        }
    }

    private fun verifyBraces() {
        val text = editorView.text?.toString().orEmpty()
        val (delta, _, badLine) = HiaiMemberCatalog.checkBraces(text)
        if (badLine > 0) {
            Toast.makeText(this, "Llave sobrante en L$badLine (delta $delta)", Toast.LENGTH_LONG).show()
            jumpToLineCentered(badLine)
        } else if (delta == 0) {
            Toast.makeText(this, "Llaves balanceadas (OK)", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Llaves desbalanceadas: delta $delta", Toast.LENGTH_LONG).show()
        }
    }

    private fun showSnippetMenu() {
        val labels = HiaiMemberCatalog.snippets.map { it.label }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Snippets")
            .setItems(labels) { _, which ->
                val snippet = HiaiMemberCatalog.snippets[which]
                val editable = editorView.text as? Editable ?: return@setItems
                val pos = editorView.selectionStart.coerceIn(0, editable.length)
                editable.insert(pos, snippet.insertText)
                scheduleSyntaxRefresh(editable)
            }
            .show()
    }

    private fun showDotMembersPopup(editable: Editable, dotPos: Int) {
        var start = dotPos - 1
        while (start >= 0 && (editable[start].isLetterOrDigit() || editable[start] == '_' || editable[start] == '.')) {
            start--
        }
        val receiver = editable.subSequence(start + 1, dotPos).toString().trimStart('.')
        if (receiver.isBlank()) return
        val members = HiaiMemberCatalog.membersForReceiver(receiver, editable.toString())
        if (members.isEmpty()) return

        val popup = ListPopupWindow(this).apply {
            anchorView = editorView
            setAdapter(ArrayAdapter(this@HiaiEditorActivity, android.R.layout.simple_list_item_1, members))
            setOnItemClickListener { _, _, position, _ ->
                val chosen = members[position]
                editable.insert(dotPos + 1, chosen)
                editorView.setSelection((dotPos + 1 + chosen.length).coerceAtMost(editable.length))
                dismiss()
            }
        }
        runCatching { popup.show() }
    }

    private fun showGotoLineDialog() {
        val input = EditText(this).apply {
            hint = "Número de línea (ej. 78)"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        AlertDialog.Builder(this)
            .setTitle("Ir a línea")
            .setView(input)
            .setPositiveButton("Ir") { _, _ ->
                val line = input.text?.toString()?.toIntOrNull() ?: return@setPositiveButton
                lastRequestedLine = line.coerceAtLeast(1)
                jumpToLineCentered(lastRequestedLine)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun saveFile(file: File) {
        if (filePath.isBlank()) return
        runCatching {
            file.parentFile?.mkdirs()
            val current = editorView.text?.toString().orEmpty()
            file.writeText(current, Charsets.UTF_8)
            savedText = current
            modified = current != originalText
            val line = currentLineNumber()
            titleView.text = formatTitle(file.name.ifBlank { "HiaiCode" }, line, lastRequestedLine)
            Toast.makeText(this, "Guardado", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "Error al guardar: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun highlightGutterLine(activeLine: Int) {
        val text = editorView.text?.toString().orEmpty()
        val lines = text.split('\n')
        val safeLine = activeLine.coerceIn(1, lines.size.coerceAtLeast(1))
        val spannable = SpannableStringBuilder()
        for (i in lines.indices) {
            val label = (i + 1).toString()
            val start = spannable.length
            spannable.append(label)
            val end = spannable.length
            if (i + 1 == safeLine) {
                spannable.setSpan(ForegroundColorSpan(Color.parseColor("#0B1613")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                spannable.setSpan(BackgroundColorSpan(Color.parseColor("#7FD1B9")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (i < lines.lastIndex) spannable.append('\n')
        }
        gutterView.text = spannable
    }

    private fun jumpToLineCentered(lineNumber: Int) {
        fun applyJump(attempt: Int) {
            val layout = editorView.layout
            if (layout == null || verticalScroll.height <= 0) {
                if (attempt < 8) verticalScroll.postDelayed({ applyJump(attempt + 1) }, 40L)
                return
            }
            val lineIdx = (lineNumber - 1).coerceIn(0, (layout.lineCount - 1).coerceAtLeast(0))
            val startOffset = layout.getLineStart(lineIdx)
            val safeLen = editorView.text?.length ?: 0
            editorView.requestFocus()
            editorView.setSelection(startOffset.coerceIn(0, safeLen))
            highlightGutterLine(lineIdx + 1)
            val lineTop = layout.getLineTop(lineIdx)
            val targetY = (lineTop - (verticalScroll.height * 0.35f).toInt()).coerceAtLeast(0)
            verticalScroll.scrollTo(0, targetY)
            hScroll.scrollTo(0, 0)
            titleView.text = formatTitle(File(filePath).name.ifBlank { "HiaiCode" }, lineIdx + 1, lineNumber)
            (editorView.text as? Editable)?.let { ed ->
                HiaiSyntaxHighlighter.applySyntax(ed)
                HiaiSyntaxHighlighter.applyLineAndBraceHighlight(ed, startOffset, lastSearchQuery, lastSearchStart)
            }
        }
        verticalScroll.post { applyJump(0) }
    }

    private fun currentLineNumber(): Int {
        val layout = editorView.layout ?: return lastRequestedLine
        val pos = editorView.selectionStart.coerceIn(0, editorView.text?.length ?: 0)
        return (layout.getLineForOffset(pos) + 1).coerceAtLeast(1)
    }

    private fun scheduleSyntaxRefresh(editable: Editable) {
        highlightJobRunnable?.let { editorView.removeCallbacks(it) }
        val r = Runnable {
            val pos = editorView.selectionStart.coerceIn(0, editable.length)
            HiaiSyntaxHighlighter.applySyntax(editable)
            HiaiSyntaxHighlighter.applyLineAndBraceHighlight(editable, pos, lastSearchQuery, lastSearchStart)
        }
        highlightJobRunnable = r
        editorView.postDelayed(r, 120L)
    }

    private fun showAutocompletePopup(editable: Editable, cursorPos: Int) {
        val safePos = cursorPos.coerceIn(0, editable.length)
        var start = safePos
        while (start > 0 && (editable[start - 1].isLetterOrDigit() || editable[start - 1] == '_')) {
            start--
        }
        val prefix = editable.subSequence(start, safePos).toString()
        if (prefix.length < 2) return
        val pool = (candidateWords + HiaiMemberCatalog.snippets.map { it.label }).distinct()
        val matches = pool.filter { it.startsWith(prefix, ignoreCase = true) && it.length > prefix.length }.take(6)
        if (matches.isEmpty()) return

        val popup = ListPopupWindow(this).apply {
            anchorView = editorView
            setAdapter(ArrayAdapter(this@HiaiEditorActivity, android.R.layout.simple_list_item_1, matches))
            setOnItemClickListener { _, _, position, _ ->
                val chosen = matches[position]
                editable.replace(start, safePos, chosen)
                editorView.setSelection((start + chosen.length).coerceAtMost(editable.length))
                dismiss()
            }
        }
        runCatching { popup.show() }
    }

    private fun duplicateCurrentLine() {
        val editable = editorView.text as? Editable ?: return
        val raw = editable.toString()
        val pos = editorView.selectionStart.coerceIn(0, raw.length)
        val lineStart = raw.lastIndexOf('\n', (pos - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val lineEnd = raw.indexOf('\n', pos).let { if (it < 0) raw.length else it }
        val lineText = raw.substring(lineStart, lineEnd)
        editable.insert(lineEnd, "\n" + lineText)
        scheduleSyntaxRefresh(editable)
    }

    private fun toggleCommentCurrentLine() {
        val editable = editorView.text as? Editable ?: return
        val raw = editable.toString()
        val pos = editorView.selectionStart.coerceIn(0, raw.length)
        val lineStart = raw.lastIndexOf('\n', (pos - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val lineEnd = raw.indexOf('\n', pos).let { if (it < 0) raw.length else it }
        val lineText = raw.substring(lineStart, lineEnd)
        if (lineText.trimStart().startsWith("//")) {
            val idx = raw.indexOf("//", lineStart)
            if (idx in lineStart until lineEnd) {
                val endRemove = if (idx + 2 < raw.length && raw[idx + 2] == ' ') idx + 3 else idx + 2
                editable.delete(idx, endRemove)
            }
        } else {
            editable.insert(lineStart, "// ")
        }
        scheduleSyntaxRefresh(editable)
    }

    private fun indentCurrentLine(indent: Boolean) {
        val editable = editorView.text as? Editable ?: return
        val raw = editable.toString()
        val selStart = editorView.selectionStart.coerceIn(0, raw.length)
        val selEnd = editorView.selectionEnd.coerceIn(0, raw.length)
        if (indent) {
            if (selStart == selEnd) {
                editable.insert(selStart, "    ")
                editorView.setSelection((selStart + 4).coerceAtMost(editable.length))
            } else {
                val rangeStart = minOf(selStart, selEnd)
                val rangeEnd = maxOf(selStart, selEnd)
                val firstLineStart = raw.lastIndexOf('\n', (rangeStart - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
                val lines = raw.substring(firstLineStart, rangeEnd).split('\n')
                val indented = lines.joinToString("\n") { "    $it" }
                editable.replace(firstLineStart, rangeEnd, indented)
            }
        } else {
            val lineStart = raw.lastIndexOf('\n', (selStart - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
            val spaces = (0 until 4).takeWhile { lineStart + it < editable.length && editable[lineStart + it] == ' ' }.size
            if (spaces > 0) editable.delete(lineStart, lineStart + spaces)
        }
        scheduleSyntaxRefresh(editable)
    }

    private fun confirmAndFinish() {
        val current = editorView.text?.toString().orEmpty()
        if (current != savedText) {
            AlertDialog.Builder(this)
                .setTitle("Cambios sin guardar")
                .setMessage("¿Salir descartando los cambios no guardados?")
                .setPositiveButton("Salir") { _, _ -> finishWithResult() }
                .setNegativeButton("Seguir editando", null)
                .show()
            return
        }
        finishWithResult()
    }

    private fun finishWithResult() {
        val data = Intent().apply {
            putExtra(RESULT_LAST_LINE, currentLineNumber())
            putExtra(RESULT_NODE_ID, nodeId)
            putExtra(RESULT_MODIFIED, savedText != originalText)
        }
        setResult(RESULT_OK, data)
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        confirmAndFinish()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
