package com.palmace.jkapk.app.domain

import android.content.Context
import android.os.Environment
import java.io.File

data class ToolchainPaths(
    val nativeLibDir: File,
    val sdkRootDir: File,
    val defaultAndroidJar: File,
    val buildCacheDir: File,
    val projectsRootDir: File,
    val appFilesDir: File = File(sdkRootDir.parentFile ?: sdkRootDir, ".."),
    val appCodeCacheDir: File = File(buildCacheDir.parentFile ?: buildCacheDir, "..")
) {
    fun resolveAapt2Binary(): File? {
        val candidates = listOfNotNull(
            File(nativeLibDir, "libaapt2.so"),
            File(sdkRootDir, "build-tools/35.0.0/aapt2"),
            File(sdkRootDir, "build-tools/34.0.0/aapt2"),
            File("/data/data/com.termux/files/usr/bin/aapt2"),
            File("/data/data/com.termux/files/home/Android/Sdk/build-tools/35.0.0/aapt2"),
            File("/data/data/com.termux/files/home/Android/Sdk/build-tools/34.0.0/aapt2")
        )
        return candidates.firstOrNull { it.exists() }
    }

    fun resolveAndroidJar(compileSdk: Int): File {
        val candidates = listOf(
            File(sdkRootDir, "platforms/android-$compileSdk/android.jar"),
            File(sdkRootDir, "platforms/android-34/android.jar"),
            File(sdkRootDir, "platforms/android-35/android.jar"),
            File("/sdcard/download/android-34.jar"),
            File("/sdcard/Download/android-34.jar"),
            defaultAndroidJar
        )
        return candidates.firstOrNull { it.exists() && it.length() > 0L } ?: defaultAndroidJar
    }

    fun ensureDirectories() {
        sdkRootDir.mkdirs()
        defaultAndroidJar.parentFile?.mkdirs()
        buildCacheDir.mkdirs()
        projectsRootDir.mkdirs()
    }

    companion object {
        fun resolveDefaultProjectsDir(context: Context): File {
            val baseExternal = Environment.getExternalStorageDirectory()
            val baseDir = if (baseExternal != null && baseExternal.exists()) {
                baseExternal
            } else {
                context.getExternalFilesDir(null) ?: context.filesDir
            }
            return File(baseDir, "download/Jkapkprojects").apply { mkdirs() }
        }


        fun resolveAndroidJarForSdk(context: Context, compileSdk: Int): File {
            val appContext = context.applicationContext
            val sdkDir = File(appContext.filesDir, "android-sdk")
            val targetSdk = if (compileSdk > 0) compileSdk else 34
            val candidatesSdk = listOf(targetSdk, 34, 35, 33).distinct()

            for (sdk in candidatesSdk) {
                val dest = File(sdkDir, "platforms/android-$sdk/android.jar")
                if (dest.exists() && dest.length() > 1_000_000L) return dest
            }

            val dest = File(sdkDir, "platforms/android-$targetSdk/android.jar")
            dest.parentFile?.mkdirs()

            // 1. Intentar extraer desde assets (android-34.jar o android.jar)
            for (assetName in listOf("android-$targetSdk.jar", "android-34.jar", "android.jar")) {
                try {
                    appContext.assets.open(assetName).use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                    if (dest.exists() && dest.length() > 1_000_000L) return dest
                } catch (_: Throwable) {
                    if (dest.exists() && dest.length() == 0L) dest.delete()
                }
            }

            // 2. Intentar importar desde /sdcard/Download/
            val extBase = Environment.getExternalStorageDirectory()
            if (extBase != null) {
                for (extName in listOf("Download/android-$targetSdk.jar", "Download/android-34.jar", "Download/android.jar", "download/android-$targetSdk.jar", "download/android-34.jar", "download/android.jar")) {
                    val extFile = File(extBase, extName)
                    if (extFile.exists() && extFile.length() > 1_000_000L) {
                        try {
                            extFile.copyTo(dest, overwrite = true)
                            if (dest.exists() && dest.length() > 1_000_000L) return dest
                        } catch (_: Throwable) {}
                    }
                }
            }

            return dest
        }

        fun fromContext(context: Context): ToolchainPaths {
            val appContext = context.applicationContext
            val nativeDir = File(appContext.applicationInfo.nativeLibraryDir)
            val sdkDir = File(appContext.filesDir, "android-sdk")
            val fallbackJar = resolveAndroidJarForSdk(appContext, 34)
            val cacheDir = File(appContext.cacheDir, "jkapk-build-cache")
            val projectsDir = resolveDefaultProjectsDir(appContext)
            val filesDir = appContext.filesDir
            val codeCacheDir = appContext.codeCacheDir

            return ToolchainPaths(
                nativeLibDir = nativeDir,
                sdkRootDir = sdkDir,
                defaultAndroidJar = fallbackJar,
                buildCacheDir = cacheDir,
                projectsRootDir = projectsDir,
                appFilesDir = filesDir,
                appCodeCacheDir = codeCacheDir
            ).apply {
                ensureDirectories()
            }
        }
    }
}
