package com.joemobetta.accounts;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.PendingIntent;
import android.app.admin.DevicePolicyManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runs inside the Work profile. It completes one add or remove request that
 * was started from the personal copy of the app.
 */
public final class WorkInstallActivity extends Activity {
    private static final String EXTRA_PORT = "com.joemobetta.accounts.extra.PORT";
    private static final String EXTRA_PACKAGE = "com.joemobetta.accounts.extra.TARGET_PACKAGE";
    private static final String EXTRA_MODE = "com.joemobetta.accounts.extra.TARGET_MODE";
    private static final String EXTRA_LABEL = "com.joemobetta.accounts.extra.TARGET_LABEL";

    private TextView titleView;
    private TextView statusView;
    private ProgressBar progressBar;
    private Button doneButton;
    private Button settingsButton;

    private int port;
    private String packageName;
    private String mode;
    private String label;

    private ExecutorService executor;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean operationStarted;
    private boolean firstResume = true;
    private boolean receiverRegistered;

    public static Intent createIntent(Context context, int port, String mode, String packageName, String label) {
        return new Intent(context, WorkInstallActivity.class)
                .putExtra(EXTRA_PORT, port)
                .putExtra(EXTRA_MODE, mode)
                .putExtra(EXTRA_PACKAGE, packageName)
                .putExtra(EXTRA_LABEL, label);
    }

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !InstallResultReceiver.ACTION_INSTALL_STATUS.equals(intent.getAction())) {
                return;
            }
            int status = intent.getIntExtra(InstallResultReceiver.EXTRA_UI_STATUS, InstallResultReceiver.UI_FAILURE);
            String message = intent.getStringExtra(InstallResultReceiver.EXTRA_UI_MESSAGE);
            if (status == InstallResultReceiver.UI_PENDING) {
                statusView.setText("Confirm the change on the next screen.");
            } else if (status == InstallResultReceiver.UI_SUCCESS) {
                showSuccess();
            } else {
                showError(message == null || message.isEmpty() ? "Could not finish the change." : message);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_work_install);

        titleView = findViewById(R.id.installTitle);
        statusView = findViewById(R.id.installStatus);
        progressBar = findViewById(R.id.installProgress);
        doneButton = findViewById(R.id.installButton);
        settingsButton = findViewById(R.id.installSettingsButton);
        executor = Executors.newSingleThreadExecutor();
        registerStatusReceiver();

        port = getIntent().getIntExtra(EXTRA_PORT, -1);
        packageName = getIntent().getStringExtra(EXTRA_PACKAGE);
        mode = getIntent().getStringExtra(EXTRA_MODE);
        label = getIntent().getStringExtra(EXTRA_LABEL);
        if (label == null || label.isEmpty()) {
            label = packageName;
        }
        if (mode == null) {
            mode = ApkTransferServer.MODE_INSTALL;
        }

        doneButton.setOnClickListener(v -> finish());
        settingsButton.setOnClickListener(v -> openInstallSettings());
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        if (packageName == null || packageName.isEmpty()) {
            showError("This request is missing an app name. Go back and try again.");
            return;
        }
        if (!WorkProfileManager.isWorkOwner(this)) {
            showError("Mobetta Accounts is not the Work profile owner on this phone. Set up the Work profile again from the personal app.");
            return;
        }

        if (ApkTransferServer.MODE_UNINSTALL.equals(mode)) {
            titleView.setText("Removing " + label);
            beginUninstall();
        } else {
            titleView.setText("Adding " + label);
            beginInstall();
        }
    }

    /**
     * Registered for the whole activity lifetime so install results are not
     * missed while Android's confirmation screen is in front.
     */
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerStatusReceiver() {
        IntentFilter filter = new IntentFilter(InstallResultReceiver.ACTION_INSTALL_STATUS);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(statusReceiver, filter);
        }
        receiverRegistered = true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (firstResume) {
            firstResume = false;
            return;
        }
        if (!operationStarted) {
            return;
        }
        // The user may have just come back from the Android confirmation screen.
        if (ApkTransferServer.MODE_INSTALL.equals(mode)) {
            if (!WorkProfileManager.workActivities(this, packageName).isEmpty()) {
                showSuccess();
            }
        } else if (WorkProfileManager.workActivities(this, packageName).isEmpty()) {
            showSuccess();
        }
    }

    @Override
    protected void onDestroy() {
        if (receiverRegistered) {
            try {
                unregisterReceiver(statusReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            receiverRegistered = false;
        }
        mainHandler.removeCallbacksAndMessages(null);
        if (executor != null) {
            executor.shutdownNow();
        }
        super.onDestroy();
    }

    private void beginInstall() {
        operationStarted = true;
        statusView.setText("Preparing the app for Work...");
        executor.execute(() -> {
            // If the personal and Work profiles are affiliated, Android can install
            // the existing package directly. Personal phones are usually not
            // affiliated, so this normally falls through to the local file copy.
            boolean installedDirectly = false;
            try {
                DevicePolicyManager dpm = WorkProfileManager.dpm(this);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && dpm != null && dpm.isAffiliatedUser()) {
                    installedDirectly = dpm.installExistingPackage(WorkProfileManager.admin(this), packageName);
                }
            } catch (RuntimeException e) {
                installedDirectly = false;
            }
            if (installedDirectly) {
                mainHandler.post(this::showSuccess);
                return;
            }

            try {
                ApkTransferClient.installFromPersonal(this, port, packageName,
                        message -> mainHandler.post(() -> {
                            if (!isFinishing() && !isDestroyed()) {
                                statusView.setText(message);
                            }
                        }));
                mainHandler.post(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        statusView.setText("Waiting for Android to finish. Confirm the install if Android asks.");
                    }
                });
            } catch (Exception e) {
                final String message = installErrorMessage(e);
                mainHandler.post(() -> showError(message));
            }
        });
    }

    private void beginUninstall() {
        operationStarted = true;
        statusView.setText("Starting the removal...");
        executor.execute(() -> {
            try {
                PackageInstaller installer = getPackageManager().getPackageInstaller();
                Intent resultIntent = new Intent(this, InstallResultReceiver.class)
                        .setAction(InstallResultReceiver.ACTION_INSTALL_RESULT)
                        .putExtra(InstallResultReceiver.EXTRA_PACKAGE, packageName)
                        .putExtra(InstallResultReceiver.EXTRA_MODE, ApkTransferServer.MODE_UNINSTALL);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    flags |= PendingIntent.FLAG_MUTABLE;
                }
                PendingIntent resultPendingIntent =
                        PendingIntent.getBroadcast(this, 2002, resultIntent, flags);
                installer.uninstall(packageName, resultPendingIntent.getIntentSender());
                mainHandler.post(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        statusView.setText("Confirm the removal if Android asks.");
                    }
                });
            } catch (RuntimeException e) {
                mainHandler.post(() -> showError("Could not remove this app from Work. Some system apps cannot be removed."));
            }
        });
    }

    private String installErrorMessage(Exception e) {
        if (e instanceof SecurityException) {
            return "The Work profile blocked the install. In Work profile Settings, allow app installs for Mobetta Accounts, then try again.";
        }
        if (e instanceof IOException) {
            String transferMessage = e.getMessage();
            if (transferMessage != null && transferMessage.startsWith("The app files could not be read")) {
                return transferMessage;
            }
            return "Could not copy the app from your personal profile. Go back to Mobetta Accounts and try again.";
        }
        return "Could not add the app to Work. Go back to Mobetta Accounts and try again.";
    }

    private void showSuccess() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        operationStarted = false;
        progressBar.setVisibility(View.GONE);
        if (ApkTransferServer.MODE_UNINSTALL.equals(mode)) {
            titleView.setText("Removed from Work");
            statusView.setText(label + " was removed from the Work profile.");
        } else {
            titleView.setText("Added to Work");
            statusView.setText(label + " is now in your Work profile. Open it from Mobetta Accounts, sign in with your second account, and you are ready.");
        }
        doneButton.setText(R.string.done);
        doneButton.setVisibility(View.VISIBLE);
        settingsButton.setVisibility(View.GONE);
    }

    private void showError(String message) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        operationStarted = false;
        progressBar.setVisibility(View.GONE);
        titleView.setText("Could not finish");
        statusView.setText(message);
        doneButton.setText("Close");
        doneButton.setVisibility(View.VISIBLE);

        boolean blocked = !ApkTransferServer.MODE_UNINSTALL.equals(mode)
                && message != null
                && message.toLowerCase(Locale.US).contains("blocked");
        settingsButton.setVisibility(blocked ? View.VISIBLE : View.GONE);
    }

    /** Opens the Work copy's "Install unknown apps" screen so the user can allow installs. */
    private void openInstallSettings() {
        Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + getPackageName()));
        try {
            startActivity(intent);
            return;
        } catch (RuntimeException ignored) {
        }
        Intent details = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName()));
        try {
            startActivity(details);
        } catch (RuntimeException e) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (RuntimeException ignored) {
            }
        }
    }
}
