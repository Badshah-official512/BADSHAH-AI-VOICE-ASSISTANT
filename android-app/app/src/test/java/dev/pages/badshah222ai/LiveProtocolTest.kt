package dev.pages.badshah222ai

import dev.pages.badshah222ai.data.voice.live.BadshahLivePrompt
import dev.pages.badshah222ai.data.voice.live.LiveJson
import dev.pages.badshah222ai.data.voice.live.LiveProtocol
import dev.pages.badshah222ai.data.voice.live.LiveTools
import dev.pages.badshah222ai.data.voice.live.VoiceCatalog
import dev.pages.badshah222ai.domain.Feelings
import dev.pages.badshah222ai.domain.LiveVoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

/**
 * Unit tests for the native Live client protocol layer (Team B).
 * Plain JUnit 4 (already a test dependency) — no new test dependencies,
 * no network, no Android framework. Every test here runs on a plain JVM,
 * which is exactly why the protocol layer avoids org.json (an android.jar
 * stub in unit tests) and uses [LiveJson] instead.
 *
 * What these tests do NOT prove (honest): a live session against Google.
 * That needs a real Gemini API key, which is not available in CI — see
 * DEV-LOG.md ("live session test pending Boss phone test / BYOK key").
 * The transport round-trip IS proven against a local fake WebSocket server
 * in LiveSocketFakeServerTest.
 */
class LiveProtocolTest {

    // ---- helpers over parsed JSON ----

    // NOTE (Fix-7): these used fail() after the Elvis operator, but JUnit's
    // fail() returns Unit (not Nothing), so the Elvis expression widened to
    // Any and the declared Map/List/String return types did not match
    // (CI run #214, 8 errors). `throw AssertionError(...)` is Nothing, so
    // the Elvis expression keeps the left-hand type. Same failure semantics.
    private fun map(json: String): Map<String, Any?> =
        LiveJson.asMap(LiveJson.parse(json)) ?: throw AssertionError("not an object: $json")

    private fun obj(value: Any?): Map<String, Any?> =
        LiveJson.asMap(value) ?: throw AssertionError("not an object: $value")

    private fun list(value: Any?): List<Any?> =
        LiveJson.asList(value) ?: throw AssertionError("not a list: $value")

    private fun str(value: Any?): String =
        LiveJson.asString(value) ?: throw AssertionError("not a string: $value")

    // ---- LiveJson ----

    @Test
    fun jsonRoundTripNested() {
        val original = LiveJson.obj(
            "name" to "BADSHAH",
            "n" to 1100L,
            "ratio" to 0.7,
            "ok" to true,
            "nothing" to null,
            "tags" to listOf("a", "b\"c", "line\nbreak", "emoji \uD83D\uDE00"),
            "inner" to LiveJson.obj("x" to listOf(1L, 2L, 3L)),
        )
        val parsed = LiveJson.parse(LiveJson.stringify(original))
        assertEquals(original, parsed)
    }

    @Test
    fun jsonRejectsMalformed() {
        for (bad in listOf("{bad", "[1,]", "\"unterminated", "{]", "tru", "{\"a\":}", "")) {
            try {
                LiveJson.parse(bad)
                fail("should have thrown for: $bad")
            } catch (e: LiveJson.JsonException) {
                // expected
            }
        }
    }

    @Test
    fun jsonSurrogatePairDecodes() {
        val parsed = LiveJson.parse("\"\\uD83D\\uDE00\"")
        assertEquals("\uD83D\uDE00", parsed)
    }

    @Test
    fun jsonNumbers() {
        assertEquals(42L, LiveJson.parse("42"))
        assertEquals(-7L, LiveJson.parse("-7"))
        assertEquals(1.5, LiveJson.parse("1.5"))
        assertEquals(1000.0, LiveJson.parse("1e3"))
    }

    // ---- setup frame ----

