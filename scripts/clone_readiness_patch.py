#!/usr/bin/env python3
"""Apply the Mobetta Accounts 2.5.0 clone readiness fixes to the patched engine source.

Run from the project root after scripts/prepare_engine.py.

Fixes:
1. Give every injected component an owner package, so getComponentName() does not
   crash with a NullPointerException on Android 14.
2. Store the APK path (baseCodePath and sourceDir) on parsed packages.
3. After install, reload settings, register components, and check that the user
   can resolve the start activity. Report real errors instead of false success.
4. Repair old saved copies at service start with a try/catch per package, so one
   bad copy does not stop the other copies from loading.
5. Copy APK files through a temp file and only reuse a copy of the full size.
"""
import sys
from pathlib import Path


def must_replace(text, old, new, label):
    if old not in text:
        print("ERROR: could not find block: " + label, file=sys.stderr)
        sys.exit(1)
    return text.replace(old, new, 1)


HELPERS = '''
    /** Mobetta Accounts: make sure the clone has a usable APK path and correct owner links. */
    private void repairPackageFiles(BPackageSettings settings) {
        if (settings == null || settings.pkg == null) return;
        BPackage pkg = settings.pkg;
        boolean isSystem = pkg.installOption != null
                && pkg.installOption.isFlag(InstallOption.FLAG_SYSTEM);
        if (isSystem) {
            try {
                PackageInfo hostInfo = BlackBoxCore.getPackageManager()
                        .getPackageInfo(pkg.packageName, 0);
                if (hostInfo != null && hostInfo.applicationInfo != null
                        && hostInfo.applicationInfo.sourceDir != null) {
                    String hostPath = hostInfo.applicationInfo.sourceDir;
                    if (pkg.baseCodePath == null || pkg.baseCodePath.isEmpty()
                            || !new File(pkg.baseCodePath).isFile()) {
                        pkg.baseCodePath = hostPath;
                    }
                }
            } catch (Throwable ignored) {
            }
        } else {
            File sharedApk = BEnvironment.getBaseApkDir(pkg.packageName);
            if ((pkg.baseCodePath == null || pkg.baseCodePath.isEmpty()
                    || !new File(pkg.baseCodePath).isFile())
                    && sharedApk.isFile() && sharedApk.length() > 0) {
                pkg.baseCodePath = sharedApk.getAbsolutePath();
            }
        }
        if (pkg.applicationInfo != null && pkg.baseCodePath != null && !pkg.baseCodePath.isEmpty()) {
            pkg.applicationInfo.sourceDir = pkg.baseCodePath;
            pkg.applicationInfo.publicSourceDir = pkg.baseCodePath;
        }
    }

    /** Mobetta Accounts: make sure every component has an owner and the launcher filter exists. */
    private void ensurePackageComponents(BPackageSettings settings) {
        if (settings == null || settings.pkg == null) return;
        BPackage pkg = settings.pkg;
        boolean isSystem = pkg.installOption != null
                && pkg.installOption.isFlag(InstallOption.FLAG_SYSTEM);
        boolean missing = pkg.activities == null || pkg.activities.isEmpty();
        if (!missing) {
            for (BPackage.Activity a : pkg.activities) {
                if (a == null || a.info == null || a.className == null) {
                    missing = true;
                    break;
                }
            }
        }
        try {
            if (missing) {
                pkg.activities = new ArrayList<>(0);
                pkg.receivers = new ArrayList<>(0);
                pkg.services = new ArrayList<>(0);
                pkg.providers = new ArrayList<>(0);
                populateComponentsFromPackageInfo(settings, pkg.packageName, pkg.baseCodePath, isSystem);
            } else {
                for (BPackage.Activity a : pkg.activities) { a.owner = pkg; }
                if (pkg.receivers != null) for (BPackage.Activity a : pkg.receivers) { a.owner = pkg; }
                if (pkg.services != null) for (BPackage.Service s : pkg.services) { s.owner = pkg; }
                if (pkg.providers != null) for (BPackage.Provider p : pkg.providers) { p.owner = pkg; }
                addLauncherIntentFilters(pkg, pkg.packageName, null);
            }
        } catch (Throwable t) {
            Slog.w(TAG, "ensurePackageComponents failed for " + pkg.packageName + ": " + t.getMessage());
        }
    }

    /** Mobetta Accounts: a clone is ready only when its user has a start screen and its APK file. */
    private boolean isCloneReadyLocked(String packageName, int userId) {
        if (!sUserManager.exists(userId)) return false;
        if (!isInstalled(packageName, userId)) return false;
        BPackageSettings ps = mPackages.get(packageName);
        if (ps == null || ps.pkg == null) return false;
        String base = ps.pkg.baseCodePath;
        if (base == null || base.isEmpty()) return false;
        try {
            File apk = new File(base);
            if (!apk.isFile() || apk.length() == 0) return false;
        } catch (Throwable t) {
            return false;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.addCategory(Intent.CATEGORY_LAUNCHER);
            intent.setPackage(packageName);
            List<ResolveInfo> ris = mComponentResolver.queryActivities(intent, null, 0, ps.pkg.activities, userId);
            if (ris == null || ris.isEmpty() || ris.get(0).activityInfo == null
                    || ris.get(0).activityInfo.name == null) {
                return false;
            }
            ActivityInfo ai = ris.get(0).activityInfo;
            ComponentName cn = new ComponentName(packageName, ai.name);
            return getActivityInfo(cn, 0, userId) != null;
        } catch (Throwable t) {
            Slog.w(TAG, "ready check failed for " + packageName + " user=" + userId + ": " + t.getMessage());
            return false;
        }
    }
'''


