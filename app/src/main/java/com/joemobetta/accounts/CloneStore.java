package com.joemobetta.accounts;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * In-memory model of all clones. Pure Java, synchronized, and saved as a short text block
 * in SharedPreferences by MainActivity.
 *
 * User ids are handed out from a monotonic counter and are never lowered or reused, even
 * after a clone is removed. The counter and every copy are persisted together.
 */
public final class CloneStore {
    public static final int NAME_OK = 0;
    public static final int NAME_EMPTY = 1;
    public static final int NAME_TOO_LONG = 2;
    public static final int NAME_DUPLICATE = 3;

    public static final int MAX_USER_ID = 20000;
    private static final String FORMAT = "v1";

    public static final class Entry {
        public final String packageName;
        public final int userId;
        public final String name;

        public Entry(String packageName, int userId, String name) {
            this.packageName = packageName;
            this.userId = userId;
            this.name = name;
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private int nextUserId;

    /** New store: first clone gets user id 1. User id 0 is kept for old single-copy upgrades. */
    public CloneStore() {
        this(1);
    }

    public CloneStore(int nextUserId) {
        this.nextUserId = Math.max(1, Math.min(nextUserId, MAX_USER_ID + 1));
    }

    /** Next engine user id. Throws when the phone has no more safe ids. */
    public synchronized int allocateUserId() {
        if (nextUserId > MAX_USER_ID) {
            throw new IllegalStateException("No free clone user id");
        }
        return nextUserId++;
    }

    public synchronized int getNextUserId() {
        return nextUserId;
    }

    /** Raise the counter so a discovered id is never handed out again. Never lowers it. */
    public synchronized void reserveUserId(int userId) {
        if (userId >= nextUserId && userId <= MAX_USER_ID) {
            nextUserId = userId + 1;
        }
    }

    /** Make a new copy with an id from allocateUserId and a default name. */
    public synchronized Entry addClone(String packageName, int userId, String baseLabel) {
        String name = CloneNames.defaultName(baseLabel, allNamesLocked());
        Entry entry = new Entry(packageName, userId, name);
        entries.add(entry);
        return entry;
    }

    /**
     * Restore a copy found in the engine (upgrade or re-sync). Keeps the preferred name when
     * it is free, otherwise picks the next free default name.
     */
    public synchronized Entry restoreClone(String packageName, int userId, String preferredName) {
        reserveUserId(userId);
        String name = CloneNames.defaultName(preferredName, allNamesLocked());
        Entry entry = new Entry(packageName, userId, name);
        entries.add(entry);
        return entry;
    }

    /** Remove only the copy with this package and user id. Other copies stay untouched. */
    public synchronized Entry removeClone(String packageName, int userId) {
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (e.userId == userId && e.packageName.equals(packageName)) {
                return entries.remove(i);
            }
        }
        return null;
    }

    /** Check a custom name against the plain-message rules. */
    public synchronized int checkName(String packageName, int userId, String rawName) {
        String name = CloneNames.normalize(rawName);
        if (name.isEmpty()) return NAME_EMPTY;
        if (name.length() > CloneNames.MAX_LENGTH) return NAME_TOO_LONG;
        String lower = name.toLowerCase(Locale.ROOT);
        for (Entry e : entries) {
            if (e.userId == userId && e.packageName.equals(packageName)) continue;
            if (e.name.toLowerCase(Locale.ROOT).equals(lower)) return NAME_DUPLICATE;
        }
        return NAME_OK;
    }

    /** Rename one copy. Returns false when the name breaks a rule. */
    public synchronized boolean renameClone(String packageName, int userId, String rawName) {
        if (checkName(packageName, userId, rawName) != NAME_OK) return false;
        String name = CloneNames.normalize(rawName);
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (e.userId == userId && e.packageName.equals(packageName)) {
                entries.set(i, new Entry(e.packageName, e.userId, name));
                return true;
            }
        }
        return false;
    }

    public synchronized int countForPackage(String packageName) {
        int count = 0;
        for (Entry e : entries) {
            if (e.packageName.equals(packageName)) count++;
        }
        return count;
    }

    public synchronized List<Entry> entriesForPackage(String packageName) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            if (e.packageName.equals(packageName)) out.add(e);
        }
        return out;
    }

    public synchronized Entry findByPackageAndUser(String packageName, int userId) {
        for (Entry e : entries) {
            if (e.userId == userId && e.packageName.equals(packageName)) return e;
        }
        return null;
    }

    /** Copy of the list; entries are immutable. */
    public synchronized List<Entry> snapshot() {
        return new ArrayList<>(entries);
    }

    public synchronized int size() {
        return entries.size();
    }

    private List<String> allNamesLocked() {
        List<String> names = new ArrayList<>(entries.size());
        for (Entry e : entries) names.add(e.name);
        return names;
    }

    /** Text used to show how many copies exist in Installed Apps. Empty when none. */
    public static String cloneCountText(int count) {
        if (count <= 0) return "";
        if (count == 1) return "1 clone";
        return count + " clones";
    }

    public synchronized String encode() {
        StringBuilder sb = new StringBuilder();
        sb.append(FORMAT).append('|').append(nextUserId).append('\n');
        for (Entry e : entries) {
            sb.append(escape(e.packageName)).append('|')
                    .append(e.userId).append('|')
                    .append(escape(e.name)).append('\n');
        }
        return sb.toString();
    }

    public static CloneStore decode(String text) {
        if (text == null || text.trim().isEmpty()) return new CloneStore();
        String[] lines = text.split("\n");
        int next = 1;
        String[] head = lines[0].split("\\|", -1);
        if (head.length == 2 && FORMAT.equals(head[0])) {
            try {
                next = Integer.parseInt(head[1]);
            } catch (NumberFormatException ignored) {
                next = 1;
            }
        }
        CloneStore store = new CloneStore(next);
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            if (line.isEmpty()) continue;
            String[] parts = line.split("\\|", -1);
            if (parts.length != 3) continue;
            String pkg = unescape(parts[0]);
            int userId;
            try {
                userId = Integer.parseInt(parts[1]);
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (pkg.isEmpty() || userId < 0 || userId > MAX_USER_ID) continue;
            String name = CloneNames.normalize(unescape(parts[2]));
            if (name.isEmpty()) name = CloneNames.normalize(pkg);
            if (store.findByPackageAndUser(pkg, userId) != null) continue;
            store.entries.add(new Entry(pkg, userId, name));
            store.reserveUserId(userId);
        }
        return store;
    }

    private static String escape(String s) {
        return s.replace("%", "%25").replace("|", "%7C").replace("\n", " ").replace("\r", " ");
    }

    private static String unescape(String s) {
        return s.replace("%7C", "|").replace("%25", "%");
    }
}
