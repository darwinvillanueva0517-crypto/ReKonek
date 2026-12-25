package com.rekonek.app.service;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import com.rekonek.app.R;
import com.rekonek.app.core.AppBroadcasts;
import com.rekonek.app.core.JoinButtonMatcher;
import com.rekonek.app.data.Prefs;
import com.rekonek.app.overlay.PocketLockController;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class ReKonekAccessibilityService extends AccessibilityService {
    private static final Set<String> SUPPORTED_PACKAGES = new HashSet<>(Arrays.asList(
            "com.google.android.apps.tachyon",
            "com.google.android.apps.meetings",
            "com.google.android.gms"
    ));
    private static final java.util.regex.Pattern EMAIL_PATTERN = java.util.regex.Pattern.compile(
            "[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}"
    );
    private static final int MAX_NODE_ATTEMPTS = 12;
    private static final long NODE_RETRY_MS = 1_500L;
    private static final long PASSIVE_CLICK_COOLDOWN_MS = 15_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private PocketLockController pocketLock;
    private TextRecognizer textRecognizer;
    private boolean receiverRegistered;
    private boolean userPresentReceiverRegistered;
    private boolean pendingRejoin;
    private boolean ocrRunning;
    private boolean ocrAttempted;
    private int nodeAttempts;
    private long lastPassiveClickAt;
    private long lastAccountTapAt;

    private final BroadcastReceiver appReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (AppBroadcasts.ACTION_REJOIN_REQUEST.equals(action)) {
                beginRejoin(intent.getBooleanExtra(AppBroadcasts.EXTRA_INITIAL_JOIN, false));
            } else if (AppBroadcasts.ACTION_OVERLAY_SYNC.equals(action)) {
                pocketLock.sync();
            } else if (AppBroadcasts.ACTION_LOCK_NOW.equals(action)) {
                Prefs.setPocketLocked(ReKonekAccessibilityService.this, true);
                pocketLock.restoreAfterAutomation(0L);
            } else if (AppBroadcasts.ACTION_LEAVE_CALL.equals(action)) {
                leaveStaleMeeting();
            } else if (AppBroadcasts.ACTION_STATE_CHANGED.equals(action)) {
                pocketLock.updateNetwork(Prefs.isNetworkValidated(ReKonekAccessibilityService.this));
                pocketLock.sync();
            }
        }
    };

    private final BroadcastReceiver userPresentReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_USER_PRESENT.equals(intent.getAction()) && pendingRejoin) {
                handler.postDelayed(() -> beginRejoin(false), 400L);
            }
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        cleanUpRuntime();
        pocketLock = new PocketLockController(this);
        textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        registerReceivers();
        pocketLock.sync();
        if ("Meeting assistant disabled".equals(Prefs.lastEvent(this))) {
            Prefs.setLastEvent(this, "Assistant ready");
            AppBroadcasts.send(this, AppBroadcasts.ACTION_STATE_CHANGED);
        }
    }

    private void registerReceivers() {
        IntentFilter appFilter = new IntentFilter();
        appFilter.addAction(AppBroadcasts.ACTION_REJOIN_REQUEST);
        appFilter.addAction(AppBroadcasts.ACTION_OVERLAY_SYNC);
        appFilter.addAction(AppBroadcasts.ACTION_LOCK_NOW);
        appFilter.addAction(AppBroadcasts.ACTION_LEAVE_CALL);
        appFilter.addAction(AppBroadcasts.ACTION_STATE_CHANGED);

        ContextCompat.registerReceiver(
                this,
                appReceiver,
                appFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED
        );
        receiverRegistered = true;

        IntentFilter unlockFilter = new IntentFilter(Intent.ACTION_USER_PRESENT);
        ContextCompat.registerReceiver(
                this,
                userPresentReceiver,
                unlockFilter,
                ContextCompat.RECEIVER_EXPORTED
        );
        userPresentReceiverRegistered = true;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!Prefs.isRideActive(this) || event == null || event.getPackageName() == null) {
            return;
        }

        String packageName = event.getPackageName().toString();
        if (!isSupportedPackage(packageName)) {
            return;
        }

        AccessibilityNodeInfo root = findSupportedRoot();

        if (pendingRejoin) {
            AccessibilityNodeInfo safeNode = findSafeJoinNode(root, true);
            if (safeNode != null && clickNodeOrParent(safeNode, false)) {
                return;
            }

            AccessibilityNodeInfo accountNode = findAccountNode(root);
            if (accountNode != null && dispatchAccountTap(accountNode)) {
                return;
            }

            handler.removeCallbacks(attemptJoinRunnable);
            handler.postDelayed(attemptJoinRunnable, 350L);
            return;
        }

        AccessibilityNodeInfo accountNode = findAccountNode(root);
        if (accountNode != null && dispatchAccountTap(accountNode)) {
            return;
        }

        long now = SystemClock.elapsedRealtime();
        if (now - lastPassiveClickAt < PASSIVE_CLICK_COOLDOWN_MS) {
            return;
        }

        AccessibilityNodeInfo safeNode = findSafeJoinNode(root, false);
        if (safeNode != null && clickNodeOrParent(safeNode, true)) {
            lastPassiveClickAt = now;
        }
    }

    private void beginRejoin(boolean initialJoin) {
        if (!Prefs.isRideActive(this)) {
            return;
        }

        pendingRejoin = true;
        nodeAttempts = 0;
        ocrAttempted = false;
        Prefs.setStatus(this, initialJoin ? "Opening" : "Rejoining");
        Prefs.setLastEvent(this, initialJoin ? "Opening meeting" : "Internet restored");
        AppBroadcasts.send(this, AppBroadcasts.ACTION_STATE_CHANGED);

        KeyguardManager keyguardManager = getSystemService(KeyguardManager.class);
        if (keyguardManager != null && keyguardManager.isDeviceLocked()) {
            Prefs.setStatus(this, "Needs unlock");
            Prefs.setLastEvent(this, "Secure screen is locked");
            Notifier.attention(
                    this,
                    getString(R.string.notification_unlock_title),
                    getString(R.string.notification_unlock_body)
            );
            AppBroadcasts.send(this, AppBroadcasts.ACTION_STATE_CHANGED);
            return;
        }

        Runnable startRejoin = () -> {
            AccessibilityNodeInfo root = findSupportedRoot();
            AccessibilityNodeInfo safeNode = findSafeJoinNode(root, true);
            if (safeNode != null && clickNodeOrParent(safeNode, false)) {
                return;
            }

            launchSavedMeeting();
            handler.removeCallbacks(attemptJoinRunnable);
            handler.postDelayed(attemptJoinRunnable, 900L);
        };

        if (pocketLock != null && pocketLock.isAttached()) {
            pocketLock.suspendForAutomation(startRejoin);
        } else {
            startRejoin.run();
        }
    }

    private void launchSavedMeeting() {
        String meetingUrl = Prefs.meetingUrl(this);
        if (meetingUrl.isEmpty()) {
            failRejoin("Meeting link is missing");
            return;
        }

        Uri uri = Uri.parse(meetingUrl);
        String preferred = Prefs.preferredAccount(this);
        if (!preferred.isEmpty()) {
            uri = uri.buildUpon().appendQueryParameter("authuser", preferred).build();
        } else if (uri.getQueryParameter("authuser") == null) {
            uri = uri.buildUpon().appendQueryParameter("authuser", "0").build();
        }

        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);

        if (isInstalled("com.google.android.apps.tachyon")) {
            intent.setPackage("com.google.android.apps.tachyon");
        } else if (isInstalled("com.google.android.apps.meetings")) {
            intent.setPackage("com.google.android.apps.meetings");
        }

        try {
            startActivity(intent);
        } catch (RuntimeException firstFailure) {
            try {
                intent.setPackage(null);
                startActivity(intent);
            } catch (RuntimeException ignored) {
                failRejoin("Could not open Google Meet");
            }
        }
    }

    private boolean isInstalled(String packageName) {
        try {
            getPackageManager().getApplicationInfo(packageName, 0);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void leaveStaleMeeting() {
        if (!Prefs.isRideActive(this)) {
            return;
        }

        Runnable performLeave = () -> {
            AccessibilityNodeInfo root = findSupportedRoot();
            if (root != null) {
                AccessibilityNodeInfo leaveButton = findLeaveCallNode(root);
                if (leaveButton != null && clickNodeOrParent(leaveButton, true)) {
                    Prefs.setLastEvent(this, "Left stale meeting");
                    AppBroadcasts.send(this, AppBroadcasts.ACTION_STATE_CHANGED);
                    if (pocketLock != null) {
                        pocketLock.restoreAfterAutomation(500L);
                    }
                    return;
                }
            }

            DisplayMetrics metrics = getResources().getDisplayMetrics();
            float cx = metrics.widthPixels / 2f;
            float cy = metrics.heightPixels / 2f;
            Path tapPath = new Path();
            tapPath.moveTo(cx, cy);
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(tapPath, 0, 50))
                    .build();
            dispatchGesture(gesture, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    handler.postDelayed(() -> {
                        AccessibilityNodeInfo retryRoot = findSupportedRoot();
                        AccessibilityNodeInfo retryBtn = findLeaveCallNode(retryRoot);
                        if (retryBtn != null && clickNodeOrParent(retryBtn, true)) {
                            Prefs.setLastEvent(ReKonekAccessibilityService.this, "Left stale meeting");
                            AppBroadcasts.send(ReKonekAccessibilityService.this, AppBroadcasts.ACTION_STATE_CHANGED);
                        } else {
                            performGlobalAction(GLOBAL_ACTION_BACK);
                            Prefs.setLastEvent(ReKonekAccessibilityService.this, "Left stale meeting");
                            AppBroadcasts.send(ReKonekAccessibilityService.this, AppBroadcasts.ACTION_STATE_CHANGED);
                        }
                        if (pocketLock != null) {
                            pocketLock.restoreAfterAutomation(500L);
                        }
                    }, 350L);
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    performGlobalAction(GLOBAL_ACTION_BACK);
                    Prefs.setLastEvent(ReKonekAccessibilityService.this, "Left stale meeting");
                    AppBroadcasts.send(ReKonekAccessibilityService.this, AppBroadcasts.ACTION_STATE_CHANGED);
                    if (pocketLock != null) {
                        pocketLock.restoreAfterAutomation(500L);
                    }
                }
            }, handler);
        };

        if (pocketLock != null && pocketLock.isAttached()) {
            pocketLock.suspendForAutomation(performLeave);
        } else {
            performLeave.run();
        }
    }

    @Nullable
    private AccessibilityNodeInfo findLeaveCallNode(@Nullable AccessibilityNodeInfo root) {
        if (root == null || root.getPackageName() == null) {
            return null;
        }
        String pkg = root.getPackageName().toString();
        if (!isSupportedPackage(pkg)) {
            return null;
        }

        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);

        while (!queue.isEmpty()) {
            AccessibilityNodeInfo node = queue.removeFirst();
            if (node.isVisibleToUser()) {
                CharSequence text = node.getText();
                CharSequence desc = node.getContentDescription();
                String resId = node.getViewIdResourceName();

                String textStr = text != null ? text.toString().toLowerCase(java.util.Locale.US) : "";
                String descStr = desc != null ? desc.toString().toLowerCase(java.util.Locale.US) : "";
                String idStr = resId != null ? resId.toLowerCase(java.util.Locale.US) : "";

                boolean idMatches = idStr.contains("hangup")
                        || idStr.contains("leave_call")
                        || idStr.contains("end_call");

                boolean labelMatches = descStr.contains("leave call")
                        || descStr.contains("leave meeting")
                        || descStr.contains("end call")
                        || descStr.contains("hang up")
                        || descStr.contains("umalis sa tawag")
                        || descStr.contains("umalis sa meeting")
                        || textStr.contains("leave call")
                        || textStr.contains("leave meeting")
                        || textStr.contains("end call")
                        || textStr.contains("umalis sa tawag")
                        || textStr.contains("umalis sa meeting");

                if (idMatches || labelMatches) {
                    AccessibilityNodeInfo target = findClickableTarget(node);
                    if (target != null) {
                        return target;
                    }
                }
            }

            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.addLast(child);
                }
            }
        }
        return null;
    }

    private final Runnable attemptJoinRunnable = new Runnable() {
        @Override
        public void run() {
            if (!pendingRejoin || !Prefs.isRideActive(ReKonekAccessibilityService.this)) {
                return;
            }

            AccessibilityNodeInfo root = findSupportedRoot();
            AccessibilityNodeInfo safeNode = findSafeJoinNode(root, true);
            if (safeNode != null && clickNodeOrParent(safeNode, false)) {
                return;
            }

            AccessibilityNodeInfo accountNode = findAccountNode(root);
            if (accountNode != null && dispatchAccountTap(accountNode)) {
                return;
            } else if (scrollAccountsList(root)) {
                handler.postDelayed(this, 600L);
                return;
            }

            nodeAttempts++;
            if (nodeAttempts < MAX_NODE_ATTEMPTS) {
                handler.postDelayed(this, NODE_RETRY_MS);
            } else {
                runOcrFallback();
            }
        }
    };

    @Nullable
    private AccessibilityNodeInfo findSupportedRoot() {
        AccessibilityNodeInfo activeRoot = getRootInActiveWindow();
        if (activeRoot != null && activeRoot.getPackageName() != null
                && isSupportedPackage(activeRoot.getPackageName().toString())) {
            return activeRoot;
        }

        for (AccessibilityWindowInfo window : getWindows()) {
            AccessibilityNodeInfo root = window.getRoot();
            if (root != null && root.getPackageName() != null
                    && isSupportedPackage(root.getPackageName().toString())) {
                return root;
            }
        }
        return null;
    }

    private boolean isSupportedPackage(String pkg) {
        return SUPPORTED_PACKAGES.contains(pkg)
                || pkg.contains("tachyon")
                || pkg.contains("meetings")
                || pkg.contains("gms")
                || pkg.contains("account");
    }

    @Nullable
    private AccessibilityNodeInfo findSafeJoinNode(
            @Nullable AccessibilityNodeInfo root,
            boolean allowPlainJoin
    ) {
        if (root == null || root.getPackageName() == null
                || !isSupportedPackage(root.getPackageName().toString())) {
            return null;
        }

        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            AccessibilityNodeInfo node = queue.removeFirst();
            String resId = node.getViewIdResourceName();
            boolean idMatches = resId != null && (
                    resId.endsWith(":id/join_button")
                    || resId.endsWith(":id/rejoin_button")
                    || resId.endsWith(":id/meet_join_button")
            );
            boolean textMatches = allowPlainJoin
                    ? JoinButtonMatcher.isSafeTriggeredJoinLabel(node.getText())
                    : JoinButtonMatcher.isSafeJoinLabel(node.getText());
            boolean descriptionMatches = allowPlainJoin
                    ? JoinButtonMatcher.isSafeTriggeredJoinLabel(node.getContentDescription())
                    : JoinButtonMatcher.isSafeJoinLabel(node.getContentDescription());
            if (node.isVisibleToUser() && node.isEnabled()
                    && (idMatches || textMatches || descriptionMatches)) {
                return node;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.addLast(child);
                }
            }
        }
        return null;
    }

    private boolean clickNodeOrParent(@NonNull AccessibilityNodeInfo node, boolean passive) {
        AccessibilityNodeInfo target = node;
        for (int depth = 0; depth < 5 && target != null; depth++) {
            if (target.isClickable() && target.isEnabled()
                    && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                onJoinActionSent(passive);
                return true;
            }
            target = target.getParent();
        }

        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (bounds.isEmpty()) {
            return false;
        }
        dispatchSafeTap(bounds.centerX(), bounds.centerY(), passive, !passive);
        return true;
    }

    private boolean dispatchAccountTap(@NonNull AccessibilityNodeInfo node) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastAccountTapAt < 1200L) {
            return false;
        }

        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (bounds.isEmpty() || bounds.width() <= 0 || bounds.height() <= 0) {
            return false;
        }

        lastAccountTapAt = now;
        pendingRejoin = true;
        nodeAttempts = 0;

        try {
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        } catch (Exception ignored) {
        }

        float x = bounds.centerX();
        float y = bounds.centerY();

        Runnable tap = () -> {
            Path path = new Path();
            path.moveTo(x, y);
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, 80))
                    .build();
            dispatchGesture(gesture, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    Prefs.setLastEvent(ReKonekAccessibilityService.this, "Account chosen");
                    AppBroadcasts.send(ReKonekAccessibilityService.this, AppBroadcasts.ACTION_STATE_CHANGED);
                    handler.removeCallbacks(attemptJoinRunnable);
                    handler.postDelayed(attemptJoinRunnable, 600L);
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    handler.removeCallbacks(attemptJoinRunnable);
                    handler.postDelayed(attemptJoinRunnable, 400L);
                }
            }, handler);
        };

        if (pocketLock != null && pocketLock.isAttached()) {
            pocketLock.suspendForAutomation(tap);
        } else {
            tap.run();
        }
        return true;
    }

    private boolean scrollAccountsList(@Nullable AccessibilityNodeInfo root) {
        if (root == null) {
            return false;
        }
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            AccessibilityNodeInfo node = queue.removeFirst();
            if (node.isScrollable()) {
                String id = node.getViewIdResourceName();
                if (id != null && id.contains("accounts")) {
                    return node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                }
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.addLast(child);
                }
            }
        }
        return false;
    }

    @Nullable
    private AccessibilityNodeInfo findAccountNode(@Nullable AccessibilityNodeInfo root) {
        if (root == null || root.getPackageName() == null) {
            return null;
        }
        String pkg = root.getPackageName().toString();
        if (!isSupportedPackage(pkg)) {
            return null;
        }

        String preferred = Prefs.preferredAccount(this).toLowerCase(java.util.Locale.US);

        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        AccessibilityNodeInfo fallbackFirstAccount = null;

        while (!queue.isEmpty()) {
            AccessibilityNodeInfo node = queue.removeFirst();
            if (node.isVisibleToUser()) {
                CharSequence text = node.getText();
                CharSequence desc = node.getContentDescription();
                String viewId = node.getViewIdResourceName();

                String textStr = text != null ? text.toString().toLowerCase(java.util.Locale.US) : "";
                String descStr = desc != null ? desc.toString().toLowerCase(java.util.Locale.US) : "";

                if (!preferred.isEmpty() && (textStr.contains(preferred) || descStr.contains(preferred))) {
                    AccessibilityNodeInfo target = findClickableTarget(node);
                    if (target != null) {
                        return target;
                    }
                }

                boolean matchesEmail = (text != null && EMAIL_PATTERN.matcher(text).find())
                        || (desc != null && EMAIL_PATTERN.matcher(desc).find());
                boolean matchesViewId = viewId != null && (
                        viewId.contains("account_name")
                        || viewId.contains("account_item")
                        || viewId.contains("account_display_name")
                        || viewId.contains("og_primary_account")
                        || viewId.contains("account_view_subtitle")
                );
                boolean matchesJoinAs = textStr.startsWith("join as ")
                        || descStr.startsWith("join as ")
                        || textStr.startsWith("continue as ")
                        || descStr.startsWith("continue as ")
                        || textStr.startsWith("sumali bilang ")
                        || descStr.startsWith("sumali bilang ")
                        || textStr.startsWith("magpatuloy bilang ")
                        || descStr.startsWith("magpatuloy bilang ");

                if (matchesEmail || matchesViewId || matchesJoinAs) {
                    AccessibilityNodeInfo target = findClickableTarget(node);
                    if (target != null && fallbackFirstAccount == null) {
                        fallbackFirstAccount = target;
                    }
                }
            }

            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.addLast(child);
                }
            }
        }
        return fallbackFirstAccount;
    }

    private AccessibilityNodeInfo findClickableTarget(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo target = node;
        for (int depth = 0; depth < 5 && target != null; depth++) {
            if (target.isClickable() && target.isEnabled()) {
                return target;
            }
            target = target.getParent();
        }
        return node;
    }

    private void dispatchSafeTap(
            float x,
            float y,
            boolean passive,
            boolean allowOcrOnCancel
    ) {
        Runnable tap = () -> {
            if (findSupportedRoot() == null) {
                pocketLock.restoreAfterAutomation(150L);
                if (!passive) {
                    failRejoin("Meeting is no longer in the foreground");
                }
                return;
            }
            Path path = new Path();
            path.moveTo(x, y);
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, 100))
                    .build();
            dispatchGesture(gesture, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    onJoinActionSent(passive);
                    pocketLock.restoreAfterAutomation(550L);
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    pocketLock.restoreAfterAutomation(250L);
                    if (!passive && allowOcrOnCancel) {
                        runOcrFallback();
                    } else if (!passive) {
                        failRejoin("OCR tap was cancelled");
                    }
                }
            }, handler);
        };

        if (pocketLock.isAttached()) {
            pocketLock.suspendForAutomation(tap);
        } else {
            tap.run();
        }
    }

    private void onJoinActionSent(boolean passive) {
        pendingRejoin = false;
        ocrRunning = false;
        ocrAttempted = false;
        lastPassiveClickAt = SystemClock.elapsedRealtime();
        handler.removeCallbacks(attemptJoinRunnable);
        Prefs.setStatus(this, "Active");
        Prefs.setLastEvent(this, passive ? "Join screen recovered" : "Join action sent");
        if (Prefs.isPocketEnabled(this) && Prefs.isRideActive(this)) {
            Prefs.setPocketLocked(this, true);
            if (pocketLock != null) {
                pocketLock.restoreAfterAutomation(1200L);
            }
        }
        AppBroadcasts.send(this, AppBroadcasts.ACTION_STATE_CHANGED);
        Notifier.updateForeground(
                this,
                getString(R.string.notification_active_title),
                getString(R.string.notification_active_body)
        );
    }

    private void runOcrFallback() {
        if (!pendingRejoin || ocrRunning) {
            return;
        }
        if (ocrAttempted || !Prefs.isOcrEnabled(this)) {
            failRejoin("Join button not found");
            return;
        }
        if (findSupportedRoot() == null) {
            failRejoin("Meeting is no longer in the foreground");
            return;
        }

        ocrAttempted = true;
        ocrRunning = true;
        Runnable screenshot = () -> {
            if (findSupportedRoot() == null) {
                ocrRunning = false;
                pocketLock.restoreAfterAutomation(0L);
                failRejoin("Meeting is no longer in the foreground");
                return;
            }
            takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    getMainExecutor(),
                    new TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(@NonNull ScreenshotResult screenshotResult) {
                            pocketLock.restoreAfterAutomation(0L);
                            processScreenshot(screenshotResult);
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            ocrRunning = false;
                            pocketLock.restoreAfterAutomation(0L);
                            failRejoin("OCR screenshot unavailable");
                        }
                    }
            );
        };

        if (pocketLock.isAttached()) {
            pocketLock.suspendForAutomation(screenshot);
        } else {
            screenshot.run();
        }
    }

    private void processScreenshot(ScreenshotResult screenshotResult) {
        HardwareBuffer buffer = screenshotResult.getHardwareBuffer();
        Bitmap hardwareBitmap = Bitmap.wrapHardwareBuffer(buffer, screenshotResult.getColorSpace());
        Bitmap bitmap = hardwareBitmap == null
                ? null
                : hardwareBitmap.copy(Bitmap.Config.ARGB_8888, false);
        buffer.close();

        if (bitmap == null) {
            ocrRunning = false;
            pocketLock.restoreAfterAutomation(150L);
            failRejoin("OCR image unavailable");
            return;
        }

        InputImage image = InputImage.fromBitmap(bitmap, 0);
        textRecognizer.process(image)
                .addOnSuccessListener(this::handleRecognizedText)
                .addOnFailureListener(error -> {
                    ocrRunning = false;
                    pocketLock.restoreAfterAutomation(150L);
                    failRejoin("OCR could not read the screen");
                })
                .addOnCompleteListener(task -> bitmap.recycle());
    }

    private void handleRecognizedText(Text result) {
        Rect safeBounds = null;
        for (Text.TextBlock block : result.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                if (JoinButtonMatcher.isSafeTriggeredJoinLabel(line.getText())
                        && line.getBoundingBox() != null) {
                    safeBounds = line.getBoundingBox();
                    break;
                }
                for (Text.Element element : line.getElements()) {
                    if (JoinButtonMatcher.isSafeTriggeredJoinLabel(element.getText())
                            && element.getBoundingBox() != null) {
                        safeBounds = element.getBoundingBox();
                        break;
                    }
                }
                if (safeBounds != null) {
                    break;
                }
            }
            if (safeBounds != null) {
                break;
            }
        }

        ocrRunning = false;
        if (safeBounds == null) {
            pocketLock.restoreAfterAutomation(150L);
            failRejoin("Join button not found");
            return;
        }
        if (findSupportedRoot() == null) {
            failRejoin("Meeting is no longer in the foreground");
            return;
        }
        dispatchSafeTap(safeBounds.centerX(), safeBounds.centerY(), false, false);
    }

    private void failRejoin(String event) {
        pendingRejoin = false;
        ocrRunning = false;
        handler.removeCallbacks(attemptJoinRunnable);
        Prefs.setStatus(this, "Active");
        Prefs.setLastEvent(this, event);
        if (Prefs.isPocketEnabled(this) && Prefs.isRideActive(this)) {
            Prefs.setPocketLocked(this, true);
            if (pocketLock != null) {
                pocketLock.restoreAfterAutomation(500L);
            }
        }
        AppBroadcasts.send(this, AppBroadcasts.ACTION_STATE_CHANGED);
        Notifier.attention(
                this,
                getString(R.string.notification_failed_title),
                getString(R.string.notification_failed_body)
        );
    }

    @Override
    public void onInterrupt() {
        // Android calls this when accessibility feedback is interrupted.
    }

    @Override
    public boolean onUnbind(Intent intent) {
        handler.removeCallbacksAndMessages(null);
        if (Prefs.isRideActive(this)) {
            Prefs.setRideActive(this, false);
            Prefs.setPocketLocked(this, false);
            Prefs.setStatus(this, "Idle");
            Prefs.setLastEvent(this, "Meeting assistant disabled");
            Intent stopIntent = new Intent(this, ConnectionMonitorService.class);
            try {
                stopService(stopIntent);
            } catch (RuntimeException ignored) {
                // The monitor may already have been stopped.
            }
        }
        cleanUpRuntime();
        return super.onUnbind(intent);
    }

    private void cleanUpRuntime() {
        if (pocketLock != null) {
            pocketLock.destroy();
            pocketLock = null;
        }
        if (textRecognizer != null) {
            textRecognizer.close();
            textRecognizer = null;
        }
        if (receiverRegistered) {
            try {
                unregisterReceiver(appReceiver);
            } catch (RuntimeException ignored) {
                // Already unregistered.
            }
            receiverRegistered = false;
        }
        if (userPresentReceiverRegistered) {
            try {
                unregisterReceiver(userPresentReceiver);
            } catch (RuntimeException ignored) {
                // Already unregistered.
            }
            userPresentReceiverRegistered = false;
        }
    }
}

