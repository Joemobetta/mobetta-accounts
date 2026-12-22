package com.joemobetta.accounts;

/**
 * Turns raw clone errors into one short, plain reason for the user.
 * Never returns or shows a file path.
 */
public final class CloneErrors {
    private CloneErrors() {}

    public static int reasonFor(String detail, boolean hasSplits) {
        String d = detail == null ? "" : detail.toLowerCase(java.util.Locale.ROOT);
        if (d.contains("no space") || d.contains("enospc") || d.contains("disk full")
                || d.contains("not enough storage") || d.contains("insufficient storage")) {
            return R.string.clone_reason_storage;
        }
        if (d.contains("split") || d.contains("installed in parts") || d.contains("part")) {
            return R.string.clone_reason_parts;
        }
        if (d.contains("signature") || d.contains("verify") || d.contains("integrity")
                || d.contains("tamper") || d.contains("security") || d.contains("root")
                || d.contains("permission") || d.contains("parser")) {
            return R.string.clone_reason_protection;
        }
        if (hasSplits) {
            return R.string.clone_reason_parts;
        }
        return R.string.clone_reason_protection;
    }
}
