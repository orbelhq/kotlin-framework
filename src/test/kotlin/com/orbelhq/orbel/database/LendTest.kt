package com.orbelhq.orbel.database

import com.orbelhq.orbel.testing.onEach
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.TestFactory
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Statement
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val FORWARD = ResultSet.TYPE_FORWARD_ONLY
private const val READ = ResultSet.CONCUR_READ_ONLY
private const val HOLD = ResultSet.CLOSE_CURSORS_AT_COMMIT

private suspend fun Database.withMarks() = execute("CREATE TABLE marks (id INTEGER PRIMARY KEY)")

private suspend fun Database.marks() = query("SELECT id FROM marks ORDER BY id") { it.long("id") }

private fun Connection.add(id: Int): Int = prepareStatement("INSERT INTO marks (id) VALUES ($id)").use { it.executeUpdate() }

private fun Connection.count(): Int = prepareStatement("SELECT COUNT(*) FROM marks").use { countOf(it.executeQuery()) }

private fun countOf(found: ResultSet): Int = found.also { it.next() }.getInt(1)

/** What a library throws around the error of the driver. */
private class LibraryError(
    cause: Throwable,
) : RuntimeException(cause)

private const val ONE = "SELECT 1"

/** How a library may ask for a statement. */
private val forms =
    listOf<(Connection) -> Statement>(
        { it.createStatement(FORWARD, READ) },
        { it.createStatement(FORWARD, READ, HOLD) },
        { it.prepareStatement(ONE, Statement.NO_GENERATED_KEYS) },
        { it.prepareStatement(ONE, intArrayOf(1)) },
        { it.prepareStatement(ONE, arrayOf("id")) },
        { it.prepareStatement(ONE, FORWARD, READ) },
        { it.prepareStatement(ONE, FORWARD, READ, HOLD) },
        { it.prepareCall(ONE) },
        { it.prepareCall(ONE, FORWARD, READ) },
        { it.prepareCall(ONE, FORWARD, READ, HOLD) },
    )

class LendTest {
    @TestFactory
    fun `stores what a library writes with the rest of the transaction`() =
        onEach { database ->
            database.withMarks()
            database.transaction {
                database.execute("INSERT INTO marks (id) VALUES (1)")
                assertEquals(2, database.lend { it.add(2).let { _ -> it.count() } })
            }
            assertFailsWith<IllegalStateException> {
                database.transaction {
                    database.lend { it.add(3) }
                    error("no")
                }
            }
            database.lend { it.add(4) }
            assertFailsWith<IllegalStateException> { database.lend { it.add(5).also { error("no") } } }
            assertEquals(listOf(1L, 2L, 4L), database.marks())
        }

    @TestFactory
    fun `reads the database itself while a transaction writes`() =
        onEach { database ->
            database.withMarks()
            assertFailsWith<IllegalStateException> { database.reader.reader.lend { it.add(1) } }
            database.transaction {
                database.lend { it.add(1) }
                assertEquals(1, database.reader.lend { it.count().also { _ -> it.rollback() } })
                val other = CoroutineScope(Dispatchers.Default).async { database.reader.lend { it.count() } }
                assertEquals(0, withTimeout(1.seconds) { other.await() })
            }
            assertEquals(listOf(1L), database.marks())
        }

    @TestFactory
    fun `leaves the end of the transaction to Orbel`() =
        onEach { database ->
            database.withMarks()
            assertFailsWith<IllegalStateException> {
                database.lend {
                    it.autoCommit = true
                    it.isReadOnly = true
                    it.transactionIsolation = Connection.TRANSACTION_SERIALIZABLE
                    it.add(1)
                    it.commit()
                    it.close()
                    assertFalse(it.isClosed)
                    error("no")
                }
            }
            assertEquals(emptyList(), database.marks())
        }

