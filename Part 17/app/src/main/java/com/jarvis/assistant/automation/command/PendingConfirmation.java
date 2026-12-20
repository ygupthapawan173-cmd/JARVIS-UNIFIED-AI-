package com.jarvis.assistant.automation.command;

import java.util.regex.Pattern;

/** Classifies a normalized answer to a pending confirmation without guessing intent. */
final class PendingConfirmation {
    private PendingConfirmation() {}

    private static final Pattern YES = Pattern.compile(
            "(?:yes|yeah|yup|send|send it|confirm|do it|sure|okay|go ahead|please send|haan|haanji|kardo|theek hai|avunu|sare|chey|aamaa|sari|ho|thik ache|thik ahe|kar da|kar do)(?:(?:,? )please)?");
    private static final Pattern NO = Pattern.compile(
            "(?:no|nope|cancel|don't|dont|never mind|stop|abort|nahi|mat karo|ruko|vaddu|oddu|vendaam|nako|thamba|naahi|mat kara)(?:$|[\\s,.:;!?].*)");

    static Boolean classify(String normalized) {
        if (NO.matcher(normalized).matches()) return Boolean.FALSE;
        if (YES.matcher(normalized).matches()) return Boolean.TRUE;
        return null;
    }
}
