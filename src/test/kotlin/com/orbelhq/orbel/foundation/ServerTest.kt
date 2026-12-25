package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.config.ServerConfig
import com.orbelhq.orbel.config.Timeouts
import com.orbelhq.orbel.log.Level
import com.orbelhq.orbel.log.Logger
import com.orbelhq.orbel.routing.Call
import com.orbelhq.orbel.routing.CreatePost
import com.orbelhq.orbel.routing.routes
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.Wire
import com.orbelhq.orbel.testing.apiOf
import com.orbelhq.orbel.testing.serving
import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.BindException
import java.net.ConnectException
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class ServerTest {
    private val journal = Journal()
    private val started = CompletableDeferred<Unit>()
    private val left = CompletableDeferred<Unit>()
    private val release = CompletableDeferred<Unit>()

    private fun configOf(timeouts: Timeouts = Timeouts()) = Config(server = ServerConfig(port = 0, timeouts = timeouts), logger = journal)

    private val served =
        routes {
            get("/hello") { handle { call: Call -> "hello ${call.exchange.address}" } }
            get("/nothing") { handle { _: Call -> } }
            post("/posts") {
                maxBody = 100
                handle { post: CreatePost -> post.title }
            }
            post("/sizes") {
                handle { call: Call ->
                    call.request.body
                        .read(100_000)
                        .size
                }
            }
            post("/ignored") { handle { _: Call -> "ignored" } }
            get("/slow") {
                handle { _: Call ->
                    started.complete(Unit)
                    release.await()
                    "slow"
                }
            }
            get("/stubborn") { handle { _: Call -> withContext(NonCancellable) { delay(400.milliseconds) } } }
            get("/forever") {
                handle { _: Call ->
                    started.complete(Unit)
                    try {
                        delay(1.hours)
                    } finally {
                        left.complete(Unit)
                    }
                }
            }
        }

    private fun api(config: Config = configOf()) = apiOf(served, config)

    private fun wired(
        config: Config = configOf(),
        test: suspend (Wire) -> Unit,
    ) = serving(api(config)) { port, _ -> Wire(port).use { test(it) } }

    private fun get(path: String) = "GET $path HTTP/1.1\nHost: localhost\n\n"

    private fun post(
        path: String,
        body: String,
        vararg headers: String,
    ) = "POST $path HTTP/1.1\nHost: localhost\nContent-Type: application/json\nContent-Length: ${body.length}\n" +
        headers.joinToString("") { "$it\n" } + "\n$body"

    @Test
    fun `answers one request after another on the same connection`() =
        wired { wire ->
            assertEquals("""{"data":"hello 127.0.0.1"}""", wire.send(get("/v1/hello")).read().second)
            assertEquals(204, wire.send(get("/v1/nothing")).status())
            assertEquals("""{"data":"One"}""", wire.send(post("/v1/posts", """{"title": "One"}""")).read().second)
            assertEquals(200, wire.send(get("/health")).status())
        }

    @Test
    fun `answers in their order the requests that a client sends without waiting`() =
        wired { wire ->
            wire.send(get("/v1/slow") + get("/v1/hello") + get("/v1/nothing"))
            started.await()
            release.complete(Unit)
            assertEquals(listOf("""{"data":"slow"}""", """{"data":"hello 127.0.0.1"}""", ""), List(3) { wire.read().second })
        }

    @Test
    fun `reads whole each body of the requests that a client sends without waiting`() =
        serving(api()) { port, _ ->
            Wire(port).use { wire ->
                repeat(1_000) { turn ->
                    val sizes = listOf(10, 30_000)
                    wire.send(sizes.joinToString("") { post("/v1/sizes", "a".repeat(it)) })
                    assertEquals(sizes.map { """{"data":$it}""" }, sizes.map { wire.read().second }, "turn $turn")
                }
            }
        }

    @Test
    fun `dates its answers, and answers a 500 when the access log fails`() {
        val failing =
            Logger { level, message, fields ->
                check(message != "request") { "The disk is full." }
                journal.log(level, message, fields)
            }
        wired(configOf().copy(logger = failing)) { wire ->
            val (head) = wire.send(get("/v1/hello?token=secret")).read()
            assertContains(head, " 500 ")
            assertContains(head, Regex("(?i)\\ndate: \\w{3}, \\d\\d \\w{3} \\d{4} [\\d:]{8} GMT"))
            assertEquals(listOf("no answer"), journal.messages(Level.ERROR))
            assertEquals("/v1/hello", journal.pathOf("no answer"))
        }
    }

    @Test
    fun `reads a body in chunks, and one that waits for its go-ahead`() =
        wired { wire ->
            val chunks = "POST /v1/posts HTTP/1.1\nHost: a\nContent-Type: application/json\nTransfer-Encoding: chunked\n\n"
            wire.send("${chunks}d\n{\"title\": \"On\n3\ne\"}\n0\n\n")
            assertEquals("""{"data":"One"}""", wire.read().second)
            val (head, body) = post("/v1/posts", """{"title": "Two"}""", "Expect: 100-continue").split("\n\n")
            assertEquals(100, wire.send("$head\n\n").status())
            assertEquals("""{"data":"Two"}""", wire.send(body).read().second)
        }

    @Test
    fun `closes after an answer that left a part of the body unread`() =
        wired { wire ->
            val (head, body) = wire.send(post("/v1/posts", "a".repeat(200)).replace("200", "300")).read()
            assertContains(head, " 413 ")
            assertContains(body, "larger than 100 bytes")
            assertContains(head.lowercase(), "connection: close")
            assertTrue(wire.isClosed())
        }

    @Test
    fun `closes a connection whose body no handler read, and one that asks for it`() {
        wired { wire ->
            assertContains(
                wire
                    .send(post("/v1/ignored", "{}"))
                    .read()
                    .first
                    .lowercase(),
                "connection: close",
            )
        }
        wired { wire ->
            wire.send("GET /v1/hello HTTP/1.1\nHost: a\nConnection: close\n\n").read()
            assertTrue(wire.isClosed())
        }
    }

    @Test
    fun `answers a 408 to a request that takes too long, and closes an idle connection`() {
        val short = configOf(Timeouts(readHeader = 100.milliseconds, read = 100.milliseconds, idle = 100.milliseconds))
        wired(short) { wire -> assertEquals(408, wire.send("GET / HT").status()) }
        wired(short) { wire -> assertEquals(408, wire.send(post("/v1/posts", "{}  ").dropLast(2)).status()) }
        wired(short) { wire -> assertTrue(wire.isClosed()) }
        wired(short) { wire -> assertTrue(wire.send(get("/v1/hello")).also { it.read() }.isClosed()) }
    }

    @Test
    fun `cancels the handler of a client that leaves`() =
        serving(api()) { port, _ ->
            Wire(port).use {
                it.send(get("/v1/forever?token=secret"))
                started.await()
            }
            withTimeout(5.seconds) { left.await() }
            withTimeout(5.seconds) { while ("request cancelled" !in journal.messages(Level.DEBUG)) delay(5.milliseconds) }
            assertEquals("/v1/forever", journal.pathOf("request cancelled"))
            assertEquals(emptyList(), journal.messages(Level.ERROR))
        }

    @Test
    fun `survives a client that crashes`() =
        serving(api()) { port, _ ->
            Wire(port).send(get("/v1/forever")).also { started.await() }.reset()
            withTimeout(5.seconds) { while ("connection closed" !in journal.messages(Level.DEBUG)) delay(5.milliseconds) }
            Wire(port).use { assertEquals(200, it.send(get("/health")).status()) }
        }

    @Test
    fun `cuts the answer that comes after WRITE_TIMEOUT`() =
        wired(configOf(Timeouts(write = 100.milliseconds))) { wire ->
            assertTrue(wire.send(get("/v1/stubborn?token=secret")).isClosed())
            assertEquals(listOf("response cut after WRITE_TIMEOUT"), journal.messages(Level.WARN))
            assertEquals("/v1/stubborn", journal.pathOf("response cut after WRITE_TIMEOUT"))
        }

    /** The system closes the door a moment after the server does: until then it takes a connection that nothing serves. */
    private fun accepts(port: Int): Boolean =
        try {
            Wire(port).close()
            true
        } catch (_: ConnectException) {
            false
        }

    @Test
    fun `lets the request in flight finish as it stops`() =
        waiting {
            val server = Server(api())
            val port = server.start()
            val idle = Wire(port).send(get("/v1/hello")).also { it.read() }
            val busy = Wire(port).send(get("/v1/slow"))
            started.await()
            val stop = launch { server.stop() }
            assertTrue(withContext(Dispatchers.IO) { idle.isClosed() })
            withTimeout(5.seconds) { while (accepts(port)) delay(5.milliseconds) }
            release.complete(Unit)
            val (head, body) = withContext(Dispatchers.IO) { busy.read() }
            assertEquals("""{"data":"slow"}""", body)
            assertContains(head.lowercase(), "connection: close")
            stop.join()
            assertContains(journal.messages(Level.INFO), "shutting down")
        }

    @Test
    fun `cuts the request that outlives SHUTDOWN_TIMEOUT`() =
        waiting {
            val server = Server(api(configOf(Timeouts(shutdown = 50.milliseconds))))
            val wire = Wire(server.start()).send(get("/v1/forever") + get("/v1/hello"))
            started.await()
            server.stop()
            left.await()
            assertTrue(wire.isClosed())
        }

    @Test
    fun `warns of a debug that every network sees, and fails on a port that is taken`() =
        serving(api(configOf().copy(debug = true, server = ServerConfig(host = "0.0.0.0", port = 0)))) { port, _ ->
            assertEquals(1, journal.messages(Level.WARN).size)
            // On the same address: macOS shares a port between one address and all of them.
            val twice = Server(api(Config(server = ServerConfig(host = "0.0.0.0", port = port), logger = journal)))
            assertFailsWith<BindException> { twice.start() }
            twice.stop()
        }

    @Test
    fun `removes what has expired again and again, a failure included`() =
        waiting {
            var count = 0
            val pruned =
                launch {
                    pruneEvery(1.milliseconds, journal) {
                        count += 1
                        check(count > 1) { "locked" }
                        if (count == 2) throw CancellationException("stopped")
                        started.complete(Unit)
                        awaitCancellation()
                    }
                }
            started.await()
            pruned.cancelAndJoin()
            assertEquals(List(2) { "what has expired cannot be removed" }, journal.messages(Level.WARN))
        }
}
