package com.orbelhq.orbel.throttle

import com.orbelhq.orbel.http.Exchange
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.Middleware
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

class ThrottleTest {
    private var now = Instant.fromEpochSeconds(6_018)

    private val clock =
        object : Clock {
            override fun now() = this@ThrottleTest.now
        }

    private fun limitOf(requests: Int) = Throttle(Limit(requests, 60), MemoryCounter(), clock)

    private suspend fun Middleware.from(
        address: String,
        response: Response = Response(204),
    ) = answer(Exchange(Request("GET", "/"), address)) { response }

    @Test
    fun `counts the requests of each client in a window`() =
        waiting {
            val limit = limitOf(2)
            val first = limit.from("192.0.2.1").headers
            assertEquals("\"2-per-60s\";q=2;w=60" to "\"2-per-60s\";a=1;w=42", first["RateLimit-Policy"] to first["RateLimit"])
            limit.from("192.0.2.1")
            val refused = assertFailsWith<HttpProblem> { limit.from("192.0.2.1") }
            assertEquals(
                Triple(429, "42", "\"2-per-60s\";a=0;w=42"),
                Triple(refused.kind.status, refused.headers["Retry-After"], refused.headers["RateLimit"]),
            )
            assertEquals(204, limit.from("192.0.2.2").status)
            now = Instant.fromEpochSeconds(6_060)
            assertEquals(204, limit.from("192.0.2.1").status)
        }

    @Test
    fun `lists a limit inside another one beside it, and the same one once`() =
        waiting {
            val inner = limitOf(5).from("192.0.2.1")
            assertEquals("\"5-per-60s\";q=5;w=60, \"9-per-60s\";q=9;w=60", limitOf(9).from("192.0.2.1", inner).headers["RateLimit-Policy"])
            assertEquals("\"5-per-60s\";q=5;w=60", limitOf(5).from("192.0.2.1", inner).headers["RateLimit-Policy"])
        }

    @Test
    fun `counts a network of IPv6 as one client`() {
        assertEquals(networkOf("2001:db8::1"), networkOf("2001:db8:0:0:ffff::2%eth0"))
        assertEquals("20010db800000001", networkOf("2001:db8:0:1::"))
        assertEquals("192.0.2.1", networkOf("192.0.2.1"))
    }

    @Test
    fun `keeps its memory small, and counts the requests that come together`() =
        waiting {
            val counter = MemoryCounter(mostClients = 2)
            val flood = listOf("10.0.0.1", "10.0.0.2", "10.0.0.3", "10.0.0.4", "10.0.1.1", "20010db800010001", "10.0.0.1")
            // The two first have a count of their own, then two networks, then one for everybody.
            assertEquals(listOf(1, 1, 1, 2, 1, 1, 2), flood.map { counter.hit(it, 1) })
            assertEquals(listOf(2, 2), listOf("10.0.1.2", "20010db800010002").map { counter.hit(it, 1) })
            withContext(Dispatchers.Default) { List(500) { async { counter.hit("z", 2) } }.awaitAll() }
            assertEquals(501, counter.hit("z", 2))
        }

    private suspend fun Middleware.failure() = assertFailsWith<UncountedRequest> { from("192.0.2.1") }.cause

    @Test
    fun `lets nobody pass a counter that fails, counts nothing or does not answer`() =
        waiting {
            fun limitOf(counter: RateCounter) = Throttle(Limit(5, 60), counter, clock)
            assertEquals("down", limitOf { _, _ -> error("down") }.failure()?.message)
            assertEquals("The counter gives 0 for a request.", limitOf { _, _ -> 0 }.failure()?.message)
            assertIs<TimeoutCancellationException>(limitOf { _, _ -> awaitCancellation() }.failure())
            val left = launch { limitOf { _, _ -> awaitCancellation() }.from("192.0.2.1") }
            yield()
            left.cancelAndJoin()
            assertTrue(left.isCancelled)
        }

    @Test
    fun `refuses a limit that lets nobody in`() {
        assertFailsWith<IllegalArgumentException> { throttle(0, 1.hours) }
        assertFailsWith<IllegalArgumentException> { throttle(1, 5.milliseconds) }
        waiting { assertEquals(204, throttle(1, 1.hours).from("192.0.2.1").status) }
    }
}
