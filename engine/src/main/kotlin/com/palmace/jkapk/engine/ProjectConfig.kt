package com.palmace.jkapk.engine

import java.io.File

enum class BuildMode {
    RECENT_CHANGES,
    FULL_REBUILD
}

enum class LibraryDosageMode {
    LOCAL_LIBS,
    MAVEN_DOSIFIED
}

enum class JavaVersion(val release: String) {
    JAVA_11("11"),
    JAVA_17("17"),
    JAVA_21("21")
}

data class ProjectConfig(
    val projectName: String,
    val projectRoot: File,
    val javaSourceDirs: List<File>,
    val kotlinSourceDirs: List<File>,
    val resourceDir: File?,
    val assetDir: File?,
    val libsDirs: List<File> = emptyList(),
    val manifestFile: File,
    val packageName: String,
    val compileSdk: Int,
    val minSdk: Int,
    val buildOutputDir: File,
    val appCacheDir: File = File(""),
    val javaVersion: JavaVersion = JavaVersion.JAVA_17,
    val androidJar: File = File(""),
    val aapt2Binary: File? = null,
    val signingConfig: SigningConfig? = null,
    val internalBinDirs: List<File> = emptyList(),
    val libraryMode: LibraryDosageMode = LibraryDosageMode.LOCAL_LIBS,
    val dependencies: List<Dependency> = emptyList(),
    val buildMode: BuildMode = BuildMode.RECENT_CHANGES
)
