package com.palmace.jkapk.app.data

import com.palmace.jkapk.app.domain.AiStagingBundle
import com.palmace.jkapk.app.domain.AiStagingFileItem
import com.palmace.jkapk.app.domain.ProjectLanguage
import com.palmace.jkapk.app.domain.ProjectWorkspace
import com.palmace.jkapk.app.domain.StagingRole
import java.io.File

class SmartPlacementResolver {

    fun resolveAll(
        bundle: AiStagingBundle,
        workspace: ProjectWorkspace,
        forceRealignPackageAndPath: Boolean = false
    ): AiStagingBundle {
        val resolvedItems = bundle.items.map { item ->
            resolveItem(item, workspace, forceRealignPackageAndPath)
        }
        return bundle.copy(items = resolvedItems)
    }

    fun resolveItem(
        item: AiStagingFileItem,
        workspace: ProjectWorkspace,
        forceRealignPackageAndPath: Boolean = false
    ): AiStagingFileItem {
        val pkgPath = workspace.packageName.replace('.', '/')
        val srcRoot = if (workspace.language == ProjectLanguage.KOTLIN) {
            "src/main/kotlin/$pkgPath"
        } else {
            "src/main/java/$pkgPath"
        }
        val defaultExt = if (workspace.language == ProjectLanguage.KOTLIN) "kt" else "java"

        var targetPath = normalizeDeclaredPath(
            rawPath = if (forceRealignPackageAndPath) null else (item.assignedPath ?: item.declaredPath ?: item.suggestedPath),
            srcRoot = srcRoot,
            defaultExt = defaultExt
        )

        if (targetPath == null && forceRealignPackageAndPath) {
            val baseName = (item.declaredPath ?: item.suggestedPath ?: item.title)
                .substringAfterLast('/')
                .substringBeforeLast('.')
                .ifBlank { null }
            val inferred = inferTargetPathFromContent(item.content, baseName ?: item.title, srcRoot, defaultExt)
            targetPath = if (inferred.startsWith("src/main/kotlin/") || inferred.startsWith("src/main/java/")) {
                val fileName = inferred.substringAfterLast('/')
                "$srcRoot/$fileName"
            } else {
                inferred
            }
        }

        if (targetPath == null) {
            targetPath = inferTargetPathFromContent(item.content, item.title, srcRoot, defaultExt)
        }

        var content = item.content
        if (targetPath.startsWith("src/main/kotlin/") || targetPath.startsWith("src/main/java/")) {
            content = alignPackageToWorkspace(content, workspace.packageName, forceRealignPackageAndPath)
        }

        val role = when {
            targetPath.endsWith("AndroidManifest.xml") || targetPath.endsWith("jkapk.json") || targetPath.startsWith("libs/") ->
                StagingRole.CONFIG_AND_LIBS
            targetPath.startsWith("src/main/res/layout/") || targetPath.startsWith("src/main/res/drawable/") ->
                StagingRole.SCREEN_UI
            targetPath.startsWith("src/main/res/values/") || targetPath.startsWith("src/main/assets/") ->
                StagingRole.TEXTS_AND_DATA
            targetPath.startsWith("src/main/kotlin/") || targetPath.startsWith("src/main/java/") ->
                StagingRole.MAIN_FLOW
            item.role != StagingRole.UNKNOWN -> item.role
            else -> StagingRole.MAIN_FLOW
        }

        val exists = File(workspace.rootDir, targetPath).exists()
        val cleanTitle = targetPath.substringAfterLast('/')

        return item.copy(
            title = cleanTitle,
            suggestedPath = targetPath,
            assignedPath = if (forceRealignPackageAndPath) targetPath else (item.assignedPath ?: targetPath),
            role = role,
            content = content,
            existsInProject = exists
        )
    }

    private fun normalizeDeclaredPath(
        rawPath: String?,
        srcRoot: String,
        defaultExt: String
    ): String? {
        if (rawPath.isNullOrBlank()) return null
        val cleaned = rawPath.trim().replace("\\", "/").removePrefix("./").removePrefix("/")

        if (cleaned.startsWith("src/main/") || cleaned == "AndroidManifest.xml" || cleaned == "jkapk.json" || cleaned.startsWith("libs/")) {
            return if (cleaned == "AndroidManifest.xml") "src/main/AndroidManifest.xml" else cleaned
        }
        if (cleaned.startsWith("res/")) {
            return "src/main/$cleaned"
        }
        if (cleaned.endsWith(".kt") || cleaned.endsWith(".java")) {
            val fileName = cleaned.substringAfterLast('/')
            return "$srcRoot/$fileName"
        }
        if (cleaned.endsWith(".xml")) {
            val fileName = cleaned.substringAfterLast('/')
            return if (fileName.startsWith("strings") || fileName.startsWith("colors") || fileName.startsWith("styles")) {
                "src/main/res/values/$fileName"
            } else {
                "src/main/res/layout/$fileName"
            }
        }
        return "$srcRoot/${cleaned.substringAfterLast('/')}.$defaultExt"
    }

    private fun inferTargetPathFromContent(
        content: String,
        title: String,
        srcRoot: String,
        defaultExt: String
    ): String {
        val trimmed = content.trimStart()
        if ("<manifest" in trimmed) {
            return "src/main/AndroidManifest.xml"
        }
        if ("<resources" in trimmed) {
            val fileName = if ("<color" in trimmed && "<string" !in trimmed) "colors.xml" else "strings.xml"
            return "src/main/res/values/$fileName"
        }
        if (trimmed.startsWith("<")) {
            val rawBase = title.substringBeforeLast('.').lowercase().replace(Regex("[^a-z0-9_]"), "_")
            val layoutName = if (rawBase.startsWith("activity_") || rawBase.startsWith("item_") || rawBase.startsWith("layout_")) {
                rawBase
            } else {
                "layout_${rawBase.ifBlank { "custom_view" }}"
            }
            return "src/main/res/layout/$layoutName.xml"
        }

        val declaredName = Regex("""\b(?:class|object|interface)\s+([A-Za-z_][A-Za-z0-9_]*)""")
            .find(content)?.groupValues?.get(1)
        val ext = if ("public class " in content && "fun " !in content) "java" else defaultExt
        val fileName = if (declaredName != null) "$declaredName.$ext" else "MainActivity.$ext"
        return "$srcRoot/$fileName"
    }

    private fun alignPackageToWorkspace(
        content: String,
        targetPackage: String,
        forceAlign: Boolean
    ): String {
        val pkgRegex = Regex("""(?m)^(\s*package\s+)([a-zA-Z0-9_.]+)(\s*;?\s*)$""")
        val match = pkgRegex.find(content) ?: return content
        val currentPkg = match.groupValues[2]
        if (currentPkg == targetPackage) return content
        val isGeneric = currentPkg.startsWith("com.example") || currentPkg.startsWith("org.example") || currentPkg.isBlank()
        if (forceAlign || isGeneric) {
            return pkgRegex.replaceFirst(content, "${match.groupValues[1]}$targetPackage${match.groupValues[3]}")
        }
        return content
    }
}
