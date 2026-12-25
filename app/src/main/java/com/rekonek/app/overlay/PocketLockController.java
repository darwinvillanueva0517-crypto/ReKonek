package com.rekonek.app.overlay;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.PixelFormat;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import com.rekonek.app.core.AppBroadcasts;
import com.rekonek.app.data.Prefs;

public final class PocketLockController implements SensorEventListener {
    private final AccessibilityService service;
    private final WindowManager windowManager;
    private final SensorManager sensorManager;
    private final Sensor proximitySensor;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private PocketLockView overlayView;
    private boolean attached;
    private boolean temporarilyHidden;
    private final Runnable restoreRunnable = () -> {
        temporarilyHidden = false;
        sync();
    };

    public PocketLockController(AccessibilityService service) {
        this.service = service;
        windowManager = (WindowManager) service.getSystemService(Context.WINDOW_SERVICE);
        sensorManager = (SensorManager) service.getSystemService(Context.SENSOR_SERVICE);
        proximitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY);
    }

    public void sync() {
        boolean shouldShow = Prefs.isRideActive(service)
                && Prefs.isPocketEnabled(service)
                && Prefs.isPocketLocked(service)
                && !temporarilyHidden;
        if (shouldShow) {
            show();
        } else {
            hide();
        }
    }

    public void show() {
        if (attached || temporarilyHidden) {
            return;
        }

        overlayView = new PocketLockView(service, () -> {
            Prefs.setPocketLocked(service, false);
            hide();
            AppBroadcasts.send(service, AppBroadcasts.ACTION_STATE_CHANGED);
        });
        overlayView.setNetworkConnected(Prefs.isNetworkValidated(service));

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        params.screenBrightness = 0.02f;
        params.setTitle("ReKonek Pocket Lock");

        try {
            windowManager.addView(overlayView, params);
            attached = true;
            overlayView.post(() -> {
                WindowInsetsController controller = overlayView.getWindowInsetsController();
                if (controller != null) {
                    controller.hide(WindowInsets.Type.systemBars());
                    controller.setSystemBarsBehavior(
                            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    );
                }
            });
            if (proximitySensor != null) {
                sensorManager.registerListener(
                        this,
                        proximitySensor,
                        SensorManager.SENSOR_DELAY_NORMAL
                );
            }
        } catch (RuntimeException ignored) {
            attached = false;
            overlayView = null;
        }
    }

    public void hide() {
        if (proximitySensor != null) {
            sensorManager.unregisterListener(this);
        }
        if (attached && overlayView != null) {
            try {
                windowManager.removeView(overlayView);
            } catch (RuntimeException ignored) {
                // Window was already removed by the system.
            }
            overlayView.dispose();
        }
        attached = false;
        overlayView = null;
    }

    public void suspendForAutomation(Runnable afterHidden) {
        handler.removeCallbacks(restoreRunnable);
        temporarilyHidden = true;
        hide();
        handler.postDelayed(afterHidden, 220L);
    }

    public void restoreAfterAutomation(long delayMs) {
        handler.removeCallbacks(restoreRunnable);
        handler.postDelayed(restoreRunnable, delayMs);
    }

    public void updateNetwork(boolean connected) {
        if (overlayView != null) {
            overlayView.setNetworkConnected(connected);
        }
    }

    public boolean isAttached() {
        return attached;
    }

    public void destroy() {
        handler.removeCallbacksAndMessages(null);
        temporarilyHidden = false;
        hide();
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (overlayView == null || proximitySensor == null || event.values.length == 0) {
            return;
        }
        boolean covered = event.values[0] < proximitySensor.getMaximumRange();
        overlayView.setPocketCovered(covered);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // No calibration needed for near/far pocket detection.
    }
}

