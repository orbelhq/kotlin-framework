package com.orbelhq.orbel.database

import com.orbelhq.orbel.testing.onEach
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.TestFactory
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.milliseconds

private suspend fun Database.texts() = query("SELECT body FROM texts") { it.text("body") }

private suspend fun Database.writeTexts() {
    execute("CREATE TABLE texts (body ${dialect.longTextType()})")
    repeat(8) { execute("INSERT INTO texts (body) VALUES (?)", "a".repeat(100_000)) }
}

class WeightTest {
    @TestFactory
    fun `stops the rows that the memory has no room for, and reads on`() =
        onEach { database ->
            database.writeTexts()
            val weight = Weight(Share(400_000))
            withContext(weight) {
                assertEquals(Outage.LOST, database.outageOf(assertFails { database.texts() }))
                assertEquals(Outage.LOST, database.outageOf(assertFails { database.transaction { database.texts() } }))
                weight.free()
                database.ping()
            }
            assertEquals(8, database.texts().size)
        }

    @TestFactory
    fun `stops in the middle of what a server sends`() =
        onEach { database ->
            if (database.dialect == Sqlite) return@onEach
            database.writeTexts()
            withContext(Weight(Share(400_000))) { assertIs<SQLException>(assertFails { database.texts() }) }
        }

    @TestFactory
    fun `counts the rows that hold nothing`() =
        onEach { database ->
            database.writeTexts()
            withContext(Weight(Share(60_000))) {
                assertIs<TooMuchToRead>(assertFails { database.query("SELECT NULL AS missing FROM texts a, texts b, texts c") { it } })
            }
        }

    @TestFactory
    fun `leaves a connection that answers behind a client that left`() =
        onEach { database ->
            database.writeTexts()
            repeat(30) { turn ->
                val left = launch(Weight(Share(400_000))) { assertFails { database.texts() } }
                delay(turn.milliseconds / 4)
                left.cancelAndJoin()
                assertEquals(8, database.texts().size)
            }
        }

    @TestFactory
    fun `leaves the next query a connection that answers`() =
        onEach { database ->
            database.writeTexts()
            repeat(5) {
                withContext(Weight(Share(400_000))) { assertFails { database.texts() } }
                assertEquals(8, database.texts().size)
                withContext(Weight(Share(400_000))) { assertFails { database.transaction { database.texts() } } }
                database.transaction { assertEquals(8, database.texts().size) }
            }
        }

    @TestFactory
    fun `counts together what the requests read, until each one ends`() =
        onEach { database ->
            database.writeTexts()
            val share = Share(3_000_000)
            val (first, second) = List(2) { Weight(share) }
            withContext(first) { database.texts() }
            withContext(second) {
                assertFails { repeat(3) { database.texts() } }
                listOf(first, second).forEach(Weight::free)
                assertEquals(8, database.texts().size)
            }
        }

    @TestFactory
    fun `writes and commits when the memory is full`() =
        onEach { database ->
            database.writeTexts()
            withContext(Weight(Share(0))) {
                database.transaction { database.execute("INSERT INTO texts (body) VALUES ('b')") }
                database.ping()
                assertFails { database.texts() }
            }
            assertEquals(9, database.texts().size)
        }

    @Test
    fun `counts once the rows and the answer that they make`() {
        val weight = Weight(Share(10))
        weight.take(6)
        assertEquals(listOf(true, true, false), listOf(4L, 10L, 11L).map(weight::holds))
        assertFailsWith<IOException> { weight.take(1) }
        weight.free()
        assertEquals(true, weight.holds(10))
    }

    @Test
    fun `opens the sockets that a driver asks for`() {
        val here = InetAddress.getLoopbackAddress()
        ServerSocket(0, 9, here).use { server ->
            val port = server.localPort
            val sockets = PostgresSockets()
            val opened =
                listOf<Socket>(
                    sockets.createSocket(here, port),
                    sockets.createSocket(here, port, here, 0),
                    sockets.createSocket(here.hostAddress, port),
                    sockets.createSocket(here.hostAddress, port, here, 0),
                )
            assertEquals(
                listOf(1, 2, 3, 4, -1),
                opened.mapIndexed { index, socket ->
                    server.accept().use { it.getOutputStream().write(index + 1) }
                    socket.getInputStream().read()
                } + opened.first().getInputStream().read(),
            )
            opened.forEach(Socket::close)
        }
    }
}
