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
    }

    /** Result of the background engine scan. */
    private static class EngineScan {
        boolean ready;
        int[] userIds = new int[0];
        /** Key "package|userId" for every engine install found. */
        Set<String> installed = new HashSet<>();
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

            // Read legacy single-clone labels and existing clone rows on the main thread.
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
                }
            } catch (Throwable ignored) {
            }
        }
        scan.userIds = new int[ids.size()];
        int i = 0;
        for (int id : ids) scan.userIds[i++] = id;
        return scan;
    }

    /** Runs on the main thread: sync the saved records with what the engine holds. */
    private void applyScan(EngineScan scan, List<AppRow> newInstalled, PackageManager pm) {
        loading = false;
        loadedOnce = true;

        if (scan.ready) {
            for (int id : scan.userIds) store.reserveUserId(id);
            // Drop records whose engine install is gone (for example after a manual clear).
            for (CloneStore.Entry e : store.snapshot()) {
                if (!scan.installed.contains(key(e.packageName, e.userId))) {
                    store.removeClone(e.packageName, e.userId);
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
                store.restoreClone(pkg, userId, preferred);
            }
            saveStore();
        }

        for (AppRow row : newInstalled) {
            row.cloneCount = store.countForPackage(row.packageName);
        }
        installedRows.clear();
        installedRows.addAll(newInstalled);

        List<CloneRow> newClones = new ArrayList<>();
        PackageManager hostPm = getPackageManager();
        for (CloneStore.Entry e : store.snapshot()) {
            CloneRow row = new CloneRow();
            row.packageName = e.packageName;
            row.userId = e.userId;
            row.label = e.name;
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

        installedAdapter.notifyDataSetChanged();
        cloneAdapter.notifyDataSetChanged();
        refreshEmptyState();

        if (!scan.ready) {
            mainHandler.postDelayed(() -> {
                if (!isFinishing()) loadData();
            }, 1500);
        }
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

    private void cloneApp(AppRow row) {
        final String baseLabel = row.label;
        Toast.makeText(this, getString(R.string.cloning, baseLabel), Toast.LENGTH_SHORT).show();
        final int userId;
        final String copyName;
        try {
            userId = store.allocateUserId();
            CloneStore.Entry entry = store.addClone(row.packageName, userId, baseLabel);
            copyName = entry.name;
            // Save the new counter before the install so this number is never handed out again.
            saveStore();
        } catch (IllegalStateException e) {
            Toast.makeText(this, R.string.clone_reason_limit, Toast.LENGTH_LONG).show();
            return;
        }
        executor.execute(() -> {
            String error = null;
            try {
                if (!BlackBoxCore.get().waitForServicesAvailable(4000)) {
                    error = getString(R.string.engine_not_ready);
                    recordError("clone", row.packageName, userId, "engine not ready (waitForServicesAvailable=false)");
                } else {
                    InstallResult result = BlackBoxCore.get().installPackageAsUser(row.packageName, userId);
                    if (result == null || !result.success) {
                        String detail = (result != null && result.msg != null) ? result.msg : "install returned no result";
                        recordError("clone", row.packageName, userId, detail);
                        error = getString(R.string.clone_failed, baseLabel) + "\n"
                                + getString(CloneErrors.reasonFor(detail, row.hasSplits));
                    }
                }
            } catch (Throwable t) {
                recordError("clone", row.packageName, userId, t.getClass().getName() + ": " + t.getMessage());
                error = getString(R.string.clone_failed, baseLabel) + "\n"
                        + getString(CloneErrors.reasonFor(t.getMessage(), row.hasSplits));
            }
            final String message = error;
            mainHandler.post(() -> {
                if (message != null) {
                    // The id stays used, but the record is dropped because nothing was installed.
                    store.removeClone(row.packageName, userId);
                    saveStore();
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                } else {
                    prefs.edit().remove(KEY_LAST_ERROR).apply();
                    Toast.makeText(this, getString(R.string.clone_success_named, copyName), Toast.LENGTH_LONG).show();
                }
                loadData();
            });
        });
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
        executor.execute(() -> {
            LaunchFailure failure;
            try {
                if (!BlackBoxCore.get().waitForServicesAvailable(3000)) {
                    failure = new LaunchFailure(R.string.open_reason_engine,
                            "engine not ready (waitForServicesAvailable=false)");
                } else {
                    failure = launchClone(row.packageName, row.userId);
                }
            } catch (Throwable t) {
                failure = new LaunchFailure(CloneErrors.reasonForLaunch(t),
                        t.getClass().getName() + ": " + t.getMessage());
            }
            final LaunchFailure result = failure;
            if (result != null) {
                recordError("open", row.packageName, row.userId, result.detail);
            }
            mainHandler.post(() -> {
                if (result == null) {
                    prefs.edit().remove(KEY_LAST_ERROR).apply();
                } else {
                    Toast.makeText(this, getString(R.string.open_failed) + "\n"
                            + getString(result.reasonRes), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    /** Opens one copy with its own engine user id. Returns null when the launch started. */
    private LaunchFailure launchClone(String packageName, int userId) {
        StringBuilder trace = new StringBuilder("user=").append(userId);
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
                if (removed) {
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

            icon.setImageDrawable(row.icon);
            name.setText(row.label);
            hint.setText(getString(R.string.tap_to_open) + " · " + row.packageName);

            view.setOnClickListener(v -> openClone(row));
            rename.setOnClickListener(v -> renameClone(row));
            remove.setOnClickListener(v -> confirmRemove(row));
            return view;
        }
    }
}
