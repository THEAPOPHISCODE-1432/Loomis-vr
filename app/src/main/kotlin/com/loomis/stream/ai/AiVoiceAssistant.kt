package com.loomis.stream.ai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

/**
 * Voice Assistant backed by Android SpeechRecognizer (prefers on-device recognizer on Android 13+ when
 * offline/private mode is requested) and Android TextToSpeech. Never activates the microphone unless
 * RECORD_AUDIO permission is granted and the user explicitly starts listening.
 */
class AiVoiceAssistant(
    private val context: Context,
    private val onTranscript: (text: String, isFinal: Boolean) -> Unit,
    private val onState: (listening: Boolean, note: String) -> Unit,
) : TextToSpeech.OnInitListener {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    @Volatile private var listening = false
    @Volatile private var usingOnDevice = false
    private val appCtx = context.applicationContext

    init {
        main.post {
            tts = runCatching { TextToSpeech(context.applicationContext, this) }.getOrNull()
        }
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        if (ttsReady) {
            runCatching { tts?.language = Locale.getDefault() }
        }
    }

    fun hasMicPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun isListening(): Boolean = listening

    fun startListening(preferOffline: Boolean, allowCloudVoice: Boolean) {
        if (!hasMicPermission()) {
            onState(false, "Microphone permission required for voice assistant")
            return
        }
        val forceOffline = preferOffline || !allowCloudVoice
        main.post {
            stopRecognizerInternal()
            val canOnDevice = Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(appCtx)
            val created = if (forceOffline && canOnDevice) {
                usingOnDevice = true
                runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(appCtx) }.getOrNull()
            } else if (forceOffline && !canOnDevice) {
                onState(false, "On-device speech pack unavailable; enable cloud voice consent to use online STT")
                return@post
            } else if (SpeechRecognizer.isRecognitionAvailable(appCtx)) {
                usingOnDevice = false
                runCatching { SpeechRecognizer.createSpeechRecognizer(appCtx) }.getOrNull()
            } else {
                null
            }
            if (created == null) {
                onState(false, "Speech recognition isn't available on this phone")
                return@post
            }
            recognizer = created
            created.setRecognitionListener(listener)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, forceOffline)
            }
            listening = true
            onState(true, if (usingOnDevice) "Listening (offline)…" else "Listening…")
            runCatching { created.startListening(intent) }.onFailure {
                Log.w(TAG, "startListening failed", it)
                listening = false
                onState(false, "Couldn't start listening")
            }
        }
    }

    fun stopListening() {
        main.post {
            stopRecognizerInternal()
            onState(false, "")
        }
    }

    fun speak(text: String) {
        val clean = text.trim().take(480)
        if (clean.isEmpty() || !ttsReady) return
        main.post {
            runCatching { tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "loomis_ai_tts") }
        }
    }

    fun stopSpeaking() {
        main.post {
            runCatching { tts?.stop() }
        }
    }

    fun close() {
        main.post {
            stopRecognizerInternal()
            runCatching { tts?.stop(); tts?.shutdown() }
            tts = null
            ttsReady = false
        }
    }

    private fun stopRecognizerInternal() {
        listening = false
        val r = recognizer ?: return
        recognizer = null
        runCatching { r.cancel(); r.destroy() }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = onState(true, if (usingOnDevice) "Listening (offline)…" else "Listening…")
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = onState(false, "Processing…")

        override fun onError(error: Int) {
            stopRecognizerInternal()
            usingOnDevice = false
            val msg = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that"
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard"
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech network error"
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission needed"
                else -> "Voice error ($error)"
            }
            onState(false, msg)
        }

        override fun onResults(results: Bundle?) {
            listening = false
            val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
            if (!best.isNullOrEmpty()) {
                onTranscript(best, true)
            } else {
                onState(false, "Didn't catch that")
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val best = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
            if (!best.isNullOrEmpty()) onTranscript(best, false)
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private companion object {
        const val TAG = "LoomisVoice"
    }
}
