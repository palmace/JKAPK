package com.palmace.jkapk.engine.internal.stage

import com.palmace.jkapk.engine.BuildContext
import com.palmace.jkapk.engine.BuildStage
import com.palmace.jkapk.engine.BuildStageExecutor
import com.palmace.jkapk.engine.BuildState
import com.palmace.jkapk.engine.Dependency
import com.palmace.jkapk.engine.LibraryDosageMode
import com.palmace.jkapk.engine.LogLevel
import com.palmace.jkapk.engine.ProjectConfig
import com.palmace.jkapk.engine.internal.resolve.AarExtractor
import com.palmace.jkapk.engine.internal.resolve.LocalJarCollector
import com.palmace.jkapk.engine.internal.resolve.ResolvedClasspath
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fase 3: resolución dosificada de dependencias y deduplicación.
 * - LOCAL_LIBS: prioriza y usa artefactos locales (.jar/.aar) y cachés locales sin red.
 * - MAVEN_DOSIFIED: resuelve primero desde caché local y, si falta una dependencia
 *   declarada explícitamente, la descarga de forma controlada (sin árboles masivos).
 * - Deduplica artefactos repetidos conservando la versión más alta.
 */
internal class DependencyResolverStage(
    private val jarCollector: LocalJarCollector = LocalJarCollector(),
    private val aarExtractor: AarExtractor = AarExtractor()
) : BuildStageExecutor<ProjectConfig, ResolvedClasspath> {

    override val stage: BuildStage = BuildStage.RESOLVE

    override suspend fun execute(input: ProjectConfig, ctx: BuildContext): ResolvedClasspath {
        ctx.checkCancelled()
        ctx.emit(BuildState.ResolvingDeps("Dosificando librerías (${input.libraryMode.name})", 0, 0))
        ctx.log(
            LogLevel.INFO,
            "Resolve",
            "Modo=${input.libraryMode.name} | libsDirs=${input.libsDirs.size} | depsDeclaradas=${input.dependencies.size}"
        )

        val local = jarCollector.collect(input.libsDirs)
        val candidateJars = local.jars.toMutableList()
        val candidateAars = local.aars.toMutableList()

        if (input.dependencies.isNotEmpty()) {
            val resolvedDeclared = resolveDeclaredDependencies(
                deps = input.dependencies,
                mode = input.libraryMode,
                ctx = ctx
            )
            resolvedDeclared.forEach { file ->
                when (file.extension.lowercase()) {
                    "jar" -> candidateJars.add(file)
                    "aar" -> candidateAars.add(file)
                }
            }
        }

        val dedupedJars = deduplicateArtifacts(candidateJars, ctx, "JAR")
        val dedupedAars = deduplicateArtifacts(candidateAars, ctx, "AAR")

        ctx.log(
            LogLevel.INFO,
            "Resolve",
            "Tras dosificación y deduplicación: ${dedupedJars.size} .jar y ${dedupedAars.size} .aar"
        )

        val allJars = dedupedJars.toMutableList()
        val allRes = mutableListOf<File>()
        val allManifests = mutableListOf<File>()

        dedupedAars.forEachIndexed { index, aar ->
            ctx.checkCancelled()
            ctx.emit(
                BuildState.ResolvingDeps(
                    "Extrayendo ${aar.name}",
                    done = index + 1,
                    total = dedupedAars.size
                )
            )
            val extracted = aarExtractor.extract(aar, ctx.cacheDir)
            extracted.classesJar?.let { cJar ->
                val uniqueJar = File(cJar.parentFile, "${aar.nameWithoutExtension}-classes.jar")
                if (!uniqueJar.exists() || uniqueJar.length() != cJar.length()) {
                    cJar.copyTo(uniqueJar, overwrite = true)
                }
                allJars.add(uniqueJar)
            }
            allJars.addAll(extracted.innerJars)
            extracted.resDir?.let { allRes.add(it) }
            extracted.manifest?.let { allManifests.add(it) }
        }

        val finalJars = deduplicateArtifacts(allJars, ctx, "CLASSPATH_JAR")

        val result = ResolvedClasspath(
            jars = finalJars,
            aarResources = allRes.distinct(),
            aarManifests = allManifests.distinct()
        )

        ctx.log(
            LogLevel.INFO,
            "Resolve",
            "Resuelto: ${result.jars.size} jar(s), ${result.aarResources.size} res/, ${result.aarManifests.size} manifiesto(s)"
        )
        return result
    }

    private fun resolveDeclaredDependencies(
        deps: List<Dependency>,
        mode: LibraryDosageMode,
        ctx: BuildContext
    ): List<File> {
        val found = mutableListOf<File>()
        val mavenCacheDir = File(ctx.cacheDir, "dosified-maven").apply { mkdirs() }
        val localRepos = buildLocalSearchDirs(ctx.config)

        deps.forEachIndexed { idx, dep ->
            ctx.checkCancelled()
            ctx.emit(
                BuildState.ResolvingDeps(
                    "Dosificando ${dep.coordinate}",
                    done = idx + 1,
                    total = deps.size
                )
            )

            val localMatch = findLocalArtifact(dep, localRepos, mavenCacheDir)
            if (localMatch != null) {
                found.add(localMatch)
                ctx.log(LogLevel.INFO, "Resolve", "Local/caché para ${dep.coordinate} -> ${localMatch.name}")
                return@forEachIndexed
            }

            if (mode == LibraryDosageMode.LOCAL_LIBS || dep.preferLocal) {
                ctx.log(
                    LogLevel.INFO,
                    "Resolve",
                    "Modo LOCAL_LIBS: no se encontró ${dep.coordinate} en local (sin descarga)."
                )
                return@forEachIndexed
            }

            val downloaded = downloadDosifiedArtifact(dep, mavenCacheDir, ctx)
            if (downloaded != null) {
                found.add(downloaded)
                ctx.log(LogLevel.INFO, "Resolve", "Descargado dosificado ${dep.coordinate} -> ${downloaded.name}")
            } else {
                ctx.log(LogLevel.INFO, "Resolve", "No se pudo obtener ${dep.coordinate} desde repositorios configurados")
            }
        }

        return found
    }

    private fun buildLocalSearchDirs(config: ProjectConfig): List<File> {
        val home = System.getProperty("user.home").orEmpty()
        return listOfNotNull(
            config.appCacheDir.takeIf { it.exists() },
            File(config.projectRoot, "libs").takeIf { it.exists() },
            File(home, ".gradle/caches/modules-2/files-2.1").takeIf { it.exists() },
            File(home, ".m2/repository").takeIf { it.exists() },
            config.androidJar.parentFile?.parentFile?.parentFile?.takeIf { it.exists() }
        ).distinct()
    }

    private fun isExcludedRuntimeDexFile(file: File): Boolean {
        val abs = file.absolutePath
        return file.name.endsWith(".dex.jar") ||
            abs.contains("/nb_javac_dex") ||
            abs.contains("/nb_javac_jars")
    }

    private fun findLocalArtifact(dep: Dependency, searchDirs: List<File>, mavenCacheDir: File): File? {
        val extensions = listOf("aar", "jar")
        var lastErr: String? = null
        val targetNames = extensions.map { ext -> "${dep.artifact}-${dep.version}.$ext" }

        val cachedExact = mavenCacheDir.walkTopDown()
            .filter { it.isFile && !isExcludedRuntimeDexFile(it) && it.name in targetNames }
            .firstOrNull()
        if (cachedExact != null) return cachedExact

        val groupPath = dep.group.replace('.', File.separatorChar)
        for (dir in searchDirs) {
            if (!dir.isDirectory) continue
            for (ext in extensions) {
                val structured = File(dir, "$groupPath/${dep.artifact}/${dep.version}/${dep.artifact}-${dep.version}.$ext")
                if (structured.exists() && structured.length() > 0L) return structured
            }
            val directMatch = dir.walkTopDown()
                .filter { it.isFile && !isExcludedRuntimeDexFile(it) && it.name in targetNames && it.length() > 0L }
                .firstOrNull()
            if (directMatch != null) return directMatch
        }
        return null
    }

    private fun downloadDosifiedArtifact(dep: Dependency, targetDir: File, ctx: BuildContext): File? {
        val groupPath = dep.group.replace('.', '/')
        val bases = listOf(
            "https://dl.google.com/dl/android/maven2",
            "https://repo1.maven.org/maven2"
        )
        val extensions = listOf("aar", "jar")

        var lastErr: String? = null
        for (base in bases) {
            for (ext in extensions) {
                val fileName = "${dep.artifact}-${dep.version}.$ext"
                val urlStr = "$base/$groupPath/${dep.artifact}/${dep.version}/$fileName"
                val outFile = File(targetDir, fileName)
                val ok = try {
                    val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8_000
                        readTimeout = 15_000
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", "JKAPK-Dosifier/2.1")
                    }
                    try {
                        val code = conn.responseCode
                        if (code == HttpURLConnection.HTTP_OK) {
                            outFile.parentFile?.mkdirs()
                            conn.inputStream.use { input ->
                                FileOutputStream(outFile).use { output ->
                                    input.copyTo(output)
                                }
                            }
                            outFile.exists() && outFile.length() > 0L
                        } else {
                            lastErr = "HTTP $code en $urlStr"
                            false
                        }
                    } finally {
                        conn.disconnect()
                    }
                } catch (ex: Throwable) {
                    lastErr = "${ex.javaClass.simpleName}: ${ex.message}"
                    false
                }

                if (ok) return outFile
                if (outFile.exists()) outFile.delete()
            }
        }
        ctx.log(LogLevel.INFO, "Resolve", "Sin respuesta HTTP 200 para ${dep.coordinate} (${lastErr ?: "sin detalle"})")
        return null
    }

    private fun deduplicateArtifacts(files: List<File>, ctx: BuildContext, tag: String): List<File> {
        if (files.size <= 1) return files.distinct()

        val grouped = linkedMapOf<String, MutableList<File>>()
        for (file in files.distinct()) {
            val key = canonicalArtifactKey(file.nameWithoutExtension)
            grouped.getOrPut(key) { mutableListOf() }.add(file)
        }

        val selected = mutableListOf<File>()
        var droppedCount = 0

        for ((key, candidates) in grouped) {
            if (candidates.size == 1) {
                selected.add(candidates.first())
            } else {
                val winner = candidates.maxWithOrNull(
                    Comparator<File> { a, b ->
                        val cmp = compareVersionLists(
                            versionScore(extractVersion(a.nameWithoutExtension)),
                            versionScore(extractVersion(b.nameWithoutExtension))
                        )
                        if (cmp != 0) cmp else a.lastModified().compareTo(b.lastModified())
                    }
                ) ?: candidates.first()
                selected.add(winner)
                val discarded = candidates.filter { it != winner }
                droppedCount += discarded.size
                ctx.log(
                    LogLevel.INFO,
                    "Resolve",
                    "[$tag] Deduplicado '$key': conservado '${winner.name}', omitidos ${discarded.map { it.name }}"
                )
            }
        }

        if (droppedCount > 0) {
            ctx.log(LogLevel.INFO, "Resolve", "[$tag] Total de duplicados omitidos: $droppedCount")
        }
        return selected
    }

    private fun canonicalArtifactKey(baseName: String): String {
        val cleaned = baseName
            .replace(Regex("-(?:android|jvm|desktop|js|wasm|runtime|debug|release)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("-\\d+(?:\\.\\d+)+(?:[-._][A-Za-z0-9]+)*$"), "")
        return cleaned.lowercase()
    }

    private fun extractVersion(baseName: String): String {
        val withoutSuffix = baseName.replace(
            Regex("-(?:android|jvm|desktop|js|wasm|runtime|debug|release)$", RegexOption.IGNORE_CASE),
            ""
        )
        return Regex("-(\\d+(?:\\.\\d+)+(?:[-._][A-Za-z0-9]+)*)$")
            .find(withoutSuffix)?.groupValues?.get(1) ?: "0"
    }

    private fun compareVersionLists(a: List<Int>, b: List<Int>): Int {
        val len = maxOf(a.size, b.size)
        for (i in 0 until len) {
            val va = a.getOrElse(i) { 0 }
            val vb = b.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    private fun versionScore(version: String): List<Int> {
        return Regex("\\d+")
            .findAll(version)
            .mapNotNull { it.value.toIntOrNull() }
            .toList()
            .let { parts ->
                if (parts.isEmpty()) listOf(0)
                else parts.padEndTo(6, 0)
            }
    }

    private fun List<Int>.padEndTo(targetSize: Int, padValue: Int): List<Int> {
        if (size >= targetSize) return this
        return this + List(targetSize - size) { padValue }
    }
}
