package com.orbelhq.orbel.database

import java.sql.CallableStatement
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.Statement

/** The rules of Orbel for a library that uses its connection. */
internal class Loan(
    private val database: Database,
    private val begin: (Statement) -> Unit,
    private val held: Held,
) {
    /** Prepares a statement that is allowed, bounds its time, and has it stop with its request. */
    fun <S : Statement> take(
        sql: String? = null,
        prepare: () -> S,
    ): S {
        database.requireAllowed(sql)
        return prepare().also(database::limit).also(begin)
    }

    /** Refuses the whole transaction. A read has nothing to undo: what comes after it goes on. */
    fun undo() {
        if (!database.onlyReads) held.cut()
    }
}

/**
 * The connection of Orbel in the hands of a library, which decides through it neither when its work is stored nor when the
 * connection goes back. The rollback of a write refuses the whole transaction, as what comes after it would otherwise be stored alone.
 */
internal class LentConnection(
    private val real: Connection,
    private val loan: Loan,
) : Connection by real {
    override fun commit(): Unit = Unit

    override fun rollback(): Unit = loan.undo()

    override fun close(): Unit = Unit

    override fun setAutoCommit(isAutomatic: Boolean): Unit = Unit

    override fun setReadOnly(isReadOnly: Boolean): Unit = Unit

    override fun setTransactionIsolation(level: Int): Unit = Unit

    override fun createStatement(): Statement = loan.take { real.createStatement() }

    override fun createStatement(
        type: Int,
        concurrency: Int,
    ): Statement = loan.take { real.createStatement(type, concurrency) }

    override fun createStatement(
        type: Int,
        concurrency: Int,
        holdability: Int,
    ): Statement = loan.take { real.createStatement(type, concurrency, holdability) }

    override fun prepareStatement(sql: String): PreparedStatement = loan.take(sql) { real.prepareStatement(sql) }

    override fun prepareStatement(
        sql: String,
        keys: Int,
    ): PreparedStatement = loan.take(sql) { real.prepareStatement(sql, keys) }

    override fun prepareStatement(
        sql: String,
        columns: IntArray,
    ): PreparedStatement = loan.take(sql) { real.prepareStatement(sql, columns) }

    override fun prepareStatement(
        sql: String,
        columns: Array<String>,
    ): PreparedStatement = loan.take(sql) { real.prepareStatement(sql, columns) }

    override fun prepareStatement(
        sql: String,
        type: Int,
        concurrency: Int,
    ): PreparedStatement = loan.take(sql) { real.prepareStatement(sql, type, concurrency) }

    override fun prepareStatement(
        sql: String,
        type: Int,
        concurrency: Int,
        holdability: Int,
    ): PreparedStatement = loan.take(sql) { real.prepareStatement(sql, type, concurrency, holdability) }

    override fun prepareCall(sql: String): CallableStatement = loan.take { real.prepareCall(sql) }

    override fun prepareCall(
        sql: String,
        type: Int,
        concurrency: Int,
    ): CallableStatement = loan.take { real.prepareCall(sql, type, concurrency) }

    override fun prepareCall(
        sql: String,
        type: Int,
        concurrency: Int,
        holdability: Int,
    ): CallableStatement = loan.take { real.prepareCall(sql, type, concurrency, holdability) }
}
