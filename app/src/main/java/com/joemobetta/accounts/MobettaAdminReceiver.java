package com.joemobetta.accounts;

import android.app.admin.DeviceAdminReceiver;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Becomes the profile owner of the Work profile created by this app. */
public final class MobettaAdminReceiver extends DeviceAdminReceiver {
    private static final String TAG = "MobettaAdmin";

    @Override
    public void onProfileProvisioningComplete(Context context, Intent intent) {
        super.onProfileProvisioningComplete(context, intent);

        DevicePolicyManager dpm = WorkProfileManager.dpm(context);
        ComponentName admin = WorkProfileManager.admin(context);
        if (dpm == null) {
            return;
        }
        try {
            if (dpm.isProfileOwnerApp(context.getPackageName())) {
                try {
                    dpm.setProfileName(admin, "Mobetta Work");
                } catch (RuntimeException e) {
                    Log.w(TAG, "Could not set the Work profile name", e);
                }
                try {
                    dpm.setProfileEnabled(admin);
                } catch (RuntimeException e) {
                    // Some phones enable the profile themselves.
                    Log.w(TAG, "Could not enable the Work profile", e);
                }
                WorkProfileManager.prefs(context).edit()
                        .putBoolean(WorkProfileManager.KEY_OWNED, true)
                        .putBoolean(WorkProfileManager.KEY_PENDING_PROVISION, false)
                        .apply();
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not finish Work profile setup", e);
        }
    }
}
