package com.example.ai.providers

import android.content.Context
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

sealed class AudioGenerationResult {
    data class Success(
        val filePath: String,
        val modelUsed: String,
        val note: String
    ) : AudioGenerationResult()

    data class UnavailableOrError(val message: String) : AudioGenerationResult()
}

/**
 * Provides on-device Android TextToSpeech WAV synthesis and local MediaPlayer playback.
 */
class AudioGenerationService(private val context: Context) {

    private var mediaPlayer: MediaPlayer? = null

    suspend fun generateSpeechToFile(
        text: String,
        @Suppress("UNUSED_PARAMETER") useFastLite: Boolean = false
    ): AudioGenerationResult = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return@withContext AudioGenerationResult.UnavailableOrError("Empty text")

        val outDir = File(context.filesDir, "agent_audio").apply { mkdirs() }
        val outFile = File(outDir, "tts_${UUID.randomUUID().toString().take(8)}.wav")

        val synthOk = withTimeoutOrNull(30_000L) {
            synthesizeWithAndroidTts(cleanText, outFile)
        } ?: false

        if (synthOk && outFile.exists() && outFile.length() > 44L) {
            AudioGenerationResult.Success(
                filePath = outFile.absolutePath,
                modelUsed = "Android TextToSpeech",
                note = "Synthesized locally to WAV (${outFile.length()} bytes)"
            )
        } else {
            runCatching { if (outFile.exists()) outFile.delete() }
            AudioGenerationResult.UnavailableOrError("Speech synthesis unavailable on this device configuration.")
        }
    }

    private suspend fun synthesizeWithAndroidTts(text: String, outFile: File): Boolean =
        suspendCancellableCoroutine { cont ->
            val finished = AtomicBoolean(false)
            var tts: TextToSpeech? = null
            val utteranceId = "tts_${UUID.randomUUID().toString().take(8)}"

            fun finish(success: Boolean) {
                if (!finished.compareAndSet(false, true)) return
                val instance = tts
                tts = null
                runCatching { instance?.stop() }
                runCatching { instance?.shutdown() }
                if (cont.isActive) {
                    cont.resume(success)
                }
            }

            cont.invokeOnCancellation {
                finish(false)
            }

            try {
                tts = TextToSpeech(context.applicationContext) { status ->
                    val engine = tts
                    if (status != TextToSpeech.SUCCESS || engine == null || finished.get()) {
                        finish(false)
                        return@TextToSpeech
                    }
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) {}

                        override fun onDone(id: String?) {
                            if (id == utteranceId) {
                                finish(outFile.exists() && outFile.length() > 44L)
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(id: String?) {
                            if (id == utteranceId) finish(false)
                        }

                        override fun onError(id: String?, errorCode: Int) {
                            if (id == utteranceId) finish(false)
                        }

                        override fun onStop(id: String?, interrupted: Boolean) {
                            if (id == utteranceId) {
                                finish(!interrupted && outFile.exists() && outFile.length() > 44L)
                            }
                        }
                    })
                    runCatching { engine.language = Locale.getDefault() }
                    val res = runCatching {
                        engine.synthesizeToFile(text, null, outFile, utteranceId)
                    }.getOrDefault(TextToSpeech.ERROR)
                    if (res != TextToSpeech.SUCCESS) {
                        finish(false)
                    }
                }
            } catch (e: Exception) {
                Log.e("AudioGenService", "TTS initialization failed", e)
                finish(false)
            }
        }

    fun playAudioFile(path: String, onCompletion: () -> Unit = {}) {
        stopPlayback()
        try {
            mediaPlayer = MediaPlayer().apply {
                setDataSource(path)
                setOnCompletionListener { onCompletion() }
                prepare()
                start()
            }
        } catch (e: Exception) {
            Log.e("AudioGenService", "Playback failed", e)
            onCompletion()
        }
    }

    fun stopPlayback() {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
    }
}
