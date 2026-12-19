package com.jarvis.assistant.ui.part12;

import java.util.function.BooleanSupplier;

/** Transfers record ownership to the capture loop only after a successful start. */
final class VoiceMatchStartup {
    private VoiceMatchStartup() {}

    static boolean begin(Runnable start, BooleanSupplier isRecording, Runnable cleanup) {
        boolean ready = false;
        try {
            start.run();
            ready = isRecording.getAsBoolean();
            return ready;
        } finally {
            if (!ready) cleanup.run();
        }
    }
}
