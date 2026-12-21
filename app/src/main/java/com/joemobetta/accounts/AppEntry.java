package com.joemobetta.accounts;

import android.graphics.drawable.Drawable;

/** One launchable app installed in the personal profile. */
public final class AppEntry {
    public final String packageName;
    public final String label;
    public final Drawable icon;

    public AppEntry(String packageName, String label, Drawable icon) {
        this.packageName = packageName;
        this.label = label;
        this.icon = icon;
    }
}