def patch_package_manager_service():
    path = Path("Bcore/src/main/java/top/niunaijun/blackbox/core/system/pm/BPackageManagerService.java")
    s = path.read_text()

    # Every component built from PackageInfo needs its owner package.
    s = must_replace(s,
        "                    pkg.activities.add(new BPackage.Activity(copy));\n",
        "                    BPackage.Activity activity = new BPackage.Activity(copy);\n"
        "                    activity.owner = pkg;\n"
        "                    pkg.activities.add(activity);\n",
        "owner for activities")
    s = must_replace(s,
        "                    pkg.receivers.add(new BPackage.Activity(new ActivityInfo(ai)));\n",
        "                    BPackage.Activity receiver = new BPackage.Activity(new ActivityInfo(ai));\n"
        "                    receiver.owner = pkg;\n"
        "                    pkg.receivers.add(receiver);\n",
        "owner for receivers")
    s = must_replace(s,
        "                    pkg.services.add(new BPackage.Service(new ServiceInfo(si)));\n",
        "                    BPackage.Service service = new BPackage.Service(new ServiceInfo(si));\n"
        "                    service.owner = pkg;\n"
        "                    pkg.services.add(service);\n",
        "owner for services")
    s = must_replace(s,
        "                    BPackage.Provider provider = new BPackage.Provider(new ProviderInfo(pri));\n"
        "                    pkg.providers.add(provider);\n",
        "                    BPackage.Provider provider = new BPackage.Provider(new ProviderInfo(pri));\n"
        "                    provider.owner = pkg;\n"
        "                    pkg.providers.add(provider);\n",
        "owner for providers")
    s = must_replace(s,
        "                    target = new BPackage.Activity(copy);\n"
        "                    pkg.activities.add(target);\n",
        "                    target = new BPackage.Activity(copy);\n"
        "                    target.owner = pkg;\n"
        "                    pkg.activities.add(target);\n",
        "owner for launcher target")

    # Repair each saved copy in its own try/catch and add the new helpers.
    old_sysready = (
        "    @Override\n"
        "    public void systemReady() {\n"
        "        mSettings.scanPackage();\n"
        "        for (BPackageSettings value : mPackages.values()) {\n"
        "\n"
        "            // Mobetta Accounts: repair clones saved by older builds that have no components.\n"
        "            try {\n"
        "                if (value.pkg.activities == null || value.pkg.activities.isEmpty()) {\n"
        "                    boolean isSystem = value.installOption != null\n"
        "                            && value.installOption.isFlag(InstallOption.FLAG_SYSTEM);\n"
        "                    populateComponentsFromPackageInfo(value, value.pkg.packageName,\n"
        "                            value.pkg.baseCodePath, isSystem);\n"
        "                    if (value.pkg.activities != null && !value.pkg.activities.isEmpty()) {\n"
        "                        value.save();\n"
        "                    }\n"
        "                }\n"
        "            } catch (Throwable t) {\n"
        "                Slog.w(TAG, \"repair components failed: \" + t.getMessage());\n"
        "            }\n"
        "            mComponentResolver.removeAllComponents(value.pkg);\n"
        "            mComponentResolver.addAllComponents(value.pkg);\n"
        "        }\n"
        "    }\n"
    )
    new_sysready = (
        "    @Override\n"
        "    public void systemReady() {\n"
        "        mSettings.scanPackage();\n"
        "        for (BPackageSettings value : mPackages.values()) {\n"
        "            try {\n"
        "                repairPackageFiles(value);\n"
        "                ensurePackageComponents(value);\n"
        "                value.pkg.mExtras = value;\n"
        "                value.save();\n"
        "                mComponentResolver.removeAllComponents(value.pkg);\n"
        "                mComponentResolver.addAllComponents(value.pkg);\n"
        "            } catch (Throwable t) {\n"
        "                Slog.w(TAG, \"repair clone failed for \" + value.pkg.packageName + \": \" + t.getMessage());\n"
        "            }\n"
        "        }\n"
        "    }\n"
    )
    s = must_replace(s, old_sysready, new_sysready, "systemReady per-package repair")

    # Parser: record the real APK path on API 33+ packages.
    s = must_replace(s,
        "            // applicationInfo\n"
        "            pkg.applicationInfo = pi.applicationInfo;\n"
        "\n"
        "            // mSignatures — set via reflection (field may be private)\n",
        "            // applicationInfo\n"
        "            pkg.applicationInfo = pi.applicationInfo;\n"
        "            // Mobetta Accounts: record the APK path so the clone can load its code.\n"
        "            try {\n"
        "                java.lang.reflect.Field baseField = pkgClass.getDeclaredField(\"baseCodePath\");\n"
        "                baseField.setAccessible(true);\n"
        "                baseField.set(pkg, pi.applicationInfo != null && pi.applicationInfo.sourceDir != null\n"
        "                        ? pi.applicationInfo.sourceDir : file);\n"
        "            } catch (Throwable t) {\n"
        "                Slog.w(TAG, \"baseCodePath field not found: \" + t.getMessage());\n"
        "            }\n"
        "\n"
        "            // mSignatures — set via reflection (field may be private)\n",
        "parser baseCodePath")

    # Install: reload settings, register components, verify readiness, report real errors.
    old_install = (
        "            synchronized (mPackages) {\n"
        "                bPackageSettings.setInstalled(true, userId);\n"
        "                bPackageSettings.save();\n"
        "            }\n"
        "            mComponentResolver.removeAllComponents(bPackageSettings.pkg);\n"
        "            mComponentResolver.addAllComponents(bPackageSettings.pkg);\n"
        "            mSettings.scanPackage(aPackage.packageName);\n"
        "            onPackageInstalled(bPackageSettings.pkg.packageName, userId);\n"
        "            return result;\n"
        "        } catch (Throwable t) {\n"
        "            t.printStackTrace();\n"
        "        } finally {\n"
    )
    new_install = (
        "            synchronized (mPackages) {\n"
        "                bPackageSettings.setInstalled(true, userId);\n"
        "                if (!bPackageSettings.save()) {\n"
        "                    bPackageSettings.setInstalled(false, userId);\n"
        "                    return result.installError(\"could not save clone settings\");\n"
        "                }\n"
        "            }\n"
        "            try {\n"
        "                // Mobetta Accounts: reload the saved settings first, then register the\n"
        "                // components from that same object so the resolver and the user state\n"
        "                // always belong to the same BPackageSettings.\n"
        "                mSettings.scanPackage(aPackage.packageName);\n"
        "                BPackageSettings ready = mPackages.get(aPackage.packageName);\n"
        "                if (ready == null) {\n"
        "                    throw new IllegalStateException(\"clone settings missing after save\");\n"
        "                }\n"
        "                repairPackageFiles(ready);\n"
        "                ensurePackageComponents(ready);\n"
        "                ready.pkg.mExtras = ready;\n"
        "                ready.save();\n"
        "                mComponentResolver.removeAllComponents(ready.pkg);\n"
        "                mComponentResolver.addAllComponents(ready.pkg);\n"
        "                if (!isCloneReadyLocked(aPackage.packageName, userId)) {\n"
        "                    throw new IllegalStateException(\"clone is not ready for user \" + userId);\n"
        "                }\n"
        "            } catch (Throwable t) {\n"
        "                Slog.e(TAG, \"clone setup failed for \" + aPackage.packageName + \" user=\" + userId\n"
        "                        + \": \" + t.getClass().getName() + \": \" + t.getMessage());\n"
        "                try {\n"
        "                    BPackageSettings failed = mPackages.get(aPackage.packageName);\n"
        "                    if (failed != null) {\n"
        "                        synchronized (mPackages) {\n"
        "                            failed.setInstalled(false, userId);\n"
        "                            failed.save();\n"
        "                        }\n"
        "                        ensurePackageComponents(failed);\n"
        "                        mComponentResolver.removeAllComponents(failed.pkg);\n"
        "                        mComponentResolver.addAllComponents(failed.pkg);\n"
        "                    }\n"
        "                } catch (Throwable ignored) {\n"
        "                }\n"
        "                return result.installError(\"clone setup failed: \" + t.getClass().getSimpleName()\n"
        "                        + (t.getMessage() != null ? \": \" + t.getMessage() : \"\"));\n"
        "            }\n"
        "            onPackageInstalled(aPackage.packageName, userId);\n"
        "            return result;\n"
        "        } catch (Throwable t) {\n"
        "            t.printStackTrace();\n"
        "            Slog.e(TAG, \"install failed for user=\" + userId + \": \"\n"
        "                    + t.getClass().getName() + \": \" + t.getMessage());\n"
        "            result.installError(\"clone setup failed: \" + t.getClass().getSimpleName()\n"
        "                    + (t.getMessage() != null ? \": \" + t.getMessage() : \"\"));\n"
        "        } finally {\n"
    )
    s = must_replace(s, old_install, new_install, "install verify and error reporting")

    # Append helpers at the end of the class.
    body = s.rstrip()
    if not body.endswith("}"):
        print("ERROR: BPackageManagerService class end not found", file=sys.stderr)
        sys.exit(1)
    s = body[:-1] + HELPERS + "}\n"
    path.write_text(s)


