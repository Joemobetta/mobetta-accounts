package com.joemobetta.accounts;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.entity.pm.InstallResult;
import top.niunaijun.blackbox.core.system.user.BUserInfo;
import top.niunaijun.blackbox.utils.AbiUtils;

/**
 * Host UI for the in-app virtual container. Each clone is a separate engine user
 * with its own data folder. Several clones of the same app are allowed.
 *
 * A copy is saved as PENDING first, then checked against the engine. It becomes
 * READY only when the engine has it installed for its user, its APK file exists
 * and its start activity is registered. A copy that is not ready stays in the
 * list with the step where it stopped and a Retry button.
 */
public class MainActivity extends Activity {

    private static final int MODE_CLONES = 0;
    private static final int MODE_INSTALLED = 1;
    private static final String PREFS = "clones";
    private static final String KEY_LAST_ERROR = "last_launch_error";
    private static final String KEY_CONSENT = "consent_ok";
    private static final String KEY_STORE = "clone_store";
    private static final String TAG = "MobettaClone";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private final List<AppRow> installedRows = new ArrayList<>();
    private final List<CloneRow> cloneRows = new ArrayList<>();
    /** Keys "package|userId" with a copy job running now. Main thread only. */
    private final Set<String> busyKeys = new HashSet<>();

    private ListView listView;
    private TextView emptyView;
    private ProgressBar progressBar;
    private TextView tabClones;
    private TextView tabInstalled;
    private InstalledAdapter installedAdapter;
    private CloneAdapter cloneAdapter;

    private int mode = MODE_CLONES;
    private boolean loading = false;
    private boolean loadedOnce = false;

    private SharedPreferences prefs;
    private CloneStore store;

    private static class AppRow {
        String label;
        String packageName;
        boolean hasSplits;
        Drawable icon;
        int cloneCount;
    }

    private static class CloneRow {
        String label;
        String packageName;
        int userId;
        Drawable icon;
        int state;
        int step;
    }

    /** Progress of one copy job. The step is read on the main thread on failure. */
    private static class CloneJob {
        final String packageName;
        final int userId;
        final String label;
        final boolean retry;
        volatile int step = CloneStore.STEP_QUEUED;

        CloneJob(String packageName, int userId, String label, boolean retry) {
            this.packageName = packageName;
            this.userId = userId;
            this.label = label;
            this.retry = retry;
        }
    }

    /** Result of the background engine scan. */
    private static class EngineScan {
        boolean ready;
        int[] userIds = new int[0];
        /** Key "package|userId" for every engine install found. */
        Set<String> installed = new HashSet<>();
        /** Key "package|userId" -> true when the engine can open that copy. */
        Map<String, Boolean> readyMap = new HashMap<>();
        Map<String, String> labels = new HashMap<>();
        Map<String, ApplicationInfo> appInfos = new HashMap<>();
    }

    private static String key(String packageName, int userId) {
        return packageName + "|" + userId;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        store = CloneStore.decode(prefs.getString(KEY_STORE, ""));

        listView = findViewById(R.id.listView);
        emptyView = findViewById(R.id.emptyView);
        progressBar = findViewById(R.id.progressBar);
        tabClones = findViewById(R.id.tabClones);
        tabInstalled = findViewById(R.id.tabInstalled);
        Button helpButton = findViewById(R.id.helpButton);

        installedAdapter = new InstalledAdapter();
        cloneAdapter = new CloneAdapter();

        tabClones.setOnClickListener(v -> setMode(MODE_CLONES));
        tabInstalled.setOnClickListener(v -> setMode(MODE_INSTALLED));
        helpButton.setOnClickListener(v -> showHelp());

        listView.setEmptyView(emptyView);
        setMode(MODE_CLONES);

        try {
            BlackBoxCore.get().addServiceAvailableCallback(() ->
                    mainHandler.post(() -> {
                        if (!isFinishing()) {
                            loadData();
                        }
                    }));
        } catch (Throwable ignored) {
        }

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            try {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            } catch (Throwable ignored) {
            }
        }

        emptyView.setText(R.string.loading);
        loadData();

