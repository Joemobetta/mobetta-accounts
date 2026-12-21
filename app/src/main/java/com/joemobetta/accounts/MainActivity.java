package com.joemobetta.accounts;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.CrossProfileApps;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The one main screen. In the personal profile it sets up the Work profile and
 * lists installed apps. In the Work profile it receives add/remove requests
 * from the personal copy.
 */
public final class MainActivity extends Activity {
    private static final String TAG = "MobettaMain";
    private static final int REQUEST_PROVISION = 1001;
    private static final long PENDING_TIMEOUT_MS = 2 * 60 * 1000L;
    private static final int BANNER_INFO = 0;
    private static final int BANNER_ERROR = 1;
    private static final int BANNER_SUCCESS = 2;

    private SharedPreferences prefs;
    private Handler mainHandler;
    private ExecutorService executor;
    private LauncherApps launcherApps;
    private boolean destroyed;

    // Personal-side views and state.
    private ListView listView;
    private AppListAdapter adapter;
    private TextView setupTitle;
    private TextView setupBody;
    private TextView banner;
    private TextView appsTitle;
    private TextView listStatus;
    private Button setupButton;
    private Button removeButton;
    private Button samsungHelpButton;
    private ProgressBar setupProgress;

    private UserHandle workUser;
    private boolean workReady;
    private int loadGeneration;
    private int provisionPollCount;

    private ApkTransferServer transferServer;
    private String pendingPackage;
    private String pendingMode;
    private String pendingLabel;

    private final Runnable pendingTimeout = new Runnable() {
        @Override
        public void run() {
            if (pendingPackage == null) {
                return;
            }
            String label = pendingLabel;
            boolean adding = ApkTransferServer.MODE_INSTALL.equals(pendingMode);
            Set<String> installed = WorkProfileManager.workLaunchablePackages(getApplicationContext());
            boolean done = adding ? installed.contains(pendingPackage) : !installed.contains(pendingPackage);
            clearPendingRequest();
            if (done) {
                showBanner(adding
                        ? label + " is now in your Work profile. Choose Work to open it."
                        : label + " was removed from your Work profile.", BANNER_SUCCESS);
            } else {
                showBanner("The Work request for " + label + " expired. Turn the app on or off again to retry.", BANNER_ERROR);
            }
            if (adapter != null) {
                adapter.notifyDataSetChanged();
            }
        }
    };

