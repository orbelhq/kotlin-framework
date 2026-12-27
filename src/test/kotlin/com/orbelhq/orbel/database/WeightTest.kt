package com.orbelhq.orbel.database

import com.mysql.cj.conf.DefaultPropertySet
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
    fun `keeps what a library read until the answer is sent`() =
        onEach { database ->
            // The driver of SQLite receives nothing.
            if (database.dialect == Sqlite) return@onEach
            database.writeTexts()
            val weight = Weight(Share(1_500_000))
            withContext(weight) {
                database.lend { it.prepareStatement("SELECT body FROM texts").executeQuery().next() }
                assertEquals(Outage.LOST, database.outageOf(assertFails { database.texts() }))
                weight.free()
                database.lend { it.prepareStatement("SELECT body FROM texts").executeQuery().next() }
            }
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
    fun `counts what the sockets of the drivers receive`() {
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
                    MysqlSockets().connect(here.hostAddress, port, DefaultPropertySet(), 0),
                )
            opened.forEach { assertCounts(server.accept(), it) }
        }
    }

    /** Twelve bytes, then the end: a query that has room for eight reads the first three, and not the nine others. */
    private fun assertCounts(
        sender: Socket,
        receiver: Socket,
    ) {
        sender.use { it.getOutputStream().write(ByteArray(12)) }
        val received = receiver.getInputStream()
        val weight = Weight(Share(8))
        weight.receiving { assertEquals(listOf(0, 2), listOf(received.read(), received.readNBytes(2).size)) }
        weight.receiving { assertFailsWith<TooMuchToRead> { received.readNBytes(9) } }
        assertEquals(-1, received.read())
        receiver.close()
    }
}
