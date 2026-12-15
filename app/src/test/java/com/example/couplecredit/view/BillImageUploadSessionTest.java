package com.example.couplecredit.view;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class BillImageUploadSessionTest {
    @Test public void normalUploadsRemainCurrentWithoutExplicitInvalidation() {
        BillImageUploadSession session = new BillImageUploadSession();
        long firstPhoto = session.capture();
        long secondPhoto = session.capture();
        assertTrue(session.isCurrent(firstPhoto));
        assertTrue(session.isCurrent(secondPhoto));
    }

    @Test public void cancelDropsLateSuccessWithoutTouchingANewUpload() {
        BillImageUploadSession session = new BillImageUploadSession();
        long cancelledPhoto = session.capture();
        session.invalidate();
        long newPhoto = session.capture();
        List<String> photos = new ArrayList<>();
        int pending = 1; // the new edit's upload, after cancellation cleared old placeholders
        if (session.isCurrent(cancelledPhoto)) {
            photos.add("cancelled.jpg");
            pending--;
        }
        assertTrue(photos.isEmpty());
        assertEquals(1, pending);
        if (session.isCurrent(newPhoto)) {
            photos.add("saved.jpg");
            pending--;
        }
        assertEquals(java.util.Collections.singletonList("saved.jpg"), photos);
        assertEquals(0, pending);
    }

    @Test public void lateFailureFromClosedDialogCannotConsumeNewPendingState() {
        BillImageUploadSession session = new BillImageUploadSession();
        long closedDialog = session.capture();
        session.invalidate();
        long newDialog = session.capture();
        assertFalse(session.isCurrent(closedDialog));
        assertTrue(session.isCurrent(newDialog));
        session.invalidate();
        assertFalse(session.isCurrent(newDialog));
    }
}
