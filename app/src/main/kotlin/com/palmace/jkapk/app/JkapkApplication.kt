package com.palmace.jkapk.app

import kotlin.jvm.JvmName

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.palmace.jkapk.app.build.BuildSessionController
import com.palmace.jkapk.app.data.ProjectConfigMapper
import com.palmace.jkapk.app.data.ProjectScanner
import com.palmace.jkapk.app.data.ProjectTemplateGenerator
import com.palmace.jkapk.app.domain.ToolchainPaths
import com.palmace.jkapk.engine.BuildEngine
import java.io.File

class JkapkApplication : Application() {

    lateinit var toolchainPaths: ToolchainPaths
        private set

    lateinit var configMapper: ProjectConfigMapper
        private set

    lateinit var templateGenerator: ProjectTemplateGenerator
        private set

    lateinit var projectScanner: ProjectScanner
        private set

    lateinit var buildEngine: BuildEngine
        private set

    lateinit var buildSessionController: BuildSessionController
        private set

    val projectsDirectory: File
        get() = toolchainPaths.projectsRootDir.apply { mkdirs() }

    override fun onCreate() {
        super.onCreate()
        appInstance = this
        installCrashHandler()
        installMainDispatcher()
        exportLogsToDownload(this)



        try {
            Class.forName("com.palmace.jkapk.app.coroutines.AndroidMainDispatcherFactory")
            android.util.Log.i("JkapkApplication", "AndroidMainDispatcherFactory cargada manualmente")
        } catch (e: Throwable) {
            android.util.Log.e("JkapkApplication", "Error cargando AndroidMainDispatcherFactory: ${e.message}", e)
        }

        android.widget.Toast.makeText(this, "JkapkApplication.onCreate ejecutado", android.widget.Toast.LENGTH_SHORT).show()
        // Copiar kotlin-stdlib.jar desde assets a cacheDir
        val stdlibAsset = "kotlin-stdlib.jar"
        val stdlibTarget = File(cacheDir, stdlibAsset)
        try {
            if (!stdlibTarget.exists()) {
                assets.open(stdlibAsset).use { input ->
                    stdlibTarget.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("JkapkApplication", "Error copiando kotlin-stdlib.jar: ${e.message}", e)
        }

        // Copiar kotlin-compiler-embeddable.jar desde assets a cacheDir (validando tamano y copia atomica)
        val compilerAsset = "kotlin-compiler-embeddable.jar"
        val compilerTarget = File(cacheDir, compilerAsset)
        val compilerTmp = File(cacheDir, "$compilerAsset.tmp")
        try {
            val expectedSize = try {
                assets.openFd(compilerAsset).use { it.length }
            } catch (_: Exception) {
                -1L
            }
            val needsCopy = !compilerTarget.exists() ||
                compilerTarget.length() <= 0L ||
                (expectedSize > 0L && compilerTarget.length() != expectedSize)
            if (needsCopy) {
                if (compilerTmp.exists()) compilerTmp.delete()
                assets.open(compilerAsset).use { input ->
                    compilerTmp.outputStream().buffered(65536).use { output ->
                        input.copyTo(output, bufferSize = 65536)
                        output.flush()
                    }
                }
                if (compilerTmp.length() <= 0L) {
                    throw IllegalStateException("Archivo copiado vacio para $compilerAsset")
                }
                if (compilerTarget.exists() && !compilerTarget.delete()) {
                    throw IllegalStateException("No se pudo reemplazar ${compilerTarget.absolutePath}")
                }
                if (!compilerTmp.renameTo(compilerTarget)) {
                    compilerTmp.copyTo(compilerTarget, overwrite = true)
                    compilerTmp.delete()
                }
            }
        } catch (e: Exception) {
            if (compilerTmp.exists()) compilerTmp.delete()
            android.util.Log.e("JkapkApplication", "Error copiando kotlin-compiler-embeddable.jar: ${e.message}", e)
            android.widget.Toast.makeText(this, "Error copiando compilador: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
        }
        if (compilerTarget.exists()) {
            android.util.Log.i("JkapkApplication", "Compilador copiado OK: ${compilerTarget.absolutePath} (${compilerTarget.length()} bytes)")
        }

        val composePluginAsset = "compose-compiler-plugin.jar"
        val composePluginTarget = File(cacheDir, composePluginAsset)
        try {
            assets.open(composePluginAsset).use { input ->
                composePluginTarget.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            android.util.Log.i("JkapkApplication", "Plugin Compose copiado OK: ${composePluginTarget.absolutePath} (${composePluginTarget.length()} bytes)")
        } catch (e: Exception) {
            android.util.Log.w("JkapkApplication", "No se pudo copiar el plugin de Compose: ${e.message}")
        }

        instance = this

        toolchainPaths = ToolchainPaths.fromContext(this)
        configMapper = ProjectConfigMapper(toolchainPaths)
        templateGenerator = ProjectTemplateGenerator()
        projectScanner = ProjectScanner()

        buildEngine = createBuildEngine()
        buildSessionController = BuildSessionController(
            buildEngine = buildEngine,
            configMapper = configMapper
        )
    }

    private fun createBuildEngine(): BuildEngine {
        val engineClass = Class.forName("com.palmace.jkapk.engine.internal.DefaultBuildEngine")
        val sink: (String, String, String) -> Unit = { level, tag, msg ->
            appendLog("$tag/$level", msg)
            if (tag == "Resolve" || tag == "KotlinCompiler" || level.contains("ERR", true) || level.contains("WARN", true)) {
                runCatching {
                    val inst = appInstance
                    if (inst != null && ::buildSessionController.isInitialized) {
                        inst.buildSessionController.appendLog("[$tag] $msg")
                    }
                }
            }
            runCatching {
                val dbgFile = java.io.File("/sdcard/Download/jkapk_build_debug.log")
                val ts = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
                dbgFile.appendText("[$ts] [$tag/$level] $msg\n")
            }
        }
        return try {
            val ctor = engineClass.getDeclaredConstructor(Function3::class.java)
            ctor.isAccessible = true
            ctor.newInstance(sink) as BuildEngine
        } catch (_: Throwable) {
            val ctor = engineClass.getDeclaredConstructor()
            ctor.isAccessible = true
            ctor.newInstance() as BuildEngine
        }
    }

    fun prepareApkForInstall(sourceApk: File): File {
        require(sourceApk.exists()) { "El archivo APK no existe: ${sourceApk.absolutePath}" }
        projectsDirectory.mkdirs()

        val stagingDir = File(cacheDir, "apk-install").apply {
            if (!exists()) {
                mkdirs()
            }
        }
        val targetApk = File(stagingDir, sourceApk.name)
        targetApk.parentFile?.mkdirs()
        sourceApk.copyTo(targetApk, overwrite = true)
        return targetApk
    }

    fun createInstallApkIntent(context: Context, sourceApk: File): Intent {
        val stagedApk = prepareApkForInstall(sourceApk)
        val apkUri: Uri = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
            Uri.Builder()
                .scheme("content")
                .authority("${context.packageName}.fileprovider")
                .appendPath("staged")
                .appendPath(stagedApk.name)
                .build()
        } else {
            Uri.fromFile(stagedApk)
        }
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    }

    }

    private fun installMainDispatcher() {
        try {
            val factory = com.palmace.jkapk.app.coroutines.AndroidMainDispatcherFactory()
            val createMethod = factory.javaClass.getMethod("createDispatcher", List::class.java)
            val realMain = createMethod.invoke(factory, emptyList<Any>())
            val loaderCls = Class.forName("kotlinx.coroutines.internal.MainDispatcherLoader")
            val field = loaderCls.getDeclaredField("dispatcher")
            field.isAccessible = true
            try {
                val accessFlagsField = java.lang.reflect.Field::class.java.getDeclaredField("accessFlags")
                accessFlagsField.isAccessible = true
                accessFlagsField.setInt(field, accessFlagsField.getInt(field) and java.lang.reflect.Modifier.FINAL.inv())
            } catch (_: Throwable) {
            }
            try {
                field.set(null, realMain)
            } catch (_: Throwable) {
                val unsafeCls = Class.forName("sun.misc.Unsafe")
                val unsafeField = unsafeCls.getDeclaredField("theUnsafe")
                unsafeField.isAccessible = true
                val unsafe = unsafeField.get(null)
                val base = unsafeCls.getMethod("staticFieldBase", java.lang.reflect.Field::class.java).invoke(unsafe, field)
                val offset = unsafeCls.getMethod("staticFieldOffset", java.lang.reflect.Field::class.java).invoke(unsafe, field)
                unsafeCls.getMethod("putObject", Any::class.java, Long::class.javaPrimitiveType, Any::class.java)
                    .invoke(unsafe, base, offset, realMain)
            }
            appendLog("MainDispatcher", "MainDispatcherLoader.dispatcher instalado: ${realMain?.javaClass?.name}")
        } catch (e: Throwable) {
            appendLog("MainDispatcher", "Error instalando MainDispatcherLoader.dispatcher: ${e.message}")
        }
    }

    private fun installCrashHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val rt = Runtime.getRuntime()
                val nativeMb = android.os.Debug.getNativeHeapAllocatedSize() / (1024 * 1024)
                val memInfo = "Heap: max=${rt.maxMemory() / 1048576}MB, total=${rt.totalMemory() / 1048576}MB, free=${rt.freeMemory() / 1048576}MB, native=${nativeMb}MB"
                val ts = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
                val report = "=== UNCAUGHT CRASH ($ts) ===\nHilo: ${thread.name}\n$memInfo\n\n${throwable.stackTraceToString()}\n"
                val crashFile = java.io.File(filesDir, "jkapk_crash.txt")
                crashFile.writeText(report)
                appendLog("CRASH", "Excepcion en hilo ${thread.name}: ${throwable::class.java.name}: ${throwable.message}")
                exportLogsToDownload(this)
            } catch (_: Throwable) {
            }
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    companion object {
        @Volatile
        private var appInstance: JkapkApplication? = null

        @get:JvmName("obtainInstance")
        @JvmStatic
        var instance: JkapkApplication
            get() = appInstance ?: throw IllegalStateException("JkapkApplication not initialized")
            set(value) { appInstance = value }

        @JvmStatic
        fun getInstance(): JkapkApplication? = appInstance

        @JvmStatic
        @Synchronized
        fun appendLog(tag: String, message: String) {
            val ctx = appInstance ?: return
            try {
                val ts = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
                val line = "[$ts] [$tag] $message\n"
                val logFile = java.io.File(ctx.filesDir, "jkapk_build.log")
                java.io.FileOutputStream(logFile, true).use { fos ->
                    fos.write(line.toByteArray(Charsets.UTF_8))
                    fos.flush()
                    try {
                        fos.fd.sync()
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }
        }

        @JvmStatic
        fun exportLogsToDownload(context: android.content.Context? = appInstance): String? {
            val ctx = context ?: return null
            return try {
                val logFile = java.io.File(ctx.filesDir, "jkapk_build.log")
                val crashFile = java.io.File(ctx.filesDir, "jkapk_crash.txt")
                val sb = StringBuilder()
                if (crashFile.exists()) {
                    sb.append(crashFile.readText(Charsets.UTF_8))
                    sb.append("\n========================================\n")
                }
                if (logFile.exists()) {
                    val allLines = logFile.readLines(Charsets.UTF_8)
                    val tailLines = if (allLines.size > 400) allLines.takeLast(400) else allLines
                    sb.append("=== BUILD LOG (ultimas ${tailLines.size} lineas) ===\n")
                    tailLines.forEach { sb.append(it).append("\n") }
                }
                val content = sb.toString()
                if (content.isBlank()) return null

                // Escritura directa a /sdcard/Download si es escribible
                val directDownload = java.io.File("/sdcard/Download/jkapk_last_log.txt")
                try {
                    directDownload.parentFile?.mkdirs()
                    directDownload.writeText(content, Charsets.UTF_8)
                } catch (_: Throwable) {
                }

                // Respaldo via MediaStore en Android 10+
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    val resolver = ctx.contentResolver
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Downloads.DISPLAY_NAME, "jkapk_last_log.txt")
                        put(android.provider.MediaStore.Downloads.MIME_TYPE, "text/plain")
                        put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        resolver.openOutputStream(uri, "wt")?.use { out ->
                            out.write(content.toByteArray(Charsets.UTF_8))
                            out.flush()
                        }
                        values.clear()
                        values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                    }
                }
                directDownload.absolutePath
            } catch (e: Throwable) {
                android.util.Log.w("JkapkApplication", "Error exportando logs: ${e.message}")
                null
            }
        }
    }
}
