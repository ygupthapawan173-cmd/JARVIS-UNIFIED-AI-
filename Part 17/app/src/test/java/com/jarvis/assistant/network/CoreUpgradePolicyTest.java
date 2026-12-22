package com.jarvis.assistant.network;

import com.jarvis.assistant.util.CoreDiagnostics;
import org.junit.Test;
import static org.junit.Assert.*;

public class CoreUpgradePolicyTest {
    @Test public void goAwayShortensRenewalAndRejectsMalformedInput() {
        assertEquals(29_500L, LiveMaintenance.goAwayDelayMillis("30s", 540_000L));
        assertEquals(750L, LiveMaintenance.goAwayDelayMillis("1.25s", 540_000L));
        assertEquals(0L, LiveMaintenance.goAwayDelayMillis("0.1s", 540_000L));
        assertEquals(540_000L, LiveMaintenance.goAwayDelayMillis("99999999s", 540_000L));
        assertEquals(-1L, LiveMaintenance.goAwayDelayMillis("NaN", 540_000L));
        assertEquals(-1L, LiveMaintenance.goAwayDelayMillis("-5s", 540_000L));
    }

    @Test public void inactivityIsNotAQuotaOrModelError() {
        assertTrue(LiveMaintenance.isInactivityClose(1008, "Session closed due to client inactivity."));
        assertFalse(LiveMaintenance.isInactivityClose(1008, "quota exceeded"));
        assertFalse(LiveMaintenance.isInactivityClose(1008, "model not found"));
        assertFalse(LiveMaintenance.isInactivityClose(1011, "Session closed due to client inactivity."));
    }

    @Test public void diagnosticsAggregatesOnlyBoundedTimings() {
        CoreDiagnostics.clear();
        CoreDiagnostics.record(CoreDiagnostics.Metric.LIVE_SETUP, 10);
        CoreDiagnostics.record(CoreDiagnostics.Metric.LIVE_SETUP, 30);
        CoreDiagnostics.record(CoreDiagnostics.Metric.LIVE_SETUP, -1);
        assertTrue(CoreDiagnostics.report().contains("LIVE_SETUP: 2 samples, avg 20.0 ms, max 30 ms"));
        CoreDiagnostics.clear();
        assertEquals("No timing samples yet.", CoreDiagnostics.report());
    }
}