    private final LauncherApps.Callback launcherCallback = new LauncherApps.Callback() {
        @Override
        public void onPackageRemoved(String packageName, UserHandle user) {
            onWorkPackagesChanged();
        }

        @Override
        public void onPackageAdded(String packageName, UserHandle user) {
            onWorkPackagesChanged();
        }

        @Override
        public void onPackageChanged(String packageName, UserHandle user) {
            onWorkPackagesChanged();
        }

        @Override
        public void onPackagesAvailable(String[] packageNames, UserHandle user, boolean replacing) {
            onWorkPackagesChanged();
        }

        @Override
        public void onPackagesUnavailable(String[] packageNames, UserHandle user, boolean replacing) {
            onWorkPackagesChanged();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = WorkProfileManager.prefs(this);
        mainHandler = new Handler(Looper.getMainLooper());
        executor = Executors.newSingleThreadExecutor();

        // User 0 is the personal profile. Any other user id is the Work side.
        if (!isPersonalUser()) {
            setupWorkSide();
            return;
        }

        launcherApps = (LauncherApps) getSystemService(Context.LAUNCHER_APPS_SERVICE);
        setContentView(R.layout.activity_main);

        listView = findViewById(R.id.appList);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setSelector(new ColorDrawable(Color.TRANSPARENT));

        View header = getLayoutInflater().inflate(R.layout.header_main, listView, false);
        setupTitle = header.findViewById(R.id.setupTitle);
        setupBody = header.findViewById(R.id.setupBody);
        banner = header.findViewById(R.id.banner);
        appsTitle = header.findViewById(R.id.appsTitle);
        listStatus = header.findViewById(R.id.listStatus);
        setupButton = header.findViewById(R.id.setupButton);
        removeButton = header.findViewById(R.id.removeButton);
        samsungHelpButton = header.findViewById(R.id.samsungHelpButton);
        setupProgress = header.findViewById(R.id.setupProgress);
        listView.addHeaderView(header, null, false);

        adapter = new AppListAdapter(this, new AppListAdapter.Listener() {
            @Override
            public void onToggle(AppEntry app, boolean addToWork) {
                adapter.notifyDataSetChanged();
                beginWorkRequest(app, addToWork ? ApkTransferServer.MODE_INSTALL : ApkTransferServer.MODE_UNINSTALL);
            }

            @Override
            public void onOpenPersonal(AppEntry app) {
                openPersonal(app);
            }

            @Override
            public void onOpenWork(AppEntry app) {
                openWork(app);
            }
        });
        listView.setAdapter(adapter);

        setupButton.setOnClickListener(v -> startProvisioning());
        removeButton.setOnClickListener(v -> showRemoveDialog());
        samsungHelpButton.setOnClickListener(v -> showSamsungHelpDialog());
        samsungHelpButton.setVisibility(isSamsung() ? View.VISIBLE : View.GONE);

        refreshState();
    }

    /** Work-profile side: find a pending request from the personal copy. */
    private void setupWorkSide() {
        setContentView(R.layout.activity_work_home);
        TextView message = findViewById(R.id.workHomeMessage);
        ProgressBar progress = findViewById(R.id.workHomeProgress);

        if (!WorkProfileManager.isWorkOwner(this)) {
            progress.setVisibility(View.GONE);
            message.setText("This is the Work copy of Mobetta Accounts, but it is not the Work profile owner. Open Mobetta Accounts from your personal profile to set it up.");
            return;
        }

        message.setText("Mobetta Accounts is ready in Work. Open Mobetta Accounts from your personal profile and turn on the apps you want to add.");
        executor.execute(() -> {
            ApkTransferClient.Pending request = ApkTransferClient.probePending(getApplicationContext());
            mainHandler.post(() -> {
                if (destroyed) {
                    return;
                }
                progress.setVisibility(View.GONE);
                if (request != null) {
                    startActivity(WorkInstallActivity.createIntent(
                            this, request.port, request.mode, request.packageName, request.label));
                    finish();
                } else {
                    message.setText("Mobetta Accounts is ready in Work.\n\nOpen Mobetta Accounts from your personal profile and turn on the apps you want to add. This screen is only used to finish an add or remove request.");
                }
            });
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (isPersonalUser() && launcherApps != null) {
            try {
                launcherApps.registerCallback(launcherCallback, mainHandler);
            } catch (RuntimeException e) {
                Log.w(TAG, "Could not watch Work profile package changes", e);
            }
        }
    }

    @Override
    protected void onStop() {
        if (isPersonalUser() && launcherApps != null) {
            try {
                launcherApps.unregisterCallback(launcherCallback);
            } catch (RuntimeException ignored) {
            }
        }
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!isPersonalUser() || listView == null) {
            return;
        }
        refreshState();
        if (workReady) {
            loadApps();
        } else if (prefs.getBoolean(WorkProfileManager.KEY_PENDING_PROVISION, false)) {
            scheduleProvisionPoll();
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        mainHandler.removeCallbacksAndMessages(null);
        clearPendingRequest();
        if (executor != null) {
            executor.shutdownNow();
        }
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PROVISION) {
            return;
        }
        provisionPollCount = 0;
        // Check first. Some phones create the profile but still return a
        // cancelled result, so a ready profile counts as success.
        refreshState();
        if (workReady) {
            showBanner("Work profile is ready. Turn on an app below to add it to Work.", BANNER_SUCCESS);
            loadApps();
            return;
        }
        if (resultCode == RESULT_OK) {
            scheduleProvisionPoll();
            return;
        }
        prefs.edit().putBoolean(WorkProfileManager.KEY_PENDING_PROVISION, false).apply();
        refreshState();
        if (isSamsung()) {
            showBanner("Work profile setup did not finish. Tap Samsung phone? Setup help below, then try again.", BANNER_ERROR);
        } else {
            showBanner("Work profile setup was cancelled. No changes were made.", BANNER_ERROR);
        }
    }

    private boolean isSamsung() {
        return "samsung".equalsIgnoreCase(Build.MANUFACTURER);
    }

    private boolean isWorkSide() {
        if (WorkProfileManager.isWorkOwner(this)) {
            return true;
        }
        // Android 11+ can tell any app whether its current user is a managed profile.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            UserManager userManager = getSystemService(UserManager.class);
            return userManager != null && userManager.isManagedProfile();
        }
        return false;
    }

    private boolean isPersonalUser() {
        return !isWorkSide();
    }

    private void refreshState() {
        UserHandle found = WorkProfileManager.findWorkUser(this);
        boolean hasWorkUser = found != null;
        boolean owned = prefs.getBoolean(WorkProfileManager.KEY_OWNED, false);
        boolean pendingProvision = prefs.getBoolean(WorkProfileManager.KEY_PENDING_PROVISION, false);

        if (!hasWorkUser && owned) {
            // The Work profile was removed in Settings.
            owned = false;
            prefs.edit().putBoolean(WorkProfileManager.KEY_OWNED, false).apply();
        }
        if (pendingProvision && hasWorkUser) {
            // Android finished creating the profile. It may become reachable a
            // moment before onActivityResult, so this also covers that case.
            owned = true;
            pendingProvision = false;
            prefs.edit()
                    .putBoolean(WorkProfileManager.KEY_OWNED, true)
                    .putBoolean(WorkProfileManager.KEY_PENDING_PROVISION, false)
                    .apply();
        }

        workUser = hasWorkUser ? found : null;
        workReady = owned && hasWorkUser;
        renderSetupCard(pendingProvision);

        if (!workReady) {
            appsTitle.setVisibility(View.GONE);
            listStatus.setVisibility(View.GONE);
            adapter.setItems(Collections.emptyList(), Collections.emptySet());
            return;
        }

        appsTitle.setVisibility(View.VISIBLE);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            listStatus.setVisibility(View.VISIBLE);
            listStatus.setText("Android 9 or newer is needed to add apps from this screen. Open Play Store inside Work and install the app there.");
            adapter.setItems(Collections.emptyList(), Collections.emptySet());
        }
    }

