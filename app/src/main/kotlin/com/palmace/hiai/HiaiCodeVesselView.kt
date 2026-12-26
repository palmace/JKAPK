/*
 * HIAI (Human Intelligence - Artificial Intelligence)
 * Copyright (C) 2026 palmace (https://github.com/palmace)
 *
 * Licensed under the GNU General Public License v3.0 or later.
 * See <https://www.gnu.org/licenses/>.
 */
package com.palmace.hiai

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

@SuppressLint("ClickableViewAccessibility")
class HiaiCodeVesselView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private val bgVessel = Color.parseColor("#0B1E19")
    private val bgHeader = Color.parseColor("#122E27")
    private val bgBlock = Color.parseColor("#081612")
    private val bgGutter = Color.parseColor("#0F241E")
    private val borderBlock = Color.parseColor("#2E6656")
    private val accentMint = Color.parseColor("#7FD1B9")
    private val accentWarn = Color.parseColor("#FFB74D")
    private val textPrimary = Color.parseColor("#ECF6F2")
    private val textSecondary = Color.parseColor("#9FC0B5")

    private var viewMode: HiaiViewMode = HiaiViewMode.SIMPLE
    private var isMaximized: Boolean = false
    private var isRawEditOpen: Boolean = false
    private var fullSource: String = ""
    private var fileLabel: String = "Sin archivo"
    private var diagnosticLines: Set<Int> = emptySet()
    private var diagnosticSummary: String? = null
    private var blocks: List<HiaiCodeBlock> = emptyList()
    private var focusedBlockIndex: Int = 0
    private var anchorStartLine: Int? = null
    private var anchorEndLine: Int? = null
    private val snapshots = ArrayDeque<HiaiSnapshot>()

    private var suppressTextCallback = false
    private var onSourceChanged: ((String, Int) -> Unit)? = null
    private var onToggleMaximize: (() -> Unit)? = null
    private var aiPatchProvider: HiaiAiPatchProvider? = null

    private val tvFileTitle: TextView
    private val tvBlockMeta: TextView
    private val btnModeToggle: Button
    private val btnMaximize: Button
    private val vesselScroll: NoBarScrollView
    private val vesselContent: LinearLayout
    private val rawVerticalScroll: NoBarScrollView
    private val rawGutterTv: TextView
    private val rawEditorScroll: NoBarHorizontalScrollView
    private val rawEditor: NoBarEditText
    private val btnToggleEdit: Button
    private val tvUndoCount: TextView

    private val expandController = HiaiWindowExpandController {
        onToggleMaximize?.invoke()
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(bgVessel)
        val pad = dp(8)
        setPadding(pad, pad, pad, pad)

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(bgHeader)
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }

        val titleColumn = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        tvFileTitle = TextView(context).apply {
            text = "HIAI · $fileLabel"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
        }
        tvBlockMeta = TextView(context).apply {
            text = "Simple · 0 bloques"
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
        }
        titleColumn.addView(tvFileTitle)
        titleColumn.addView(tvBlockMeta)

        btnModeToggle = Button(context).apply {
            text = "Simple"
            textSize = 11f
            setTextColor(bgVessel)
            setBackgroundColor(accentMint)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener {
                val nextMode = if (viewMode == HiaiViewMode.SIMPLE) {
                    HiaiViewMode.TECHNICAL
                } else {
                    HiaiViewMode.SIMPLE
                }
                setViewMode(nextMode)
            }
        }

        btnMaximize = Button(context).apply {
            text = "⛶"
            textSize = 13f
            setTextColor(textPrimary)
            setBackgroundColor(bgVessel)
            minWidth = 0
            minimumWidth = 0
            val lp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            lp.leftMargin = dp(4)
            layoutParams = lp
            setOnClickListener { onToggleMaximize?.invoke() }
        }

        headerRow.addView(titleColumn)
        headerRow.addView(btnModeToggle)
        headerRow.addView(btnMaximize)
        expandController.attachHeaderGesture(headerRow, HiaiExpandableTarget.CODE_VESSEL)
        addView(headerRow)

        vesselScroll = NoBarScrollView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(290))
// scrollbar disabled removed
            setPadding(0, dp(6), 0, dp(6))
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
        }
        vesselContent = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        vesselScroll.addView(vesselContent)
        disableScrollBarsSafely(vesselScroll)
        addView(vesselScroll)

        rawVerticalScroll = NoBarScrollView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(290))
            setBackgroundColor(bgBlock)
// scrollbar disabled removed
            isFillViewport = true
            visibility = View.GONE
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
        }

        val rawRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            setBackgroundColor(bgBlock)
        }

        rawGutterTv = TextView(context).apply {
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            setBackgroundColor(bgGutter)
            setTextColor(accentMint)
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.TOP or Gravity.END
            setPadding(dp(8), dp(10), dp(8), dp(10))
            setLineSpacing(0f, 1.15f)
            text = "   1 │"
        }

        rawEditorScroll = NoBarHorizontalScrollView(context).apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
