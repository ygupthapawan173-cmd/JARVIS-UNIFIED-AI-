package com.jarvis.assistant.ui.home

import org.junit.Assert.*
import org.junit.Test

class HomeUiPolicyTest {
    @Test fun hiddenOrPausedHomeSendsNoAudioFrames() {
        val policy = HomeUiPolicy()
        assertFalse(policy.acceptFrame(0))
        policy.visibility(true, false)
        assertTrue(policy.acceptFrame(0))
        assertFalse(policy.acceptFrame(32))
        assertTrue(policy.acceptFrame(33))
        policy.visibility(true, true)
        assertFalse(policy.acceptFrame(200))
        policy.visibility(false, false)
        assertFalse(policy.acceptFrame(300))
        policy.visibility(true, false)
        assertTrue(policy.acceptFrame(301))
    }

    @Test fun tabChangesPreserveThrottleAndResumeImmediately() {
        val policy = HomeUiPolicy()
        repeat(100) {
            policy.visibility(true, false)
            assertTrue(policy.acceptFrame(it.toLong()))
            policy.visibility(true, false)
            assertFalse(policy.acceptFrame(it.toLong()))
            policy.visibility(true, true)
            assertFalse(policy.acceptFrame(it.toLong()))
        }
    }

    @Test fun powerSaverReducesAudioBridgeUpdatesWithoutDisablingFeedback() {
        val policy = HomeUiPolicy()
        policy.visibility(true, false)
        policy.powerSaving(true)
        assertTrue(policy.acceptFrame(0))
        assertFalse(policy.acceptFrame(33))
        assertFalse(policy.acceptFrame(65))
        assertTrue(policy.acceptFrame(66))
        policy.powerSaving(false)
        assertFalse(policy.acceptFrame(98))
        assertTrue(policy.acceptFrame(99))
        policy.visibility(true, true)
        assertFalse(policy.acceptFrame(200))
    }

    @Test fun powerModeSamplingIsBoundedAndOnlyWhileVisible() {
        val policy = HomeUiPolicy()
        assertFalse(policy.shouldRefreshPowerSaving(0))
        policy.visibility(true, false)
        assertTrue(policy.shouldRefreshPowerSaving(0))
        policy.powerSaving(true, 0)
        assertFalse(policy.shouldRefreshPowerSaving(1999))
        assertTrue(policy.shouldRefreshPowerSaving(2000))
        policy.powerSaving(false, 2000)
        assertFalse(policy.shouldRefreshPowerSaving(3999))
        policy.visibility(false, false)
        assertFalse(policy.shouldRefreshPowerSaving(5000))
    }

    @Test fun weatherCoalescesStartupAndAllowsManualRefreshAndFailureRetry() {
        val policy = HomeUiPolicy()
        assertFalse(policy.shouldFetchWeather(0, false, false))
        policy.visibility(true, false)
        assertTrue(policy.shouldFetchWeather(0, false, false))
        assertFalse(policy.shouldFetchWeather(1, true, true))
        assertTrue(policy.shouldFetchWeather(2, false, false))
        policy.weatherLoaded(10)
        assertFalse(policy.shouldFetchWeather(300009, false, false))
        assertTrue(policy.shouldFetchWeather(11, false, true))
        assertTrue(policy.shouldFetchWeather(300010, false, false))
        policy.visibility(false, false)
        assertFalse(policy.shouldFetchWeather(400000, false, true))
    }

    @Test fun powerSavingChangesAreReportedOnceForOrbRendering() {
        val policy = HomeUiPolicy()
        assertFalse(policy.isPowerSaving)
        assertFalse(policy.powerSaving(false, 0))
        assertTrue(policy.powerSaving(true, 2000))
        assertTrue(policy.isPowerSaving)
        assertFalse(policy.powerSaving(true, 4000))
        assertTrue(policy.powerSaving(false, 6000))
        assertFalse(policy.isPowerSaving)
    }
}
