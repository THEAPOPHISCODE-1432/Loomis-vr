package com.loomis.stream.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudAiProtocolTest {
    @Test fun geminiEndpointDoesNotContainApiKey() {
        val url = CloudAiProtocol.geminiEndpoint("gemini-2.5-flash")
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent", url)
        assertFalse(url.contains("key="))
    }

    @Test fun buildsEscapedOpenAiAndGeminiBodies() {
        val oai = CloudAiProtocol.buildOpenAiBody("gpt-4o-mini", "sys \"quoted\"", "line1\nline2", "AAAA")
        assertTrue(oai.contains("\"gpt-4o-mini\""))
        assertTrue(oai.contains("sys \\\"quoted\\\""))
        assertTrue(oai.contains("line1\\nline2"))
        assertTrue(oai.contains("data:image/jpeg;base64,AAAA"))

        val gem = CloudAiProtocol.buildGeminiBody("sys", "hello", "BBBB")
        assertTrue(gem.contains("\"inline_data\""))
        assertTrue(gem.contains("\"BBBB\""))
    }

    @Test fun parsesOpenAiGeminiAndErrorResponses() {
        val oaiJson = """{"id":"1","choices":[{"message":{"role":"assistant","content":"Hello \"VR\"!\nLine 2"}}]}"""
        assertEquals("Hello \"VR\"!\nLine 2", CloudAiProtocol.parseOpenAiText(oaiJson))

        val gemJson = """{"candidates":[{"content":{"parts":[{"text":"Seen a desk and mug."}]}}]}"""
        assertEquals("Seen a desk and mug.", CloudAiProtocol.parseGeminiText(gemJson))

        val errJson = """{"error":{"code":401,"message":"Invalid API key"}}"""
        assertEquals("Invalid API key", CloudAiProtocol.parseErrorMessage(errJson))
    }
}
