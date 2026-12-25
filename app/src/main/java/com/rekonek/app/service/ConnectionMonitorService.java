package com.rekonek.app.service;

import android.Manifest;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.rekonek.app.R;
import com.rekonek.app.core.AppBroadcasts;
import com.rekonek.app.core.DeadZoneMap;
import com.rekonek.app.data.Prefs;

public class ConnectionMonitorService extends Service {
    public static final String ACTION_START = "com.rekonek.app.action.START";
    public static final String ACTION_STOP = "com.rekonek.app.action.STOP";

    private static final long LOSS_DEBOUNCE_MS = 2_000L;
    private static final long RESTORE_STABILITY_MS = 4_000L;
    private static final long FAST_RESTORE_MS = 1_000L;
    private static final long PROLONGED_OUTAGE_LEAVE_MS = 15_000L;
    private static final long LOCATION_FRESH_MS = 90_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;
    private boolean callbackRegistered;
    private boolean networkStateInitialized;
    private boolean validated;
    private boolean outageArmed;

    // Location-based na pag-aaral ng mga dead zone (hal. bundok)
    private LocationManager locationManager;
    private LocationListener locationListener;
    private Location lastLocation;
    private long lastLocationAt;
    private DeadZoneMap deadZones = new DeadZoneMap();
    private boolean insideZone;
    private boolean outageInZone;
    private boolean fastRestore;

    private final Runnable leaveStaleCallRunnable = () -> {
        // Kapag nasa kilalang bundok/dead zone, huwag i-leave — hintayin lang ang pagbaba.
        if (!validated && Prefs.isRideActive(this) && !insideZone) {
            setState("Signal lost", "Left stale meeting");
            AppBroadcasts.send(this, AppBroadcasts.ACTION_LEAVE_CALL);
        }
    };

    private final Runnable confirmLoss = () -> {
        if (!validated && Prefs.isRideActive(this)) {
            outageArmed = true;
            learnDeadZoneHere();
            if (insideZone) {
                outageInZone = true;
            }
            setState("Signal lost", insideZone ? "Nasa bundok — hihintayin ang baba" : "Waiting for signal");
            Notifier.updateForeground(
                    this,
                    getString(R.string.notification_lost_title),
                    getString(R.string.notification_lost_body)
            );
            handler.removeCallbacks(leaveStaleCallRunnable);
            handler.postDelayed(leaveStaleCallRunnable, PROLONGED_OUTAGE_LEAVE_MS);
        }
    };

