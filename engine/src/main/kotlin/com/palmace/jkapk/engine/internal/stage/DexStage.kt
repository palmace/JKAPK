package com.palmace.jkapk.engine.internal.stage

import com.android.tools.r8.CompilationMode
import com.android.tools.r8.D8
import com.android.tools.r8.D8Command
import com.android.tools.r8.Diagnostic
import com.android.tools.r8.DiagnosticsHandler
import com.android.tools.r8.OutputMode
import com.android.tools.r8.origin.Origin
import com.palmace.jkapk.engine.BuildContext
import com.palmace.jkapk.engine.BuildDiagnostic
import com.palmace.jkapk.engine.BuildStage
import com.palmace.jkapk.engine.BuildStageExecutor
import com.palmace.jkapk.engine.BuildState
import com.palmace.jkapk.engine.LogLevel
import com.palmace.jkapk.engine.Severity
import com.palmace.jkapk.engine.internal.resolve.ResolvedClasspath
import java.io.File
import java.util.zip.ZipInputStream

// Etapa D8: convierte los .class compilados (Kotlin + Java) y dependencias a .dex en lotes
// para evitar picos de memoria (OOM) en dispositivos Android.
internal class DexStage : BuildStageExecutor<ResolvedClasspath, ResolvedClasspath> {

    override val stage: BuildStage = BuildStage.DEX

    override suspend fun execute(input: ResolvedClasspath, ctx: BuildContext): ResolvedClasspath {
        ctx.checkCancelled()

        val programDirs = input.jars.filter { it.isDirectory }
        val classpathJars = input.jars.filter { it.isFile && it.extension == "jar" }

        val classFiles = programDirs.flatMap { dir ->
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "class" }
                .toList()
        }

        if (classFiles.isEmpty()) {
            ctx.emit(BuildState.Dexing(0, 0))
            ctx.log(LogLevel.INFO, "D8", "Sin .class que dexificar, saltando")
            return input
        }

                val maxHeapMb = Runtime.getRuntime().maxMemory() / (1024 * 1024)
        val freeHeapMb = Runtime.getRuntime().freeMemory() / (1024 * 1024)
        ctx.log(LogLevel.INFO, "D8", "Heap actual: libre=${freeHeapMb} MB / max=${maxHeapMb} MB")

        val dexDir = File(ctx.workDir, "dex").apply {
            deleteRecursively()
            mkdirs()
        }

        val depJars = classpathJars.filter { jarFile ->
            !jarFile.name.startsWith("kotlin-stdlib") &&
                jarFile.absolutePath != ctx.config.androidJar.absolutePath
        }

        val stdlibCandidate = listOfNotNull(
            classpathJars.firstOrNull { it.name.startsWith("kotlin-stdlib") && !it.name.contains("sources") },
            File(ctx.workDir, "kotlin-home/lib/kotlin-stdlib.jar"),
            File(ctx.config.appCacheDir, "kotlin-stdlib.jar"),
            File(ctx.config.appCacheDir, "kotlin-stdlib-1.9.24.jar"),
            File("/data/data/com.termux/files/usr/opt/kotlin/lib/kotlin-stdlib.jar")
        ).firstOrNull { it.exists() && it.length() > 10_000L }

        // Fragmentacion por tamano (~5 MB por lote) como en Omni para evitar picos de RAM
        val maxBatchBytes = 5L * 1024L * 1024L
        val batches = mutableListOf<BatchSpec>()

        val firstBatchJars = mutableListOf<File>()
        var firstBytes = classFiles.sumOf { it.length() }
        val remainingDepJars = mutableListOf<File>()

        for (jarFile in depJars) {
            val jarLen = jarFile.length()
            if (firstBatchJars.isEmpty() || (firstBytes + jarLen <= maxBatchBytes && firstBatchJars.size < 4)) {
                firstBatchJars.add(jarFile)
                firstBytes += jarLen
            } else {
                remainingDepJars.add(jarFile)
            }
        }

        batches.add(
            BatchSpec(
                label = "proyecto (${classFiles.size} .class + ${firstBatchJars.size} jar, ~${firstBytes / (1024 * 1024)} MB)",
                projectClassFiles = classFiles,
                jars = firstBatchJars
            )
        )

        var chunkIdx = 1
        var currentChunk = mutableListOf<File>()
        var currentBytes = 0L

        for (jarFile in remainingDepJars) {
            val jarLen = jarFile.length()
            if (currentChunk.isNotEmpty() && (currentBytes + jarLen > maxBatchBytes || currentChunk.size >= 4)) {
                batches.add(
                    BatchSpec(
                        label = "deps #$chunkIdx (${currentChunk.size} jar, ~${currentBytes / (1024 * 1024)} MB)",
                        projectClassFiles = emptyList(),
                        jars = currentChunk.toList()
                    )
                )
                chunkIdx++
                currentChunk = mutableListOf()
                currentBytes = 0L
            }
            currentChunk.add(jarFile)
            currentBytes += jarLen
        }

