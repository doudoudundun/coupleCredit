package com.example.couplecredit.view;

/** Callback epoch only: invalidation does not cancel the network upload itself. */
final class BillImageUploadSession {
    private long generation;

    long capture() {
        return generation;
    }

    boolean isCurrent(long capturedGeneration) {
        return capturedGeneration == generation;
    }

    void invalidate() {
        generation++;
    }
}
