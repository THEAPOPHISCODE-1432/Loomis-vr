package com.loomis.stream.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelCatalogTest {
    @Test fun catalogContainsVerifiedQwenModels() {
        assertEquals(2, LocalModelCatalog.ALL.size)
        val small = LocalModelCatalog.byId("qwen3-0.6b-q4km")
        val full = LocalModelCatalog.byId("qwen3-1.7b-q4km")
        assertNotNull(small)
        assertNotNull(full)
        assertEquals(64, small!!.sha256.length)
        assertEquals(64, full!!.sha256.length)
        assertTrue(small.url.startsWith("https://huggingface.co/"))
        assertTrue(full.sizeBytes > small.sizeBytes)
        assertEquals(small, LocalModelCatalog.byFileName("Qwen3-0.6B-Q4_K_M.gguf"))
    }

    @Test fun validatesGgufHeaderShaAndFormatsBytes() {
        assertTrue(LocalModelCatalog.hasGgufHeader(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte())))
        assertFalse(LocalModelCatalog.hasGgufHeader(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)))
        assertFalse(LocalModelCatalog.hasGgufHeader(byteArrayOf('G'.code.toByte()), 1))
        assertTrue(LocalModelCatalog.matchesSha256("ABC123", "abc123"))
        assertFalse(LocalModelCatalog.matchesSha256("abc123", "def456"))
        assertEquals("378 MB", LocalModelCatalog.formatBytes(396_705_472L))
        assertEquals("1.03 GB", LocalModelCatalog.formatBytes(1_107_409_472L))
    }
}
