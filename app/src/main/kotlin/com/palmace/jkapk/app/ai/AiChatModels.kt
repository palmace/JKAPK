package com.palmace.jkapk.app.ai

enum class AiProvider(
    val id: String,
    val displayName: String,
    val defaultModel: String,
    val requiresApiKey: Boolean = true
) {
    GEMINI("gemini", "Gemini (Google)", "gemini-3.5-flash-lite", true),
    DEEPSEEK("deepseek", "DeepSeek", "deepseek-chat", true),
    OLLAMA("ollama", "Ollama (Local)", "qwen2.5-coder:7b", false);

    companion object {
        fun fromId(id: String?): AiProvider {
            return values().find { it.id.equals(id, ignoreCase = true) } ?: GEMINI
        }
    }
}

enum class AiMessageRole {
    USER, ASSISTANT, SYSTEM
}

data class AiProviderConfig(
    val provider: AiProvider,
    val apiKey: String = "",
    val model: String = provider.defaultModel,
    val baseUrl: String = if (provider == AiProvider.OLLAMA) "http://127.0.0.1:11434" else ""
)

data class AiChatMessage(
    val id: String = java.util.UUID.randomUUID().toString(),
    val role: AiMessageRole,
    val content: String,
    val provider: AiProvider? = null,
    val model: String? = null,
    val reasoningContent: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val attachments: List<AiAttachment> = emptyList()
) {
    val isUser: Boolean get() = role == AiMessageRole.USER
    val text: String get() = content
}

data class AiAttachment(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String = "archivo",
    val displayName: String = name,
    val mimeType: String = "text/plain",
    val isImage: Boolean = false,
    val sizeBytes: Long = 0L,
    val textPreview: String? = null,
    val base64Data: String? = null
)

data class AiChatConfig(
    val activeProvider: AiProvider = AiProvider.GEMINI,
    val geminiConfig: AiProviderConfig = AiProviderConfig(provider = AiProvider.GEMINI),
    val deepSeekConfig: AiProviderConfig = AiProviderConfig(provider = AiProvider.DEEPSEEK),
    val ollamaConfig: AiProviderConfig = AiProviderConfig(provider = AiProvider.OLLAMA),
    val includeProjectContext: Boolean = true
) {
    fun configFor(provider: AiProvider): AiProviderConfig = when (provider) {
        AiProvider.GEMINI -> geminiConfig
        AiProvider.DEEPSEEK -> deepSeekConfig
        AiProvider.OLLAMA -> ollamaConfig
    }

    fun updatedProviderConfig(updated: AiProviderConfig): AiChatConfig = when (updated.provider) {
        AiProvider.GEMINI -> copy(geminiConfig = updated)
        AiProvider.DEEPSEEK -> copy(deepSeekConfig = updated)
        AiProvider.OLLAMA -> copy(ollamaConfig = updated)
    }

    fun activeConfig(): AiProviderConfig = configFor(activeProvider)
}

data class AiChatUiState(
    val activeProvider: AiProvider = AiProvider.GEMINI,
    val activeModel: String = AiProvider.GEMINI.defaultModel,
    val messages: List<AiChatMessage> = emptyList(),
    val recapSummary: String? = null,
    val draftInput: String = "",
    val pendingAttachments: List<AiAttachment> = emptyList(),
    val isLoadingAttachment: Boolean = false,
    val isSending: Boolean = false,
    val hasApiKeyConfigured: Boolean = false,
    val errorMessage: String? = null
)

data class AiChatReply(
    val text: String,
    val provider: AiProvider,
    val model: String,
    val reasoningContent: String? = null
) {
    val content: String get() = text
}

sealed interface AiChatResult {
    data class Success(
        val text: String,
        val provider: AiProvider,
        val model: String,
        val reasoningContent: String? = null
    ) : AiChatResult {
        val content: String get() = text
        // Propiedad puente para que reply.text / reply.provider / reply.model funcionen en MainActivity
        val reply: Success get() = this
    }

    data class Error(val message: String) : AiChatResult

    fun <R> fold(onSuccess: (Success) -> R, onFailure: (String) -> R): R = when (this) {
        is Success -> onSuccess(this)
        is Error -> onFailure(message)
    }

    fun onSuccess(action: (Success) -> Unit): AiChatResult {
        if (this is Success) action(this)
        return this
    }

    fun onFailure(action: (String) -> Unit): AiChatResult {
        if (this is Error) action(message)
        return this
    }
}

typealias UnifiedAiChatClient = AiChatClient

fun isZipAttachment(name: String, mime: String): Boolean {
    return name.endsWith(".zip", true) || mime.contains("zip", true)
}

fun extractZipSummaryForAi(bytes: ByteArray, name: String): String {
    return "Contenido del archivo ZIP $name (${bytes.size} bytes)"
}