// scrollbar disabled removed
// scrollbar disabled removed
            isFillViewport = true
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
        }

        rawEditor = NoBarEditText(context).apply {
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            minWidth = dp(1200)
            minHeight = dp(270)
            setBackgroundColor(bgBlock)
            setTextColor(textPrimary)
            setHintTextColor(textSecondary)
            hint = "Edición directa de la vasija HIAI..."
            gravity = Gravity.TOP or Gravity.START
            isFocusable = true
            isFocusableInTouchMode = true
            isEnabled = true
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setHorizontallyScrolling(true)
// scrollbar disabled removed
// scrollbar disabled removed
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setLineSpacing(0f, 1.15f)
            setPadding(dp(8), dp(10), dp(16), dp(10))
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (suppressTextCallback) return
                    val updated = s?.toString().orEmpty()
                    fullSource = updated
                    syncRawEditorVisuals()
                    reparseBlocks(keepIndex = focusedBlockIndex)
                    refreshMetaLabel()
                    onSourceChanged?.invoke(updated, selectionStart.coerceAtLeast(0))
                }
            })
        }

        disableScrollBarsSafely(rawEditor)
        rawEditorScroll.addView(rawEditor)
        rawRow.addView(rawGutterTv)
        rawRow.addView(rawEditorScroll)
        rawVerticalScroll.addView(rawRow)
        disableScrollBarsSafely(rawVerticalScroll)
        val disallowParentIntercept = View.OnTouchListener { v, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN,
                android.view.MotionEvent.ACTION_MOVE -> {
                    var parentView = v.parent
                    while (parentView != null) {
                        parentView.requestDisallowInterceptTouchEvent(true)
                        parentView = (parentView as? View)?.parent
                    }
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    var parentView = v.parent
                    while (parentView != null) {
                        parentView.requestDisallowInterceptTouchEvent(false)
                        parentView = (parentView as? View)?.parent
                    }
                }
            }
            false
        }
        rawVerticalScroll.setOnTouchListener(disallowParentIntercept)
        rawEditorScroll.setOnTouchListener(disallowParentIntercept)
        rawEditor.setOnTouchListener(disallowParentIntercept)

        addView(rawVerticalScroll)

        val toolScroll = NoBarHorizontalScrollView(context).apply {
// scrollbar disabled removed
            setPadding(0, dp(4), 0, 0)
        }
        val toolBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        fun makeToolButton(label: String, onClick: () -> Unit): Button = Button(context).apply {
            text = label
            textSize = 11f
            setTextColor(textPrimary)
            setBackgroundColor(bgHeader)
            minWidth = 0
            minimumWidth = 0
            val lp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            lp.rightMargin = dp(6)
            layoutParams = lp
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                disableScrollBarsSafely(this@HiaiCodeVesselView)
                disableScrollBarsSafely(toolScroll)
                disableScrollBarsSafely(vesselScroll)
                disableScrollBarsSafely(rawVerticalScroll)
                disableScrollBarsSafely(rawEditorScroll)
                onClick()
            }
        }

        tvUndoCount = TextView(context).apply {
            text = "Snap: 0"
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 0, dp(8), 0)
        }

        btnToggleEdit = makeToolButton("Editar texto") {
            setRawEditMode(!isRawEditOpen)
        }

        toolBar.addView(tvUndoCount)
        toolBar.addView(makeToolButton("Auto") { showAutocompleteDialog() })
        toolBar.addView(makeToolButton("Ir a línea") { showGoToLineDialog() })
        toolBar.addView(btnToggleEdit)
        toolBar.addView(makeToolButton("Buscar") { showFindBlockDialog() })
        toolBar.addView(makeToolButton("Sel. Bloque") { selectFocusedBlock() })
        toolBar.addView(makeToolButton("◀ Bloque") { stepBlock(-1) })
        toolBar.addView(makeToolButton("Bloque ▶") { stepBlock(1) })
        toolBar.addView(makeToolButton("Ancla") { toggleAnchorAtFocusedBlock() })
        toolBar.addView(makeToolButton("Deshacer") { undoSnapshot() })
        toolBar.addView(makeToolButton("Parche IA") {
            val blk = blocks.getOrNull(focusedBlockIndex) ?: return@makeToolButton
            showBlockAiPatchDialog(blk)
        })
        toolScroll.addView(toolBar)
        disableScrollBarsSafely(toolScroll)
        addView(toolScroll)
        rawVerticalScroll.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN,
                android.view.MotionEvent.ACTION_MOVE -> {
                    val canScroll = v.canScrollVertically(-1) || v.canScrollVertically(1)
                    v.parent?.requestDisallowInterceptTouchEvent(canScroll)
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            false
        }
    }

    fun setCallbacks(
        onSourceChanged: (String, Int) -> Unit,
        onToggleMaximize: () -> Unit,
        aiPatchProvider: HiaiAiPatchProvider? = null
    ) {
        this.onSourceChanged = onSourceChanged
        this.onToggleMaximize = onToggleMaximize
        this.aiPatchProvider = aiPatchProvider
    }

    fun setRawEditMode(open: Boolean) {
        isRawEditOpen = open
        btnToggleEdit.text = if (open) "Ver bloques" else "Editar texto"
        if (open) {
            disableScrollBarsSafely(rawVerticalScroll)
            disableScrollBarsSafely(rawEditorScroll)
            disableScrollBarsSafely(rawEditor)
            vesselScroll.visibility = View.GONE
            if (rawEditor.text?.toString() != fullSource) {
                suppressTextCallback = true
                rawEditor.setText(fullSource)
                suppressTextCallback = false
            }
            syncRawEditorVisuals()
            rawVerticalScroll.visibility = View.VISIBLE
            rawEditor.requestFocus()
        } else {
            rawVerticalScroll.visibility = View.GONE
            vesselScroll.visibility = View.VISIBLE
            renderVesselBlocks()
        }
        refreshMetaLabel()
    }

    fun setMaximizedState(maximized: Boolean) {
        isFocusableInTouchMode = false
        isMaximized = maximized
        btnMaximize.text = if (maximized) "🗗" else "⛶"
        val activeHeight = if (maximized) dp(520) else dp(290)
        vesselScroll.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, activeHeight)
        rawVerticalScroll.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, activeHeight)
        rawEditor.minHeight = (activeHeight - dp(20)).coerceAtLeast(dp(200))
        refreshMetaLabel()
    }

    fun setViewMode(mode: HiaiViewMode) {
        viewMode = mode
        btnModeToggle.text = if (mode == HiaiViewMode.TECHNICAL) "Técnica" else "Simple"
        if (isRawEditOpen) {
            setRawEditMode(false)
        } else {
            renderVesselBlocks()
            refreshMetaLabel()
        }
    }

    fun bindFile(
        fileName: String,
        source: String,
        cursorIndex: Int = 0,
        diagnosticLines: Set<Int> = emptySet(),
        diagnosticSummary: String? = null
    ) {
        fileLabel = fileName
        fullSource = source
        this.diagnosticLines = diagnosticLines
        this.diagnosticSummary = diagnosticSummary

        suppressTextCallback = true
        if (rawEditor.text?.toString() != source) {
            rawEditor.setText(source)
        }
        val safeCursor = cursorIndex.coerceIn(0, rawEditor.text?.length ?: 0)
        rawEditor.setSelection(safeCursor)
        suppressTextCallback = false

        syncRawEditorVisuals()
        reparseBlocks(keepIndex = focusedBlockIndex)
        if (!isRawEditOpen) {
            renderVesselBlocks()
        }
        refreshMetaLabel()
    }

    fun jumpToLine(lineNumber: Int) {
        val safeLine = lineNumber.coerceAtLeast(1)
        val targetIdx = blocks.indexOfFirst { safeLine in it.startLine..it.endLine }
        if (targetIdx >= 0) {
            focusedBlockIndex = targetIdx
        }
        if (isRawEditOpen) {
            val offset = lineStartOffset(fullSource, safeLine)
            rawEditor.requestFocus()
            rawEditor.setSelection(offset.coerceIn(0, rawEditor.text?.length ?: 0))
            rawVerticalScroll.post {
                val layout = rawEditor.layout
                if (layout != null) {
                    val lineIdx = (safeLine - 1).coerceIn(0, layout.lineCount - 1)
                    val editorOffsetInScroll = rawEditor.top + rawEditor.paddingTop
                    val lineTop = layout.getLineTop(lineIdx)
                    val viewportH = rawVerticalScroll.height.takeIf { it > 0 } ?: rawEditor.height
                    val targetY = (editorOffsetInScroll + lineTop - (viewportH * 0.35f).toInt()).coerceAtLeast(0)
                    rawVerticalScroll.scrollTo(0, targetY)
                    rawEditor.bringPointIntoView(rawEditor.selectionStart.coerceIn(0, rawEditor.text?.length ?: 0))
                }
            }
        } else {
            renderVesselBlocks()
        }
        refreshMetaLabel()
    }

    fun createSnapshot(label: String) {
        if (snapshots.lastOrNull()?.content == fullSource) return
        snapshots.addLast(HiaiSnapshot(System.currentTimeMillis(), label, fullSource))
        while (snapshots.size > 20) {
            snapshots.removeFirst()
        }
        tvUndoCount.text = "Snap: ${snapshots.size}"
    }

    fun undoSnapshot(): Boolean {
        val prev = snapshots.removeLastOrNull() ?: run {
            Toast.makeText(context, "Sin instantáneas para deshacer", Toast.LENGTH_SHORT).show()
            return false
        }
        applyFullSourceInternal(prev.content, "Deshacer (${prev.label})")
        tvUndoCount.text = "Snap: ${snapshots.size}"
        return true
    }

    private fun refreshRawLineNumbers() {
        val currentText = rawEditor.text?.toString() ?: fullSource
        val lineCount = currentText.split("\n").size.coerceAtLeast(1)
        val width = lineCount.toString().length.coerceAtLeast(3)
        val sb = StringBuilder()
        for (i in 1..lineCount) {
            if (i > 1) sb.append("\n")
            sb.append(i.toString().padStart(width, ' ')).append(" │")
        }
        rawGutterTv.text = sb.toString()
    }

    private var hiaiHorizontalBar: android.widget.SeekBar? = null
    private var syncingHorizontalScroll: Boolean = false
    private fun syncRawEditorVisuals() {
        refreshRawLineNumbers()
        rawEditor.text?.let { editable ->
            val prevSuppress = suppressTextCallback
            suppressTextCallback = true
            HiaiAcodeHighlighter.highlightEditable(editable)
            suppressTextCallback = prevSuppress
        }
        runCatching {
            val hScroll = rawEditorScroll
            val editor = findViewById<android.widget.EditText>(android.R.id.edit)
                ?: (0 until hScroll.childCount).mapNotNull { hScroll.getChildAt(it) as? android.widget.EditText }.firstOrNull()
            if (editor != null) {
                hScroll.isHorizontalScrollBarEnabled = true
                val parent = this
                val tag = "hiai_hscroll_bar"
                val bar = parent.findViewWithTag<android.widget.SeekBar>(tag) ?: android.widget.SeekBar(context).apply {
                    this.tag = tag
                    max = 1000
                    progress = 0
                    val barH = (28 * context.resources.displayMetrics.density).toInt()
                    minimumHeight = barH
                    setBackgroundColor(android.graphics.Color.parseColor("#E60D1B18"))
                    progressTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#00FF9D"))
                    thumbTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#A7F3D0"))
                    elevation = 32f
                    translationZ = 32f
                    setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                            if (!fromUser || syncingHorizontalScroll) return
                            val maxRange = (editor.width - hScroll.width).coerceAtLeast(0)
                            val targetX = ((maxRange * progress) / 1000f).toInt()
                            syncingHorizontalScroll = true
                            hScroll.scrollTo(targetX, hScroll.scrollY)
                            syncingHorizontalScroll = false
                        }
                        override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {
                            hScroll.parent?.requestDisallowInterceptTouchEvent(true)
                            rawVerticalScroll.requestDisallowInterceptTouchEvent(true)
                        }
                        override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
                    })
                    val lp = android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        barH
                    )
                    parent.addView(this, lp)
                }
                hiaiHorizontalBar = bar
                val maxRange = (editor.width - hScroll.width).coerceAtLeast(1)
                bar.progress = ((hScroll.scrollX.coerceAtLeast(0) * 1000f) / maxRange).toInt().coerceIn(0, 1000)
                hScroll.setOnScrollChangeListener { _, scrollX, _, _, _ ->
                    if (syncingHorizontalScroll) return@setOnScrollChangeListener
                    val mr = (editor.width - hScroll.width).coerceAtLeast(1)
                    bar.progress = ((scrollX.coerceAtLeast(0) * 1000f) / mr).toInt().coerceIn(0, 1000)
                }
            }
        }

    }

    private fun reparseBlocks(keepIndex: Int) {
        blocks = HiaiBlockParser.parseBlocks(fullSource, diagnosticLines)
        focusedBlockIndex = if (blocks.isEmpty()) 0 else keepIndex.coerceIn(0, blocks.lastIndex)
    }

    private fun refreshMetaLabel() {
        tvFileTitle.text = "HIAI · $fileLabel"
        val blk = blocks.getOrNull(focusedBlockIndex)
        val blkInfo = if (blk != null) "${blk.title} [L${blk.startLine}..${blk.endLine}]" else "Vacío"
        val modeName = if (isRawEditOpen) {
            "Edición"
        } else if (viewMode == HiaiViewMode.TECHNICAL) {
            "Técnica"
        } else {
            "Simple"
        }
        val maxTag = if (isMaximized) " · MAX" else ""
        tvBlockMeta.text = "$modeName$maxTag · $blkInfo (${blocks.size} bloques)"
    }

    private fun stepBlock(delta: Int) {
        if (blocks.isEmpty()) return
        focusedBlockIndex = (focusedBlockIndex + delta).coerceIn(0, blocks.lastIndex)
        if (isRawEditOpen) {
            setRawEditMode(false)
        } else {
            renderVesselBlocks()
            refreshMetaLabel()
        }
    }

    private fun toggleAnchorAtFocusedBlock() {
        val blk = blocks.getOrNull(focusedBlockIndex) ?: return
        if (anchorStartLine == null) {
            anchorStartLine = blk.startLine
            anchorEndLine = blk.endLine
            Toast.makeText(context, "Ancla marcada: L${blk.startLine}..${blk.endLine}", Toast.LENGTH_SHORT).show()
        } else {
            val start = minOf(anchorStartLine!!, blk.startLine)
            val end = maxOf(anchorEndLine ?: blk.endLine, blk.endLine)
            anchorStartLine = null
            anchorEndLine = null
            Toast.makeText(context, "Rango anclado: L$start..$end", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showAutocompleteDialog() {
        val labels = arrayOf(
            "fun nuevaFuncion()",
            "val constante = ",
            "if (condicion) { }",
            "when (valor) { else -> }",
            "try { } catch (e: Exception) { }",
            "Log.d(\"HIAI\", \"\")"
        )
        val snippets = arrayOf(
            "fun nuevaFuncion() {\n    \n}\n",
            "val constante = ",
            "if (condicion) {\n    \n}\n",
            "when (valor) {\n    else -> Unit\n}\n",
            "try {\n    \n} catch (e: Exception) {\n    android.util.Log.e(\"HIAI\", \"Error\", e)\n}\n",
            "android.util.Log.d(\"HIAI\", \"\")\n"
        )
        AlertDialog.Builder(context)
            .setTitle("Autocompletar Kotlin")
            .setItems(labels) { _, which ->
                val inserted = snippets[which]
                createSnapshot("Auto: ${labels[which]}")
                if (!isRawEditOpen) {
                    setRawEditMode(true)
                }
                val pos = rawEditor.selectionStart.coerceIn(0, rawEditor.text?.length ?: 0)
                rawEditor.text?.insert(pos, inserted)
                rawEditor.requestFocus()
            }
            .show()
    }

    private fun showGoToLineDialog() {
        val maxLines = fullSource.split("\n").size.coerceAtLeast(1)
        val input = NoBarEditText(context).apply {
            hint = "Número de línea (1..$maxLines)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(textPrimary)
            setHintTextColor(textSecondary)
        }
        AlertDialog.Builder(context)
            .setTitle("Ir a línea")
            .setView(input)
            .setPositiveButton("Ir") { _, _ ->
                val lineNum = input.text?.toString()?.trim()?.toIntOrNull()
                if (lineNum != null) {
                    jumpToLine(lineNum.coerceIn(1, maxLines))
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showFindBlockDialog() {
        val input = NoBarEditText(context).apply {
            hint = "Texto o función a buscar..."
            setTextColor(textPrimary)
            setHintTextColor(textSecondary)
        }
        AlertDialog.Builder(context)
            .setTitle("Buscar en archivo")
            .setView(input)
            .setPositiveButton("Buscar") { _, _ ->
                val query = input.text?.toString()?.trim().orEmpty()
                if (query.isEmpty()) return@setPositiveButton
                val idx = fullSource.indexOf(query, ignoreCase = true)
                if (idx < 0) {
                    Toast.makeText(context, "Sin coincidencias para \"$query\"", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val lineNum = fullSource.substring(0, idx).count { it == '\n' } + 1
                if (!isRawEditOpen) {
                    setRawEditMode(true)
                }
                rawEditor.requestFocus()
                rawEditor.setSelection(idx, (idx + query.length).coerceAtMost(rawEditor.text?.length ?: 0))
                Toast.makeText(context, "Encontrado en línea $lineNum", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun selectFocusedBlock() {
        val blk = blocks.getOrNull(focusedBlockIndex) ?: run {
            Toast.makeText(context, "No hay bloque enfocado", Toast.LENGTH_SHORT).show()
            return
        }
        val startOffset = lineStartOffset(fullSource, blk.startLine)
        val endOffset = lineEndOffset(fullSource, blk.endLine)
        if (!isRawEditOpen) {
            setRawEditMode(true)
        }
        val maxLen = rawEditor.text?.length ?: 0
        rawEditor.requestFocus()
        rawEditor.setSelection(startOffset.coerceIn(0, maxLen), endOffset.coerceIn(0, maxLen))
        Toast.makeText(context, "Bloque ${blk.title} seleccionado (L${blk.startLine}..${blk.endLine})", Toast.LENGTH_SHORT).show()
    }

    private fun lineStartOffset(text: String, targetLine: Int): Int {
        if (targetLine <= 1) return 0
        var line = 1
        for (i in text.indices) {
            if (text[i] == '\n') {
                line++
                if (line == targetLine) return i + 1
            }
        }
        return text.length
    }

    private fun lineEndOffset(text: String, targetLine: Int): Int {
        var line = 1
        for (i in text.indices) {
            if (text[i] == '\n') {
                if (line == targetLine) return i
                line++
            }
        }
        return text.length
    }

    private fun renderVesselBlocks() {
        vesselContent.removeAllViews()
        if (blocks.isEmpty()) {
            val emptyTv = TextView(context).apply {
                text = "Abre un archivo para explorar sus bloques semánticos."
                setTextColor(textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            }
            vesselContent.addView(emptyTv)
            return
        }

        val visibleBlocks = if (viewMode == HiaiViewMode.SIMPLE) {
            listOfNotNull(blocks.getOrNull(focusedBlockIndex))
        } else {
            blocks
        }

        visibleBlocks.forEachIndexed { idx, block ->
            val realIndex = if (viewMode == HiaiViewMode.SIMPLE) focusedBlockIndex else idx
            val isFocused = realIndex == focusedBlockIndex

            val card = LinearLayout(context).apply {
                orientation = VERTICAL
                val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                lp.bottomMargin = dp(8)
                layoutParams = lp
                val bg = GradientDrawable().apply {
                    setColor(bgBlock)
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), if (isFocused) accentMint else borderBlock)
                }
                background = bg
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener {
                    focusedBlockIndex = realIndex
                    renderVesselBlocks()
                    refreshMetaLabel()
                }
            }

            val topRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val titleTv = TextView(context).apply {
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                val diagSuffix = if (block.diagnosticCount > 0) " · ⚠${block.diagnosticCount}" else ""
                text = if (viewMode == HiaiViewMode.TECHNICAL) {
                    "${block.title} (${block.kind}) L${block.startLine}-${block.endLine}$diagSuffix"
                } else {
                    "${block.title}$diagSuffix"
                }
                setTextColor(if (block.diagnosticCount > 0) accentWarn else textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
            }

            val btnCopy = Button(context).apply {
                text = "Copiar"
                textSize = 10f
                setTextColor(bgVessel)
                setBackgroundColor(accentMint)
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(8), dp(2), dp(8), dp(2))
                setOnClickListener { copyText(block.code, "Bloque ${block.title} copiado") }
            }

            val btnWrap = Button(context).apply {
                text = "Envolver"
                textSize = 10f
                setTextColor(textPrimary)
                setBackgroundColor(bgHeader)
                minWidth = 0
                minimumWidth = 0
                val lp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                lp.leftMargin = dp(4)
                layoutParams = lp
                setPadding(dp(8), dp(2), dp(8), dp(2))
                setOnClickListener { showWrapDialog(block) }
            }

            topRow.addView(titleTv)
            topRow.addView(btnCopy)
            if (viewMode == HiaiViewMode.TECHNICAL) {
                topRow.addView(btnWrap)
            }
            card.addView(topRow)

            val codeHScroll = NoBarHorizontalScrollView(context).apply {
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
// scrollbar disabled removed
                    setPadding(0, dp(6), 0, dp(2))
                setOnTouchListener { v, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
            }

            val codeTv = TextView(context).apply {
                text = HiaiAcodeHighlighter.renderNumberedSpannable(
                    code = block.code,
                    startLine = block.startLine,
                    highlightedLines = diagnosticLines
                )
                setTextColor(textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.MONOSPACE
                setHorizontallyScrolling(true)
                setTextIsSelectable(true)
            }
            codeHScroll.addView(codeTv)
            card.addView(codeHScroll)
            vesselContent.addView(card)
        }
    }

    private fun showWrapDialog(block: HiaiCodeBlock) {
        val options = arrayOf("Envolver en try/catch", "Agregar log de diagnóstico", "Aplicar parche IA")
        AlertDialog.Builder(context)
            .setTitle("Utensilios · ${block.title}")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> replaceBlockCode(block, wrapTryCatch(block.code), "try/catch")
                    1 -> replaceBlockCode(block, wrapDebugLog(block), "log")
                    2 -> showBlockAiPatchDialog(block)
                }
            }
            .show()
    }

    private fun showBlockAiPatchDialog(block: HiaiCodeBlock) {
        val provider = aiPatchProvider
        if (provider == null) {
            Toast.makeText(context, "Conecta un proveedor IA para parches por bloque", Toast.LENGTH_SHORT).show()
            return
        }
        val input = NoBarEditText(context).apply {
            hint = "Ej. Maneja null safety o corrige el error en ${block.title}"
            setTextColor(textPrimary)
            setHintTextColor(textSecondary)
        }
        AlertDialog.Builder(context)
            .setTitle("Parche IA · ${block.title}")
            .setView(input)
            .setPositiveButton("Solicitar") { _, _ ->
                val instruction = input.text?.toString()?.trim().orEmpty()
                if (instruction.isEmpty()) return@setPositiveButton
                provider.requestBlockPatch(block, instruction, diagnosticSummary) { result ->
                    post {
                        result.onSuccess { patch ->
                            showPatchPreviewDialog(patch)
                        }.onFailure { err ->
                            Toast.makeText(context, "Error IA: ${err.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showPatchPreviewDialog(patch: HiaiBlockPatch) {
        AlertDialog.Builder(context)
            .setTitle("Vista previa · ${patch.targetBlock.title}")
            .setMessage("${patch.rationale}\n\n${patch.proposedCode}")
            .setPositiveButton("Aplicar parche") { _, _ ->
                replaceBlockCode(patch.targetBlock, patch.proposedCode, "Parche IA")
            }
            .setNegativeButton("Descartar", null)
            .show()
    }

    private fun replaceBlockCode(block: HiaiCodeBlock, newBlockCode: String, reason: String) {
        val lines = fullSource.lines()
        val startIdx = (block.startLine - 1).coerceIn(0, lines.size)
        val endIdx = block.endLine.coerceIn(startIdx, lines.size)
        createSnapshot(reason)

        val prefix = if (startIdx > 0) lines.subList(0, startIdx).joinToString("\n") + "\n" else ""
        val suffix = if (endIdx < lines.size) "\n" + lines.subList(endIdx, lines.size).joinToString("\n") else ""
        val updated = prefix + newBlockCode + suffix
        applyFullSourceInternal(updated, reason)
    }

    private fun applyFullSourceInternal(updated: String, reason: String) {
        fullSource = updated
        suppressTextCallback = true
        rawEditor.setText(updated)
        suppressTextCallback = false
        syncRawEditorVisuals()
        reparseBlocks(keepIndex = focusedBlockIndex)
        renderVesselBlocks()
        refreshMetaLabel()
        onSourceChanged?.invoke(updated, rawEditor.selectionStart.coerceAtLeast(0))
        Toast.makeText(context, "Actualizado: $reason", Toast.LENGTH_SHORT).show()
    }

    private fun wrapTryCatch(code: String): String =
        "try {\n$code\n} catch (e: Exception) {\n    android.util.Log.e(\"HIAI\", \"Error en bloque\", e)\n}"

    private fun wrapDebugLog(block: HiaiCodeBlock): String =
        "android.util.Log.d(\"HIAI\", \"Entrando a ${block.title}\")\n${block.code}"

    private fun copyText(text: String, toastMsg: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("HIAI", text))
        Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
    }

    private fun disableScrollBarsSafely(view: View) {
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
        view.isScrollContainer = false
    }
    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
}

internal object HiaiAcodeHighlighter {
    private val KEYWORD_REGEX = Regex("\\b(fun|val|var|class|object|interface|enum|sealed|data|private|public|internal|override|suspend|if|else|when|for|while|return|import|package|try|catch|finally|null|true|false)\\b")
    private val STRING_REGEX = Regex("\"([^\"\\\\]|\\\\.)*\"")
    private val COMMENT_REGEX = Regex("//[^\\n]*")
    private val NUMBER_REGEX = Regex("\\b\\d+(\\.\\d+)?[fFL]?\\b")

    private val kwColor = Color.parseColor("#56F2C2")
    private val strColor = Color.parseColor("#FFD166")
    private val commentColor = Color.parseColor("#8FA8A0")
    private val numColor = Color.parseColor("#FF9F43")
    private val gutterColor = Color.parseColor("#7FE3C3")
    private val diagColor = Color.parseColor("#FF6B6B")
    private val diagBgColor = Color.parseColor("#3B1E24")

    fun highlightEditable(editable: Editable) {
        val text = editable.toString()
        for (span in editable.getSpans(0, editable.length, ForegroundColorSpan::class.java)) {
            editable.removeSpan(span)
        }
        fun applyRegex(regex: Regex, color: Int) {
            for (m in regex.findAll(text)) {
                val start = m.range.first.coerceAtLeast(0)
                val end = (m.range.last + 1).coerceAtMost(editable.length)
                if (start < end) {
                    editable.setSpan(
                        ForegroundColorSpan(color),
                        start,
                        end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }
        }
        applyRegex(COMMENT_REGEX, commentColor)
        applyRegex(STRING_REGEX, strColor)
        applyRegex(KEYWORD_REGEX, kwColor)
        applyRegex(NUMBER_REGEX, numColor)
    }

    fun renderNumberedSpannable(
        code: String,
        startLine: Int = 1,
        highlightedLines: Set<Int> = emptySet()
    ): SpannableStringBuilder {
        val lines = code.split("\n")
        val safeStart = startLine.coerceAtLeast(1)
        val width = (safeStart + lines.size - 1).toString().length.coerceAtLeast(2)
        val sb = SpannableStringBuilder()

        lines.forEachIndexed { idx, line ->
            val lineNum = safeStart + idx
            val isDiag = lineNum in highlightedLines
            val prefix = "${lineNum.toString().padStart(width, ' ')} │ "
            val lineStart = sb.length
            sb.append(prefix)
            val gutterEnd = sb.length
            sb.setSpan(
                ForegroundColorSpan(if (isDiag) diagColor else gutterColor),
                lineStart,
                gutterEnd,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )

            val codeStart = sb.length
            sb.append(line)
            val lineEnd = sb.length

            if (isDiag) {
                sb.setSpan(
                    BackgroundColorSpan(diagBgColor),
                    lineStart,
                    lineEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }

            fun applyToLine(regex: Regex, color: Int) {
                for (m in regex.findAll(line)) {
                    val s = codeStart + m.range.first
                    val e = codeStart + m.range.last + 1
                    if (s in 0 until e && e <= sb.length) {
                        sb.setSpan(
                            ForegroundColorSpan(color),
                            s,
                            e,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    }
                }
            }

            applyToLine(COMMENT_REGEX, commentColor)
            applyToLine(STRING_REGEX, strColor)
            applyToLine(KEYWORD_REGEX, kwColor)
            applyToLine(NUMBER_REGEX, numColor)

            if (idx < lines.lastIndex) {
                sb.append("\n")
            }
        }
        return sb
    }

    private var hiaiHorizontalBar: android.widget.SeekBar? = null
    private var syncingHorizontalScroll = false

    private fun applySharedBaselineAndHorizontalBar(
        gutterView: android.widget.TextView?,
        editor: android.widget.EditText?,
        hostContainer: android.view.ViewGroup?
    ) {
        if (editor == null) return
        val mono = android.graphics.Typeface.MONOSPACE
        editor.typeface = mono
        editor.includeFontPadding = false
        editor.setHorizontallyScrolling(true)
        editor.isHorizontalScrollBarEnabled = true
        editor.setLineSpacing(0f, 1.0f)

        val sharedSize = editor.textSize
        gutterView?.let { tv ->
            tv.typeface = mono
            tv.includeFontPadding = false
            tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, sharedSize)
            tv.setLineSpacing(0f, 1.0f)
            tv.gravity = android.view.Gravity.TOP or android.view.Gravity.END
            tv.setPadding(
                tv.paddingLeft,
                editor.compoundPaddingTop,
                tv.paddingRight,
                editor.compoundPaddingBottom
            )
        }

        val hScroll = editor.parent as? android.widget.HorizontalScrollView
        if (hScroll != null) {
            hScroll.isHorizontalScrollBarEnabled = true
            hScroll.isFillViewport = false
            hScroll.setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN,
                    android.view.MotionEvent.ACTION_MOVE ->
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                }
                false
            }
        }

        val barHost = hostContainer ?: (hScroll?.parent as? android.view.ViewGroup) ?: return
        if (barHost is android.widget.HorizontalScrollView) return

        val existingBar = barHost.findViewWithTag<android.widget.SeekBar>("hiai_hscroll_bar")
        val bar = existingBar ?: android.widget.SeekBar(barHost.context).apply {
            tag = "hiai_hscroll_bar"
            max = 1000
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#00FF9D"))
            thumbTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#A7F3D0"))
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser || syncingHorizontalScroll || hScroll == null) return
                    val maxRange = (editor.width - hScroll.width).coerceAtLeast(0)
                    val targetX = ((maxRange * progress) / 1000f).toInt()
                    syncingHorizontalScroll = true
                    hScroll.scrollTo(targetX, 0)
                    syncingHorizontalScroll = false
                }
                override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {
                    hScroll?.parent?.requestDisallowInterceptTouchEvent(true)
                }
                override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
            })
        }

        if (existingBar == null) {
            val barH = (28 * barHost.context.resources.displayMetrics.density).toInt()
            bar.minimumHeight = barH
            bar.setBackgroundColor(android.graphics.Color.parseColor("#E60D1B18"))
            bar.elevation = 24f
            val lp = when (barHost) {
                is android.widget.FrameLayout -> android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    barH,
                    android.view.Gravity.BOTTOM
                )
                is android.widget.LinearLayout -> android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    barH
                )
                is android.widget.RelativeLayout -> android.widget.RelativeLayout.LayoutParams(
                    android.widget.RelativeLayout.LayoutParams.MATCH_PARENT,
                    barH
                ).apply { addRule(android.widget.RelativeLayout.ALIGN_PARENT_BOTTOM) }
                else -> android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    barH
                )
            }
            barHost.addView(bar, lp)
            bar.bringToFront()
        }
        hiaiHorizontalBar = bar

        if (hScroll != null) {
            hScroll.setOnScrollChangeListener { _, scrollX, _, _, _ ->
                if (syncingHorizontalScroll) return@setOnScrollChangeListener
                val maxRange = (editor.width - hScroll.width).coerceAtLeast(1)
                syncingHorizontalScroll = true
                bar.progress = ((scrollX.coerceAtLeast(0) * 1000f) / maxRange).toInt().coerceIn(0, 1000)
                syncingHorizontalScroll = false
            }
        }
    }

}