def patch_package_files():
    path = Path("Bcore/src/main/java/top/niunaijun/blackbox/core/system/pm/BPackage.java")
    s = path.read_text()
    s = must_replace(s,
        "        public ComponentName getComponentName() {\n"
        "            if (componentName != null) {\n"
        "                return componentName;\n"
        "            }\n"
        "            if (className != null) {\n"
        "                componentName = new ComponentName(owner.packageName,\n"
        "                        className);\n"
        "            }\n"
        "            return componentName;\n"
        "        }",
        "        public ComponentName getComponentName() {\n"
        "            if (componentName != null) {\n"
        "                return componentName;\n"
        "            }\n"
        "            if (className != null && owner != null && owner.packageName != null) {\n"
        "                componentName = new ComponentName(owner.packageName,\n"
        "                        className);\n"
        "            }\n"
        "            return componentName;\n"
        "        }",
        "BPackage component owner guard")
    s = must_replace(s,
        "        this.baseCodePath = aPackage.baseCodePath;\n",
        "        // Mobetta Accounts: PackageParser.Package(String) leaves baseCodePath null.\n"
        "        this.baseCodePath = (aPackage.baseCodePath != null && !aPackage.baseCodePath.isEmpty())\n"
        "                ? aPackage.baseCodePath\n"
        "                : (aPackage.applicationInfo != null ? aPackage.applicationInfo.sourceDir : null);\n",
        "BPackage baseCodePath fallback")
    s = must_replace(s,
        "        this.baseCodePath = in.readString();\n",
        "        this.baseCodePath = in.readString();\n"
        "        if ((this.baseCodePath == null || this.baseCodePath.isEmpty()) && this.applicationInfo != null) {\n"
        "            this.baseCodePath = this.applicationInfo.sourceDir;\n"
        "        }\n",
        "BPackage parcel baseCodePath fallback")
    path.write_text(s)


