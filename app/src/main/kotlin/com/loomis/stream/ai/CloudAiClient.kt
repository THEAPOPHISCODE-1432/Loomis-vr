package com.loomis.stream.ai

import java.net.HttpURLConnection
import java.net.URL

/**
 * Real HTTPS client for OpenAI Chat Completions and Google Gemini generateContent APIs.
 * Sends credentials strictly in HTTP headers (`Authorization` / `x-goog-api-key`), never in URLs or logs.
 */
class CloudAiClient {
    @Volatile private var activeConn: HttpURLConnection? = null
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        val conn = activeConn
        activeConn = null
        if (conn != null) {
            Thread({ runCatching { conn.disconnect() } }, "loomis-http-cancel").apply { isDaemon = true }.start()
        }
    }

    fun callOpenAi(
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        imageBase64Jpeg: String? = null,
        maxTokens: Int = 320,
    ): AiResponse {
        val start = System.currentTimeMillis()
        if (apiKey.isBlank()) {
            return AiResponse("", AiBackend.OPENAI, 0L, error = "OpenAI API key is not configured")
        }
        val body = CloudAiProtocol.buildOpenAiBody(model, systemPrompt, userPrompt, imageBase64Jpeg, maxTokens)
        return postJson(
            url = CloudAiProtocol.OPENAI_ENDPOINT,
            headers = mapOf("Authorization" to "Bearer ${apiKey.trim()}"),
            body = body,
            backend = AiBackend.OPENAI,
            startedAt = start,
            parser = CloudAiProtocol::parseOpenAiText,
        )
    }

    fun callGemini(
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        imageBase64Jpeg: String? = null,
        maxTokens: Int = 640,
    ): AiResponse {
        val start = System.currentTimeMillis()
        if (apiKey.isBlank()) {
            return AiResponse("", AiBackend.GEMINI, 0L, error = "Gemini API key is not configured")
        }
        val useDisableThinking = model.contains("2.5", ignoreCase = true)
        val body = CloudAiProtocol.buildGeminiBody(systemPrompt, userPrompt, imageBase64Jpeg, maxTokens, disableThinking = useDisableThinking)
        return postJson(
            url = CloudAiProtocol.geminiEndpoint(model),
            headers = mapOf("x-goog-api-key" to apiKey.trim()),
            body = body,
            backend = AiBackend.GEMINI,
            startedAt = start,
            parser = CloudAiProtocol::parseGeminiText,
        )
    }

    private fun postJson(
        url: String,
        headers: Map<String, String>,
        body: String,
        backend: AiBackend,
        startedAt: Long,
        parser: (String) -> String?,
    ): AiResponse {
        var conn: HttpURLConnection? = null
        cancelled = false
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 30_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            activeConn = conn
            if (cancelled) {
                runCatching { conn.disconnect() }
                return AiResponse("", backend, System.currentTimeMillis() - startedAt, error = "Cancelled")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val elapsed = System.currentTimeMillis() - startedAt
            if (code !in 200..299) {
                val msg = CloudAiProtocol.parseErrorMessage(text) ?: "HTTP $code"
                return AiResponse("", backend, elapsed, error = "${backend.label}: $msg")
            }
            val parsed = parser(text)?.trim()
            if (parsed.isNullOrEmpty()) {
                AiResponse("", backend, elapsed, error = "${backend.label} returned an empty response")
            } else {
                AiResponse(parsed, backend, elapsed)
            }
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - startedAt
            AiResponse("", backend, elapsed, error = "${backend.label}: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            if (activeConn === conn) activeConn = null
            runCatching { conn?.disconnect() }
        }
    }
}
