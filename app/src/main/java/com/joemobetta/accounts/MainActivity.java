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
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.entity.pm.InstallResult;
import top.niunaijun.blackbox.utils.AbiUtils;

/**
 * Simple host UI for the in-app virtual container.
 * Clones run inside Mobetta Accounts. No work profile is used.
 */
public class MainActivity extends Activity {

    private static final int MODE_CLONES = 0;
    private static final int MODE_INSTALLED = 1;
    private static final String PREFS = "clones";
    private static final String KEY_LAST_LAUNCH_ERROR = "last_launch_error";
    private static final String KEY_CONSENT = "consent_ok";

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

    private static class AppRow {
        String label;
        String packageName;
        String sourceDir;
        boolean hasSplits;
        Drawable icon;
        boolean cloned;
    }

    private static class CloneRow {
        String label;
        String originalLabel;
        String packageName;
        Drawable icon;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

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

        // Let cloned apps show notifications on Android 13 and newer.
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            try {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            } catch (Throwable ignored) {
            }
        }

        emptyView.setText(R.string.loading);
        loadData();

        // First-run notice: where data stays and what the app does not do.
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
            // Refresh clone state after returning from a cloned app.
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
        if (mode == MODE_CLONES) {
            listView.setAdapter(cloneAdapter);
            if (loadedOnce && cloneRows.isEmpty()) {
                emptyView.setText(R.string.empty_clones);
            }
        } else {
            listView.setAdapter(installedAdapter);
            if (loadedOnce && installedRows.isEmpty()) {
                emptyView.setText(R.string.empty_clones);
            }
        }
        if (loadedOnce && !((mode == MODE_CLONES) ? cloneRows.isEmpty() : installedRows.isEmpty())) {
            emptyView.setText("");
        }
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

