#!/usr/bin/env python3
"""Apply Mobetta Accounts changes to the BlackBox Reborn engine source.

Run from the project root after copying Bcore/, black-reflection/ and compiler/
from https://github.com/fdavids77/BlackBoxReborn at the pinned commit.

Changes:
1. Disable log upload (LogSender + BlackBoxCore.sendLogs). No data leaves the phone.
2. Disable the WhatsApp Play Integrity bridge experiment from that research fork.
3. Remove the cleartext-traffic flag from the engine manifest.
4. Remove duplicate and non-Android permissions from the engine manifest, and make
   camera hardware optional.
5. Split APK support: for installed apps, collect sourceDir + splitSourceDirs from
   PackageInfo; copy split parts next to base.apk; expose split paths to the virtual
   package ApplicationInfo, resources and classloader. Fail with plain errors.
6. Android 14+ launch fix: on API 33+ the APK parser only fills applicationInfo and
   permissions. Copy activities, services, receivers, providers and the launcher
   filters from PackageInfo into BPackage, and repair saved clones at service start.
7. Google Play preparation: keep only permissions that clone apps really need (no
   SMS, call log, install-package or all-files access), and declare the foreground
   service subtype for Android 14+ (targetSdk 36).
"""
import pathlib
import re
from pathlib import Path
import sys


def must_replace(text, old, new, label):
    if old not in text:
        print("ERROR: could not find block: " + label, file=sys.stderr)
        sys.exit(1)
    return text.replace(old, new, 1)


def patch_log_sender():
    path = pathlib.Path("Bcore/src/main/java/top/niunaijun/blackbox/utils/LogSender.java")
    path.write_text(
        """package top.niunaijun.blackbox.utils;

import java.io.File;

/**
 * Mobetta Accounts: log upload is disabled.
 * This build sends no logs or device data to any server.
 */
public class LogSender {
    private static final String TAG = "LogSender";

    public static String send(String chatId, File logFile, String caption) {
        return "disabled";
    }
}
"""
    )


def patch_blackbox_core():
    path = pathlib.Path("Bcore/src/main/java/top/niunaijun/blackbox/BlackBoxCore.java")
    s = path.read_text()
    start = s.index("    public void sendLogs(String caption, boolean async, LogSendListener listener) {")
    end = s.index("    private String getDeviceInfoString()", start)
    s = s[:start] + (
        "    public void sendLogs(String caption, boolean async, LogSendListener listener) {\n"
        "        // Mobetta Accounts: crash and log upload is disabled.\n"
        "        // No data leaves the phone.\n"
        "    }\n\n"
    ) + s[end:]
    s = s.replace("import top.niunaijun.blackbox.utils.LogSender;\n", "")
    old = """            // Phase 2: install Play Integrity token bridge for virtualised WhatsApp
            try {
                String virtualPkg = top.niunaijun.blackbox.app.BActivityThread.getAppPackageName();
                if (virtualPkg != null) {
                    top.niunaijun.blackbox.hooks.IntegrityProxy.install(
                        context.getClassLoader(), virtualPkg);
                }
            } catch (Throwable ignored) {}
"""
    s = must_replace(s, old, "", "IntegrityProxy install")
    path.write_text(s)


# Permissions that cloned apps may need. The host app declares them on behalf of
# its clones (clones run under the host UID). Keep this list small: Google Play
# rejects or reviews apps that declare SMS, call log, install-package, all-files
# access or other high-risk permissions without a matching core feature.
KEEP_PERMISSIONS = [
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.CHANGE_NETWORK_STATE",
    "android.permission.CHANGE_WIFI_STATE",
    "android.permission.CHANGE_WIFI_MULTICAST_STATE",
    "android.permission.WAKE_LOCK",
    "android.permission.VIBRATE",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
    "android.permission.FOREGROUND_SERVICE_MICROPHONE",
    "android.permission.FOREGROUND_SERVICE_CAMERA",
    "android.permission.FOREGROUND_SERVICE_LOCATION",
    "android.permission.MODIFY_AUDIO_SETTINGS",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.CAMERA",
    "android.permission.RECORD_AUDIO",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "android.permission.READ_MEDIA_IMAGES",
    "android.permission.READ_MEDIA_VIDEO",
    "android.permission.READ_MEDIA_AUDIO",
    "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
    "android.permission.READ_CONTACTS",
    "android.permission.WRITE_CONTACTS",
    "android.permission.GET_ACCOUNTS",
    "android.permission.AUTHENTICATE_ACCOUNTS",
    "android.permission.READ_CALENDAR",
    "android.permission.WRITE_CALENDAR",
    "android.permission.NFC",
    "android.permission.BLUETOOTH",
    "android.permission.BLUETOOTH_CONNECT",
    "android.permission.BLUETOOTH_SCAN",
    "android.permission.BLUETOOTH_ADVERTISE",
    "android.permission.USE_FINGERPRINT",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.QUERY_ALL_PACKAGES",
]

