package com.palmace.jkapk.app.data

import com.palmace.jkapk.app.domain.AiStagingBundle
import com.palmace.jkapk.app.domain.AiStagingFileItem
import com.palmace.jkapk.app.domain.StagingRole
import java.util.UUID

class AiStagingParser {

    private val blockRegex = Regex(
        """===\s*JKAPK_FILE:\s*([^\n=]+?)\s*===\s*\n(.*?)\n===\s*END_JKAPK_FILE\s*===""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )

    private val depsRegex = Regex(
        """===\s*JKAPK_DEPS(?::[^\n=]+)?\s*===\s*\n(.*?)\n===\s*END_JKAPK_DEPS\s*===""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )

    private val roleLineRegex = Regex("""^\s*\[ROLE:\s*([^\]]+)\]\s*\n""", RegexOption.IGNORE_CASE)

    private val fencedBlockRegex = Regex(
        """```([a-zA-Z0-9_-]*)\s*\n(.*?)\n```""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )

    fun parse(rawText: String): AiStagingBundle {
        val cleaned = rawText.replace("\r\n", "\n").replace("\r", "\n").trim()
        if (cleaned.isEmpty()) return AiStagingBundle()

        val deps = extractDependencies(cleaned)
        val explicitMatches = blockRegex.findAll(cleaned).toList()

        if (explicitMatches.isNotEmpty()) {
            val items = explicitMatches.mapIndexed { idx, match ->
                val rawPath = match.groupValues[1].trim().replace("\\", "/")
                var body = match.groupValues[2]
                var parsedRole: StagingRole? = null

                val roleMatch = roleLineRegex.find(body)
                if (roleMatch != null) {
                    parsedRole = mapRoleText(roleMatch.groupValues[1])
                    body = body.removeRange(roleMatch.range)
                }

                val inferredRole = parsedRole ?: inferRoleFromPathOrContent(rawPath, body)
                val shortTitle = rawPath.substringAfterLast('/').ifBlank { "Archivo_${idx + 1}" }

                AiStagingFileItem(
                    id = UUID.randomUUID().toString(),
                    title = shortTitle,
                    declaredPath = rawPath,
                    suggestedPath = rawPath,
                    assignedPath = rawPath,
                    role = inferredRole,
                    content = body.trimEnd() + "\n"
                )
            }
            return AiStagingBundle(
                items = items,
                suggestedDependencies = deps,
                usedExplicitPattern = true
            )
        }

        val fenceMatches = fencedBlockRegex.findAll(cleaned).toList()
        if (fenceMatches.isNotEmpty()) {
            val items = fenceMatches.mapIndexedNotNull { idx, match ->
                val langHint = match.groupValues[1].trim().lowercase()
                val body = match.groupValues[2].trim()
                if (body.isEmpty()) return@mapIndexedNotNull null

                val pathHint = extractPathHintFromCode(body, langHint)
                val role = inferRoleFromPathOrContent(pathHint ?: "", body, langHint)
                val title = pathHint?.substringAfterLast('/')
                    ?: inferClassOrResourceTitle(body, langHint, idx + 1)

                AiStagingFileItem(
                    id = UUID.randomUUID().toString(),
                    title = title,
                    declaredPath = pathHint,
                    suggestedPath = null,
                    assignedPath = null,
                    role = role,
                    content = body + "\n"
                )
            }
            return AiStagingBundle(
                items = items,
                suggestedDependencies = deps,
                usedExplicitPattern = false
            )
        }

        val pathHint = extractPathHintFromCode(cleaned, "")
        val role = inferRoleFromPathOrContent(pathHint ?: "", cleaned, "")
        val title = pathHint?.substringAfterLast('/') ?: inferClassOrResourceTitle(cleaned, "", 1)
        return AiStagingBundle(
            items = listOf(
                AiStagingFileItem(
                    id = UUID.randomUUID().toString(),
                    title = title,
                    declaredPath = pathHint,
                    suggestedPath = null,
                    assignedPath = null,
                    role = role,
                    content = cleaned + "\n"
                )
            ),
            suggestedDependencies = deps,
            usedExplicitPattern = false
        )
    }

    private fun extractDependencies(text: String): List<String> {
        val found = mutableListOf<String>()
        for (m in depsRegex.findAll(text)) {
            m.groupValues[1].lineSequence()
                .map { it.trim().removePrefix("-").removePrefix("*").trim() }
                .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("//") }
                .forEach { found += it }
        }
        return found.distinct()
    }

    private fun mapRoleText(text: String): StagingRole {
        val norm = text.lowercase()
        return when {
            "pantalla principal" in norm || "flujo" in norm || "lógica" in norm || "logica" in norm -> StagingRole.MAIN_FLOW
            "diseño" in norm || "diseno" in norm || "layout" in norm || "visual" in norm -> StagingRole.SCREEN_UI
            "texto" in norm || "string" in norm || "dato" in norm || "color" in norm -> StagingRole.TEXTS_AND_DATA
            "config" in norm || "manifest" in norm || "librer" in norm || "dep" in norm -> StagingRole.CONFIG_AND_LIBS
            else -> StagingRole.UNKNOWN
        }
    }

    private fun extractPathHintFromCode(code: String, langHint: String): String? {
        val firstLines = code.lineSequence().take(4).joinToString("\n")
        val commentPath = Regex("""(?://|<!--|/\*)\s*(?:file:|ruta:|path:)?\s*(src/[^\s*]+|AndroidManifest\.xml|jkapk\.json)""", RegexOption.IGNORE_CASE)
            .find(firstLines)?.groupValues?.get(1)
        if (!commentPath.isNullOrBlank()) return commentPath.trim()

        if (langHint == "json" && "\"packageName\"" in code && "\"language\"" in code) {
            return "jkapk.json"
        }
        if ("<manifest" in code && "<application" in code) {
            return "src/main/AndroidManifest.xml"
        }
        return null
    }

    private fun inferClassOrResourceTitle(code: String, langHint: String, index: Int): String {
        val ktClass = Regex("""\b(?:class|object|interface|enum\s+class)\s+([A-Za-z_][A-Za-z0-9_]*)""").find(code)?.groupValues?.get(1)
        if (ktClass != null) {
            val ext = if (langHint == "java") "java" else "kt"
            return "$ktClass.$ext"
        }
        if ("<resources" in code && "<string" in code) return "strings.xml"
        if ("<resources" in code && "<color" in code) return "colors.xml"
        if (langHint == "xml" || code.trimStart().startsWith("<")) return "layout_pieza_$index.xml"
        return "Fragmento_$index.${if (langHint.isNotBlank()) langHint else "kt"}"
    }

    private fun inferRoleFromPathOrContent(path: String, content: String, langHint: String = ""): StagingRole {
        val p = path.lowercase()
        return when {
            p.endsWith("androidmanifest.xml") || p.endsWith("jkapk.json") || "/libs/" in p -> StagingRole.CONFIG_AND_LIBS
            "/res/layout/" in p || "/res/drawable/" in p || "/res/mipmap/" in p -> StagingRole.SCREEN_UI
            "/res/values/" in p || "/assets/" in p -> StagingRole.TEXTS_AND_DATA
            "/kotlin/" in p || "/java/" in p || langHint in setOf("kt", "kotlin", "java") -> StagingRole.MAIN_FLOW
            "<manifest" in content -> StagingRole.CONFIG_AND_LIBS
            "<resources" in content -> StagingRole.TEXTS_AND_DATA
            "<LinearLayout" in content || "<RelativeLayout" in content || "<ConstraintLayout" in content || "<FrameLayout" in content || "<ScrollView" in content -> StagingRole.SCREEN_UI
            "class " in content || "fun " in content -> StagingRole.MAIN_FLOW
            else -> StagingRole.UNKNOWN
        }
    }
}
