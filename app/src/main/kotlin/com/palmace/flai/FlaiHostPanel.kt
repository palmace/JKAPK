package com.palmace.flai

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

interface FlaiExportCallbacks {
    fun onExportTreePng()
    fun onExportFlowPng()
}

class FlaiHostPanel @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {
    var exportCallbacks: FlaiExportCallbacks? = null
    var onTreeRequested: (() -> Unit)? = null
    var onLineJumpRequested: ((Int) -> Unit)? = null


    val canvasView = FlaiDrawerCanvasView(context)
    private val tvStatus = TextView(context)
    var onCloseRequested: (() -> Unit)? = null

    init {
        orientation = VERTICAL
        isClickable = true
        isFocusable = true
        setBackgroundColor(Color.parseColor("#0D241E"))
        setPadding(0, dp(28), 0, 0)

        val topBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#14362D"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }

        tvStatus.text = "FLAI"
        tvStatus.setTextColor(Color.parseColor("#ECF6F2"))
        tvStatus.textSize = 12f
        topBar.addView(tvStatus, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        fun makeBtn(label: String, onClick: () -> Unit): Button = Button(context).apply {
            text = label
            textSize = 11f
            setTextColor(Color.parseColor("#ECF6F2"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1F5243"))
                cornerRadius = dp(8).toFloat()
            }
            val padH = dp(7)
            val padV = dp(4)
            setPadding(padH, padV, padH, padV)
            minimumWidth = 0
            minWidth = 0
            minimumHeight = 0
            minHeight = 0
            val lp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            lp.marginStart = dp(4)
            layoutParams = lp
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) }
            setOnClickListener { onClick() }
        }

        topBar.addView(makeBtn("Flujo") { canvasView.mode = FlaiDrawerCanvasView.Mode.FLOWCHART })
        topBar.addView(makeBtn("Árbol") { canvasView.mode = FlaiDrawerCanvasView.Mode.FILE_TREE; onTreeRequested?.invoke(); canvasView.invalidate(); invalidate() })
        topBar.addView(makeBtn("PNG Árbol") {
            exportCallbacks?.onExportTreePng()
        })
        topBar.addView(makeBtn("PNG Flujo") {
            exportCallbacks?.onExportFlowPng()
        })
        topBar.addView(makeBtn("IA") { canvasView.requestAiFill() })
        topBar.addView(makeBtn("Limpiar") {
            canvasView.clearCanvas()
            tvStatus.text = "FLAI · vacío"
        })
        topBar.addView(makeBtn("✕") {
            onCloseRequested?.invoke() ?: run { visibility = View.GONE }
        })

        val topScroll = android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            setBackgroundColor(Color.parseColor("#14362D"))
            addView(topBar, android.widget.FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        addView(topScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val body = FrameLayout(context)
        body.addView(
            canvasView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun setBridge(bridge: FlaiBridge?) {
        canvasView.bridge = bridge
    }

    fun analyzeAndRender(source: String, filePath: String = "", lineRange: IntRange? = null) {
        val graph = FlaiAnalyzer.analyzeSource(source, filePath, lineRange)
        canvasView.setGraph(graph)
        val balanceTag = if (graph.braceBalanced) "OK" else "llaves!"
        tvStatus.text = "FLAI · ${graph.nodes.size}n · $balanceTag"
    }

    fun setBlueprints(items: List<FlaiFileBlueprint>) {
        canvasView.setFileBlueprints(items)
    }
    fun refreshTreeView() { canvasView.mode = FlaiDrawerCanvasView.Mode.FILE_TREE; canvasView.invalidate(); invalidate() }

    fun highlightLine(lineNumber: Int) {
        canvasView.highlightLine(lineNumber)
        onLineJumpRequested?.invoke(lineNumber)
    }

    fun toggleVisibility() {
        visibility = if (visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    fun resetXrayAlpha() {
        animate().cancel()
        alpha = 1f
    }
}
