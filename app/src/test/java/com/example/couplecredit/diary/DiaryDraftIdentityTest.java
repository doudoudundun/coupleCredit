package com.example.couplecredit.diary;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;

public class DiaryDraftIdentityTest {
    @Test public void draftsAreVisibleOnlyToSameAccountOnSameServer() {
        String alice = DiaryDraftIdentity.ownerKey(17, "https://one.example");
        String bob = DiaryDraftIdentity.ownerKey(18, "https://one.example");
        String aliceElsewhere = DiaryDraftIdentity.ownerKey(17, "https://two.example");
        String id = "new_2026.10.31";
        Map<String, String> saved = new HashMap<>();
        saved.put("body_" + DiaryDraftIdentity.draftKey(alice, alice, id), "private draft");
        // An old key has no owner and must never be inferred as belonging to the current account.
        saved.put("body_" + id, "unattributed legacy draft");

        assertEquals("private draft", saved.get("body_" + DiaryDraftIdentity.draftKey(alice, alice, id)));
        assertNull(saved.get("body_" + DiaryDraftIdentity.draftKey(bob, bob, id)));
        assertNull(saved.get("body_" + DiaryDraftIdentity.draftKey(aliceElsewhere, aliceElsewhere, id)));
        assertNull(DiaryDraftIdentity.draftKey(alice, bob, id));
        assertNull(DiaryDraftIdentity.draftKey(alice, aliceElsewhere, id));
        assertNotEquals(alice, bob);
        assertNotEquals(alice, aliceElsewhere);
        assertEquals("unattributed legacy draft", saved.get("body_" + id));
    }

    @Test public void absentIdentityCannotReadOrWriteDrafts() {
        assertNull(DiaryDraftIdentity.ownerKey(-1, "https://one.example"));
        assertNull(DiaryDraftIdentity.ownerKey(17, " "));
        assertNull(DiaryDraftIdentity.draftKey(null, null, "new_2026.10.31"));
        assertNull(DiaryDraftIdentity.draftKey(DiaryDraftIdentity.ownerKey(17, "https://one.example"), null,
                "new_2026.10.31"));
    }
}