    @TestFactory
    fun `stores nothing of a transaction that a library rolled back, even when its work goes on`() =
        onEach { database ->
            database.withMarks()
            assertFailsWith<IllegalStateException> { database.lend { it.add(1).also { _ -> it.rollback() } } }
            assertFailsWith<IllegalStateException> {
                database.transaction {
                    database.lend { it.rollback() }
                    database.execute("INSERT INTO marks (id) VALUES (2)")
                }
            }
            assertEquals(emptyList(), database.marks())
        }

    @TestFactory
    fun `runs one work at a time on the connection of a transaction`() =
        onEach { database ->
            database.withMarks()
            database.transaction {
                coroutineScope { (1..8).map { id -> async { database.lend { alone { it.add(id) } } } }.awaitAll() }
            }
            assertEquals((1L..8L).toList(), database.marks())
        }

    @TestFactory
    fun `finds the error of the driver behind that of a library`() =
        onEach { database ->
            database.withMarks()

            suspend fun add() = database.lend { connection -> wrapped { connection.add(1) } }
            add()
            val error = assertFailsWith<LibraryError> { add() }
            assertTrue(sqlErrorsOf(error).any(database.dialect::isConflict))
        }

    @TestFactory
    fun `bounds the time of each statement`() =
        onEach { database ->
            Database(database.config.copy(timeout = 1.seconds)).use { hurried ->
                // SQLite bounds no query: there, the one of a client that leaves alone is stopped.
                if (hurried.dialect == Sqlite) return@use
                val ways = listOf<(Connection) -> Statement>({ it.createStatement() }, { it.prepareStatement("SELECT 1") })
                hurried.lend { connection -> ways.forEach { way -> way(connection).use { assertEquals(1, it.queryTimeout) } } }
            }
        }

    @TestFactory
    fun `stops the query of a library, and stores nothing of its transaction`() =
        onEach { database ->
            database.withMarks()
            assertFailsWith<IllegalStateException> {
                database.transaction {
                    assertNull(
                        withTimeoutOrNull(300.milliseconds) {
                            database.lend { connection ->
                                connection.add(1)
                                val slow = connection.prepareStatement(endless(database.dialect))
                                connection.prepareStatement("SELECT 2").use { wrapped { slow.executeQuery().next() } }
                            }
                        },
                    )
                }
            }
            assertEquals(emptyList(), database.marks())
        }

    @TestFactory
    fun `lends the replica to read, and the open transaction inside of one`() =
        onEach { database ->
            database.withMarks()
            database.replica().use { replica ->
                assertEquals(0, replica.lend { it.count() })
                database.transaction {
                    database.lend { it.add(1) }
                    assertEquals(1, replica.lend { it.count() })
                }
                assertFailsWith<IllegalStateException> { replica.lend { it.add(2) } }
                assertFailsWith<IllegalStateException> { replica.lend { it.createStatement() } }
            }
            assertEquals(listOf(1L), database.marks())
        }

    @TestFactory
    fun `follows the statements of every form`() =
        onEach { database ->
            val times = forms.mapNotNull { form -> database.timeOf(form) }
            val limit = database.config.timeout.inWholeSeconds
            // The driver of SQLite bounds none.
            if (database.dialect != Sqlite) assertEquals(setOf(limit), times.toSet())
        }
}

/** The time that a statement has, `null` for a form that the driver has not. */
private suspend fun Database.timeOf(form: (Connection) -> Statement): Long? =
    try {
        lend { connection -> form(connection).use { it.queryTimeout.toLong() } }
    } catch (_: SQLException) {
        null
    }

private val works = AtomicInteger()

/** Fails when another work runs at the same time. */
private fun alone(work: () -> Unit) {
    check(works.incrementAndGet() == 1) { "Two works share the connection." }
    Thread.sleep(5)
    work()
    works.decrementAndGet()
}

private fun <R> wrapped(work: () -> R): R =
    try {
        work()
    } catch (error: SQLException) {
        throw LibraryError(error)
    }
