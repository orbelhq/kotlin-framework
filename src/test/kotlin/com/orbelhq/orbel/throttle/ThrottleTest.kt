package com.orbelhq.orbel.throttle

import com.orbelhq.orbel.http.Exchange
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.Middleware
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
            assertEquals(listOf(1, 1, 1, 2, 2), listOf("a", "b", "c", "d", "a").map { counter.hit(it, 1) })
            withContext(Dispatchers.Default) { List(500) { async { counter.hit("z", 2) } }.awaitAll() }
            assertEquals(501, counter.hit("z", 2))
        }

    @Test
    fun `refuses a limit that lets nobody in`() {
        assertFailsWith<IllegalArgumentException> { throttle(0, 1.hours) }
        assertFailsWith<IllegalArgumentException> { throttle(1, 5.milliseconds) }
        waiting { assertEquals(204, throttle(1, 1.hours).from("192.0.2.1").status) }
    }
}