    private void renderSetupCard(boolean pendingProvision) {
        setupProgress.setVisibility(View.GONE);
        setupButton.setVisibility(View.GONE);
        removeButton.setVisibility(View.GONE);

        if (workReady) {
            setupTitle.setText("Work profile is ready");
            setupBody.setText("Turn on an app below to add it to Work. Then choose Personal or Work to open it.");
            removeButton.setText(R.string.remove_work_profile);
            removeButton.setVisibility(View.VISIBLE);
            return;
        }

        if (pendingProvision) {
            setupTitle.setText("Setting up Work profile...");
            setupBody.setText("Finish the Android setup screens, then come back here.");
            setupProgress.setVisibility(View.VISIBLE);
            return;
        }

        if (!WorkProfileManager.supportsWorkProfile(this)) {
            setupTitle.setText("Work profile not supported");
            setupBody.setText("This phone does not support a Work profile, so apps cannot be cloned here.");
            return;
        }

        if (WorkProfileManager.hasOtherProfile(this)) {
            setupTitle.setText("Work profile not available");
            setupBody.setText("This phone already has a Work profile, or another manager is using it. Android allows only one Work profile. If it is not Mobetta Accounts, remove the old Work profile in Settings, then come back and set it up here.");
            removeButton.setText("How to remove the old Work profile");
            removeButton.setVisibility(View.VISIBLE);
            return;
        }

        if (!WorkProfileManager.canProvision(this)) {
            setupTitle.setText("Work profile not available");
            setupBody.setText("This phone cannot set up a Work profile right now. A setting, another manager, or your device maker may block it.");
            return;
        }

        setupTitle.setText("Set up your Work profile");
        setupBody.setText("Android makes a separate Work space. Apps you add there get their own data and their own login. Your personal apps and data stay private.");
        setupButton.setText("Set up Work profile");
        setupButton.setVisibility(View.VISIBLE);
    }

