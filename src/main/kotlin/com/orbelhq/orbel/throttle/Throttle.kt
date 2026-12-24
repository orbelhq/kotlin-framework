package com.orbelhq.orbel.throttle

import com.orbelhq.orbel.http.Exchange
import com.orbelhq.orbel.http.Headers
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.Middleware
import com.orbelhq.orbel.http.Next
import com.orbelhq.orbel.http.Response
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val BYTES_OF_NETWORK = 8

/**
 * Limits each client, by IP address, to a number of requests per window: `throttle(60, 1.minutes)`. Beyond, it answers
 * `429` with `Retry-After`. Every response carries the limit in `RateLimit-Policy`, and what is left of it in
 * `RateLimit`. The counts live in the memory of the process, exact for one instance of the API, unless `counter` is a
 * store that the instances share.
 */
public fun throttle(
    requests: Int,
    window: Duration,
    counter: RateCounter = MemoryCounter(),
): Middleware = Throttle(Limit(requests, window.inWholeSeconds), counter, Clock.System)

/** How many requests a client sends in how many seconds. */
internal data class Limit(
    val requests: Int,
    val seconds: Long,
) {
    init {
        require(requests > 0 && seconds > 0) { "throttle: a client sends one request or more, in a window of one second or more." }
    }

    /** The headers of a limit (draft-ietf-httpapi-ratelimit-headers-12): the limit, and what is left of it. */
    fun headers(
        available: Int,
        left: Long,
    ): Headers {
        val policy = "\"$requests-per-${seconds}s\""
        return Headers("RateLimit-Policy" to "$policy;q=$requests;w=$seconds", "RateLimit" to "$policy;a=$available;w=$left")
    }
}

/** How long a request waits for its count. */
private val patience = 5.seconds

/** The counter of a limit did not count a request, which is refused with `503`. */
internal class UncountedRequest(
    cause: Throwable,
) : Exception("The counter of a limit did not count a request.", cause)

internal class Throttle(
    private val limit: Limit,
    private val counter: RateCounter,
    private val clock: Clock,
) : Middleware {
    override suspend fun answer(
        exchange: Exchange,
        next: Next,
    ): Response {
        val now = clock.now().epochSeconds
        val left = limit.seconds - now % limit.seconds
        val count = count(networkOf(exchange.address), now + left)
        val headers = limit.headers(maxOf(0, limit.requests - count), left)
        if (count > limit.requests) {
            throw HttpProblem(429, "Retry in $left seconds.", *headers.with("Retry-After", "$left").entries.toTypedArray())
        }
        return listed(next(), headers)
    }

    /** A counter that fails, does not answer or counts nothing lifts no limit. */
    private suspend fun count(
        client: String,
        until: Long,
    ): Int =
        try {
            withTimeout(patience) { counter.hit(client, until) }.also { check(it > 0) { "The counter gives $it for a request." } }
        } catch (error: CancellationException) {
            // Either the client left, or the counter took too long.
            currentCoroutineContext().ensureActive()
            throw UncountedRequest(error)
        } catch (error: Exception) {
            throw UncountedRequest(error)
        }
}

/** The limit of a sign-in, inside the one of the API, is listed beside it. The same policy is never listed twice. */
private fun listed(
    response: Response,
    limits: Headers,
): Response {
    val isListed = limits["RateLimit-Policy"] in response.headers["RateLimit-Policy"].orEmpty().split(", ")
    return if (isListed) {
        response
    } else {
        response.with(
            limits.entries.fold(response.headers) { all, (name, value) -> all.adding(name, value) },
        )
    }
}

/** The /64 network of an IPv6 address, the smallest block that a provider gives: a client moves freely inside it. */
internal fun networkOf(address: String): String {
    if (':' !in address) return address
    // An address has no name to look for: the server and the trusted proxies gave digits.
    return InetAddress
        .getByName(address.substringBefore('%'))
        .address
        .copyOf(BYTES_OF_NETWORK)
        .toHexString()
}