SPECIAL_USE_PROPERTY = (
    '            <property\n'
    '                android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"\n'
    '                android:value="virtual_app_container" />\n'
)


def patch_manifest():
    path = pathlib.Path("Bcore/src/main/AndroidManifest.xml")
    s = path.read_text()
    s = must_replace(
        s,
        '<application\n        android:usesCleartextTraffic="true">',
        "<application>",
        "usesCleartextTraffic",
    )
    blocks = re.findall(r"[ \t]*<uses-permission(?:-sdk-23)?\b[^>]*?/>\s*\n?", s, re.S)
    perms = []
    for block in blocks:
        match = re.search(r'android:name="([^"]+)"', block)
        if not match:
            continue
        name = match.group(1)
        if name in KEEP_PERMISSIONS and name not in perms:
            perms.append(name)
    first = s.index(blocks[0])
    last_block = blocks[-1]
    end = s.index(last_block) + len(last_block)
    new_block = "\n".join('    <uses-permission android:name="%s" />' % name for name in perms) + "\n"
    s = s[:first] + new_block + s[end:]
    s = s.replace(
        '<uses-feature android:name="android.hardware.camera" />',
        '<uses-feature android:name="android.hardware.camera" android:required="false" />',
    )
    # Android 14+ needs a subtype property for specialUse foreground services.
    s = must_replace(
        s,
        '        <service\n'
        '            android:name="top.niunaijun.blackbox.core.system.DaemonService"\n'
        '            android:exported="false"\n'
        '            android:process="@string/black_box_service_name"\n'
        '            android:foregroundServiceType="specialUse" />',
        '        <service\n'
        '            android:name="top.niunaijun.blackbox.core.system.DaemonService"\n'
        '            android:exported="false"\n'
        '            android:process="@string/black_box_service_name"\n'
        '            android:foregroundServiceType="specialUse">\n'
        + SPECIAL_USE_PROPERTY
        + '        </service>',
        "DaemonService specialUse property",
    )
    s = must_replace(
        s,
        '        <service\n'
        '            android:name="top.niunaijun.blackbox.core.system.DaemonService$DaemonInnerService"\n'
        '            android:exported="false"\n'
        '            android:process="@string/black_box_service_name"\n'
        '            android:foregroundServiceType="specialUse" />',
        '        <service\n'
        '            android:name="top.niunaijun.blackbox.core.system.DaemonService$DaemonInnerService"\n'
        '            android:exported="false"\n'
        '            android:process="@string/black_box_service_name"\n'
        '            android:foregroundServiceType="specialUse">\n'
        + SPECIAL_USE_PROPERTY
        + '        </service>',
        "DaemonInnerService specialUse property",
    )
    s = must_replace(
        s,
        '            android:permission="android.permission.BIND_VPN_SERVICE"\n'
        '            android:foregroundServiceType="specialUse">\n'
        '            <intent-filter>',
        '            android:permission="android.permission.BIND_VPN_SERVICE"\n'
        '            android:foregroundServiceType="specialUse">\n'
        + SPECIAL_USE_PROPERTY
        + '            <intent-filter>',
        "ProxyVpnService specialUse property",
    )
    path.write_text(s)
    print("Engine manifest permissions kept: %d of %d" % (len(perms), len(KEEP_PERMISSIONS)))


