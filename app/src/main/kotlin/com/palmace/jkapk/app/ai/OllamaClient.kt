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

class OllamaClient(
    private val config: OllamaConfig = OllamaConfig()
) {
    private fun normalizedBaseUrl(): String = config.baseUrl.trim().trimEnd('/')

    suspend fun listModels(): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = openConnection("${normalizedBaseUrl()}/api/tags", "GET")
            try {
                val code = conn.responseCode
                val body = readStream(conn, code >= 400)
                if (code !in 200..299) {
                    error("Ollama /api/tags HTTP $code: $body")
                }
                val root = JSONObject(body)
                val arr = root.optJSONArray("models") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val name = arr.optJSONObject(i)?.optString("name").orEmpty()
                        if (name.isNotBlank()) add(name)
                    }
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun chat(messages: List<OllamaMessage>): OllamaChatResult = withContext(Dispatchers.IO) {
        runCatching {
            val url = URL("${normalizedBaseUrl()}/api/chat")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = config.connectTimeoutMs
                readTimeout = config.readTimeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
            }

            val payload = JSONObject().apply {
                put("model", config.model)
                put("stream", false)
                put("keep_alive", config.keepAlive)
                val jMsgs = JSONArray()
                for (m in messages) {
                    jMsgs.put(JSONObject().put("role", m.role).put("content", m.content))
                }
                put("messages", jMsgs)
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }

            val code = conn.responseCode
            val responseBody = readStream(conn, code >= 400)
            if (code !in 200..299) {
                return@runCatching OllamaChatResult(false, "", "Ollama HTTP $code: $responseBody")
            }

            val root = JSONObject(responseBody)
            val messageObj = root.optJSONObject("message")
            val content = messageObj?.optString("content") ?: root.optString("response", "")
            OllamaChatResult(true, content, null)
        }.getOrElse { throwable ->
            OllamaChatResult(false, "", throwable.message ?: "Error desconocido conectando a Ollama")
        }
    }

    private fun openConnection(urlStr: String, method: String): HttpURLConnection {
        val url = URL(urlStr)
        return (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = config.connectTimeoutMs
            readTimeout = config.readTimeoutMs
            setRequestProperty("Accept", "application/json")
        }
    }

    private fun readStream(conn: HttpURLConnection, isError: Boolean): String {
        val stream = if (isError) conn.errorStream else conn.inputStream
        if (stream == null) return ""
        return BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
            val sb = StringBuilder()
            var line: String? = reader.readLine()
            while (line != null) {
                sb.append(line).append('\n')
                line = reader.readLine()
            }
            sb.toString().trim()
        }
    }
}
