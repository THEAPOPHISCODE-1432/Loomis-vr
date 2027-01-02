package com.loomis.stream.ai

import java.util.Locale

/** Metadata for a verified, redistributable (Apache 2.0) quantized Qwen3 GGUF model. */
data class LocalModelSpec(
    val id: String,
    val displayName: String,
    val fileName: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
    val minRamGb: Int,
    val summary: String,
    val bundledAssetPath: String = "models/$fileName",
) {
    val sizeMb: Int get() = (sizeBytes / (1024L * 1024L)).toInt()
}

/** Pure-Kotlin catalog and verification helpers for Loomis local AI models. */
object LocalModelCatalog {
    val QWEN3_0_6B = LocalModelSpec(
        id = "qwen3-0.6b-q4km",
        displayName = "Qwen3 0.6B (Q4_K_M)",
        fileName = "Qwen3-0.6B-Q4_K_M.gguf",
        url = "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_K_M.gguf",
        sizeBytes = 396_705_472L,
        sha256 = "ac2d97712095a558e31573f62f466a3f9d93990898b0ec79d7c974c1780d524a",
        minRamGb = 6,
        summary = "Preloaded fast model for quick offline chat and VR commands",
    )

    val QWEN3_1_7B = LocalModelSpec(
        id = "qwen3-1.7b-q4km",
        displayName = "Qwen3 1.7B (Q4_K_M)",
        fileName = "Qwen3-1.7B-Q4_K_M.gguf",
        url = "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf",
        sizeBytes = 1_107_409_472L,
        sha256 = "b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897",
        minRamGb = 8,
        summary = "Higher quality reasoning & commands for Snapdragon 8 GB devices",
    )

    val ALL: List<LocalModelSpec> = listOf(QWEN3_0_6B, QWEN3_1_7B)

    fun byId(id: String): LocalModelSpec? = ALL.firstOrNull { it.id == id }

    fun byFileName(name: String): LocalModelSpec? = ALL.firstOrNull { it.fileName.equals(name, ignoreCase = true) }

    /** Validates the 4-byte ASCII `GGUF` magic header. */
    fun hasGgufHeader(header: ByteArray, length: Int = header.size): Boolean =
        length >= 4 &&
            header[0] == 'G'.code.toByte() &&
            header[1] == 'G'.code.toByte() &&
            header[2] == 'U'.code.toByte() &&
            header[3] == 'F'.code.toByte()

    fun matchesSha256(actualHex: String, expectedHex: String): Boolean =
        expectedHex.isNotBlank() && actualHex.trim().equals(expectedHex.trim(), ignoreCase = true)

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.0f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }
}
