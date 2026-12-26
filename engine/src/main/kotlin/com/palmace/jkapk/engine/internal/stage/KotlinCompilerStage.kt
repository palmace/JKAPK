package com.palmace.jkapk.engine.internal.stage

import com.palmace.jkapk.engine.BuildContext
import com.palmace.jkapk.engine.BuildDiagnostic
import com.palmace.jkapk.engine.BuildStage
import com.palmace.jkapk.engine.BuildStageExecutor
import com.palmace.jkapk.engine.BuildState
import com.palmace.jkapk.engine.LogLevel
import com.palmace.jkapk.engine.Severity
import com.palmace.jkapk.engine.SourceRef
import com.palmace.jkapk.engine.internal.resolve.ResolvedClasspath
import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream

// Compila fuentes Kotlin a workDir/classes/kotlin/.
// Pasa tambien los .java del proyecto para resolver referencias cruzadas.
// Devuelve ResolvedClasspath con outputDir agregado a jars, para que javac lo vea.
internal class KotlinCompilerStage : BuildStageExecutor<ResolvedClasspath, ResolvedClasspath> {

    override val stage: BuildStage = BuildStage.KOTLIN

    override suspend fun execute(input: ResolvedClasspath, ctx: BuildContext): ResolvedClasspath {
        fun isNbJavacDexJar(f: File): Boolean {
            val abs = f.absolutePath
            return f.name.endsWith(".dex.jar") ||
                abs.contains("/nb_javac_dex/") ||
                abs.contains("/nb_javac_jars/")
        }


        val runtime = Runtime.getRuntime()
        val maxMb = runtime.maxMemory() / (1024 * 1024)
        val totalMb = runtime.totalMemory() / (1024 * 1024)
        val freeMb = runtime.freeMemory() / (1024 * 1024)
        ctx.log(LogLevel.INFO, "KotlinCompiler", "Heap: max=${maxMb}MB total=${totalMb}MB free=${freeMb}MB (input.jars=${input.jars.count { !isNbJavacDexJar(it) }})")

        val kotlinFiles = collectFiles(ctx.config.kotlinSourceDirs, "kt")
        if (kotlinFiles.isEmpty()) {
            ctx.emit(BuildState.CompilingKotlin("(sin archivos)", 0, 0))
            ctx.log(LogLevel.INFO, "KotlinCompiler", "Sin fuentes Kotlin, saltando")
            return input
        }

        val generatedRDirs = listOfNotNull(
            input.generatedJavaDir?.takeIf { it.exists() },
            File(ctx.workDir, "generated/source/r").takeIf { it.exists() }
        ).distinctBy { it.absolutePath }
        val rJavaFiles = collectFiles(generatedRDirs, "java")
        val generatedRKtFiles = generateRKotlinSources(rJavaFiles, File(ctx.workDir, "generated/source/r_kt"), ctx)
        val javaFilesForSymbols = collectFiles(ctx.config.javaSourceDirs, "java")
        System.gc()

        val outputDir = File(ctx.workDir, "classes/kotlin").apply { mkdirs() }

        // Buscar kotlin-stdlib en la cache de Gradle (necesario para compilar)
fun resolveValidJar(f: File?): File? = f?.takeIf { it.exists() && it.length() > 10_000L }

val gradleStdlib = File(System.getProperty("user.home") ?: "", ".gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib")
    .takeIf { it.exists() }
    ?.walkTopDown()
    ?.firstOrNull { it.name.startsWith("kotlin-stdlib-") && it.name.endsWith(".jar") && it.length() > 10_000L }

val candidateStdlibFiles = listOfNotNull(
    gradleStdlib,
    resolveValidJar(File(ctx.cacheDir, "kotlin-stdlib.jar")),
    resolveValidJar(File(ctx.config.appCacheDir, "kotlin-stdlib.jar")),
    resolveValidJar(File(ctx.config.appCacheDir, "kotlin-stdlib-1.9.24.jar")),
    resolveValidJar(File(ctx.config.appCacheDir.parentFile ?: ctx.config.appCacheDir, "cache/kotlin-stdlib.jar"))
)

var stdlibJar = candidateStdlibFiles.firstOrNull()
if (stdlibJar == null) {
    try {
        val appCls = Class.forName("com.palmace.jkapk.app.JkapkApplication")
        val appInst = appCls.getMethod("getInstance").invoke(null)
        val assetsObj = appCls.getMethod("getAssets").invoke(appInst)
        val openMethod = assetsObj.javaClass.getMethod("open", String::class.java)
        val assetNames = listOf("kotlin-stdlib.jar", "kotlin-stdlib-1.9.24.jar", "kotlin-stdlib-2.4.21.jar")
        for (assetName in assetNames) {
            try {
                val dst = File(ctx.cacheDir, "kotlin-stdlib.jar")
                (openMethod.invoke(assetsObj, assetName) as? java.io.InputStream)?.use { inp ->
                    dst.outputStream().buffered(65536).use { out -> inp.copyTo(out, bufferSize = 65536) }
                }
                if (resolveValidJar(dst) != null) {
                    stdlibJar = dst
                    ctx.log(LogLevel.INFO, "KotlinCompiler", "Extraido $assetName desde assets (${dst.length()} B)")
                    break
                }
            } catch (_: Throwable) {
            }
        }
    } catch (_: Throwable) {
    }
}
if (stdlibJar == null) {
    stdlibJar = listOfNotNull(
        ctx.cacheDir.takeIf { it.exists() }?.walkTopDown()?.firstOrNull { it.name.contains("kotlin-stdlib") && it.name.endsWith(".jar") && it.length() > 10_000L },
        ctx.config.appCacheDir.takeIf { it.exists() }?.walkTopDown()?.firstOrNull { it.name.contains("kotlin-stdlib") && it.name.endsWith(".jar") && it.length() > 10_000L }
    ).firstOrNull()
}
ctx.log(
    LogLevel.INFO,
    "KotlinCompiler",
    "stdlibJar=${stdlibJar?.absolutePath ?: "NONE"} (${stdlibJar?.length() ?: 0L}B), inputJars=${input.jars.count { !isNbJavacDexJar(it) }}, androidJar=${ctx.config.androidJar.absolutePath} (${ctx.config.androidJar.length()}B)"
)

val baseJars = if (stdlibJar != null && stdlibJar !in input.jars) {
    input.jars.filterNot(::isNbJavacDexJar) + stdlibJar
} else {
    input.jars
}
val androidJarFile = ctx.config.androidJar
val allJars = if (androidJarFile.exists() && androidJarFile.length() > 0L && androidJarFile !in baseJars) {
    baseJars + androidJarFile
} else {
    baseJars
}

ctx.log(LogLevel.INFO, "KotlinCompiler", "Classpath: " + allJars.joinToString(":") { it.name })
        val classpath = allJars.joinToString(File.pathSeparator) { it.absolutePath }
        val allSources = kotlinFiles + javaFilesForSymbols + generatedRKtFiles

        val kotlinHomeDir = File(ctx.workDir, "kotlin-home").apply {
            File(this, "lib").mkdirs()
        }
        val homeLibDir = File(kotlinHomeDir, "lib")
        stdlibJar?.takeIf { it.exists() && it.length() > 1_000_000L }?.let { validStd ->
            val appCacheStd = File(ctx.config.appCacheDir, "kotlin-stdlib.jar")
            if (!appCacheStd.exists() || appCacheStd.length() != validStd.length()) {
                appCacheStd.parentFile?.mkdirs()
                validStd.copyTo(appCacheStd, overwrite = true)
            }
        }
        val candidateStdlibs = listOfNotNull(
            stdlibJar,
            File(ctx.config.appCacheDir, "kotlin-stdlib.jar").takeIf { it.exists() },
            File(ctx.config.appCacheDir, "kotlin-stdlib-1.9.24.jar").takeIf { it.exists() }
        )
        candidateStdlibs.firstOrNull()?.let { srcLib ->
            val dstLib = File(homeLibDir, "kotlin-stdlib.jar")
            if (!dstLib.exists() || dstLib.length() != srcLib.length()) {
                srcLib.copyTo(dstLib, overwrite = true)
            }
        }
        System.setProperty("kotlin.home", kotlinHomeDir.absolutePath)

        val composePlugin = File(ctx.config.appCacheDir, "compose-compiler-plugin.jar")
if (!composePlugin.exists() || composePlugin.length() <= 10_000L) {
    try {
        val appCls = Class.forName("com.palmace.jkapk.app.JkapkApplication")
        val appInst = appCls.getMethod("getInstance").invoke(null)
        val assetsObj = appCls.getMethod("getAssets").invoke(appInst)
        val openMethod = assetsObj.javaClass.getMethod("open", String::class.java)
        val tmpPlugin = File(composePlugin.parentFile, "compose-compiler-plugin.jar.tmp")
        if (tmpPlugin.exists()) tmpPlugin.delete()
        (openMethod.invoke(assetsObj, "compose-compiler-plugin.jar") as java.io.InputStream).use { inp ->
            tmpPlugin.outputStream().buffered(65536).use { out -> inp.copyTo(out) }
        }
        if (tmpPlugin.length() > 10_000L) {
            if (composePlugin.exists()) composePlugin.delete()
            if (!tmpPlugin.renameTo(composePlugin)) {
                tmpPlugin.copyTo(composePlugin, overwrite = true)
                tmpPlugin.delete()
            }
            ctx.log(LogLevel.INFO, "KotlinCompiler", "Extraido plugin Compose desde assets: ${composePlugin.length()} bytes")
        } else if (tmpPlugin.exists()) {
            tmpPlugin.delete()
        }
    } catch (ex: Throwable) {
        ctx.log(LogLevel.WARNING, "KotlinCompiler", "No se pudo extraer compose-compiler-plugin.jar: ${ex.message}")
    }
}
val hasComposeRuntime = allJars.any { jar ->
            jar.exists() && (
                jar.name.contains("compose-runtime", ignoreCase = true) ||
                try {
                    java.util.zip.ZipFile(jar).use { zf -> zf.getEntry("androidx/compose/runtime/Composer.class") != null }
                } catch (_: Throwable) {
                    false
                }
            )
        }
        val pluginArgs = if (composePlugin.exists() && composePlugin.length() > 10_000L && hasComposeRuntime) {
            ctx.log(LogLevel.INFO, "KotlinCompiler", "Usando plugin Compose: ${composePlugin.absolutePath} (${composePlugin.length()}B)")
            arrayOf("-Xplugin=${composePlugin.absolutePath}")
        } else if (composePlugin.exists() && composePlugin.length() > 10_000L) {
            ctx.log(LogLevel.WARNING, "KotlinCompiler", "Omitiendo plugin Compose: no se encontro compose-runtime en el classpath")
            emptyArray()
        } else {
            ctx.log(LogLevel.WARNING, "KotlinCompiler", "Plugin Compose ausente en ${composePlugin.absolutePath} (size=${composePlugin.length()})")
            emptyArray()
        }

                ctx.log(LogLevel.INFO, "KotlinCompiler", "Paso A: armando args (${allSources.size} fuentes, jars=${allJars.size})")
val args = arrayOf(
            "-kotlin-home", kotlinHomeDir.absolutePath,
            "-d", outputDir.absolutePath,
            "-classpath", classpath,
            "-no-stdlib",
            "-no-reflect",
            "-no-jdk",
            "-jvm-target", "17",
            *pluginArgs,
            *allSources.map { it.absolutePath }.toTypedArray()
        )

        ctx.emit(BuildState.CompilingKotlin(kotlinFiles.first().name, 0, kotlinFiles.size))
        ctx.log(
            LogLevel.INFO, "KotlinCompiler",
            "Compilando ${kotlinFiles.size} .kt (+${javaFilesForSymbols.size} .java para simbolos)"
        )

        val buffer = ByteArrayOutputStream()
        val errStream = PrintStream(buffer, true, "UTF-8")

        // Cargar el compilador desde el JAR extraido en appCacheDir (con diagnostico y respaldo)
                  ctx.log(LogLevel.INFO, "KotlinCompiler", "Paso B: localizando kotlin-compiler-embeddable.jar")
val compilerJar = File(ctx.config.appCacheDir, "kotlin-compiler-embeddable.jar")
        if (!compilerJar.exists() || compilerJar.length() <= 0L) {
            val cacheListing = ctx.config.appCacheDir.listFiles()
                ?.joinToString(", ") { "${it.name}(${it.length()}B)" }
                ?: "<dir no existe o no legible>"
            ctx.log(
                LogLevel.entries.firstOrNull { it.name.contains("WARN", ignoreCase = true) } ?: LogLevel.entries.first(),
                "KotlinCompiler",
                "Falta ${compilerJar.absolutePath} (exists=${compilerJar.exists()}, size=${compilerJar.length()}). En appCacheDir: $cacheListing"
            )
            val fallbackCandidates = listOfNotNull(
                File(ctx.config.appCacheDir.parentFile ?: ctx.config.appCacheDir, "cache/kotlin-compiler-embeddable.jar"),
                File(System.getProperty("user.home") ?: "", ".gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-compiler-embeddable/1.9.24")
                    .takeIf { it.exists() }
                    ?.walkTopDown()
                    ?.firstOrNull { it.name.endsWith(".jar") && it.length() > 10_000_000L }
            )
            val foundFallback = fallbackCandidates.firstOrNull { it.exists() && it.length() > 0L }
            if (foundFallback != null && foundFallback.absolutePath != compilerJar.absolutePath) {
                compilerJar.parentFile?.mkdirs()
                foundFallback.copyTo(compilerJar, overwrite = true)
                ctx.log(LogLevel.INFO, "KotlinCompiler", "Copiado JAR desde respaldo: ${foundFallback.absolutePath}")
            }
        }
        if (!compilerJar.exists() || compilerJar.length() <= 0L) {
            try {
                if (compilerJar.exists() && compilerJar.length() == 0L) compilerJar.delete()
                val appCls = Class.forName("com.palmace.jkapk.app.JkapkApplication")
                val appInst = appCls.getMethod("getInstance").invoke(null)
                val assetsObj = appCls.getMethod("getAssets").invoke(appInst)
                val openMethod = assetsObj.javaClass.getMethod("open", String::class.java)
                val tmpFile = File(compilerJar.parentFile, "kotlin-compiler-embeddable.jar.tmp")
                if (tmpFile.exists()) tmpFile.delete()
                (openMethod.invoke(assetsObj, "kotlin-compiler-embeddable.jar") as java.io.InputStream).use { assetStream ->
                    tmpFile.outputStream().buffered(65536).use { output ->
                        assetStream.copyTo(output, bufferSize = 65536)
                        output.flush()
                    }
                }
                if (tmpFile.length() > 10_000_000L) {
                    if (compilerJar.exists()) compilerJar.delete()
                    if (!tmpFile.renameTo(compilerJar)) {
                        tmpFile.copyTo(compilerJar, overwrite = true)
                        tmpFile.delete()
                    }
                    ctx.log(LogLevel.INFO, "KotlinCompiler", "Extraido desde assets: ${compilerJar.length()} bytes")
                } else {
                    if (tmpFile.exists()) tmpFile.delete()
                }
            } catch (ex: Throwable) {
                ctx.log(
                    LogLevel.entries.firstOrNull { it.name.contains("WARN", ignoreCase = true) } ?: LogLevel.entries.first(),
                    "KotlinCompiler",
                    "Fallo respaldo desde assets: ${ex.message}"
                )
            }
        }
        if (!compilerJar.exists() || compilerJar.length() <= 0L) {
            throw KotlinCompilationException(
                "No se encontro kotlin-compiler-embeddable.jar en ${compilerJar.absolutePath} (size=${compilerJar.length()})",
                emptyList()
            )
        }

        System.setProperty("jkapk.compiler.jar", compilerJar.absolutePath)
        ctx.workDir.mkdirs()
        val reqFile = File(ctx.workDir, "kt_req.properties")
        val logFile = File(ctx.workDir, "kt_log.txt")
        val hbFile = File(ctx.workDir, "kt_hb.txt")
        val outFile = File(ctx.workDir, "kt_out.txt")
        val exitFile = File(ctx.workDir, "kt_exit.txt")
        listOf(reqFile, logFile, hbFile, outFile, exitFile).forEach { if (it.exists()) it.delete() }

        fun jarHasBuiltins(f: File?): Boolean {
            if (f == null || !f.exists() || f.length() < 10_000L) return false
            return runCatching {
                java.util.zip.ZipFile(f).use { zf -> zf.getEntry("kotlin/kotlin.kotlin_builtins") != null }
            }.getOrDefault(false)
        }

        val effectiveStdlibJar = stdlibJar?.takeIf { jarHasBuiltins(it) }
        val composePluginCandidate = File(ctx.cacheDir, "compose-compiler-plugin.jar").takeIf { it.exists() && it.length() > 0L }
            ?: File(ctx.config.appCacheDir, "compose-compiler-plugin.jar").takeIf { it.exists() && it.length() > 0L }

        val props = java.util.Properties().apply {
            setProperty("compilerJar", compilerJar.absolutePath)
            setProperty("stdlibJar", effectiveStdlibJar?.absolutePath ?: "")
            setProperty("pluginJar", composePluginCandidate?.absolutePath ?: "")
            setProperty("outputDir", outputDir.absolutePath)
            setProperty("argCount", args.size.toString())
            args.forEachIndexed { idx, value -> setProperty("arg.$idx", value) }
        }
        reqFile.outputStream().use { props.store(it, "JKAPK Kotlin Request") }
        hbFile.writeText(System.currentTimeMillis().toString(), Charsets.UTF_8)

        val exitCodeInt = try {
            val appCls = Class.forName("com.palmace.jkapk.app.JkapkApplication")
            val appInst = appCls.getMethod("getInstance").invoke(null)
            val ctxObj = appCls.getMethod("getApplicationContext").invoke(appInst)
            val intentCls = Class.forName("android.content.Intent")
            val intentObj = intentCls.getDeclaredConstructor().newInstance()
            intentCls.getMethod("setClassName", Class.forName("android.content.Context"), String::class.java)
                .invoke(intentObj, ctxObj, "com.palmace.jkapk.app.build.KotlinCompilerService")
            intentCls.getMethod("putExtra", String::class.java, String::class.java)
                .invoke(intentObj, "extra_work_dir", ctx.workDir.absolutePath)

            val startFg = ctxObj.javaClass.getMethod("startForegroundService", intentCls)
            startFg.invoke(ctxObj, intentObj)
            ctx.log(LogLevel.INFO, "KotlinCompiler", "Delegado a servicio :kotlin_compiler en ${ctx.workDir.absolutePath}")

            var lastLogLine = 0
            var lastHbSeen = System.currentTimeMillis()
            var lastSeenHbTs = 0L
            var lastSeenHbMod = 0L
            var lastSeenLogMod = 0L
            val stallTimeoutMs = 300_000L
            while (!exitFile.exists()) {
                ctx.checkCancelled()
                kotlinx.coroutines.delay(250L)

                val now = System.currentTimeMillis()

                if (logFile.exists()) {
                    val logMod = logFile.lastModified()
                    if (logMod > lastSeenLogMod) {
                        lastSeenLogMod = logMod
                        lastHbSeen = now
                    }
                    val lines = runCatching { logFile.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
                    if (lines.size > lastLogLine) {
                        for (idx in lastLogLine until lines.size) {
                            ctx.log(LogLevel.INFO, "KotlinCompilerService", lines[idx])
                        }
                        lastLogLine = lines.size
                        lastHbSeen = now
                    }
                }

                if (hbFile.exists()) {
                    val hbMod = hbFile.lastModified()
                    val hbTs = runCatching { hbFile.readText(Charsets.UTF_8).trim().toLong() }.getOrDefault(0L)
                    if (hbMod > lastSeenHbMod || (hbTs > 0L && hbTs != lastSeenHbTs)) {
                        lastSeenHbMod = hbMod
                        if (hbTs > 0L) lastSeenHbTs = hbTs
                        lastHbSeen = now
                    } else if (hbTs > 0L && (now - hbTs) < 60_000L) {
                        lastHbSeen = now
                    }
                }

                if (now - lastHbSeen > 10_000L && ((now - lastHbSeen) / 10_000L) != ((now - lastHbSeen - 250L) / 10_000L)) {
                    val hbAge = if (hbFile.exists()) (now - hbFile.lastModified()) else -1L
                    ctx.log(
                        LogLevel.INFO,
                        "KotlinCompiler",
                        "Esperando :kotlin_compiler (logLines=$lastLogLine, hbExists=${hbFile.exists()}, hbAgeMs=${hbAge}ms, exitExists=${exitFile.exists()})"
                    )
                }

                if (now - lastHbSeen > stallTimeoutMs) {
                    val hbAge = if (hbFile.exists()) (now - hbFile.lastModified()) else -1L
                    throw IllegalStateException(
                        "Sin respuesta (heartbeat) del proceso :kotlin_compiler tras ${stallTimeoutMs / 1000}s (hbExists=${hbFile.exists()}, hbAgeMs=$hbAge, logLines=$lastLogLine)"
                    )
                }
            }

            if (logFile.exists()) {
                val lines = runCatching { logFile.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
                for (idx in lastLogLine until lines.size) {
                    ctx.log(LogLevel.INFO, "KotlinCompilerService", lines[idx])
                }
            }

            if (outFile.exists()) {
                errStream.write(outFile.readBytes())
                errStream.flush()
            }

            runCatching { exitFile.readText(Charsets.UTF_8).trim().toInt() }.getOrDefault(1)
        } catch (t: Throwable) {
            errStream.flush()
            val raw = buffer.toString("UTF-8")
            val causeChain = generateSequence(t as Throwable?) { it.cause }
                .map { "${it.javaClass.name}: ${it.message}" }
                .joinToString(" -> ")
            val stackSnippet = t.stackTraceToString().take(800)
            val diag = BuildDiagnostic(
                severity = Severity.ERROR,
                message = "Excepcion delegando compilacion Kotlin: $causeChain | stack=$stackSnippet",
                stage = BuildStage.KOTLIN,
                rawOutput = "$raw\n${t.stackTraceToString()}"
            )
            ctx.diagnostic(diag)
            throw KotlinCompilationException("Kotlin fallo con excepcion", listOf(diag))
        }

        val rawOutput = buffer.toString("UTF-8")
        val diagnostics = KotlinOutputParser.parse(rawOutput, ctx)
        diagnostics.forEach { ctx.diagnostic(it) }

        val errorCount = diagnostics.count { it.severity == Severity.ERROR }

        if (exitCodeInt != 0 || errorCount > 0) {
            throw KotlinCompilationException(
                "Kotlin fallo con $errorCount error(es). Salida: $rawOutput",
                diagnostics
            )
        }

        ctx.emit(BuildState.CompilingKotlin("(completado)", kotlinFiles.size, kotlinFiles.size))

        return input.copy(jars = input.jars + outputDir)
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
}

// Parser minimo de salida de kotlinc. Formato:
//   ruta.kt:line:col: error: mensaje
//   ruta.kt:line:col: warning: mensaje
internal object KotlinOutputParser {

    private val LINE_REGEX = Regex("""^(.+?\.kt):(\d+):(\d+): (error|warning): (.+)$""")
    private val FILE_ONLY_REGEX = Regex("""^(error|warning): (.+)$""")

    fun parse(raw: String, ctx: BuildContext): List<BuildDiagnostic> {
        val result = mutableListOf<BuildDiagnostic>()

        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach

            val match = LINE_REGEX.find(trimmed)
            if (match != null) {
                val (path, lineStr, colStr, sevStr, msg) = match.destructured
                val severity = if (sevStr == "error") Severity.ERROR else Severity.WARNING
                result.add(
                    BuildDiagnostic(
                        severity = severity,
                        message = msg,
                        source = buildSourceRef(path, lineStr, colStr, ctx),
                        stage = BuildStage.KOTLIN
                    )
                )
                return@forEach
            }

            val fileOnly = FILE_ONLY_REGEX.find(trimmed)
            if (fileOnly != null) {
                val (sevStr, msg) = fileOnly.destructured
                val severity = if (sevStr == "error") Severity.ERROR else Severity.WARNING
                result.add(
                    BuildDiagnostic(
                        severity = severity,
                        message = msg,
                        stage = BuildStage.KOTLIN
                    )
                )
            }
        }

        return result
    }

    private fun buildSourceRef(path: String, line: String, col: String, ctx: BuildContext): SourceRef {
        val abs = File(path)
        val projectRoot = ctx.config.projectRoot
        return if (abs.startsWith(projectRoot)) {
            SourceRef(
                projectRoot = projectRoot,
                relativePath = abs.relativeTo(projectRoot).path,
                line = line.toIntOrNull(),
                column = col.toIntOrNull()
            )
        } else {
            SourceRef(
                projectRoot = ctx.workDir,
                relativePath = abs.relativeToOrSelf(ctx.workDir).path,
                line = line.toIntOrNull(),
                column = col.toIntOrNull()
            )
        }
    }
}

internal class KotlinCompilationException(
    message: String,
    val diagnostics: List<BuildDiagnostic>
) : Exception(message)


// Genera un JAR con clases .class para R y sus clases internas (R$id, R$layout, R$string, etc.)
// evitando que K2JVMCompiler con -no-jdk falle con 'unresolved supertypes: Object' en R.java.
private fun generateRKotlinSources(rJavaFiles: List<File>, outDir: File, ctx: BuildContext): List<File> {
    if (rJavaFiles.isEmpty()) {
        ctx.log(LogLevel.INFO, "KotlinCompiler", "rJavaFiles vacio, omitiendo R.kt")
        return emptyList()
    }
    return try {
        val projectPackage = ctx.config.packageName
        val pkgRegex = Regex("^\\s*package\\s+([a-zA-Z0-9_.]+)\\s*;", RegexOption.MULTILINE)
        val innerRegex = Regex("public\\s+static\\s+(?:final\\s+)?class\\s+([a-zA-Z0-9_]+)\\s*\\{")
        val constRegex = Regex("public\\s+static\\s+(?:final\\s+)?int\\s+([a-zA-Z0-9_]+)\\s*=\\s*(-?0x[0-9a-fA-F]+|-?\\d+)\\s*;")

        val byPkg = linkedMapOf<String, LinkedHashMap<String, LinkedHashMap<String, Int>>>()

        for (rFile in rJavaFiles) {
            val text = rFile.readText(charset = Charsets.UTF_8)
            val pkg = pkgRegex.find(text)?.groupValues?.get(1)?.takeIf { it.isNotBlank() } ?: projectPackage
            val pkgMap = byPkg.getOrPut(pkg) { linkedMapOf() }

            for (item in innerRegex.findAll(text)) {
                val clsName = item.groupValues[1]
                if (clsName == "R") continue
                val openBraceIdx = text.indexOf('{', item.range.first)
                if (openBraceIdx == -1) continue

                var depth = 0
                var closeBraceIdx = -1
                var pos = openBraceIdx
                while (pos < text.length) {
                    val ch = text[pos]
                    if (ch == '{') depth++
                    else if (ch == '}') {
                        depth--
                        if (depth == 0) {
                            closeBraceIdx = pos
                            break
                        }
                    }
                    pos++
                }
                if (closeBraceIdx <= openBraceIdx) continue

                val block = text.substring(openBraceIdx + 1, closeBraceIdx)
                val fields = pkgMap.getOrPut(clsName) { linkedMapOf() }
                for (fm in constRegex.findAll(block)) {
                    val fName = fm.groupValues[1]
                    val raw = fm.groupValues[2]
                    val parsed = try {
                        if (raw.startsWith("0x", true)) java.lang.Long.decode(raw).toInt()
                        else if (raw.startsWith("-0x", true)) -java.lang.Long.decode(raw.removePrefix("-")).toInt()
                        else raw.toInt()
                    } catch (_: Throwable) { 0 }
                    fields[fName] = parsed
                }
            }
        }

        if (byPkg.isEmpty()) {
            ctx.log(LogLevel.WARNING, "KotlinCompiler", "No se encontraron clases internas en R.java")
            return emptyList()
        }

        if (outDir.exists()) outDir.deleteRecursively()
        outDir.mkdirs()

        val generatedFiles = mutableListOf<File>()
        for ((pkg, clsMap) in byPkg) {
            val nonEmptyClasses = clsMap.filterValues { it.isNotEmpty() }
            if (nonEmptyClasses.isEmpty()) continue

            val sb = StringBuilder()
            sb.append("package ").append(pkg).append("\n\nobject R {\n")
            for ((clsName, fields) in nonEmptyClasses) {
                sb.append("    object ").append(clsName).append(" {\n")
                for ((fName, v) in fields) {
                    sb.append("        const val ").append(fName).append(": Int = ").append(v).append("\n")
                }
                sb.append("    }\n")
            }
            sb.append("}\n")

            val safeName = "R_" + pkg.replace('.', '_') + ".kt"
            val outFile = File(outDir, safeName)
            outFile.writeText(sb.toString(), charset = Charsets.UTF_8)
            generatedFiles.add(outFile)
        }

        ctx.log(LogLevel.INFO, "KotlinCompiler", "Generados ${generatedFiles.size} archivos R_*.kt por paquete")
        generatedFiles
    } catch (t: Throwable) {
        ctx.log(LogLevel.WARNING, "KotlinCompiler", "Error generando R_*.kt: ${t.message}")
        emptyList()
    }
}
