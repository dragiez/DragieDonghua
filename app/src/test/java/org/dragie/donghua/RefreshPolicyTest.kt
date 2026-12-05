package org.dragie.donghua

import org.junit.Assert.*
import org.junit.Test

class RefreshPolicyTest {
    private val openedAt = 1_800_000_000_000L

    @Test fun firstLaunchWithoutASavedAttemptRefreshes() {
        assertTrue(isLaunchRefreshDue(0L, openedAt))
    }

    @Test fun repeatedColdLaunchesUseTheSavedSixHourWindow() {
        for (elapsed in listOf(0L, 1_000L, 5 * 60 * 60 * 1_000L, LAUNCH_REFRESH_INTERVAL_MS - 1)) {
            assertFalse(isLaunchRefreshDue(openedAt, openedAt + elapsed))
        }
        assertTrue(isLaunchRefreshDue(openedAt, openedAt + LAUNCH_REFRESH_INTERVAL_MS))
        assertTrue(isLaunchRefreshDue(openedAt, openedAt + 2 * LAUNCH_REFRESH_INTERVAL_MS))
    }

    @Test fun manualRefreshOrFailedAttemptAlsoStartsANewWindow() {
        val attempt = openedAt + LAUNCH_REFRESH_INTERVAL_MS
        assertFalse(isLaunchRefreshDue(attempt, attempt + 30_000))
        assertFalse(isLaunchRefreshDue(attempt, attempt + LAUNCH_REFRESH_INTERVAL_MS - 1))
    }

    @Test fun correctedDeviceClockDoesNotBlockRefreshIndefinitely() {
        assertTrue(isLaunchRefreshDue(openedAt + LAUNCH_REFRESH_INTERVAL_MS, openedAt))
    }
}