    @Test
    fun setupHasModelVoiceToolsAndVad() {
        val setup = obj(map(LiveProtocol.buildSetup("Charon", "Be BADSHAH.", null))["setup"])
        assertEquals("models/gemini-3.8-live", str(setup["model"]))
        val gen = obj(setup["generationConfig"])
        assertEquals(listOf("AUDIO"), gen["responseModalities"])
        val voice = obj(obj(obj(obj(gen["speechConfig"])["voiceConfig"])["prebuiltVoiceConfig"]))
        assertEquals("Charon", str(voice["voiceName"]))
        val instruction = obj(setup["systemInstruction"])
        assertEquals("Be BADSHAH.", str(obj(list(instruction["parts"])[0])["text"]))
        assertTrue(setup.containsKey("tools"))
        assertTrue(setup.containsKey("contextWindowCompression"))
        assertTrue(setup.containsKey("inputAudioTranscription"))
        assertTrue(setup.containsKey("outputAudioTranscription"))
        val vad = obj(obj(setup["realtimeInputConfig"])["automaticActivityDetection"])
        assertEquals(false, vad["disabled"])
        assertEquals("START_SENSITIVITY_HIGH", str(vad["startOfSpeechSensitivity"]))
        assertEquals("END_SENSITIVITY_HIGH", str(vad["endOfSpeechSensitivity"]))
        assertEquals(500L, LiveJson.asLong(vad["prefixPaddingMs"]))
        assertEquals(1100L, LiveJson.asLong(vad["silenceDurationMs"]))
    }

    @Test
    fun setupHasNoThinkingConfigAndNoLanguageCode() {
        val json = LiveProtocol.buildSetup("Charon", "Be BADSHAH.", null)
        assertFalse("plain gemini-3.8-live rejects thinkingConfig", json.contains("thinkingConfig"))
        assertFalse("native-audio models choose the language themselves", json.contains("languageCode"))
    }

    @Test
    fun setupCarriesResumeHandleOnlyWhenPresent() {
        val withHandle = LiveProtocol.buildSetup("Charon", "x", "handle-abc")
        assertEquals("handle-abc", str(obj(obj(map(withHandle)["setup"])["sessionResumption"])["handle"]))
        val withoutHandle = LiveProtocol.buildSetup("Charon", "x", null)
        assertFalse(obj(map(withoutHandle)["setup"]).containsKey("sessionResumption"))
        val emptyHandle = LiveProtocol.buildSetup("Charon", "x", "")
        assertFalse(obj(map(emptyHandle)["setup"]).containsKey("sessionResumption"))
    }

    @Test
    fun setupDeclaresTwentySevenTools() {
        val setup = obj(map(LiveProtocol.buildSetup("Charon", "x", null))["setup"])
        val tools = list(setup["tools"])
        assertEquals(1, tools.size)
        val decls = list(obj(tools[0])["functionDeclarations"])
        // Team F (v9.0): 17 v8.0 tools + change_voice (18th).
        // Accessibility port: + 8 port tools = 26.
        // Automation System (v9.0.1): + automate = 27.
        assertEquals(27, decls.size)
        val names = decls.map { str(obj(it)["name"]) }
        assertEquals(LiveTools.NAMES, names)
    }

    // ---- client frames ----

