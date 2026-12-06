package com.palmace.jkapk.app.domain

enum class StagingRole(val icon: String, val label: String) {
    MAIN_FLOW("🧩", "Pantalla principal y lógica"),
    SCREEN_UI("🎨", "Diseño visual de pantalla"),
    TEXTS_AND_DATA("📝", "Textos, colores y datos"),
    CONFIG_AND_LIBS("⚙️", "Configuración y librerías"),
    UNKNOWN("📄", "Pieza sin ubicar")
}

data class AiStagingFileItem(
    val id: String,
    val title: String,
    val declaredPath: String? = null,
    val suggestedPath: String? = null,
    val assignedPath: String? = null,
    val role: StagingRole = StagingRole.UNKNOWN,
    val content: String,
    val existsInProject: Boolean = false,
    val selected: Boolean = true
) {
    val effectivePath: String?
        get() = assignedPath?.takeIf { it.isNotBlank() }
            ?: suggestedPath?.takeIf { it.isNotBlank() }
            ?: declaredPath?.takeIf { it.isNotBlank() }
}

data class AiStagingBundle(
    val items: List<AiStagingFileItem> = emptyList(),
    val suggestedDependencies: List<String> = emptyList(),
    val usedExplicitPattern: Boolean = false
)
