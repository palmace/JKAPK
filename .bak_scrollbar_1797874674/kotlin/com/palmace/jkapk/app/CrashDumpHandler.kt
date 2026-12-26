package com.palmace.jkapk.app

import android.content.Context
import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashDumpHandler {
    fun install(appContext: Context) {
        val ctx = appContext.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss.SSS", Locale.US).format(Date())
                val body = buildString {
                    appendLine("timestamp=$stamp")
                    appendLine("process=${ctx.packageName}")
                    appendLine("thread=${thread.name} (id=${thread.id})")
                    appendLine()
                    appendLine(throwable.stackTraceToString())
                }

                val internalFile = File(ctx.filesDir, "crash_last.txt")
                internalFile.writeText(body, Charsets.UTF_8)

                val publicDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "JKAPK"
                )
                if (publicDir.exists() || publicDir.mkdirs()) {
                    File(publicDir, "crash_last.txt").writeText(body, Charsets.UTF_8)
                }
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun dumpViewHierarchy(root: android.view.View?, tag: String = "root") {
        if (root == null) return
        runCatching {
            val sb = StringBuilder()
            fun walk(v: android.view.View, depth: Int) {
                val pad = "  ".repeat(depth)
                val vScroll = v.isVerticalScrollBarEnabled
                val hScroll = v.isHorizontalScrollBarEnabled
                val fade = v.isScrollbarFadingEnabled
                val cont = v.isScrollContainer
                sb.appendLine("$pad- ${v.javaClass.name} vis=${v.visibility} vScroll=$vScroll hScroll=$hScroll fade=$fade cont=$cont")
                if (v is android.view.ViewGroup) {
                    for (i in 0 until v.childCount) {
                        walk(v.getChildAt(i), depth + 1)
                    }
                }
            }
            sb.appendLine("tag=$tag")
            walk(root, 0)
            val ctx = root.context.applicationContext
            File(ctx.filesDir, "view_dump.txt").writeText(sb.toString(), Charsets.UTF_8)
            val publicDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "JKAPK"
            )
            if (publicDir.exists() || publicDir.mkdirs()) {
                File(publicDir, "view_dump.txt").writeText(sb.toString(), Charsets.UTF_8)
            }
        }
    }
}
