package com.joemobetta.accounts;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.util.Log;
import android.widget.Toast;

/** Gets the result of a Work-profile install or uninstall from PackageInstaller. */
public final class InstallResultReceiver extends BroadcastReceiver {
    public static final String ACTION_INSTALL_RESULT = "com.joemobetta.accounts.action.INSTALL_RESULT";
    public static final String ACTION_INSTALL_STATUS = "com.joemobetta.accounts.action.INSTALL_STATUS";
    public static final String EXTRA_PACKAGE = "com.joemobetta.accounts.extra.PACKAGE";
    public static final String EXTRA_MODE = "com.joemobetta.accounts.extra.MODE";
    public static final String EXTRA_UI_STATUS = "com.joemobetta.accounts.extra.UI_STATUS";
    public static final String EXTRA_UI_MESSAGE = "com.joemobetta.accounts.extra.UI_MESSAGE";

    public static final int UI_PENDING = 0;
    public static final int UI_SUCCESS = 1;
    public static final int UI_FAILURE = 2;

    private static final String TAG = "MobettaInstall";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_INSTALL_RESULT.equals(intent.getAction())) {
            return;
        }

        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String packageName = intent.getStringExtra(EXTRA_PACKAGE);
        String mode = intent.getStringExtra(EXTRA_MODE);
        if (mode == null) {
            mode = ApkTransferServer.MODE_INSTALL;
        }
        boolean removing = ApkTransferServer.MODE_UNINSTALL.equals(mode);

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirmIntent = getConfirmIntent(intent);
            if (confirmIntent == null) {
                String message = "Android did not open the confirmation screen. Try again.";
                sendStatus(context, UI_FAILURE, packageName, mode, message);
                Toast.makeText(context, message, Toast.LENGTH_LONG).show();
                return;
            }
            confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.startActivity(confirmIntent);
                sendStatus(context, UI_PENDING, packageName, mode, "");
            } catch (RuntimeException e) {
                Log.w(TAG, "Could not open install confirmation", e);
                String message = "Could not open the Android confirmation screen. Try again.";
                sendStatus(context, UI_FAILURE, packageName, mode, message);
                Toast.makeText(context, message, Toast.LENGTH_LONG).show();
            }
        } else if (status == PackageInstaller.STATUS_SUCCESS) {
            sendStatus(context, UI_SUCCESS, packageName, mode, "");
            Toast.makeText(context,
                    removing ? "Removed from Work profile." : "Added to Work profile.",
                    Toast.LENGTH_LONG).show();
        } else {
            String message = friendlyMessage(status, removing);
            sendStatus(context, UI_FAILURE, packageName, mode, message);
            Toast.makeText(context, message, Toast.LENGTH_LONG).show();
        }
    }

    @SuppressWarnings("deprecation")
    private static Intent getConfirmIntent(Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
        }
        return intent.getParcelableExtra(Intent.EXTRA_INTENT);
    }

    private static String friendlyMessage(int status, boolean removing) {
        if (removing) {
            if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                return "Removal was cancelled.";
            }
            if (status == PackageInstaller.STATUS_FAILURE_BLOCKED) {
                return "Android or the Work profile blocked the removal.";
            }
            return "Could not remove the app from Work.";
        }
        switch (status) {
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                return "Android or the Work profile blocked the install. In Work profile Settings, allow app installs for Mobetta Accounts, then try again.";
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                return "Install was cancelled.";
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                return "This app is already in Work with a different version. Remove it from Work first, then try again.";
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                return "There is not enough storage in the Work profile.";
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                return "This app cannot be installed in the Work profile.";
            default:
                return "Could not add the app to Work.";
        }
    }

    private static void sendStatus(Context context, int uiStatus, String packageName, String mode, String message) {
        Intent update = new Intent(ACTION_INSTALL_STATUS)
                .setPackage(context.getPackageName())
                .putExtra(EXTRA_UI_STATUS, uiStatus)
                .putExtra(EXTRA_UI_MESSAGE, message)
                .putExtra(EXTRA_PACKAGE, packageName)
                .putExtra(EXTRA_MODE, mode);
        context.sendBroadcast(update);
    }
}
