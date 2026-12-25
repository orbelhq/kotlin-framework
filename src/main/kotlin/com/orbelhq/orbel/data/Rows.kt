package com.orbelhq.orbel.data

import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.domain.WriteConflict
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import java.sql.SQLException

/** The end of a `SELECT`, and what its `?` stand for. */
private class Clause(
    val sql: String,
    val parameters: List<Any?>,
)

/** The SQL of a table, which a migration created with an `id`. */
internal class Rows<T, I>(
    private val database: Database,
    private val model: Model<T, I>,
) {
    private val dialect = database.dialect
    private val table = dialect.quote(model.table)
    private val columns = model.names.joinToString(transform = dialect::quote)

    /** Whether other changes are part of the same transaction. */
    suspend fun areShared(): Boolean = database.isInTransaction()

    /** The rows of the ids that exist. */
    suspend fun find(ids: Collection<I>): Map<I, T> {
        // SQL has no empty list.
        if (ids.isEmpty()) return emptyMap()
        val marks = ids.joinToString { "?" }
        return read(Clause("WHERE id IN ($marks)", ids.map(::idOf))).toMap()
    }

    /** The row of an id, that no other write changes until the transaction ends. */
    suspend fun hold(id: I): T? = read(Clause("WHERE id = ?${dialect.rowLock}", listOf(idOf(id)))).firstOrNull()?.second

    suspend fun count(selection: Selection<T>): Long {
        val where = whereOf(selection)
        return database
            .query(
                "SELECT COUNT(*) AS total FROM $table ${where.sql}",
                *where.parameters.toTypedArray(),
            ) { it.long("total") }
            .single()
    }

    /** One page of the rows of a selection. The id settles equal values, so that pages never overlap. */
    suspend fun select(
        selection: Selection<T>,
        page: PageRequest,
    ): List<Pair<I, T>> {
        val where = whereOf(selection)
        val (property, isDescending) = selection.order
        val order = "${dialect.quote(model.columnOf(property))}${if (isDescending) " DESC" else ""}"
        return read(Clause("${where.sql} ORDER BY $order, id LIMIT ? OFFSET ?", where.parameters + page.size + page.offset))
    }

    /** Stores a row, and gives its id: the one that it has, or the number of its table. */
    suspend fun insert(fields: Fields): JsonElement {
        val isNumbered = fields.any { (column, value) -> isNumbered(column, value) }
        val given = if (isNumbered) fields - "id" else fields
        val names = given.keys.joinToString { dialect.quote(it) }
        val sql = "INSERT INTO $table ($names) VALUES (${given.keys.joinToString { "?" }})"
        val values = valuesOf(given)
        if (isNumbered) return JsonPrimitive(database.insert(sql, *values))
        database.execute(sql, *values)
        return given.getValue("id")
    }

    /** Changes the columns given of a row that exists. */
    suspend fun update(
        id: I,
        changed: Fields,
    ) {
        // SQL changes one column or more.
        if (changed.isEmpty()) return
        val columns = changed.keys.joinToString { "${dialect.quote(it)} = ?" }
        database.execute("UPDATE $table SET $columns WHERE id = ?", *valuesOf(changed), idOf(id))
    }

    suspend fun delete(id: I) {
        database.execute("DELETE FROM $table WHERE id = ?", idOf(id))
    }

    /** Runs a write in a transaction. The database refuses what the checks let through, as a [WriteConflict]. */
    suspend fun <R> write(work: suspend () -> R): R =
        try {
            database.transaction(work)
        } catch (error: SQLException) {
            throw if (dialect.isConflict(error)) WriteConflict(error) else error
        }

    private suspend fun read(clause: Clause): List<Pair<I, T>> =
        database.query("SELECT $columns FROM $table ${clause.sql}", *clause.parameters.toTypedArray()) { model.read(it) }

    private fun whereOf(selection: Selection<T>): Clause {
        val asked = selection.where.map { (property, value) -> model.columnOf(property) to value }
        val conditions = asked.map { (column, value) -> dialect.quote(column) + if (value == JsonNull) " IS NULL" else " = ?" }
        val values = asked.filter { (_, value) -> value != JsonNull }.map { (column, value) -> model.write(column, value, dialect) }
        return Clause(if (conditions.isEmpty()) "" else "WHERE ${conditions.joinToString(" AND ")}", values)
    }

    private fun idOf(id: I): Any? = model.write("id", model.idOf(id), dialect)

    private fun valuesOf(fields: Fields): Array<Any?> = fields.map { (column, value) -> model.write(column, value, dialect) }.toTypedArray()
}

/** Whether a value is the `id` of a row that its table has yet to number. */
internal fun isNumbered(
    column: String,
    value: JsonElement,
): Boolean = column == "id" && value.toString() == "0"
