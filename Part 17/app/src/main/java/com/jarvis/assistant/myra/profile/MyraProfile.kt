package com.jarvis.assistant.myra.profile

/** Independent MYRA configuration. Credentials are intentionally outside this store. */
enum class MyraPersona { FRIENDLY, PROFESSIONAL, ASSISTANT }
enum class MyraVoice { AOEDE, CHARON, KORE, FENRIR, PUCK, LEDA, ORUS, ZEPHYR }

data class MyraProfile(
    val enabled: Boolean = false,
    val persona: MyraPersona = MyraPersona.FRIENDLY,
    val voice: MyraVoice = MyraVoice.AOEDE,
    val language: String = "te-IN",
    val model: String = "",
    val continuousListening: Boolean = false
) {
    fun valid(): Boolean = language in LANGUAGES &&
        (model.isEmpty() || MODEL.matches(model)) && (!enabled || model.isNotEmpty())
    companion object {
        val LANGUAGES = setOf("te-IN", "en-IN", "hi-IN", "auto")
        private val MODEL = Regex("(?:models/)?[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
    }
}

interface MyraProfileStorage {
    fun read(): Map<String, String>
    fun replace(values: Map<String, String>): Boolean
}

/** Invalid or incomplete persisted settings fail closed rather than activate a voice engine. */
class MyraProfileRepository(private val storage: MyraProfileStorage) {
    @Synchronized fun load(): MyraProfile {
        val m = storage.read()
        if (m.isEmpty()) return MyraProfile()
        if (m["schema"] != "1") return MyraProfile()
        return runCatching {
            MyraProfile(
                enabled = requireNotNull(m["enabled"]).toBooleanStrict(),
                persona = MyraPersona.valueOf(requireNotNull(m["persona"])),
                voice = MyraVoice.valueOf(requireNotNull(m["voice"])),
                language = requireNotNull(m["language"]),
                model = requireNotNull(m["model"]),
                continuousListening = requireNotNull(m["continuous"]).toBooleanStrict()
            ).also { require(it.valid()) }
        }.getOrDefault(MyraProfile())
    }

    @Synchronized fun save(profile: MyraProfile): Boolean {
        if (!profile.valid()) return false
        return storage.replace(mapOf(
            "schema" to "1", "enabled" to profile.enabled.toString(),
            "persona" to profile.persona.name, "voice" to profile.voice.name,
            "language" to profile.language, "model" to profile.model,
            "continuous" to profile.continuousListening.toString()
        ))
    }
}

/** Session callbacks belong to a single generation; late callbacks cannot affect a new session. */
class MyraSessionFence {
    private var generation = 0L
    private var active: Long? = null
    @Synchronized fun open(): Long {
        check(active == null) { "Previous session must be closed first" }
        generation = Math.addExact(generation, 1L)
        active = generation
        return generation
    }
    @Synchronized fun accepts(token: Long): Boolean = active == token
    @Synchronized fun close(token: Long): Boolean {
        if (active != token) return false
        active = null
        return true
    }
}