        if (currentChunk.isNotEmpty()) {
            batches.add(
                BatchSpec(
                    label = "deps #$chunkIdx (${currentChunk.size} jar, ~${currentBytes / (1024 * 1024)} MB)",
                    projectClassFiles = emptyList(),
                    jars = currentChunk.toList()
                )
            )
        }

        if (stdlibCandidate != null) {
            batches.add(
                BatchSpec(
                    label = "stdlib (${stdlibCandidate.name})",
                    projectClassFiles = emptyList(),
                    jars = listOf(stdlibCandidate)
                )
            )
        }

        val totalBatches = batches.size
        ctx.log(
            LogLevel.INFO, "D8",
            "Dexificando en $totalBatches lotes (classpath: ${classpathJars.size} jar, min-api=${ctx.config.minSdk})"
        )

        val diagnostics = mutableListOf<BuildDiagnostic>()
        val handler = object : DiagnosticsHandler {
            override fun error(diagnostic: Diagnostic) {
                val diag = BuildDiagnostic(
                    severity = Severity.ERROR,
                    message = diagnostic.diagnosticMessage.toString(),
                    stage = BuildStage.DEX,
                    rawOutput = diagnostic.toString()
                )
                diagnostics.add(diag)
                ctx.diagnostic(diag)
            }

            override fun warning(diagnostic: Diagnostic) {
                val diag = BuildDiagnostic(
                    severity = Severity.WARNING,
                    message = diagnostic.diagnosticMessage.toString(),
                    stage = BuildStage.DEX
                )
                diagnostics.add(diag)
                ctx.diagnostic(diag)
            }

            override fun info(diagnostic: Diagnostic) {
                // silencioso
            }
        }

        val seenInternalClasses = HashSet<String>(4096)
        var duplicateClassesSkipped = 0
        val collectedDexFiles = mutableListOf<File>()
        var nextDexNumber = 1

        batches.forEachIndexed { batchIdx, batch ->
            ctx.checkCancelled()
            val currentBatchNum = batchIdx + 1
            ctx.emit(BuildState.Dexing(currentBatchNum, totalBatches))
            ctx.log(LogLevel.INFO, "D8", "Lote $currentBatchNum/$totalBatches: ${batch.label}")

            val batchOutDir = File(ctx.workDir, "dex_batch_$batchIdx").apply {
                deleteRecursively()
                mkdirs()
            }

            var batchClassesCount = 0
            try {
                val builder = D8Command.builder(handler)
                    .setMode(CompilationMode.DEBUG)
                    .setMinApiLevel(ctx.config.minSdk)
                    .setOutput(batchOutDir.toPath(), OutputMode.DexIndexed)

                if (classpathJars.isNotEmpty()) {
                    builder.addClasspathFiles(classpathJars.map { it.toPath() })
                }

                batch.projectClassFiles.forEach { classFile ->
                    ctx.checkCancelled()
                    val bytes = classFile.readBytes()
                    val internalName = parseInternalClassName(bytes)
                    if (internalName != null && !seenInternalClasses.add(internalName)) {
                        duplicateClassesSkipped++
                        return@forEach
                    }
                    builder.addClassProgramData(bytes, Origin.root())
                    batchClassesCount++
                }

                batch.jars.forEach { jarFile ->
                    ctx.checkCancelled()
                    try {
                        ZipInputStream(jarFile.inputStream().buffered(32768)).use { zis ->
                            while (true) {
                                val entry = zis.nextEntry ?: break
                                                                val isPlatformStub = entry.name.startsWith("java/") ||
                                    entry.name.startsWith("sun/") ||
                                    entry.name.startsWith("jdk/") ||
                                    entry.name.startsWith("com/sun/")
                                if (!entry.isDirectory &&
                                    entry.name.endsWith(".class") &&
                                    !isPlatformStub &&
                                    !entry.name.endsWith("module-info.class") &&
                                    !entry.name.contains("/module-info.class")
                                ) {
                                    val bytes = zis.readBytes()
                                    if (bytes.size >= 4) {
                                        val entryInternalName = entry.name.removeSuffix(".class")
                                        val parsedName = parseInternalClassName(bytes) ?: entryInternalName
                                        if (!seenInternalClasses.add(parsedName)) {
                                            duplicateClassesSkipped++
                                        } else {
                                            builder.addClassProgramData(bytes, Origin.root())
                                            batchClassesCount++
                                        }
                                    }
                                }
                                zis.closeEntry()
                            }
                        }
                    } catch (e: Exception) {
                        ctx.log(LogLevel.WARNING, "D8", "Error leyendo jar ${jarFile.name}: ${e.message}")
                    }
                }

                val androidJar = ctx.config.androidJar
                if (androidJar.exists()) {
                    builder.addLibraryFiles(androidJar.toPath())
                }

                if (batchClassesCount > 0) {
                    D8.run(builder.build())
                }
            } catch (t: Throwable) {
                val diag = BuildDiagnostic(
                    severity = Severity.ERROR,
                    message = "D8 fallo en lote $currentBatchNum/$totalBatches (${batch.label}): ${t.message}",
                    stage = BuildStage.DEX,
                    rawOutput = t.stackTraceToString()
                )
                diagnostics.add(diag)
                ctx.diagnostic(diag)
                throw DexExecutionException("D8 fallo en lote $currentBatchNum/$totalBatches", diag)
            }

            val batchDexList = batchOutDir.listFiles { f -> f.isFile && f.extension == "dex" }
                ?.sortedBy { it.name }
                ?: emptyList()

            for (dexFile in batchDexList) {
                val targetName = if (nextDexNumber == 1) "classes.dex" else "classes${nextDexNumber}.dex"
                val destFile = File(dexDir, targetName)
                if (destFile.exists()) destFile.delete()
                if (!dexFile.renameTo(destFile)) {
                    dexFile.copyTo(destFile, overwrite = true)
                    dexFile.delete()
                }
                collectedDexFiles.add(destFile)
                nextDexNumber++
            }

            batchOutDir.deleteRecursively()
            System.gc()
        }

