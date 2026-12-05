package org.dragie.donghua

internal const val LAUNCH_REFRESH_INTERVAL_MS = 6L * 60 * 60 * 1_000

/** Called once per new session. Manual refresh updates the same saved timestamp. */
internal fun isLaunchRefreshDue(lastAttemptAt: Long, now: Long): Boolean =
    lastAttemptAt <= 0L || now < lastAttemptAt || now - lastAttemptAt >= LAUNCH_REFRESH_INTERVAL_MS
