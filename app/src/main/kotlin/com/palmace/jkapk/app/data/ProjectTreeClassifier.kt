package com.palmace.jkapk.app.data

import com.palmace.jkapk.app.domain.ProjectLanguage
import com.palmace.jkapk.app.domain.ProjectWorkspace
import com.palmace.jkapk.app.domain.SemanticProjectTree
import com.palmace.jkapk.app.domain.SemanticTreeGroup
import com.palmace.jkapk.app.domain.SemanticTreeItem
import com.palmace.jkapk.app.domain.StagingRole

class ProjectTreeClassifier {

    fun classify(workspace: ProjectWorkspace, entries: List<ProjectFileEntry>): SemanticProjectTree {
        val pkgPath = workspace.packageName.replace('.', '/')
        val ext = if (workspace.language == ProjectLanguage.KOTLIN) "kt" else "java"
        val srcDir = if (workspace.language == ProjectLanguage.KOTLIN) {
            "src/main/kotlin/$pkgPath"
        } else {
            "src/main/java/$pkgPath"
        }

        val classifiedItems = entries.map { entry ->
            val role = roleForEntry(entry.relativePath)
            val friendlyTitle = friendlyTitleFor(entry, role)
            val friendlySubtitle = friendlySubtitleFor(entry, role)
            SemanticTreeItem(
                entry = entry,
                role = role,
                friendlyTitle = friendlyTitle,
                friendlySubtitle = friendlySubtitle
            )
        }

        val orderedRoles = listOf(
            StagingRole.MAIN_FLOW to Triple(
                "Pantallas y lógica de la app",
                "Qué hace cada pantalla, botones y reglas del proyecto",
                "$srcDir/NuevaPantalla.$ext"
            ),
            StagingRole.SCREEN_UI to Triple(
                "Diseño visual de pantallas",
                "Cómo se ven acomodados los textos, campos, botones y fondos",
                "src/main/res/layout/pantalla_nueva.xml"
            ),
            StagingRole.TEXTS_AND_DATA to Triple(
                "Textos, colores y datos",
                "Palabras visibles, colores y archivos de apoyo del proyecto",
                "src/main/res/values/strings.xml"
            ),
            StagingRole.CONFIG_AND_LIBS to Triple(
                "Identidad, permisos y librerías",
                "Nombre/paquete de la app, permisos y librerías externas",
                "src/main/AndroidManifest.xml"
            )
        )

        val groups = orderedRoles.mapNotNull { (role, meta) ->
            val matching = classifiedItems.filter { it.role == role }
            if (matching.isEmpty()) return@mapNotNull null
            SemanticTreeGroup(
                role = role,
                icon = role.icon,
                title = meta.first,
                description = meta.second,
                defaultTargetPath = meta.third,
                items = matching
            )
        }

        val leftover = classifiedItems.filter { item ->
            groups.none { grp -> grp.role == item.role }
        }
        val finalGroups = if (leftover.isNotEmpty()) {
            groups + SemanticTreeGroup(
                role = StagingRole.UNKNOWN,
                icon = StagingRole.UNKNOWN.icon,
                title = "Otros archivos del proyecto",
                description = "Archivos adicionales detectados en la carpeta",
                defaultTargetPath = "$srcDir/Extra.$ext",
                items = leftover
            )
        } else {
            groups
        }

        val purposeText = workspace.purpose.trim().ifBlank {
            "Propósito aún no definido (puedes indicarlo para orientar mejor a la IA)"
        }

        return SemanticProjectTree(
            projectName = workspace.name,
            purposeSummary = purposeText,
            groups = finalGroups
        )
    }

    fun roleForEntry(relativePath: String): StagingRole {
        val p = relativePath.replace('\\', '/').lowercase()
        return when {
            p == "src/main/androidmanifest.xml" || p == "jkapk.json" || p.startsWith("libs/") ->
                StagingRole.CONFIG_AND_LIBS
            p.startsWith("src/main/res/layout/") || p.startsWith("src/main/res/drawable/") ->
                StagingRole.SCREEN_UI
            p.startsWith("src/main/res/values/") || p.startsWith("src/main/assets/") ->
                StagingRole.TEXTS_AND_DATA
            p.startsWith("src/main/kotlin/") || p.startsWith("src/main/java/") ->
                StagingRole.MAIN_FLOW
            else -> StagingRole.UNKNOWN
        }
    }

    private fun friendlyTitleFor(entry: ProjectFileEntry, role: StagingRole): String {
        val lowerName = entry.file.name.lowercase()
        return when {
            lowerName.startsWith("mainactivity.") -> "Pantalla principal y reglas del juego"
            role == StagingRole.MAIN_FLOW -> "Pantalla o lógica adicional"
            lowerName == "activity_main.xml" -> "Vista y acomodo de la pantalla principal"
            role == StagingRole.SCREEN_UI && lowerName.endsWith(".xml") && entry.relativePath.contains("/layout/") ->
                "Vista y acomodo de pantalla"
            role == StagingRole.SCREEN_UI -> "Adorno, color o gráfico visual"
            lowerName == "strings.xml" -> "Textos, títulos y mensajes visibles"
            lowerName == "colors.xml" -> "Paleta de colores de la app"
            role == StagingRole.TEXTS_AND_DATA -> "Datos y recursos de texto"
            lowerName == "androidmanifest.xml" -> "Permisos y pantalla inicial de arranque"
            lowerName == "jkapk.json" -> "Propósito, paquete y librerías del proyecto"
            else -> entry.file.name
        }
    }

    private fun friendlySubtitleFor(entry: ProjectFileEntry, role: StagingRole): String {
        val sizeKb = ((entry.sizeBytes + 1023) / 1024).coerceAtLeast(1)
        return "${role.label} · ${sizeKb} KB"
    }
}
