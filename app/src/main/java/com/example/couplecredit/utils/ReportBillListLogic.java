package com.example.couplecredit.utils;

import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.model.BillBean;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.Locale;

/** 报表钻取的筛选与金额口径；不改其他账单入口的共享逻辑。 */
public final class ReportBillListLogic {
    public static final String FILTER_ALL = "all";
    public static final String FILTER_SELF = "self";
    public static final String FILTER_PARTNER = "partner";
    public static final String FILTER_SHARED = "shared";

    private ReportBillListLogic() {
    }

    public static boolean matches(AuthApiModels.BillData bill, String categoryName,
                                  int incomeType, String memberFilter, int currentUserRole) {
        if (bill == null || bill.incomeType != incomeType) return false;
        if (!"全部".equals(categoryName) && !categoryName.equals(bill.type)) return false;
        return matchesOwner(bill.owner, memberFilter, currentUserRole);
    }

    /** 与 ReportFragment 的 owner/角色语义保持一致，禁止按名称猜测成员。 */
    public static boolean matchesOwner(int owner, String memberFilter, int currentUserRole) {
        if (memberFilter == null || FILTER_ALL.equals(memberFilter)) return true;
        if (FILTER_SHARED.equals(memberFilter)) return owner == 3;
        if (FILTER_SELF.equals(memberFilter)) return owner == currentUserRole;
        if (FILTER_PARTNER.equals(memberFilter)) {
            return currentUserRole == 1 ? owner == 2 : owner == 1;
        }
        return true;
    }

    /** double 只负责接收 API 值，汇总使用其十进制表示，避免 0.1 + 0.2 的二进制误差。 */
    public static BigDecimal sum(Iterable<BillBean> bills) {
        BigDecimal total = BigDecimal.ZERO;
        if (bills == null) return total;
        for (BillBean bill : bills) {
            if (bill != null) total = total.add(BigDecimal.valueOf(bill.getFare()));
        }
        return total;
    }

    public static String formatMoney(BigDecimal amount) {
        BigDecimal value = amount == null ? BigDecimal.ZERO : amount;
        NumberFormat formatter = NumberFormat.getNumberInstance(Locale.CHINA);
        formatter.setGroupingUsed(true);
        formatter.setMinimumFractionDigits(2);
        formatter.setMaximumFractionDigits(2);
        formatter.setRoundingMode(RoundingMode.HALF_UP);
        return "¥" + formatter.format(value);
    }

    public static String memberLabel(String memberFilter) {
        if (FILTER_SELF.equals(memberFilter)) return "自己";
        if (FILTER_PARTNER.equals(memberFilter)) return "对方";
        if (FILTER_SHARED.equals(memberFilter)) return "共同";
        return "全部成员";
    }
}
