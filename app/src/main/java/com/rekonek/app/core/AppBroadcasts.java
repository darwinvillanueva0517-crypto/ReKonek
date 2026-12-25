package com.rekonek.app.core;

import android.content.Context;
import android.content.Intent;

public final class AppBroadcasts {
    public static final String ACTION_STATE_CHANGED = "com.rekonek.app.STATE_CHANGED";
    public static final String ACTION_REJOIN_REQUEST = "com.rekonek.app.REJOIN_REQUEST";
    public static final String ACTION_OVERLAY_SYNC = "com.rekonek.app.OVERLAY_SYNC";
    public static final String ACTION_LOCK_NOW = "com.rekonek.app.LOCK_NOW";
    public static final String ACTION_LEAVE_CALL = "com.rekonek.app.LEAVE_CALL";
    public static final String EXTRA_INITIAL_JOIN = "initial_join";

    private AppBroadcasts() {
    }

    public static void send(Context context, String action) {
        Intent intent = new Intent(action);
        intent.setPackage(context.getPackageName());
        context.sendBroadcast(intent);
    }

    public static void sendRejoin(Context context, boolean initialJoin) {
        Intent intent = new Intent(ACTION_REJOIN_REQUEST);
        intent.setPackage(context.getPackageName());
        intent.putExtra(EXTRA_INITIAL_JOIN, initialJoin);
        context.sendBroadcast(intent);
    }
}

