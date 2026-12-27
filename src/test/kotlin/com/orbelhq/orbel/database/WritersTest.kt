package com.orbelhq.orbel.database

import com.orbelhq.orbel.testing.emptyFile
import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.time.Duration.Companion.seconds

private const val INSERT = "INSERT INTO notes (name) VALUES (?)"

private suspend fun Database.names() = query("SELECT name FROM notes ORDER BY id") { it.text("name") }

/** Each way to write, one after the other. */
private suspend fun Database.write(number: Int) {
    val name = "$number"
    when (number % 4) {
        0 -> insert(INSERT, name)
        1 -> execute(INSERT, name)
        2 -> transaction { transaction { execute(INSERT, name) } }
        else -> query("$INSERT RETURNING name", name) { it.text("name") }
    }
}

/** A transaction that holds the file until it is told to end. */
private class Holder(
    private val database: Database,
) {
    private val end = CompletableDeferred<Unit>()

    suspend fun start(scope: CoroutineScope): Job {
        val isTaken = CompletableDeferred<Unit>()
        return scope
            .launch {
                database.transaction {
                    isTaken.complete(Unit)
                    end.await()
                }
            }.also { isTaken.await() }
    }

    fun end() = end.complete(Unit)
}

class WritersTest {
    private fun onFile(
        maxConnections: Int,
        test: suspend CoroutineScope.(Database) -> Unit,
    ) = waiting {
        Database(emptyFile(maxConnections = maxConnections)).use { database ->
            database.execute("CREATE TABLE notes (id ${database.dialect.idType()}, name VARCHAR(50) NOT NULL)")
            test(database)
        }
    }

    private fun CoroutineScope.arrive(
        database: Database,
        numbers: IntRange,
    ) = numbers.map { launch(start = CoroutineStart.UNDISPATCHED) { database.write(it) } }

    @Test
    fun `serves the writes of a file in the order that they came, however they are written`() =
        onFile(maxConnections = 25) { database ->
            val holder = Holder(database)
            holder.start(this)
            val writes = arrive(database, 0..<24)
            holder.end()
            writes.joinAll()
            assertEquals(List(24) { "$it" }, database.names())
        }

    @Test
    fun `leaves the connections to the reads while writes wait`() =
        onFile(maxConnections = 2) { database ->
            val holder = Holder(database)
            holder.start(this)
            val writes = arrive(database, 0..<8)
            assertEquals(emptyList(), withTimeout(2.seconds) { database.names() })
            holder.end()
            writes.joinAll()
            assertEquals(8, database.names().size)
        }

    @Test
    fun `is busy for a write that waits for too long, and gives its turn to the next one`() =
        onFile(maxConnections = 2) { database ->
            val holder = Holder(database)
            holder.start(this)
            arrive(database, 0..0).single().cancelAndJoin()
            val error = assertFails { database.write(1) }
            assertEquals(Outage.BUSY, database.outageOf(error))
            assertContains(error.message.orEmpty(), "Another write holds the database for too long.")
            holder.end()
            database.write(2)
            assertEquals(listOf("2"), database.names())
        }
}
