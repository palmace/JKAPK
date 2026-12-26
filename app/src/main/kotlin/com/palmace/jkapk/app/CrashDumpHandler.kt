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
        // desactivado tras resolver el crash
    }
}