    private void loadData() {
        if (loading) {
            return;
        }
        loading = true;
        refreshEmptyState();
        executor.execute(() -> {
            List<AppRow> newInstalled = new ArrayList<>();
            List<CloneRow> newClones = new ArrayList<>();
            boolean engineReady;
            try {
                engineReady = BlackBoxCore.get().waitForServicesAvailable(5000);
            } catch (Throwable t) {
                engineReady = false;
            }

            PackageManager pm = getPackageManager();

            // Clone names inside the container.
            Set<String> clonedPackages = new HashSet<>();
            if (engineReady) {
                try {
                    List<ApplicationInfo> virtualApps = BlackBoxCore.get().getInstalledApplications(0, 0);
                    if (virtualApps != null) {
                        for (ApplicationInfo ai : virtualApps) {
                            if (ai == null || ai.packageName == null) {
                                continue;
                            }
                            clonedPackages.add(ai.packageName);
                            CloneRow row = new CloneRow();
                            row.packageName = ai.packageName;
                            row.originalLabel = labelFor(pm, ai, ai.packageName);
                            row.label = prefs.getString("label_" + ai.packageName, row.originalLabel);
                            row.icon = iconFor(pm, ai, ai.packageName);
                            newClones.add(row);
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            Collections.sort(newClones, (a, b) -> a.label.compareToIgnoreCase(b.label));

            // Installed apps that can be cloned.
            try {
                List<ApplicationInfo> apps = pm.getInstalledApplications(0);
                for (ApplicationInfo ai : apps) {
                    try {
                        if (ai.packageName.equals(getPackageName())) {
                            continue;
                        }
                        boolean system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                                && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                        if (system) {
                            continue;
                        }
                        if (pm.getLaunchIntentForPackage(ai.packageName) == null) {
                            continue;
                        }
                        if (ai.sourceDir == null || !AbiUtils.isSupport(new File(ai.sourceDir))) {
                            continue;
                        }
                        AppRow row = new AppRow();
                        row.packageName = ai.packageName;
                        row.sourceDir = ai.sourceDir;
                        row.hasSplits = ai.splitSourceDirs != null && ai.splitSourceDirs.length > 0;
                        row.label = labelFor(pm, ai, ai.packageName);
                        row.icon = iconFor(pm, ai, ai.packageName);
                        row.cloned = clonedPackages.contains(ai.packageName);
                        newInstalled.add(row);
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
            Collections.sort(newInstalled, (a, b) -> a.label.compareToIgnoreCase(b.label));

            final boolean ready = engineReady;
            mainHandler.post(() -> {
                loading = false;
                loadedOnce = true;
                installedRows.clear();
                installedRows.addAll(newInstalled);
                cloneRows.clear();
                cloneRows.addAll(newClones);
                installedAdapter.notifyDataSetChanged();
                cloneAdapter.notifyDataSetChanged();
                refreshEmptyState();
                if (!ready && newClones.isEmpty()) {
                    // Engine still starting. Try again shortly.
                    mainHandler.postDelayed(() -> {
                        if (!isFinishing()) {
                            loadData();
                        }
                    }, 1500);
                }
            });
        });
    }

    private String labelFor(PackageManager pm, ApplicationInfo ai, String fallback) {
        try {
            CharSequence label = ai.loadLabel(pm);
            if (label != null && label.length() > 0) {
                return label.toString();
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    private Drawable iconFor(PackageManager pm, ApplicationInfo ai, String packageName) {
        try {
            Drawable icon = ai.loadIcon(pm);
            if (icon != null) {
                return icon;
            }
        } catch (Throwable ignored) {
        }
        try {
            return pm.getDefaultActivityIcon();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void cloneApp(AppRow row) {
        if (row.cloned) {
            Toast.makeText(this, R.string.already_cloned, Toast.LENGTH_SHORT).show();
            setMode(MODE_CLONES);
            return;
        }
        Toast.makeText(this, getString(R.string.cloning, row.label), Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            String error = null;
            try {
                boolean ready = BlackBoxCore.get().waitForServicesAvailable(4000);
                if (!ready) {
                    error = getString(R.string.engine_not_ready);
                } else {
                    // Pass the package name, not a file path. The engine resolves the
                    // installed app and all of its split APK parts from PackageInfo.
                    InstallResult result = BlackBoxCore.get().installPackageAsUser(row.packageName, 0);
                    if (result == null || !result.success) {
                        String detail = (result != null && result.msg != null) ? result.msg : "";
                        Log.w("MobettaClone", "Clone failed for " + row.packageName + ": " + detail);
                        error = getString(R.string.clone_failed, row.label) + "\n"
                                + getString(CloneErrors.reasonFor(detail, row.hasSplits));
                    }
                }
            } catch (Throwable t) {
                Log.w("MobettaClone", "Clone threw for " + row.packageName, t);
                error = getString(R.string.clone_failed, row.label) + "\n"
                        + getString(CloneErrors.reasonFor(t.getMessage(), row.hasSplits));
            }
            final String message = error;
            mainHandler.post(() -> {
                Toast.makeText(this, message == null
                        ? getString(R.string.clone_success, row.label)
                        : message, Toast.LENGTH_LONG).show();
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
                    failure = launchClone(row.packageName);
                }
            } catch (Throwable t) {
                Log.w("MobettaClone", "Open threw for " + row.packageName, t);
                failure = new LaunchFailure(CloneErrors.reasonForLaunch(t),
                        t.getClass().getName() + ": " + t.getMessage());
            }
            final LaunchFailure result = failure;
            if (result != null) {
                String line = "open " + row.packageName + ": " + result.detail;
                Log.w("MobettaClone", line);
                prefs.edit().putString(KEY_LAST_LAUNCH_ERROR, line).apply();
            }
            mainHandler.post(() -> {
                if (result == null) {
                    prefs.edit().remove(KEY_LAST_LAUNCH_ERROR).apply();
                } else {
                    Toast.makeText(this, getString(R.string.open_failed) + "\n"
                            + getString(result.reasonRes), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    /**
     * Tries the engine launch intent first, then an explicit component built from
     * the original app's launcher activity. Returns null when the launch started.
     */
    private LaunchFailure launchClone(String packageName) {
        StringBuilder trace = new StringBuilder();
        ComponentName hostLauncher = null;
        try {
            Intent hostIntent = getPackageManager().getLaunchIntentForPackage(packageName);
            if (hostIntent != null) {
                hostLauncher = hostIntent.getComponent();
            }
            trace.append("host=").append(hostIntent != null ? hostIntent.getComponent() : "null");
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
                trace.append(" query=").append(hostLauncher);
            } catch (Throwable t) {
                trace.append(" queryErr=").append(t.getClass().getName()).append(":").append(t.getMessage());
            }
        }

        ComponentName engineLauncher = null;
        try {
            Intent engineIntent = BlackBoxCore.getBPackageManager().getLaunchIntentForPackage(packageName, 0);
            if (engineIntent != null) {
                engineLauncher = engineIntent.getComponent();
            }
            trace.append(" engine=").append(engineIntent != null ? engineIntent.getComponent() : "null");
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
            registered = BlackBoxCore.getBPackageManager().getActivityInfo(target, 0, 0);
        } catch (Throwable t) {
            trace.append(" infoErr=").append(t.getClass().getName()).append(":").append(t.getMessage());
        }
        trace.append(" target=").append(target).append(" registered=").append(registered != null);
        if (registered == null) {
            return new LaunchFailure(R.string.open_reason_not_ready, trace.toString());
        }

        try {
            if (engineLauncher != null) {
                boolean ok = BlackBoxCore.get().launchApk(packageName, 0);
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
            BlackBoxCore.get().startActivity(intent, 0);
            return null;
        } catch (Throwable t) {
            Log.w("MobettaClone", "Launch call failed for " + packageName, t);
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

        new AlertDialog.Builder(this)
                .setTitle(R.string.rename_title)
                .setView(container)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    SharedPreferences.Editor editor = prefs.edit();
                    if (name.isEmpty() || name.equals(row.originalLabel)) {
                        editor.remove("label_" + row.packageName);
                    } else {
                        editor.putString("label_" + row.packageName, name);
                    }
                    editor.apply();
                    row.label = name.isEmpty() ? row.originalLabel : name;
                    cloneAdapter.notifyDataSetChanged();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void confirmRemove(CloneRow row) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.remove_title)
                .setMessage(getString(R.string.remove_message, row.label))
                .setPositiveButton(R.string.remove_confirm, (dialog, which) -> {
                    executor.execute(() -> {
                        try {
                            BlackBoxCore.get().uninstallPackageAsUser(row.packageName, 0);
                        } catch (Throwable ignored) {
                        }
                        prefs.edit().remove("label_" + row.packageName).apply();
                        mainHandler.post(() -> {
                            Toast.makeText(this, getString(R.string.removed, row.label), Toast.LENGTH_SHORT).show();
                            loadData();
                        });
                    });
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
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
        String last = prefs.getString(KEY_LAST_LAUNCH_ERROR, null);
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
            if (row.cloned) {
                hint.setText(R.string.already_cloned);
                button.setText(R.string.cloned);
                button.setEnabled(false);
            } else {
                hint.setText(R.string.tap_to_clone);
                button.setText(R.string.clone);
                button.setEnabled(true);
            }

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