    private void startProvisioning() {
        if (!WorkProfileManager.canProvision(this)) {
            refreshState();
            return;
        }
        prefs.edit().putBoolean(WorkProfileManager.KEY_PENDING_PROVISION, true).apply();
        provisionPollCount = 0;

        Intent intent = new Intent(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE);
        intent.addCategory(Intent.CATEGORY_DEFAULT);
        // Android reads this extra as a ComponentName object. A flattened
        // string is read as null, which makes setup fail and can crash the
        // Samsung Work Setup app.
        ComponentName admin = WorkProfileManager.admin(this);
        intent.putExtra(DevicePolicyManager.EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME, admin);
        intent.putExtra(DevicePolicyManager.EXTRA_PROVISIONING_DEVICE_ADMIN_PACKAGE_NAME, getPackageName());
        intent.putExtra(DevicePolicyManager.EXTRA_PROVISIONING_SKIP_ENCRYPTION, true);

        if (intent.resolveActivity(getPackageManager()) == null) {
            prefs.edit().putBoolean(WorkProfileManager.KEY_PENDING_PROVISION, false).apply();
            refreshState();
            showBanner("Android's Work profile setup screen was not found on this phone.", BANNER_ERROR);
            return;
        }

        try {
            startActivityForResult(intent, REQUEST_PROVISION);
            refreshState();
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not start Work profile provisioning", e);
            prefs.edit().putBoolean(WorkProfileManager.KEY_PENDING_PROVISION, false).apply();
            refreshState();
            showBanner("Could not open the Android Work profile setup. Try again.", BANNER_ERROR);
        }
    }

    private void scheduleProvisionPoll() {
        if (destroyed || workReady) {
            return;
        }
        if (!prefs.getBoolean(WorkProfileManager.KEY_PENDING_PROVISION, false)) {
            return;
        }
        if (provisionPollCount >= 40) {
            prefs.edit().putBoolean(WorkProfileManager.KEY_PENDING_PROVISION, false).apply();
            refreshState();
            showBanner("Work profile setup did not finish. Try again.", BANNER_ERROR);
            return;
        }
        provisionPollCount++;
        mainHandler.postDelayed(() -> {
            if (destroyed || workReady) {
                return;
            }
            refreshState();
            if (workReady) {
                showBanner("Work profile is ready. Turn on an app below to add it to Work.", BANNER_SUCCESS);
                loadApps();
            } else if (prefs.getBoolean(WorkProfileManager.KEY_PENDING_PROVISION, false)) {
                scheduleProvisionPoll();
            }
        }, 750);
    }

    private void loadApps() {
        if (!workReady || workUser == null) {
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return;
        }
        final int generation = ++loadGeneration;
        if (adapter.getCount() == 0) {
            listStatus.setVisibility(View.VISIBLE);
            listStatus.setText("Loading your apps...");
        }
        executor.execute(() -> {
            final List<AppEntry> loaded = readInstalledApps();
            final Set<String> workPackages = WorkProfileManager.workLaunchablePackages(getApplicationContext());
            mainHandler.post(() -> {
                if (destroyed || generation != loadGeneration) {
                    return;
                }
                adapter.setItems(loaded, workPackages);
                listStatus.setVisibility(View.VISIBLE);
                if (loaded.isEmpty()) {
                    listStatus.setText("No apps with a launch icon were found.");
                } else {
                    listStatus.setText(loaded.size() + (loaded.size() == 1 ? " app" : " apps")
                            + " found. Turn on an app to add it to Work.");
                }
                finishPendingIfDone(workPackages);
            });
        });
    }

