package com.palmace.jkapk.app.ai

import android.content.Context
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class AiChatController(
    private val scope: CoroutineScope,
    private val configStore: AiConfigStore,
    private val chatClient: AiChatClient = UnifiedAiChatClient(),
    private val projectContextProvider: (() -> String?)? = null,
    private val appContext: Context? = null
) {
    private val historyDir: File? by lazy {
        appContext?.let { ctx ->
            File(ctx.filesDir, "hiai_chat_history").apply { mkdirs() }
        }
    }

    private val _uiState = MutableStateFlow(buildInitialUiState(configStore.currentConfig()))
    val uiState: StateFlow<AiChatUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            configStore.config.collect { cfg ->
                val loaded = loadPersistedMessages(cfg.activeProvider)
                val recap = buildRecapSummary(cfg.activeProvider, loaded)
                _uiState.update { state ->
                    val activeCfg = cfg.activeConfig()
                    val mergedMessages = if (loaded.isNotEmpty()) loaded else state.messages
                    state.copy(
                        activeProvider = cfg.activeProvider,
                        activeModel = activeCfg.model.ifEmpty { cfg.activeProvider.defaultModel },
                        messages = mergedMessages,
                        recapSummary = recap,
                        hasApiKeyConfigured = !activeCfg.provider.requiresApiKey || activeCfg.apiKey.isNotBlank()
                    )
                }
            }
        }
    }

    fun selectProvider(provider: AiProvider) {
        configStore.setActiveProvider(provider)
        val loaded = loadPersistedMessages(provider)
        val recap = buildRecapSummary(provider, loaded)
        val cfg = configStore.currentConfig()
        val activeCfg = cfg.configFor(provider)
        _uiState.update {
            it.copy(
                activeProvider = provider,
                activeModel = activeCfg.model.ifEmpty { provider.defaultModel },
                messages = loaded,
                recapSummary = recap,
                hasApiKeyConfigured = !activeCfg.provider.requiresApiKey || activeCfg.apiKey.isNotBlank(),
                errorMessage = null
            )
        }
    }

    fun saveConfig(updated: AiChatConfig) {
        configStore.setActiveProvider(updated.activeProvider)
        configStore.updateProviderConfig(updated.geminiConfig)
        configStore.updateProviderConfig(updated.deepSeekConfig)
        configStore.updateProviderConfig(updated.ollamaConfig)
        configStore.setIncludeProjectContext(updated.includeProjectContext)
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun onDraftChange(newDraft: String) {
        _uiState.update { it.copy(draftInput = newDraft, errorMessage = null) }
        appContext?.getSharedPreferences("jkapk_session", android.content.Context.MODE_PRIVATE)
            ?.edit()
            ?.putString("chat_draft_input", newDraft)
            ?.apply()
    }

    fun setLoadingAttachment(loading: Boolean) {
        _uiState.update { it.copy(isLoadingAttachment = loading) }
    }

    fun addAttachment(attachment: AiAttachment) {
        _uiState.update {
            it.copy(
                pendingAttachments = it.pendingAttachments + attachment,
                isLoadingAttachment = false,
                errorMessage = null
            )
        }
    }

    fun clearAttachments() {
        _uiState.update { it.copy(pendingAttachments = emptyList()) }
    }

    fun hasExternalBackup(): Boolean = AiBackupManager.hasBackup()

    fun discardExternalBackup() {
        AiBackupManager.deleteBackup()
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun restoreExternalBackup(): Boolean {
        val restored = AiBackupManager.loadAllProviders { arr, provider ->
            deserializeMessages(arr, provider)
        }
        if (restored.values.all { it.isEmpty() }) return false

        for ((provider, msgs) in restored) {
            if (msgs.isNotEmpty()) {
                val file = historyFileFor(provider)
                if (file != null) {
                    runCatching {
                        file.writeText(serializeMessages(msgs).toString(), Charsets.UTF_8)
                    }
                }
            }
        }
        val active = _uiState.value.activeProvider
        val activeMsgs = restored[active].orEmpty().ifEmpty {
            restored.values.firstOrNull { it.isNotEmpty() }.orEmpty()
        }
        _uiState.update { it.copy(messages = activeMsgs, errorMessage = null) }
        return true
    }

    fun clearChat(keepExternalBackup: Boolean) {
        if (!keepExternalBackup) {
            AiBackupManager.deleteBackup()
        }
        clearChat()
    }

    fun clearChat() {
        val provider = _uiState.value.activeProvider
        deletePersistedMessages(provider)
        _uiState.update {
            it.copy(
                messages = emptyList(),
                recapSummary = null,
                errorMessage = null
            )
        }
    }

    fun exportCurrentChat(): File? {
        val state = _uiState.value
        val dir = historyDir ?: return null
        val outFile = File(dir, "export_${state.activeProvider.id}_${System.currentTimeMillis()}.json")
        return runCatching {
            val payload = JSONObject()
                .put("provider", state.activeProvider.id)
                .put("model", state.activeModel)
                .put("recap", state.recapSummary ?: JSONObject.NULL)
                .put("messages", serializeMessages(state.messages))
            outFile.writeText(payload.toString(2), Charsets.UTF_8)
            outFile
        }.getOrNull()
    }

    fun importTranscriptText(rawText: String, sourceLabel: String = "importado"): Int {
        val clean = rawText.trim()
        if (clean.isEmpty()) return 0
        val provider = _uiState.value.activeProvider
        val parsedMessages = parseImportedPayload(clean, provider, sourceLabel)
        if (parsedMessages.isEmpty()) return 0
        val merged = (_uiState.value.messages + parsedMessages).takeLast(80)
        persistMessages(provider, merged)
        _uiState.update {
            it.copy(
                messages = merged,
                recapSummary = buildRecapSummary(provider, merged),
                errorMessage = null
            )
        }
        return parsedMessages.size
    }

    fun requestRecap() {
        val state = _uiState.value
        val recapText = buildRecapSummary(state.activeProvider, state.messages)
            ?: "Aún no hay mensajes guardados en ${state.activeProvider.displayName} para recapitular."
        _uiState.update { it.copy(recapSummary = recapText, errorMessage = null) }
        if (state.messages.isNotEmpty() && state.hasApiKeyConfigured && !state.isSending) {
            sendMessage(
                overridePrompt = "Recapitula brevemente los acuerdos, avances y puntos pendientes de nuestra conversación previa en JKAPK y dime por dónde seguimos."
            )
        }
    }

    fun regenerateLastResponse() {
        val current = _uiState.value
        if (current.isSending || current.isLoadingAttachment) return

        val lastUserIdx = current.messages.indexOfLast { it.role == AiMessageRole.USER }
        if (lastUserIdx == -1) return

        val targetUserMsg = current.messages[lastUserIdx]
        val prompt = targetUserMsg.content.trim()
        val atts = targetUserMsg.attachments
        if (prompt.isBlank() && atts.isEmpty()) return

        val trimmed = current.messages.take(lastUserIdx)
        val provider = current.activeProvider
        persistMessages(provider, trimmed)

        _uiState.update {
            it.copy(
                messages = trimmed,
                pendingAttachments = atts,
                errorMessage = null
            )
        }
        sendMessage(overridePrompt = prompt.ifBlank { null })
    }

    fun sendMessage(overridePrompt: String? = null) {
        val currentState = _uiState.value
        if (currentState.isSending || currentState.isLoadingAttachment) return

        val attachmentsToSend = currentState.pendingAttachments
        val basePrompt = (overridePrompt ?: currentState.draftInput).trim()
        val promptToSend = when {
            basePrompt.isNotEmpty() -> basePrompt
            attachmentsToSend.isNotEmpty() -> ""
            else -> return
        }

        val rawCfg = configStore.currentConfig()
        val hasImageAttachment = attachmentsToSend.any { it.isImage }
        val fallbackToGemini = rawCfg.activeProvider == AiProvider.DEEPSEEK &&
            hasImageAttachment &&
            rawCfg.geminiConfig.apiKey.isNotBlank()
        val cfg = if (fallbackToGemini) {
            rawCfg.copy(activeProvider = AiProvider.GEMINI)
        } else {
            rawCfg
        }
        val activeCfg = cfg.activeConfig()
        if (activeCfg.provider.requiresApiKey && activeCfg.apiKey.isBlank()) {
            _uiState.update {
                it.copy(
                    hasApiKeyConfigured = false,
                    errorMessage = "Configura primero la API key de ${cfg.activeProvider.displayName}."
                )
            }
            return
        }

        val userMessage = AiChatMessage(
            id = UUID.randomUUID().toString(),
            role = AiMessageRole.USER,
            content = promptToSend,
            provider = cfg.activeProvider,
            model = activeCfg.model,
            attachments = attachmentsToSend
        )

        val previousHistory = currentState.messages
        val updatedWithUser = previousHistory + userMessage
        persistMessages(cfg.activeProvider, updatedWithUser)

        _uiState.update {
            it.copy(
                messages = updatedWithUser,
                pendingAttachments = emptyList(),
                draftInput = if (overridePrompt == null) "" else it.draftInput,
                isSending = true,
                errorMessage = null
            )
        }

        val recapCtx = currentState.recapSummary?.takeIf { previousHistory.isNotEmpty() }?.let {
            "Recapitulación de conversación previa guardada:\n$it"
        }
        val otherProvider = if (cfg.activeProvider == AiProvider.GEMINI) AiProvider.DEEPSEEK else AiProvider.GEMINI
        val crossCtx = if (cfg.includeProjectContext) {
            buildRecapSummary(otherProvider, loadPersistedMessages(otherProvider))?.let {
                "Contexto reciente con ${otherProvider.displayName}:\n$it"
            }
        } else {
            null
        }
        val projCtx = if (cfg.includeProjectContext) projectContextProvider?.invoke() else null
        val stateDirective = buildString {
            append("Estado dinámico del turno: ")
            if (attachmentsToSend.isNotEmpty()) {
                append("hay ${attachmentsToSend.size} adjunto(s) en este envío; analiza primero el contenido del adjunto y responde a lo pedido. ")
            } else {
                append("sin adjuntos nuevos en este envío; responde al tema real del mensaje del usuario. ")
            }
            if (projCtx != null) {
                append("El contexto de proyecto adjunto es solo de referencia opcional: no lo fuerces si la consulta trata de otro tema o de un archivo ajeno.")
            }
        }
        val extraCtx = listOfNotNull(stateDirective, projCtx, recapCtx, crossCtx).joinToString("\n\n").ifBlank { null }

        scope.launch {
            val historyWithCurrentTurn = _uiState.value.messages
            val historyForApi = if (historyWithCurrentTurn.lastOrNull()?.id == userMessage.id) {
                historyWithCurrentTurn.dropLast(1)
            } else {
                previousHistory
            }
            val effectiveExtraCtx = if (fallbackToGemini) {
                val notice = "Aviso de sistema: Este envío con imagen se procesa por Gemini. Responde directamente a lo que se ve en la imagen y a la petición del usuario, sin preámbulos genéricos ni frases entre paréntesis pidiendo aclaraciones."
                if (extraCtx.isNullOrBlank()) notice else "$notice\n\n$extraCtx"
            } else if (rawCfg.activeProvider == AiProvider.DEEPSEEK && hasImageAttachment) {
                val notice = "Aviso de sistema: DeepSeek no procesa píxeles de imagen y no hay API key de Gemini configurada para redirigir."
                if (extraCtx.isNullOrBlank()) notice else "$notice\n\n$extraCtx"
            } else {
                extraCtx
            }
            val result = chatClient.sendMessage(
                config = cfg,
                history = historyForApi,
                userPrompt = promptToSend,
                extraContext = effectiveExtraCtx,
                currentAttachments = attachmentsToSend
            )

            result.onSuccess { reply ->
                val assistantMessage = AiChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = AiMessageRole.ASSISTANT,
                    content = reply.text,
                    provider = reply.provider,
                    model = reply.model,
                    reasoningContent = reply.reasoningContent
                )
                val finalHistory = _uiState.value.messages + assistantMessage
                val targetHistoryProvider = rawCfg.activeProvider
                val mergedHistory = if (targetHistoryProvider != cfg.activeProvider) {
                    loadPersistedMessages(targetHistoryProvider) + assistantMessage
                } else {
                    finalHistory
                }
                persistMessages(targetHistoryProvider, mergedHistory)
                _uiState.update {
                    it.copy(
                        messages = mergedHistory,
                        recapSummary = buildRecapSummary(targetHistoryProvider, mergedHistory),
                        isSending = false,
                        errorMessage = if (fallbackToGemini) {
                            "DeepSeek no admite imágenes: enviado por Gemini (${activeCfg.model})."
                        } else if (rawCfg.activeProvider == AiProvider.DEEPSEEK && hasImageAttachment) {
                            "DeepSeek no admite imágenes y falta API key de Gemini."
                        } else {
                            null
                        }
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSending = false,
                        errorMessage = err.toString() ?: "Error al comunicarse con ${cfg.activeProvider.displayName}"
                    )
                }
            }
        }
    }

    private fun buildInitialUiState(cfg: AiChatConfig): AiChatUiState {
        val activeCfg = cfg.activeConfig()
        val loaded = loadPersistedMessages(cfg.activeProvider)
        return AiChatUiState(
            activeProvider = cfg.activeProvider,
            activeModel = activeCfg.model.ifEmpty { cfg.activeProvider.defaultModel },
            messages = loaded,
            pendingAttachments = emptyList(),
            recapSummary = buildRecapSummary(cfg.activeProvider, loaded),
            draftInput = "",
            isSending = false,
            errorMessage = null,
            hasApiKeyConfigured = !activeCfg.provider.requiresApiKey || activeCfg.apiKey.isNotBlank()
        )
    }

    private fun historyFileFor(provider: AiProvider): File? =
        historyDir?.let { File(it, "history_${provider.id}.json") }

    private fun serializeMessages(messages: List<AiChatMessage>): JSONArray {
        val arr = JSONArray()
        for (m in messages.takeLast(80)) {
            val attArr = JSONArray()
            for (a in m.attachments) {
                attArr.put(
                    JSONObject()
                        .put("id", a.id)
                        .put("displayName", a.displayName)
                        .put("mimeType", a.mimeType)
                        .put("isImage", a.isImage)
                        .put("textPreview", a.textPreview ?: JSONObject.NULL)
                        .put("base64Data", a.base64Data ?: JSONObject.NULL)
                        .put("sizeBytes", a.sizeBytes)
                )
            }
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("role", m.role.name)
                    .put("content", m.content)
                    .put("provider", m.provider?.id ?: JSONObject.NULL)
                    .put("model", m.model ?: JSONObject.NULL)
                    .put("reasoningContent", m.reasoningContent ?: JSONObject.NULL)
                    .put("timestampMs", m.timestampMs)
                    .put("attachments", attArr)
            )
        }
        return arr
    }

    private fun deserializeMessages(arr: JSONArray, fallbackProvider: AiProvider): List<AiChatMessage> {
        val out = mutableListOf<AiChatMessage>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val roleStr = obj.optString("role", "USER")
            val role = runCatching { AiMessageRole.valueOf(roleStr) }.getOrDefault(AiMessageRole.USER)
            val atts = mutableListOf<AiAttachment>()
            val attArr = obj.optJSONArray("attachments")
            if (attArr != null) {
                for (j in 0 until attArr.length()) {
                    val aObj = attArr.optJSONObject(j) ?: continue
                    atts.add(
                        AiAttachment(
                            id = aObj.optString("id", UUID.randomUUID().toString()),
                            displayName = aObj.optString("displayName", "adjunto"),
                            mimeType = aObj.optString("mimeType", "application/octet-stream"),
                            isImage = aObj.optBoolean("isImage", false),
                            textPreview = aObj.opt("textPreview")?.takeIf { it != JSONObject.NULL }?.toString()?.takeIf { it.isNotEmpty() },
                            base64Data = aObj.optString("base64Data", "").takeIf { it.isNotEmpty() },
                            sizeBytes = aObj.optLong("sizeBytes", 0L)
                        )
                    )
                }
            }
            out.add(
                AiChatMessage(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    role = role,
                    content = obj.optString("content", ""),
                    provider = AiProvider.fromId(obj.optString("provider", fallbackProvider.id)),
                    model = obj.optString("model", "").takeIf { it.isNotEmpty() },
                    reasoningContent = if (obj.isNull("reasoningContent")) null else obj.optString("reasoningContent", "").trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) },
                    attachments = atts,
                    timestampMs = obj.optLong("timestampMs", 0L)
                )
            )
        }
        return out
    }

    private fun parseImportedPayload(
        rawText: String,
        provider: AiProvider,
        sourceLabel: String
    ): List<AiChatMessage> {
        if (rawText.startsWith("{") || rawText.startsWith("[")) {
            val jsonResult = runCatching {
                val msgArray = if (rawText.startsWith("[")) {
                    JSONArray(rawText)
                } else {
                    JSONObject(rawText).optJSONArray("messages")
                }
                if (msgArray != null && msgArray.length() > 0) {
                    deserializeMessages(msgArray, provider)
                } else {
                    emptyList()
                }
            }.getOrDefault(emptyList())
            if (jsonResult.isNotEmpty()) return jsonResult
        }

        val chunks = rawText.split(Regex("\\n\\s*\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (chunks.isEmpty()) return emptyList()
        return listOf(
            AiChatMessage(
                id = UUID.randomUUID().toString(),
                role = AiMessageRole.USER,
                content = "Contexto importado ($sourceLabel):\n" + chunks.take(12).joinToString("\n\n---\n\n") { it.take(1500) },
                provider = provider,
                model = configStore.currentConfig().configFor(provider).model
            )
        )
    }

    private fun persistMessages(provider: AiProvider, messages: List<AiChatMessage>) {
        val file = historyFileFor(provider) ?: return
        runCatching {
            file.writeText(serializeMessages(messages).toString(), Charsets.UTF_8)
        }
        AiBackupManager.saveAllProviders(
            loader = { p -> if (p == provider) messages else loadPersistedMessages(p) },
            serialize = { list -> serializeMessages(list) }
        )
    }

    private fun loadPersistedMessages(provider: AiProvider): List<AiChatMessage> {
        val file = historyFileFor(provider) ?: return emptyList()
        if (!file.exists()) return emptyList()
        return runCatching {
            deserializeMessages(JSONArray(file.readText(Charsets.UTF_8)), provider)
        }.getOrDefault(emptyList())
    }

    private fun deletePersistedMessages(provider: AiProvider) {
        historyFileFor(provider)?.let { if (it.exists()) it.delete() }
    }

    private fun buildRecapSummary(provider: AiProvider, messages: List<AiChatMessage>): String? {
        if (messages.isEmpty()) return null
        val recent = messages.takeLast(8)
        val lines = recent.map { m ->
            val who = if (m.role == AiMessageRole.USER) "Tú" else provider.displayName
            val clean = m.content.replace("\n", " ").trim().take(120)
            "• $who: $clean"
        }
        return "Record (${provider.displayName}, ${messages.size} msgs):\n" + lines.joinToString("\n")
    }
}
