package com.jarvis.assistant.myra.profile

private class MemoryStore : MyraProfileStorage {
    var data = emptyMap<String, String>()
    var writable = true
    override fun read() = data.toMap()
    override fun replace(values: Map<String, String>): Boolean {
        if (!writable) return false
        data = values.toMap()
        return true
    }
}

fun profileChecks(): Int {
    var passed = 0
    fun test(body: () -> Unit) { body(); passed++ }
    val config = MyraProfile(true, MyraPersona.PROFESSIONAL, MyraVoice.KORE, "te-IN", "models/example-live", true)
    test { check(!MyraProfileRepository(MemoryStore()).load().enabled) }
    test { val s = MemoryStore(); val r = MyraProfileRepository(s); check(r.save(config)); check(r.load() == config) }
    test { val s = MemoryStore(); check(!MyraProfileRepository(s).save(config.copy(model = ""))); check(s.data.isEmpty()) }
    test { check(!config.copy(model = "https://other.example/model").valid()) }
    test { check(!config.copy(language = "invalid").valid()) }
    test { val s = MemoryStore(); val r = MyraProfileRepository(s); r.save(config); s.data = s.data + ("voice" to "unknown"); check(!r.load().enabled) }
    test { val s = MemoryStore(); val r = MyraProfileRepository(s); r.save(config); s.data = s.data + ("schema" to "2"); check(!r.load().enabled) }
    test { val s = MemoryStore(); val r = MyraProfileRepository(s); r.save(config); s.data = s.data - "enabled"; check(!r.load().enabled) }
    test { val s = MemoryStore(); val r = MyraProfileRepository(s); s.writable = false; check(!r.save(config)); check(!r.load().enabled) }
    test { val s = MemoryStore(); MyraProfileRepository(s).save(config); check(s.data.keys == setOf("schema", "enabled", "persona", "voice", "language", "model", "continuous")) }
    test { val a = MyraProfileRepository(MemoryStore()); val b = MyraProfileRepository(MemoryStore()); a.save(config); check(!b.load().enabled) }
    test { val f = MyraSessionFence(); val t = f.open(); check(f.accepts(t)); check(f.close(t)); check(!f.accepts(t)) }
    test { val f = MyraSessionFence(); val a = f.open(); check(runCatching { f.open() }.isFailure); check(f.accepts(a)) }
    test { val f = MyraSessionFence(); val a = f.open(); f.close(a); val b = f.open(); check(b > a); check(!f.accepts(a)); check(!f.close(a)); check(f.accepts(b)) }
    return passed
}
