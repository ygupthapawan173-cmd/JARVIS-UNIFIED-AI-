package com.jarvis.assistant.myra.voice

import org.junit.Test
class MyraLiveGateTest {
    @Test fun transportGateRegression() { check(liveChecks() == 12) }
}
