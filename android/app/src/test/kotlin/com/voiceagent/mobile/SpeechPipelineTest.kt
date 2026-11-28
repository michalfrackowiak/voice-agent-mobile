package com.voiceagent.mobile

import com.voiceagent.mobile.speech.DisabledSttEngine
import com.voiceagent.mobile.speech.RecognitionPipeline
import com.voiceagent.mobile.speech.SttEngine
import com.voiceagent.mobile.speech.VoskSttEngine
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

class SpeechPipelineTest {
    @Test
    fun `stop preserves disabled stt status`() {
        val originalEngine = getField("engine") as SttEngine
        val originalActive = getField("active") as Boolean
        val originalCall = getField("callInProgress") as Boolean
        val originalWarmed = getField("warmedLanguage") as String?
        val originalStatus = RecognitionPipeline.status
        val originalLastPartial = getField("lastPartial") as String?
        try {
            setField("engine", DisabledSttEngine)
            setField("active", false)
            setField("callInProgress", true)
            setField("warmedLanguage", null)
            setField("status", "STT disabled by admin")
            invokeStop()
            drainWorker()
            assertEquals("STT disabled by admin", RecognitionPipeline.status)

            setField("warmedLanguage", "pl")
            setField("status", "STT disabled by admin")
            invokeStop()
            drainWorker()
            assertEquals("STT disabled by admin", RecognitionPipeline.status)

            setField("engine", VoskSttEngine())
            setField("active", false)
            setField("callInProgress", true)
            setField("warmedLanguage", null)
            setField("status", "idle")
            setField("active", true)
            invokeStop()
            drainWorker()
            assertEquals("idle", RecognitionPipeline.status)

            setField("warmedLanguage", "pl")
            setField("status", "idle")
            setField("active", true)
            invokeStop()
            drainWorker()
            assertEquals("idle (model warm)", RecognitionPipeline.status)
        } finally {
            setField("engine", originalEngine)
            setField("active", originalActive)
            setField("callInProgress", originalCall)
            setField("warmedLanguage", originalWarmed)
            setField("status", originalStatus)
            setField("lastPartial", originalLastPartial)
            invokeVadReset()
            drainWorker()
        }
    }

    private fun invokeStop() {
        val method = RecognitionPipeline.javaClass.getDeclaredMethod("stop")
        method.isAccessible = true
        method.invoke(RecognitionPipeline)
    }

    private fun invokeVadReset() {
        val vad = getField("vad") ?: return
        val method = vad.javaClass.getDeclaredMethod("reset")
        method.isAccessible = true
        method.invoke(vad)
    }

    private fun drainWorker() {
        val worker = getField("worker") as ExecutorService
        worker.submit { }.get(5, TimeUnit.SECONDS)
    }

    private fun getField(name: String): Any? {
        val field = RecognitionPipeline.javaClass.getDeclaredField(name)
        field.isAccessible = true
        return field.get(RecognitionPipeline)
    }

    private fun setField(name: String, value: Any?) {
        val field = RecognitionPipeline.javaClass.getDeclaredField(name)
        field.isAccessible = true
        field.set(RecognitionPipeline, value)
    }
}
