package com.palmace.jkapk.app.domain

import java.io.File

enum class LibraryMode(val displayName: String) {
    LOCAL_LIBS("Solo local (libs/)"),
    MAVEN_DOSIFIED("Maven dosificado")
}

enum class ProjectLanguage(val displayName: String) {
    KOTLIN("Kotlin"),
    JAVA("Java")
}

data class ProjectWorkspace(
    val name: String,
    val rootDir: File,
    val packageName: String,
    val language: ProjectLanguage = ProjectLanguage.KOTLIN,
    val minSdk: Int = 24,
    val compileSdk: Int = 34,
    val javaVersion: Int = 17,
    val libraryMode: LibraryMode = LibraryMode.LOCAL_LIBS,
    val dependencies: List<String> = emptyList(),
    val purpose: String = ""
) {
    val configFile: File get() = File(rootDir, "jkapk.json")
    val mainDir: File
        get() {
            val direct = File(rootDir, "src/main")
            if (direct.exists()) return direct
            val appMain = File(rootDir, "app/src/main")
            if (appMain.exists()) return appMain
            return direct
        }
    val kotlinDir: File get() = File(mainDir, "kotlin")
    val javaDir: File get() = File(mainDir, "java")
    val resDir: File get() = File(mainDir, "res")
    val assetsDir: File get() = File(mainDir, "assets")
    val libsDir: File
        get() {
            val direct = File(rootDir, "libs")
            if (direct.exists()) return direct
            val appLibs = File(rootDir, "app/libs")
            if (appLibs.exists()) return appLibs
            return direct
        }
    val manifestFile: File get() = File(mainDir, "AndroidManifest.xml")

    fun saveMetadata() {
        rootDir.mkdirs()
        val json = buildString {
            appendLine("{")
            appendLine("  \"name\": \"${escapeJson(name)}\",")
            appendLine("  \"packageName\": \"${escapeJson(packageName)}\",")
            appendLine("  \"purpose\": \"${escapeJson(purpose)}\",")
            appendLine("  \"language\": \"${language.name}\",")
            appendLine("  \"minSdk\": $minSdk,")
            appendLine("  \"compileSdk\": $compileSdk,")
            appendLine("  \"javaVersion\": $javaVersion,")
            appendLine("  \"libraryMode\": \"${libraryMode.name}\",")
            val depsJson = dependencies.joinToString(", ") { "\"${escapeJson(it)}\"" }
            appendLine("  \"dependencies\": [$depsJson]")
            appendLine("}")
        }
        configFile.writeText(json)
    }

    fun buildAiContextPrompt(userRequest: String = "", existingFiles: List<String> = emptyList()): String {
        val pkgPath = packageName.replace('.', '/')
        val srcRoot = if (language == ProjectLanguage.KOTLIN) "src/main/kotlin/$pkgPath" else "src/main/java/$pkgPath"
        val resolvedPurpose = purpose.ifBlank { "Aplicación Android funcional construida con JKAPK" }
        val resolvedRequest = userRequest.ifBlank {
            "Genera los archivos necesarios para cumplir el propósito del proyecto de forma clara, funcional y lista para compilar."
        }
        val filesBlock = if (existingFiles.isEmpty()) {
            "- $srcRoot/MainActivity.${if (language == ProjectLanguage.KOTLIN) "kt" else "java"}\n" +
                "- src/main/res/layout/activity_main.xml\n" +
                "- src/main/res/values/strings.xml\n" +
                "- src/main/AndroidManifest.xml"
        } else {
            existingFiles.joinToString("\n") { "- $it" }
        }
        val depsBlock = if (dependencies.isEmpty()) "(ninguna aún)" else dependencies.joinToString(", ")

        return """
Estoy desarrollando una aplicación Android en JKAPK (sin Gradle, compilación directa en dispositivo).

### Contexto del proyecto
- Nombre: $name
- Paquete base (packageName): $packageName
- Lenguaje: ${language.displayName} (Java $javaVersion, minSdk $minSdk, compileSdk $compileSdk)
- Propósito del proyecto: $resolvedPurpose
- Modo de librerías: ${libraryMode.name}
- Dependencias actuales: $depsBlock

### Archivos actuales en el árbol
$filesBlock

### Lo que necesito que construyas o modifiques
$resolvedRequest

### Formato obligatorio de entrega (para el Centro de Acopio de JKAPK)
Devuelve cada archivo completo (sin omitir partes con '...') usando exactamente estas marcas para que JKAPK lo ubique automáticamente en el árbol:

=== JKAPK_FILE: $srcRoot/MainActivity.${if (language == ProjectLanguage.KOTLIN) "kt" else "java"} ===
[ROLE: Pantalla principal y flujo]
// código completo aquí
=== END_JKAPK_FILE ===

=== JKAPK_FILE: src/main/res/layout/activity_main.xml ===
[ROLE: Diseño visual de pantalla]
<!-- xml completo aquí -->
=== END_JKAPK_FILE ===

Si necesitas añadir librerías Maven externas (solo si son imprescindibles), inclúyelas al final así:
=== JKAPK_DEPS: MAVEN_DOSIFIED ===
grupo:artefacto:version
=== END_JKAPK_DEPS ===

Reglas técnicas importantes:
1. Usa siempre el paquete `$packageName`.
2. Evita dependencias pesadas de AndroidX/Jetpack si se puede resolver con SDK estándar de Android (`android.app.Activity`, `android.widget.*`) salvo que se pida explícitamente.
3. Si creas nuevas `Activity`, incluye también el `src/main/AndroidManifest.xml` actualizado.
        """.trimIndent()
    }

    companion object {
        private fun escapeJson(value: String): String =
            value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "")

        private fun unescapeJson(value: String): String =
            value.replace("\\n", "\n")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")

        private fun detectImplicitDependencies(rootDir: File, currentDeps: List<String>): List<String> {
            val extras = mutableListOf<String>()
            val hasAppCompat = currentDeps.any { it.startsWith("androidx.appcompat:appcompat:") }
            val hasMaterial = currentDeps.any { it.startsWith("com.google.android.material:material:") }

            if (!hasAppCompat || !hasMaterial) {
                var needsAppCompat = false
                var needsMaterial = false
                val scanRoots = listOf(
                    File(rootDir, "app/src/main"),
                    File(rootDir, "src/main")
                ).filter { it.isDirectory }

                for (base in scanRoots) {
                    for (f in base.walkTopDown()) {
                        if (!f.isFile) continue
                        val ext = f.extension.lowercase()
                        if (ext !in listOf("xml", "java", "kt")) continue
                        val content = runCatching { f.readText() }.getOrDefault("")
                        if (!hasAppCompat && !needsAppCompat &&
                            (content.contains("Theme.AppCompat") ||
                                content.contains("androidx.appcompat.") ||
                                content.contains("AppCompatActivity"))
                        ) {
                            needsAppCompat = true
                        }
                        if (!hasMaterial && !needsMaterial &&
                            (content.contains("Theme.MaterialComponents") ||
                                content.contains("Theme.Material3") ||
                                content.contains("com.google.android.material."))
                        ) {
                            needsMaterial = true
                        }
                        if ((hasAppCompat || needsAppCompat) && (hasMaterial || needsMaterial)) break
                    }
                }
                if (needsAppCompat) extras.add("androidx.appcompat:appcompat:1.6.1")
                if (needsMaterial) extras.add("com.google.android.material:material:1.11.0")
            }
            return (currentDeps + extras).distinct()
        }

        private fun extractDependenciesFromGradle(rootDir: File): List<String> {
            val gradleFiles = listOf(
                File(rootDir, "app/build.gradle"),
                File(rootDir, "app/build.gradle.kts"),
                File(rootDir, "build.gradle"),
                File(rootDir, "build.gradle.kts")
            ).filter { it.exists() && it.isFile }
            val explicit = if (gradleFiles.isEmpty()) {
                emptyList()
            } else {
                val text = gradleFiles.joinToString("\n") { it.readText() }
                Regex("""(?m)^\s*(?!test|androidTest)(?:implementation|api|compileOnly)\s*\(?["']([a-zA-Z0-9_.-]+:[a-zA-Z0-9_.-]+:[^"'\s)]+)["']\)?""")
                    .findAll(text)
                    .map { it.groupValues[1].trim() }
                    .filterNot { it.contains('$') }
                    .distinct()
                    .toList()
            }
            return detectImplicitDependencies(rootDir, explicit)
        }

        private fun inferExternalWorkspace(rootDir: File): ProjectWorkspace? {
            val candidateMains = listOf(
                File(rootDir, "src/main"),
                File(rootDir, "app/src/main")
            )
            val mainFolder = candidateMains.firstOrNull { it.exists() && it.isDirectory }
            val manifestCandidates = listOfNotNull(
                mainFolder?.let { File(it, "AndroidManifest.xml") },
                File(rootDir, "src/main/AndroidManifest.xml"),
                File(rootDir, "app/src/main/AndroidManifest.xml"),
                File(rootDir, "AndroidManifest.xml")
            ).filter { it.exists() && it.isFile }

            val gradleCandidates = listOf(
                File(rootDir, "app/build.gradle"),
                File(rootDir, "app/build.gradle.kts"),
                File(rootDir, "build.gradle"),
                File(rootDir, "build.gradle.kts")
            ).filter { it.exists() && it.isFile }

            if (mainFolder == null && manifestCandidates.isEmpty() && gradleCandidates.isEmpty()) {
                return null
            }

            val manifestText = manifestCandidates.firstOrNull()?.readText().orEmpty()
            val gradleText = gradleCandidates.joinToString("\n") { it.readText() }

            val pkgFromManifest = Regex("""package\s*=\s*["']([a-zA-Z0-9_.]+)["']""")
                .find(manifestText)?.groupValues?.get(1)
            val pkgFromGradle = Regex("""applicationId\s*[=]?\s*["']([a-zA-Z0-9_.]+)["']""")
                .find(gradleText)?.groupValues?.get(1)

            val sanitizedSlug = rootDir.name.lowercase()
                .replace(Regex("[^a-z0-9]+"), ".")
                .trim('.')
                .ifBlank { "imported" }
            val fallbackPkg = if ('.' in sanitizedSlug) sanitizedSlug else "com.palmace.$sanitizedSlug"
            val packageName = pkgFromManifest ?: pkgFromGradle ?: fallbackPkg

            val allFiles = rootDir.walkTopDown().filter { it.isFile }.toList()
            val javaCount = allFiles.count { it.extension.equals("java", ignoreCase = true) }
            val ktCount = allFiles.count { it.extension.equals("kt", ignoreCase = true) }
            val language = if (javaCount > ktCount) ProjectLanguage.JAVA else ProjectLanguage.KOTLIN

            val minSdk = Regex("""minSdk(?:Version)?\s*[=]?\s*(\d+)""")
                .find(gradleText)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("""android:minSdkVersion\s*=\s*["'](\d+)["']""")
                    .find(manifestText)?.groupValues?.get(1)?.toIntOrNull()
                ?: 24

            val targetOrCompileSdk = Regex("""compileSdk(?:Version)?\s*[=]?\s*(\d+)""")
                .find(gradleText)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("""targetSdk(?:Version)?\s*[=]?\s*(\d+)""")
                    .find(gradleText)?.groupValues?.get(1)?.toIntOrNull()
                ?: 34

            val created = ProjectWorkspace(
                name = rootDir.name,
                rootDir = rootDir,
                packageName = packageName,
                language = language,
                minSdk = minSdk,
                compileSdk = targetOrCompileSdk,
                javaVersion = 17,
                libraryMode = LibraryMode.LOCAL_LIBS,
                dependencies = extractDependenciesFromGradle(rootDir),
                purpose = "Proyecto importado automáticamente (${language.displayName})"
            )
            created.saveMetadata()
            return created
        }

        fun loadFromDir(rootDir: File): ProjectWorkspace? {
            if (!rootDir.exists() || !rootDir.isDirectory) return null
            val metaFile = File(rootDir, "jkapk.json")
            if (!metaFile.exists()) return inferExternalWorkspace(rootDir)

            val raw = metaFile.readText()
            fun extractString(key: String, default: String): String =
                Regex("\"$key\"\\s*:\\s*\"((?:[^\\\"]|\\.)*)\"").find(raw)?.groupValues?.get(1)
                    ?.let { unescapeJson(it) } ?: default
            fun extractInt(key: String, default: Int): Int =
                Regex("\"$key\"\\s*:\\s*(\\d+)").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: default

            val language = runCatching {
                ProjectLanguage.valueOf(extractString("language", "KOTLIN").uppercase())
            }.getOrDefault(ProjectLanguage.KOTLIN)

            val libraryMode = runCatching {
                LibraryMode.valueOf(extractString("libraryMode", "LOCAL_LIBS").uppercase())
            }.getOrDefault(LibraryMode.LOCAL_LIBS)

            val depsMatch = Regex("\"dependencies\"\\s*:\\s*\\[(.*?)\\]", RegexOption.DOT_MATCHES_ALL)
                .find(raw)?.groupValues?.get(1).orEmpty()
            val parsedDeps = Regex("\"([^\"]+)\"").findAll(depsMatch)
                .map { it.groupValues[1].trim() }
                .filter { it.isNotEmpty() }
                .toList()
            val dependencies = detectImplicitDependencies(
                rootDir,
                parsedDeps.ifEmpty { extractDependenciesFromGradle(rootDir) }
            )

            val ws = ProjectWorkspace(
                name = extractString("name", rootDir.name),
                rootDir = rootDir,
                packageName = extractString("packageName", "com.example.app"),
                language = language,
                minSdk = extractInt("minSdk", 24),
                compileSdk = extractInt("compileSdk", 34),
                javaVersion = extractInt("javaVersion", 17),
                libraryMode = libraryMode,
                dependencies = dependencies,
                purpose = extractString("purpose", "")
            )
            if (dependencies != parsedDeps && dependencies.isNotEmpty()) {
                ws.saveMetadata()
            }
            return ws
        }
    }
}
