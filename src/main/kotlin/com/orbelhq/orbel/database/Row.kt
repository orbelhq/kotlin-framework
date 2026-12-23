package com.orbelhq.orbel.database

import com.orbelhq.orbel.codec.instantOf
import java.sql.ResultSet
import kotlin.time.Instant

/** What a query found in a line, by the name of its column: `it.long("total")`. */
public class Row internal constructor(
    private val values: Map<String, String?>,
) {
    public val columns: Set<String> get() = values.keys

    /** The text of a column, `null` when it holds nothing. */
    public fun textOrNull(column: String): String? {
        require(column in values) { "The query has no column $column: it has ${columns.joinToString()}." }
        return values[column]
    }

    public fun text(column: String): String = requireNotNull(textOrNull(column)) { "The column $column holds nothing." }

    public fun long(column: String): Long = text(column).toLong()

    public fun double(column: String): Double = text(column).toDouble()

    /** A boolean, that a database without this type writes 0 or 1. */
    public fun boolean(column: String): Boolean = booleanOf(text(column))

    public fun instant(column: String): Instant = instantOf(text(column))
}

/** `1`, and the `t` of PostgreSQL. */
public fun booleanOf(text: String): Boolean = text == "1" || text == "t" || text == "true"

internal fun rowsOf(results: ResultSet): List<Row> {
    val columns = (1..results.metaData.columnCount).map(results.metaData::getColumnLabel)
    return buildList {
        while (results.next()) add(Row(columns.withIndex().associate { (index, name) -> name to results.getString(index + 1) }))
    }
}
