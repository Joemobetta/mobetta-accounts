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


def main():
    patch_log_sender()
    patch_blackbox_core()
    patch_manifest()
    print("BlackBox Reborn engine prepared for Mobetta Accounts.")


if __name__ == "__main__":
    main()
