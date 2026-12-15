package com.example.couplecredit.utils;

/** Explicit member identity for report drill-downs; a failed lookup is not a role. */
public final class ReportMemberContext {
    private final int selfOwner;

    private ReportMemberContext(int selfOwner) {
        this.selfOwner = selfOwner;
    }

    public static ReportMemberContext unresolved() {
        return new ReportMemberContext(0);
    }

    public static ReportMemberContext forCoupleRole(int role) {
        return role == 1 || role == 2 ? new ReportMemberContext(role) : unresolved();
    }

    public static ReportMemberContext withoutRelationship() {
        // bills.js resolveBillOwnership/export explicitly define private owner 1 as self,
        // owner 2 as partner, and owner 3 as shared, even without an active relationship.
        return new ReportMemberContext(1);
    }

    public boolean isResolved() {
        return selfOwner != 0;
    }

    public boolean canFilter(String filter) {
        return isResolved() || !(ReportBillListLogic.FILTER_SELF.equals(filter)
                || ReportBillListLogic.FILTER_PARTNER.equals(filter));
    }

    public boolean matches(int owner, String filter) {
        if (!canFilter(filter)) return false;
        if (ReportBillListLogic.FILTER_SHARED.equals(filter)) return owner == 3;
        if (ReportBillListLogic.FILTER_SELF.equals(filter)) return owner == selfOwner;
        if (ReportBillListLogic.FILTER_PARTNER.equals(filter)) {
            return owner == (selfOwner == 1 ? 2 : 1);
        }
        return true;
    }

    public String ownerLabel(int owner) {
        if (owner == 3) return "共同";
        if (owner != 1 && owner != 2) return "归属未确认";
        if (!isResolved()) return "成员" + owner + "（身份未确认）";
        return owner == selfOwner ? "自己" : "对方";
    }
}
