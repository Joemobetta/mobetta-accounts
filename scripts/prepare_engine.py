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
"""
import pathlib
import re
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
        if name.startswith("android.permission.") and name not in perms:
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
    path.write_text(s)
    print("Engine manifest permissions kept: %d" % len(perms))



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


def main():
    patch_log_sender()
    patch_blackbox_core()
    patch_manifest()
    patch_split_and_errors()
    print("BlackBox Reborn engine prepared for Mobetta Accounts.")


if __name__ == "__main__":
    main()