        if (collectedDexFiles.isEmpty()) {
            val diag = BuildDiagnostic(
                severity = Severity.ERROR,
                message = "D8 no genero ningun .dex en ${dexDir.absolutePath}",
                stage = BuildStage.DEX,
                rawOutput = diagnostics.joinToString("\n") { it.message }
            )
            ctx.diagnostic(diag)
            throw DexExecutionException("D8 sin output", diag)
        }

        ctx.log(
            LogLevel.INFO, "D8",
            "Generados ${collectedDexFiles.size} .dex en $totalBatches lotes (clases unicas=${seenInternalClasses.size}, duplicados omitidos=$duplicateClassesSkipped): ${collectedDexFiles.joinToString { it.name }}"
        )
        ctx.emit(BuildState.Dexing(totalBatches, totalBatches))

        return input.copy(dexFiles = collectedDexFiles)
    }
}

private data class BatchSpec(
    val label: String,
    val projectClassFiles: List<File>,
    val jars: List<File>
)

internal class DexExecutionException(
    message: String,
    val diagnostic: BuildDiagnostic
) : Exception(message)


private fun parseInternalClassName(bytes: ByteArray): String? {
    if (bytes.size < 10) return null
    val magic = ((bytes[0].toInt() and 0xFF) shl 24) or
        ((bytes[1].toInt() and 0xFF) shl 16) or
        ((bytes[2].toInt() and 0xFF) shl 8) or
        (bytes[3].toInt() and 0xFF)
    if (magic != 0xCAFEBABE.toInt()) return null

    fun u2(off: Int): Int = ((bytes[off].toInt() and 0xFF) shl 8) or (bytes[off + 1].toInt() and 0xFF)
    fun u4(off: Int): Int = ((bytes[off].toInt() and 0xFF) shl 24) or
        ((bytes[off + 1].toInt() and 0xFF) shl 16) or
        ((bytes[off + 2].toInt() and 0xFF) shl 8) or
        (bytes[off + 3].toInt() and 0xFF)

    val cpCount = u2(8)
    if (cpCount < 2) return null

    val utf8Strings = HashMap<Int, String>()
    val classNameIdx = HashMap<Int, Int>()

    var idx = 1
    var pos = 10
    while (idx < cpCount) {
        if (pos >= bytes.size) return null
        val tag = bytes[pos].toInt() and 0xFF
        pos += 1
        when (tag) {
            1 -> { // CONSTANT_Utf8
                if (pos + 2 > bytes.size) return null
                val len = u2(pos)
                pos += 2
                if (pos + len > bytes.size) return null
                utf8Strings[idx] = String(bytes, pos, len, Charsets.UTF_8)
                pos += len
            }
            3, 4 -> { // CONSTANT_Integer, CONSTANT_Float
                if (pos + 4 > bytes.size) return null
                pos += 4
            }
            5, 6 -> { // CONSTANT_Long, CONSTANT_Double (ocupa 2 slots)
                if (pos + 8 > bytes.size) return null
                pos += 8
                idx += 1
            }
            7 -> { // CONSTANT_Class
                if (pos + 2 > bytes.size) return null
                classNameIdx[idx] = u2(pos)
                pos += 2
            }
            8, 16, 19, 20 -> { // String, MethodType, Package, Module
                if (pos + 2 > bytes.size) return null
                pos += 2
            }
            9, 10, 11, 12, 17, 18 -> { // Fieldref, Methodref, InterfaceMethodref, NameAndType, Dynamic, InvokeDynamic
                if (pos + 4 > bytes.size) return null
                pos += 4
            }
            15 -> { // MethodHandle
                if (pos + 3 > bytes.size) return null
                pos += 3
            }
            else -> return null
        }
        idx += 1
    }

    if (pos + 6 > bytes.size) return null
    val thisClassEntry = u2(pos + 2)
    val nameUtf8Idx = classNameIdx[thisClassEntry] ?: return null
    return utf8Strings[nameUtf8Idx]
}
