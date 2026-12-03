package com.palmace.jkapk.engine.internal.stage

import java.io.File

internal object Aapt2NativeRunner {
    data class NativeExecResult(
        val exitCode: Int,
        val output: String
    )

    @Volatile
    private var loaded: Boolean = false
    @Volatile var lastLoadError: String? = null

    @Synchronized
    fun ensureLoaded(nativeLibDir: File): Boolean {
        if (loaded) return true
        val runnerLib = File(nativeLibDir, "libaapt2_runner.so")
        val aapt2Lib = File(nativeLibDir, "libaapt2.so")
        if (!runnerLib.exists() || !aapt2Lib.exists()) return false
        return try {
            System.load(runnerLib.absolutePath)
            loaded = true
            true
        } catch (t: Throwable) {
            lastLoadError = "${t.javaClass.simpleName}: ${t.message}"
            false
        }
    }

    fun run(nativeLibDir: File, args: List<String>): NativeExecResult? {
        if (!ensureLoaded(nativeLibDir)) return null
        val raw = try {
            nativeRunAapt2(nativeLibDir.absolutePath, args.toTypedArray())
        } catch (t: Throwable) {
            return NativeExecResult(-1, "Excepcion JNI: ${t.message}")
        } ?: return null

        val nlIdx = raw.indexOf('\n')
        if (nlIdx < 0) {
            return NativeExecResult(raw.toIntOrNull() ?: -1, "")
        }
        val code = raw.substring(0, nlIdx).trim().toIntOrNull() ?: -1
        val out = raw.substring(nlIdx + 1)
        return NativeExecResult(code, out)
    }

    @JvmStatic
    private external fun nativeRunAapt2(nativeLibDir: String, args: Array<String>): String?
}
