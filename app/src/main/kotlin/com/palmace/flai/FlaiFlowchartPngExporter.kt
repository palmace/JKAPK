package com.palmace.flai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Environment
import java.io.File
import java.io.FileOutputStream

object FlaiFlowchartPngExporter {

    private fun loadLogoBadge(targetSizePx: Int): Bitmap? {
        val candidates = listOf(
            "/data/data/com.termux/files/home/logo.png",
            "/sdcard/Download/JKAPK/logo.png",
            "/sdcard/download/JKAPK/logo.png",
            "/sdcard/Download/jkapk/logo.png"
        )
        val file = candidates.map(::File).firstOrNull { it.exists() && it.canRead() } ?: return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > targetSizePx * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            val scaled = Bitmap.createScaledBitmap(raw, targetSizePx, targetSizePx, true)
            if (scaled !== raw) raw.recycle()
            scaled
        }.getOrNull()
    }

    fun exportFromSource(
        context: Context,
        title: String,
        source: String,
        maxNodes: Int = 160,
        prefix: String = "flow"
    ): Result<File> = runCatching {
        val nodes = FlaiIndentAnalyzer.analyze(source).take(maxNodes)
        require(nodes.isNotEmpty()) { "No se detectaron bloques para exportar" }

        val width = 1440
        val marginX = 48f
        val marginTop = 136f
        val indentStep = 42f
        val boxHeight = 84f
        val gapY = 28f
        val height = (marginTop + nodes.size * (boxHeight + gapY) + 96f).toInt().coerceAtLeast(480)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.parseColor("#081311"))

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#A7F3D0")
            textSize = 36f
            isFakeBoldText = true
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6EE7B7")
            textSize = 24f
        }
        val boxFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#112622")
            style = Paint.Style.FILL
        }
        val boxStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00FF9D")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#34D399")
            strokeWidth = 3f
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#ECFDF5")
            textSize = 26f
            isFakeBoldText = true
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9CA3AF")
            textSize = 22f
        }

        canvas.drawText("FLAI · $title", marginX, 58f, titlePaint)
        canvas.drawText("Nodos: ${nodes.size} · Jerarquía por indentación (Ln..n+m)", marginX, 96f, subtitlePaint)

        loadLogoBadge(84)?.let { logo ->
            val dst = Rect(
                (width - marginX - 84f).toInt(),
                24,
                (width - marginX).toInt(),
                108
            )
            canvas.drawBitmap(logo, null, dst, Paint(Paint.ANTI_ALIAS_FLAG))
            logo.recycle()
        }

        val boundsById = HashMap<String, RectF>(nodes.size)

        nodes.forEachIndexed { index, node ->
            val left = (marginX + node.indentLevel.coerceAtMost(8) * indentStep)
                .coerceAtMost(width - marginX - 420f)
            val top = marginTop + index * (boxHeight + gapY)
            val right = width - marginX
            val bottom = top + boxHeight

            val rect = RectF(left, top, right, bottom)
            boundsById[node.id] = rect

            node.parentId?.let { pid ->
                boundsById[pid]?.let { parentRect ->
                    val startX = parentRect.left + 24f
                    val startY = parentRect.bottom
                    val endX = rect.left
                    val endY = rect.centerY()
                    canvas.drawLine(startX, startY, startX, endY, linePaint)
                    canvas.drawLine(startX, endY, endX, endY, linePaint)
                }
            }

            canvas.drawRoundRect(rect, 16f, 16f, boxFill)
            canvas.drawRoundRect(rect, 16f, 16f, boxStroke)

            val shortName = node.name.take(44)
            canvas.drawText(shortName, rect.left + 20f, rect.top + 36f, labelPaint)
            canvas.drawText(
                "${node.kind} · ${node.rangeLabel} (+${node.spanLines}L) · d${node.indentLevel}",
                rect.left + 20f,
                rect.top + 68f,
                metaPaint
            )
        }

        val publicDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "jkapk-exports"
        )
        val outDir = if (publicDir.exists() || runCatching { publicDir.mkdirs() }.getOrDefault(false)) {
            publicDir
        } else {
            File(context.cacheDir, "flai-exports").apply { mkdirs() }
        }

        val safeTitle = title.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val pfx = prefix.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "flow" }
        val outFile = File(outDir, "flai_${pfx}_${safeTitle}_${System.currentTimeMillis()}.png")
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
            fos.flush()
        }
        bitmap.recycle()
        outFile
    }

    fun exportFormalFlowchart(
        context: Context,
        title: String,
        source: String,
        maxSteps: Int = 34
    ): Result<File> = runCatching {
        data class Step(val kind: String, val line: Int, val text: String)

        fun wrap2(text: String, maxChars: Int = 36): List<String> {
            val clean = text.replace(Regex("\\s+"), " ").trim()
            if (clean.length <= maxChars) return listOf(clean)
            val cut = clean.lastIndexOf(' ', maxChars).let { if (it < 12) maxChars else it }
            val l1 = clean.substring(0, cut).trim()
            val rest = clean.substring(cut).trim()
            val l2 = if (rest.length > maxChars) rest.substring(0, maxChars - 1) + "…" else rest
            return listOf(l1, l2)
        }

        val steps = mutableListOf<Step>()
        steps += Step("START", 0, "Inicio · $title")
        source.lines().forEachIndexed { idx, raw ->
            if (steps.size >= maxSteps - 1) return@forEachIndexed
            val t = raw.trim()
            if (t.isEmpty() || t.startsWith("//") || t.startsWith("/*") || t.startsWith("*") ||
                t.startsWith("import ") || t.startsWith("package ")
            ) return@forEachIndexed

            val ln = idx + 1
            when {
                t.startsWith("data class ") || t.startsWith("class ") || t.startsWith("object ") ->
                    steps += Step("HEADER", ln, t.substringBefore("{").trim())
                t.startsWith("fun ") ->
                    steps += Step("HEADER", ln, "FUN " + t.removePrefix("fun ").substringBefore("{").trim())
                t.startsWith("if ") || t.startsWith("if(") || t.startsWith("when ") || t.startsWith("when(") ->
                    steps += Step("DECISION", ln, t.substringBefore("{").trim())
                t.startsWith("for ") || t.startsWith("for(") || t.startsWith("while ") || t.startsWith("while(") ->
                    steps += Step("LOOP", ln, t.substringBefore("{").trim())
                t.startsWith("return") ->
                    steps += Step("RETURN", ln, t)
                t.startsWith("continue") || t.startsWith("break") ->
                    steps += Step("JUMP", ln, t)
            }
        }
        steps += Step("END", -1, "Fin")

        val width = 1200
        val cx = width / 2f + 24f
        val rowH = 152f
        val startY = 144f
        val height = (startY + steps.size * rowH + 96f).toInt().coerceAtLeast(640)

        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val cnv = Canvas(bmp)
        cnv.drawColor(Color.parseColor("#071311"))

        val titleP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#5EEAD4"); textSize = 33f; isFakeBoldText = true }
        val subP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#94A3B8"); textSize = 19f }
        val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F1F5F9"); textSize = 20f; textAlign = Paint.Align.CENTER }
        val badgeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#5EEAD4"); textSize = 17f; isFakeBoldText = true }
        val labelV = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#34D399"); textSize = 17f; isFakeBoldText = true }
        val labelF = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FBBF24"); textSize = 17f; isFakeBoldText = true }
        val fillProc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.parseColor("#0F2923") }
        val strokeProc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = Color.parseColor("#34D399") }
        val fillHdr = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.parseColor("#112233") }
        val strokeHdr = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f; color = Color.parseColor("#38BDF8") }
        val fillDec = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.parseColor("#2A210B") }
        val strokeDec = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = Color.parseColor("#FBBF24") }
        val fillRet = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.parseColor("#24152E") }
        val strokeRet = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = Color.parseColor("#C084FC") }
        val arrowP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.6f; color = Color.parseColor("#94A3B8") }
        val falseP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.1f; color = Color.parseColor("#D97706") }
        val loopArrowP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f; color = Color.parseColor("#22D3EE") }

        cnv.drawText("FLOWCHART FORMAL · $title", 64f, 66f, titleP)
        cnv.drawText("${steps.size} nodos · V/F en decisiones · bucles en cian", 64f, 100f, subP)

        val bottoms = mutableListOf<Float>()
        steps.forEachIndexed { i, st ->
            val top = startY + i * rowH
            val boxH = if (st.kind == "DECISION") 104f else 84f
            val midY = top + boxH / 2f
            val bottom = top + boxH
            bottoms += bottom

            if (i > 0) {
                val py = bottoms[i - 1]
                cnv.drawLine(cx, py, cx, top, arrowP)
                cnv.drawLine(cx, top, cx - 9f, top - 13f, arrowP)
                cnv.drawLine(cx, top, cx + 9f, top - 13f, arrowP)
                if (steps[i - 1].kind == "DECISION") {
                    cnv.drawText("V", cx + 14f, py + 24f, labelV)
                }
            }

            when (st.kind) {
                "START", "END" -> {
                    val r = RectF(cx - 210f, top, cx + 210f, bottom)
                    cnv.drawRoundRect(r, 42f, 42f, fillProc); cnv.drawRoundRect(r, 42f, 42f, strokeProc)
                }
                "HEADER" -> {
                    val r = RectF(cx - 400f, top + 4f, cx + 400f, bottom - 4f)
                    cnv.drawRoundRect(r, 12f, 12f, fillHdr); cnv.drawRoundRect(r, 12f, 12f, strokeHdr)
                }
                "DECISION" -> {
                    val pth = android.graphics.Path().apply {
                        moveTo(cx, top); lineTo(cx + 300f, midY); lineTo(cx, bottom); lineTo(cx - 300f, midY); close()
                    }
                    cnv.drawPath(pth, fillDec); cnv.drawPath(pth, strokeDec)
                    cnv.drawText("F", cx + 314f, midY - 8f, labelF)
                    val bypass = android.graphics.Path().apply {
                        moveTo(cx + 300f, midY); lineTo(width - 92f, midY); lineTo(width - 92f, bottom + 26f); lineTo(cx + 14f, bottom + 26f)
                    }
                    cnv.drawPath(bypass, falseP)
                }
                "RETURN" -> {
                    val r = RectF(cx - 270f, top, cx + 270f, bottom)
                    cnv.drawRoundRect(r, 28f, 28f, fillRet); cnv.drawRoundRect(r, 28f, 28f, strokeRet)
                }
                "LOOP" -> {
                    val r = RectF(cx - 330f, top, cx + 330f, bottom)
                    cnv.drawRect(r, fillProc); cnv.drawRect(r, strokeProc)
                    val backX = width - 48f
                    val loopP = android.graphics.Path().apply {
                        moveTo(cx + 330f, midY); lineTo(backX, midY); lineTo(backX, top - 16f); lineTo(cx + 22f, top - 16f)
                    }
                    cnv.drawPath(loopP, loopArrowP)
                    cnv.drawLine(cx + 22f, top - 16f, cx + 36f, top - 24f, loopArrowP)
                    cnv.drawLine(cx + 22f, top - 16f, cx + 36f, top - 8f, loopArrowP)
                }
                else -> {
                    val r = RectF(cx - 320f, top, cx + 320f, bottom)
                    cnv.drawRect(r, fillProc); cnv.drawRect(r, strokeProc)
                }
            }

            if (st.line > 0) cnv.drawText("L${st.line}", 64f, midY + 6f, badgeP)
            val lines = wrap2(st.text, if (st.kind == "DECISION") 32 else 42)
            if (lines.size == 1) {
                cnv.drawText(lines[0], cx, midY + 7f, txtP)
            } else {
                cnv.drawText(lines[0], cx, midY - 6f, txtP)
                cnv.drawText(lines[1], cx, midY + 20f, txtP)
            }
        }

        val outDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "jkapk-exports").apply { mkdirs() }
        val safeTitle = title.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val outFile = File(outDir, "flai_flowchart_${safeTitle}_${System.currentTimeMillis()}.png")
        FileOutputStream(outFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it); it.flush() }
        bmp.recycle()
        outFile
    }
}