def patch_compat_and_settings():
    path = Path("Bcore/src/main/java/top/niunaijun/blackbox/core/system/pm/PackageManagerCompat.java")
    s = path.read_text()
    s = must_replace(s,
        "        if (AppSystemEnv.isBlackPackage(appInfo.packageName))\n"
        "            return false;\n",
        "        if (appInfo != null && AppSystemEnv.isBlackPackage(appInfo.packageName))\n"
        "            return false;\n",
        "checkUseInstalledOrHidden null guard")
    path.write_text(s)

    path = Path("Bcore/src/main/java/top/niunaijun/blackbox/core/system/pm/Settings.java")
    s = path.read_text()
    s = must_replace(s,
        "                    BPackageSettings newPkg = reInstallBySystem(packageInfo, bPackageSettings.installOption);\n"
        "                    bPackageSettings.pkg = newPkg.pkg;\n",
        "                    BPackageSettings newPkg = reInstallBySystem(packageInfo, bPackageSettings.installOption);\n"
        "                    bPackageSettings.pkg = newPkg.pkg;\n"
        "                    bPackageSettings.pkg.mExtras = bPackageSettings;\n",
        "Settings rebuild keeps extras")
    path.write_text(s)


def patch_copy_executor():
    path = Path("Bcore/src/main/java/top/niunaijun/blackbox/core/system/pm/installer/CopyExecutor.java")
    s = path.read_text()
    old_base = (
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
        "                }\n"
    )
    new_base = (
        "                // Mobetta Accounts: reuse the shared base APK only when it is complete.\n"
        "                // Copy to a temp file first so a stopped copy never leaves a partial APK.\n"
        "                boolean reuseBase = newFile.isFile() && newFile.length() > 0\n"
        "                        && (!origFile.isFile() || newFile.length() == origFile.length());\n"
        "                if (!reuseBase) {\n"
        "                    File tmpFile = new File(newFile.getParentFile(), \"base.apk.part\");\n"
        "                    if (tmpFile.exists()) tmpFile.delete();\n"
        "                    if (newFile.exists()) newFile.delete();\n"
        "                    if (option.isFlag(InstallOption.FLAG_URI_FILE)) {\n"
        "                        boolean b = FileUtils.renameTo(origFile, newFile);\n"
        "                        if (!b) {\n"
        "                            FileUtils.copyFile(origFile, tmpFile);\n"
        "                            if (tmpFile.length() != origFile.length() || !FileUtils.renameTo(tmpFile, newFile)) {\n"
        "                                if (tmpFile.exists()) tmpFile.delete();\n"
        "                                return -1;\n"
        "                            }\n"
        "                        }\n"
        "                    } else {\n"
        "                        if (!origFile.isFile() || origFile.length() == 0) {\n"
        "                            return -1;\n"
        "                        }\n"
        "                        FileUtils.copyFile(origFile, tmpFile);\n"
        "                        if (tmpFile.length() != origFile.length() || !FileUtils.renameTo(tmpFile, newFile)) {\n"
        "                            if (tmpFile.exists()) tmpFile.delete();\n"
        "                            return -1;\n"
        "                        }\n"
        "                    }\n"
        "                    newFile.setReadOnly();\n"
        "                }\n"
    )
    s = must_replace(s, old_base, new_base, "copy executor complete base apk")
    old_split = (
        "                        // Mobetta Accounts: reuse shared split APKs for extra copies.\n"
        "                        if (!splitDst.exists()) {\n"
        "                            FileUtils.copyFile(splitSrc, splitDst);\n"
        "                            splitDst.setReadOnly();\n"
        "                        }\n"
        "                        copiedSplits.add(splitDst.getAbsolutePath());\n"
    )
    new_split = (
        "                        // Mobetta Accounts: reuse shared split APKs only when complete.\n"
        "                        boolean reuseSplit = splitDst.isFile() && splitDst.length() == splitSrc.length()\n"
        "                                && splitSrc.length() > 0;\n"
        "                        if (!reuseSplit) {\n"
        "                            File splitTmp = new File(splitDst.getParentFile(), splitDst.getName() + \".part\");\n"
        "                            if (splitTmp.exists()) splitTmp.delete();\n"
        "                            if (splitDst.exists()) splitDst.delete();\n"
        "                            FileUtils.copyFile(splitSrc, splitTmp);\n"
        "                            if (splitTmp.length() != splitSrc.length() || !FileUtils.renameTo(splitTmp, splitDst)) {\n"
        "                                if (splitTmp.exists()) splitTmp.delete();\n"
        "                                return -1;\n"
        "                            }\n"
        "                            splitDst.setReadOnly();\n"
        "                        }\n"
        "                        copiedSplits.add(splitDst.getAbsolutePath());\n"
    )
    s = must_replace(s, old_split, new_split, "copy executor complete split apks")
    path.write_text(s)


def main():
    patch_package_manager_service()
    patch_package_files()
    patch_compat_and_settings()
    patch_copy_executor()
    print("Clone readiness patches applied.")


if __name__ == "__main__":
    main()
