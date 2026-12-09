package com.palmace.jkapk.engine.internal.stage

import com.android.tools.r8.CompilationMode
import com.android.tools.r8.D8
import com.android.tools.r8.D8Command
import com.android.tools.r8.OutputMode
import com.palmace.jkapk.engine.BuildContext
import com.palmace.jkapk.engine.BuildDiagnostic
import com.palmace.jkapk.engine.BuildStage
import com.palmace.jkapk.engine.BuildStageExecutor
import com.palmace.jkapk.engine.BuildState
import com.palmace.jkapk.engine.LogLevel
import com.palmace.jkapk.engine.Severity
import com.palmace.jkapk.engine.SourceRef
import com.palmace.jkapk.engine.internal.resolve.ResolvedClasspath
import java.io.File
import java.lang.reflect.Proxy
import java.nio.charset.Charset
import java.util.Locale

// Compila fuentes Java a workDir/classes/java/ de forma autonoma en Android ART
// usando nb-javac (com.sun.tools.javac.api.JavacTool) via reflexion sobre PathClassLoader
// para evitar que ART intente resolver javax.tools.* desde el ClassLoader padre.
internal class JavaCompilerStage : BuildStageExecutor<ResolvedClasspath, ResolvedClasspath> {

    override val stage: BuildStage = BuildStage.JAVA

    private val nbJavacAssets = listOf(
        "nb-javac-17.0.0.0-api.jar",
        "nb-javac-17.0.0.0.jar",
        "javac-new.jar",
        "jrt-fs.jar"
    )

