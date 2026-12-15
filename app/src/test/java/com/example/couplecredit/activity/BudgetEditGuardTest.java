package com.example.couplecredit.activity;

import org.junit.Test;

import static org.junit.Assert.*;

public class BudgetEditGuardTest {
    @Test public void draftBlocksRefreshAndMonthChangeButCanBeSaved() {
        BudgetEditGuard state = new BudgetEditGuard();
        state.markDirty(true);
        assertFalse(state.beginLoad());
        assertFalse(state.canShiftMonth());
        assertTrue(state.isDirty());
        assertTrue(state.beginSave());
    }

    @Test public void inFlightLoadBlocksMonthChangeAndSave() {
        BudgetEditGuard state = new BudgetEditGuard();
        assertTrue(state.beginLoad());
        assertFalse(state.canShiftMonth());
        assertFalse(state.beginLoad());
        assertFalse(state.beginSave());
        state.finishLoad();
        assertTrue(state.canShiftMonth());
        assertTrue(state.beginLoad());
    }

    @Test public void savedResultReloadIsBusyUntilRenderingCompletes() {
        BudgetEditGuard state = new BudgetEditGuard();
        state.markDirty(true);
        assertTrue(state.beginSave());
        state.beginSavedReload();
        assertTrue(state.isLoading());
        assertFalse(state.isSaving());
        assertFalse(state.canShiftMonth());
        assertFalse(state.beginSave());
        state.markDirty(false); // successful server result has been rendered
        state.finishLoad();
        assertTrue(state.canShiftMonth());
        assertTrue(state.beginLoad());
    }

    @Test public void failedSaveRetainsDraftAndStillBlocksRefresh() {
        BudgetEditGuard state = new BudgetEditGuard();
        state.markDirty(true);
        assertTrue(state.beginSave());
        state.finishSave();
        assertTrue(state.isDirty());
        assertFalse(state.beginLoad());
        assertTrue(state.beginSave());
    }
}