    private List<AppEntry> readInstalledApps() {
        Intent launcherIntent = new Intent(Intent.ACTION_MAIN);
        launcherIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = getPackageManager().queryIntentActivities(launcherIntent, 0);
        Map<String, AppEntry> byPackage = new HashMap<>();
        for (ResolveInfo resolveInfo : resolved) {
            ActivityInfo activityInfo = resolveInfo.activityInfo;
            if (activityInfo == null || activityInfo.applicationInfo == null) {
                continue;
            }
            String packageName = activityInfo.packageName;
            if (packageName == null || getPackageName().equals(packageName) || byPackage.containsKey(packageName)) {
                continue;
            }
            ApplicationInfo appInfo = activityInfo.applicationInfo;
            if (!appInfo.enabled || !activityInfo.enabled) {
                continue;
            }
            CharSequence rawLabel = resolveInfo.loadLabel(getPackageManager());
            String label = rawLabel == null ? packageName : rawLabel.toString().trim();
            if (label.isEmpty()) {
                label = packageName;
            }
            Drawable icon = resolveInfo.loadIcon(getPackageManager());
            byPackage.put(packageName, new AppEntry(packageName, label, icon));
        }
        List<AppEntry> result = new ArrayList<>(byPackage.values());
        Collections.sort(result, (left, right) -> left.label.compareToIgnoreCase(right.label));
        return result;
    }

    private void onWorkPackagesChanged() {
        if (destroyed) {
            return;
        }
        mainHandler.post(() -> {
            if (!destroyed && workReady) {
                loadApps();
            }
        });
    }

    private void beginWorkRequest(AppEntry app, String mode) {
        if (!workReady || workUser == null) {
            showBanner("Set up the Work profile first.", BANNER_ERROR);
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            showBanner("Android 9 or newer is needed to add apps from this screen. Open Play Store inside Work and install the app there.", BANNER_ERROR);
            return;
        }

        clearPendingRequest();
        try {
            ApkTransferServer server = new ApkTransferServer(this, mode, app.packageName, app.label);
            server.start();
            transferServer = server;
            pendingPackage = app.packageName;
            pendingMode = mode;
            pendingLabel = app.label;
        } catch (Exception e) {
            Log.w(TAG, "Could not start local transfer", e);
            clearPendingRequest();
            showBanner("Could not start the Work request. Try again.", BANNER_ERROR);
            adapter.notifyDataSetChanged();
            return;
        }

        adapter.notifyDataSetChanged();
        if (ApkTransferServer.MODE_INSTALL.equals(mode)) {
            showBanner("Finish adding " + app.label + " in the Work profile. Then come back here.", BANNER_INFO);
        } else {
            showBanner("Finish removing " + app.label + " in the Work profile. Then come back here.", BANNER_INFO);
        }
        mainHandler.postDelayed(pendingTimeout, PENDING_TIMEOUT_MS);

        CrossProfileApps crossProfileApps = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? getSystemService(CrossProfileApps.class) : null;
        if (crossProfileApps == null) {
            clearPendingRequest();
            showBanner("Could not open the Work side of the app. Try again.", BANNER_ERROR);
            adapter.notifyDataSetChanged();
            return;
        }
        try {
            // Launch our own main activity in the Work profile. It checks the
            // local transfer for this pending request and opens the installer.
            crossProfileApps.startMainActivity(new ComponentName(this, MainActivity.class), workUser);
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not switch to Work side", e);
            clearPendingRequest();
            showBanner("Could not open the Work side of the app. Try again.", BANNER_ERROR);
            adapter.notifyDataSetChanged();
        }
    }

    private void finishPendingIfDone(Set<String> workPackages) {
        if (pendingPackage == null) {
            return;
        }
        boolean adding = ApkTransferServer.MODE_INSTALL.equals(pendingMode);
        boolean done = adding ? workPackages.contains(pendingPackage) : !workPackages.contains(pendingPackage);
        if (!done) {
            return;
        }
        String label = pendingLabel;
        clearPendingRequest();
        showBanner(adding
                ? label + " is now in your Work profile. Choose Work to open it."
                : label + " was removed from your Work profile.", BANNER_SUCCESS);
    }

    private void clearPendingRequest() {
        mainHandler.removeCallbacks(pendingTimeout);
        if (transferServer != null) {
            transferServer.stop();
            transferServer = null;
        }
        pendingPackage = null;
        pendingMode = null;
        pendingLabel = null;
    }