    override suspend fun execute(input: ResolvedClasspath, ctx: BuildContext): ResolvedClasspath {
        ctx.checkCancelled()

        val javaFiles = collectFiles(ctx.config.javaSourceDirs, "java")
        if (javaFiles.isEmpty()) {
            ctx.emit(BuildState.CompilingJava("(sin archivos)", 0, 0))
            ctx.log(LogLevel.INFO, "JavaCompiler", "Sin fuentes Java, saltando")
            return input
        }

        val loader = resolveNbJavacClassLoader(ctx)
        if (loader == null) {
            val diag = BuildDiagnostic(
                severity = Severity.ERROR,
                message = "No se pudo inicializar ClassLoader de nb-javac en runtime Android.",
                stage = BuildStage.JAVA
            )
            ctx.diagnostic(diag)
            throw JavaToolingUnavailableException(diag)
        }

        val outputDir = File(ctx.workDir, "classes/java").apply {
            deleteRecursively()
            mkdirs()
        }

        val prevLoader = Thread.currentThread().contextClassLoader
        Thread.currentThread().contextClassLoader = loader

        var fileManager: Any? = null
        try {
            val toolCls = loader.loadClass("com.sun.tools.javac.api.JavacTool")
            val createMethod = runCatching { toolCls.getMethod("create") }.getOrNull()
            val compilerInstance = if (createMethod != null) {
                createMethod.invoke(null)
            } else {
                toolCls.getDeclaredConstructor().newInstance()
            } ?: run {
                val diag = BuildDiagnostic(
                    severity = Severity.ERROR,
                    message = "JavacTool devolvio instancia nula.",
                    stage = BuildStage.JAVA
                )
                ctx.diagnostic(diag)
                throw JavaToolingUnavailableException(diag)
            }

            val reportedDiagnostics = mutableListOf<BuildDiagnostic>()
            val diagListenerCls = loader.loadClass("javax.tools.DiagnosticListener")
            val diagListenerProxy = Proxy.newProxyInstance(
                loader,
                arrayOf(diagListenerCls)
            ) { _, method, args ->
                if (method.name == "report" && args != null && args.isNotEmpty() && args[0] != null) {
                    val diagObj = args[0]
                    reportedDiagnostics.add(diagObj.toBuildDiagnostic(ctx))
                }
                null
            }

            val getStandardFileManagerMethod = toolCls.getMethod(
                "getStandardFileManager",
                diagListenerCls,
                Locale::class.java,
                Charset::class.java
            )
            fileManager = getStandardFileManagerMethod.invoke(
                compilerInstance,
                diagListenerProxy,
                Locale.getDefault(),
                Charset.forName("UTF-8")
            )

            val stdFmCls = loader.loadClass("javax.tools.StandardJavaFileManager")
            val fmCls = loader.loadClass("javax.tools.JavaFileManager")
            val locationCls = loader.loadClass("javax.tools.JavaFileManager\$Location")
            val stdLocationCls = loader.loadClass("javax.tools.StandardLocation")

            val bootClasspath = buildList {
                if (ctx.config.androidJar.exists() && ctx.config.androidJar.length() > 0L) {
                    add(ctx.config.androidJar.absoluteFile)
                }
            }
            if (bootClasspath.isNotEmpty()) {
                runCatching {
                    val platformLoc = stdLocationCls.getField("PLATFORM_CLASS_PATH").get(null)
                    stdFmCls.getMethod("setLocation", locationCls, Iterable::class.java)
                        .invoke(fileManager, platformLoc, bootClasspath)
                }
            }

            val classpathFiles = input.jars
                .filter { it.exists() && it.absolutePath != ctx.config.androidJar.absolutePath }
                .distinctBy { it.absolutePath }

            runCatching {
                val classPathLoc = stdLocationCls.getField("CLASS_PATH").get(null)
                stdFmCls.getMethod("setLocation", locationCls, Iterable::class.java)
                    .invoke(fileManager, classPathLoc, classpathFiles)
            }

            val units = stdFmCls.getMethod("getJavaFileObjectsFromFiles", Iterable::class.java)
                .invoke(fileManager, javaFiles) as Iterable<*>

            val classpath = classpathFiles.joinToString(File.pathSeparator) { it.absolutePath }
            val options = buildList {
                add("-d")
                add(outputDir.absolutePath)
                if (classpath.isNotEmpty()) {
                    add("-classpath")
                    add(classpath)
                }
                if (bootClasspath.isNotEmpty()) {
                    add("-bootclasspath")
                    add(bootClasspath.joinToString(File.pathSeparator) { it.absolutePath })
                }
                add("-source")
                add("17")
                add("-target")
                add("17")
                add("-proc:none")
                add("-encoding")
                add("UTF-8")
            }

            ctx.emit(BuildState.CompilingJava(javaFiles.first().name, 0, javaFiles.size))
            ctx.log(
                LogLevel.INFO, "JavaCompiler",
                "Compilando ${javaFiles.size} .java con nb-javac JavacTool (classpath=${classpathFiles.size} entradas)"
            )

            val writerCls = Class.forName("java.io.Writer")
            val getTaskMethod = toolCls.getMethod(
                "getTask",
                writerCls,
                fmCls,
                diagListenerCls,
                Iterable::class.java,
                Iterable::class.java,
                Iterable::class.java
            )
            val task = getTaskMethod.invoke(
                compilerInstance,
                null,
                fileManager,
                diagListenerProxy,
                options,
                null,
                units
            )

            val callResult = task.javaClass.getMethod("call").invoke(task)
            val success = (callResult as? Boolean) == true

            reportedDiagnostics.forEach { ctx.diagnostic(it) }
            val errorCount = reportedDiagnostics.count { it.severity == Severity.ERROR }

            if (!success || errorCount > 0) {
                throw JavaCompilationException(
                    "Java fallo con $errorCount error(es)",
                    reportedDiagnostics
                )
            }

            ctx.emit(BuildState.CompilingJava("(completado)", javaFiles.size, javaFiles.size))
            System.gc()

            return input.copy(jars = input.jars + outputDir)
        } catch (t: Throwable) {
            if (t is JavaCompilationException || t is JavaToolingUnavailableException) {
                throw t
            }
            val cause = t.cause ?: t
            val diag = BuildDiagnostic(
                severity = Severity.ERROR,
                message = "Fallo ejecutando JavacTool (${cause.javaClass.name}: ${cause.message})",
                stage = BuildStage.JAVA
            )
            ctx.diagnostic(diag)
            throw JavaToolingUnavailableException(diag)
        } finally {
            Thread.currentThread().contextClassLoader = prevLoader
            if (fileManager != null) {
                runCatching {
                    fileManager.javaClass.getMethod("close").invoke(fileManager)
                }
            }
        }
    }

