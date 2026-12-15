package com.example.couplecredit.diary;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DiaryQueryGateTest {
    @Test public void lateOldMonthAndFilterResponsesCannotReplaceLatestPage() {
        DiaryQueryGate gate = new DiaryQueryGate();
        List<String> displayed = new ArrayList<>();
        DiaryQueryGate.Query octoberAll = gate.begin("2026-10", "all");
        DiaryQueryGate.Query septemberAll = gate.begin("2026-09", "all");
        DiaryQueryGate.Query septemberMine = gate.begin("2026-09", "mine");

        // Controlled responses arrive out of order, including a stale failure/refresh result.
        deliver(gate, septemberMine, displayed, "September, mine");
        deliver(gate, octoberAll, displayed, "October, all");
        deliver(gate, septemberAll, displayed, "September, all");
        assertEquals(1, displayed.size());
        assertEquals("September, mine", displayed.get(0));
        assertEquals("2026-09", gate.current().month);
        assertEquals("mine", gate.current().authorScope);
    }

    @Test public void albumContinuationKeepsOriginalMonthAndIsInvalidatedOnSwitch() {
        DiaryQueryGate gate = new DiaryQueryGate();
        DiaryQueryGate.Query firstPage = gate.begin("2026-10", "all");
        DiaryQueryGate.Query newMonth = gate.begin("2026-09", "all");

        assertEquals("2026-10", firstPage.month);
        assertFalse("Old cursor cannot continue after the month changes", gate.isCurrent(firstPage));
        assertTrue(gate.isCurrent(newMonth));
        assertEquals("2026-09", newMonth.month);
    }

    private static void deliver(DiaryQueryGate gate, DiaryQueryGate.Query query,
                                List<String> displayed, String value) {
        if (gate.isCurrent(query)) displayed.add(value);
    }
}
