package com.jarvis.assistant.pro

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuantJournalTest {
    @Test fun symbols() {
        for (s in listOf("BTCUSDT", "NIFTY", "M&M", "RELIANCE.NS")) assertTrue(QuantJournal.validSymbol(s))
        for (s in listOf("", "../", "A B", "A".repeat(25))) assertFalse(QuantJournal.validSymbol(s))
    }
}