def patch_split_and_errors():
    # InstallOption: carry split APK paths from host PackageInfo into the engine.
    path = pathlib.Path("Bcore/src/main/java/top/niunaijun/blackbox/entity/pm/InstallOption.java")
    s = path.read_text()
    s = must_replace(s,
        "    public int flags = 0;\n",
        "    public int flags = 0;\n    public String[] splitPaths = new String[0];\n",
        "InstallOption field")
    s = must_replace(s,
        "        dest.writeInt(this.flags);\n",
        "        dest.writeInt(this.flags);\n        dest.writeStringArray(this.splitPaths == null ? new String[0] : this.splitPaths);\n",
        "InstallOption write")
    s = must_replace(s,
        "        this.flags = in.readInt();\n",
        "        this.flags = in.readInt();\n        try { String[] p = in.createStringArray(); this.splitPaths = p == null ? new String[0] : p; } catch (Throwable ignored) { this.splitPaths = new String[0]; }\n",
        "InstallOption read")
    path.write_text(s)

    # BlackBoxCore: package-name overload collects base + split APK paths.
    path = pathlib.Path("Bcore/src/main/java/top/niunaijun/blackbox/BlackBoxCore.java")
    s = path.read_text()
    old = """            PackageInfo packageInfo = getPackageManager().getPackageInfo(packageName, 0);
            return getBPackageManager().installPackageAsUser(packageInfo.applicationInfo.sourceDir, InstallOption.installBySystem(), userId);
        } catch (PackageManager.NameNotFoundException e) {
            e.printStackTrace();
            return new InstallResult().installError(e.getMessage());
        }"""
    new = """            PackageInfo packageInfo = getPackageManager().getPackageInfo(packageName, 0);
            InstallOption option = InstallOption.installBySystem();
            java.util.List<String> splits = new java.util.ArrayList<>();
            android.content.pm.ApplicationInfo appInfo = packageInfo.applicationInfo;
            if (appInfo != null) {
                if (appInfo.splitSourceDirs != null) {
                    for (String split : appInfo.splitSourceDirs) {
                        if (split != null && !split.isEmpty() && !splits.contains(split)) splits.add(split);
                    }
                }
                if (appInfo.splitPublicSourceDirs != null) {
                    for (String split : appInfo.splitPublicSourceDirs) {
                        if (split != null && !split.isEmpty() && !splits.contains(split)) splits.add(split);
                    }
                }
            }
            option.splitPaths = splits.toArray(new String[0]);
            return getBPackageManager().installPackageAsUser(appInfo.sourceDir, option, userId);
        } catch (PackageManager.NameNotFoundException e) {
            Slog.w(TAG, "Package not found: " + packageName);
            return new InstallResult().installError("package not found");
        }"""
    s = must_replace(s, old, new, "BlackBoxCore package install")
    path.write_text(s)

    # CopyExecutor: copy split APK parts next to base.apk for storage installs.
    path = pathlib.Path("Bcore/src/main/java/top/niunaijun/blackbox/core/system/pm/installer/CopyExecutor.java")
    s = path.read_text()
    old = """                newFile.setReadOnly();
                
                ps.pkg.baseCodePath = newFile.getAbsolutePath();
            } catch (IOException e) {
                e.printStackTrace();
                return -1;
            }"""
    new = """                newFile.setReadOnly();
                ps.pkg.baseCodePath = newFile.getAbsolutePath();

                // Mobetta Accounts: copy each split APK part next to the base APK.
                if (option.splitPaths != null && option.splitPaths.length > 0) {
                    java.util.List<String> copiedSplits = new java.util.ArrayList<>();
                    int splitIndex = 0;
                    for (String splitPath : option.splitPaths) {
                        if (splitPath == null || splitPath.isEmpty()) continue;
                        File splitSrc = new File(splitPath);
                        if (!splitSrc.isFile()) continue;
                        File splitDst = new File(newFile.getParentFile(), "split_" + (splitIndex++) + ".apk");
                        FileUtils.copyFile(splitSrc, splitDst);
                        splitDst.setReadOnly();
                        copiedSplits.add(splitDst.getAbsolutePath());
                    }
                    option.splitPaths = copiedSplits.toArray(new String[0]);
                }
            } catch (IOException e) {
                e.printStackTrace();
                return -1;
            }"""
    s = must_replace(s, old, new, "CopyExecutor split copy")
    # Also copy native libs from split APKs when they exist.
    old2 = """            if (!option.isFlag(InstallOption.FLAG_SYSTEM)) {
                NativeUtils.copyNativeLib(new File(ps.pkg.baseCodePath), BEnvironment.getAppLibDir(ps.pkg.packageName));
            }"""
    new2 = """            if (!option.isFlag(InstallOption.FLAG_SYSTEM)) {
                NativeUtils.copyNativeLib(new File(ps.pkg.baseCodePath), BEnvironment.getAppLibDir(ps.pkg.packageName));
                if (option.splitPaths != null) {
                    for (String splitPath : option.splitPaths) {
                        if (splitPath != null && !splitPath.isEmpty()) {
                            try {
                                NativeUtils.copyNativeLib(new File(splitPath), BEnvironment.getAppLibDir(ps.pkg.packageName));
                            } catch (Throwable ignored) {}
                        }
                    }
                }
            }"""
    s = must_replace(s, old2, new2, "CopyExecutor split libs")
    path.write_text(s)

    # BPackage: register split APK paths for the virtual package.
    path = pathlib.Path("Bcore/src/main/java/top/niunaijun/blackbox/core/system/pm/BPackage.java")
    s = path.read_text()
    s = must_replace(s,
        "    public InstallOption installOption;\n",
        "    public InstallOption installOption;\n    public String[] splitPaths = new String[0];\n",
        "BPackage splitPaths field")
    s = must_replace(s,
        "        this.reqFeatures = aPackage.reqFeatures;\n    }",
        "        this.reqFeatures = aPackage.reqFeatures;\n        this.splitPaths = aPackage.applicationInfo != null && aPackage.applicationInfo.splitSourceDirs != null\n                ? aPackage.applicationInfo.splitSourceDirs : new String[0];\n    }",
        "BPackage splitPaths ctor")
    s = must_replace(s,
        "        this.installOption = in.readParcelable(InstallOption.class.getClassLoader());\n    }",
        "        this.installOption = in.readParcelable(InstallOption.class.getClassLoader());\n        try { String[] p = in.createStringArray(); this.splitPaths = p == null ? new String[0] : p; } catch (Throwable ignored) { this.splitPaths = new String[0]; }\n    }",
        "BPackage splitPaths read")
    s = must_replace(s,
        "        dest.writeParcelable(this.installOption, flags);\n    }",
        "        dest.writeParcelable(this.installOption, flags);\n        dest.writeStringArray(this.splitPaths == null ? new String[0] : this.splitPaths);\n    }",
        "BPackage splitPaths write")
    path.write_text(s)

    # PackageManagerCompat: add splits to ApplicationInfo and resources.
    path = pathlib.Path("Bcore/src/main/java/top/niunaijun/blackbox/core/system/pm/PackageManagerCompat.java")
    s = path.read_text()
    old = """        ai.publicSourceDir = sourceDir;
        ai.sourceDir = sourceDir;
        ai.uid = p.mExtras.appId;"""
    new = """        ai.publicSourceDir = sourceDir;
        ai.sourceDir = sourceDir;
        String[] splitPaths = null;
        if (p.splitPaths != null && p.splitPaths.length > 0) {
            splitPaths = p.splitPaths;
        } else if (p.installOption != null && p.installOption.splitPaths != null && p.installOption.splitPaths.length > 0) {
            splitPaths = p.installOption.splitPaths;
        }
        if (splitPaths != null && splitPaths.length > 0) {
            java.util.List<String> existing = new java.util.ArrayList<>();
            if (ai.splitSourceDirs != null) for (String s : ai.splitSourceDirs) if (s != null && !s.isEmpty()) existing.add(s);
            for (String s : splitPaths) if (s != null && !s.isEmpty() && !existing.contains(s)) existing.add(s);
            ai.splitSourceDirs = existing.toArray(new String[0]);
            ai.splitPublicSourceDirs = existing.toArray(new String[0]);
        }
        ai.uid = p.mExtras.appId;"""
    s = must_replace(s, old, new, "generateApplicationInfo splits")
    old2 = """            AssetManager assets = BRAssetManager.get()._new();
            BRAssetManager.get(assets).addAssetPath(ps.pkg.baseCodePath);"""
    new2 = """            AssetManager assets = BRAssetManager.get()._new();
            BRAssetManager.get(assets).addAssetPath(ps.pkg.baseCodePath);
            String[] splitPaths = ps.pkg.splitPaths;
            if ((splitPaths == null || splitPaths.length == 0) && ps.installOption != null) {
                splitPaths = ps.installOption.splitPaths;
            }
            if (splitPaths != null) {
                for (String splitPath : splitPaths) {
                    if (splitPath != null && !splitPath.isEmpty()) {
                        BRAssetManager.get(assets).addAssetPath(splitPath);
                    }
                }
            }"""
    s = must_replace(s, old2, new2, "getResources splits")
    path.write_text(s)

    # BActivityThread: put all split APK paths on the app class loader.
    path = pathlib.Path("Bcore/src/main/java/top/niunaijun/blackbox/app/BActivityThread.java")
    s = path.read_text()
    old = """    private ClassLoader getClassLoader(android.content.pm.ApplicationInfo appInfo) {
        try {
            
            String sourceDir = appInfo.sourceDir;
            if (sourceDir != null) {
                return new dalvik.system.PathClassLoader(sourceDir, ClassLoader.getSystemClassLoader());
            }"""
    new = """    private ClassLoader getClassLoader(android.content.pm.ApplicationInfo appInfo) {
        try {
            
            String sourceDir = appInfo.sourceDir;
            if (sourceDir != null) {
                StringBuilder cp = new StringBuilder(sourceDir);
                String[] splits = appInfo.splitSourceDirs;
                if (splits == null || splits.length == 0) splits = appInfo.splitPublicSourceDirs;
                if (splits != null) {
                    for (String split : splits) {
                        if (split != null && !split.isEmpty() && cp.indexOf(split) < 0) {
                            cp.append(java.io.File.pathSeparator).append(split);
                        }
                    }
                }
                return new dalvik.system.PathClassLoader(cp.toString(), ClassLoader.getSystemClassLoader());
            }"""
    s = must_replace(s, old, new, "BActivityThread split classloader")
    path.write_text(s)


