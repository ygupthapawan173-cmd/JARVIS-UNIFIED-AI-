package com.jarvis.assistant.data.memory;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class MemorySearchTermsTest {
    @Test public void wordsMayBeReorderedButAllMustMatch() {
        List<String> doc = MemorySearchTerms.words("My favorite song is Believer", "music");
        assertTrue(MemorySearchTerms.matches(doc, MemorySearchTerms.query("Believer favorite")));
        assertFalse(MemorySearchTerms.matches(doc, MemorySearchTerms.query("favorite unknown")));
    }

    @Test public void teluguAndMixedScript() {
        List<String> doc = MemorySearchTerms.words("నా ఇష్టమైన పాట Believer");
        assertTrue(MemorySearchTerms.matches(doc, MemorySearchTerms.query("Believer పాట")));
        assertFalse(MemorySearchTerms.matches(doc, MemorySearchTerms.query("పాట యాప్")));
    }

    @Test public void literalOperatorsAndLimitsAreNotBroadened() {
        for (String q : Arrays.asList("", "song", "a a", "% song", "a_b song", "a OR b!", "1 2 3 4 5 6 7 8 9"))
            assertTrue(q, MemorySearchTerms.query(q).isEmpty());
        assertTrue(MemorySearchTerms.query("ＦＡＶＯＲＩＴＥ song").contains("favorite"));
        assertEquals(2, MemorySearchTerms.query("  favorite   song  ").size());
    }

    @Test public void noUnboundedDocumentIndex() {
        StringBuilder text = new StringBuilder();
        for (int i=0; i<300; i++) text.append("w").append(i).append(' ');
        assertEquals(128, MemorySearchTerms.words(text.toString()).size());
        assertFalse(MemorySearchTerms.matches(MemorySearchTerms.words("favorite music"), Collections.emptyList()));
    }
}
