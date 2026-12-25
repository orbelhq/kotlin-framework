package com.orbelhq.orbel.database

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.sqlite.SQLiteConnection
import org.sqlite.SQLiteDataSource
import java.sql.SQLException
import java.sql.SQLTransientConnectionException
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/** A server that a test stops, and that counts who asks it. */
private class Server : SQLiteDataSource() {
    @Volatile
    var isUp = false

    @Volatile
    var asked = 0

    override fun getConnection(
        username: String?,
        password: String?,
    ): SQLiteConnection {
        asked++
        return if (isUp) super.getConnection(username, password) else throw SQLException("wrong password")
    }
}

class ReachTest {
    private val time = TestTimeSource()
    private val server = Server().apply { url = "jdbc:sqlite::memory:" }

    private fun reaching(
        connections: Int = 1,
        patience: Duration = 1.seconds,
        test: (Reach) -> Unit,
    ) {
        val settings =
            HikariConfig().apply {
                poolName = "replica"
                dataSource = server
                maximumPoolSize = connections
                minimumIdle = 0
                connectionTimeout = patience.inWholeMilliseconds
                initializationFailTimeout = -1
            }
        HikariDataSource(settings).use { test(Reach(it, time)) }
    }

    private fun refused(reach: Reach) {
        val error = assertFailsWith<SQLTransientConnectionException> { reach.connection() }
        assertEquals("The replica gives no connection: wrong password", error.message)
    }

    @Test
    fun `fails at once while its server gives no connection, and asks again a second later`() =
        reaching { reach ->
            refused(reach)
            val asked = server.asked
            repeat(3) { refused(reach) }
            assertEquals(asked, server.asked)
            time += 1.seconds
            refused(reach)
            server.isUp = true
            refused(reach)
            time += 1.seconds
            repeat(2) { reach.connection().close() }
        }

    @Test
    fun `lets one query at a time ask its server again`() =
        reaching(patience = 2.seconds) { reach ->
            val first = thread { refused(reach) }
            Thread.sleep(1_200)
            val late = thread { refused(reach) }
            first.join()
            time += 1.seconds
            val asks = thread { refused(reach) }
            // It waited since before the silence: its failure leaves the turn to the one that asks.
            late.join()
            time += 1.seconds
            refused(reach)
            assertTrue(asks.isAlive)
            asks.join()
        }

    @Test
    fun `goes on with the connections that it has when its server gives no other`() =
        reaching(connections = 2) { reach ->
            server.isUp = true
            val open = reach.connection()
            server.isUp = false
            refused(reach)
            open.close()
            reach.connection().close()
        }

    @Test
    fun `waits for its turn when every connection works`() =
        reaching { reach ->
            server.isUp = true
            reach.connection().use {
                val error = assertFailsWith<SQLTransientConnectionException> { reach.connection() }
                assertEquals(null, error.cause)
            }
            reach.connection().close()
        }
}