COMPONENTS_METHODS = '''
            // Mobetta Accounts: repair clones saved by older builds that have no components.
            try {
                if (value.pkg.activities == null || value.pkg.activities.isEmpty()) {
                    boolean isSystem = value.installOption != null
                            && value.installOption.isFlag(InstallOption.FLAG_SYSTEM);
                    populateComponentsFromPackageInfo(value, value.pkg.packageName,
                            value.pkg.baseCodePath, isSystem);
                    if (value.pkg.activities != null && !value.pkg.activities.isEmpty()) {
                        value.save();
                    }
                }
            } catch (Throwable t) {
                Slog.w(TAG, "repair components failed: " + t.getMessage());
            }
'''

COMPONENT_HELPERS = '''
    /**
     * Mobetta Accounts: fill the virtual package component list from PackageInfo.
     * Used on API 33+ where the framework APK parser no longer gives components.
     * Also adds MAIN/LAUNCHER and MAIN/INFO filters for the start activity.
     */
    private void populateComponentsFromPackageInfo(BPackageSettings settings, String packageName,
                                                   String apkPath, boolean systemInstall) {
        try {
            int fullFlags = PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES
                    | PackageManager.GET_RECEIVERS | PackageManager.GET_PROVIDERS
                    | PackageManager.GET_META_DATA | PackageManager.GET_PERMISSIONS;
            PackageInfo pi = null;
            if (systemInstall) {
                try {
                    pi = BlackBoxCore.getPackageManager().getPackageInfo(packageName, fullFlags);
                } catch (Throwable ignored) {
                    pi = null;
                }
            }
            if (pi == null) {
                pi = top.niunaijun.blackbox.utils.compat.PackageParserFix.parseApk(
                        BlackBoxCore.getContext(), apkPath);
            }
            if (pi == null) {
                return;
            }
            BPackage pkg = settings.pkg;
            if (pkg.activities != null && pkg.activities.isEmpty() && pi.activities != null) {
                for (ActivityInfo ai : pi.activities) {
                    if (ai == null || ai.name == null) continue;
                    ActivityInfo copy = new ActivityInfo(ai);
                    if (copy.targetActivity != null && !copy.targetActivity.isEmpty()) {
                        copy.name = copy.targetActivity.startsWith(".")
                                ? packageName + copy.targetActivity : copy.targetActivity;
                    }
                    pkg.activities.add(new BPackage.Activity(copy));
                }
            }
            if (pkg.receivers != null && pkg.receivers.isEmpty() && pi.receivers != null) {
                for (ActivityInfo ai : pi.receivers) {
                    if (ai == null || ai.name == null) continue;
                    pkg.receivers.add(new BPackage.Activity(new ActivityInfo(ai)));
                }
            }
            if (pkg.services != null && pkg.services.isEmpty() && pi.services != null) {
                for (ServiceInfo si : pi.services) {
                    if (si == null || si.name == null) continue;
                    pkg.services.add(new BPackage.Service(new ServiceInfo(si)));
                }
            }
            if (pkg.providers != null && pkg.providers.isEmpty() && pi.providers != null) {
                for (ProviderInfo pri : pi.providers) {
                    if (pri == null || pri.name == null) continue;
                    BPackage.Provider provider = new BPackage.Provider(new ProviderInfo(pri));
                    pkg.providers.add(provider);
                }
            }
            addLauncherIntentFilters(pkg, packageName, pi);
            Slog.d(TAG, "components from PackageInfo for " + packageName
                    + ": activities=" + pkg.activities.size()
                    + " services=" + pkg.services.size()
                    + " receivers=" + pkg.receivers.size()
                    + " providers=" + pkg.providers.size());
        } catch (Throwable t) {
            Slog.e(TAG, "populateComponentsFromPackageInfo failed for " + packageName
                    + ": " + t.getMessage());
            t.printStackTrace();
        }
    }

    private void addLauncherIntentFilters(BPackage pkg, String packageName, PackageInfo pi) {
        ComponentName launcher = null;
        try {
            Intent hostLaunch = BlackBoxCore.getPackageManager().getLaunchIntentForPackage(packageName);
            if (hostLaunch != null) {
                launcher = hostLaunch.getComponent();
            }
        } catch (Throwable ignored) {
        }
        if (launcher == null) {
            try {
                Intent query = new Intent(Intent.ACTION_MAIN);
                query.addCategory(Intent.CATEGORY_LAUNCHER);
                query.setPackage(packageName);
                List<ResolveInfo> ris = BlackBoxCore.getPackageManager().queryIntentActivities(query, 0);
                if (ris != null && !ris.isEmpty() && ris.get(0).activityInfo != null) {
                    ActivityInfo ai = ris.get(0).activityInfo;
                    launcher = new ComponentName(ai.packageName, ai.name);
                }
            } catch (Throwable ignored) {
            }
        }
        if (launcher == null) {
            Slog.w(TAG, "No launcher activity found for " + packageName);
            return;
        }
        if (launcher.getClassName() == null) {
            return;
        }
        String className = launcher.getClassName();
        if (className.startsWith(".")) {
            className = packageName + className;
        }
        BPackage.Activity target = null;
        for (BPackage.Activity a : pkg.activities) {
            if (a.info != null && className.equals(a.info.name)) {
                target = a;
                break;
            }
        }
        if (target == null) {
            // Activity aliases and split-only components: ask the host PackageManager.
            try {
                ActivityInfo ai = BlackBoxCore.getPackageManager()
                        .getActivityInfo(new ComponentName(packageName, className), 0);
                if (ai != null) {
                    ActivityInfo copy = new ActivityInfo(ai);
                    if (copy.targetActivity != null && !copy.targetActivity.isEmpty()) {
                        copy.name = copy.targetActivity.startsWith(".")
                                ? packageName + copy.targetActivity : copy.targetActivity;
                    }
                    target = new BPackage.Activity(copy);
                    pkg.activities.add(target);
                }
            } catch (Throwable ignored) {
            }
        }
        if (target == null) {
            Slog.w(TAG, "Launcher component not found for " + packageName + ": " + className);
            return;
        }
        if (!hasActivityFilter(target, Intent.CATEGORY_LAUNCHER)) {
            IntentFilter filter = new IntentFilter(Intent.ACTION_MAIN);
            filter.addCategory(Intent.CATEGORY_LAUNCHER);
            filter.addCategory(Intent.CATEGORY_DEFAULT);
            target.intents.add(new BPackage.ActivityIntentInfo(filter));
        }
        if (!hasActivityFilter(target, Intent.CATEGORY_INFO)) {
            IntentFilter infoFilter = new IntentFilter(Intent.ACTION_MAIN);
            infoFilter.addCategory(Intent.CATEGORY_INFO);
            target.intents.add(new BPackage.ActivityIntentInfo(infoFilter));
        }
    }

    private boolean hasActivityFilter(BPackage.Activity activity, String category) {
        if (activity.intents == null) {
            return false;
        }
        for (BPackage.ActivityIntentInfo intent : activity.intents) {
            if (intent.intentFilter != null
                    && Intent.ACTION_MAIN.equals(intent.intentFilter.getAction(0))
                    && intent.intentFilter.hasCategory(category)) {
                return true;
            }
        }
        return false;
    }
'''


