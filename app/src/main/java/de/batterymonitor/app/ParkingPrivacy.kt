package de.batterymonitor.app

/** Persisted consent is checked for every event, including after a process restart. */
internal fun parkingEventAllowed(enabled: Boolean, enabledAtMillis: Long, eventAtMillis: Long): Boolean =
    enabled && eventAtMillis >= enabledAtMillis

/** Include legacy and forgotten devices, and prefs opened before their first disk write. */
internal fun parkingPreferenceNames(fileNames: Iterable<String>, openedNames: Iterable<String>): Set<String> =
    (fileNames.mapNotNull { name ->
        when {
            name.endsWith(".xml.bak") -> name.removeSuffix(".xml.bak")
            name.endsWith(".xml") -> name.removeSuffix(".xml")
            else -> null
        }
    } + openedNames).filter { it.startsWith("parking_") }.toSet()

/** A request can clean up and complete only once, including cancellation and late callbacks. */
internal class ParkingCaptureSessions {
    internal class Request internal constructor(
        internal val generation: Long,
        internal val cleanup: () -> Unit,
        internal val done: () -> Unit,
    )

    private var generation = 0L
    private val pending = mutableSetOf<Request>()

    @Synchronized
    fun register(cleanup: () -> Unit, done: () -> Unit): Request =
        Request(generation, cleanup, done).also(pending::add)

    @Synchronized
    fun finish(request: Request, save: (() -> Unit)? = null) {
        if (!pending.remove(request)) return
        try {
            request.cleanup()
            if (request.generation == generation) save?.invoke()
        } finally {
            request.done()
        }
    }

    @Synchronized
    fun cancelAll() {
        // Invalidate before invoking any callback: cleanup may itself trigger a
        // queued completion, and one broken callback must not leave others alive.
        generation += 1
        pending.toList().forEach { request -> runCatching { finish(request) } }
    }
}
