package com.palmace.jkapk.app.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

open class AiChatClient(private val configStore: AiConfigStore? = null) {
    constructor() : this(null)

    open suspend fun sendMessage(
        config: AiChatConfig,
        history: List<AiChatMessage>,
        userPrompt: String,
        currentAttachments: List<AiAttachment>,
        extraContext: String? = null
    ): AiChatResult = withContext(Dispatchers.IO) {
        val providerCfg = config.activeConfig()

        when (providerCfg.provider) {
            AiProvider.OLLAMA -> {
                val ollamaConfig = OllamaConfig(
                    baseUrl = providerCfg.baseUrl.ifBlank { "http://127.0.0.1:11434" },
                    model = providerCfg.model.ifBlank { AiProvider.OLLAMA.defaultModel },
                    readTimeoutMs = 120_000
                )
                val client = OllamaClient(ollamaConfig)
                val messages = buildOllamaMessages(history, userPrompt, currentAttachments, extraContext)

                val result = client.chat(messages)
                if (result.ok) {
                    AiChatResult.Success(
                        text = result.content,
                        provider = AiProvider.OLLAMA,
                        model = providerCfg.model.ifBlank { AiProvider.OLLAMA.defaultModel },
                        reasoningContent = null
                    )
                } else {
                    AiChatResult.Error(result.error ?: "Error desconocido en Ollama local")
                }
            }

            AiProvider.GEMINI -> {
                val apiKey = providerCfg.apiKey.trim()
                if (apiKey.isBlank()) {
                    return@withContext AiChatResult.Error("Proveedor Gemini requiere clave API.")
                }
                val model = providerCfg.model.trim().ifEmpty { AiProvider.GEMINI.defaultModel }
                val baseUrl = providerCfg.baseUrl.trim().ifEmpty { "https://generativelanguage.googleapis.com" }
                    .trimEnd('/')
                callGemini(
                    apiKey = apiKey,
                    baseUrl = baseUrl,
                    model = model,
                    history = history,
                    userPrompt = userPrompt,
                    currentAttachments = currentAttachments,
                    extraContext = extraContext
                )
            }

            AiProvider.DEEPSEEK -> {
                val apiKey = providerCfg.apiKey.trim()
                if (apiKey.isBlank()) {
                    return@withContext AiChatResult.Error("Proveedor DeepSeek requiere clave API.")
                }
                val model = providerCfg.model.trim().ifEmpty { AiProvider.DEEPSEEK.defaultModel }
                val baseUrl = providerCfg.baseUrl.trim().ifEmpty { "https://api.deepseek.com" }
                    .trimEnd('/')
                callDeepSeek(
                    apiKey = apiKey,
                    baseUrl = baseUrl,
                    model = model,
                    history = history,
                    userPrompt = userPrompt,
                    currentAttachments = currentAttachments,
                    extraContext = extraContext
                )
            }
        }
    }

    open suspend fun sendMessage(
        history: List<AiChatMessage>,
        userPrompt: String,
        attachments: List<AiAttachment>,
        extraContext: String? = null
    ): AiChatResult {
        val dummyConfig = configStore?.currentConfig() ?: AiChatConfig()
        return sendMessage(dummyConfig, history, userPrompt, attachments, extraContext)
    }

    private fun buildOllamaMessages(
        history: List<AiChatMessage>,
        userPrompt: String,
        currentAttachments: List<AiAttachment>,
        extraContext: String?
    ): List<OllamaMessage> {
        val messages = mutableListOf<OllamaMessage>()
        if (!extraContext.isNullOrBlank()) {
            messages.add(OllamaMessage("system", "Contexto de JKAPK / logs:\n$extraContext"))
        }
        history.forEach { msg ->
            val role = when (msg.role) {
                AiMessageRole.USER -> "user"
                AiMessageRole.ASSISTANT -> "assistant"
                AiMessageRole.SYSTEM -> "system"
            }
            messages.add(OllamaMessage(role, formatMessageWithAttachments(msg.content, msg.attachments, false)))
        }
        messages.add(OllamaMessage("user", formatMessageWithAttachments(userPrompt, currentAttachments, true)))
        return messages
    }

    private fun formatMessageWithAttachments(
        text: String,
        attachments: List<AiAttachment>,
        isCurrent: Boolean
    ): String {
        if (attachments.isEmpty()) return text
        val label = if (isCurrent) "Adjunto actual" else "Adjunto"
        val atts = attachments.joinToString("\n") {
            "[$label: ${it.displayName}]\n${it.textPreview ?: ""}"
        }
        return if (text.isBlank()) atts else "$text\n\n$atts"
    }

