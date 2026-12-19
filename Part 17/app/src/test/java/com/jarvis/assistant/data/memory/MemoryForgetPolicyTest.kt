package com.jarvis.assistant.data.memory

import org.junit.Assert.*
import org.junit.Test

class MemoryForgetPolicyTest {
    @Test fun explicitlyNamedPreferencesUseTheStoredProfileField() {
        assertEquals(MemoryForgetPolicy.Field.SONG, MemoryForgetPolicy.field("My favourite song"))
        assertEquals(MemoryForgetPolicy.Field.SONG, MemoryForgetPolicy.field("నా ఇష్టమైన పాట"))
        assertEquals(MemoryForgetPolicy.Field.APP, MemoryForgetPolicy.field(" FAVORITE   APP "))
        assertEquals(MemoryForgetPolicy.Field.APP, MemoryForgetPolicy.field("నా ఫేవరెట్ యాప్"))
        assertNull(MemoryForgetPolicy.field("song"))
        assertNull(MemoryForgetPolicy.field("a favorite app I used last year"))
        assertNull(MemoryForgetPolicy.field("%"))
        assertNull(MemoryForgetPolicy.field("_"))
        assertNull(MemoryForgetPolicy.field(""))
    }
}