        if (!prefs.getBoolean(KEY_CONSENT, false)) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.consent_title)
                    .setMessage(R.string.consent_text)
                    .setCancelable(false)
                    .setPositiveButton(R.string.consent_accept, (dialog, which) ->
                            prefs.edit().putBoolean(KEY_CONSENT, true).apply())
                    .show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (loadedOnce) {
            loadData();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private void setMode(int newMode) {
        mode = newMode;
        updateTabs();
        listView.setAdapter(mode == MODE_CLONES ? cloneAdapter : installedAdapter);
        refreshEmptyState();
    }

    private void updateTabs() {
        boolean clones = mode == MODE_CLONES;
        tabClones.setBackgroundResource(clones ? R.drawable.bg_tab_selected : R.drawable.bg_tab_unselected);
        tabInstalled.setBackgroundResource(clones ? R.drawable.bg_tab_unselected : R.drawable.bg_tab_selected);
        tabClones.setTextColor(getColor(clones ? R.color.primary : R.color.text_secondary));
        tabInstalled.setTextColor(getColor(clones ? R.color.text_secondary : R.color.primary));
    }

    private void refreshEmptyState() {
        boolean empty = (mode == MODE_CLONES) ? cloneRows.isEmpty() : installedRows.isEmpty();
        if (loading) {
            progressBar.setVisibility(View.VISIBLE);
            emptyView.setText("");
        } else {
            progressBar.setVisibility(View.GONE);
            if (empty) {
                emptyView.setText(mode == MODE_CLONES ? R.string.empty_clones : R.string.empty_installed);
                if (mode == MODE_INSTALLED && loadedOnce) {
                    emptyView.setText(R.string.empty_clones);
                }
            } else {
                emptyView.setText("");
            }
        }
    }

    private void saveStore() {
        prefs.edit().putString(KEY_STORE, store.encode()).apply();
    }

    private void loadData() {
        if (loading) {
            return;
        }
        loading = true;
        refreshEmptyState();
        executor.execute(() -> {
            EngineScan scan = scanEngine();
            PackageManager pm = getPackageManager();
            List<AppRow> newInstalled = new ArrayList<>();
            try {
                List<ApplicationInfo> apps = pm.getInstalledApplications(0);
                for (ApplicationInfo ai : apps) {
                    try {
                        if (ai.packageName.equals(getPackageName())) continue;
                        boolean system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                                && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                        if (system) continue;
                        if (pm.getLaunchIntentForPackage(ai.packageName) == null) continue;
                        if (ai.sourceDir == null || !AbiUtils.isSupport(new File(ai.sourceDir))) continue;
                        AppRow row = new AppRow();
                        row.packageName = ai.packageName;
                        row.hasSplits = ai.splitSourceDirs != null && ai.splitSourceDirs.length > 0;
                        row.label = labelFor(pm, ai, ai.packageName);
                        row.icon = iconFor(pm, ai);
                        newInstalled.add(row);
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
            Collections.sort(newInstalled, (a, b) -> a.label.compareToIgnoreCase(b.label));

            final EngineScan result = scan;
            mainHandler.post(() -> {
                if (isFinishing()) return;
                applyScan(result, newInstalled, pm);
            });
        });
    }

    private EngineScan scanEngine() {
        EngineScan scan = new EngineScan();
        try {
            scan.ready = BlackBoxCore.get().waitForServicesAvailable(5000);
        } catch (Throwable t) {
            scan.ready = false;
        }
        if (!scan.ready) return scan;

        Set<Integer> ids = new HashSet<>();
        ids.add(0);
        for (CloneStore.Entry e : store.snapshot()) ids.add(e.userId);
        try {
            List<BUserInfo> users = BlackBoxCore.get().getUsers();
            if (users != null) {
                for (BUserInfo u : users) {
                    if (u != null) ids.add(u.id);
                }
            }
        } catch (Throwable ignored) {
        }
        for (int userId : ids) {
            try {
                List<ApplicationInfo> apps = BlackBoxCore.get().getInstalledApplications(0, userId);
                if (apps == null) continue;
                for (ApplicationInfo ai : apps) {
                    if (ai == null || ai.packageName == null) continue;
                    String k = key(ai.packageName, userId);
                    scan.installed.add(k);
                    PackageManager pm = getPackageManager();
                    String label = labelFor(pm, ai, ai.packageName);
                    scan.labels.put(k, label);
                    scan.appInfos.put(k, ai);
                    scan.readyMap.put(k, isEngineCloneReady(ai, userId));
                }
            } catch (Throwable ignored) {
            }
        }
        scan.userIds = new int[ids.size()];
        int i = 0;
        for (int id : ids) scan.userIds[i++] = id;
        return scan;
    }

    /** True only when the engine has a registered start screen and a real APK file for this user. */
    private boolean isEngineCloneReady(ApplicationInfo ai, int userId) {
        try {
            if (ai == null || ai.packageName == null) return false;
            String dir = ai.sourceDir;
            if (dir == null || dir.isEmpty()) return false;
            File apk = new File(dir);
            if (!apk.isFile() || apk.length() == 0) return false;
            Intent launch = BlackBoxCore.getBPackageManager()
                    .getLaunchIntentForPackage(ai.packageName, userId);
            if (launch == null || launch.getComponent() == null) return false;
            ActivityInfo info = BlackBoxCore.getBPackageManager()
                    .getActivityInfo(launch.getComponent(), 0, userId);
            return info != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Runs on the main thread: sync the saved records with what the engine holds. */
    private void applyScan(EngineScan scan, List<AppRow> newInstalled, PackageManager pm) {
        loading = false;
        loadedOnce = true;

        if (scan.ready) {
            for (int id : scan.userIds) store.reserveUserId(id);
            for (CloneStore.Entry e : store.snapshot()) {
                String k = key(e.packageName, e.userId);
                if (busyKeys.contains(k)) continue;
                boolean installed = scan.installed.contains(k);
                boolean ready = installed && Boolean.TRUE.equals(scan.readyMap.get(k));
                if (ready) {
                    if (e.state != CloneStore.STATE_READY || e.step != CloneStore.STEP_DONE) {
                        store.updateState(e.packageName, e.userId,
                                CloneStore.STATE_READY, CloneStore.STEP_DONE);
                    }
                } else if (installed) {
                    // The engine lists the copy but cannot open it. Keep it and offer Retry.
                    int step = (e.step == CloneStore.STEP_NONE || e.step == CloneStore.STEP_DONE
                            || e.state == CloneStore.STATE_PENDING)
                            ? CloneStore.STEP_CHECK : e.step;
                    if (e.state != CloneStore.STATE_NEEDS_RETRY || e.step != step) {
                        store.updateState(e.packageName, e.userId,
                                CloneStore.STATE_NEEDS_RETRY, step);
                    }
                } else {
                    if (e.state == CloneStore.STATE_READY) {
                        // Drop ready records whose engine install is gone (for example after a manual clear).
                        store.removeClone(e.packageName, e.userId);
                    } else if (e.state != CloneStore.STATE_NEEDS_RETRY) {
                        // The copy stopped before the engine finished. Keep it so Retry works.
                        int step = (e.step == CloneStore.STEP_NONE || e.step == CloneStore.STEP_DONE)
                                ? CloneStore.STEP_COPY : e.step;
                        store.updateState(e.packageName, e.userId,
                                CloneStore.STATE_NEEDS_RETRY, step);
                    }
                }
            }
            // Restore engine installs that are not in the saved records yet
            // (old single clones at user 0, or a reinstall of the app).
            for (String k : scan.installed) {
                int split = k.lastIndexOf('|');
                if (split <= 0) continue;
                String pkg = k.substring(0, split);
                int userId;
                try {
                    userId = Integer.parseInt(k.substring(split + 1));
                } catch (NumberFormatException ignored) {
                    continue;
                }
                if (store.findByPackageAndUser(pkg, userId) != null) continue;
                String preferred = scan.labels.get(k);
                if (userId == 0) {
                    String legacy = prefs.getString("label_" + pkg, null);
                    if (legacy != null && !legacy.trim().isEmpty()) preferred = legacy;
                }
                boolean ready = Boolean.TRUE.equals(scan.readyMap.get(k));
                store.restoreClone(pkg, userId, preferred,
                        ready ? CloneStore.STATE_READY : CloneStore.STATE_NEEDS_RETRY,
                        ready ? CloneStore.STEP_DONE : CloneStore.STEP_COPY);
            }
            saveStore();
        }

        for (AppRow row : newInstalled) {
            row.cloneCount = store.countForPackage(row.packageName);
        }
        installedRows.clear();
        installedRows.addAll(newInstalled);
        installedAdapter.notifyDataSetChanged();

        rebuildCloneRows();
        refreshEmptyState();

        if (!scan.ready) {
            mainHandler.postDelayed(() -> {
                if (!isFinishing()) loadData();
            }, 1500);
        }
    }

    /** Rebuild the My Clones rows from the store, keeping the current scrolling list. */
    private void rebuildCloneRows() {
        PackageManager hostPm = getPackageManager();
        List<CloneRow> newClones = new ArrayList<>();
        for (CloneStore.Entry e : store.snapshot()) {
            CloneRow row = new CloneRow();
            row.packageName = e.packageName;
            row.userId = e.userId;
            row.label = e.name;
            row.state = e.state;
            row.step = e.step;
            ApplicationInfo ai = null;
            try {
                ai = hostPm.getApplicationInfo(e.packageName, 0);
            } catch (Throwable ignored) {
            }
            row.icon = ai != null ? iconFor(hostPm, ai) : defaultIcon(hostPm);
            newClones.add(row);
        }
        Collections.sort(newClones, (a, b) -> a.label.compareToIgnoreCase(b.label));
        cloneRows.clear();
        cloneRows.addAll(newClones);
        cloneAdapter.notifyDataSetChanged();
        refreshEmptyState();
    }

    private String labelFor(PackageManager pm, ApplicationInfo ai, String fallback) {
        try {
            CharSequence label = ai.loadLabel(pm);
            if (label != null && label.length() > 0) return label.toString();
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    private Drawable iconFor(PackageManager pm, ApplicationInfo ai) {
        try {
            Drawable icon = ai.loadIcon(pm);
            if (icon != null) return icon;
        } catch (Throwable ignored) {
        }
        return defaultIcon(pm);
    }

    private Drawable defaultIcon(PackageManager pm) {
        try {
            return pm.getDefaultActivityIcon();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void recordError(String kind, String packageName, int userId, String detail) {
        String line = kind + " " + packageName + " user=" + userId + ": " + detail;
        Log.w(TAG, line);
        prefs.edit().putString(KEY_LAST_ERROR, line).apply();
    }

    private static int stepTextRes(int step) {
        switch (step) {
            case CloneStore.STEP_QUEUED:
                return R.string.clone_step_queued;
            case CloneStore.STEP_ENGINE:
                return R.string.clone_step_engine;
            case CloneStore.STEP_COPY:
                return R.string.clone_step_copy;
            case CloneStore.STEP_CHECK:
                return R.string.clone_step_check;
            case CloneStore.STEP_DONE:
                return R.string.clone_step_done;
            default:
                return R.string.clone_step_copy;
        }
    }

    private void updateCloneState(String packageName, int userId, int state, int step) {
        if (store.updateState(packageName, userId, state, step)) {
            saveStore();
            rebuildCloneRows();
        }
    }

    private void cloneApp(AppRow row) {
        final String packageName = row.packageName;
        final String baseLabel = row.label;
        Toast.makeText(this, getString(R.string.cloning, baseLabel), Toast.LENGTH_SHORT).show();
        final int userId;
        final String copyName;
        try {
            userId = store.allocateUserId();
            CloneStore.Entry entry = store.addClone(packageName, userId, baseLabel,
                    CloneStore.STATE_PENDING, CloneStore.STEP_QUEUED);
            copyName = entry.name;
            // Save the new counter and the pending copy before the install starts, so a
            // number is never handed out again and a stopped copy can be retried.
            saveStore();
        } catch (IllegalStateException e) {
            Toast.makeText(this, R.string.clone_reason_limit, Toast.LENGTH_LONG).show();
            return;
        }
        busyKeys.add(key(packageName, userId));
        rebuildCloneRows();
        final CloneJob job = new CloneJob(packageName, userId, copyName, false);
        executor.execute(() -> runCloneJob(job));
    }

    private void retryClone(CloneRow row) {
        retryClone(row.packageName, row.userId, row.label);
    }

    private void retryClone(String packageName, int userId, String label) {
        String k = key(packageName, userId);
        if (busyKeys.contains(k)) {
            Toast.makeText(this, R.string.clone_still_working, Toast.LENGTH_SHORT).show();
            return;
        }
        if (store.findByPackageAndUser(packageName, userId) == null) {
            loadData();
            return;
        }
        busyKeys.add(k);
        updateCloneState(packageName, userId,
                CloneStore.STATE_PENDING, CloneStore.STEP_QUEUED);
        Toast.makeText(this, getString(R.string.clone_retrying, label), Toast.LENGTH_SHORT).show();
        final CloneJob job = new CloneJob(packageName, userId, label, true);
        executor.execute(() -> runCloneJob(job));
    }

    private void postStep(CloneJob job, int step) {
        job.step = step;
        mainHandler.post(() -> {
            if (isFinishing()) return;
            if (!busyKeys.contains(key(job.packageName, job.userId))) return;
            updateCloneState(job.packageName, job.userId, CloneStore.STATE_PENDING, step);
        });
    }

    /** Runs on the single background executor. Shows each step and checks the copy after install. */
    private void runCloneJob(CloneJob job) {
        final String packageName = job.packageName;
        final int userId = job.userId;
        String errorDetail = null;
        int errorReason = 0;
        try {
            postStep(job, CloneStore.STEP_ENGINE);
            if (!BlackBoxCore.get().waitForServicesAvailable(4000)) {
                errorDetail = "engine not ready (waitForServicesAvailable=false)";
                errorReason = R.string.engine_not_ready;
            } else {
                postStep(job, CloneStore.STEP_COPY);
                boolean hasSplits = false;
                try {
                    ApplicationInfo hostAi = getPackageManager().getApplicationInfo(packageName, 0);
                    hasSplits = hostAi.splitSourceDirs != null && hostAi.splitSourceDirs.length > 0;
                } catch (Throwable ignored) {
                }
                InstallResult result = BlackBoxCore.get().installPackageAsUser(packageName, userId);
                if (result == null || !result.success) {
                    errorDetail = (result != null && result.msg != null)
                            ? result.msg : "install returned no result";
                    errorReason = CloneErrors.reasonFor(errorDetail, hasSplits);
                } else {
                    postStep(job, CloneStore.STEP_CHECK);
                    String notReady = verifyCloneReady(packageName, userId);
                    if (notReady != null) {
                        errorDetail = notReady;
                        errorReason = R.string.open_reason_not_ready;
                    }
                }
            }
        } catch (Throwable t) {
            errorDetail = t.getClass().getName() + ": " + t.getMessage();
            errorReason = CloneErrors.reasonForLaunch(t);
        }
        final String detail = errorDetail;
        final int reason = errorReason;
        mainHandler.post(() -> {
            busyKeys.remove(key(packageName, userId));
            if (detail == null) {
                if (store.updateState(packageName, userId,
                        CloneStore.STATE_READY, CloneStore.STEP_DONE)) {
                    saveStore();
                }
                prefs.edit().remove(KEY_LAST_ERROR).apply();
                String okMsg = job.retry
                        ? getString(R.string.clone_retry_ok, job.label)
                        : getString(R.string.clone_success_named, job.label);
                Toast.makeText(this, okMsg, Toast.LENGTH_LONG).show();
            } else {
                recordError(job.retry ? "retry" : "clone", packageName, userId,
                        "step=" + job.step + " " + detail);
                int step = job.step <= CloneStore.STEP_QUEUED ? CloneStore.STEP_COPY : job.step;
                if (store.updateState(packageName, userId,
                        CloneStore.STATE_NEEDS_RETRY, step)) {
                    saveStore();
                }
                int shown = reason != 0 ? reason : CloneErrors.reasonFor(detail, false);
                String failMsg = getString(job.retry
                        ? R.string.clone_retry_failed : R.string.clone_failed, job.label)
                        + "\n" + getString(shown);
                Toast.makeText(this, failMsg, Toast.LENGTH_LONG).show();
            }
            if (!isFinishing()) {
                rebuildCloneRows();
                if (detail == null) loadData();
            }
        });
    }

    /** Returns null when the clone can open; otherwise a short diagnostic line. */
    private String verifyCloneReady(String packageName, int userId) {
        String last = "clone not listed for user=" + userId;
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                if (BlackBoxCore.get().isInstalled(packageName, userId)) {
                    ApplicationInfo ai = BlackBoxCore.getBPackageManager()
                            .getApplicationInfo(packageName, 0, userId);
                    String dir = ai != null ? ai.sourceDir : null;
                    if (ai == null) {
                        last = "no application info for user=" + userId;
                    } else if (dir == null || dir.isEmpty()
                            || !new File(dir).isFile() || new File(dir).length() == 0) {
                        last = "clone APK file missing for user=" + userId;
                    } else {
                        Intent launch = BlackBoxCore.getBPackageManager()
                                .getLaunchIntentForPackage(packageName, userId);
                        if (launch == null || launch.getComponent() == null) {
                            last = "no launch activity for user=" + userId;
                        } else {
                            ActivityInfo info = BlackBoxCore.getBPackageManager()
                                    .getActivityInfo(launch.getComponent(), 0, userId);
                            if (info != null) return null;
                            last = "start activity not registered for user=" + userId
                                    + " target=" + launch.getComponent();
                        }
                    }
                } else {
                    last = "package not installed for user=" + userId;
                }
            } catch (Throwable t) {
                last = t.getClass().getName() + ": " + t.getMessage();
            }
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return last;
    }

    private static class LaunchFailure {
        final int reasonRes;
        final String detail;

        LaunchFailure(int reasonRes, String detail) {
            this.reasonRes = reasonRes;
            this.detail = detail;
        }
    }

    private void openClone(CloneRow row) {
        if (row.state == CloneStore.STATE_PENDING) {
            Toast.makeText(this, R.string.clone_still_working, Toast.LENGTH_SHORT).show();
            return;
        }
        if (row.state == CloneStore.STATE_NEEDS_RETRY) {
            showRetryDialog(row.label, row.packageName, row.userId, row.step);
            return;
        }
        final String packageName = row.packageName;
        final int userId = row.userId;
        final String label = row.label;
        executor.execute(() -> {
            LaunchFailure failure;
            try {
                if (!BlackBoxCore.get().waitForServicesAvailable(3000)) {
                    failure = new LaunchFailure(R.string.open_reason_engine,
                            "engine not ready (waitForServicesAvailable=false)");
                } else {
                    failure = launchClone(packageName, userId);
                }
            } catch (Throwable t) {
                failure = new LaunchFailure(CloneErrors.reasonForLaunch(t),
                        t.getClass().getName() + ": " + t.getMessage());
            }
            final LaunchFailure result = failure;
            if (result != null) {
                recordError("open", packageName, userId, result.detail);
            }
            mainHandler.post(() -> {
                if (result == null) {
                    prefs.edit().remove(KEY_LAST_ERROR).apply();
                    return;
                }
                if (result.reasonRes == R.string.open_reason_not_ready) {
                    String k = key(packageName, userId);
                    if (!busyKeys.contains(k)) {
                        updateCloneState(packageName, userId,
                                CloneStore.STATE_NEEDS_RETRY, CloneStore.STEP_CHECK);
                    }
                    if (!isFinishing()) {
                        showRetryDialog(label, packageName, userId, CloneStore.STEP_CHECK);
                    }
                    return;
                }
                Toast.makeText(this, getString(R.string.open_failed) + "\n"
                        + getString(result.reasonRes), Toast.LENGTH_LONG).show();
            });
        });
    }

    /** Opens one copy with its own engine user id. Returns null when the launch started. */
    private LaunchFailure launchClone(String packageName, int userId) {
        StringBuilder trace = new StringBuilder("user=").append(userId);
        try {
            ApplicationInfo appInfo = BlackBoxCore.getBPackageManager()
                    .getApplicationInfo(packageName, 0, userId);
            String dir = appInfo != null ? appInfo.sourceDir : null;
            if (dir == null || dir.isEmpty() || !new File(dir).isFile() || new File(dir).length() == 0) {
                trace.append(" apk missing");
                return new LaunchFailure(R.string.open_reason_not_ready, trace.toString());
            }
        } catch (Throwable t) {
            trace.append(" appInfoErr=").append(t.getClass().getName()).append(":").append(t.getMessage());
            return new LaunchFailure(R.string.open_reason_not_ready, trace.toString());
        }

        ComponentName hostLauncher = null;
        try {
            Intent hostIntent = getPackageManager().getLaunchIntentForPackage(packageName);
            if (hostIntent != null) hostLauncher = hostIntent.getComponent();
        } catch (Throwable t) {
            trace.append(" hostErr=").append(t.getClass().getName()).append(":").append(t.getMessage());
        }
        if (hostLauncher == null) {
            try {
                Intent query = new Intent(Intent.ACTION_MAIN);
                query.addCategory(Intent.CATEGORY_LAUNCHER);
                query.setPackage(packageName);
                List<ResolveInfo> ris = getPackageManager().queryIntentActivities(query, 0);
                if (ris != null && !ris.isEmpty() && ris.get(0).activityInfo != null) {
                    ActivityInfo ai = ris.get(0).activityInfo;
                    hostLauncher = new ComponentName(ai.packageName, ai.name);
                }
            } catch (Throwable t) {
                trace.append(" queryErr=").append(t.getClass().getName()).append(":").append(t.getMessage());
            }
        }

        ComponentName engineLauncher = null;
        try {
            Intent engineIntent = BlackBoxCore.getBPackageManager()
                    .getLaunchIntentForPackage(packageName, userId);
            if (engineIntent != null) engineLauncher = engineIntent.getComponent();
        } catch (Throwable t) {
            trace.append(" engineErr=").append(t.getClass().getName()).append(":").append(t.getMessage());
        }

        ComponentName target = engineLauncher != null ? engineLauncher : hostLauncher;
        if (target == null) {
            trace.append(" no launcher activity");
            return new LaunchFailure(R.string.open_reason_no_start, trace.toString());
        }

        ActivityInfo registered = null;
        try {
            registered = BlackBoxCore.getBPackageManager().getActivityInfo(target, 0, userId);
        } catch (Throwable t) {
            trace.append(" infoErr=").append(t.getClass().getName()).append(":").append(t.getMessage());
        }
        trace.append(" target=").append(target).append(" registered=").append(registered != null);
        if (registered == null) {
            return new LaunchFailure(R.string.open_reason_not_ready, trace.toString());
        }

        try {
            if (engineLauncher != null) {
                boolean ok = BlackBoxCore.get().launchApk(packageName, userId);
                if (!ok) {
                    trace.append(" launchApk=false");
                    return new LaunchFailure(R.string.open_reason_refuses, trace.toString());
                }
                return null;
            }
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.addCategory(Intent.CATEGORY_LAUNCHER);
            intent.setClassName(packageName, target.getClassName());
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            BlackBoxCore.get().startActivity(intent, userId);
            return null;
        } catch (Throwable t) {
            trace.append(" launchErr=").append(t.getClass().getName()).append(":").append(t.getMessage());
            return new LaunchFailure(CloneErrors.reasonForLaunch(t), trace.toString());
        }
    }

    private void showRetryDialog(String label, String packageName, int userId, int step) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.retry_title)
                .setMessage(getString(R.string.retry_message, label,
                        getString(stepTextRes(step))))
                .setPositiveButton(R.string.retry, (dialog, which) ->
                        retryClone(packageName, userId, label))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void renameClone(CloneRow row) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setSingleLine(true);
        input.setHint(R.string.rename_hint);
        input.setText(row.label);
        input.setSelection(input.getText().length());

        FrameLayout container = new FrameLayout(this);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        container.setPadding(pad, pad / 2, pad, 0);
        container.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.rename_title)
                .setView(container)
                .setPositiveButton(R.string.save, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String raw = input.getText().toString();
            int check = store.checkName(row.packageName, row.userId, raw);
            if (check != CloneStore.NAME_OK) {
                input.setError(getString(nameErrorRes(check)));
                return;
            }
            if (store.renameClone(row.packageName, row.userId, raw)) {
                saveStore();
                dialog.dismiss();
                loadData();
            }
        }));
        dialog.show();
    }

    private static int nameErrorRes(int check) {
        switch (check) {
            case CloneStore.NAME_EMPTY:
                return R.string.name_empty;
            case CloneStore.NAME_TOO_LONG:
                return R.string.name_too_long;
            case CloneStore.NAME_DUPLICATE:
                return R.string.name_duplicate;
            default:
                return R.string.name_empty;
        }
    }

    private void confirmRemove(CloneRow row) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.remove_title)
                .setMessage(getString(R.string.remove_message, row.label))
                .setPositiveButton(R.string.remove_confirm, (dialog, which) -> removeClone(row))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void removeClone(CloneRow row) {
        executor.execute(() -> {
            boolean ok = false;
            String detail = "";
            try {
                if (!BlackBoxCore.get().waitForServicesAvailable(3000)) {
                    detail = "engine not ready (waitForServicesAvailable=false)";
                } else {
                    BlackBoxCore.get().uninstallPackageAsUser(row.packageName, row.userId);
                    boolean stillInstalled = false;
                    try {
                        stillInstalled = BlackBoxCore.get().isInstalled(row.packageName, row.userId);
                    } catch (Throwable ignored) {
                    }
                    if (stillInstalled) {
                        detail = "uninstallPackageAsUser left user=" + row.userId + " installed";
                    } else {
                        try {
                            BlackBoxCore.get().deleteUser(row.userId);
                        } catch (Throwable t) {
                            // Data folder cleanup is best effort; the copy is already gone.
                            Log.w(TAG, "deleteUser " + row.userId + " failed", t);
                        }
                        ok = true;
                    }
                }
            } catch (Throwable t) {
                detail = t.getClass().getName() + ": " + t.getMessage();
            }
            final boolean removed = ok;
            final String failDetail = detail;
            if (!removed) {
                recordError("remove", row.packageName, row.userId, failDetail);
            }
            mainHandler.post(() -> {
                String k = key(row.packageName, row.userId);
                if (removed) {
                    busyKeys.remove(k);
                    store.removeClone(row.packageName, row.userId);
                    saveStore();
                    Toast.makeText(this, getString(R.string.removed_named, row.label), Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, getString(R.string.remove_failed) + "\n"
                            + getString(CloneErrors.reasonForRemoval(failDetail)), Toast.LENGTH_LONG).show();
                }
                loadData();
            });
        });
    }

    private void showHelp() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.help_title)
                .setMessage(R.string.help_text)
                .setPositiveButton(R.string.ok, null)
                .setNeutralButton(R.string.diagnostics, (dialog, which) -> showDiagnostics())
                .show();
    }

    private void showDiagnostics() {
        String last = prefs.getString(KEY_LAST_ERROR, null);
        if (last == null || last.trim().isEmpty()) {
            last = getString(R.string.diagnostics_empty);
        }
        final String text = last;
        new AlertDialog.Builder(this)
                .setTitle(R.string.diagnostics_title)
                .setMessage(text)
                .setPositiveButton(R.string.copy, (dialog, which) -> {
                    ClipboardManager clipboard =
                            (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(ClipData.newPlainText("Mobetta Accounts diagnostics", text));
                    }
                    Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.ok, null)
                .show();
    }

    private class InstalledAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return installedRows.size();
        }

        @Override
        public Object getItem(int position) {
            return installedRows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = LayoutInflater.from(MainActivity.this).inflate(R.layout.item_installed, parent, false);
            }
            AppRow row = installedRows.get(position);
            ImageView icon = view.findViewById(R.id.appIcon);
            TextView name = view.findViewById(R.id.appName);
            TextView hint = view.findViewById(R.id.appHint);
            Button button = view.findViewById(R.id.btnClone);

            icon.setImageDrawable(row.icon);
            name.setText(row.label);
            String countText = CloneStore.cloneCountText(row.cloneCount);
            hint.setText(countText.isEmpty() ? getString(R.string.tap_to_clone) : countText);
            button.setText(row.cloneCount > 0 ? R.string.clone_again : R.string.clone);

            View.OnClickListener listener = v -> cloneApp(row);
            view.setOnClickListener(listener);
            button.setOnClickListener(listener);
            return view;
        }
    }

    private class CloneAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return cloneRows.size();
        }

        @Override
        public Object getItem(int position) {
            return cloneRows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = LayoutInflater.from(MainActivity.this).inflate(R.layout.item_clone, parent, false);
            }
            CloneRow row = cloneRows.get(position);
            ImageView icon = view.findViewById(R.id.appIcon);
            TextView name = view.findViewById(R.id.appName);
            TextView hint = view.findViewById(R.id.appHint);
            Button rename = view.findViewById(R.id.btnRename);
            Button remove = view.findViewById(R.id.btnRemove);
            Button retry = view.findViewById(R.id.btnRetry);

            icon.setImageDrawable(row.icon);
            name.setText(row.label);
            if (row.state == CloneStore.STATE_READY) {
                hint.setText(getString(R.string.tap_to_open) + " · " + row.packageName);
                hint.setTextColor(getColor(R.color.text_secondary));
                retry.setVisibility(View.GONE);
                view.setOnClickListener(v -> openClone(row));
            } else if (row.state == CloneStore.STATE_PENDING) {
                hint.setText(getString(R.string.clone_working, getString(stepTextRes(row.step))));
                hint.setTextColor(getColor(R.color.primary_light));
                retry.setVisibility(View.GONE);
                view.setOnClickListener(v ->
                        Toast.makeText(MainActivity.this, R.string.clone_still_working, Toast.LENGTH_SHORT).show());
            } else {
                hint.setText(getString(R.string.clone_stopped, getString(stepTextRes(row.step))));
                hint.setTextColor(getColor(R.color.danger));
                retry.setVisibility(View.VISIBLE);
                retry.setOnClickListener(v -> retryClone(row));
                view.setOnClickListener(v ->
                        showRetryDialog(row.label, row.packageName, row.userId, row.step));
            }

            rename.setOnClickListener(v -> renameClone(row));
            remove.setOnClickListener(v -> confirmRemove(row));
            return view;
        }
    }
}
