package com.example.couplecredit.activity;

/** Coordinates budget edits with requests so a refresh cannot replace a draft. */
final class BudgetEditGuard {
    private boolean dirty;
    private boolean loading;
    private boolean saving;

    boolean isDirty() { return dirty; }
    boolean isLoading() { return loading; }
    boolean isSaving() { return saving; }
    boolean isBusy() { return loading || saving; }
    void markDirty(boolean value) { dirty = value; }

    boolean canShiftMonth() { return !dirty && !isBusy(); }

    boolean beginLoad() {
        if (dirty || isBusy()) return false;
        loading = true;
        return true;
    }

    void finishLoad() { loading = false; }

    boolean beginSave() {
        if (isBusy()) return false;
        saving = true;
        return true;
    }

    void finishSave() { saving = false; }

    void beginSavedReload() {
        saving = false;
        loading = true;
    }
}
