package com.jarvis.assistant.ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Registers a complete research note atomically, or rejects it without orphan citations. */
final class ResearchSourceBudget {
    private ResearchSourceBudget() {}

    static List<Integer> register(LinkedHashMap<String, String> retained,
                                  Map<String, String> note, int maximum) {
        if (note.isEmpty() || maximum < retained.size()) return null;
        int needed = 0;
        for (String uri : note.keySet()) {
            if (uri == null || uri.trim().isEmpty()) return null;
            if (!retained.containsKey(uri)) needed++;
        }
        if (needed > maximum - retained.size()) return null;
        for (Map.Entry<String, String> source : note.entrySet()) {
            retained.putIfAbsent(source.getKey(), source.getValue());
        }
        List<Integer> ids = new ArrayList<>();
        LinkedHashSet<String> requested = new LinkedHashSet<>(note.keySet());
        int id = 0;
        for (String uri : retained.keySet()) {
            id++;
            if (requested.contains(uri)) ids.add(id);
        }
        return ids;
    }
}
