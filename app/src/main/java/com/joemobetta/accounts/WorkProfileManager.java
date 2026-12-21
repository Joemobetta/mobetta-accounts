package com.joemobetta.accounts;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.CrossProfileApps;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Small helpers around the Work profile. The app only uses public Android APIs. */
public final class WorkProfileManager {
    public static final String PREFS = "mobetta_accounts";
    public static final String KEY_OWNED = "work_profile_owned";
    public static final String KEY_PENDING_PROVISION = "provisioning_pending";

    private WorkProfileManager() {
    }

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static DevicePolicyManager dpm(Context context) {
        return (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
    }

    public static ComponentName admin(Context context) {
        return new ComponentName(context.getApplicationContext(), MobettaAdminReceiver.class);
    }

    public static boolean supportsWorkProfile(Context context) {
        return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_MANAGED_USERS);
    }

    @SuppressWarnings("deprecation")
    public static List<UserHandle> profiles(Context context) {
        UserManager userManager = (UserManager) context.getSystemService(Context.USER_SERVICE);
        if (userManager == null) {
            return new ArrayList<>();
        }
        return userManager.getUserProfiles();
    }

    public static boolean hasOtherProfile(Context context) {
        UserHandle me = Process.myUserHandle();
        for (UserHandle handle : profiles(context)) {
            if (!me.equals(handle)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Finds the Work profile that this app can reach. On Android 9+ this uses the
     * public cross-profile list, which only includes profiles that have this app.
     */
    public static UserHandle findWorkUser(Context context) {
        UserHandle me = Process.myUserHandle();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            CrossProfileApps crossProfileApps = context.getSystemService(CrossProfileApps.class);
            if (crossProfileApps != null) {
                for (UserHandle handle : crossProfileApps.getTargetUserProfiles()) {
                    if (!me.equals(handle)) {
                        return handle;
                    }
                }
            }
            return null;
        }
        for (UserHandle handle : profiles(context)) {
            if (!me.equals(handle)) {
                return handle;
            }
        }
        return null;
    }

    public static boolean isWorkReady(Context context) {
        return prefs(context).getBoolean(KEY_OWNED, false) && findWorkUser(context) != null;
    }

    public static boolean isWorkOwner(Context context) {
        DevicePolicyManager dpm = dpm(context);
        return dpm != null
                && dpm.isProfileOwnerApp(context.getPackageName())
                && dpm.isManagedProfile(admin(context));
    }

    public static boolean canProvision(Context context) {
        if (!supportsWorkProfile(context)) {
            return false;
        }
        DevicePolicyManager dpm = dpm(context);
        if (dpm == null) {
            return false;
        }
        try {
            return dpm.isProvisioningAllowed(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * The user that holds the Work apps. In the personal profile this is the
     * Work profile. In the Work profile itself it is the current user.
     */
    private static UserHandle workAppsUser(Context context) {
        if (isWorkOwner(context)) {
            return Process.myUserHandle();
        }
        return findWorkUser(context);
    }

    /** Launchable activities for a package inside the Work profile. */
    public static List<LauncherActivityInfo> workActivities(Context context, String packageName) {
        List<LauncherActivityInfo> empty = new ArrayList<>();
        UserHandle work = workAppsUser(context);
        if (work == null) {
            return empty;
        }
        LauncherApps launcherApps = (LauncherApps) context.getSystemService(Context.LAUNCHER_APPS_SERVICE);
        if (launcherApps == null) {
            return empty;
        }
        try {
            return launcherApps.getActivityList(packageName, work);
        } catch (RuntimeException e) {
            return empty;
        }
    }

    /** Packages that have at least one launcher activity in the Work profile. */
    public static Set<String> workLaunchablePackages(Context context) {
        Set<String> packages = new HashSet<>();
        UserHandle work = workAppsUser(context);
        if (work == null) {
            return packages;
        }
        LauncherApps launcherApps = (LauncherApps) context.getSystemService(Context.LAUNCHER_APPS_SERVICE);
        if (launcherApps == null) {
            return packages;
        }
        try {
            for (LauncherActivityInfo info : launcherApps.getActivityList(null, work)) {
                packages.add(info.getComponentName().getPackageName());
            }
        } catch (RuntimeException e) {
            // The Work profile may be turning off or being removed.
        }
        return packages;
    }
}