    private final Runnable confirmRestore = () -> {
        if (validated && outageArmed && Prefs.isRideActive(this)) {
            outageArmed = false;
            outageInZone = false;
            fastRestore = false;
            setState("Rejoining", "Internet restored");
            Notifier.updateForeground(
                    this,
                    getString(R.string.notification_restore_title),
                    getString(R.string.notification_restore_body)
            );
            AppBroadcasts.sendRejoin(this, false);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        connectivityManager = getSystemService(ConnectivityManager.class);
        locationManager = getSystemService(LocationManager.class);
        Notifier.ensureChannel(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopRideMode();
            return START_NOT_STICKY;
        }

        if (!Prefs.isRideActive(this) && !ACTION_START.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        Prefs.setRideActive(this, true);
        int fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
        if (hasLocationPermission()) {
            fgsType |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
        }
        startForeground(
                Notifier.FOREGROUND_ID,
                Notifier.foreground(
                        this,
                        getString(R.string.notification_active_title),
                        getString(R.string.notification_active_body)
                ),
                fgsType
        );
        registerNetworkCallback();
        startLocationTracking();
        setState("Active", "Class Mode started");
        return START_STICKY;
    }

    private boolean hasLocationPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressWarnings("MissingPermission")
    private void startLocationTracking() {
        if (locationListener != null || locationManager == null || !hasLocationPermission()) {
            return;
        }
        deadZones = DeadZoneMap.parse(Prefs.deadZones(this));
        insideZone = false;
        Prefs.setInDeadZone(this, false);
        locationListener = this::onLocation;
        try {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER, 3_000L, 15f, locationListener, Looper.getMainLooper());
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER, 5_000L, 25f, locationListener, Looper.getMainLooper());
            }
        } catch (RuntimeException ignored) {
            locationListener = null;
        }
    }

    private void stopLocationTracking() {
        if (locationManager != null && locationListener != null) {
            try {
                locationManager.removeUpdates(locationListener);
            } catch (RuntimeException ignored) {
                // No-op.
            }
        }
        locationListener = null;
        insideZone = false;
        Prefs.setInDeadZone(this, false);
    }

    private void onLocation(@NonNull Location location) {
        lastLocation = location;
        lastLocationAt = SystemClock.elapsedRealtime();
        if (!Prefs.isRideActive(this) || deadZones.size() == 0) {
            return;
        }

        boolean nowInside = deadZones.isInside(location.getLatitude(), location.getLongitude(), insideZone);
        if (nowInside == insideZone) {
            return;
        }
        insideZone = nowInside;
        Prefs.setInDeadZone(this, nowInside);

        if (nowInside) {
            outageInZone = outageArmed;
            setState(Prefs.status(this), "Papasok sa bundok (dead zone)");
            return;
        }

        // Nakababa / nakalabas na sa bundok
        if (outageInZone || outageArmed) {
            handler.removeCallbacks(leaveStaleCallRunnable);
            if (validated) {
                handler.removeCallbacks(confirmRestore);
                outageArmed = true;
                setState("Rejoining", "Nakababa na sa bundok");
                handler.post(confirmRestore);
            } else {
                // Hintayin ang signal pero mabilis nang mag-rejoin pagbalik
                fastRestore = true;
                setState("Signal lost", "Nakababa na — hinihintay ang signal");
            }
        } else {
            setState(Prefs.status(this), "Nakalabas na sa bundok");
        }
        outageInZone = false;
    }

    private void learnDeadZoneHere() {
        if (lastLocation == null
                || SystemClock.elapsedRealtime() - lastLocationAt > LOCATION_FRESH_MS) {
            return;
        }
        deadZones.learn(lastLocation.getLatitude(), lastLocation.getLongitude());
        Prefs.setDeadZones(this, deadZones.serialize());
    }

    private void registerNetworkCallback() {
        if (callbackRegistered) {
            return;
        }

        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                NetworkCapabilities capabilities = connectivityManager.getNetworkCapabilities(network);
                handleCapabilities(capabilities);
            }

            @Override
            public void onCapabilitiesChanged(
                    @NonNull Network network,
                    @NonNull NetworkCapabilities capabilities
            ) {
                handleCapabilities(capabilities);
            }

            @Override
            public void onLost(@NonNull Network network) {
                Network active = connectivityManager != null ? connectivityManager.getActiveNetwork() : null;
                if (active != null) {
                    NetworkCapabilities capabilities = connectivityManager.getNetworkCapabilities(active);
                    handleCapabilities(capabilities);
                } else {
                    updateValidated(false);
                }
            }
        };

        try {
            connectivityManager.registerDefaultNetworkCallback(networkCallback);
            callbackRegistered = true;
        } catch (RuntimeException ignored) {
            setState("Active", "Network callback unavailable");
        }

        Network active = connectivityManager.getActiveNetwork();
        handleCapabilities(active == null ? null : connectivityManager.getNetworkCapabilities(active));
    }

    private void handleCapabilities(@Nullable NetworkCapabilities capabilities) {
        boolean isValidated = capabilities != null
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        updateValidated(isValidated);
    }

    private void updateValidated(boolean nextValidated) {
        handler.post(() -> {
            if (networkStateInitialized && validated == nextValidated) {
                return;
            }
            networkStateInitialized = true;
            validated = nextValidated;
            Prefs.setNetworkValidated(this, nextValidated);
            handler.removeCallbacks(confirmLoss);
            handler.removeCallbacks(confirmRestore);
            if (nextValidated) {
                handler.removeCallbacks(leaveStaleCallRunnable);
            }

            // Awtomatikong i-update agad ang PocketLock overlay at UI
            AppBroadcasts.send(this, AppBroadcasts.ACTION_STATE_CHANGED);

            if (nextValidated) {
                if (outageArmed) {
                    setState("Restoring", "Checking connection stability");
                    handler.postDelayed(confirmRestore, fastRestore ? FAST_RESTORE_MS : RESTORE_STABILITY_MS);
                } else {
                    setState("Active", "Connection protected");
                    Notifier.updateForeground(
                            this,
                            getString(R.string.notification_active_title),
                            getString(R.string.notification_active_body)
                    );
                }
            } else {
                Network activeNet = connectivityManager != null ? connectivityManager.getActiveNetwork() : null;
                if (activeNet == null) {
                    // Walang kahit anong network (walang data at walang wifi), i-declare agad
                    confirmLoss.run();
                } else {
                    handler.postDelayed(confirmLoss, LOSS_DEBOUNCE_MS);
                }
            }
        });
    }

    private void setState(String status, String event) {
        Prefs.setStatus(this, status);
        Prefs.setLastEvent(this, event);
        AppBroadcasts.send(this, AppBroadcasts.ACTION_STATE_CHANGED);
    }

    private void stopRideMode() {
        handler.removeCallbacks(leaveStaleCallRunnable);
        stopLocationTracking();
        Prefs.setRideActive(this, false);
        Prefs.setPocketLocked(this, false);
        Prefs.setStatus(this, "Idle");
        Prefs.setLastEvent(this, "Class Mode stopped");
        handler.removeCallbacksAndMessages(null);

        if (callbackRegistered && networkCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (RuntimeException ignored) {
                // Already unregistered by the system.
            }
            callbackRegistered = false;
        }

        AppBroadcasts.send(this, AppBroadcasts.ACTION_OVERLAY_SYNC);
        AppBroadcasts.send(this, AppBroadcasts.ACTION_STATE_CHANGED);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        stopLocationTracking();
        if (callbackRegistered && networkCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (RuntimeException ignored) {
                // No-op.
            }
        }
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

