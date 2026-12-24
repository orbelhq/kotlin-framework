package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.data.Model
import com.orbelhq.orbel.data.Table
import com.orbelhq.orbel.database.Database
import kotlinx.serialization.serializer

/**
 * The tables and the queries of an API, read on the replica of `DATABASE_READ_URL`, or on the database itself without one. A
 * replica is late by a moment: read there what may be a little old, such as a report.
 */
public class Replica internal constructor(
    /**
     * Its queries. It refuses `execute`, `insert` and `transaction`. A write that `query` hides, such as `INSERT ... RETURNING`,
     * is refused by the server of a replica, and by nobody without one or inside a transaction.
     */
    public val database: Database,
    private val mistakes: MutableList<String>,
) {
    /** The rows of a table, to read: `app.replica.table<Report, Long>("reports")`. */
    public inline fun <reified T : Any, reified I : Any> table(name: String): Table<T, I> =
        table(Model(name, serializer<T>(), serializer<I>()))

    @PublishedApi
    internal fun <T : Any, I : Any> table(model: Model<T, I>): Table<T, I> =
        Table(database, model, unique = emptyList()).also { mistakes += it.mistakes }
}
