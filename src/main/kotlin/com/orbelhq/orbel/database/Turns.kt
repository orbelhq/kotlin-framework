package com.orbelhq.orbel.database

import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import java.sql.SQLTransientConnectionException

/** Places that are given in the order they are asked for. One that waits for longer than [patience] is refused. */
internal class Turns(
    places: Int,
    private val refusal: String,
) {
    private val free = Semaphore(places)

    /** What is taken is kept in a variable: a cancellation drops the result of a function that waits. */
    suspend fun <R> take(work: suspend () -> R): R {
        var isTaken = false
        try {
            withTimeoutOrNull(patience) {
                free.acquire()
                isTaken = true
            }
            if (!isTaken) throw SQLTransientConnectionException(refusal)
            return work()
        } finally {
            if (isTaken) free.release()
        }
    }
}

private val changes = Regex("""\b(INSERT|UPDATE|DELETE|REPLACE\s+INTO)\b""", RegexOption.IGNORE_CASE)

private val firstWord = Regex("""^\s*(INSERT|UPDATE|DELETE|REPLACE|MERGE)\b""", RegexOption.IGNORE_CASE)

/** Whether a statement is a write by its first word. The server of a replica refuses the others, and nobody without one. */
internal fun writes(sql: String): Boolean = firstWord.containsMatchIn(sql)

/** Whether a query may change rows, as `INSERT ... RETURNING` does. A read taken for a write only waits for its turn. */
internal fun mayWrite(sql: String): Boolean = changes.containsMatchIn(sql)
