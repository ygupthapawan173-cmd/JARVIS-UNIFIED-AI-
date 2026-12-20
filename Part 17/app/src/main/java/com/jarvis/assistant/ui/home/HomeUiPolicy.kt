package com.jarvis.assistant.ui.home

/** View-local timing. All inputs use elapsed realtime, independent of wall clock changes. */
internal class HomeUiPolicy {
    var visible = false
        private set
    private var lastFrame: Long? = null
    private var weatherAt: Long? = null
    var isPowerSaving = false
        private set

    private var powerSampledAt: Long? = null

    fun powerSaving(enabled: Boolean, sampledAt: Long? = null): Boolean {
        val changed = isPowerSaving != enabled
        isPowerSaving = enabled
        powerSampledAt = sampledAt
        return changed
    }

    fun shouldRefreshPowerSaving(now: Long): Boolean =
        visible && (powerSampledAt?.let { now - it >= 2_000L } ?: true)

    fun visibility(resumed: Boolean, hidden: Boolean) {
        visible = resumed && !hidden
        if (!visible) lastFrame = null
    }

    fun acceptFrame(now: Long): Boolean {
        if (!visible) return false
        val previous = lastFrame
        val interval = if (isPowerSaving) 66L else 33L
        if (previous != null && now - previous < interval) return false
        lastFrame = now
        return true
    }

    fun weatherLoaded(now: Long) { weatherAt = now }

    fun shouldFetchWeather(now: Long, busy: Boolean, manual: Boolean): Boolean {
        if (!visible || busy) return false
        val previous = weatherAt ?: return true
        return manual || now - previous >= 300_000L
    }
}
