package com.rekonek.app.core;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MeetingLink {
    private static final Pattern CODE_WITH_HYPHENS = Pattern.compile("^[a-zA-Z]{3}-[a-zA-Z]{4}-[a-zA-Z]{3}$");
    private static final Pattern RAW_TEN_LETTERS = Pattern.compile("^[a-zA-Z]{10}$");
    private static final Pattern URL_CODE_EXTRACTOR = Pattern.compile("meet\\.google\\.com/([a-zA-Z]{3}-[a-zA-Z]{4}-[a-zA-Z]{3}|[a-zA-Z]{10})", Pattern.CASE_INSENSITIVE);

    private MeetingLink() {
    }

    /**
     * Extracts just the 10-letter meeting code formatted as xxx-yyyy-zzz.
     * Accepts:
     * - "abc-defg-hij"
     * - "abcdefghij"
     * - "abc defg hij"
     * - "https://meet.google.com/abc-defg-hij"
     * Returns null if no valid 10-letter code is found.
     */
    public static String extractCode(String raw) {
        if (raw == null) {
            return null;
        }

        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }

        if (CODE_WITH_HYPHENS.matcher(value).matches()) {
            return value.toLowerCase(Locale.US);
        }

        if (RAW_TEN_LETTERS.matcher(value).matches()) {
            String lower = value.toLowerCase(Locale.US);
            return lower.substring(0, 3) + "-" + lower.substring(3, 7) + "-" + lower.substring(7, 10);
        }

        String noSpacesOrHyphens = value.replaceAll("[\\s-]+", "");
        if (RAW_TEN_LETTERS.matcher(noSpacesOrHyphens).matches()) {
            String lower = noSpacesOrHyphens.toLowerCase(Locale.US);
            return lower.substring(0, 3) + "-" + lower.substring(3, 7) + "-" + lower.substring(7, 10);
        }

        Matcher matcher = URL_CODE_EXTRACTOR.matcher(value);
        if (matcher.find()) {
            String group = matcher.group(1);
            if (RAW_TEN_LETTERS.matcher(group).matches()) {
                String lower = group.toLowerCase(Locale.US);
                return lower.substring(0, 3) + "-" + lower.substring(3, 7) + "-" + lower.substring(7, 10);
            }
            return group.toLowerCase(Locale.US);
        }

        return null;
    }

    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }

        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }

        String extracted = extractCode(value);
        if (extracted != null && !value.toLowerCase(Locale.US).contains("meet.google.com")) {
            return "https://meet.google.com/" + extracted;
        }

        if (value.toLowerCase(Locale.US).startsWith("meet.google.com/")) {
            value = "https://" + value;
        }

        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            String path = uri.getPath();
            if (scheme == null || host == null || path == null || path.length() <= 1) {
                return null;
            }
            if (!("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))) {
                return null;
            }
            if (!"meet.google.com".equalsIgnoreCase(host)) {
                return null;
            }

            String pathCode = path.startsWith("/") ? path.substring(1) : path;
            String normalizedCode = extractCode(pathCode);
            String cleanPath = normalizedCode != null ? "/" + normalizedCode : path;

            return new URI(
                    "https",
                    uri.getUserInfo(),
                    "meet.google.com",
                    -1,
                    cleanPath,
                    uri.getQuery(),
                    null
            ).toASCIIString();
        } catch (Exception ignored) {
            return null;
        }
    }
}
