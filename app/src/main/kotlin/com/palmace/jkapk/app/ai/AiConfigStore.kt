package com.palmace.jkapk.app.ai

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AiConfigStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("ai_chat_config_prefs", Context.MODE_PRIVATE)

    private val _configFlow = MutableStateFlow(loadConfig())
    val config: StateFlow<AiChatConfig> = _configFlow.asStateFlow()

    fun currentConfig(): AiChatConfig = _configFlow.value

    fun loadConfig(): AiChatConfig {
        val activeProviderId = prefs.getString(KEY_ACTIVE_PROVIDER, AiProvider.GEMINI.id) ?: AiProvider.GEMINI.id
        val activeProvider = AiProvider.values().find { it.id == activeProviderId } ?: AiProvider.GEMINI

        val geminiKey = prefs.getString(KEY_GEMINI_KEY, "") ?: ""
        val geminiModel = prefs.getString(KEY_GEMINI_MODEL, AiProvider.GEMINI.defaultModel) ?: AiProvider.GEMINI.defaultModel

        val deepSeekKey = prefs.getString(KEY_DEEPSEEK_KEY, "") ?: ""
        val deepSeekModel = prefs.getString(KEY_DEEPSEEK_MODEL, AiProvider.DEEPSEEK.defaultModel) ?: AiProvider.DEEPSEEK.defaultModel

        val ollamaUrl = prefs.getString(KEY_OLLAMA_URL, "http://127.0.0.1:11434") ?: "http://127.0.0.1:11434"
        val ollamaModel = prefs.getString(KEY_OLLAMA_MODEL, AiProvider.OLLAMA.defaultModel) ?: AiProvider.OLLAMA.defaultModel

        val includeCtx = prefs.getBoolean(KEY_INCLUDE_CONTEXT, true)

        return AiChatConfig(
            activeProvider = activeProvider,
            geminiConfig = AiProviderConfig(AiProvider.GEMINI, geminiKey, geminiModel),
            deepSeekConfig = AiProviderConfig(AiProvider.DEEPSEEK, deepSeekKey, deepSeekModel),
            ollamaConfig = AiProviderConfig(AiProvider.OLLAMA, "", ollamaModel, ollamaUrl),
            includeProjectContext = includeCtx
        )
    }

    fun saveConfig(config: AiChatConfig) {
        prefs.edit().apply {
            putString(KEY_ACTIVE_PROVIDER, config.activeProvider.id)
            putString(KEY_GEMINI_KEY, config.geminiConfig.apiKey)
            putString(KEY_GEMINI_MODEL, config.geminiConfig.model)
            putString(KEY_DEEPSEEK_KEY, config.deepSeekConfig.apiKey)
            putString(KEY_DEEPSEEK_MODEL, config.deepSeekConfig.model)
            putString(KEY_OLLAMA_URL, config.ollamaConfig.baseUrl)
            putString(KEY_OLLAMA_MODEL, config.ollamaConfig.model)
            putBoolean(KEY_INCLUDE_CONTEXT, config.includeProjectContext)
            apply()
        }
        _configFlow.value = config
    }

    fun setActiveProvider(provider: AiProvider) {
        val next = _configFlow.value.copy(activeProvider = provider)
        saveConfig(next)
    }

    fun updateProviderConfig(providerConfig: AiProviderConfig) {
        val updated = _configFlow.value.updatedProviderConfig(providerConfig)
        saveConfig(updated)
    }

    fun setIncludeProjectContext(include: Boolean) {
        val next = _configFlow.value.copy(includeProjectContext = include)
        saveConfig(next)
    }

    companion object {
        private const val KEY_ACTIVE_PROVIDER = "active_provider"
        private const val KEY_GEMINI_KEY = "gemini_api_key"
        private const val KEY_GEMINI_MODEL = "gemini_model"
        private const val KEY_DEEPSEEK_KEY = "deepseek_api_key"
        private const val KEY_DEEPSEEK_MODEL = "deepseek_model"
        private const val KEY_OLLAMA_URL = "ollama_base_url"
        private const val KEY_OLLAMA_MODEL = "ollama_model"
        private const val KEY_INCLUDE_CONTEXT = "include_project_context"
    }
}
