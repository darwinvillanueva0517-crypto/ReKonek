package com.rekonek.app.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.rekonek.app.core.MeetingLink;

public final class Prefs {
    private static final String FILE = "rekonek_prefs";
    private static final String KEY_MEETING_URL = "meeting_url";
    private static final String KEY_MEETING_CODE = "meeting_code";
    private static final String KEY_PREFERRED_ACCOUNT = "preferred_account";
    private static final String KEY_RIDE_ACTIVE = "ride_active";
    private static final String KEY_POCKET_ENABLED = "pocket_enabled";
    private static final String KEY_POCKET_LOCKED = "pocket_locked";
    private static final String KEY_OCR_ENABLED = "ocr_enabled";
    private static final String KEY_STATUS = "status";
    private static final String KEY_LAST_EVENT = "last_event";
    private static final String KEY_NETWORK_VALIDATED = "network_validated";

    private Prefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static String meetingCode(Context context) {
        String code = prefs(context).getString(KEY_MEETING_CODE, "");
        if (code.isEmpty()) {
            String url = meetingUrl(context);
            String extracted = MeetingLink.extractCode(url);
            return extracted != null ? extracted : "";
        }
        return code;
    }

    public static void setMeetingCode(Context context, String code) {
        prefs(context).edit().putString(KEY_MEETING_CODE, code).apply();
    }

    public static String meetingUrl(Context context) {
        return prefs(context).getString(KEY_MEETING_URL, "");
    }

    public static void setMeetingUrl(Context context, String url) {
        prefs(context).edit().putString(KEY_MEETING_URL, url).apply();
        String code = MeetingLink.extractCode(url);
        if (code != null) {
            setMeetingCode(context, code);
        }
    }

    public static String preferredAccount(Context context) {
        return prefs(context).getString(KEY_PREFERRED_ACCOUNT, "");
    }

    public static void setPreferredAccount(Context context, String account) {
        prefs(context).edit().putString(KEY_PREFERRED_ACCOUNT, account == null ? "" : account.trim()).apply();
    }

    public static boolean isRideActive(Context context) {
        return prefs(context).getBoolean(KEY_RIDE_ACTIVE, false);
    }

    public static void setRideActive(Context context, boolean active) {
        prefs(context).edit().putBoolean(KEY_RIDE_ACTIVE, active).apply();
    }

    public static boolean isPocketEnabled(Context context) {
        return prefs(context).getBoolean(KEY_POCKET_ENABLED, true);
    }

    public static void setPocketEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_POCKET_ENABLED, enabled).apply();
    }

    public static boolean isPocketLocked(Context context) {
        return prefs(context).getBoolean(KEY_POCKET_LOCKED, true);
    }

    public static void setPocketLocked(Context context, boolean locked) {
        prefs(context).edit().putBoolean(KEY_POCKET_LOCKED, locked).apply();
    }

    public static boolean isOcrEnabled(Context context) {
        return prefs(context).getBoolean(KEY_OCR_ENABLED, true);
    }

    public static void setOcrEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_OCR_ENABLED, enabled).apply();
    }

    public static String status(Context context) {
        return prefs(context).getString(KEY_STATUS, "Idle");
    }

    public static void setStatus(Context context, String status) {
        prefs(context).edit().putString(KEY_STATUS, status).apply();
    }

    public static String lastEvent(Context context) {
        return prefs(context).getString(KEY_LAST_EVENT, "Ready");
    }

    public static void setLastEvent(Context context, String event) {
        prefs(context).edit().putString(KEY_LAST_EVENT, event).apply();
    }

    public static boolean isNetworkValidated(Context context) {
        return prefs(context).getBoolean(KEY_NETWORK_VALIDATED, false);
    }

    public static void setNetworkValidated(Context context, boolean validated) {
        prefs(context).edit().putBoolean(KEY_NETWORK_VALIDATED, validated).apply();
    }

    public static String deadZones(Context context) {
        return prefs(context).getString("dead_zones", "");
    }

    public static void setDeadZones(Context context, String raw) {
        prefs(context).edit().putString("dead_zones", raw == null ? "" : raw).apply();
    }

    public static boolean isInDeadZone(Context context) {
        return prefs(context).getBoolean("in_dead_zone", false);
    }

    public static void setInDeadZone(Context context, boolean inside) {
        prefs(context).edit().putBoolean("in_dead_zone", inside).apply();
    }
}
