package com.orbelhq.orbel.database

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.sql.SQLException
import java.sql.Statement
import kotlin.coroutines.CoroutineContext

/**
 * The statement that runs on a connection, or those of a library, while it does: a stop never reaches one that is closed, nor
 * the next one.
 */
internal class Running {
    private val statements = mutableListOf<Statement>()

    /** Whether the request is over: what did not run yet never does. */
    @Volatile
    var isOver: Boolean = false

    /** Whether a stop reached the statement, which may have written a part of its work. */
    @Volatile
    var isStopped: Boolean = false
        private set

    /** Runs a statement that [stop] may end. */
    fun <S : Statement, R> run(
        statement: S,
        work: (S) -> R,
    ): R {
        begin(statement)
        try {
            return work(statement)
        } finally {
            end()
        }
    }

    /** Runs the statements of a library, that says each one before it runs it. */
    fun <R> each(work: (begin: (Statement) -> Unit) -> R): R =
        try {
            work(::begin)
        } finally {
            end()
        }

    @Synchronized
    private fun begin(statement: Statement) {
        if (isOver) throw SQLException("The request of this query is over.")
        statements.removeAll(Statement::isClosed)
        statements += statement
    }

    /** Waits for a stop that has begun. */
    @Synchronized
    private fun end() {
        statements.clear()
    }

    @Synchronized
    fun stop() {
        isOver = true
        isStopped = statements.isNotEmpty()
        statements.forEach(::cancel)
    }

    private fun cancel(statement: Statement) {
        try {
            statement.cancel()
        } catch (_: SQLException) {
            // The server is gone: the connection gives up by itself.
        }
    }
}

/**
 * Runs a query on its thread, and stops it in the database when the request that waits for it is over: a client that left
 * holds no connection.
 */
internal suspend fun <R> stoppable(
    threads: CoroutineContext,
    running: Running,
    work: () -> R,
): R =
    try {
        coroutineScope {
            val watch = launch(start = CoroutineStart.UNDISPATCHED) { stopAtTheEnd(running) }
            withContext(threads) { work() }.also {
                running.isOver = true
                watch.cancel()
            }
        }
    } catch (error: Exception) {
        // The error of a query that was stopped is the end of its request, not one of the database.
        currentCoroutineContext().ensureActive()
        throw error
    }

private suspend fun stopAtTheEnd(running: Running) {
    try {
        awaitCancellation()
    } finally {
        if (!running.isOver) withContext(NonCancellable + Dispatchers.IO) { running.stop() }
    }
}
