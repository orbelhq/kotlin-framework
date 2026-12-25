package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.config.ServerConfig
import com.orbelhq.orbel.config.TrustedProxies
import com.orbelhq.orbel.config.affordableConnections
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.log.Level
import com.orbelhq.orbel.routing.Call
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.Wire
import com.orbelhq.orbel.testing.apiOf
import com.orbelhq.orbel.testing.serving
import com.orbelhq.orbel.testing.waiting
import io.netty.buffer.Unpooled
import io.netty.handler.codec.http.DefaultHttpContent
import io.netty.handler.codec.http.DefaultLastHttpContent
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class RoomTest {
    private val journal = Journal()
    private val config = ServerConfig(maxConnections = 8, trustedProxies = TrustedProxies(listOf("10.0.0.1")))
    private val room = Room(config, journal, memory = 80)

    @Test
    fun `leaves room for the others when one client takes its part`() {
        assertEquals(listOf(true, true, false), List(3) { room.enter("192.0.2.1") })
        assertEquals(listOf(true, true, false), listOf("2001:db8::1", "2001:db8::2", "2001:db8::3").map(room::enter))
        assertEquals(List(4) { true }, List(4) { room.enter("10.0.0.1") })
        assertFalse(room.enter("192.0.2.9"))
        room.leave("192.0.2.1")
        assertTrue(room.enter("192.0.2.9"))
        assertEquals(listOf("connection refused: MAX_CONNECTIONS"), journal.messages(Level.WARN))
    }

    @Test
    fun `counts the connections that the memory and the open files allow`() {
        assertEquals(2_048, affordableConnections(memory = 128L shl 20, files = 1L shl 20))
        assertEquals(768, affordableConnections(memory = 1L shl 40, files = 1_024))
        assertEquals(1, affordableConnections(memory = 1, files = 1))
    }

    private fun body() = Incoming(begin = {}, ask = {}, room)

    @Test
    fun `refuses the body that the memory has no room for, and gives back what the others held`() =
        waiting {
            val first = body().apply { receive(DefaultLastHttpContent(Unpooled.copiedBuffer("12345678", Charsets.US_ASCII))) }
            assertEquals(8, first.read(100).size)
            val second = body().apply { receive(DefaultHttpContent(Unpooled.copiedBuffer("123", Charsets.US_ASCII))) }
            assertEquals(503, assertFailsWith<HttpProblem> { second.read(100) }.kind.status)
            assertFalse(second.isWhole)
            listOf(first, first, second).forEach(Incoming::free)
            assertTrue(room.take(10))
        }

    private fun Wire.health() = send("GET /health HTTP/1.1\nHost: localhost\n\n").status()

    /** The server knows of a client that left a moment after it did. */
    private fun isServed(port: Int) =
        try {
            Wire(port).use { it.health() == 200 }
        } catch (_: IllegalStateException) {
            false
        } catch (_: IOException) {
            false
        }

    @Test
    fun `closes the connections beyond MAX_CONNECTIONS, and serves those that follow`() =
        serving(apiOf(Config(server = config.copy(port = 0), logger = journal)) {}) { port, _ ->
            val held = List(2) { Wire(port).also { wire -> assertEquals(200, wire.health()) } }
            Wire(port).use { refused -> assertTrue(refused.isClosed()) }
            held.forEach(Wire::close)
            withTimeout(5.seconds) { while (!isServed(port)) delay(5.milliseconds) }
        }

    /** Larger than all the answers in flight may be. */
    private fun huge() = Response(200, body = ByteArray((Runtime.getRuntime().maxMemory() / 8).toInt() + 1))

    private val huge =
        apiOf(Config(server = config.copy(port = 0), logger = journal)) {
            get("/huge") { handle { _: Call -> huge() } }
            post("/huge") { handle { _: Call -> huge() } }
        }

    @Test
    fun `refuses the answer that the memory has no room for, and serves the next one`() =
        serving(huge) { port, _ ->
            Wire(port).use { wire ->
                assertContains(wire.send("GET /v1/huge HTTP/1.1\nHost: localhost\n\n").read().first, "Retry-After: 1")
                val written = wire.send("POST /v1/huge HTTP/1.1\nHost: localhost\nContent-Length: 0\n\n").read()
                assertContains(written.second, "Read what is stored before you send a change again.")
                assertEquals("/v1/huge", journal.pathOf("response refused: no memory left"))
                assertEquals(200, wire.health())
            }
        }
}
