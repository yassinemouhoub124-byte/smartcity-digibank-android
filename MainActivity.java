package com.example.smartcitydigibank;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.pm.PackageManager;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.text.InputType;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

public final class MainActivity extends AppCompatActivity {
    private static final String ALERTS = "city-alerts";
    private static final int DEVICE_AUTH = BiometricManager.Authenticators.BIOMETRIC_STRONG
            | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
    private final DateTimeFormatter date = DateTimeFormatter.ofPattern("dd MMM, HH:mm")
            .withZone(ZoneId.systemDefault());
    private final AuditAdapter auditAdapter = new AuditAdapter();
    private JournalObserver journalObserver;
    private CityViewModel model;
    private CityViewModel.Screen latest;
    private Consumer<CityCommand.Fix> afterLocation;
    private CancellationSignal locationRequest;
    private boolean authenticating;
    private boolean alertedPayment;
    private boolean alertedMeter;
    private int tab;

    private final ActivityResultLauncher<String[]> requestLocation = registerForActivityResult(
            new ActivityResultContracts.RequestMultiplePermissions(), grants -> {
                Consumer<CityCommand.Fix> next = afterLocation;
                afterLocation = null;
                if (next == null) return;
                if (hasLocation()) readLocation(next);
                else {
                    render(latest);
                    message(R.string.location_permission_required);
                }
            });
    private final ActivityResultLauncher<String> requestNotifications = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (latest != null) render(latest);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        tab = savedInstanceState == null ? 0 : savedInstanceState.getInt("tab", 0);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_main);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        Spinner currency = findViewById(R.id.currency);
        currency.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                CryptoWalletAdapter.values()));
        RecyclerView feed = findViewById(R.id.audit_feed);
        feed.setLayoutManager(new LinearLayoutManager(this));
        feed.setNestedScrollingEnabled(false);
        feed.setAdapter(auditAdapter);
        model = new ViewModelProvider(this).get(CityViewModel.class);

        button(R.id.resident_tab).setOnClickListener(view -> showTab(0));
        button(R.id.emergency_tab).setOnClickListener(view -> showTab(1));
        button(R.id.monitor_tab).setOnClickListener(view -> showTab(2));
        button(R.id.account_button).setOnClickListener(view -> {
            if (latest.data.role.isEmpty()) signInDialog();
            else model.signOut();
        });
        button(R.id.pay_button).setOnClickListener(view -> model.pay("CHARGER",
                (CryptoWalletAdapter) currency.getSelectedItem()));
        button(R.id.transit_button).setOnClickListener(view -> model.pay("TRANSIT",
                (CryptoWalletAdapter) currency.getSelectedItem()));
        button(R.id.unlock_button).setOnClickListener(view ->
                withLocation(fix -> model.dispatch(CityCommand.UNLOCK_CHARGER, fix)));
        button(R.id.sync_button).setOnClickListener(view -> {
            if (hasPending("UNLOCK_CHARGER")) withLocation(model::sync);
            else model.sync(null);
        });
        button(R.id.override_button).setOnClickListener(view -> authenticate(CityCommand.EMERGENCY_OVERRIDE));
        button(R.id.light_button).setOnClickListener(view -> authenticate(CityCommand.TOGGLE_STREETLIGHT));
        button(R.id.refresh_button).setOnClickListener(view -> model.refresh());
        button(R.id.notification_button).setOnClickListener(view -> {
            if (Build.VERSION.SDK_INT >= 33) requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS);
        });
        createAlertChannel();
        model.screen().observe(this, this::render);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        outState.putInt("tab", tab);
        super.onSaveInstanceState(outState);
    }

    private Button button(int id) { return findViewById(id); }

    private void text(int id, CharSequence value) {
        ((TextView) findViewById(id)).setText(value);
    }

    private void message(int id) { text(R.id.message, getString(id)); }

    private boolean hasPending(String kind) {
        return latest != null && latest.data.pending.stream().anyMatch(row -> row.kind.equals(kind));
    }

    private void showTab(int selected) {
        tab = selected;
        findViewById(R.id.resident_panel).setVisibility(tab == 0 ? View.VISIBLE : View.GONE);
        findViewById(R.id.emergency_panel).setVisibility(tab == 1 ? View.VISIBLE : View.GONE);
        findViewById(R.id.monitor_panel).setVisibility(tab == 2 ? View.VISIBLE : View.GONE);
        button(R.id.resident_tab).setEnabled(tab != 0);
        button(R.id.emergency_tab).setEnabled(tab != 1);
        button(R.id.monitor_tab).setEnabled(tab != 2);
    }

    private void render(CityViewModel.Screen display) {
        latest = display;
        CityRepository.Snapshot data = display.data;
        LocalDb.Account account = data.account;
        boolean resident = "RESIDENT".equals(data.role);
        boolean responder = "RESPONDER".equals(data.role);
        boolean idle = !display.busy && locationRequest == null && !authenticating && afterLocation == null;
        boolean signedIn = resident || responder;
        boolean pendingUnlock = hasPending("UNLOCK_CHARGER");
        boolean pendingPayment = hasPending("CHARGER");
        boolean paid = "PAID".equals(account.charger);
        boolean unlocked = "UNLOCKED".equals(account.charger);
        boolean validPass = account.passUntil > System.currentTimeMillis();

        button(R.id.account_button).setText(signedIn ? R.string.sign_out : R.string.sign_in);
        button(R.id.account_button).setEnabled(idle);
        text(R.id.account_role, getString(responder ? R.string.responder_session
                : resident ? R.string.resident_session : R.string.signed_out));
        text(R.id.message, display.message);
        text(R.id.charger_status, getString(pendingUnlock ? R.string.queued_unlock
                : pendingPayment ? R.string.queued_payment
                : unlocked ? R.string.charger_unlocked
                : paid ? R.string.charger_paid : R.string.charger_awaiting_payment));
        button(R.id.pay_button).setEnabled(idle && resident && !paid && !pendingPayment);
        button(R.id.unlock_button).setEnabled(idle && resident && paid && !pendingUnlock);
        button(R.id.transit_button).setEnabled(idle && resident && !validPass && !hasPending("TRANSIT"));
        button(R.id.sync_button).setEnabled(idle && resident && !data.pending.isEmpty());
        button(R.id.override_button).setEnabled(idle && responder);
        button(R.id.light_button).setEnabled(idle && responder);
        button(R.id.refresh_button).setEnabled(idle && signedIn);
        ((Spinner) findViewById(R.id.currency)).setEnabled(idle && resident);
        button(R.id.notification_button).setVisibility(Build.VERSION.SDK_INT >= 33 &&
                !notificationsAllowed() ? View.VISIBLE : View.GONE);

        text(R.id.transit_status, validPass ? getString(R.string.pass_valid,
                date.format(Instant.ofEpochMilli(account.passUntil))) : getString(R.string.pass_none));
        text(R.id.meter_status, getString("THROTTLE_WARNING".equals(account.meter)
                ? R.string.meter_warning : R.string.meter_unknown));
        text(R.id.queue_status, getResources().getQuantityString(R.plurals.pending_count,
                data.pending.size(), data.pending.size()));
        text(R.id.gate_status, getString("GATE_OPEN".equals(account.gate) ? R.string.gate_open : R.string.gate_ready));
        text(R.id.streetlight_status, getString(R.string.streetlight_value, account.light));
        text(R.id.connection, getString(!signedIn ? R.string.sign_in_to_monitor
                : data.live ? R.string.connection_live : R.string.connection_offline));
        text(R.id.round_trip, data.latency < 0 ? getString(R.string.metric_empty)
                : getString(R.string.metric_millis, data.latency));
        text(R.id.p95, data.p95 < 0 ? getString(R.string.metric_empty)
                : getString(R.string.metric_millis, data.p95));
        text(R.id.grid_status, account.gridReadAt == 0 ? getString(R.string.grid_unknown)
                : getString(data.live ? R.string.grid_live : R.string.grid_cached, account.grid,
                date.format(Instant.ofEpochMilli(account.gridReadAt))));
        int alerts = 0;
        String latestAlert = null;
        for (LocalDb.Audit row : data.audit) {
            int reason;
            switch (row.outcome) {
                case "REPLAY": reason = R.string.replay_blocked; break;
                case "BAD_SIGNATURE": reason = R.string.integrity_blocked; break;
                case "TLS_REJECTED": reason = R.string.connection_blocked; break;
                case "ROLE_DENIED": reason = R.string.role_blocked; break;
                case "INVALID_COMMAND": reason = R.string.invalid_command; break;
                default: continue;
            }
            alerts++;
            if (latestAlert == null) latestAlert = getString(reason);
        }
        String summary = getResources().getQuantityString(R.plurals.security_alerts, alerts, alerts);
        text(R.id.alert_count, latestAlert == null ? summary : summary + "\n" + latestAlert);
        auditAdapter.display(data.audit);
        showTab(tab);
        if (paid && !alertedPayment && notifyCity(1, R.string.payment_notification)) alertedPayment = true;
        if (!paid) alertedPayment = false;
        if ("THROTTLE_WARNING".equals(account.meter) && !alertedMeter &&
                notifyCity(2, R.string.meter_warning)) alertedMeter = true;
        if (!signedIn) alertedMeter = false;
    }

    private static final String LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK";

    private final ActivityResultLauncher<String> requestLocalNetwork = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    signInDialog();
                } else {
                    new androidx.appcompat.app.AlertDialog.Builder(this)
                            .setMessage("Allow local network access to connect to CityController.")
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                }
            });

    private void signInDialog() {
        if (android.os.Build.VERSION.SDK_INT >= 37
                && checkSelfPermission(LOCAL_NETWORK_PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestLocalNetwork.launch(LOCAL_NETWORK_PERMISSION);
            return;
        }
        int spacing = (int) (24 * getResources().getDisplayMetrics().density);
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(spacing, 0, spacing, 0);
        Spinner user = new Spinner(this);
        String[] profiles = {"resident", "responder"};
        user.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, profiles));
        EditText code = new EditText(this);
        code.setHint(R.string.demo_code);
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        fields.addView(user);
        fields.addView(code);
        new MaterialAlertDialogBuilder(this).setTitle(R.string.demo_sign_in)
                .setView(fields).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.sign_in, (dialog, which) ->
                        model.signIn((String) user.getSelectedItem(), code.getText().toString()))
                .show();
    }

    private boolean hasLocation() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void withLocation(Consumer<CityCommand.Fix> action) {
        if (locationRequest != null || afterLocation != null) return;
        if (hasLocation()) readLocation(action);
        else {
            afterLocation = action;
            render(latest);
            requestLocation.launch(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION});
        }
    }

    @SuppressLint("MissingPermission")
    private void readLocation(Consumer<CityCommand.Fix> next) {
        LocationManager manager = getSystemService(LocationManager.class);
        if (!hasLocation() || !manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            render(latest);
            message(R.string.location_permission_required);
            return;
        }
        Location cached = manager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
        CityCommand.Fix fix = cached == null ? null : new CityCommand.Fix(cached);
        if (fix != null && fix.nearSite(System.currentTimeMillis())) {
            next.accept(fix);
            return;
        }
        locationRequest = new CancellationSignal();
        render(latest);
        message(R.string.checking_location);
        manager.getCurrentLocation(LocationManager.GPS_PROVIDER, locationRequest, getMainExecutor(), location -> {
            locationRequest = null;
            render(latest);
            if (location != null) next.accept(new CityCommand.Fix(location));
            else message(R.string.location_unavailable);
        });
    }

    private void authenticate(CityCommand command) {
        BiometricManager manager = getSystemService(BiometricManager.class);
        if (manager.canAuthenticate(DEVICE_AUTH) != BiometricManager.BIOMETRIC_SUCCESS) {
            message(R.string.credential_required);
            return;
        }
        authenticating = true;
        render(latest);
        new BiometricPrompt.Builder(this).setTitle(getString(R.string.responder_auth_title))
                .setSubtitle(getString(R.string.responder_auth_subtitle)).setAllowedAuthenticators(DEVICE_AUTH)
                .build().authenticate(new CancellationSignal(), getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                        authenticating = false;
                        withLocation(fix -> model.dispatch(command, fix));
                    }

                    @Override
                    public void onAuthenticationError(int error, CharSequence detail) {
                        authenticating = false;
                        render(latest);
                        message(R.string.credential_cancelled);
                    }
                });
    }

    private void createAlertChannel() {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(ALERTS, getString(R.string.city_alerts), NotificationManager.IMPORTANCE_DEFAULT));
    }

    private boolean notificationsAllowed() {
        return Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("MissingPermission")
    private boolean notifyCity(int id, int body) {
        if (!notificationsAllowed()) return false;
        getSystemService(NotificationManager.class).notify(id, new NotificationCompat.Builder(this, ALERTS)
                .setSmallIcon(android.R.drawable.stat_notify_more).setContentTitle(getString(R.string.app_name))
                .setContentText(getString(body)).setAutoCancel(true).build());
        return true;
    }

    @Override
    protected void onStart() {
        super.onStart();
        journalObserver = new JournalObserver(getDatabasePath("digibank.db"), findViewById(R.id.storage_status));
        journalObserver.startWatching();
    }

    @Override
    protected void onStop() {
        journalObserver.close();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (locationRequest != null) locationRequest.cancel();
        super.onDestroy();
    }
}
