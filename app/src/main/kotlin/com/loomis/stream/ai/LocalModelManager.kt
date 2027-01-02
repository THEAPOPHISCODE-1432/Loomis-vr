package com.loomis.stream.ai

import android.content.Context
import android.util.Log
import com.loomis.stream.Prefs
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages preloaded (bundled asset) and one-tap downloadable quantized Qwen3 GGUF models.
 * Handles background asset extraction, HTTP Range resume, SHA-256 verification, and safe cleanup.
 */
object LocalModelManager {
    private const val TAG = "LoomisModelMgr"
    private const val MIN_HEADROOM_BYTES = 256L * 1024L * 1024L
    private val cancelFlag = AtomicBoolean(false)
    @Volatile private var activeConn: HttpURLConnection? = null
    private val extractLock = Any()

    data class Progress(
        val spec: LocalModelSpec,
        val percent: Int,
        val message: String,
        val done: Boolean = false,
        val error: String? = null,
    )

    fun cancelActiveDownload() {
        cancelFlag.set(true)
        val c = activeConn
        activeConn = null
        if (c != null) Thread({ runCatching { c.disconnect() } }, "loomis-dl-cancel").apply { isDaemon = true }.start()
    }

    fun installedFile(context: Context, spec: LocalModelSpec): File? {
        val f = File(LocalLlamaBridge.modelsDir(context), spec.fileName)
        val okSize = if (spec.sizeBytes > 0L) f.length() == spec.sizeBytes else f.length() > 1024L * 1024L
        return f.takeIf { it.isFile && okSize }
    }

    fun installedFiles(context: Context): List<File> =
        LocalLlamaBridge.modelsDir(context).listFiles()
            ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
            ?.sortedBy { it.name }
            .orEmpty()

    fun freeSpaceMb(context: Context): Long =
        LocalLlamaBridge.modelsDir(context).usableSpace / (1024L * 1024L)

    /** Lists bundled `.gguf` asset filenames present in `assets/models/`. */
    fun bundledAssets(context: Context): List<String> = runCatching {
        context.applicationContext.assets.list("models")
            ?.filter { it.endsWith(".gguf", ignoreCase = true) }
            .orEmpty()
    }.getOrDefault(emptyList())

