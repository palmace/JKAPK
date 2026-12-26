package com.palmace.jkapk.app.ai

data class OllamaConfig(
    val baseUrl: String = "http://127.0.0.1:11434",
    val model: String = "qwen2.5-coder:7b",
    val connectTimeoutMs: Int = 5_000,
    val readTimeoutMs: Int = 60_000,
    val keepAlive: String = "5m"
)

data class OllamaMessage(
    val role: String,
    val content: String
)

data class OllamaChatResult(
    val ok: Boolean,
    val content: String,
    val error: String? = null
)
