package com.loomis.stream.ai

/**
 * Pure-Kotlin JSON request builders and response parsers for OpenAI Chat Completions and Google Gemini APIs.
 * Zero Android / org.json dependencies so every payload and response edge case is unit-tested on JVM.
 */
object CloudAiProtocol {
    const val DEFAULT_OPENAI_MODEL = "gpt-4o-mini"
    const val DEFAULT_GEMINI_MODEL = "gemini-2.5-flash"
    const val OPENAI_ENDPOINT = "https://api.openai.com/v1/chat/completions"

    fun geminiEndpoint(model: String): String {
        val safe = model.trim().ifEmpty { DEFAULT_GEMINI_MODEL }.replace(Regex("[^A-Za-z0-9._-]"), "")
        return "https://generativelanguage.googleapis.com/v1beta/models/$safe:generateContent"
    }

    fun jsonEscape(value: String): String {
        val sb = StringBuilder(value.length + 8)
        for (c in value) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c.code < 0x20) sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        return sb.toString()
    }

    fun buildOpenAiBody(
        model: String,
        systemPrompt: String,
        userPrompt: String,
        imageBase64Jpeg: String? = null,
        maxTokens: Int = 320,
    ): String {
        val m = model.trim().ifEmpty { DEFAULT_OPENAI_MODEL }
        val userContent = if (!imageBase64Jpeg.isNullOrEmpty()) {
            """[{"type":"text","text":"${jsonEscape(userPrompt)}"},{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,$imageBase64Jpeg","detail":"low"}}]"""
        } else {
            """"${jsonEscape(userPrompt)}""""
        }
        return """{"model":"${jsonEscape(m)}","max_tokens":$maxTokens,"messages":[{"role":"system","content":"${jsonEscape(systemPrompt)}"},{"role":"user","content":$userContent}]}"""
    }

    fun buildGeminiBody(
        systemPrompt: String,
        userPrompt: String,
        imageBase64Jpeg: String? = null,
        maxTokens: Int = 640,
        disableThinking: Boolean = true,
    ): String {
        val imgPart = if (!imageBase64Jpeg.isNullOrEmpty()) {
            """,{"inline_data":{"mime_type":"image/jpeg","data":"$imageBase64Jpeg"}}"""
        } else ""
        val think = if (disableThinking) ""","thinkingConfig":{"thinkingBudget":0}""" else ""
        return """{"system_instruction":{"parts":[{"text":"${jsonEscape(systemPrompt)}"}]},"contents":[{"role":"user","parts":[{"text":"${jsonEscape(userPrompt)}"}$imgPart]}],"generationConfig":{"maxOutputTokens":$maxTokens$think}}"""
    }

    /** Extracts the assistant message text from an OpenAI Chat Completions JSON response. */
    fun parseOpenAiText(json: String): String? {
        // Locate `"choices"` -> `"message"` -> `"content": "..."`
        val choicesIdx = json.indexOf("\"choices\"")
        if (choicesIdx < 0) return null
        val msgIdx = json.indexOf("\"message\"", choicesIdx)
        val searchFrom = if (msgIdx >= 0) msgIdx else choicesIdx
        return extractJsonStringField(json, "content", searchFrom)
    }

    /** Extracts non-thought candidate text parts from a Google Gemini generateContent JSON response. */
    fun parseGeminiText(json: String): String? {
        val candIdx = json.indexOf("\"candidates\"")
        if (candIdx < 0) return null
        val partsIdx = json.indexOf("\"parts\"", candIdx)
        if (partsIdx < 0) return extractJsonStringField(json, "text", candIdx)
        val arrStart = json.indexOf('[', partsIdx)
        if (arrStart < 0) return extractJsonStringField(json, "text", partsIdx)
        val collected = StringBuilder()
        var i = arrStart + 1
        while (i < json.length) {
            while (i < json.length && (json[i].isWhitespace() || json[i] == ',')) i++
            if (i >= json.length || json[i] == ']') break
            if (json[i] != '{') { i++; continue }
            var depth = 0
            var inStr = false
            var end = i
            while (end < json.length) {
                val c = json[end]
                if (inStr) {
                    if (c == '\\') end++
                    else if (c == '"') inStr = false
                } else {
                    if (c == '"') inStr = true
                    else if (c == '{') depth++
                    else if (c == '}') { depth--; if (depth == 0) { end++; break } }
                }
                end++
            }
            val part = json.substring(i, end.coerceAtMost(json.length))
            val isThought = Regex("\"thought\"\\s*:\\s*true").containsMatchIn(part)
            if (!isThought) {
                extractJsonStringField(part, "text", 0)?.let { txt ->
                    if (txt.isNotEmpty()) collected.append(txt)
                }
            }
            i = end
        }
        return collected.toString().ifEmpty { null }
    }

    /** Extracts a readable error message from OpenAI or Gemini error JSON. */
    fun parseErrorMessage(json: String): String? {
        val errIdx = json.indexOf("\"error\"")
        return extractJsonStringField(json, "message", if (errIdx >= 0) errIdx else 0)
    }

    /** Finds `"<field>": "<value>"` starting at [from] and decodes JSON string escapes. */
    internal fun extractJsonStringField(json: String, field: String, from: Int = 0): String? {
        val needle = "\"$field\""
        var idx = from
        while (idx >= 0) {
            val k = json.indexOf(needle, idx)
            if (k < 0) return null
            var p = k + needle.length
            while (p < json.length && json[p].isWhitespace()) p++
            if (p < json.length && json[p] == ':') {
                p++
                while (p < json.length && json[p].isWhitespace()) p++
                if (p < json.length && json[p] == '"') {
                    return decodeJsonString(json, p + 1)
                }
            }
            idx = k + needle.length
        }
        return null
    }

    private fun decodeJsonString(s: String, start: Int): String? {
        val sb = StringBuilder()
        var i = start
        while (i < s.length) {
            val c = s[i]
            if (c == '"') return sb.toString()
            if (c == '\\' && i + 1 < s.length) {
                val n = s[i + 1]
                when (n) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'u' -> if (i + 5 < s.length) {
                        val hex = s.substring(i + 2, i + 6).toIntOrNull(16)
                        if (hex != null) sb.append(hex.toChar())
                        i += 4
                    }
                    else -> sb.append(n)
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return null
    }
}
