package com.palmace.flai

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

class FlaiDrawerCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Mode { FLOWCHART, FILE_TREE }

    var bridge: FlaiBridge? = null
    var onInspectStateChanged: ((inspectingNode: Boolean) -> Unit)? = null

    var symbolTreeNodes: List<FlaiIndentNode> = emptyList()
    private val symbolHitRects = mutableListOf<Pair<android.graphics.RectF, FlaiIndentNode>>()
    var onSymbolNodeSelected: ((FlaiIndentNode) -> Unit)? = null

    var mode: Mode = Mode.FLOWCHART
        set(value) {
            field = value
            invalidate()
        }

    private var graph: FlaiGraph? = null
    private var blueprints: List<FlaiFileBlueprint> = emptyList()
    private var activeNodeId: String? = null
    private var activeLine: Int = -1

    private var panX = 0f
    private var panY = 0f
    private var scale = 1f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var downX = 0f
    private var downY = 0f
    private var isPanning = false
    private var longPressTriggered = false
    private var touchedNode: FlaiNode? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val longPressRunnable = Runnable {
        if (!isPanning && mode == Mode.FLOWCHART) {
            val hit = touchedNode ?: hitTestNode(downX, downY)
            if (hit != null) {
                longPressTriggered = true
                activeNodeId = hit.id
                activeLine = hit.startLine
                invalidate()
                onInspectStateChanged?.invoke(false)
                bridge?.onNodeLongPress(hit)
                bridge?.onActiveLineChanged(hit.startLine)
            }
        }
    }

    private val nodeRects = mutableListOf<Pair<RectF, FlaiNode>>()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 11, 30, 25)
    }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 75, 138, 119)
        strokeWidth = 3f
        style = Paint.Style.STROKE
    }
    private val loopEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(225, 57, 255, 182)
        strokeWidth = 2.5f
        style = Paint.Style.STROKE
    }
    private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 20, 54, 45)
        style = Paint.Style.FILL
    }
    private val activeNodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(242, 46, 138, 110)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 127, 209, 185)
        strokeWidth = 2.5f
        style = Paint.Style.STROKE
    }
    private val highlightBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#39FFB6")
        strokeWidth = 4.5f
        style = Paint.Style.STROKE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#ECF6F2")
        textSize = 30f
    }
    private val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B8D6CB")
        textSize = 24f
    }

    fun setGraph(newGraph: FlaiGraph) {
        graph = newGraph
        invalidate()
    }

    fun setSymbolTree(nodes: List<FlaiIndentNode>) {
        symbolTreeNodes = nodes
        panX = 0f
        panY = 0f
        invalidate()
    }

    fun setFileBlueprints(items: List<FlaiFileBlueprint>) {
        val noiseSegments = listOf("/build/", "/.gradle/", "/generated/", "/intermediates/", "/outputs/", "/tmp/", "/.git/")
        blueprints = items.filter { bp ->
            val norm = "/" + bp.relativePath.replace('\\', '/').trimStart('/')
            noiseSegments.none { seg -> norm.contains(seg, ignoreCase = true) }
        }
        panX = 0f
        panY = 0f
        invalidate()
    }

    fun clearCanvas() {
        graph = null
        activeNodeId = null
        invalidate()
    }

    fun highlightNodeById(nodeId: String?) {
        activeNodeId = nodeId
        invalidate()
    }

    fun highlightLine(lineNumber: Int) {
        activeLine = lineNumber
        val matched = graph?.nodes
            ?.filter { lineNumber in it.startLine..it.endLine }
            ?.minByOrNull { (it.endLine - it.startLine).coerceAtLeast(0) }
        activeNodeId = matched?.id
        invalidate()
    }

    fun clearActiveHighlight() {
        activeNodeId = null
        activeLine = -1
        invalidate()
    }

    fun requestAiFill() {
        val current = graph ?: return
        bridge?.onRequestAiFill(current)
    }

    private fun hitTestNode(viewX: Float, viewY: Float): FlaiNode? {
        val localX = (viewX - (panX + 44f)) / scale
        val localY = (viewY - (panY + 36f)) / scale
        return nodeRects.lastOrNull { (rect, _) -> rect.contains(localX, localY) }?.second
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        nodeRects.clear()

        canvas.save()
        canvas.translate(panX + 44f, panY + 36f)
        canvas.scale(scale, scale)
                if (mode == Mode.FILE_TREE) {
            drawFileTree(canvas)
        } else {
            drawFlowchart(canvas)
        }

        canvas.restore()
    }

    private fun drawFlowchart(canvas: Canvas) {
        val g = graph
        if (g == null || g.nodes.isEmpty()) {
            canvas.drawText("Canvas FLAI vacío · Analiza un bloque o dibuja", 16f, 60f, metaPaint)
            return
        }

        val nodeW = (width - 156f).coerceAtLeast(220f)
        val nodeH = 86f
        val gapY = 46f
        val positions = LinkedHashMap<String, RectF>()

        g.nodes.forEachIndexed { index, node ->
            val indent = when (node.kind) {
                FlaiNodeKind.BRANCH -> 16f
                FlaiNodeKind.LOOP -> 24f
                else -> 0f
            }
            val top = index * (nodeH + gapY)
            val rect = RectF(indent, top, (indent + nodeW - 24f).coerceAtLeast(200f), top + nodeH)
            positions[node.id] = rect
            nodeRects += rect to node
        }

        for (edge in g.edges) {
            val from = positions[edge.fromId] ?: continue
            val to = positions[edge.toId] ?: continue
            if (edge.fromId == edge.toId) {
                val loopPath = Path().apply {
                    moveTo(from.right, from.centerY())
                    lineTo(from.right + 22f, from.centerY())
                    lineTo(from.right + 22f, from.top + 14f)
                    lineTo(from.right, from.top + 14f)
                }
                canvas.drawPath(loopPath, loopEdgePaint)
            } else {
                canvas.drawLine(from.centerX(), from.bottom, to.centerX(), to.top, edgePaint)
            }
        }

        for (node in g.nodes) {
            val rect = positions[node.id] ?: continue
            val isHighlighted = node.id == activeNodeId
            canvas.drawRoundRect(rect, 18f, 18f, if (isHighlighted) activeNodePaint else nodePaint)
            canvas.drawRoundRect(rect, 18f, 18f, if (isHighlighted) highlightBorderPaint else borderPaint)
            canvas.drawText(node.label, rect.left + 20f, rect.top + 36f, textPaint)
            val rangeLabel = if (node.endLine > node.startLine) "L${node.startLine}..${node.endLine}" else "L${node.startLine}"
            canvas.drawText(
                "${node.kind.name} · $rangeLabel",
                rect.left + 20f,
                rect.top + 69f,
                metaPaint
            )
        }
    }

    private fun drawFileTree(canvas: Canvas) {
        symbolHitRects.clear()
        val nodes = symbolTreeNodes
        val density = resources.displayMetrics.density
        val padX = 14f * density
        val indentStep = 16f * density
        val rowH = 38f * density
        val gapY = 6f * density

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#081311") }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#A7F3D0")
            textSize = 13f * density
            isFakeBoldText = true
        }
        canvas.drawText("ÁRBOL DE SÍMBOLOS / BLOQUES (toca para ir)", padX, 22f * density, headerPaint)

        if (nodes.isEmpty()) {
            if (blueprints.isEmpty()) {
                val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#9CA3AF")
                    textSize = 12f * density
                }
                canvas.drawText("Sin bloques detectados en el archivo actual.", padX, 48f * density, emptyPaint)
                return
            }
            val cardP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#112622") }
            val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#00FF9D"); style = Paint.Style.STROKE; strokeWidth = 1.4f * density
            }
            val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E5E7EB"); textSize = 12f * density }
            val subP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#34D399"); textSize = 10.5f * density }
            val w = (width - padX * 2f - 44f * density).coerceAtLeast(240f * density)
            blueprints.take(80).forEachIndexed { idx, bp ->
                val depth = bp.relativePath.count { it == '/' }.coerceAtMost(5)
                val left = padX + depth * indentStep
                val top = 36f * density + idx * (rowH + gapY)
                val rect = android.graphics.RectF(left, top, (left + w - depth * indentStep).coerceAtLeast(left + 120f * density), top + rowH)
                canvas.drawRoundRect(rect, 8f * density, 8f * density, cardP)
                canvas.drawRoundRect(rect, 8f * density, 8f * density, strokeP)
                canvas.drawText(bp.relativePath, left + 10f * density, top + 16f * density, txtP)
                canvas.drawText(bp.summary, left + 10f * density, top + 31f * density, subP)
            }
            return
        }

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#112622") }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00FF9D")
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#ECFDF5")
            textSize = 12f * density
            isFakeBoldText = true
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6EE7B7")
            textSize = 10f * density
        }

        var y = 34f * density + panY
        nodes.forEach { node ->
            val left = padX + node.indentLevel.coerceAtMost(6) * indentStep + panX
            val right = (width.toFloat() - padX).coerceAtLeast(left + 140f * density)
            val rect = android.graphics.RectF(left, y, right, y + rowH)
            symbolHitRects.add(rect to node)

            if (rect.bottom >= 0f && rect.top <= height.toFloat()) {
                canvas.drawRoundRect(rect, 8f * density, 8f * density, cardPaint)
                canvas.drawRoundRect(rect, 8f * density, 8f * density, strokePaint)
                canvas.drawText(node.name.take(36), left + 10f * density, y + 16f * density, titlePaint)
                canvas.drawText("${node.kind} · ${node.rangeLabel}", left + 10f * density, y + 31f * density, subPaint)
            }
            y += rowH + gapY
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastTouchX = event.x
                lastTouchY = event.y
                isPanning = false
                longPressTriggered = false
                touchedNode = if (mode == Mode.FLOWCHART) hitTestNode(event.x, event.y) else null
                if (touchedNode != null) {
                    activeNodeId = touchedNode?.id
                    invalidate()
                    onInspectStateChanged?.invoke(true)
                    mainHandler.removeCallbacks(longPressRunnable)
                    mainHandler.postDelayed(longPressRunnable, 460L)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastTouchX
                val dy = event.y - lastTouchY
                if (abs(event.x - downX) > 14f || abs(event.y - downY) > 14f) {
                    isPanning = true
                    mainHandler.removeCallbacks(longPressRunnable)
                    onInspectStateChanged?.invoke(false)
                }
                panX += dx
                panY += dy
                lastTouchX = event.x
                lastTouchY = event.y
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                mainHandler.removeCallbacks(longPressRunnable)
                if (mode == Mode.FILE_TREE) {
                    val sym = symbolHitRects.firstOrNull { it.first.contains(event.x, event.y) }?.second
                    if (sym != null) {
                        onSymbolNodeSelected?.invoke(sym)
                        return true
                    }
                }
                val hit = touchedNode ?: if (mode == Mode.FLOWCHART) hitTestNode(event.x, event.y) else null
                touchedNode = null
                if (!longPressTriggered && !isPanning && event.actionMasked == MotionEvent.ACTION_UP && hit != null) {
                    activeNodeId = hit.id
                    activeLine = hit.startLine
                    invalidate()
                    bridge?.onNodeSelected(hit)
                    bridge?.onActiveLineChanged(hit.startLine)
                    mainHandler.postDelayed({ onInspectStateChanged?.invoke(false) }, 1100L)
                } else if (!longPressTriggered) {
                    onInspectStateChanged?.invoke(false)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        mainHandler.removeCallbacks(longPressRunnable)
        super.onDetachedFromWindow()
    }
}
