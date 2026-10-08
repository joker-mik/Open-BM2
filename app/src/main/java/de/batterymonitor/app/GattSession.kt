package de.batterymonitor.app

import kotlinx.coroutines.withTimeout

/** Every requested task owns a bounded connection, including failures and cancellation. */
internal suspend fun <T> withGattSession(
    timeoutMillis: Long,
    connect: () -> Unit,
    awaitReady: suspend () -> Unit,
    disconnect: () -> Unit,
    task: suspend () -> T,
): T = try {
    withTimeout(timeoutMillis) {
        connect()
        awaitReady()
        task()
    }
} finally {
    disconnect()
}
