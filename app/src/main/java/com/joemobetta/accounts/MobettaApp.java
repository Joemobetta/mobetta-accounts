package com.joemobetta.accounts;

import android.app.Application;
import android.content.Context;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.configuration.AppLifecycleCallback;
import top.niunaijun.blackbox.app.configuration.ClientConfiguration;
import top.niunaijun.blackbox.core.NativeCore;

/**
 * Host application for the in-app virtual container.
 * Singleton setup copied from the BlackBox Reborn sample host (Apache-2.0).
 */
public class MobettaApp extends Application {

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        try {
            BlackBoxCore.get().closeCodeInit();
            BlackBoxCore.get().onBeforeMainApplicationAttach(this, base);
            BlackBoxCore.get().doAttachBaseContext(base, new ClientConfiguration() {
                @Override
                public String getHostPackageName() {
                    return getPackageName();
                }

                @Override
                public boolean isEnableDaemonService() {
                    return true;
                }

                @Override
                public boolean isHideRoot() {
                    return false;
                }

                @Override
                public boolean isUseVpnNetwork() {
                    return false;
                }

                @Override
                public boolean isDisableFlagSecure() {
                    return false;
                }

                @Override
                public String getLogSenderChatId() {
                    // Log upload is disabled in this build.
                    return null;
                }
            });
            BlackBoxCore.get().addAppLifecycleCallback(new AppLifecycleCallback() {
                @Override
                public void beforeCreateApplication(String packageName, String processName, Context context, int userId) {
                    // Cache the real UID before package manager hooks run.
                    if (packageName != null) {
                        try {
                            NativeCore.cacheRealUid(packageName);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            });
            BlackBoxCore.get().onAfterMainApplicationAttach(this, base);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            BlackBoxCore.get().doCreate();
        } catch (Throwable ignored) {
        }
    }
}
