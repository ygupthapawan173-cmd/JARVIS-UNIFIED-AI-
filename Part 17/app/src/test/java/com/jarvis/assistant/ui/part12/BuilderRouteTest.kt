package com.jarvis.assistant.ui.part12

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuilderRouteTest {
    @Test fun plainLaunchShowsPluginForm() {
        assertFalse(BuilderRoute.isUpgrade(null, null, false, false, false))
    }

    @Test fun upgradesCanOpenFromMenuVoiceOrFeatureSelection() {
        assertTrue(BuilderRoute.isUpgrade(null, null, true, false, false))
        assertTrue(BuilderRoute.isUpgrade(null, "", false, true, false))
        assertTrue(BuilderRoute.isUpgrade(null, null, false, false, true))
    }

    @Test fun revisionsAndPluginRequestsStayInPluginMode() {
        assertFalse(BuilderRoute.isUpgrade("planner", null, true, true, true))
        assertFalse(BuilderRoute.isUpgrade(null, "ప్లగిన్ తయారు చేయి", false, true, false))
    }
}
