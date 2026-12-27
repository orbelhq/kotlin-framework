package com.orbelhq.orbel.database

import com.orbelhq.orbel.testing.onEach
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.TestFactory
import java.sql.SQLException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A query that nothing ends but a stop. */
internal fun endless(dialect: Dialect) =
    when (dialect) {
        Sqlite -> "WITH RECURSIVE numbers(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM numbers) SELECT n FROM numbers WHERE n < 0"
        Postgres -> "SELECT 1 FROM pg_sleep(600)"
        Mysql -> "SELECT SLEEP(600)"
    }

private suspend fun Database.add(id: Int) = execute("INSERT INTO marks (id) VALUES (?)", id)

private suspend fun Database.marks() = query("SELECT id FROM marks ORDER BY id") { it.long("id") }

private suspend fun Database.writeWithoutEnd() = execute("INSERT INTO marks (id) ${endless(dialect)}")

/** A client that leaves while the work waits for the database. */
private suspend fun CoroutineScope.leaves(work: suspend () -> Unit) {
    val request = launch(Dispatchers.Default) { work() }
    delay(300.milliseconds)
    withTimeout(5.seconds) { request.cancelAndJoin() }
    assertTrue(request.isCancelled)
}

class StopTest {
    @TestFactory
    fun `stops in the database the query of a client that leaves`() =
        onEach { database ->
            repeat(3) {
                leaves { database.query(endless(database.dialect)) {} }
            }
            database.ping()
        }

    @TestFactory
    fun `stops a query that takes longer than its time, and is busy`() =
        onEach { database ->
            Database(database.config.copy(timeout = 1.seconds)).use { hurried ->
                // SQLite bounds no query: there, the one of a client that leaves alone is stopped.
                if (hurried.dialect == Sqlite) return@use
                val error = assertFailsWith<SQLException> { hurried.query(endless(hurried.dialect)) {} }
                assertEquals(Outage.BUSY, hurried.outageOf(error))
                hurried.ping()
            }
        }

    @TestFactory
    fun `keeps the next transactions whole after a client that leaves during a write`() =
        onEach { database ->
            Database(database.config.copy(maxConnections = 1)).use { alone ->
                alone.execute("CREATE TABLE marks (id INTEGER)")
                leaves {
                    alone.transaction {
                        alone.add(1)
                        alone.writeWithoutEnd()
                    }
                }
                assertFailsWith<IllegalStateException> {
                    alone.transaction {
                        alone.add(2)
                        error("no")
                    }
                }
                assertEquals(emptyList(), alone.marks())
            }
        }

    @TestFactory
    fun `stores nothing of a transaction whose query was stopped, even when its work goes on`() =
        onEach { database ->
            database.execute("CREATE TABLE marks (id INTEGER)")

            suspend fun stopped() {
                database.add(1)
                assertNull(withTimeoutOrNull(300.milliseconds) { database.writeWithoutEnd() })
            }
            assertFailsWith<IllegalStateException> { database.transaction { stopped() } }
            assertFailsWith<IllegalStateException> {
                database.transaction {
                    stopped()
                    database.add(2)
                }
            }
            assertEquals(emptyList(), database.marks())
            database.transaction { database.add(3) }
            assertEquals(listOf(3L), database.marks())
        }

    /** A migration that is stopped still releases its lock. */
    @TestFactory
    fun `runs a query after one that was stopped, on a connection that holds no transaction`() =
        onEach { database ->
            database.pinned {
                assertNull(withTimeoutOrNull(300.milliseconds) { database.query(endless(database.dialect)) {} })
                database.ping()
            }
        }
}