def patch_launch_components():
    # BPackage: constructors that accept PackageInfo component infos directly.
    path = pathlib.Path("Bcore/src/main/java/top/niunaijun/blackbox/core/system/pm/BPackage.java")
    s = path.read_text()
    s = must_replace(s,
        "    public final static class Activity extends Component<ActivityIntentInfo> {\n        public ActivityInfo info;\n\n        public Activity(PackageParser.Activity activity) {",
        "    public final static class Activity extends Component<ActivityIntentInfo> {\n        public ActivityInfo info;\n\n        public Activity(ActivityInfo info) {\n            this.className = info.name;\n            this.info = info;\n            this.intents = new ArrayList<>();\n        }\n\n        public Activity(PackageParser.Activity activity) {",
        "BPackage Activity ctor")
    s = must_replace(s,
        "    public static final class Service extends Component<ServiceIntentInfo> {\n        public ServiceInfo info;\n\n        public Service(PackageParser.Service service) {",
        "    public static final class Service extends Component<ServiceIntentInfo> {\n        public ServiceInfo info;\n\n        public Service(ServiceInfo info) {\n            this.className = info.name;\n            this.info = info;\n            this.intents = new ArrayList<>();\n        }\n\n        public Service(PackageParser.Service service) {",
        "BPackage Service ctor")
    s = must_replace(s,
        "    public static final class Provider extends Component<ProviderIntentInfo> {\n        public ProviderInfo info;\n\n        public Provider(PackageParser.Provider provider) {",
        "    public static final class Provider extends Component<ProviderIntentInfo> {\n        public ProviderInfo info;\n\n        public Provider(ProviderInfo info) {\n            this.className = info.name;\n            this.info = info;\n            this.intents = new ArrayList<>();\n        }\n\n        public Provider(PackageParser.Provider provider) {",
        "BPackage Provider ctor")
    s = must_replace(s,
        "        public ActivityIntentInfo(PackageParser.IntentInfo intentInfo) {\n            super(intentInfo);\n        }",
        "        public ActivityIntentInfo(PackageParser.IntentInfo intentInfo) {\n            super(intentInfo);\n        }\n\n        public ActivityIntentInfo(IntentFilter filter) {\n            super(filter);\n        }",
        "ActivityIntentInfo ctor")
    s = must_replace(s,
        "        public ServiceIntentInfo(PackageParser.IntentInfo intentInfo) {\n            super(intentInfo);\n        }",
        "        public ServiceIntentInfo(PackageParser.IntentInfo intentInfo) {\n            super(intentInfo);\n        }\n\n        public ServiceIntentInfo(IntentFilter filter) {\n            super(filter);\n        }",
        "ServiceIntentInfo ctor")
    s = must_replace(s,
        "        public ProviderIntentInfo(PackageParser.IntentInfo intentInfo) {\n            super(intentInfo);\n        }",
        "        public ProviderIntentInfo(PackageParser.IntentInfo intentInfo) {\n            super(intentInfo);\n        }\n\n        public ProviderIntentInfo(IntentFilter filter) {\n            super(filter);\n        }",
        "ProviderIntentInfo ctor")
    s = must_replace(s,
        "        public IntentInfo(PackageParser.IntentInfo intentInfo) {\n            this.intentFilter = intentInfo;",
        "        public IntentInfo(IntentFilter filter) {\n            this.intentFilter = filter;\n        }\n\n        public IntentInfo(PackageParser.IntentInfo intentInfo) {\n            this.intentFilter = intentInfo;",
        "IntentInfo filter ctor")
    s = must_replace(s,
        "        public Component(Parcel parcel) {\n            this.className = parcel.readString();",
        "        public Component() {\n        }\n\n        public Component(Parcel parcel) {\n            this.className = parcel.readString();",
        "Component no-arg ctor")
    path.write_text(s)

    # BPackageManagerService: copy components from PackageInfo and repair clones at start.
    path = pathlib.Path("Bcore/src/main/java/top/niunaijun/blackbox/core/system/pm/BPackageManagerService.java")
    s = path.read_text()
    s = must_replace(s,
        "            BPackageSettings bPackageSettings = mSettings.getPackageLPw(aPackage.packageName, aPackage, option);\n",
        "            BPackageSettings bPackageSettings = mSettings.getPackageLPw(aPackage.packageName, aPackage, option);\n\n"
        "            // Mobetta Accounts: on API 33+ the parser only fills applicationInfo and\n"
        "            // permissions. Copy the components and the launcher filters from PackageInfo\n"
        "            // so the proxy activity can resolve and start the clone.\n"
        "            if (top.niunaijun.blackbox.utils.compat.PackageParserFix.needsFix()) {\n"
        "                populateComponentsFromPackageInfo(bPackageSettings, aPackage.packageName,\n"
        "                        apkFile.getAbsolutePath(), option.isFlag(InstallOption.FLAG_SYSTEM));\n"
        "            }\n",
        "install populate components")
    s = must_replace(s,
        "    @Override\n    public void systemReady() {\n        mSettings.scanPackage();\n        for (BPackageSettings value : mPackages.values()) {\n            mComponentResolver.removeAllComponents(value.pkg);\n            mComponentResolver.addAllComponents(value.pkg);\n        }\n    }",
        "    @Override\n    public void systemReady() {\n        mSettings.scanPackage();\n        for (BPackageSettings value : mPackages.values()) {\n"
        + COMPONENTS_METHODS
        + "            mComponentResolver.removeAllComponents(value.pkg);\n            mComponentResolver.addAllComponents(value.pkg);\n        }\n    }\n"
        + COMPONENT_HELPERS,
        "systemReady repair components")
    path.write_text(s)


