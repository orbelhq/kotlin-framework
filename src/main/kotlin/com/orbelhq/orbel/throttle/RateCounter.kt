package com.orbelhq.orbel.throttle

/**
 * Beyond this many clients in a window, the new ones share one count: a flood of addresses cannot fill the memory.
 */
private const val MOST_CLIENTS = 100_000

/**
 * Counts the requests of the clients of one limit. The memory of the process is the default; several instances of an
 * API share a store.
 */
public fun interface RateCounter {
    /**
     * Adds a request to the count of a client, and gives it. A count ends at `until`, in seconds since 1970: another
     * `until` is another count. Two requests at once must both count. A counter that throws, that gives less than 1 or
     * that does not answer within 5 seconds has the request refused with `503`.
     */
    public suspend fun hit(
        client: String,
        until: Long,
    ): Int
}

/** Counts the requests of each client in the current window only, in the memory of the process. */
public class MemoryCounter(
    private val mostClients: Int = MOST_CLIENTS,
) : RateCounter {
    private val counts = HashMap<String, Int>()
    private var window = 0L

    override suspend fun hit(
        client: String,
        until: Long,
    ): Int = add(client, until)

    @Synchronized
    private fun add(
        client: String,
        until: Long,
    ): Int {
        if (until != window) counts.clear()
        window = until
        val isCounted = counts.size < mostClients || client in counts
        return counts.merge(if (isCounted) client else "others", 1, Int::plus) ?: 1
    }
}
