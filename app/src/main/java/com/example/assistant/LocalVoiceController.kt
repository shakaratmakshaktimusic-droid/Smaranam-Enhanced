package com.example.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Voice I/O for the companion. Recognition is strictly on-device: there is no network fallback.
 * The caller must request RECORD_AUDIO only after the user taps the microphone.
 */
class LocalVoiceController(context: Context) {
    private val appContext = context.applicationContext
    private var recognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var offlineVoiceAvailable = false

    init {
        textToSpeech = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val preferredLanguage = Locale.getDefault().language
                val offlineVoice = textToSpeech?.voices?.firstOrNull { voice ->
                    voice.locale.language == preferredLanguage &&
                        !voice.features.contains(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS)
                }
                if (offlineVoice != null) {
                    textToSpeech?.voice = offlineVoice
                    offlineVoiceAvailable = true
                }
            }
            ttsReady = status == TextToSpeech.SUCCESS && offlineVoiceAvailable
        }
    }

    val isOfflineSpeechAvailable: Boolean
        get() = ttsReady && offlineVoiceAvailable

    val isOnDeviceRecognitionAvailable: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)

    fun startListening(
        onResult: (String) -> Unit,
        onFailure: (String) -> Unit
    ): Boolean {
        if (ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            onFailure("Microphone permission is required.")
            return false
        }
        if (!isOnDeviceRecognitionAvailable) {
            onFailure("On-device speech recognition is unavailable on this phone. No online fallback was used.")
            return false
        }

        stopListening()
        return try {
            val activeRecognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            recognizer = activeRecognizer
            activeRecognizer.setRecognitionListener(object : RecognitionListener {
                private fun releaseIfCurrent() {
                    if (recognizer === activeRecognizer) {
                        recognizer = null
                        runCatching { activeRecognizer.destroy() }
                    }
                }

                override fun onReadyForSpeech(params: android.os.Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
                override fun onPartialResults(partialResults: android.os.Bundle?) = Unit

                override fun onError(error: Int) {
                    releaseIfCurrent()
                    onFailure("Speech recognition stopped (code $error). Please try again.")
                }

                override fun onResults(results: android.os.Bundle?) {
                    val phrase = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    releaseIfCurrent()
                    if (phrase.isNotBlank()) onResult(phrase)
                    else onFailure("I couldn't hear a clear phrase. Please try again.")
                }
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            activeRecognizer.startListening(intent)
            true
        } catch (error: Exception) {
            stopListening()
            onFailure(
                if (error is SecurityException) "Microphone access was denied by Android."
                else "On-device speech recognition could not start. Please try again."
            )
            false
        }
    }

    fun stopListening() {
        recognizer?.let { active ->
            runCatching { active.stopListening() }
            runCatching { active.destroy() }
        }
        recognizer = null
    }

    fun speak(text: String): Boolean {
        if (!isOfflineSpeechAvailable || text.isBlank()) return false
        textToSpeech?.speak(
            text.take(MAX_SPOKEN_CHARS),
            TextToSpeech.QUEUE_FLUSH,
            null,
            "smaranam-${System.currentTimeMillis()}"
        )
        return true
    }

    fun shutdown() {
        stopListening()
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
    }

    companion object {
        private const val MAX_SPOKEN_CHARS = 4_000
    }
}
