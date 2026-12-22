package com.joemobetta.accounts;

import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Pure naming helpers for clones. No Android calls, so unit tests can run on the JVM. */
public final class CloneNames {
    public static final int MAX_LENGTH = 40;
    private static final int MAX_SUFFIX_ROOM = 6;

    private CloneNames() {}

    /** Trim and collapse spaces. Newlines and tabs become one space. */
    public static String normalize(String raw) {
        if (raw == null) return "";
        return raw.trim().replaceAll("\\s+", " ");
    }

    /**
     * Default name for a new copy: the app label, then "Label 2", "Label 3", ...
     * Uses the first suffix not already taken (case-insensitive).
     */
    public static String defaultName(String appLabel, Collection<String> existingNames) {
        String base = normalize(appLabel);
        if (base.isEmpty()) base = "App";
        if (base.length() > MAX_LENGTH - MAX_SUFFIX_ROOM) {
            base = base.substring(0, MAX_LENGTH - MAX_SUFFIX_ROOM).trim();
        }
        Set<String> used = lowerSet(existingNames);
        if (!used.contains(base.toLowerCase(Locale.ROOT))) return base;
        for (int n = 2; n < 100000; n++) {
            String suffix = " " + n;
            String stem = base;
            if (stem.length() + suffix.length() > MAX_LENGTH) {
                stem = stem.substring(0, Math.max(1, MAX_LENGTH - suffix.length())).trim();
            }
            String candidate = stem + suffix;
            if (!used.contains(candidate.toLowerCase(Locale.ROOT))) return candidate;
        }
        return base;
    }

    private static Set<String> lowerSet(Collection<String> names) {
        Set<String> out = new HashSet<>();
        if (names != null) {
            for (String name : names) {
                String n = normalize(name);
                if (!n.isEmpty()) out.add(n.toLowerCase(Locale.ROOT));
            }
        }
        return out;
    }
}
