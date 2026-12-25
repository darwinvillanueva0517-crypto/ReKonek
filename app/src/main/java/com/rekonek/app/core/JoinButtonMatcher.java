package com.rekonek.app.core;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public final class JoinButtonMatcher {
    private static final Set<String> SAFE_LABELS = new HashSet<>(Arrays.asList(
            "rejoin",
            "join now",
            "ask to join",
            "join meeting",
            "join here too",
            "join here",
            "switch here",
            "join anyway",
            "muling sumali",
            "sumali ngayon",
            "humiling na sumali",
            "sumali sa meeting",
            "sumali rin dito",
            "sumali dito",
            "lumipat dito",
            "sumali pa rin",
            "bumalik sa meeting",
            "continue",
            "magpatuloy",
            "mag join",
            "pumasok sa meeting"
    ));

    private JoinButtonMatcher() {
    }

    public static boolean isSafeJoinLabel(CharSequence value) {
        if (value == null) {
            return false;
        }
        String normalized = normalize(value.toString());
        return SAFE_LABELS.contains(normalized)
                || isJoinAs(normalized);
    }

    public static boolean isSafeTriggeredJoinLabel(CharSequence value) {
        if (value == null) {
            return false;
        }
        String normalized = normalize(value.toString());
        return SAFE_LABELS.contains(normalized)
                || "join".equals(normalized)
                || "sumali".equals(normalized)
                || isJoinAs(normalized);
    }

    private static boolean isJoinAs(String normalized) {
        return normalized.startsWith("join as ")
                || normalized.startsWith("continue as ")
                || normalized.startsWith("sumali bilang ")
                || normalized.startsWith("magpatuloy bilang ");
    }

    public static String normalize(String value) {
        String decomposed = Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        return decomposed
                .toLowerCase(Locale.US)
                .replaceAll("[^a-z0-9]+", " ")
                .trim()
                .replaceAll("\\s+", " ");
    }
}
