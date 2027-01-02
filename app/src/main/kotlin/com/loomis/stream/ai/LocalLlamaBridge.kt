package com.loomis.stream.ai

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.File

/**
 * Kotlin JNI bridge to app/src/main/cpp/loomis_llama.cpp (upstream llama.cpp v1.3.0).
 * Supports loading quantized GGUF models such as Qwen3 1.7B Q4_K_M directly from app-private storage.
 */
object LocalLlamaBridge {
    private const val TAG = "LoomisAI"
    private const val MODELS_DIR = "models"

    interface TokenCallback {
        fun onToken(piece: String)
    }

    val isNativeAvailable: Boolean = try {
        System.loadLibrary("loomis_llama")
        true
    } catch (e: UnsatisfiedLinkError) {
        Log.w(TAG, "libloomis_llama unavailable on this ABI/build", e)
        false
    }

    @JvmStatic private external fun nativeBackendInfo(): String
    @JvmStatic private external fun nativeLoadModel(path: String, nCtx: Int, nThreads: Int, nGpuLayers: Int, useMmap: Boolean): Boolean
    @JvmStatic private external fun nativeUnloadModel()
    @JvmStatic private external fun nativeIsLoaded(): Boolean
    @JvmStatic private external fun nativeModelInfo(): String
    @JvmStatic private external fun nativeCancel()
    @JvmStatic private external fun nativeGenerate(
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        callback: TokenCallback?,
    ): String

    data class BackendProbe(
        val gpuOffloadBuilt: Boolean = false,
        val hasVulkan: Boolean = false,
        val hasOpenCl: Boolean = false,
        val hasQnnHtp: Boolean = false,
        val loaded: Boolean = false,
    )

    fun probeBackend(): BackendProbe {
        if (!isNativeAvailable) return BackendProbe()
        val raw = runCatching { nativeBackendInfo() }.getOrDefault("")
        val map = raw.split(';').mapNotNull { kv ->
            val i = kv.indexOf('=')
            if (i <= 0) null else kv.substring(0, i) to kv.substring(i + 1)
        }.toMap()
        return BackendProbe(
            gpuOffloadBuilt = map["gpu_offload"] == "1",
            hasVulkan = map["vulkan"] == "1",
            hasOpenCl = map["opencl"] == "1",
            hasQnnHtp = map["qnn_htp"] == "1",
            loaded = map["loaded"] == "1",
        )
    }

    fun isLoaded(): Boolean = isNativeAvailable && runCatching { nativeIsLoaded() }.getOrDefault(false)

    fun modelInfo(): String = if (!isNativeAvailable) "" else runCatching { nativeModelInfo() }.getOrDefault("")

    @Volatile var loadedPath: String = ""
        private set

    fun loadModel(path: String, plan: ModelLoadPlan): Boolean {
        if (!isNativeAvailable || !plan.allowed) return false
        val f = File(path)
        if (!f.isFile || f.length() < 1024L * 1024L) {
            Log.w(TAG, "Model file missing or too small: $path")
            return false
        }
        return runCatching {
            nativeLoadModel(f.absolutePath, plan.nCtx, plan.nThreads, plan.nGpuLayers, plan.useMmap)
        }.getOrElse {
            Log.e(TAG, "nativeLoadModel failed", it)
            false
        }.also { ok -> if (ok) loadedPath = f.absolutePath else if (loadedPath == f.absolutePath) loadedPath = "" }
    }

    fun unloadModel() {
        loadedPath = ""
        if (!isNativeAvailable) return
        runCatching { nativeUnloadModel() }
    }

    fun cancel() {
        if (!isNativeAvailable) return
        runCatching { nativeCancel() }
    }

    fun generate(
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 220,
        temperature: Float = 0.6f,
        topP: Float = 0.9f,
        topK: Int = 40,
        onToken: ((String) -> Unit)? = null,
    ): String {
        if (!isNativeAvailable) return "ERROR: Native llama.cpp library unavailable"
        if (!isLoaded()) return "ERROR: No local GGUF model loaded"
        val cb = if (onToken != null) object : TokenCallback {
            override fun onToken(piece: String) = onToken(piece)
        } else null
        return runCatching {
            nativeGenerate(systemPrompt, userPrompt, maxTokens, temperature, topP, topK, cb)
        }.getOrElse {
            Log.e(TAG, "nativeGenerate failed", it)
            "ERROR: ${it.message ?: it.javaClass.simpleName}"
        }
    }

    fun modelsDir(context: Context): File =
        File(context.applicationContext.filesDir, MODELS_DIR).apply { mkdirs() }

    /**
     * Copies a user-selected GGUF model (e.g., Qwen3-1.7B-Q4_K_M.gguf) from a SAF document URI into
     * app-private storage so llama.cpp can mmap it directly without needing storage permissions.
     */
    fun importModel(
        context: Context,
        uri: Uri,
        displayName: String,
        onProgress: (percent: Int) -> Unit,
    ): File {
        val dir = modelsDir(context)
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]+"), "_").ifEmpty { "model.gguf" }
        val finalName = if (safeName.endsWith(".gguf", true)) safeName else "$safeName.gguf"
        val dest = File(dir, finalName)
        val tmp = File(dir, "$finalName.part")
        val total = runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }.getOrDefault(-1L)
        if (total > 0L && dir.usableSpace < total + 256L * 1024L * 1024L) {
            throw IllegalStateException("Not enough free storage to import this model")
        }
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { output ->
                    val buf = ByteArray(256 * 1024)
                    var copied = 0L
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        copied += n
                        if (total > 0L) {
                            val pct = ((copied * 100L) / total).toInt().coerceIn(0, 99)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                    output.flush()
                }
            } ?: throw IllegalStateException("Could not open selected file")
            // Validate GGUF magic header ("GGUF").
            val magic = ByteArray(4)
            val read = tmp.inputStream().use { it.read(magic) }
            if (read != 4 || String(magic, Charsets.US_ASCII) != "GGUF") {
                tmp.delete()
                throw IllegalArgumentException("Selected file is not a valid GGUF model")
            }
            if (loadedPath == dest.absolutePath) unloadModel()
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            onProgress(100)
            return dest
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    fun deleteModelFile(path: String): Boolean {
        if (path.isEmpty()) return false
        if (loadedPath == File(path).absolutePath) unloadModel()
        return runCatching { File(path).takeIf { it.isFile }?.delete() == true }.getOrDefault(false)
    }
}
