package com.jarvis.assistant.myra.profile

import org.junit.Test
class MyraProfileTest {
    @Test fun profileAndSessionRegression() { check(profileChecks() == 14) }
}