    private fun callGemini(
        apiKey: String,
        baseUrl: String,
        model: String,
        history: List<AiChatMessage>,
        userPrompt: String,
        currentAttachments: List<AiAttachment>,
        extraContext: String?
    ): AiChatResult {
        val encodedModel = URLEncoder.encode(model, "UTF-8")
        val endpoint = "$baseUrl/v1beta/models/$encodedModel:generateContent"

        val contents = JSONArray()
        history.forEach { msg ->
            if (msg.role == AiMessageRole.SYSTEM) return@forEach
            val role = if (msg.role == AiMessageRole.ASSISTANT) "model" else "user"
            val text = formatMessageWithAttachments(msg.content, msg.attachments, false)
            contents.put(
                JSONObject()
                    .put("role", role)
                    .put("parts", JSONArray().put(JSONObject().put("text", text)))
            )
        }

        val currentText = formatMessageWithAttachments(userPrompt, currentAttachments, true)
        contents.put(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", currentText)))
        )

        val payload = JSONObject().put("contents", contents)
        if (!extraContext.isNullOrBlank()) {
            payload.put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", "Contexto de JKAPK / logs:\n$extraContext"))
                )
            )
        }

        val response = postJson(
            urlStr = endpoint,
            body = payload.toString(),
            headers = mapOf("x-goog-api-key" to apiKey),
            readTimeoutMs = 90_000
        )

        return when (response) {
            is HttpResult.Failure -> AiChatResult.Error(response.message)
            is HttpResult.Success -> {
                try {
                    val json = JSONObject(response.body)
                    val candidates = json.optJSONArray("candidates")
                    val first = candidates?.optJSONObject(0)
                    val parts = first?.optJSONObject("content")?.optJSONArray("parts")
                    val text = buildString {
                        if (parts != null) {
                            for (i in 0 until parts.length()) {
                                val partText = parts.optJSONObject(i)?.optString("text", "") ?: ""
                                if (partText.isNotEmpty()) {
                                    if (isNotEmpty()) append('\n')
                                    append(partText)
                                }
                            }
                        }
                    }
                    if (text.isBlank()) {
                        AiChatResult.Error("Gemini devolvió una respuesta vacía.")
                    } else {
                        AiChatResult.Success(
                            text = text,
                            provider = AiProvider.GEMINI,
                            model = model,
                            reasoningContent = null
                        )
                    }
                } catch (e: Exception) {
                    AiChatResult.Error("Error parseando respuesta de Gemini: ${e.message}")
                }
            }
        }
    }

    private fun callDeepSeek(
        apiKey: String,
        baseUrl: String,
        model: String,
        history: List<AiChatMessage>,
        userPrompt: String,
        currentAttachments: List<AiAttachment>,
        extraContext: String?
    ): AiChatResult {
        val chatUrl = if (baseUrl.endsWith("/v1")) "$baseUrl/chat/completions" else "$baseUrl/v1/chat/completions"

        val messages = JSONArray()
        if (!extraContext.isNullOrBlank()) {
            messages.put(
                JSONObject()
                    .put("role", "system")
                    .put("content", "Contexto de JKAPK / logs:\n$extraContext")
            )
        }
        history.forEach { msg ->
            val role = when (msg.role) {
                AiMessageRole.USER -> "user"
                AiMessageRole.ASSISTANT -> "assistant"
                AiMessageRole.SYSTEM -> "system"
            }
            messages.put(
                JSONObject()
                    .put("role", role)
                    .put("content", formatMessageWithAttachments(msg.content, msg.attachments, false))
            )
        }
        messages.put(
            JSONObject()
                .put("role", "user")
                .put("content", formatMessageWithAttachments(userPrompt, currentAttachments, true))
        )

        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", false)

        val response = postJson(
            urlStr = chatUrl,
            body = payload.toString(),
            headers = mapOf("Authorization" to "Bearer $apiKey"),
            readTimeoutMs = 90_000
        )

        return when (response) {
            is HttpResult.Failure -> AiChatResult.Error(response.message)
            is HttpResult.Success -> {
                try {
                    val json = JSONObject(response.body)
                    val choices = json.optJSONArray("choices")
                    val messageObj = choices?.optJSONObject(0)?.optJSONObject("message")
                    val text = messageObj?.optString("content", "") ?: ""
                    val reasoning = messageObj?.optString("reasoning_content", "")
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
                    if (text.isBlank()) {
                        AiChatResult.Error("DeepSeek devolvió una respuesta vacía.")
                    } else {
                        AiChatResult.Success(
                            text = text,
                            provider = AiProvider.DEEPSEEK,
                            model = model,
                            reasoningContent = reasoning
                        )
                    }
                } catch (e: Exception) {
                    AiChatResult.Error("Error parseando respuesta de DeepSeek: ${e.message}")
                }
            }
        }
    }

    private sealed interface HttpResult {
        data class Success(val code: Int, val body: String) : HttpResult
        data class Failure(val message: String) : HttpResult
    }

    private fun postJson(
        urlStr: String,
        body: String,
        headers: Map<String, String>,
        readTimeoutMs: Int
    ): HttpResult {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(urlStr)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = readTimeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(body)
                writer.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { it.readText() }
            } ?: ""

            if (code in 200..299) {
                HttpResult.Success(code, text)
            } else {
                val apiError = try {
                    val errJson = JSONObject(text)
                    errJson.optJSONObject("error")?.optString("message")
                        ?: errJson.optString("message").ifBlank { text.take(300) }
                } catch (_: Exception) {
                    text.take(300)
                }
                HttpResult.Failure("HTTP $code: ${apiError.ifBlank { "Error de red" }}")
            }
        } catch (e: Exception) {
            HttpResult.Failure("Error de conexión: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }
}
