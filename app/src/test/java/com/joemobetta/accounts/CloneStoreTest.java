package com.joemobetta.accounts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class CloneStoreTest {

    @Test
    public void userIdsIncreaseAndAreNeverReusedAfterRemoval() {
        CloneStore store = new CloneStore();
        int first = store.allocateUserId();
        CloneStore.Entry muse1 = store.addClone("com.muse", first, "Muse");
        int second = store.allocateUserId();
        CloneStore.Entry muse2 = store.addClone("com.muse", second, "Muse");
        int third = store.allocateUserId();
        CloneStore.Entry muse3 = store.addClone("com.muse", third, "Muse");

        assertEquals(1, first);
        assertEquals(2, second);
        assertEquals(3, third);
        assertEquals(Arrays.asList(1, 2, 3),
                Arrays.asList(muse1.userId, muse2.userId, muse3.userId));

        store.removeClone("com.muse", second);
        int next = store.allocateUserId();
        assertEquals(4, next);
        assertFalse(next == second);
        CloneStore.Entry muse4 = store.addClone("com.muse", next, "Muse");
        assertEquals(4, muse4.userId);
    }

    @Test
    public void reservedIdsAreSkippedAndLimitIsSafe() {
        CloneStore store = new CloneStore(1);
        store.reserveUserId(5);
        assertEquals(6, store.allocateUserId());
        store.reserveUserId(2);
        assertEquals(7, store.allocateUserId());

        CloneStore full = new CloneStore(CloneStore.MAX_USER_ID);
        assertEquals(CloneStore.MAX_USER_ID, full.allocateUserId());
        try {
            full.allocateUserId();
            org.junit.Assert.fail("Expected no free id");
        } catch (IllegalStateException expected) {
            assertNotNull(expected.getMessage());
        }
    }

    @Test
    public void defaultNamesUseNextFreeSuffixPerCopy() {
        CloneStore store = new CloneStore();
        CloneStore.Entry e1 = store.addClone("com.muse", store.allocateUserId(), "Muse");
        CloneStore.Entry e2 = store.addClone("com.muse", store.allocateUserId(), "Muse");
        CloneStore.Entry e3 = store.addClone("com.muse", store.allocateUserId(), "Muse");
        assertEquals("Muse", e1.name);
        assertEquals("Muse 2", e2.name);
        assertEquals("Muse 3", e3.name);

        store.removeClone("com.muse", e2.userId);
        CloneStore.Entry e4 = store.addClone("com.muse", store.allocateUserId(), "Muse");
        assertEquals("Muse 2", e4.name);

        CloneStore.Entry blank = store.addClone("com.blank", store.allocateUserId(), "   ");
        assertEquals("App", blank.name);
        CloneStore.Entry blank2 = store.addClone("com.blank", store.allocateUserId(), null);
        assertEquals("App 2", blank2.name);
    }

    @Test
    public void customNamesAreCheckedForEmptyLengthAndDuplicate() {
        CloneStore store = new CloneStore();
        CloneStore.Entry e1 = store.addClone("com.muse", store.allocateUserId(), "Muse");
        CloneStore.Entry e2 = store.addClone("com.muse", store.allocateUserId(), "Muse");

        assertEquals(CloneStore.NAME_EMPTY, store.checkName("com.muse", e1.userId, "   "));
        assertEquals(CloneStore.NAME_EMPTY, store.checkName("com.muse", e1.userId, null));
        String tooLong = "123456789012345678901234567890123456789012345";
        assertEquals(CloneStore.NAME_TOO_LONG, store.checkName("com.muse", e1.userId, tooLong));
        assertEquals(CloneStore.NAME_DUPLICATE, store.checkName("com.muse", e1.userId, "muse 2"));

        assertEquals(CloneStore.NAME_OK, store.checkName("com.muse", e1.userId, "  Muse  "));
        assertTrue(store.renameClone("com.muse", e1.userId, "  Work   login "));
        assertEquals("Work login", store.findByPackageAndUser("com.muse", e1.userId).name);
        assertFalse(store.renameClone("com.muse", e2.userId, "work login"));
        assertEquals("Muse 2", store.findByPackageAndUser("com.muse", e2.userId).name);
        assertTrue(store.renameClone("com.muse", e2.userId, "Muse"));
        assertEquals("Muse", store.findByPackageAndUser("com.muse", e2.userId).name);
    }

    @Test
    public void removingOneCopyLeavesOthersAndTheirIds() {
        CloneStore store = new CloneStore();
        CloneStore.Entry e1 = store.addClone("com.muse", store.allocateUserId(), "Muse");
        CloneStore.Entry e2 = store.addClone("com.muse", store.allocateUserId(), "Muse");
        CloneStore.Entry e3 = store.addClone("com.muse", store.allocateUserId(), "Muse");
        CloneStore.Entry other = store.addClone("com.other", store.allocateUserId(), "Other");

        CloneStore.Entry removed = store.removeClone("com.muse", e2.userId);
        assertNotNull(removed);
        assertEquals(e2.userId, removed.userId);

        assertNull(store.findByPackageAndUser("com.muse", e2.userId));
        assertNotNull(store.findByPackageAndUser("com.muse", e1.userId));
        assertNotNull(store.findByPackageAndUser("com.muse", e3.userId));
        assertNotNull(store.findByPackageAndUser("com.other", other.userId));
        assertEquals(3, store.size());
        assertEquals(2, store.countForPackage("com.muse"));
        assertEquals(1, store.countForPackage("com.other"));

        assertNull(store.removeClone("com.muse", e2.userId));
        assertEquals(3, store.size());
    }

    @Test
    public void cloneCountTextReflectsCopiesShownInInstalledApps() {
        CloneStore store = new CloneStore();
        assertEquals(0, store.countForPackage("com.muse"));
        assertEquals("", CloneStore.cloneCountText(0));

        store.addClone("com.muse", store.allocateUserId(), "Muse");
        assertEquals(1, store.countForPackage("com.muse"));
        assertEquals("1 clone", CloneStore.cloneCountText(store.countForPackage("com.muse")));

        store.addClone("com.muse", store.allocateUserId(), "Muse");
        assertEquals(2, store.countForPackage("com.muse"));
        assertEquals("2 clones", CloneStore.cloneCountText(store.countForPackage("com.muse")));

        store.addClone("com.muse", store.allocateUserId(), "Muse");
        assertEquals("3 clones", CloneStore.cloneCountText(store.countForPackage("com.muse")));
        assertEquals(0, store.countForPackage("com.other"));
        assertEquals("", CloneStore.cloneCountText(store.countForPackage("com.other")));
        store.removeClone("com.muse", 2);
        assertEquals("2 clones", CloneStore.cloneCountText(store.countForPackage("com.muse")));
    }

    @Test
    public void savedStoreKeepsIdsFromBeingReusedAfterRestart() {
        CloneStore store = new CloneStore();
        store.addClone("com.muse", store.allocateUserId(), "Muse");
        CloneStore.Entry second = store.addClone("com.muse", store.allocateUserId(), "Muse | work%1");
        store.removeClone("com.muse", 1);
        String saved = store.encode();

        CloneStore loaded = CloneStore.decode(saved);
        assertEquals(1, loaded.size());
        assertEquals(second.userId, loaded.snapshot().get(0).userId);
        assertEquals("Muse | work%1", loaded.snapshot().get(0).name);
        assertEquals(3, loaded.allocateUserId());
        assertEquals(4, loaded.allocateUserId());

        CloneStore empty = CloneStore.decode("");
        assertEquals(1, empty.allocateUserId());
        List<CloneStore.Entry> none = new ArrayList<>();
        assertEquals(none, empty.snapshot());
    }

    @Test
    public void newCopyStartsPendingAndBecomesReadyOnlyAfterCheck() {
        CloneStore store = new CloneStore();
        CloneStore.Entry entry = store.addClone("com.muse", store.allocateUserId(), "Muse",
                CloneStore.STATE_PENDING, CloneStore.STEP_QUEUED);
        assertEquals(CloneStore.STATE_PENDING, entry.state);
        assertEquals(CloneStore.STEP_QUEUED, entry.step);

        assertTrue(store.updateState("com.muse", entry.userId,
                CloneStore.STATE_PENDING, CloneStore.STEP_COPY));
        assertEquals(CloneStore.STEP_COPY,
                store.findByPackageAndUser("com.muse", entry.userId).step);

        assertTrue(store.updateState("com.muse", entry.userId,
                CloneStore.STATE_NEEDS_RETRY, CloneStore.STEP_CHECK));
        assertEquals(CloneStore.STATE_NEEDS_RETRY,
                store.findByPackageAndUser("com.muse", entry.userId).state);

        assertTrue(store.updateState("com.muse", entry.userId,
                CloneStore.STATE_READY, CloneStore.STEP_DONE));
        CloneStore.Entry ready = store.findByPackageAndUser("com.muse", entry.userId);
        assertEquals(CloneStore.STATE_READY, ready.state);
        assertEquals(CloneStore.STEP_DONE, ready.step);

        assertFalse(store.updateState("com.other", 99,
                CloneStore.STATE_READY, CloneStore.STEP_DONE));
    }

    @Test
    public void pendingAndRetryStatesSurviveRestart() {
        CloneStore store = new CloneStore();
        CloneStore.Entry a = store.addClone("com.muse", store.allocateUserId(), "Muse",
                CloneStore.STATE_PENDING, CloneStore.STEP_COPY);
        CloneStore.Entry b = store.addClone("com.fm", store.allocateUserId(), "Pocket FM",
                CloneStore.STATE_NEEDS_RETRY, CloneStore.STEP_CHECK);

        CloneStore loaded = CloneStore.decode(store.encode());
        assertEquals(2, loaded.size());
        CloneStore.Entry la = loaded.findByPackageAndUser("com.muse", a.userId);
        CloneStore.Entry lb = loaded.findByPackageAndUser("com.fm", b.userId);
        assertNotNull(la);
        assertNotNull(lb);
        assertEquals(CloneStore.STATE_PENDING, la.state);
        assertEquals(CloneStore.STEP_COPY, la.step);
        assertEquals(CloneStore.STATE_NEEDS_RETRY, lb.state);
        assertEquals(CloneStore.STEP_CHECK, lb.step);
        assertEquals(3, loaded.allocateUserId());
    }

    @Test
    public void oldSavedStoreLoadsCopiesAsReady() {
        CloneStore loaded = CloneStore.decode("v1|5\ncom.muse|2|Muse\n");
        assertEquals(1, loaded.size());
        CloneStore.Entry entry = loaded.findByPackageAndUser("com.muse", 2);
        assertNotNull(entry);
        assertEquals("Muse", entry.name);
        assertEquals(CloneStore.STATE_READY, entry.state);
        assertEquals(CloneStore.STEP_DONE, entry.step);
        assertEquals(5, loaded.allocateUserId());
    }

    @Test
    public void retryKeepsNameAndStateThroughRename() {
        CloneStore store = new CloneStore();
        CloneStore.Entry e = store.addClone("com.muse", store.allocateUserId(), "Muse",
                CloneStore.STATE_NEEDS_RETRY, CloneStore.STEP_COPY);
        assertTrue(store.renameClone("com.muse", e.userId, "Muse work"));
        CloneStore.Entry renamed = store.findByPackageAndUser("com.muse", e.userId);
        assertEquals("Muse work", renamed.name);
        assertEquals(CloneStore.STATE_NEEDS_RETRY, renamed.state);
        assertEquals(CloneStore.STEP_COPY, renamed.step);
    }

    @Test
    public void setupErrorsMapToTheRetryReason() {
        int setup = CloneErrors.reasonFor("clone setup failed: clone is not ready for user 2", false);
        assertEquals(setup, CloneErrors.reasonFor("could not save clone settings", false));
        assertEquals(setup, CloneErrors.reasonFor("no launch activity for user=3", true));
        assertTrue(setup != CloneErrors.reasonFor("No space left on device", false));
        assertTrue(setup != CloneErrors.reasonFor("package not found", false));
    }
}