    @Test
    fun audioInputRoundTripsBase64() {
        val pcm = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0xFF.toByte(), 0x7F)
        val audio = obj(obj(map(LiveProtocol.buildAudioInput(pcm))["realtimeInput"])["audio"])
        assertEquals("audio/pcm;rate=16000", str(audio["mimeType"]))
        val decoded = Base64.getDecoder().decode(str(audio["data"]))
        assertEquals(pcm.toList(), decoded.toList())
    }

    @Test
    fun audioInputRejectsOddLengthPcm() {
        try {
            LiveProtocol.buildAudioInput(byteArrayOf(0x01, 0x02, 0x03))
            fail("odd-length PCM must be rejected")
        } catch (e: IllegalArgumentException) {
            // expected
        }
        try {
            LiveProtocol.buildAudioInput(byteArrayOf())
            fail("empty PCM must be rejected")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun textInputIsACompleteUserTurn() {
        val content = obj(map(LiveProtocol.buildTextInput("hello"))["clientContent"])
        assertEquals(true, content["turnComplete"])
        val turn = obj(list(content["turns"])[0])
        assertEquals("user", str(turn["role"]))
        assertEquals("hello", str(obj(list(turn["parts"])[0])["text"]))
    }

    @Test
    fun interruptEndsTheAudioStream() {
        val input = obj(map(LiveProtocol.buildInterrupt())["realtimeInput"])
        assertEquals(true, input["audioStreamEnd"])
    }

    @Test
    fun toolResponseShapeIsV8Exact() {
        val json = LiveProtocol.buildToolResponse("id-1", "set_torch", LiveTools.resultText("ok"))
        // Fix-7: the middle `obj(` wrapped the functionResponses LIST (asMap
        // returns null for a List, and `[0]` then indexed a Map with an Int).
        // The list must be unwrapped with `list(...)`, as elsewhere in this file.
        val fn = obj(list(obj(map(json)["toolResponse"])["functionResponses"])[0])
        assertEquals("id-1", str(fn["id"]))
        assertEquals("set_torch", str(fn["name"]))
        assertEquals("ok", str(obj(fn["response"])["result"]))
    }

    @Test
    fun videoInputShape() {
        val input = obj(obj(map(LiveProtocol.buildVideoInput("abc123"))["realtimeInput"])["video"])
        assertEquals("image/jpeg", str(input["mimeType"]))
        assertEquals("abc123", str(input["data"]))
    }

    // ---- server frames ----

    @Test
    fun parseSetupComplete() {
        assertEquals(
            LiveProtocol.ServerEvent.SetupComplete,
            LiveProtocol.parseServerMessage("{\"setupComplete\":{}}"),
        )
    }

    @Test
    fun parseSessionResumptionUpdate() {
        val event = LiveProtocol.parseServerMessage(
            "{\"sessionResumptionUpdate\":{\"resumable\":true,\"newHandle\":\"h-9\"}}",
        ) as LiveProtocol.ServerEvent.SessionResumption
        assertTrue(event.resumable)
        assertEquals("h-9", event.newHandle)
    }

    @Test
    fun parseGoAwayDurations() {
        assertEquals(60_000L, (LiveProtocol.parseServerMessage("{\"goAway\":{\"timeLeft\":\"60s\"}}") as LiveProtocol.ServerEvent.GoAway).timeLeftMs)
        assertEquals(90_500L, (LiveProtocol.parseServerMessage("{\"goAway\":{\"timeLeft\":\"90.5s\"}}") as LiveProtocol.ServerEvent.GoAway).timeLeftMs)
        assertEquals(90_000L, (LiveProtocol.parseServerMessage("{\"goAway\":{\"timeLeft\":\"1m30s\"}}") as LiveProtocol.ServerEvent.GoAway).timeLeftMs)
        assertEquals(1500L, (LiveProtocol.parseServerMessage("{\"goAway\":{\"timeLeft\":\"1500ms\"}}") as LiveProtocol.ServerEvent.GoAway).timeLeftMs)
        assertNull(LiveProtocol.parseDurationToMs("soon"))
        assertNull(LiveProtocol.parseDurationToMs(""))
    }

    @Test
    fun parseToolCallWithArgs() {
        val event = LiveProtocol.parseServerMessage(
            "{\"toolCall\":{\"functionCalls\":[" +
                "{\"id\":\"1\",\"name\":\"set_torch\",\"args\":{\"on\":true}}," +
                "{\"id\":\"2\",\"name\":\"open_app\",\"args\":{\"app\":\"YouTube\",\"count\":5}}" +
                "]}}",
        ) as LiveProtocol.ServerEvent.ToolCall
        assertEquals(2, event.calls.size)
        assertEquals("1", event.calls[0].id)
        assertEquals("set_torch", event.calls[0].name)
        assertEquals(true, event.calls[0].args["on"])
        assertEquals("YouTube", event.calls[1].args["app"])
        assertEquals(5L, event.calls[1].args["count"])
    }

    @Test
    fun parseToolCallCancellation() {
        val event = LiveProtocol.parseServerMessage(
            "{\"toolCallCancellation\":{\"ids\":[\"1\",\"2\"]}}",
        ) as LiveProtocol.ServerEvent.ToolCallCancel
        assertEquals(listOf("1", "2"), event.ids)
    }

    @Test
    fun parseServerContentAudioAndTranscripts() {
        val pcm = byteArrayOf(0x10, 0x20, 0x30, 0x40)
        val b64 = Base64.getEncoder().encodeToString(pcm)
        val event = LiveProtocol.parseServerMessage(
            "{\"serverContent\":{" +
                "\"inputTranscription\":{\"text\":\"hello\"}," +
                "\"outputTranscription\":{\"text\":\"hi there\"}," +
                "\"modelTurn\":{\"parts\":[{\"inlineData\":{\"mimeType\":\"audio/pcm;rate=24000\",\"data\":\"$b64\"}}]}," +
                "\"interrupted\":true,\"turnComplete\":true}}",
        ) as LiveProtocol.ServerEvent.ServerContent
        assertEquals("hello", event.inputText)
        assertEquals("hi there", event.outputText)
        assertTrue(event.interrupted)
        assertTrue(event.turnComplete)
        assertNotNull(event.audioPcm)
        assertEquals(pcm.toList(), event.audioPcm!!.toList())
    }

    @Test
    fun parseServerError() {
        val event = LiveProtocol.parseServerMessage(
            "{\"error\":{\"code\":400,\"message\":\"API key not valid.\"}}",
        ) as LiveProtocol.ServerEvent.Error
        assertTrue(event.message.contains("API key not valid"))
    }

    @Test
    fun parseMalformedNeverThrows() {
        for (bad in listOf("not json", "", "{}", "{\"serverContent\":null}")) {
            assertEquals(
                LiveProtocol.ServerEvent.Unknown,
                LiveProtocol.parseServerMessage(bad),
            )
        }
        // An empty toolCall object is well-formed JSON: it parses, with no calls.
        val empty = LiveProtocol.parseServerMessage("{\"toolCall\":{}}")
                as LiveProtocol.ServerEvent.ToolCall
        assertTrue(empty.calls.isEmpty())
    }

    // ---- transcript accumulator (v8.0 mergeTx semantics) ----

    @Test
    fun transcriptAccumulatorMergesLikeV8() {
        val acc = LiveProtocol.TranscriptAccumulator()
        acc.appendUser("Hello")
        assertEquals("Hello", acc.userText)
        acc.appendUser("Hello world") // cumulative fragment replaces
        assertEquals("Hello world", acc.userText)
        acc.appendUser("Hello world") // duplicate fragment dropped
        assertEquals("Hello world", acc.userText)
        acc.appendUser("!") // new fragment appends
        assertEquals("Hello world!", acc.userText)
        acc.appendAssistant("Hi")
        assertEquals("Hi", acc.assistantText)
        assertEquals("Hello world!", acc.takeUser())
        assertEquals("", acc.userText)
        assertEquals("Hi", acc.takeAssistant())
    }

    // ---- reconnect policy + PCM ----

    @Test
    fun reconnectBackoffCapsAtTenSeconds() {
        assertEquals(600L, LiveProtocol.ReconnectPolicy.delayFor(1))
        assertEquals(1200L, LiveProtocol.ReconnectPolicy.delayFor(2))
        assertEquals(600L, LiveProtocol.ReconnectPolicy.delayFor(0))
        assertEquals(10_000L, LiveProtocol.ReconnectPolicy.delayFor(20))
        assertEquals(10_000L, LiveProtocol.ReconnectPolicy.delayFor(100))
    }

    @Test
    fun pcmValidationAndDuration() {
        assertFalse(LiveProtocol.Pcm.isValidPcm16(byteArrayOf()))
        assertFalse(LiveProtocol.Pcm.isValidPcm16(byteArrayOf(0x01)))
        assertTrue(LiveProtocol.Pcm.isValidPcm16(byteArrayOf(0x01, 0x02)))
        assertEquals(100L, LiveProtocol.Pcm.durationMs(ByteArray(3200), 16000))
        assertEquals(0f, LiveProtocol.Pcm.level(ByteArray(2560)))
        val loud = ByteArray(2560) { i -> if (i % 2 == 0) 0xFF.toByte() else 0x7F.toByte() }
        assertEquals(1f, LiveProtocol.Pcm.level(loud))
    }

    // ---- tools ----

    @Test
    fun toolsAreExactlyTheV8SetPlusChangeVoice() {
        // Team F (v9.0): 17 v8.0 tools + change_voice (18th, client-handled).
        // Accessibility port: + 8 port tools (host-handled) = 26.
        // Automation System (v9.0.1): + automate (host-handled) = 27.
        assertEquals(27, LiveTools.NAMES.size)
        assertEquals(17, LiveTools.V8_NAMES.size)
        assertEquals(8, LiveTools.V9_A11Y_NAMES.size)
        assertEquals(1, LiveTools.V9_AUTOMATION_NAMES.size)
        assertEquals("automate", LiveTools.AUTOMATE)
        assertTrue(LiveTools.isKnown("automate"))
        assertFalse(LiveTools.isClientHandled("automate"))
        assertTrue(LiveTools.isKnown("whatsapp_by_name"))
        assertTrue(LiveTools.isKnown("end_call"))
        assertTrue(LiveTools.isKnown("agent_task"))
        assertTrue(LiveTools.isKnown("agent_result"))
        assertTrue(LiveTools.isKnown("change_voice"))
        assertTrue(LiveTools.isChangeVoice("change_voice"))
        assertTrue(LiveTools.isClientHandled("change_voice"))
        assertFalse(LiveTools.isClientHandled("end_call"))
        // Accessibility-port tools are known, host-handled (never client-handled).
        for (a11y in LiveTools.V9_A11Y_NAMES) {
            assertTrue("port tool not known: $a11y", LiveTools.isKnown(a11y))
            assertFalse("port tool must be host-handled: $a11y", LiveTools.isClientHandled(a11y))
        }
        assertTrue(LiveTools.isEndCall("end_call"))
        assertFalse(LiveTools.isEndCall("open_app"))
        // RANI-only tools must NOT be declared for BADSHAH.
        for (raniOnly in listOf(
            "end_call_upset", "uninstall_self", "call_contact", "send_sms",
            "set_alarm", "set_timer", "set_reminder", "open_settings",
            "set_volume", "get_time", "get_battery", "play_music",
            "open_camera", "take_photo", "open_gallery", "open_browser",
            "search_chrome", "search_youtube", "generate_image",
            "generate_video", "open_navigation", "start_screen_share",
            "set_live_enabled",
        )) {
            assertFalse("RANI-only tool leaked in: $raniOnly", LiveTools.isKnown(raniOnly))
        }
        val decls = LiveTools.declarations()
        assertEquals(1, decls.size)
        val fns = list(obj(decls[0])["functionDeclarations"])
        assertEquals(27, fns.size)
        for (fn in fns) {
            val d = obj(fn)
            assertTrue(str(d["name"]).isNotEmpty())
            assertTrue(str(d["description"]).isNotEmpty())
            assertEquals("OBJECT", str(obj(d["parameters"])["type"]))
            // No tool may declare a `confirmed` parameter: the Confirm
            // tap is the only source of "yes" (gate contract).
            val props = obj(obj(d["parameters"])["properties"])
            assertFalse("tool declares a confirmed parameter: ${str(d["name"])}", props.containsKey("confirmed"))
        }
        // The automate declaration: app + action required, all params
        // present, no `confirmed` parameter.
        val auto = obj(fns.first { str(obj(it)["name"]) == "automate" })
        val autoProps = obj(obj(auto["parameters"])["properties"])
        for (param in listOf("app", "action", "contact", "message", "text", "query", "skill_name")) {
            assertTrue("automate is missing param: $param", autoProps.containsKey(param))
        }
        assertFalse(autoProps.containsKey("confirmed"))
        val autoRequired = list(obj(auto["parameters"])["required"]).map { it.toString() }
        assertEquals(listOf("app", "action"), autoRequired)
        val appEnum = list(obj(autoProps["app"])["enum"]).map { it.toString() }
        assertEquals(
            listOf("whatsapp", "whatsapp_business", "facebook", "youtube", "instagram", "tiktok", "messenger", "telegram", "chrome"),
            appEnum,
        )
        assertEquals("ok", LiveTools.resultOk()["result"])
        assertEquals("hello", LiveTools.resultText("hello")["result"])
    }

    // ---- prompt + voices ----

    @Test
    fun badshahPromptIsBadshahNotRani() {
        val prompt = BadshahLivePrompt.DEFAULT
        assertTrue(prompt.contains("BADSHAH"))
        assertTrue(prompt.contains("Zain Shah"))
        assertTrue(prompt.contains("DOST"))
        for (banned in listOf("RANI", "Babu", "Aoede", "G Babu")) {
            assertFalse("RANI string leaked into BADSHAH prompt: $banned", prompt.contains(banned))
        }
    }

    @Test
    fun voicesDefaultToCharon() {
        assertEquals("Charon", LiveVoices.fromName(null).name)
        assertEquals("Charon", LiveVoices.fromName("no-such-voice").name)
        assertEquals("Charon", LiveVoices.fromName("charon").name)
        assertEquals("Kore", LiveVoices.fromName("Kore").name)
        assertTrue(LiveVoices.all.isNotEmpty())
        assertEquals(
            LiveVoices.all.size,
            LiveVoices.all.map { it.name }.distinct().size,
        )
        // NOTE: the brief said 29 voices, but the LiveVoices.kt on disk lists
        // 12 (6 male + 6 female, owner rule 2026-11-17). The client validates
        // against the file as it exists; the count gap is logged in DEV-LOG.
    }

    // ---- Team F (v9.0): voices, feelings, voice-switch protocol ----

    @Test
    fun voiceCatalogHasThirtyVerifiedVoices() {
        // Google docs, 2026-12-03: 30 prebuilt voices (Live API list +
        // Chirp 3: HD gender table). 14 female + 16 male, no duplicates.
        assertEquals(30, VoiceCatalog.all.size)
        assertEquals(14, VoiceCatalog.female.size)
        assertEquals(16, VoiceCatalog.male.size)
        assertEquals(30, VoiceCatalog.all.map { it.name }.distinct().size)
        assertTrue(VoiceCatalog.all.all { it.gender == VoiceCatalog.VoiceGender.FEMALE || it.gender == VoiceCatalog.VoiceGender.MALE })
        assertEquals("Charon", VoiceCatalog.DEFAULT_VOICE)
        assertEquals("Charon", VoiceCatalog.fromName(null).name)
        assertEquals("Charon", VoiceCatalog.fromName("no-such-voice").name)
        assertEquals("Aoede", VoiceCatalog.fromName("aoede").name)
        assertTrue(VoiceCatalog.fromName("Aoede").isFemale)
        assertTrue(VoiceCatalog.fromName("Charon").isMale)
        // Every old 12-voice name is still in the catalog.
        for (old in LiveVoices.all) assertTrue(VoiceCatalog.isKnown(old.name))
    }

    @Test
    fun voiceCatalogResolvesNameThenGender() {
        // Explicit name wins.
        assertEquals("Kore", VoiceCatalog.resolve("Kore", "male").name)
        // Gender-only picks the documented resolution pick.
        assertEquals("Aoede", VoiceCatalog.resolve(null, "female").name)
        assertEquals("Charon", VoiceCatalog.resolve(null, "male").name)
        // Unknown name + gender falls back to the gender pick; unknown
        // name + no gender falls back to the Charon default.
        assertEquals("Aoede", VoiceCatalog.resolve("no-such-voice", "female").name)
        assertEquals("Charon", VoiceCatalog.resolve("no-such-voice", null).name)
        assertEquals("Charon", VoiceCatalog.resolve(null, null).name)
    }

    @Test
    fun feelingsAreExactlyOneHundred() {
        assertEquals(100, Feelings.all.size)
        assertEquals(100, Feelings.all.map { it.id }.distinct().size)
        assertEquals(100, Feelings.all.map { it.name }.distinct().size)
        assertEquals(13, Feelings.families.size)
        for (f in Feelings.all) {
            assertTrue("orbEnergy out of range: ${f.id}", f.orbEnergy in 0f..1f)
            assertTrue("empty whenUsed: ${f.id}", f.whenUsed.isNotEmpty())
            assertTrue("empty voiceToneHint: ${f.id}", f.voiceToneHint.isNotEmpty())
            assertTrue("empty wordingCue: ${f.id}", f.wordingCue.isNotEmpty())
        }
        assertEquals("warm", Feelings.DEFAULT.id)
        assertEquals("warm", Feelings.fromId(null).id)
        assertEquals("warm", Feelings.fromId("no-such-feeling").id)
    }

    @Test
    fun feelingPickerIsDeterministic() {
        // Same inputs -> same feeling, every time (no ML, no random).
        val a = Feelings.pickFeeling(null, "I passed my exam!", "general")
        val b = Feelings.pickFeeling(null, "I passed my exam!", "general")
        assertEquals(a.id, b.id)
        assertEquals("celebratory", a.id)
        // The user's own words beat the Awareness mood.
        assertEquals("celebratory", Feelings.pickFeeling("sad", "I passed my exam!", "general").id)
        assertEquals("comforting", Feelings.pickFeeling("sad", "I feel so sad today", "general").id)
        // Mood alone, then situation, then the warm default.
        // "ok" carries no keyword, so the mood alone decides (Rule 2).
        // "hello" would be wrong here: it is a greeting keyword (Rule 1 -> warm).
        assertEquals("calm", Feelings.pickFeeling("angry", "ok", "general").id)
        assertEquals("warm", Feelings.pickFeeling(null, "hello", "greeting").id)
        assertEquals("grateful", Feelings.pickFeeling(null, "thank you so much", "general").id)
        assertEquals("warm", Feelings.pickFeeling(null, "hello", "general").id)
    }

    @Test
    fun setupInitialHistoryFlagOnlyWhenAsked() {
        val plain = obj(map(LiveProtocol.buildSetup("Charon", "x", null))["setup"])
        assertFalse(plain.containsKey("historyConfig"))
        val withHistory = obj(
            map(LiveProtocol.buildSetup("Charon", "x", null, initialHistory = true))["setup"],
        )
        assertTrue(LiveJson.asBoolean(obj(withHistory["historyConfig"])["initialHistoryInClientContent"]) ?: false)
    }

    @Test
    fun contextNoteAndHistoryRestoreShapes() {
        val note = obj(map(LiveProtocol.buildContextNote("Feeling update: calm."))["clientContent"])
        assertEquals(false, LiveJson.asBoolean(note["turnComplete"]))
        val restore = obj(
            map(
                LiveProtocol.buildHistoryRestore(
                    listOf("user" to "hello", "model" to "Hi, Boss!"),
                ),
            )["clientContent"],
        )
        assertEquals(false, LiveJson.asBoolean(restore["turnComplete"]))
        assertEquals(2, list(restore["turns"]).size)
        assertEquals("model", str(obj(list(restore["turns"])[1])["role"]))
        val text = obj(map(LiveProtocol.buildTextInput("hi"))["clientContent"])
        assertEquals(true, LiveJson.asBoolean(text["turnComplete"]))
    }

    @Test
    fun promptV9HasVoiceAndFeelingsSections() {
        val v9 = BadshahLivePrompt.DEFAULT_V9
        assertTrue(v9.contains("change_voice"))
        assertTrue(v9.contains("NEVER change your voice on your own"))
        assertTrue(v9.contains("Aoede")) // as one catalog voice name only
        assertTrue(v9.contains("Charon"))
        assertTrue(v9.contains("FEELINGS"))
        assertTrue(v9.contains("A feeling NEVER ends a call"))
        // DEFAULT itself stays the verbatim v8.0 core (no Aoede) — the
        // existing badshahPromptIsBadshahNotRani test pins that.
        assertFalse(BadshahLivePrompt.DEFAULT.contains("Aoede"))
    }
}