    /**
     * Extracts a bundled `.gguf` model from `assets/models/` into app-private `filesDir/models/` once
     * so `llama.cpp` can mmap it directly. Returns the extracted file, or null if no model is bundled.
     */
    fun ensureBundledModel(
        context: Context,
        prefs: Prefs,
        onProgress: (Progress) -> Unit = {},
    ): File? = synchronized(extractLock) {
        // Keep existing valid user model untouched.
        if (prefs.aiLocalModelPath.isNotEmpty() && File(prefs.aiLocalModelPath).isFile) {
            return@synchronized File(prefs.aiLocalModelPath)
        }
        val assets = bundledAssets(context)
        if (assets.isEmpty()) return@synchronized null
        val fileName = assets.first()
        val spec = LocalModelCatalog.byFileName(fileName) ?: LocalModelSpec(
            id = fileName,
            displayName = fileName,
            fileName = fileName,
            url = "",
            sizeBytes = 0L,
            sha256 = "",
            minRamGb = 6,
            summary = "Bundled offline GGUF model",
        )
        val dir = LocalLlamaBridge.modelsDir(context)
        val dest = File(dir, fileName)
        if (dest.isFile && dest.length() > 1024L * 1024L && (spec.sizeBytes <= 0L || dest.length() == spec.sizeBytes)) {
            prefs.aiLocalModelPath = dest.absolutePath
            prefs.aiLocalModelName = dest.name
            return@synchronized dest
        }
        val needBytes = if (spec.sizeBytes > 0L) spec.sizeBytes + MIN_HEADROOM_BYTES else MIN_HEADROOM_BYTES
        if (dir.usableSpace < needBytes) {
            onProgress(Progress(spec, 0, "Not enough storage", error = "Free at least ${LocalModelCatalog.formatBytes(needBytes)} to unpack ${spec.displayName}"))
            return@synchronized null
        }
        val tmp = File(dir, "$fileName.part")
        try {
            val total = spec.sizeBytes
            var lastEmitMs = 0L
            context.applicationContext.assets.open("models/$fileName").use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var copied = 0L
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        copied += n
                        if (total > 0L) {
                            val pct = ((copied * 100L) / total).toInt().coerceIn(0, 99)
                            val now = System.currentTimeMillis()
                            if (pct != lastPct && (now - lastEmitMs >= 350L || pct >= 99)) {
                                lastPct = pct
                                lastEmitMs = now
                                onProgress(Progress(spec, pct, "Unpacking preloaded ${spec.displayName} ($pct%)…"))
                            }
                        }
                    }
                }
            }
            verifyGgufHeader(tmp)
            if (spec.sha256.isNotEmpty()) {
                onProgress(Progress(spec, 99, "Verifying ${spec.displayName}…"))
                val hash = sha256Of(tmp)
                if (!LocalModelCatalog.matchesSha256(hash, spec.sha256)) {
                    error("SHA-256 mismatch on preloaded model")
                }
            }
            if (dest.exists()) dest.delete()
            check(tmp.renameTo(dest)) { "Could not finalize unpacked model file" }
            prefs.aiLocalModelPath = dest.absolutePath
            prefs.aiLocalModelName = dest.name
            onProgress(Progress(spec, 100, "Ready: ${spec.displayName}", done = true))
            dest
        } catch (e: Exception) {
            tmp.delete()
            Log.e(TAG, "Failed to extract bundled model", e)
            onProgress(Progress(spec, 0, "Unpack failed", error = e.message ?: "Unknown error"))
            null
        }
    }

    /**
     * Downloads a catalog model via HTTPS with Range resume, GGUF header check, and exact SHA-256 verification.
     * Runs synchronously on the caller's background thread.
     */
    fun downloadModel(
        context: Context,
        spec: LocalModelSpec,
        prefs: Prefs,
        onProgress: (Progress) -> Unit,
    ): Result<File> = runCatching {
        cancelFlag.set(false)
        val dir = LocalLlamaBridge.modelsDir(context)
        val dest = File(dir, spec.fileName)
        if (dest.isFile && dest.length() == spec.sizeBytes) {
            prefs.aiLocalModelPath = dest.absolutePath
            prefs.aiLocalModelName = dest.name
            onProgress(Progress(spec, 100, "Already installed", done = true))
            return@runCatching dest
        }
        val tmp = File(dir, "${spec.fileName}.part")
        var existing = if (tmp.isFile && tmp.length() < spec.sizeBytes) tmp.length() else 0L
        if (tmp.isFile && tmp.length() >= spec.sizeBytes) {
            tmp.delete()
            existing = 0L
        }
        val needed = (spec.sizeBytes - existing).coerceAtLeast(0L) + MIN_HEADROOM_BYTES
        if (dir.usableSpace < needed) {
            error("Need ${LocalModelCatalog.formatBytes(needed)} free storage")
        }

        val conn = (URL(spec.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "LoomisVR/1.2")
            if (existing > 0L) setRequestProperty("Range", "bytes=$existing-")
        }
        activeConn = conn
        try {
            val code = conn.responseCode
            if (code == 416) {
                tmp.delete()
                error("Partial download expired (reset); tap Download to retry")
            } else if (code == HttpURLConnection.HTTP_OK && existing > 0L) {
                existing = 0L
                tmp.delete()
            } else if (code == HttpURLConnection.HTTP_PARTIAL && existing > 0L) {
                val range = conn.getHeaderField("Content-Range").orEmpty()
                if (!range.startsWith("bytes $existing-")) {
                    existing = 0L
                    tmp.delete()
                    error("Server sent mismatched resume range; tap Download to retry")
                }
            } else if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                error("Download server returned HTTP $code")
            }
            val total = if (spec.sizeBytes > 0L) spec.sizeBytes else existing + conn.contentLengthLong.coerceAtLeast(0L)
            var downloaded = existing
            var lastPct = -1
            RandomAccessFile(tmp, "rw").use { raf ->
                raf.seek(existing)
                conn.inputStream.use { input ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        if (cancelFlag.get()) error("Download paused (progress kept)")
                        val n = input.read(buf)
                        if (n < 0) break
                        raf.write(buf, 0, n)
                        downloaded += n
                        if (total > 0L) {
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 99)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(
                                    Progress(
                                        spec,
                                        pct,
                                        "${LocalModelCatalog.formatBytes(downloaded)} / ${LocalModelCatalog.formatBytes(total)}",
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            try {
                verifyGgufHeader(tmp)
            } catch (e: Exception) {
                tmp.delete()
                throw e
            }
            onProgress(Progress(spec, 99, "Verifying SHA-256…"))
            val hash = sha256Of(tmp)
            if (!LocalModelCatalog.matchesSha256(hash, spec.sha256)) {
                tmp.delete()
                error("Downloaded file failed SHA-256 check")
            }
            if (dest.exists()) dest.delete()
            check(tmp.renameTo(dest)) { "Could not save model file" }
            prefs.aiLocalModelPath = dest.absolutePath
            prefs.aiLocalModelName = dest.name
            onProgress(Progress(spec, 100, "Installed ${spec.displayName}", done = true))
            dest
        } finally {
            if (activeConn === conn) activeConn = null
            conn.disconnect()
        }
    }.onFailure { e ->
        onProgress(Progress(spec, 0, "Paused", error = e.message ?: "Download failed"))
    }

    private fun verifyGgufHeader(file: File) {
        val hdr = ByteArray(4)
        file.inputStream().use { ins ->
            val n = ins.read(hdr)
            check(LocalModelCatalog.hasGgufHeader(hdr, n)) { "File is not a valid GGUF model" }
        }
    }

    private fun sha256Of(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
