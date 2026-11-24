package com.voiceagent.mobile.tts

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Optional system synthesis for dynamic readbacks. Initialization succeeds only when an offline
 * voice for the requested language is installed, so the app never depends on a cloud TTS service.
 */
class AndroidTtsEngine(
    context: Context,
    private val timeoutMs: Long = 8_000,
) : TtsEngine {
    override val id: String = "android"

    private val appContext: Context = context.applicationContext
    private var tts: TextToSpeech? = null
    private val pending = ConcurrentHashMap<String, Pending>()
    private var sequence = 0

    @Volatile
    var lastError: String? = null
        private set

    private class Pending {
        val done = CountDownLatch(1)

        @Volatile
        var error: String? = null

        fun fail(message: String) {
            error = message
            done.countDown()
        }
    }

    override fun initialize(language: String): Boolean {
        lastError = null
        val engine = tts ?: createEngine() ?: return false
        val locale = localeFor(language)
        val voice = runCatching {
            engine.voices?.firstOrNull {
                !it.isNetworkConnectionRequired &&
                    it.locale.language.equals(locale.language, ignoreCase = true)
            }
        }.getOrNull()
        if (voice == null) {
            lastError = "no offline $language voice installed"
            return false
        }
        return runCatching {
            engine.language = locale
            engine.voice = voice
            true
        }.getOrElse {
            lastError = it.message ?: "cannot select offline voice"
            false
        }
    }

    override fun synthesize(text: String, language: String): TtsResult {
        val engine = tts ?: return TtsResult.failure("system TTS not initialized")
        val directory = File(appContext.cacheDir, "tts").apply { mkdirs() }
        val file = try {
            File.createTempFile("speech-", ".wav", directory)
        } catch (e: Exception) {
            return TtsResult.failure("cannot create TTS temp file: ${e.message ?: "unknown error"}")
        }

        val utteranceId = "utt-${++sequence}"
        val waiter = Pending().also { pending[utteranceId] = it }
        try {
            val status = engine.synthesizeToFile(text, Bundle(), file, utteranceId)
            if (status != TextToSpeech.SUCCESS) {
                return TtsResult.failure("system TTS returned $status")
            }
            if (!waiter.done.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                waiter.fail("synthesis timed out")
                return TtsResult.failure("system TTS timed out after ${timeoutMs}ms")
            }
            waiter.error?.let {
                return TtsResult.failure(it)
            }
            return try {
                TtsResult.success(WavDecoder.decode(file.readBytes()))
            } catch (e: Exception) {
                TtsResult.failure("cannot decode system TTS output: ${e.message ?: "unknown error"}")
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            waiter.fail("system TTS synthesis interrupted")
            return TtsResult.failure("system TTS synthesis interrupted")
        } catch (e: Exception) {
            waiter.fail(e.message ?: "system TTS synthesis failed")
            return TtsResult.failure("system TTS synthesis failed: ${e.message ?: "unknown error"}")
        } finally {
            pending.remove(utteranceId)
            file.delete()
        }
    }

    override fun stop() {
        tts?.stop()
        pending.values.forEach { it.fail("stopped") }
    }

    override fun release() {
        stop()
        tts?.shutdown()
        tts = null
        pending.clear()
        lastError = null
    }

    private fun createEngine(): TextToSpeech? {
        val latch = CountDownLatch(1)
        val result = AtomicInteger(-1)
        val engine = TextToSpeech(appContext) { status ->
            result.set(status)
            latch.countDown()
        }
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS) ||
            result.get() != TextToSpeech.SUCCESS
        ) {
            engine.shutdown()
            lastError = "system text-to-speech unavailable"
            return null
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                waiterFor(utteranceId)?.done?.countDown()
            }

            override fun onError(utteranceId: String?) {
                waiterFor(utteranceId)?.fail("system TTS synthesis failed")
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                waiterFor(utteranceId)?.fail("system TTS failed ($errorCode)")
            }
        })
        tts = engine
        return engine
    }

    private fun waiterFor(utteranceId: String?): Pending? = utteranceId?.let { pending[it] }

    private fun localeFor(language: String): Locale = when (TtsLanguages.code(language)) {
        "pl" -> Locale("pl", "PL")
        "en" -> Locale("en", "US")
        else -> Locale(TtsLanguages.code(language))
    }
}
