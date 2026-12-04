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
    val dependencies: List<String> = emptyList()
) {
    val configFile: File get() = File(rootDir, "jkapk.json")
    val mainDir: File get() = File(rootDir, "src/main")
    val kotlinDir: File get() = File(mainDir, "kotlin")
    val javaDir: File get() = File(mainDir, "java")
    val resDir: File get() = File(mainDir, "res")
    val assetsDir: File get() = File(mainDir, "assets")
    val libsDir: File get() = File(rootDir, "libs")
    val manifestFile: File get() = File(mainDir, "AndroidManifest.xml")

    fun saveMetadata() {
        rootDir.mkdirs()
        val json = buildString {
            appendLine("{")
            appendLine("  \"name\": \"${escapeJson(name)}\",")
            appendLine("  \"packageName\": \"${escapeJson(packageName)}\",")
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

    companion object {
        private fun escapeJson(value: String): String =
            value.replace("\\", "\\\\").replace("\"", "\\\"")

        fun loadFromDir(rootDir: File): ProjectWorkspace? {
            if (!rootDir.exists() || !rootDir.isDirectory) return null
            val metaFile = File(rootDir, "jkapk.json")
            if (!metaFile.exists()) return null

            val raw = metaFile.readText()
            fun extractString(key: String, default: String): String =
                Regex("\"$key\"\\s*:\\s*\"([^\"]*)\"").find(raw)?.groupValues?.get(1) ?: default
            fun extractInt(key: String, default: Int): Int =
                Regex("\"$key\"\\s*:\\s*(\\d+)").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: default

            val language = runCatching {
                ProjectLanguage.valueOf(extractString("language", "KOTLIN").uppercase())
            }.getOrDefault(ProjectLanguage.KOTLIN)

            val libraryMode = runCatching {
                LibraryMode.valueOf(extractString("libraryMode", "LOCAL_LIBS").uppercase())
            }.getOrDefault(LibraryMode.LOCAL_LIBS)

            val depsMatch = Regex("\"dependencies\"\\s*:\\s*\\[(.*?)\\]", RegexOption.DOT_MATCHES_ALL).find(raw)?.groupValues?.get(1).orEmpty()
            val dependencies = Regex("\"([^\"]+)\"").findAll(depsMatch).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()

            return ProjectWorkspace(
                name = extractString("name", rootDir.name),
                rootDir = rootDir,
                packageName = extractString("packageName", "com.example.app"),
                language = language,
                minSdk = extractInt("minSdk", 24),
                compileSdk = extractInt("compileSdk", 34),
                javaVersion = extractInt("javaVersion", 17),
                libraryMode = libraryMode,
                dependencies = dependencies
            )
        }
    }
}