    private void openPersonal(AppEntry app) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(app.packageName);
        if (launch == null) {
            showBanner("Could not open " + app.label + " on the personal side.", BANNER_ERROR);
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(launch);
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not open personal app", e);
            showBanner("Could not open " + app.label + " on the personal side.", BANNER_ERROR);
        }
    }

    private void openWork(AppEntry app) {
        if (!workReady || workUser == null) {
            return;
        }
        List<LauncherActivityInfo> activities = WorkProfileManager.workActivities(this, app.packageName);
        if (activities.isEmpty()) {
            showBanner(app.label + " is not in the Work profile yet.", BANNER_ERROR);
            loadApps();
            return;
        }
        ComponentName target = activities.get(0).getComponentName();

        // CrossProfileApps.startMainActivity only launches this app's own
        // activities. LauncherApps can start another app's launcher activity in
        // the Work profile because both profiles are in the same profile group.
        if (launcherApps != null) {
            try {
                launcherApps.startMainActivity(target, workUser, null, null);
                return;
            } catch (RuntimeException e) {
                Log.w(TAG, "LauncherApps could not open Work app", e);
            }
        }
        showBanner("Could not open " + app.label + " in Work. Open your app drawer and tap the Work copy.", BANNER_ERROR);
    }

    private void showSamsungHelpDialog() {
        String message = "If setup stops on a Samsung phone, try these steps:\n\n"
                + "1. Restart the phone. Then open Mobetta Accounts and tap Set up Work profile again.\n\n"
                + "2. Make sure the phone has no Work profile from an employer or another app. Go to Settings > Accounts and backup > Manage accounts > Work profile > Remove.\n\n"
                + "3. Secure Folder and Dual Messenger can conflict with Work profile setup on some models. If setup still fails, use one of them for apps they support:\n"
                + "  - Dual Messenger: Settings > Advanced features > Dual Messenger. Works for some chat apps.\n"
                + "  - Secure Folder: Settings > Security and privacy > More security settings > Secure Folder. You can add apps inside it.\n\n"
                + "4. Carrier, Knox, or company limits may block a Work profile. Contact your carrier or phone admin if these steps do not help.";
        new AlertDialog.Builder(this)
                .setTitle("Samsung setup help")
                .setMessage(message)
                .setPositiveButton("Dual Messenger help", (dialog, which) -> openBrowser("https://www.samsung.com/us/support/answer/ANS10001650"))
                .setNeutralButton("Secure Folder help", (dialog, which) -> openBrowser("https://www.samsung.com/us/support/answer/ANS10001401"))
                .setNegativeButton("Close", null)
                .show();
    }

    private void openBrowser(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (RuntimeException e) {
            showBanner("Could not open the browser. Search Samsung support for Dual Messenger or Secure Folder.", BANNER_ERROR);
        }
    }

    private void showRemoveDialog() {
        new AlertDialog.Builder(this)
                .setTitle("Remove Work profile")
                .setMessage("1. Open your phone's Settings.\n2. Tap Accounts (or Passwords and accounts) or Work profile.\n3. Tap Work profile, then Remove work profile.\n\nThis deletes all apps and data in the Work profile, including second accounts. Your personal apps and data are not affected.")
                .setPositiveButton("Open Settings", (dialog, which) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_SETTINGS));
                    } catch (RuntimeException ignored) {
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showBanner(String message, int kind) {
        if (banner == null) {
            return;
        }
        banner.setText(message);
        if (kind == BANNER_ERROR) {
            banner.setBackgroundResource(R.drawable.bg_banner_error);
            banner.setTextColor(getColor(R.color.red));
        } else if (kind == BANNER_SUCCESS) {
            banner.setBackgroundResource(R.drawable.bg_banner_success);
            banner.setTextColor(getColor(R.color.green));
        } else {
            banner.setBackgroundResource(R.drawable.bg_banner_info);
            banner.setTextColor(getColor(R.color.primary_dark));
        }
        banner.setVisibility(View.VISIBLE);
    }
}