def patch_multi_clone():
    # Per-user clone listing and safe multi-copy installs.
    path = Path("Bcore/src/main/java/top/niunaijun/blackbox/core/system/pm/BPackageManagerService.java")
    s = path.read_text()
    s = must_replace(s,
        "            Collection<BPackageSettings> packageSettings = mPackages.values();\n"
        "            for (BPackageSettings ps : packageSettings) {\n",
        "            Collection<BPackageSettings> packageSettings = mPackages.values();\n"
        "            for (BPackageSettings ps : packageSettings) {\n"
        "                // Mobetta Accounts: list only copies installed for this user.\n"
        "                if (!ps.getInstalled(userId)) continue;\n",
        "installed apps filter")
    s = must_replace(s,
        "                boolean removeApp = ps.getUserState().size() <= 1;\n",
        "                // Mobetta Accounts: remove shared app files only when the last copy goes.\n"
        "                int installedCopies = 0;\n"
        "                for (top.niunaijun.blackbox.core.system.pm.BPackageUserState st : ps.getUserState()) {\n"
        "                    if (st.installed) installedCopies++;\n"
        "                }\n"
        "                boolean removeApp = installedCopies <= 1;\n",
        "uninstall last copy check")
    path.write_text(s)

    path = Path("Bcore/src/main/java/top/niunaijun/blackbox/core/system/pm/installer/CreatePackageExecutor.java")
    s = path.read_text()
    s = must_replace(s,
        "        FileUtils.deleteDir(BEnvironment.getAppDir(ps.pkg.packageName));\n\n"
        "        \n"
        "        FileUtils.mkdirs(BEnvironment.getAppDir(ps.pkg.packageName));\n",
        "        // Mobetta Accounts: keep shared app files while another copy is installed.\n"
        "        boolean keepAppDir = false;\n"
        "        for (top.niunaijun.blackbox.core.system.pm.BPackageUserState st : ps.getUserState()) {\n"
        "            if (st.installed) { keepAppDir = true; break; }\n"
        "        }\n"
        "        if (!keepAppDir) {\n"
        "            FileUtils.deleteDir(BEnvironment.getAppDir(ps.pkg.packageName));\n"
        "        }\n\n"
        "        \n"
        "        FileUtils.mkdirs(BEnvironment.getAppDir(ps.pkg.packageName));\n",
        "create package keep app dir")
    path.write_text(s)

    path = Path("Bcore/src/main/java/top/niunaijun/blackbox/core/system/pm/installer/CopyExecutor.java")
    s = path.read_text()
    s = must_replace(s,
        "                if (option.isFlag(InstallOption.FLAG_URI_FILE)) {\n"
        "                    boolean b = FileUtils.renameTo(origFile, newFile);\n"
        "                    if (!b) {\n"
        "                        FileUtils.copyFile(origFile, newFile);\n"
        "                    }\n"
        "                } else {\n"
        "                    FileUtils.copyFile(origFile, newFile);\n"
        "                }\n"
        "                newFile.setReadOnly();\n",
        "                // Mobetta Accounts: reuse the shared base APK for extra copies.\n"
        "                if (!newFile.isFile() || newFile.length() == 0) {\n"
        "                    if (option.isFlag(InstallOption.FLAG_URI_FILE)) {\n"
        "                        boolean b = FileUtils.renameTo(origFile, newFile);\n"
        "                        if (!b) {\n"
        "                            FileUtils.copyFile(origFile, newFile);\n"
        "                        }\n"
        "                    } else {\n"
        "                        FileUtils.copyFile(origFile, newFile);\n"
        "                    }\n"
        "                    newFile.setReadOnly();\n"
        "                }\n",
        "copy executor reuse base apk")
    s = must_replace(s,
        "                        FileUtils.copyFile(splitSrc, splitDst);\n"
        "                        splitDst.setReadOnly();\n"
        "                        copiedSplits.add(splitDst.getAbsolutePath());\n",
        "                        // Mobetta Accounts: reuse shared split APKs for extra copies.\n"
        "                        if (!splitDst.exists()) {\n"
        "                            FileUtils.copyFile(splitSrc, splitDst);\n"
        "                            splitDst.setReadOnly();\n"
        "                        }\n"
        "                        copiedSplits.add(splitDst.getAbsolutePath());\n",
        "copy executor reuse split apks")
    path.write_text(s)


def main():
    patch_log_sender()
    patch_blackbox_core()
    patch_manifest()
    patch_split_and_errors()
    patch_launch_components()
    patch_multi_clone()
    print("BlackBox Reborn engine prepared for Mobetta Accounts.")


if __name__ == "__main__":
    main()



