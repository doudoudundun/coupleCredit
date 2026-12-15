package com.example.couplecredit.utils;

import static org.junit.Assert.*;

import org.junit.Test;

public class ReportMemberContextTest {
    @Test public void unresolvedIdentityDoesNotInventSelfOrPartner() {
        ReportMemberContext context = ReportMemberContext.unresolved();
        assertFalse(context.canFilter("self"));
        assertFalse(context.canFilter("partner"));
        assertFalse(context.matches(1, "self"));
        assertFalse(context.matches(2, "partner"));
        assertEquals("成员1（身份未确认）", context.ownerLabel(1));
        assertEquals("成员2（身份未确认）", context.ownerLabel(2));
        assertEquals("归属未确认", context.ownerLabel(0));
    }

    @Test public void lookupFailureStillAllowsIdentityIndependentScopes() {
        ReportMemberContext context = ReportMemberContext.unresolved();
        assertTrue(context.canFilter("all"));
        assertTrue(context.matches(1, "all"));
        assertTrue(context.matches(2, "all"));
        assertTrue(context.canFilter("shared"));
        assertTrue(context.matches(3, "shared"));
        assertFalse(context.matches(1, "shared"));
        assertEquals("共同", context.ownerLabel(3));
    }

    @Test public void roleTwoResolutionUpdatesBothFilteringAndLabels() {
        ReportMemberContext context = ReportMemberContext.forCoupleRole(2);
        assertTrue(context.isResolved());
        assertTrue(context.matches(2, "self"));
        assertFalse(context.matches(1, "self"));
        assertTrue(context.matches(1, "partner"));
        assertFalse(context.matches(3, "partner"));
        assertEquals("自己", context.ownerLabel(2));
        assertEquals("对方", context.ownerLabel(1));
    }

    @Test public void roleOneResolutionKeepsSharedIndependent() {
        ReportMemberContext context = ReportMemberContext.forCoupleRole(1);
        assertTrue(context.matches(1, "self"));
        assertTrue(context.matches(2, "partner"));
        assertFalse(context.matches(3, "self"));
        assertTrue(context.matches(3, "shared"));
    }

    @Test public void confirmedNoRelationshipUsesThePrivateBillOwnerContract() {
        ReportMemberContext context = ReportMemberContext.withoutRelationship();
        assertTrue(context.isResolved());
        // Private records may also be recorded for partner/shared: recorder userId alone
        // cannot turn every private bill into a self bill (server bills.js:73-115).
        assertTrue(context.matches(1, "self"));
        assertFalse(context.matches(2, "self"));
        assertTrue(context.matches(2, "partner"));
        assertTrue(context.matches(3, "shared"));
        assertEquals("对方", context.ownerLabel(2));
    }

    @Test public void malformedRoleIsNotAConfirmedNoRelationship() {
        assertFalse(ReportMemberContext.forCoupleRole(-1).isResolved());
        assertFalse(ReportMemberContext.forCoupleRole(0).canFilter("self"));
        assertFalse(ReportMemberContext.forCoupleRole(3).canFilter("partner"));
    }
}
