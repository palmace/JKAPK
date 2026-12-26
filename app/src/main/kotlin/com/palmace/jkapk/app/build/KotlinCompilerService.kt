package com.palmace.jkapk.app.build

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import dalvik.system.DexClassLoader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.util.Properties
import java.util.concurrent.atomic.AtomicBoolean

class KotlinCompilerService : Service() {

    @Volatile
    private var workerThread: Thread? = null

    @Volatile
    private var hbThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForegroundNotification()

        val workDirPath = intent?.getStringExtra("extra_work_dir")
        if (workDirPath.isNullOrBlank()) {
            stopForegroundCompat()
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        val workDir = File(workDirPath)
        val reqFile = File(workDir, "kt_req.properties")
        val logFile = File(workDir, "kt_log.txt")
        val hbFile = File(workDir, "kt_hb.txt")
        val outFile = File(workDir, "kt_out.txt")
        val exitFile = File(workDir, "kt_exit.txt")

        workerThread?.interrupt()
        hbThread?.interrupt()

        val running = AtomicBoolean(true)

        hbThread = Thread({
            while (running.get() && !Thread.currentThread().isInterrupted) {
                runCatching {
                    workDir.mkdirs()
                    hbFile.writeText(System.currentTimeMillis().toString(), Charsets.UTF_8)
                }
                try {
                    Thread.sleep(2_000L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "jkapk-kt-hb").apply {
            isDaemon = true
            start()
        }

        workerThread = Thread({
            var exitCode = 1
            val logSb = StringBuilder()
            val outBuffer = ByteArrayOutputStream()

            fun appendLog(msg: String) {
                val line = "[KotlinCompilerService] $msg"
                logSb.append(line).append('\n')
                runCatching {
                    workDir.mkdirs()
                    logFile.writeText(logSb.toString(), Charsets.UTF_8)
                    hbFile.writeText(System.currentTimeMillis().toString(), Charsets.UTF_8)
                }
            }

            try {
                if (!reqFile.exists()) {
                    appendLog("ERROR: no existe kt_req.properties en ${workDir.absolutePath}")
                    exitCode = 1
                } else {
                    val props = Properties().apply {
                        reqFile.inputStream().use { load(it) }
                    }
                    val argCount = props.getProperty("argCount", "0").toIntOrNull() ?: 0
                    val args = (0 until argCount).mapNotNull { idx -> props.getProperty("arg.$idx") }.toTypedArray()

                    appendLog("Iniciando compilacion en proceso :kotlin_compiler (args=$argCount)")

                    appendLog("Extrayendo/verificando .dex.jar en cache...")
                    val dexSearchPaths = ensureDexAssetsExtracted()
                    appendLog("Assets .dex.jar listos: ${dexSearchPaths.size}")
                    if (dexSearchPaths.isEmpty()) {
                        appendLog("ERROR: no se encontraron .dex.jar en cache/assets para ejecutar K2JVMCompiler")
                        exitCode = 1
                    } else {
                        val dexOptDir = File(cacheDir, "kt_dex_opt").apply { mkdirs() }
                        val dexPath = dexSearchPaths.joinToString(File.pathSeparator) { it.absolutePath }
                        appendLog("Cargando DexClassLoader con: $dexPath")

                        val stdlibJar = File(cacheDir, "kotlin-stdlib.jar").apply {
                            if (!exists() || length() < 10_000L) {
                                runCatching {
                                    assets.open("kotlin-stdlib.jar").use { inp ->
                                        outputStream().use { out -> inp.copyTo(out) }
                                    }
                                }
                            }
                        }
                        val dexLoader = DexClassLoader(
                            dexPath,
                            dexOptDir.absolutePath,
                            null,
                            javaClass.classLoader
                        )
                        val loader: ClassLoader = object : ClassLoader(dexLoader) {
                            private fun findStdlibResource(name: String): java.net.URL? {
                                if (!stdlibJar.exists()) return null
                                return runCatching {
                                    java.util.zip.ZipFile(stdlibJar).use { zf ->
                                        val entry = zf.getEntry(name) ?: return@use null
                                        if (entry.isDirectory) return@use null
                                        val resDir = File(cacheDir, "kt_builtins_res").apply { mkdirs() }
                                        val outFile = File(resDir, name.replace('/', '_'))
                                        if (!outFile.exists() || outFile.length() != entry.size) {
                                            zf.getInputStream(entry).use { inp ->
                                                outFile.outputStream().use { out -> inp.copyTo(out) }
                                            }
                                        }
                                        outFile.toURI().toURL()
                                    }
                                }.getOrNull()
                            }

                            override fun findResource(name: String): java.net.URL? {
                                return super.findResource(name) ?: findStdlibResource(name)
                            }

                            override fun getResource(name: String): java.net.URL? {
                                return dexLoader.getResource(name)
                                    ?: javaClass.classLoader?.getResource(name)
                                    ?: findStdlibResource(name)
                            }

                            override fun getResourceAsStream(name: String): java.io.InputStream? {
                                return dexLoader.getResourceAsStream(name)
                                    ?: javaClass.classLoader?.getResourceAsStream(name)
                                    ?: findStdlibResource(name)?.openStream()
                            }
                        }

                        val compilerCls = loader.loadClass("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler")
                        val compilerInstance = compilerCls.getDeclaredConstructor().newInstance()
                        val execMethod = compilerCls.getMethod("exec", PrintStream::class.java, Array<String>::class.java)

                        val printStream = PrintStream(outBuffer, true, "UTF-8")
                        val prevContextClassLoader = Thread.currentThread().contextClassLoader
                        Thread.currentThread().contextClassLoader = loader
                        try {
                            appendLog("Invocando K2JVMCompiler.exec...")
                              val resObj = execMethod.invoke(compilerInstance, printStream, args)
                            printStream.flush()
                            val codeName = resObj?.javaClass?.getMethod("name")?.invoke(resObj)?.toString() ?: ""
                            appendLog("K2JVMCompiler finalizado con estado: $codeName")
                            exitCode = if (codeName == "OK") 0 else 1
                        } finally {
                            Thread.currentThread().contextClassLoader = prevContextClassLoader
                        }
                    }
                }
            } catch (t: Throwable) {
                val root = generateSequence(t) { it.cause }.last()
                appendLog("EXCEPCION: ${root.javaClass.name}: ${root.message}")
                outBuffer.write(t.stackTraceToString().toByteArray(Charsets.UTF_8))
                exitCode = 1
            } finally {
                running.set(false)
                hbThread?.interrupt()
                runCatching {
                    workDir.mkdirs()
                    if (logSb.isNotEmpty()) {
                        logFile.writeText(logSb.toString(), Charsets.UTF_8)
                    }
                    val outBytes = outBuffer.toByteArray()
                    if (outBytes.isNotEmpty()) {
                        outFile.writeBytes(outBytes)
                    }
                    hbFile.writeText(System.currentTimeMillis().toString(), Charsets.UTF_8)
                    exitFile.writeText(exitCode.toString(), Charsets.UTF_8)
                }
                stopForegroundCompat()
                stopSelfResult(startId)
            }
        }, "jkapk-kt-worker").apply {
            isDaemon = false
            start()
        }

        return START_NOT_STICKY
    }

    private fun lockReadOnly(file: File): File {
        runCatching {
            file.setWritable(false, false)
            file.setReadable(true, false)
            file.setReadOnly()
        }
        return file
    }

    private fun ensureDexAssetsExtracted(): List<File> {
        val dexOutDir = File(cacheDir, "kt_dex_libs").apply { mkdirs() }
        val candidates = listOf(
            "kotlin-stdlib.dex.jar",
            "kotlin-compiler-embeddable.dex.jar",
            "compose-compiler-plugin.dex.jar"
        )
        val resolved = mutableListOf<File>()
        for (name in candidates) {
            val existing = listOfNotNull(
                File(dexOutDir, name).takeIf { it.exists() && it.length() > 10_000L },
                File(cacheDir, name).takeIf { it.exists() && it.length() > 10_000L },
                File(filesDir, name).takeIf { it.exists() && it.length() > 10_000L }
            ).firstOrNull()

            if (existing != null) {
                resolved += lockReadOnly(existing)
                continue
            }

            runCatching {
                assets.open(name).use { input ->
                    val target = File(dexOutDir, name)
                    val tmp = File(dexOutDir, "$name.tmp")
                    tmp.outputStream().buffered(65536).use { out ->
                        input.copyTo(out, bufferSize = 65536)
                        out.flush()
                    }
                    if (tmp.length() > 10_000L) {
                        if (target.exists()) target.delete()
                        if (!tmp.renameTo(target)) {
                            tmp.copyTo(target, overwrite = true)
                            tmp.delete()
                        }
                        resolved += lockReadOnly(target)
                    } else if (tmp.exists()) {
                        tmp.delete()
                    }
                }
            }
        }
        return resolved
    }

    private fun ensureForegroundNotification() {
        val channelId = "jkapk_kotlin_compiler_channel"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Compilador Kotlin JKAPK",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notification = builder
            .setContentTitle("JKAPK Kotlin Compiler")
            .setContentText("Compilando fuentes Kotlin / Compose...")
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
    }

    override fun onDestroy() {
        workerThread?.interrupt()
        hbThread?.interrupt()
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 1043
    }
}