    private fun resolveNbJavacClassLoader(ctx: BuildContext): ClassLoader? {
        val jarsDir = File(ctx.config.appCacheDir, "nb_javac_jars").apply { mkdirs() }
        val dexOutDir = File(ctx.config.appCacheDir, "nb_javac_dex_runtime").apply { mkdirs() }
        val dexBundle = File(dexOutDir, "nb_javac_bundle.dex.jar")

        val extractedJars = mutableListOf<File>()
        for (assetName in nbJavacAssets) {
            val dstJar = File(jarsDir, assetName)
            if (!dstJar.exists() || dstJar.length() == 0L) {
                val copied = extractAssetToFile(assetName, dstJar, ctx)
                if (!copied) {
                    ctx.log(LogLevel.WARNING, "JavaCompiler", "No se pudo extraer asset $assetName")
                }
            }
            if (dstJar.exists() && dstJar.length() > 0L) {
                extractedJars.add(dstJar)
            }
        }

        if (extractedJars.isEmpty()) {
            ctx.log(LogLevel.WARNING, "JavaCompiler", "Ningun JAR de nb-javac disponible en ${jarsDir.absolutePath}")
            return null
        }

        val fingerprint = extractedJars.joinToString("|") { "${it.name}:${it.length()}:${it.lastModified()}" }
        val stampFile = File(dexOutDir, "nb_javac.stamp")
        val needsDex = !dexBundle.exists() || dexBundle.length() == 0L ||
            !stampFile.exists() || stampFile.readText(Charsets.UTF_8) != fingerprint

        if (needsDex) {
            ctx.log(LogLevel.INFO, "JavaCompiler", "Generando DEX autonomo para nb-javac (${extractedJars.size} JARs)...")
            if (dexBundle.exists()) {
                dexBundle.setWritable(true, true)
                dexBundle.delete()
            }

            val allDexFiles = java.util.Collections.synchronizedList(mutableListOf<File>())
            extractedJars.forEachIndexed { idx, jarFile ->
                ctx.log(
                    LogLevel.INFO, "JavaCompiler",
                    "D8 lote ${idx + 1}/${extractedJars.size}: ${jarFile.name} (${jarFile.length()} B)"
                )

                val diagHandler = object : com.android.tools.r8.DiagnosticsHandler {
                    override fun error(error: com.android.tools.r8.Diagnostic) {
                        ctx.log(LogLevel.ERROR, "JavaCompiler-D8", "${jarFile.name}: ${error.diagnosticMessage}")
                    }
                    override fun warning(warning: com.android.tools.r8.Diagnostic) {
                        ctx.log(LogLevel.WARNING, "JavaCompiler-D8", "${jarFile.name}: ${warning.diagnosticMessage}")
                    }
                    override fun info(info: com.android.tools.r8.Diagnostic) {
                        ctx.log(LogLevel.INFO, "JavaCompiler-D8", "${jarFile.name}: ${info.diagnosticMessage}")
                    }
                }

                val memConsumer = object : com.android.tools.r8.DexIndexedConsumer {
                    override fun accept(
                        fileIndex: Int,
                        data: com.android.tools.r8.ByteDataView,
                        descriptors: MutableSet<String>?,
                        handler: com.android.tools.r8.DiagnosticsHandler?
                    ) {
                        val targetDex = File(dexOutDir, "part_${idx}_${fileIndex}.dex")
                        targetDex.parentFile?.mkdirs()
                        targetDex.outputStream().buffered(65536).use { out ->
                            out.write(data.buffer, data.offset, data.length)
                        }
                        allDexFiles.add(targetDex)
                    }

                    override fun finished(handler: com.android.tools.r8.DiagnosticsHandler?) {}
                }

                val cmdBuilder = D8Command.builder(diagHandler)
                    .setMode(CompilationMode.DEBUG)
                    .setProgramConsumer(memConsumer)
                    .setMinApiLevel(26)

                if (ctx.config.androidJar.exists() && ctx.config.androidJar.length() > 0L) {
                    cmdBuilder.addLibraryFiles(ctx.config.androidJar.toPath())
                }
                cmdBuilder.addProgramFiles(jarFile.toPath())

                try {
                    D8.run(cmdBuilder.build())
                } catch (d8Err: Throwable) {
                    if (jarFile.name == "jrt-fs.jar" && d8Err.cause is java.nio.file.NoSuchFileException) {
                        ctx.log(
                            LogLevel.WARNING, "JavaCompiler",
                            "Omitiendo jrt-fs.jar en D8 por NoSuchFileException de Path en Android"
                        )
                        return@forEachIndexed
                    }
                    val chain = generateSequence(d8Err as Throwable?) { it.cause }
                        .take(5)
                        .joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message}" }
                    ctx.log(
                        LogLevel.ERROR, "JavaCompiler",
                        "D8 fallo en ${jarFile.name}: $chain"
                    )
                    throw d8Err
                }
            }

            if (allDexFiles.isEmpty()) {
                throw IllegalStateException("No se generaron archivos .dex para nb-javac")
            }

            val tmpBundle = File(dexOutDir, "${dexBundle.name}.tmp")
            if (tmpBundle.exists()) tmpBundle.delete()
            java.util.zip.ZipOutputStream(tmpBundle.outputStream().buffered(65536)).use { zos ->
                allDexFiles.forEachIndexed { index, dexFile ->
                    val entryName = if (index == 0) "classes.dex" else "classes${index + 1}.dex"
                    zos.putNextEntry(java.util.zip.ZipEntry(entryName))
                    dexFile.inputStream().buffered(65536).use { inp -> inp.copyTo(zos, bufferSize = 65536) }
                    zos.closeEntry()
                }
            }
            allDexFiles.forEach { it.delete() }

            if (!tmpBundle.exists() || tmpBundle.length() == 0L) {
                throw IllegalStateException("No se pudo crear el paquete DEX ${tmpBundle.absolutePath}")
            }
            if (!tmpBundle.renameTo(dexBundle)) {
                tmpBundle.copyTo(dexBundle, overwrite = true)
                tmpBundle.delete()
            }
            stampFile.writeText(fingerprint, Charsets.UTF_8)
        }

