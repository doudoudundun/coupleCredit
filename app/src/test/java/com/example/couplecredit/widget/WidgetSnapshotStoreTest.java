package com.example.couplecredit.widget;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class WidgetSnapshotStoreTest {

    @Test
    public void formatPeriodCountdownHandlesFutureTodayDelayedAndOutOfRange() {
        assertEquals("经期 10天后", WidgetSnapshotStore.formatPeriodCountdown("2027-01-09", "2026-12-30"));
        assertEquals("经期预计今天", WidgetSnapshotStore.formatPeriodCountdown("2026-12-30", "2026-12-30"));
        assertEquals("经期已推迟 3天", WidgetSnapshotStore.formatPeriodCountdown("2026-12-27", "2026-12-30"));
        assertNull(WidgetSnapshotStore.formatPeriodCountdown("2026-12-10", "2026-12-30"));
        assertNull(WidgetSnapshotStore.formatPeriodCountdown("2027-04-01", "2026-12-30"));
        assertNull(WidgetSnapshotStore.formatPeriodCountdown(null, "2026-12-30"));
        assertNull(WidgetSnapshotStore.formatPeriodCountdown("bad-date", "2026-12-30"));
    }

    @Test
    public void formatMoneyFormatsSignGroupingAndDecimals() {
        assertEquals("¥0.00", WidgetSnapshotStore.formatMoney(-0.001));
        assertEquals("¥1,284.50", WidgetSnapshotStore.formatMoney(1284.5));
        assertEquals("-¥42.10", WidgetSnapshotStore.formatMoney(-42.1));
    }
}
