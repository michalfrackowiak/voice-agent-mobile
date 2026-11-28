package com.voiceagent.mobile

import com.voiceagent.mobile.audio.AudioConstants
import com.voiceagent.mobile.conversation.BookingAgent
import com.voiceagent.mobile.conversation.ConversationPrompts
import com.voiceagent.mobile.telecom.VoiceAgentEvent
import com.voiceagent.mobile.telecom.VoiceAgentEventBus
import com.voiceagent.mobile.tts.AudioData
import com.voiceagent.mobile.tts.BargeInDetector
import com.voiceagent.mobile.tts.PcmPlayback
import com.voiceagent.mobile.tts.PcmResampler
import com.voiceagent.mobile.tts.TtsEngine
import com.voiceagent.mobile.tts.TtsOutputRouter
import com.voiceagent.mobile.tts.TtsPhraseCatalog
import com.voiceagent.mobile.tts.TtsResult
import com.voiceagent.mobile.tts.WavDecoder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class TtsPipelineTest {
    @Test
    fun `wav decoder reads pcm16`() {
        val audio = WavDecoder.decode(wav16(0, 1_000, -1_000, 32_767))
        assertEquals(16_000, audio.sampleRate)
        assertEquals(1, audio.channels)
        assertArrayEquals(shortArrayOf(0, 1_000, -1_000, 32_767), PcmResampler.toShorts(audio.pcm))
        assertEquals(200L, AudioData(ByteArray(6_400), 16_000, 1).durationMs)
    }

    @Test
    fun `empty audio is never reported as successful speech`() {
        val empty = AudioData(ByteArray(0), 16_000, 1)
        assertFalse(TtsResult(empty).ok)
        assertFalse(TtsResult.success(empty).ok)
        assertNotNull(TtsResult.success(empty).error)
        assertTrue(TtsResult.success(AudioData(ByteArray(2), 16_000, 1)).ok)
    }

    @Test
    fun `empty synthesis output falls back to the next engine`() {
        val emptyCalls = Collections.synchronizedList(mutableListOf<String>())
        val spoken = Collections.synchronizedList(mutableListOf<String>())
        val emptyEngine = object : TtsEngine {
            override val id: String = "empty"
            override fun initialize(language: String): Boolean = true
            override fun synthesize(text: String, language: String): TtsResult {
                emptyCalls += text
                return TtsResult(AudioData(ByteArray(0), 16_000, 1))
            }
            override fun stop() = Unit
            override fun release() = Unit
        }
        val router = TtsOutputRouter(
            engines = listOf(emptyEngine, recordingEngine("recorded", spoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )
        try {
            router.speak("greeting")
            router.awaitIdle()
            assertEquals(listOf("greeting"), emptyCalls)
            assertEquals(listOf("greeting"), spoken)
        } finally {
            router.shutdown()
        }
    }

    @Test
    fun `wav decoder handles extensible stereo with an extra chunk`() {
        val wav = riff(
            data = pcm16(listOf(1_000, 3_000, 2_000, 4_000)),
            sampleRate = 8_000,
            channels = 2,
            bits = 16,
            format = 0xFFFE,
            extensible = true,
            junk = true,
        )
        val audio = WavDecoder.decode(wav)
        assertEquals(8_000, audio.sampleRate)
        assertEquals(2, audio.channels)
        assertArrayEquals(
            shortArrayOf(1_000, 3_000, 2_000, 4_000),
            PcmResampler.toShorts(audio.pcm),
        )
    }

    @Test
    fun `resampler downmixes and resamples to call format`() {
        val source = AudioData(pcm16(listOf(1_000, 3_000, 2_000, 4_000)), 8_000, 2)
        val call = PcmResampler.toCallAudio(source)
        assertEquals(AudioConstants.SAMPLE_RATE, call.sampleRate)
        assertEquals(1, call.channels)
        // Downmix -> [2000, 3000], then linear interpolation to 16 kHz -> [2000, 2500, 3000, 3000].
        assertArrayEquals(
            shortArrayOf(2_000, 2_500, 3_000, 3_000),
            PcmResampler.toShorts(call.pcm),
        )
    }

    @Test
    fun `playback pads last frame and stops on cancellation`() {
        val playback = PcmPlayback(frameBytes = 4, frameMs = 1, sleeper = { })
        val frames = playback.frames(byteArrayOf(1, 2, 3, 4, 5))
        assertEquals(2, frames.size)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), frames[0])
        assertArrayEquals(byteArrayOf(5, 0, 0, 0), frames[1])

        var cancelled = false
        val emitted = ArrayList<ByteArray>()
        val completed = playback.stream(
            byteArrayOf(1, 2, 3, 4, 5),
            onFrame = { emitted += it; cancelled = true },
            cancelled = { cancelled },
        )
        assertFalse(completed)
        assertEquals(1, emitted.size)
    }

    @Test
    fun `barge in requires sustained caller speech`() {
        val detector = BargeInDetector(rmsThreshold = 100.0, requiredFrames = 3, skipFrames = 1)
        val loud = constantFrame(8_000)
        detector.arm()
        assertFalse(detector.accept(loud)) // agent audio onset is ignored
        assertFalse(detector.accept(constantFrame(0)))
        assertFalse(detector.accept(loud))
        assertFalse(detector.accept(loud))
        assertTrue(detector.accept(loud))
    }

    @Test
    fun `barge in detector latches until rearmed`() {
        val detector = BargeInDetector(rmsThreshold = 100.0, requiredFrames = 3, skipFrames = 1)
        val loud = constantFrame(8_000)

        detector.arm()
        assertFalse(detector.accept(loud)) // skipped onset
        assertFalse(detector.accept(loud))
        assertFalse(detector.accept(loud))
        assertTrue(detector.accept(loud))  // fires once

        // Continued loud audio must not retrigger the same armed window.
        assertFalse(detector.accept(loud))
        assertFalse(detector.accept(loud))

        detector.arm()
        assertFalse(detector.accept(loud)) // skipped onset after re-arm
    }

    @Test
    fun `catalog maps fixed prompts but not dynamic readbacks`() {
        val entry = TtsPhraseCatalog.forText(ConversationPrompts.greeting("pl"), "pl")
        assertEquals("greeting", entry?.key?.name)
        assertEquals("pl_greeting.wav", entry?.fileName)
        assertNull(TtsPhraseCatalog.forText("Rezerwacja od dwunastego lipca.", "pl"))
        assertEquals(16, TtsPhraseCatalog.entries("en").size)
    }

    @Test
    fun `greeting and date question are catalogued separately so the first turn can be split`() {
        val greeting = ConversationPrompts.greeting("en")
        val askDates = ConversationPrompts.askDates("en")

        assertEquals("greeting", TtsPhraseCatalog.forText(greeting, "en")?.key?.name)
        assertEquals("ask_dates", TtsPhraseCatalog.forText(askDates, "en")?.key?.name)
        // The combined first-turn string matches no recording; it must be emitted as two prompts.
        assertNull(TtsPhraseCatalog.forText("$greeting $askDates", "en"))
    }

    @Test
    fun `warmed prompts are keyed by language`() {
        var language = "pl"
        val engine = FakeEngine(
            "recorded",
            TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES), 16_000, 1)),
        )
        val router = TtsOutputRouter(
            engines = listOf(engine),
            languageProvider = { language },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )

        router.warmUp(listOf("hello"))
        router.awaitIdle()
        assertEquals(1, engine.synthesizeCalls)
        assertEquals(1, router.cachedEntries)

        language = "en"
        router.speak("hello")
        router.awaitIdle()
        assertEquals(2, engine.synthesizeCalls)
        router.shutdown()
    }

    @Test
    fun `engine is initialized for every spoken language`() {
        var language = "pl"
        val engine = FakeEngine(
            "android",
            TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES), 16_000, 1)),
        )
        val router = TtsOutputRouter(
            engines = listOf(engine),
            languageProvider = { language },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )

        router.speak("dynamic readback")
        router.awaitIdle()
        language = "en"
        router.speak("dynamic readback")
        router.awaitIdle()

        assertEquals(listOf("pl", "en"), engine.initializedLanguages)
        router.shutdown()
    }

    @Test
    fun `cross-language transcript reply is synthesized in the prompt language`() {
        val spoken = Collections.synchronizedList(mutableListOf<String>())
        val engine = object : TtsEngine {
            override val id: String = "fake"
            override fun initialize(language: String): Boolean = true
            override fun synthesize(text: String, language: String): TtsResult {
                spoken += "$language:$text"
                return TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES), 16_000, 1))
            }
            override fun stop() = Unit
            override fun release() = Unit
        }
        val router = TtsOutputRouter(
            engines = listOf(engine),
            languageProvider = { "pl" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )
        val agent = BookingAgent(
            languageProvider = { "pl" },
            callerNumberProvider = { "600100200" },
        )

        try {
            router.attach() // TTS before the agent so the greeting sees a reset generation.
            agent.attach()
            VoiceAgentEventBus.emit(VoiceAgentEvent.CallStarted)
            router.awaitIdle()
            spoken.clear()
            assertEquals("pl", agent.session.language)

            VoiceAgentEventBus.emit(
                VoiceAgentEvent.TranscriptReceived("I would like to book a room", "pl", 0.9f),
            )
            router.awaitIdle()

            assertEquals("en", agent.session.language)
            assertTrue("expected an English reply, got $spoken", spoken.isNotEmpty())
            assertTrue("every prompt must use en, got $spoken", spoken.all { it.startsWith("en:") })
        } finally {
            agent.detach()
            router.detach()
            router.shutdown()
        }
    }

    @Test
    fun `router falls back to recordings and streams call frames`() {
        val failing = FakeEngine("lan", TtsResult.failure("offline"))
        val recorded = FakeEngine(
            "recorded",
            TtsResult(AudioData(pcm16(listOf(1, 2, 3)), 8_000, 2)),
        )
        val sent = ArrayList<ByteArray>()
        val router = TtsOutputRouter(
            engines = listOf(failing, recorded),
            languageProvider = { "en" },
            sendPcm = { sent += it },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )
        router.speak("hello")
        router.awaitIdle()

        assertTrue(router.status.startsWith("spoken (recorded)"))
        assertEquals(1, sent.size)
        assertEquals(AudioConstants.FRAME_BYTES, sent[0].size)
        assertEquals(1, failing.synthesizeCalls)
        assertEquals(1, recorded.synthesizeCalls)
        router.shutdown()
    }

    @Test
    fun `call recovered status survives worker reset`() {
        val engine = FakeEngine(
            "recorded",
            TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES), 16_000, 1)),
        )
        val router = TtsOutputRouter(
            engines = listOf(engine),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )

        router.onEvent(VoiceAgentEvent.CallRecovered("call-1"))
        router.awaitIdle()
        assertEquals("ready (call recovered)", router.status)

        // A normal new call still reports the plain ready status.
        router.onEvent(VoiceAgentEvent.CallStarted)
        router.awaitIdle()
        assertEquals("ready", router.status)

        router.shutdown()
    }

    @Test
    fun `response queued before hangup is not spoken in the next call`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val synthesized = ArrayList<String>()
        var blockedOnce = false
        val engine = object : TtsEngine {
            override val id: String = "recorded"

            override fun initialize(language: String): Boolean {
                if (!blockedOnce) {
                    blockedOnce = true
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                }
                return true
            }

            override fun synthesize(text: String, language: String): TtsResult {
                synthesized += text
                return TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES), 16_000, 1))
            }

            override fun stop() = Unit

            override fun release() = Unit
        }
        val router = TtsOutputRouter(
            engines = listOf(engine),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )

        try {
            router.warmUp(listOf("warm"))
            assertTrue(entered.await(5, TimeUnit.SECONDS))

            router.onEvent(VoiceAgentEvent.ResponseGenerated("stale from previous call"))
            router.onEvent(VoiceAgentEvent.CallEnded)
            router.onEvent(VoiceAgentEvent.CallStarted)
            router.onEvent(VoiceAgentEvent.ResponseGenerated("greeting for next call"))

            release.countDown()
            router.awaitIdle()

            assertEquals(listOf("warm", "greeting for next call"), synthesized)
        } finally {
            release.countDown()
            router.shutdown()
        }
    }

    @Test
    fun `caller audio interrupts playback`() {
        val routerRef = arrayOfNulls<TtsOutputRouter>(1)
        val loud = constantFrame(8_000)
        val playback = PcmPlayback(
            frameBytes = AudioConstants.FRAME_BYTES,
            frameMs = 1,
            sleeper = { repeat(7) { routerRef[0]?.onEvent(VoiceAgentEvent.AudioReceived(loud)) } },
        )
        val engine = FakeEngine(
            "recorded",
            TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES * 20), 16_000, 1)),
        )
        var clears = 0
        val router = TtsOutputRouter(
            engines = listOf(engine),
            languageProvider = { "pl" },
            sendPcm = { },
            clearPlayback = { clears++ },
            playback = playback,
        )
        routerRef[0] = router
        router.speak("test")
        router.awaitIdle()

        assertEquals("interrupted by caller", router.status)
        assertTrue(router.framesPlayed < 20)
        assertTrue(clears >= 1)
        assertTrue(engine.stopped)
        router.shutdown()
    }

    @Test
    fun `barge in cancels queued responses in the same call`() {
        val routerRef = arrayOfNulls<TtsOutputRouter>(1)
        val loud = constantFrame(8_000)
        val playback = PcmPlayback(
            frameBytes = AudioConstants.FRAME_BYTES,
            frameMs = 1,
            sleeper = { repeat(7) { routerRef[0]?.onEvent(VoiceAgentEvent.AudioReceived(loud)) } },
        )
        val engine = FakeEngine(
            "recorded",
            TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES * 20), 16_000, 1)),
        )
        val router = TtsOutputRouter(
            engines = listOf(engine),
            languageProvider = { "pl" },
            sendPcm = { },
            clearPlayback = { },
            playback = playback,
        )
        routerRef[0] = router

        router.speak("first")
        router.speak("second")
        router.awaitIdle()

        assertEquals(1, engine.synthesizeCalls)
        router.shutdown()
    }

    @Test
    fun `call started greeting requires tts router before booking agent`() {
        val spoken = java.util.Collections.synchronizedList(mutableListOf<String>())
        val engine = object : TtsEngine {
            override val id: String = "fake"
            override fun initialize(language: String): Boolean = true
            override fun synthesize(text: String, language: String): TtsResult {
                spoken += "$language:$text"
                return TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES), 16_000, 1))
            }
            override fun stop() = Unit
            override fun release() = Unit
        }
        val router = TtsOutputRouter(
            engines = listOf(engine),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )
        val agent = BookingAgent(languageProvider = { "en" }, callerNumberProvider = { "600100200" })

        try {
            // Bad post-reconfigure order: agent sees CallStarted before TTS resets generation.
            agent.attach()
            router.attach()
            VoiceAgentEventBus.emit(VoiceAgentEvent.CallStarted)
            router.awaitIdle()
            val afterBadOrder = spoken.size

            VoiceAgentEventBus.emit(VoiceAgentEvent.CallEnded)
            router.awaitIdle()

            // Restore invariant: TTS before BookingAgent.
            agent.detach()
            agent.attach()
            VoiceAgentEventBus.emit(VoiceAgentEvent.CallStarted)
            router.awaitIdle()

            assertEquals(0, afterBadOrder)
            assertTrue(spoken.size > afterBadOrder)
        } finally {
            agent.detach()
            router.detach()
            router.shutdown()
        }
    }

    @Test
    fun `handoff clears retired playback before the successor streams audio`() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val old = TtsOutputRouter(
            engines = listOf(recordingEngine("recorded", mutableListOf())),
            languageProvider = { "en" },
            sendPcm = { events += "pcm" },
            clearPlayback = { events += "retired-clear" },
            playback = noWaitPlayback(),
        )
        val next = TtsOutputRouter(
            engines = listOf(recordingEngine("recorded", mutableListOf())),
            languageProvider = { "en" },
            sendPcm = { events += "pcm" },
            clearPlayback = { events += "successor-clear" },
            playback = noWaitPlayback(),
        )

        try {
            old.beginHandoff(next)
            next.speak("successor prompt")
            next.awaitIdle()
            old.transferPendingTo(next)

            assertEquals("retired-clear", events.firstOrNull())
            assertEquals(1, events.count { it == "retired-clear" })
        } finally {
            runCatching { old.shutdown() }
            next.shutdown()
        }
    }

    @Test
    fun `reconfigure replays a prompt whose synthesis was in flight`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val newSpoken = Collections.synchronizedList(mutableListOf<String>())
        val slowRecordingEngine = object : TtsEngine {
            override val id: String = "recorded"
            override fun initialize(language: String): Boolean = true
            override fun synthesize(text: String, language: String): TtsResult {
                entered.countDown()
                release.await(5, TimeUnit.SECONDS)
                return TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES), 16_000, 1))
            }
            override fun stop() = Unit
            override fun release() = Unit
        }
        val old = TtsOutputRouter(
            engines = listOf(slowRecordingEngine),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )
        val next = TtsOutputRouter(
            engines = listOf(languageRecordingEngine(newSpoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )

        try {
            old.speak("in-flight greeting", "en")
            assertTrue(entered.await(5, TimeUnit.SECONDS))

            old.transferPendingTo(next)
            release.countDown()
            next.awaitIdle()

            assertEquals(listOf("en:in-flight greeting"), newSpoken)
        } finally {
            release.countDown()
            runCatching { old.shutdown() }
            next.shutdown()
        }
    }

    @Test
    fun `reconfigure replays a prompt interrupted during playback`() {
        val newSpoken = Collections.synchronizedList(mutableListOf<String>())
        val oldRef = arrayOfNulls<TtsOutputRouter>(1)
        var beganHandoff = false

        val next = TtsOutputRouter(
            engines = listOf(languageRecordingEngine(newSpoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )
        val old = TtsOutputRouter(
            engines = listOf(object : TtsEngine {
                override val id: String = "recorded"
                override fun initialize(language: String): Boolean = true
                override fun synthesize(text: String, language: String): TtsResult =
                    TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES * 3), 16_000, 1))
                override fun stop() = Unit
                override fun release() = Unit
            }),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = PcmPlayback(
                frameBytes = AudioConstants.FRAME_BYTES,
                frameMs = 1,
                sleeper = {
                    if (!beganHandoff) {
                        beganHandoff = true
                        oldRef[0]!!.beginHandoff(next)
                    }
                },
            ),
        )
        oldRef[0] = old

        try {
            old.speak("in-flight prompt", "en")
            old.awaitIdle()
            old.transferPendingTo(next)
            next.awaitIdle()

            assertEquals(listOf("en:in-flight prompt"), newSpoken)
        } finally {
            runCatching { old.shutdown() }
            next.shutdown()
        }
    }

    @Test
    fun `handoff during playback interruption race does not drop prompt`() {
        val nextSpoken = Collections.synchronizedList(mutableListOf<String>())
        val nextSpoke = CountDownLatch(1)
        val firstFrameSent = CountDownLatch(1)
        val allowSendReturn = CountDownLatch(1)
        var firstFrame = true

        val old = TtsOutputRouter(
            engines = listOf(object : TtsEngine {
                override val id: String = "recorded"
                override fun initialize(language: String): Boolean = true
                override fun synthesize(text: String, language: String): TtsResult =
                    TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES * 3), 16_000, 1))
                override fun stop() = Unit
                override fun release() = Unit
            }),
            languageProvider = { "en" },
            sendPcm = {
                if (firstFrame) {
                    firstFrame = false
                    firstFrameSent.countDown()
                    assertTrue(allowSendReturn.await(5, TimeUnit.SECONDS))
                }
            },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )
        val next = TtsOutputRouter(
            engines = listOf(object : TtsEngine {
                override val id: String = "recorded"
                override fun initialize(language: String): Boolean = true
                override fun synthesize(text: String, language: String): TtsResult {
                    nextSpoken += "$language:$text"
                    nextSpoke.countDown()
                    return TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES), 16_000, 1))
                }
                override fun stop() = Unit
                override fun release() = Unit
            }),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )

        try {
            old.speak("in-flight prompt", "en")
            assertTrue(firstFrameSent.await(5, TimeUnit.SECONDS))

            old.transferPendingTo(next)
            allowSendReturn.countDown()
            assertTrue(nextSpoke.await(5, TimeUnit.SECONDS))
            next.awaitIdle()

            assertEquals(listOf("en:in-flight prompt"), nextSpoken)
        } finally {
            allowSendReturn.countDown()
            runCatching { old.shutdown() }
            next.shutdown()
        }
    }

    @Test
    fun `reconfigure replays prompts queued on the old router`() {
        val started = CountDownLatch(1)
        val blocker = CountDownLatch(1)
        val oldWorker = Executors.newSingleThreadExecutor { Thread(it, "old-tts-test") }
        val oldSpoken = Collections.synchronizedList(mutableListOf<String>())
        val newSpoken = Collections.synchronizedList(mutableListOf<String>())
        val old = TtsOutputRouter(
            engines = listOf(recordingEngine("recorded", oldSpoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
            worker = oldWorker,
        )
        val next = TtsOutputRouter(
            engines = listOf(recordingEngine("recorded", newSpoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )

        try {
            // Occupy the old worker so the queued prompt cannot start before the handoff.
            oldWorker.execute { started.countDown(); blocker.await() }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            old.speak("queued greeting")
            assertEquals(listOf("queued greeting"), old.pendingTexts())

            old.transferPendingTo(next)
            blocker.countDown() // old worker resumes; its stale render is dropped by generation
            next.awaitIdle()

            assertEquals(listOf("queued greeting"), newSpoken)
            assertFalse(oldSpoken.contains("queued greeting"))
        } finally {
            blocker.countDown()
            oldWorker.shutdownNow()
            next.shutdown()
        }
    }

    @Test
    fun `reconfigure replays a queued prompt in its own language`() {
        val started = CountDownLatch(1)
        val blocker = CountDownLatch(1)
        val oldWorker = Executors.newSingleThreadExecutor { Thread(it, "old-tts-language-test") }
        val newSpoken = Collections.synchronizedList(mutableListOf<String>())
        val languageRecordingEngine = object : TtsEngine {
            override val id: String = "recorded"
            override fun initialize(language: String): Boolean = true
            override fun synthesize(text: String, language: String): TtsResult {
                newSpoken += "$language:$text"
                return TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES), 16_000, 1))
            }
            override fun stop() = Unit
            override fun release() = Unit
        }
        val old = TtsOutputRouter(
            engines = listOf(recordingEngine("recorded", mutableListOf())),
            languageProvider = { "pl" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
            worker = oldWorker,
        )
        val next = TtsOutputRouter(
            engines = listOf(languageRecordingEngine),
            languageProvider = { "pl" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )

        try {
            oldWorker.execute { started.countDown(); blocker.await() }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            old.speak("queued english greeting", "en")

            old.transferPendingTo(next)
            blocker.countDown()
            next.awaitIdle()

            assertEquals(listOf("en:queued english greeting"), newSpoken)
        } finally {
            blocker.countDown()
            oldWorker.shutdownNow()
            next.shutdown()
        }
    }

    @Test
    fun `late dispatch to a handed-off router reaches the successor`() {
        val oldSpoken = Collections.synchronizedList(mutableListOf<String>())
        val newSpoken = Collections.synchronizedList(mutableListOf<String>())
        val old = TtsOutputRouter(
            engines = listOf(recordingEngine("recorded", oldSpoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )
        val next = TtsOutputRouter(
            engines = listOf(recordingEngine("recorded", newSpoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )

        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        // Subscribed first so an emit snapshot contains this blocker before the old router.
        val blocker = VoiceAgentEventBus.Listener {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val emitted = Thread {
            VoiceAgentEventBus.emit(VoiceAgentEvent.ResponseGenerated("late greeting"))
        }
        VoiceAgentEventBus.subscribe(blocker)
        old.attach()
        try {
            emitted.start()
            assertTrue(entered.await(5, TimeUnit.SECONDS)) // snapshot is fixed with old included
            old.transferPendingTo(next)
            release.countDown()
            emitted.join(5_000)
            next.awaitIdle()

            assertEquals(listOf("late greeting"), newSpoken)
            assertTrue(oldSpoken.isEmpty())
        } finally {
            release.countDown()
            emitted.join(5_000)
            VoiceAgentEventBus.unsubscribe(blocker)
            old.detach()
            runCatching { old.shutdown() }
            next.shutdown()
        }
    }

    @Test
    fun `late response after handoff does not survive successor lifecycle change`() {
        val oldSpoken = Collections.synchronizedList(mutableListOf<String>())
        val newSpoken = Collections.synchronizedList(mutableListOf<String>())
        val old = TtsOutputRouter(
            engines = listOf(languageRecordingEngine(oldSpoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )
        val next = TtsOutputRouter(
            engines = listOf(languageRecordingEngine(newSpoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blocker = VoiceAgentEventBus.Listener {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val emitter = Thread {
            VoiceAgentEventBus.emit(VoiceAgentEvent.ResponseGenerated("stale prompt", "en"))
        }

        VoiceAgentEventBus.subscribe(blocker)
        old.attach()
        try {
            emitter.start()
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            old.transferPendingTo(next)
            next.onEvent(VoiceAgentEvent.CallEnded)
            next.awaitIdle()
            release.countDown()
            emitter.join(5_000)
            next.awaitIdle()

            assertTrue("stale response must not survive hangup: $newSpoken", newSpoken.isEmpty())
            assertEquals(emptyList<String>(), oldSpoken)
        } finally {
            release.countDown()
            emitter.join(5_000)
            VoiceAgentEventBus.unsubscribe(blocker)
            old.detach()
            runCatching { old.shutdown() }
            next.shutdown()
        }
    }

    @Test
    fun `late response snapshotted before hangup is not spoken into the new call`() {
        val spoken = Collections.synchronizedList(mutableListOf<String>())
        val router = TtsOutputRouter(
            engines = listOf(recordingEngine("recorded", spoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        // Subscribed first so the emit snapshot holds the blocker ahead of the router.
        val blocker = VoiceAgentEventBus.Listener {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val emitter = Thread {
            VoiceAgentEventBus.emit(VoiceAgentEvent.ResponseGenerated("stale prompt", "en"))
        }

        VoiceAgentEventBus.subscribe(blocker)
        router.attach()
        try {
            emitter.start()
            assertTrue(entered.await(5, TimeUnit.SECONDS)) // snapshot is fixed with router included

            // Lifecycle advances on the main thread while emit() is parked in the blocker, so the
            // stale ResponseGenerated is dispatched only after the router owns a new generation.
            router.onEvent(VoiceAgentEvent.CallEnded)
            router.onEvent(VoiceAgentEvent.CallStarted)
            router.awaitIdle()

            release.countDown()
            emitter.join(5_000)
            router.awaitIdle()

            assertEquals("stale response must not survive hangup: $spoken", emptyList<String>(), spoken)
        } finally {
            release.countDown()
            emitter.join(5_000)
            VoiceAgentEventBus.unsubscribe(blocker)
            router.detach()
            router.shutdown()
        }
    }

    @Test
    fun `late call ended dispatch after handoff cancels replayed prompt`() {
        val newSpoken = Collections.synchronizedList(mutableListOf<String>())
        val oldStarted = CountDownLatch(1)
        val oldRelease = CountDownLatch(1)
        val newStarted = CountDownLatch(1)
        val newRelease = CountDownLatch(1)
        val oldWorker = Executors.newSingleThreadExecutor { Thread(it, "old-tts-ended-test") }
        val newWorker = Executors.newSingleThreadExecutor { Thread(it, "new-tts-ended-test") }
        val old = TtsOutputRouter(
            engines = listOf(recordingEngine("recorded", mutableListOf())),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
            worker = oldWorker,
        )
        val next = TtsOutputRouter(
            engines = listOf(languageRecordingEngine(newSpoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
            worker = newWorker,
        )
        val emitLatch = CountDownLatch(1)
        val releaseEmit = CountDownLatch(1)
        val blocker = VoiceAgentEventBus.Listener { event ->
            if (event == VoiceAgentEvent.CallEnded) {
                emitLatch.countDown()
                releaseEmit.await(5, TimeUnit.SECONDS)
            }
        }
        val emitter = Thread { VoiceAgentEventBus.emit(VoiceAgentEvent.CallEnded) }

        try {
            oldWorker.execute { oldStarted.countDown(); oldRelease.await(5, TimeUnit.SECONDS) }
            newWorker.execute { newStarted.countDown(); newRelease.await(5, TimeUnit.SECONDS) }
            assertTrue(oldStarted.await(2, TimeUnit.SECONDS))
            assertTrue(newStarted.await(2, TimeUnit.SECONDS))

            VoiceAgentEventBus.subscribe(blocker)
            old.attach()
            emitter.start()
            assertTrue(emitLatch.await(5, TimeUnit.SECONDS)) // emit snapshot still contains old

            old.speak("stale prompt")
            old.transferPendingTo(next)
            releaseEmit.countDown()
            emitter.join(5_000) // late CallEnded is delivered to old, which must forward it

            oldRelease.countDown()
            newRelease.countDown()
            next.awaitIdle()

            assertTrue("stale prompt must not survive hangup: $newSpoken", newSpoken.isEmpty())
        } finally {
            releaseEmit.countDown()
            oldRelease.countDown()
            newRelease.countDown()
            emitter.join(5_000)
            VoiceAgentEventBus.unsubscribe(blocker)
            old.detach()
            runCatching { old.shutdown() }
            next.shutdown()
            oldWorker.shutdownNow()
            newWorker.shutdownNow()
        }
    }

    @Test
    fun `call ended during handoff prevents replay on the successor`() {
        val newSpoken = Collections.synchronizedList(mutableListOf<String>())
        val oldStarted = CountDownLatch(1)
        val oldRelease = CountDownLatch(1)
        val oldWorker = Executors.newSingleThreadExecutor { Thread(it, "old-tts-handoff-test") }
        val old = TtsOutputRouter(
            engines = listOf(recordingEngine("recorded", mutableListOf())),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
            worker = oldWorker,
        )
        val next = TtsOutputRouter(
            engines = listOf(languageRecordingEngine(newSpoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )

        try {
            oldWorker.execute { oldStarted.countDown(); oldRelease.await(5, TimeUnit.SECONDS) }
            assertTrue(oldStarted.await(2, TimeUnit.SECONDS))
            old.speak("stale prompt")

            old.beginHandoff(next)
            old.onEvent(VoiceAgentEvent.CallEnded) // forwarded to next before the replay
            oldRelease.countDown()
            old.transferPendingTo(next)
            next.awaitIdle()

            assertTrue("stale prompt must not survive hangup: $newSpoken", newSpoken.isEmpty())
        } finally {
            oldRelease.countDown()
            runCatching { old.shutdown() }
            next.shutdown()
            oldWorker.shutdownNow()
        }
    }

    @Test
    fun `retired router does not forward direct speech after successor generation changes`() {
        val oldSpoken = Collections.synchronizedList(mutableListOf<String>())
        val newSpoken = Collections.synchronizedList(mutableListOf<String>())
        val old = TtsOutputRouter(
            engines = listOf(recordingEngine("recorded", oldSpoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )
        val next = TtsOutputRouter(
            engines = listOf(recordingEngine("recorded", newSpoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
        )

        try {
            old.transferPendingTo(next)
            next.onEvent(VoiceAgentEvent.CallEnded)
            next.awaitIdle()

            old.speak("stale direct prompt")
            next.awaitIdle()

            assertTrue("stale prompt must not be forwarded: $newSpoken", newSpoken.isEmpty())
            assertTrue(oldSpoken.isEmpty())
        } finally {
            runCatching { old.shutdown() }
            next.shutdown()
        }
    }

    @Test
    fun `stop before queued render starts removes pending prompt`() {
        val spoken = Collections.synchronizedList(mutableListOf<String>())
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor { Thread(it, "stale-tts-test") }
        val router = TtsOutputRouter(
            engines = listOf(recordingEngine("recorded", spoken)),
            languageProvider = { "en" },
            sendPcm = { },
            clearPlayback = { },
            playback = noWaitPlayback(),
            worker = worker,
        )

        try {
            worker.execute { started.countDown(); release.await(5, TimeUnit.SECONDS) }
            assertTrue(started.await(5, TimeUnit.SECONDS))

            router.speak("stale prompt")
            assertEquals(listOf("stale prompt"), router.pendingTexts())

            router.stopCurrent()
            release.countDown()
            router.awaitIdle()

            assertEquals(0, pendingList(router).size)
        } finally {
            release.countDown()
            runCatching { router.shutdown() }
            worker.shutdownNow()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun pendingList(router: TtsOutputRouter): MutableList<Any> {
        val field = TtsOutputRouter::class.java.getDeclaredField("pending")
        field.isAccessible = true
        return field.get(router) as MutableList<Any>
    }

    private fun languageRecordingEngine(log: MutableList<String>) = object : TtsEngine {
        override val id: String = "recorded"
        override fun initialize(language: String): Boolean = true
        override fun synthesize(text: String, language: String): TtsResult {
            log += "$language:$text"
            return TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES), 16_000, 1))
        }
        override fun stop() = Unit
        override fun release() = Unit
    }

    private fun recordingEngine(id: String, log: MutableList<String>) = object : TtsEngine {
        override val id: String = id
        override fun initialize(language: String): Boolean = true
        override fun synthesize(text: String, language: String): TtsResult {
            log += text
            return TtsResult(AudioData(ByteArray(AudioConstants.FRAME_BYTES), 16_000, 1))
        }
        override fun stop() = Unit
        override fun release() = Unit
    }

    private fun noWaitPlayback() = PcmPlayback(
        frameBytes = AudioConstants.FRAME_BYTES,
        frameMs = 1,
        sleeper = { },
    )

    private fun constantFrame(value: Int): ByteArray {
        val frame = ByteArray(AudioConstants.FRAME_BYTES)
        for (i in frame.indices step 2) {
            frame[i] = (value and 0xFF).toByte()
            frame[i + 1] = ((value shr 8) and 0xFF).toByte()
        }
        return frame
    }

    private fun wav16(vararg samples: Int): ByteArray = riff(
        data = pcm16(samples.asList()),
        sampleRate = 16_000,
        channels = 1,
        bits = 16,
        format = 1,
    )

    private fun pcm16(samples: List<Int>): ByteArray {
        val data = ByteArray(samples.size * 2)
        samples.forEachIndexed { index, sample ->
            data[index * 2] = (sample and 0xFF).toByte()
            data[index * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
        }
        return data
    }

    private fun riff(
        data: ByteArray,
        sampleRate: Int,
        channels: Int,
        bits: Int,
        format: Int,
        extensible: Boolean = false,
        junk: Boolean = false,
    ): ByteArray {
        val fmt = ByteArray(if (extensible) 40 else 16)
        put16(fmt, 0, format)
        put16(fmt, 2, channels)
        put32(fmt, 4, sampleRate)
        put32(fmt, 8, sampleRate * channels * bits / 8)
        put16(fmt, 12, channels * bits / 8)
        put16(fmt, 14, bits)
        if (extensible) {
            put16(fmt, 16, 22)
            put16(fmt, 18, bits)
            put32(fmt, 20, 0)
            put16(fmt, 24, 1) // SubFormat GUID starts with the real format tag (PCM)
        }

        val chunks = ByteArrayOutputStream()
        chunks.write("fmt ".toByteArray(Charsets.US_ASCII))
        write32(chunks, fmt.size)
        chunks.write(fmt)
        if (junk) {
            chunks.write("JUNK".toByteArray(Charsets.US_ASCII))
            write32(chunks, 3)
            chunks.write(byteArrayOf(1, 2, 3, 0)) // 3 bytes plus word padding
        }
        chunks.write("data".toByteArray(Charsets.US_ASCII))
        write32(chunks, data.size)
        chunks.write(data)
        if (data.size % 2 != 0) chunks.write(0)

        val body = chunks.toByteArray()
        val wav = ByteArrayOutputStream()
        wav.write("RIFF".toByteArray(Charsets.US_ASCII))
        write32(wav, 4 + body.size)
        wav.write("WAVE".toByteArray(Charsets.US_ASCII))
        wav.write(body)
        return wav.toByteArray()
    }

    private fun put16(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }

    private fun put32(target: ByteArray, offset: Int, value: Int) {
        put16(target, offset, value)
        put16(target, offset + 2, value shr 16)
    }

    private fun write32(target: ByteArrayOutputStream, value: Int) {
        target.write(value and 0xFF)
        target.write((value shr 8) and 0xFF)
        target.write((value shr 16) and 0xFF)
        target.write((value shr 24) and 0xFF)
    }

    private class FakeEngine(
        override val id: String,
        private val result: TtsResult,
    ) : TtsEngine {
        var synthesizeCalls = 0
        var stopped = false
        val initializedLanguages = mutableListOf<String>()

        override fun initialize(language: String): Boolean {
            initializedLanguages += language
            return true
        }

        override fun synthesize(text: String, language: String): TtsResult {
            synthesizeCalls++
            return result
        }

        override fun stop() {
            stopped = true
        }

        override fun release() = Unit
    }
}
