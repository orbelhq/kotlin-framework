package com.orbelhq.orbel.database

import com.orbelhq.orbel.testing.emptyFile
import com.orbelhq.orbel.testing.onEach
import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.TestFactory
import java.sql.DriverManager
import java.sql.SQLException
import java.sql.SQLTransientConnectionException
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private suspend fun createNotes(database: Database) {
    val dialect = database.dialect
    database.execute(
        "CREATE TABLE notes (id ${dialect.idType()}, name VARCHAR(50) NOT NULL UNIQUE, body ${dialect.longTextType()}, " +
            "at ${dialect.timeType()}, is_read BOOLEAN)",
    )
}

private suspend fun Database.names() = query("SELECT name FROM notes ORDER BY id") { it.text("name") }

private suspend fun Database.add(name: String) = insert("INSERT INTO notes (name) VALUES (?)", name)

/** A query that nothing ends but a stop. */
private fun endless(dialect: Dialect) =
    when (dialect) {
        Sqlite -> "WITH RECURSIVE numbers(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM numbers) SELECT COUNT(*) FROM numbers"
        Postgres -> "SELECT pg_sleep(600)"
        Mysql -> "SELECT SLEEP(600)"
    }

class DatabaseTest {
    @TestFactory
    fun `reads what it wrote, by the names of the columns`() =
        onEach { database ->
            database.ping()
            createNotes(database)
            val at = Instant.parse("2026-12-31T20:00:00.123Z")
            val sql = "INSERT INTO notes (name, at, is_read) VALUES (?, ?, ?)"
            assertEquals(1, database.insert(sql, "One", database.dialect.time(at), true))
            assertEquals(1, database.execute("UPDATE notes SET body = ? WHERE id = ?", "é", 1L))
            val row = database.query("SELECT id, name, body, at, is_read, 1.5 AS rate FROM notes") { it }.single()
            assertEquals(
                listOf<Any>(1L, "é", at, true, 1.5),
                listOf(row.long("id"), row.text("body"), row.instant("at"), row.boolean("is_read"), row.double("rate")),
            )
            assertFailsWith<IllegalArgumentException> { row.text("nothing") }
            assertNull(database.query("SELECT NULL AS absent") { it.textOrNull("absent") }.single())
        }

    @TestFactory
    fun `keeps every change of a transaction, or none`() =
        onEach { database ->
            createNotes(database)
            database.transaction {
                database.add("One")
                database.transaction { database.add("Two") }
                assertTrue(database.isInTransaction())
            }
            assertFalse(database.isInTransaction())
            assertFailsWith<IllegalStateException> {
                database.transaction {
                    database.add("Three")
                    error("no")
                }
            }
            assertEquals(listOf("One", "Two"), database.names())
        }

    @TestFactory
    fun `runs one at a time the queries that the children of a transaction send together`() =
        onEach { database ->
            createNotes(database)
            database.transaction { coroutineScope { List(20) { async(Dispatchers.Default) { database.add("$it") } }.awaitAll() } }
            assertEquals(20, database.names().size)
        }

    @TestFactory
    fun `undoes the transaction of a client that leaves, and gives its connection back`() =
        onEach { database ->
            createNotes(database)
            repeat(20) {
                val written = CompletableDeferred<Unit>()
                val request =
                    launch(Dispatchers.Default) {
                        database.transaction {
                            database.add("One")
                            written.complete(Unit)
                            awaitCancellation()
                        }
                    }
                written.await()
                request.cancelAndJoin()
            }
            assertEquals(emptyList(), database.names())
        }

    @TestFactory
    fun `gives back the connections of the requests that leave at any moment`() =
        onEach { database ->
            createNotes(database)
            coroutineScope {
                repeat(100) { round ->
                    val requests = List(10) { launch(Dispatchers.Default) { database.query("SELECT 1") {} } }
                    if (round % 2 == 0) requests.forEach { it.cancelAndJoin() }
                }
            }
            coroutineScope { repeat(8) { launch { database.ping() } } }
        }

    @TestFactory
    fun `stops in the database the query of a client that leaves`() =
        onEach { database ->
            repeat(3) {
                val request = launch(Dispatchers.Default) { database.query(endless(database.dialect)) {} }
                delay(300.milliseconds)
                withTimeout(5.seconds) { request.cancelAndJoin() }
                assertTrue(request.isCancelled)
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
    fun `lets more requests wait than it has connections`() =
        onEach { database ->
            createNotes(database)
            withContext(Dispatchers.Default) {
                List(50) { async { database.transaction { database.add("$it").also { database.names() } } } }.awaitAll()
            }
            assertEquals(50, database.names().size)
        }

    @TestFactory
    fun `knows a conflict from an outage`() =
        onEach { database ->
            createNotes(database)
            database.add("One")
            val error = assertFailsWith<SQLException> { database.add("One") }
            assertTrue(database.dialect.isConflict(error))
            assertNull(database.outageOf(IllegalStateException(error)))
            assertEquals(Outage.BUSY, database.outageOf(IllegalStateException(SQLTransientConnectionException("full"))))
        }

    @TestFactory
    fun `changes or leaves the row that already has an id`() =
        onEach { database ->
            database.execute("CREATE TABLE marks (id VARCHAR(9) PRIMARY KEY, value INTEGER)")

            suspend fun put(
                value: Int,
                changed: List<String>,
            ) = database.execute("INSERT INTO marks (id, value) VALUES (?, ?) ${database.dialect.upsert(changed)}", "a", value)
            put(1, emptyList())
            put(2, emptyList())
            assertEquals(listOf(1L), database.query("SELECT value FROM marks") { it.long("value") })
            put(3, listOf("value"))
            assertEquals(listOf(3L), database.query("SELECT value FROM marks") { it.long("value") })
        }

    @Test
    fun `keeps the reason of a transaction that cannot be undone`() {
        val reason = IllegalStateException("no")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { undo(it, reason) }
        assertEquals("database in auto-commit mode", reason.suppressed.single().message)
    }

    @Test
    fun `names the library that a project lacks`() {
        val error = assertFailsWith<IllegalStateException> { requireDriver(Postgres, "jdbc:none:a") }
        assertContains(error.message.orEmpty(), "runtimeOnly(\"org.postgresql:postgresql\")")
    }

    @Test
    fun `says that it is busy when every connection is taken for too long`() =
        waiting {
            Database(emptyFile(maxConnections = 1)).use { database ->
                val taken = CompletableDeferred<Unit>()
                val holder =
                    launch {
                        database.transaction {
                            taken.complete(Unit)
                            awaitCancellation()
                        }
                    }
                taken.await()
                val error = assertFailsWith<IllegalStateException> { database.ping() }
                assertEquals(Outage.BUSY, database.outageOf(error))
                holder.cancelAndJoin()
                database.ping()
            }
        }
}
