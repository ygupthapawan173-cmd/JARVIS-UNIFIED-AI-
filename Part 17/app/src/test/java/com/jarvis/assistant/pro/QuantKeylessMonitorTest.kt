package com.jarvis.assistant.pro
import org.junit.Test
import org.junit.Assert.*
class QuantKeylessMonitorTest {
    @Test fun onlyPublicCryptoQuotesAreMonitored() {
        assertTrue(QuantMonitor.supportsPublicQuote("CRYPTO"))
        for(market in listOf("NSE","BSE","NFT","", "UNKNOWN"))
            assertFalse(QuantMonitor.supportsPublicQuote(market))
    }
}
