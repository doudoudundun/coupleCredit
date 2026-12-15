package com.example.couplecredit.viewmodel;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 缓存还原从主线程挪到工作线程后，回来时可能已经过期。这里的四条闸门守的是三件不能发生的事：
 * 服务端已经确认「没有物资」之后旧缓存又把数据复活、账号切换后套用上一个账号的清单、
 * 以及列表已经被填上之后又覆盖一次。
 */
public class InventoryCacheRestoreGuardTest {

    private static final int SELF = 7;
    private static final int OTHER = 9;

    @Test
    public void freshColdStartCacheIsApplied() {
        assertTrue(InventoryViewModel.isCachedResponseStillApplicable(false, true, SELF, SELF));
    }

    @Test
    public void cacheArrivingAfterAnEmptyServerResponseIsDropped() {
        // 服务端返回空列表也算权威结果，此时迟到的缓存绝不能把旧数据放回来。
        assertFalse(InventoryViewModel.isCachedResponseStillApplicable(true, true, SELF, SELF));
    }

    @Test
    public void cacheIsDroppedOnceTheListHasBeenFilled() {
        assertFalse(InventoryViewModel.isCachedResponseStillApplicable(false, false, SELF, SELF));
    }

    @Test
    public void cacheFromAnotherAccountIsDropped() {
        assertFalse(InventoryViewModel.isCachedResponseStillApplicable(false, true, OTHER, SELF));
    }

    @Test
    public void everyGuardBlocksIndependently() {
        assertFalse(InventoryViewModel.isCachedResponseStillApplicable(true, false, OTHER, SELF));
    }
}
