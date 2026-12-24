package com.jarvis.assistant.network

import com.jarvis.assistant.audio.CaptureHealth
import com.jarvis.assistant.audio.PlaybackQueue
import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.JarvisCommand
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VoiceRegressionTest {
    @Test fun fullScalePcmTransitionsDoNotOverflowFrequencyAnalysis() {
        val pcm = ByteArray(640)
        for (i in 0 until pcm.size / 2) {
            val sample = if (i % 2 == 0) Short.MIN_VALUE.toInt() else Short.MAX_VALUE.toInt()
            pcm[2 * i] = sample.toByte()
            pcm[2 * i + 1] = (sample shr 8).toByte()
        }
        val frequency = com.jarvis.assistant.audio.AudioUtils.analyzeFrequency(pcm, pcm.size)
        assertEquals(1f, frequency.amplitude, 0.0001f)
        assertEquals(1f, frequency.high, 0.0001f)
        assertTrue(frequency.bass.isFinite())
        assertTrue(frequency.mid.isFinite())
        assertTrue(frequency.pitchHz.isFinite())
    }

    @Test fun constantPcmDoesNotInventAVocalPitch() {
        val pcm = ByteArray(640) { if (it % 2 == 0) 0.toByte() else 16.toByte() }
        val frequency = com.jarvis.assistant.audio.AudioUtils.analyzeFrequency(pcm, pcm.size)
        assertTrue(frequency.amplitude > 0.1f)
        assertEquals(0f, frequency.pitchHz, 0.0001f)
        assertEquals(0f, frequency.high, 0.0001f)
    }

    @Test fun requestsBothTranscriptsWithoutChangingAudioMode() {
        val setup = JSONObject().put("mode", "AUDIO")
        LiveStreamGuard.requestTranscripts(setup)
        assertEquals("AUDIO", setup.getString("mode"))
        assertNotNull(setup.optJSONObject("inputAudioTranscription"))
        assertEquals("te-IN", setup.getJSONObject("inputAudioTranscription").getJSONArray("languageCodes").getString(0))
        assertNotNull(setup.optJSONObject("outputAudioTranscription"))
    }

    @Test fun inputDeltasAndCumulativeUpdatesComposeOneCommand() {
        val text = StringBuilder()
        listOf("టార్చ్", "టార్చ్ ఆన్", "చేయి", "టార్చ్ ఆన్ చేయి", ".").forEach {
            LiveStreamGuard.append(text, it)
        }
        assertEquals("టార్చ్ ఆన్ చేయి.", text.toString())
        assertEquals(JarvisCommand.Flash(true), CommandParser.parse(text.toString()).command)
    }

    @Test fun punctuatedCumulativeTranscriptsDoNotDuplicateDeviceCommands() {
        for (phrase in listOf("టార్చ్ ఆన్ చేయి", "Hey Jarvis, scroll up", "open WhatsApp")) {
            val transcript = StringBuilder()
            LiveStreamGuard.append(transcript, phrase)
            LiveStreamGuard.append(transcript, "$phrase.")
            assertEquals("$phrase.", transcript.toString())
            assertTrue(CommandParser.isExplicitDeviceControl(CommandParser.parse(transcript.toString())))
        }
        val output = StringBuilder("This is the first sentence")
        LiveStreamGuard.append(output, "This is the first sentence. Next one.", keepRepeatedPhrases = true)
        assertEquals("This is the first sentence. Next one.", output.toString())
        val distinct = StringBuilder("go")
        LiveStreamGuard.append(distinct, "google")
        assertEquals("go google", distinct.toString())
    }

    @Test fun repeatedTeluguPhraseIsClippedToOneCopy() {
        val part = "ఇప్పుడు నేను మీకు చెప్పగలను."
        val reply = StringBuilder()
        repeat(3) { LiveStreamGuard.append(reply, part, keepRepeatedPhrases = true) }
        val cut = requireNotNull(LiveStreamGuard.repeatedTailStart(reply.toString()))
        assertEquals(part, reply.substring(0, cut).trim())
    }

    @Test fun doesNotCutShortRepetitionsOrSimilarSentences() {
        assertNull(LiveStreamGuard.repeatedTailStart("yes yes yes yes"))
        assertNull(LiveStreamGuard.repeatedTailStart("ఇది మొదటి దశ. ఇది రెండవ దశ. ఇది మూడవ దశ."))
        assertNull(LiveStreamGuard.repeatedTailStart("The update is ready. The update is ready."))
    }

    @Test fun interruptionBoundaryDoesNotCompleteTheNewInput() {
        val gate = LiveTurnBoundary()
        gate.observeContent()
        gate.interrupt()
        assertFalse(gate.acceptsOutput())
        gate.observeContent() // incoming user speech during interruption
        assertFalse(gate.finish(true, false))
        assertFalse(gate.finish(false, true))
        assertFalse(gate.acceptsOutput())
        gate.observeContent()
        assertTrue(gate.acceptsOutput())
        assertTrue(gate.finish(true, false))
    }

    @Test fun toolReplayIsDeduplicatedPerSession() {
        val calls = LiveToolCalls()
        assertTrue(calls.accept("call-a"))
        assertFalse(calls.accept("call-a"))
        assertTrue(calls.accept("call-b"))
        assertTrue(calls.accept(""))
        assertTrue(calls.accept(""))
        calls.reset()
        assertTrue(calls.accept("call-a"))
    }

    @Test fun splitSamplesSurviveEmptyAndSingleByteChunks() {
        val queue = PlaybackQueue()
        val data = ByteArray(32) { it.toByte() }
        for (i in 0..data.size) {
            for (j in i..data.size) {
                queue.beginTurn()
                queue.offer(data.copyOfRange(0, i))
                queue.offer(data.copyOfRange(i, j))
                queue.offer(data.copyOfRange(j, data.size))
                val out = java.io.ByteArrayOutputStream()
                while (!queue.isEmpty()) {
                    val bytes = requireNotNull(queue.poll()).pcm
                    assertTrue(bytes.isNotEmpty() && bytes.size % 2 == 0)
                    out.write(bytes)
                }
                assertArrayEquals(data, out.toByteArray())
            }
        }
    }

    @Test fun liveBase64FragmentsReachPlaybackWithoutLosingAnyPcmBytes() {
        val queue = PlaybackQueue()
        val data = ByteArray(32) { (it * 7).toByte() }
        for (i in 0..data.size) {
            for (j in i..data.size) {
                queue.beginTurn()
                for (part in listOf(data.copyOfRange(0, i), data.copyOfRange(i, j), data.copyOfRange(j, data.size))) {
                    val encoded = java.util.Base64.getEncoder().encodeToString(part)
                    LiveStreamGuard.decodePcmChunk(encoded)?.let(queue::offer)
                }
                val out = java.io.ByteArrayOutputStream()
                while (!queue.isEmpty()) out.write(requireNotNull(queue.poll()).pcm)
                assertArrayEquals(data, out.toByteArray())
            }
        }
    }

    @Test fun livePcmDecoderHandlesEmptyMalformedAndWrappedBase64() {
        assertNull(LiveStreamGuard.decodePcmChunk(""))
        assertNull(LiveStreamGuard.decodePcmChunk("!invalid!"))
        assertArrayEquals(byteArrayOf(1), LiveStreamGuard.decodePcmChunk("AQ=="))
        assertArrayEquals(byteArrayOf(1, 2, 3), LiveStreamGuard.decodePcmChunk("AQ\nID"))
    }

    @Test fun liveTemporaryHttpFailuresRespectProviderBackoff() {
        val hint = """{"error":{"details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"95s"}]}}"""
        assertEquals(95000L, LiveStreamGuard.retryCooldownMs(429, true, null, hint))
        assertEquals(120000L, LiveStreamGuard.retryCooldownMs(503, false, "120", hint))
        assertEquals(30000L, LiveStreamGuard.retryCooldownMs(503, false, null, null))
        assertEquals(30000L, LiveStreamGuard.retryCooldownMs(502, false, null, null))
        assertEquals(30000L, LiveStreamGuard.retryCooldownMs(504, false, null, null))
        assertEquals(60000L, LiveStreamGuard.retryCooldownMs(0, true, null, null))
        assertNull(LiveStreamGuard.retryCooldownMs(401, false, "120", hint))
        assertNull(LiveStreamGuard.retryCooldownMs(404, false, null, null))
        assertNull(LiveStreamGuard.retryCooldownMs(0, false, null, null))
    }

    @Test fun incompleteSamplesNeverCrossTurnsOrFlushes() {
        val queue = PlaybackQueue()
        queue.offer(byteArrayOf(1))
        queue.beginTurn()
        queue.offer(byteArrayOf(2))
        queue.clear()
        queue.offer(byteArrayOf(3))
        assertTrue(queue.isEmpty())
        queue.offer(byteArrayOf(4))
        assertArrayEquals(byteArrayOf(3, 4), queue.poll()?.pcm)
    }

    @Test fun flushCancelsInFlightAsWellAsQueuedSpeech() {
        val queue = PlaybackQueue()
        queue.offer(ByteArray(3200) { 8 })
        queue.offer(ByteArray(3200) { 10 })
        val inFlight = requireNotNull(queue.poll())
        assertTrue(queue.isCurrent(inFlight))
        queue.clear()
        assertFalse(queue.isCurrent(inFlight))
        assertNull(queue.poll())
        queue.offer(inFlight.pcm)
        assertTrue(queue.isCurrent(requireNotNull(queue.poll())))
    }

    @Test fun speechPacketsAreDeduplicatedButSilenceAndNewTurnsArePreserved() {
        val queue = PlaybackQueue()
        val a = ByteArray(2400) { 12 }
        val b = ByteArray(2400) { 6 }
        queue.offer(a)
        queue.offer(b)
        queue.offer(a.copyOf())
        assertArrayEquals(a, queue.poll()?.pcm)
        assertArrayEquals(b, queue.poll()?.pcm)
        assertNull(queue.poll())
        queue.beginTurn()
        queue.offer(a)
        repeat(2) { queue.offer(ByteArray(2400)) }
        repeat(3) { assertNotNull(queue.poll()) }
        assertTrue(queue.isEmpty())
    }

    @Test fun recorderRecoversFromZeroAndNegativeReadsButToleratesTransientErrors() {
        val state = CaptureHealth()
        repeat(9) { assertFalse(state.needsRestart(-3)) }
        assertFalse(state.needsRestart(640))
        repeat(9) { assertFalse(state.needsRestart(0)) }
        assertTrue(state.needsRestart(-3))
    }

    @Test fun deadMicrophoneSkipsTransientWaitAndReplacementStartsFresh() {
        val state = CaptureHealth()
        repeat(8) { assertFalse(state.needsRestart(0)) }
        assertTrue(state.needsRestart(-6, deadObject = true))
        assertEquals(200L, state.nextRetryDelayMs())
        repeat(9) { assertFalse(state.needsRestart(-3)) }
        assertTrue(state.needsRestart(0))
        assertEquals(400L, state.nextRetryDelayMs())
        assertEquals(600L, state.nextRetryDelayMs())
        assertNull(state.nextRetryDelayMs())
    }

    @Test fun onlySustainedAudioRestoresCaptureRetries() {
        val state = CaptureHealth()
        assertEquals(200L, state.nextRetryDelayMs())
        repeat(50) { assertFalse(state.needsRestart(2)) }
        assertEquals(400L, state.nextRetryDelayMs())
        repeat(49) { assertFalse(state.needsRestart(640)) }
        assertFalse(state.needsRestart(0))
        assertFalse(state.needsRestart(640))
        assertEquals(600L, state.nextRetryDelayMs())
        repeat(49) { assertFalse(state.needsRestart(640)) }
        assertEquals(200L, state.nextRetryDelayMs())
    }

    @Test fun mixedLanguageDeviceCommandsAreAnchored() {
        fun parse(s: String) = CommandParser.parse(s).command
        assertEquals(JarvisCommand.Flash(false), parse("ఫ్లాష్ లైట్ ఆఫ్ చెయ్యి"))
        assertEquals(JarvisCommand.Flash(true), parse("హే జార్విస్, టార్చ్ ఆన్ చేయి!"))
        assertEquals(JarvisCommand.Flash(true), parse("torch on chey"))
        assertEquals(JarvisCommand.OpenApp("whatsapp"), parse("వాట్సాప్ ని ఓపెన్ చెయ్యి"))
        assertEquals(JarvisCommand.OpenApp("youtube"), parse("యూట్యూబ్ ఓపెన్ చేయి"))
        assertEquals(JarvisCommand.Volume(0, true, 1), parse("వాల్యూమ్ పెంచు"))
        assertEquals(JarvisCommand.Brightness(45), parse("బ్రైట్ నెస్ 45 శాతం పెట్టు"))
        assertFalse(CommandParser.isExplicitDeviceControl(CommandParser.parse("టార్చ్ ఆన్ చేయకు")))
        assertFalse(CommandParser.isExplicitDeviceControl(CommandParser.parse("don't turn on the flashlight")))
    }

    @Test fun mixedWakeWordsRouteOnlyExplicitControls() {
        fun route(text: String, tool: String) = CommandParser.directCommand(CommandParser.parse(text), tool)
        assertEquals(JarvisCommand.Flash(true), route("Hey Jarvis, turn on the flashlight", "set_flashlight"))
        assertEquals(JarvisCommand.Flash(false), route("హే Jarvis, switch the torch off", "set_flashlight"))
        assertEquals(JarvisCommand.Flash(true), route("Hey Jarvis, టార్చ్ ఆన్ చేయి", "set_flashlight"))
        assertEquals(JarvisCommand.Flash(false), route("హే Jarvis, ఫ్లాష్‌లైట్ ఆఫ్ చెయ్యి", "set_flashlight"))
        assertEquals(JarvisCommand.OpenApp("youtube"), route("Hey జార్విస్, YouTube ని ఓపెన్ చెయ్యండి", "open_app"))
        assertEquals(JarvisCommand.OpenApp("whatsapp"), route("Jarvis, please open WhatsApp", "open_app"))
        assertEquals(JarvisCommand.OpenApp("facebook"), route("ఫేస్‌బుక్ ఓపెన్ చేయి", "open_app"))
        assertEquals(JarvisCommand.Back, route("Hey Jarvis, వెనక్కి వెళ్లు", "press_key"))
        assertNull(route("tomorrow night open WhatsApp", "open_app"))
        assertNull(route("Hey Jarvis, టార్చ్ ఆన్ చేయకు", "set_flashlight"))
        assertNull(route("Hey Jarvis, don't open YouTube", "open_app"))
        assertNull(route("Hey Jarvis, scroll up", "press_key"))
        assertFalse(CommandParser.parse("Jarvisville, yes", isAwaitingConfirmation = true).command is JarvisCommand.ConfirmAction)
    }

    @Test fun scrollDirectionComesFromTheMatchedWordEvenWithAnAttachedSuffix() {
        for (text in listOf("స్క్రోల్ పైకి చేయి", "scroll పైకి", "స్క్రోల్ అప్చేయి", "scroll upchey", "పైకి scroll")) {
            assertEquals(text, JarvisCommand.Scroll("up"), CommandParser.parse(text).command)
        }
        for (text in listOf("scroll కిందికి", "స్క్రోల్ కిందకు చెయ్యి", "క్రిందికి స్క్రోల్", "scroll down")) {
            assertEquals(text, JarvisCommand.Scroll("down"), CommandParser.parse(text).command)
        }
        assertFalse(CommandParser.isExplicitDeviceControl(CommandParser.parse("స్క్రోల్ పైకి చేయవద్దు")))
    }

    @Test fun wakePrefixedLevelControlsUseTheSameToolAndLevel() {
        fun route(text: String, tool: String) = CommandParser.directCommand(CommandParser.parse(text), tool)
        assertEquals(JarvisCommand.Volume(0, true, 1), route("Hey Jarvis, volume up", "set_volume"))
        assertEquals(JarvisCommand.Volume(35), route("హే జార్విస్, set media volume to 35 percent", "set_volume"))
        assertEquals(JarvisCommand.Brightness(60), route("హే Jarvis, set screen brightness to 60%", "set_brightness"))
        assertEquals(JarvisCommand.Brightness(0, true, -20), route("Jarvis, brightness down", "set_brightness"))
        assertEquals(JarvisCommand.Volume(45), route("వాల్యూమ్ ౪౫ శాతం పెట్టు", "set_volume"))
        assertEquals(JarvisCommand.Brightness(30), route("బ్రైట్‌నెస్ ౩౦ శాతం పెట్టండి", "set_brightness"))
        assertNull(route("Hey Jarvis, don't increase volume", "set_volume"))
        assertNull(route("Jarvis, volume up", "set_brightness"))
        assertNull(route("వాల్యూమ్ ౪౫ శాతం పెట్టకు", "set_volume"))
    }

    @Test fun naturalTeluguObjectMarkersAndLevelCommandsStayAnchored() {
        fun route(text: String, tool: String) = CommandParser.directCommand(CommandParser.parse(text), tool)
        assertEquals(JarvisCommand.OpenApp("youtube"), route("యూట్యూబ్ యాప్ ని ఓపెన్ చేయి", "open_app"))
        assertEquals(JarvisCommand.OpenApp("instagram"), route("Instagram ని ఓపెన్ చేయండి", "open_app"))
        assertEquals(JarvisCommand.OpenApp("chrome"), route("ఓపెన్ క్రోమ్ చెయ్యి", "open_app"))
        assertEquals(JarvisCommand.OpenApp("youtube"), route("open YouTube chey", "open_app"))
        assertEquals(JarvisCommand.Volume(40), route("వాల్యూమ్ ని 40కి పెట్టు", "set_volume"))
        assertEquals(JarvisCommand.Brightness(60), route("బ్రైట్‌నెస్ ని ౬౦ శాతానికి సెట్ చేయి", "set_brightness"))
        assertEquals(JarvisCommand.Volume(0, true, 1), route("వాల్యూమ్ ని పెంచు", "set_volume"))
        assertNull(route("Instagram ని ఓపెన్ చేయకు", "open_app"))
        assertNull(route("నా వీడియోలో Instagram ని ఓపెన్ చేయి అని చెప్పు", "open_app"))
        assertNull(route("వాల్యూమ్ ని 40కి పెట్టకు", "set_volume"))
        assertNull(route("వాల్యూమ్ ని 40కి పెట్టు", "set_brightness"))
    }

    @Test fun onlyNavigationAndRelativeControlsAllowIdenticalStepsAcrossTurns() {
        for (text in listOf("స్క్రోల్ పైకి చేయి", "go back", "వాల్యూమ్ తగ్గించు", "brightness up")) {
            assertTrue(text, CommandParser.repeatableStep(CommandParser.parse(text)))
        }
        for (text in listOf("volume 30", "torch on", "open WhatsApp", "send", "call Alice", "yes")) {
            assertFalse(text, CommandParser.repeatableStep(CommandParser.parse(text, isAwaitingConfirmation = true)))
        }
    }

    @Test fun jarvisPrefixRequiresACompleteNameAndKeepsExplicitControls() {
        for (phrase in listOf("Hey Jarvis, volume up", "Jarvis volume up", "హే జార్విస్, volume up", "హే Jarvis, volume up")) {
            assertEquals(phrase, JarvisCommand.Volume(0, true, 1),
                CommandParser.directCommand(CommandParser.parse(phrase), "set_volume"))
        }
        for (phrase in listOf("service volume up", "jarvisvolume up", "Hey, volume up", "జార్విస్వాల్యూమ్ పెంచు")) {
            assertFalse(phrase, CommandParser.isExplicitDeviceControl(CommandParser.parse(phrase)))
        }
        assertNull(CommandParser.parse("Hey Jarvis").command)
        assertEquals(JarvisCommand.ConfirmAction(true),
            CommandParser.parse("Hey Jarvis, yes", isAwaitingConfirmation = true).command)
    }

    @Test fun backAndScrollAreNavigationNotMedia() {
        fun parse(s: String) = CommandParser.parse(s).command
        assertEquals(JarvisCommand.Back, parse("go back"))
        assertEquals(JarvisCommand.Back, parse("వెనక్కి వెళ్ళు"))
        assertEquals(JarvisCommand.PreviousMedia, parse("previous song"))
        assertEquals(JarvisCommand.Scroll("up"), parse("పైకి స్క్రోల్ చేయి"))
        assertEquals(JarvisCommand.Scroll("down"), parse("scroll down"))
    }

    @Test fun directControlsRequireAMatchingToolAndAnExplicitRequest() {
        val parsed = CommandParser.parse("open WhatsApp")
        assertEquals(JarvisCommand.OpenApp("whatsapp"), CommandParser.directCommand(parsed, "open_app"))
        assertNull(CommandParser.directCommand(parsed, "press_key"))
        assertNull(CommandParser.directCommand(CommandParser.parse("What is WhatsApp?"), "open_app"))
        assertNull(CommandParser.directCommand(CommandParser.parse("volume up"), "set_brightness"))
        assertFalse(CommandParser.controlSucceeded("Unable to access the flashlight."))
        assertFalse(CommandParser.controlSucceeded("Launch requested for youtube; foreground not verified."))
        assertTrue(CommandParser.controlSucceeded("Flashlight turned off."))
    }

    @Test fun pendingConfirmationRequiresAnExplicitAnswer() {
        fun answer(text: String) = CommandParser.parse(text, isAwaitingConfirmation = true).command
        for (phrase in listOf("yes", "yes please", "Yes, please!", "send it", "Hey Jarvis, yes", "avunu", "sare", "haanji")) {
            assertEquals(phrase, JarvisCommand.ConfirmAction(true), answer(phrase))
        }
        for (phrase in listOf("no", "no thanks", "don't send", "cancel it", "stop", "mat karo", "vaddu")) {
            assertEquals(phrase, JarvisCommand.ConfirmAction(false), answer(phrase))
        }
        for (phrase in listOf("yesterday", "yes, but don't send", "yes if it is ready", "confirmation pending",
                "send me the information", "however", "notebook", "stopwatch", "surely not", "send it tomorrow",
                "okay but wait", "yes or no", "Jarvisville, yes")) {
            assertFalse(phrase, answer(phrase) is JarvisCommand.ConfirmAction)
        }
        assertFalse(CommandParser.parse("yes").command is JarvisCommand.ConfirmAction)
    }
}
