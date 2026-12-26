package com.palmace.jkapk.app.ai

import android.content.Context

object OllamaCrashDump {
    fun formatCrash(throwable: Throwable): String {
        val sb = StringBuilder()
        sb.append("Crash / Log detectado en JKAPK:\n")
        sb.append("Excepción: ${throwable.javaClass.name}\n")
        sb.append("Mensaje: ${throwable.message}\n")
        sb.append("Stacktrace:\n")
        throwable.stackTrace.take(15).forEach { element ->
            sb.append("  at $element\n")
        }
        return sb.toString()
    }

    fun install(context: Context, viewProvider: () -> android.view.View?) {
        val oldHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val crashText = formatCrash(throwable)
                // Guardar en log o preferencias si es necesario
            } catch (_: Exception) {}
            oldHandler?.uncaughtException(thread, throwable)
        }
    }
}
