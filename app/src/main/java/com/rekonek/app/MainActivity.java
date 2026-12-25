package com.rekonek.app;

import android.Manifest;
import android.accounts.AccountManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.rekonek.app.core.AppBroadcasts;
import com.rekonek.app.core.MeetingLink;
import com.rekonek.app.data.Prefs;
import com.rekonek.app.databinding.ActivityMainBinding;
import com.rekonek.app.service.ConnectionMonitorService;
import com.rekonek.app.service.ReKonekAccessibilityService;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends AppCompatActivity {
    private static final int NOTIFICATION_PERMISSION_REQUEST = 110;
    private static final String STATE_PENDING_START_URL = "pending_start_url";
    private static final Pattern SHARED_MEET_URL = Pattern.compile(
            "https?://meet\\.google\\.com/[a-zA-Z0-9_-]+(?:\\?[^\\s]+)?",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern SHARED_MEET_CODE = Pattern.compile(
            "\\b[a-zA-Z]{3}-[a-zA-Z]{4}-[a-zA-Z]{3}\\b"
    );

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ActivityMainBinding binding;
    private boolean receiverRegistered;
    private String pendingStartUrl;

    private final Runnable uiTicker = new Runnable() {
        @Override
        public void run() {
            refreshUi();
            handler.postDelayed(this, 1_000L);
        }
    };

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshUi();
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        if (savedInstanceState != null) {
            pendingStartUrl = savedInstanceState.getString(STATE_PENDING_START_URL);
        }

        String initialCode = Prefs.meetingCode(this);
        if (initialCode.isEmpty()) {
            String extracted = MeetingLink.extractCode(Prefs.meetingUrl(this));
            initialCode = extracted != null ? extracted : Prefs.meetingUrl(this);
        }
        binding.meetingInput.setText(initialCode);

        binding.meetingInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                String text = s == null ? "" : s.toString().trim();
                Prefs.setMeetingCode(MainActivity.this, text);
                String normalized = MeetingLink.normalize(text);
                if (normalized != null) {
                    Prefs.setMeetingUrl(MainActivity.this, normalized);
                    String cleanCode = MeetingLink.extractCode(text);
                    if (cleanCode != null) {
                        Prefs.setMeetingCode(MainActivity.this, cleanCode);
                    }
                }
            }
        });
        String initialAccount = Prefs.preferredAccount(this);
        binding.accountInput.setText(initialAccount);

        binding.accountInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                String email = s == null ? "" : s.toString().trim();
                Prefs.setPreferredAccount(MainActivity.this, email);
            }
        });

        binding.chooseAccountButton.setOnClickListener(view -> chooseAccount());

        if (initialAccount.isEmpty()) {
            handler.postDelayed(this::chooseAccount, 400L);
        }

        binding.pocketSwitch.setChecked(Prefs.isPocketEnabled(this));
        binding.ocrSwitch.setChecked(Prefs.isOcrEnabled(this));
        readSharedMeeting(getIntent());

        binding.accessibilityButton.setOnClickListener(view -> showAccessibilityDisclosure());
        binding.batteryButton.setOnClickListener(view -> showBatteryHelp());
        binding.startButton.setOnClickListener(view -> {
            if (Prefs.isRideActive(this)) {
                stopRideMode();
            } else {
                startRideMode();
            }
        });
        binding.lockNowButton.setOnClickListener(view -> {
            Prefs.setPocketLocked(this, true);
            AppBroadcasts.send(this, AppBroadcasts.ACTION_LOCK_NOW);
            Snackbar.make(binding.getRoot(), R.string.pocket_lock_armed, Snackbar.LENGTH_SHORT).show();
            refreshUi();
        });
        binding.pocketSwitch.setOnCheckedChangeListener((button, checked) -> {
            Prefs.setPocketEnabled(this, checked);
            if (checked && Prefs.isRideActive(this)) {
                Prefs.setPocketLocked(this, true);
            }
            AppBroadcasts.send(this, AppBroadcasts.ACTION_OVERLAY_SYNC);
            refreshUi();
        });
        binding.ocrSwitch.setOnCheckedChangeListener((button, checked) ->
                Prefs.setOcrEnabled(this, checked));

        refreshUi();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readSharedMeeting(intent);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_PENDING_START_URL, pendingStartUrl);
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(AppBroadcasts.ACTION_STATE_CHANGED);
        ContextCompat.registerReceiver(
                this,
                stateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
        );
        receiverRegistered = true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(uiTicker);
        handler.post(uiTicker);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(uiTicker);
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (receiverRegistered) {
            unregisterReceiver(stateReceiver);
            receiverRegistered = false;
        }
        super.onStop();
    }

    private void startRideMode() {
        String input = textOf(binding.meetingInput).trim();
        String normalized = MeetingLink.normalize(input);
        if (normalized == null) {
            binding.meetingInputLayout.setError(getString(R.string.invalid_meeting_link));
            binding.meetingInput.requestFocus();
            return;
        }
        binding.meetingInputLayout.setError(null);

        String cleanCode = MeetingLink.extractCode(input);
        if (cleanCode != null && !input.equals(cleanCode)) {
            binding.meetingInput.setText(cleanCode);
            binding.meetingInput.setSelection(cleanCode.length());
        }
        Prefs.setMeetingCode(this, cleanCode != null ? cleanCode : input);

        if (!isAccessibilityEnabled()) {
            Snackbar.make(
                    binding.getRoot(),
                    R.string.enable_accessibility_first,
                    Snackbar.LENGTH_LONG
            ).show();
            showAccessibilityDisclosure();
            return;
        }

        if (!notificationPermissionReady()) {
            pendingStartUrl = normalized;
            return;
        }
        activateRideMode(normalized);
    }

    private void activateRideMode(String normalized) {
        Prefs.setMeetingUrl(this, normalized);
        Prefs.setPocketEnabled(this, binding.pocketSwitch.isChecked());
        Prefs.setOcrEnabled(this, binding.ocrSwitch.isChecked());
        Prefs.setPocketLocked(this, false);
        Prefs.setRideActive(this, true);
        Prefs.setStatus(this, "Starting");
        Prefs.setLastEvent(this, "Preparing meeting");

        Intent serviceIntent = new Intent(this, ConnectionMonitorService.class);
        serviceIntent.setAction(ConnectionMonitorService.ACTION_START);
        ContextCompat.startForegroundService(this, serviceIntent);
        AppBroadcasts.send(this, AppBroadcasts.ACTION_OVERLAY_SYNC);
        handler.postDelayed(() -> AppBroadcasts.sendRejoin(this, true), 800L);

        Snackbar.make(binding.getRoot(), R.string.starting_class_mode, Snackbar.LENGTH_SHORT).show();
        refreshUi();
    }

    private void stopRideMode() {
        Prefs.setRideActive(this, false);
        Prefs.setPocketLocked(this, false);
        Intent stopIntent = new Intent(this, ConnectionMonitorService.class);
        stopIntent.setAction(ConnectionMonitorService.ACTION_STOP);
        startService(stopIntent);
        AppBroadcasts.send(this, AppBroadcasts.ACTION_OVERLAY_SYNC);
        Snackbar.make(binding.getRoot(), R.string.class_mode_stopped, Snackbar.LENGTH_SHORT).show();
        refreshUi();
    }

    private void showAccessibilityDisclosure() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.disclosure_title)
                .setMessage(R.string.disclosure_body)
                .setNegativeButton(R.string.not_now, null)
                .setPositiveButton(R.string.open_settings, (dialog, which) -> {
                    Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                    startActivity(intent);
                })
                .show();
    }

    private void showBatteryHelp() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.battery_dialog_title)
                .setMessage(R.string.battery_dialog_body)
                .setNegativeButton(R.string.not_now, null)
                .setPositiveButton(R.string.app_settings, (dialog, which) -> {
                    Intent intent = new Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + getPackageName())
                    );
                    startActivity(intent);
                })
                .show();
    }

    private boolean notificationPermissionReady() {
        java.util.List<String> missing = new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        // Location: para matutunan ang mga lugar na walang signal (hal. bundok)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
                && !getSharedPreferences("rekonek_perm", MODE_PRIVATE)
                .getBoolean("location_asked", false)) {
            missing.add(Manifest.permission.ACCESS_FINE_LOCATION);
            missing.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            getSharedPreferences("rekonek_perm", MODE_PRIVATE)
                    .edit().putBoolean("location_asked", true).apply();
        }
        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]), NOTIFICATION_PERMISSION_REQUEST);
            return false;
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            @NonNull String[] permissions,
            @NonNull int[] grantResults
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == NOTIFICATION_PERMISSION_REQUEST && pendingStartUrl != null) {
            String meetingUrl = pendingStartUrl;
            pendingStartUrl = null;
            activateRideMode(meetingUrl);
        }
    }

    private boolean isAccessibilityEnabled() {
        String enabledServices = Settings.Secure.getString(
                getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        );
        if (TextUtils.isEmpty(enabledServices)) {
            return false;
        }

        ComponentName expected = new ComponentName(this, ReKonekAccessibilityService.class);
        TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
        splitter.setString(enabledServices);
        while (splitter.hasNext()) {
            ComponentName enabled = ComponentName.unflattenFromString(splitter.next());
            if (expected.equals(enabled)) {
                return true;
            }
        }
        return false;
    }

    private boolean isBatteryUnrestricted() {
        PowerManager powerManager = getSystemService(PowerManager.class);
        return powerManager != null && powerManager.isIgnoringBatteryOptimizations(getPackageName());
    }

    private boolean hasValidatedInternet() {
        ConnectivityManager manager = getSystemService(ConnectivityManager.class);
        Network active = manager.getActiveNetwork();
        NetworkCapabilities capabilities = active == null ? null : manager.getNetworkCapabilities(active);
        return capabilities != null
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private void refreshUi() {
        if (binding == null) {
            return;
        }

        boolean active = Prefs.isRideActive(this);
        boolean connected = hasValidatedInternet();
        boolean accessibilityReady = isAccessibilityEnabled();
        boolean batteryReady = isBatteryUnrestricted();
        String status = Prefs.status(this);

        binding.networkDot.setBackgroundResource(
                connected ? R.drawable.bg_dot_online : R.drawable.bg_dot_offline
        );
        binding.networkStatus.setText(connected
                ? R.string.internet_connected
                : R.string.internet_offline);
        binding.lastEvent.setText(active ? Prefs.lastEvent(this) : "Live");

        binding.accessibilityStatus.setText(accessibilityReady
                ? R.string.accessibility_ready
                : R.string.accessibility_needed);
        binding.accessibilityStatus.setTextColor(ContextCompat.getColor(
                this,
                accessibilityReady ? R.color.rk_teal : R.color.rk_warning
        ));
        binding.accessibilityButton.setText(accessibilityReady ? "OPEN" : getString(R.string.accessibility_action));

        binding.batteryStatus.setText(batteryReady
                ? R.string.battery_ready
                : R.string.battery_needed);
        binding.batteryStatus.setTextColor(ContextCompat.getColor(
                this,
                batteryReady ? R.color.rk_teal : R.color.rk_warning
        ));

        if (active) {
            if ("Signal lost".equals(status)) {
                binding.modePill.setText(R.string.status_waiting);
            } else if ("Rejoining".equals(status) || "Opening".equals(status)
                    || "Restoring".equals(status)) {
                binding.modePill.setText(R.string.status_rejoining);
            } else {
                binding.modePill.setText(R.string.status_active);
            }
            binding.heroTitle.setText(R.string.hero_active_title);
            binding.heroBody.setText(R.string.hero_active_body);
            binding.startButton.setText(R.string.stop_ride_mode);
            binding.startButton.setIconResource(R.drawable.ic_stop);
            binding.startButton.setBackgroundTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(this, R.color.rk_error)
            ));
        } else {
            binding.modePill.setText(R.string.status_ready);
            binding.heroTitle.setText(R.string.hero_ready_title);
            binding.heroBody.setText(R.string.hero_ready_body);
            binding.startButton.setText(R.string.start_ride_mode);
            binding.startButton.setIconResource(R.drawable.ic_play);
            binding.startButton.setBackgroundTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(this, R.color.rk_primary)
            ));
        }

        boolean showLockNow = active
                && Prefs.isPocketEnabled(this)
                && !Prefs.isPocketLocked(this);
        binding.lockNowButton.setVisibility(showLockNow ? View.VISIBLE : View.GONE);
        binding.meetingInputLayout.setEnabled(!active);
        binding.accountInputLayout.setEnabled(!active);
        binding.chooseAccountButton.setEnabled(!active);
    }

    private static final int REQUEST_CHOOSE_ACCOUNT = 112;

    private void chooseAccount() {
        try {
            Intent intent = AccountManager.newChooseAccountIntent(
                    null,
                    null,
                    new String[]{"com.google"},
                    null,
                    null,
                    null,
                    null
            );
            startActivityForResult(intent, REQUEST_CHOOSE_ACCOUNT);
        } catch (Exception ignored) {
            Snackbar.make(binding.getRoot(), R.string.account_label, Snackbar.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_CHOOSE_ACCOUNT && resultCode == RESULT_OK && data != null) {
            String accountName = data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
            if (accountName != null && !accountName.trim().isEmpty()) {
                Prefs.setPreferredAccount(this, accountName.trim());
                binding.accountInput.setText(accountName.trim());
                Snackbar.make(binding.getRoot(), "Account: " + accountName.trim(), Snackbar.LENGTH_SHORT).show();
            }
        }
    }

    private String textOf(android.widget.TextView view) {
        return view.getText() == null ? "" : view.getText().toString();
    }

    private void readSharedMeeting(@Nullable Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) {
            return;
        }
        CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (shared == null) {
            return;
        }

        String value = shared.toString();
        Matcher urlMatcher = SHARED_MEET_URL.matcher(value);
        if (urlMatcher.find()) {
            String code = MeetingLink.extractCode(urlMatcher.group());
            binding.meetingInput.setText(code != null ? code : urlMatcher.group());
            return;
        }
        Matcher codeMatcher = SHARED_MEET_CODE.matcher(value);
        if (codeMatcher.find()) {
            binding.meetingInput.setText(codeMatcher.group().toLowerCase(java.util.Locale.US));
        }
    }
}

