package com.loomis.stream.ai

import android.graphics.Bitmap
import android.util.Base64
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * On-device AI Vision powered by Google ML Kit (offline OCR + object/scene labeling).
 * Camera frames stay strictly in memory unless the user explicitly enables cloud camera consent
 * and Private mode is disabled.
 */
class AiVisionEngine {
    @Volatile private var textRecognizer: com.google.mlkit.vision.text.TextRecognizer? = null
    @Volatile private var imageLabeler: com.google.mlkit.vision.label.ImageLabeler? = null
    @Volatile private var closed = false

    private fun textClient(): com.google.mlkit.vision.text.TextRecognizer =
        textRecognizer ?: synchronized(this) {
            textRecognizer ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also { textRecognizer = it }
        }

    private fun labelClient(): com.google.mlkit.vision.label.ImageLabeler =
        imageLabeler ?: synchronized(this) {
            imageLabeler ?: ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.55f).build()).also { imageLabeler = it }
        }

    data class VisionResult(
        val ocrText: String,
        val labels: List<String>,
        val summary: String,
    )

    fun scanTextBlocking(bitmap: Bitmap): String {
        if (closed) return ""
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return ""
        val latch = CountDownLatch(1)
        val result = java.util.concurrent.atomic.AtomicReference("")
        runCatching {
            textClient().process(InputImage.fromBitmap(copy, 0))
                .addOnSuccessListener { visionText -> result.set(visionText.text.trim()) }
                .addOnCompleteListener {
                    runCatching { copy.recycle() }
                    latch.countDown()
                }
        }.onFailure {
            runCatching { copy.recycle() }
            latch.countDown()
        }
        latch.await(5, TimeUnit.SECONDS)
        return result.get()
    }

    fun labelObjectsBlocking(bitmap: Bitmap): List<String> {
        if (closed) return emptyList()
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return emptyList()
        val latch = CountDownLatch(1)
        val out = java.util.concurrent.atomic.AtomicReference<List<String>>(emptyList())
        runCatching {
            labelClient().process(InputImage.fromBitmap(copy, 0))
                .addOnSuccessListener { labels ->
                    out.set(labels.take(8).map { l -> "${l.text} (${(l.confidence * 100f).toInt()}%)" })
                }
                .addOnCompleteListener {
                    runCatching { copy.recycle() }
                    latch.countDown()
                }
        }.onFailure {
            runCatching { copy.recycle() }
            latch.countDown()
        }
        latch.await(5, TimeUnit.SECONDS)
        return out.get()
    }

    fun analyzeOffline(bitmap: Bitmap): VisionResult {
        val labels = labelObjectsBlocking(bitmap)
        val ocr = scanTextBlocking(bitmap)
        val parts = ArrayList<String>()
        if (labels.isNotEmpty()) parts += "Detected: ${labels.joinToString(", ")}"
        if (ocr.isNotEmpty()) parts += "Text: ${ocr.replace('\n', ' ').take(260)}"
        val summary = if (parts.isEmpty()) "No clear objects or readable text detected in view." else parts.joinToString("\n")
        return VisionResult(ocr, labels, summary)
    }

    /** Encodes a resized JPEG in memory (max edge 960 px) strictly for consented cloud vision requests. */
    fun encodeJpegBase64(bitmap: Bitmap, maxEdge: Int = 960, quality: Int = 78): String {
        val longest = max(bitmap.width, bitmap.height)
        val scaled = if (longest > maxEdge) {
            val f = maxEdge.toFloat() / longest
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * f).toInt().coerceAtLeast(1), (bitmap.height * f).toInt().coerceAtLeast(1), true)
        } else bitmap
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (scaled !== bitmap) scaled.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun close() = synchronized(this) {
        closed = true
        textRecognizer?.let { runCatching { it.close() } }
        textRecognizer = null
        imageLabeler?.let { runCatching { it.close() } }
        imageLabeler = null
    }
}
