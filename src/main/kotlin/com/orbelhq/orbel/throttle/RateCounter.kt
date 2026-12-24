package com.orbelhq.orbel.throttle

/**
 * Beyond this many clients in a window, the new ones share the count of the network around them, and beyond as many
 * networks, one count: a flood of addresses cannot fill the memory, and leaves the clients of other networks alone.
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
        return counts.merge(countOf(client), 1, Int::plus) ?: 1
    }

    private fun countOf(client: String): String {
        val network = networkAround(client)
        return when {
            client in counts || counts.size < mostClients -> client
            network in counts || counts.size < 2 * mostClients -> network
            else -> "others"
        }
    }
}

/** How many digits name the /48 network of an IPv6 address: what a site gets, whose /64 are clients. */
private const val DIGITS_OF_SITE = 12

/** The /24 network of an IPv4 address, the /48 one of an IPv6. */
private fun networkAround(client: String): String = if ('.' in client) client.substringBeforeLast('.') else client.take(DIGITS_OF_SITE)
