package de.batterymonitor.app.background

private const val ALERT_FRESHNESS_MS = 30_000L

internal fun freshAlertReading(observedAt: Long, now: Long): Boolean =
    observedAt > 0L && now - observedAt in 0L..ALERT_FRESHNESS_MS

/** Reject reordered packets, but do not get stuck after a wall-clock reset.
 * Re-evaluation of the same still-fresh packet is allowed after a permission change. */
internal fun freshOrderedAlertReading(observedAt: Long, previousAt: Long, now: Long): Boolean =
    freshAlertReading(observedAt, now) &&
        (observedAt >= previousAt || previousAt > now + ALERT_FRESHNESS_MS)

internal fun periodicNotificationDue(observedAt: Long, lastPostedAt: Long, interval: Long): Boolean =
    lastPostedAt <= 0L || observedAt < lastPostedAt || observedAt - lastPostedAt >= interval

/** Higher warning levels are committed only after Android accepts the post.
 * Falling/cleared conditions always re-arm the next escalation. */
internal fun notifiedAlarmLevel(previous: Int, current: Int, accepted: Boolean): Int =
    if (current <= previous || accepted) current else previous
