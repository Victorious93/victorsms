package com.victorious.sms.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockRulesTest {
    private val min = 60_000L

    @Test fun offNeverLocks() {
        assertFalse(AppLockRules.shouldLock(false, unlocked = false, backgroundedAt = 0, now = 10 * min, timeoutMinutes = 1))
    }

    @Test fun aFreshStartIsLocked() {
        assertTrue(AppLockRules.shouldLock(true, unlocked = false, backgroundedAt = null, now = 0, timeoutMinutes = 5))
    }

    @Test fun onScreenStaysOpen() {
        assertFalse(AppLockRules.shouldLock(true, unlocked = true, backgroundedAt = null, now = 99 * min, timeoutMinutes = 1))
    }

    @Test fun locksOnlyAfterTheChosenTimeAway() {
        assertFalse(AppLockRules.shouldLock(true, true, backgroundedAt = 0, now = 5 * min - 1, timeoutMinutes = 5))
        assertTrue(AppLockRules.shouldLock(true, true, backgroundedAt = 0, now = 5 * min, timeoutMinutes = 5))
    }

    @Test fun clockGoingBackwardsLocks() {
        assertTrue(AppLockRules.shouldLock(true, true, backgroundedAt = 10 * min, now = 1 * min, timeoutMinutes = 60))
    }

    @Test fun unknownTimeoutFallsBackToOneMinute() {
        assertEquals(1, AppLockRules.timeoutOrDefault(0))
        assertEquals(1, AppLockRules.timeoutOrDefault(7))
        assertEquals(30, AppLockRules.timeoutOrDefault(30))
        assertTrue(AppLockRules.shouldLock(true, true, backgroundedAt = 0, now = 1 * min, timeoutMinutes = 0))
    }

    @Test fun labelsRead() {
        assertEquals("1 minute", AppLockRules.label(1))
        assertEquals("5 minutes", AppLockRules.label(5))
        assertEquals("1 hour", AppLockRules.label(60))
    }
}
