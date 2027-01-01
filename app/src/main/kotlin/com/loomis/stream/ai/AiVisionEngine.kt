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
    private val textRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val imageLabeler by lazy {
        ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.55f).build())
    }

    data class VisionResult(
        val ocrText: String,
        val labels: List<String>,
        val summary: String,
    )

    fun scanTextBlocking(bitmap: Bitmap): String {
        val latch = CountDownLatch(1)
        var result = ""
        runCatching {
            textRecognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { visionText ->
                    result = visionText.text.trim()
                    latch.countDown()
                }
                .addOnFailureListener {
                    latch.countDown()
                }
        }.onFailure { latch.countDown() }
        latch.await(5, TimeUnit.SECONDS)
        return result
    }

    fun labelObjectsBlocking(bitmap: Bitmap): List<String> {
        val latch = CountDownLatch(1)
        val out = ArrayList<String>()
        runCatching {
            imageLabeler.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { labels ->
                    for (l in labels.take(8)) {
                        out += "${l.text} (${(l.confidence * 100f).toInt()}%)"
                    }
                    latch.countDown()
                }
                .addOnFailureListener {
                    latch.countDown()
                }
        }.onFailure { latch.countDown() }
        latch.await(5, TimeUnit.SECONDS)
        return out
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

    fun close() {
        runCatching { textRecognizer.close() }
        runCatching { imageLabeler.close() }
    }
}