        runCatching {
            dexBundle.setReadable(true, false)
            dexBundle.setWritable(false, false)
        }

        ctx.log(
            LogLevel.INFO, "JavaCompiler",
            "dexBundle=${dexBundle.absolutePath} exists=${dexBundle.exists()} size=${dexBundle.length()} canWrite=${dexBundle.canWrite()}"
        )

        return try {
            val pathLoaderCls = Class.forName("dalvik.system.PathClassLoader")
            val pCtor = pathLoaderCls.getConstructor(String::class.java, ClassLoader::class.java)
            pCtor.newInstance(dexBundle.absolutePath, javaClass.classLoader) as ClassLoader
        } catch (t: Throwable) {
            val rootCause = t.cause ?: t
            ctx.log(
                LogLevel.ERROR, "JavaCompiler",
                "No se pudo crear PathClassLoader (${rootCause.javaClass.name}: ${rootCause.message})"
            )
            null
        }
    }

    private fun extractAssetToFile(assetName: String, dst: File, ctx: BuildContext): Boolean {
        return try {
            val appCls = Class.forName("com.palmace.jkapk.app.JkapkApplication")
            val appInst = appCls.getMethod("getInstance").invoke(null)
            val assetsObj = appCls.getMethod("getAssets").invoke(appInst)
            val openMethod = assetsObj.javaClass.getMethod("open", String::class.java)
            val tmp = File(dst.parentFile, "${dst.name}.tmp")
            if (tmp.exists()) tmp.delete()
            (openMethod.invoke(assetsObj, assetName) as? java.io.InputStream)?.use { inp ->
                tmp.outputStream().buffered(65536).use { out -> inp.copyTo(out, bufferSize = 65536) }
            }
            if (tmp.exists() && tmp.length() > 0L) {
                if (dst.exists()) dst.delete()
                if (!tmp.renameTo(dst)) {
                    tmp.copyTo(dst, overwrite = true)
                    tmp.delete()
                }
                true
            } else {
                if (tmp.exists()) tmp.delete()
                false
            }
        } catch (t: Throwable) {
            ctx.log(LogLevel.WARNING, "JavaCompiler", "Error extrayendo $assetName: ${t.message}")
            false
        }
    }

    private fun collectFiles(dirs: List<File>, ext: String): List<File> {
        return dirs.filter { it.isDirectory }
            .flatMap { dir ->
                dir.walkTopDown()
                    .filter { it.isFile && it.extension.equals(ext, ignoreCase = true) }
                    .toList()
            }
            .distinct()
    }

    private fun Any.toBuildDiagnostic(ctx: BuildContext): BuildDiagnostic {
        val kindStr = runCatching {
            javaClass.getMethod("getKind").invoke(this)?.toString()
        }.getOrNull()

        val mappedSeverity = when (kindStr) {
            "ERROR" -> Severity.ERROR
            "WARNING", "MANDATORY_WARNING" -> Severity.WARNING
            else -> Severity.INFO
        }

        val msg = runCatching {
            javaClass.getMethod("getMessage", Locale::class.java).invoke(this, null)?.toString()
        }.getOrNull() ?: toString()

        val lineNum = runCatching {
            (javaClass.getMethod("getLineNumber").invoke(this) as? Long)?.takeIf { it > 0L }?.toInt()
        }.getOrNull()

        val colNum = runCatching {
            (javaClass.getMethod("getColumnNumber").invoke(this) as? Long)?.takeIf { it > 0L }?.toInt()
        }.getOrNull()

        val srcPath = runCatching {
            val srcObj = javaClass.getMethod("getSource").invoke(this)
            val uriObj = srcObj?.javaClass?.getMethod("toUri")?.invoke(srcObj) as? java.net.URI
            uriObj?.path
        }.getOrNull()

        val sourceRef = srcPath?.let { rawPath ->
            val abs = File(rawPath)
            val projectRoot = ctx.config.projectRoot
            if (abs.startsWith(projectRoot)) {
                SourceRef(
                    projectRoot = projectRoot,
                    relativePath = abs.relativeTo(projectRoot).path,
                    line = lineNum,
                    column = colNum
                )
            } else {
                SourceRef(
                    projectRoot = ctx.workDir,
                    relativePath = abs.relativeToOrSelf(ctx.workDir).path,
                    line = lineNum,
                    column = colNum
                )
            }
        }

        return BuildDiagnostic(
            severity = mappedSeverity,
            message = msg,
            source = sourceRef,
            stage = BuildStage.JAVA,
            rawOutput = toString()
        )
    }
}

internal class JavaCompilationException(
    message: String,
    val diagnostics: List<BuildDiagnostic>
) : Exception(message)

internal class JavaToolingUnavailableException(
    val diagnostic: BuildDiagnostic
) : Exception(diagnostic.message)
