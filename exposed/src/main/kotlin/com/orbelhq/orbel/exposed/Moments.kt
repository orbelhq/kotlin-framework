package com.orbelhq.orbel.exposed

import com.orbelhq.orbel.codec.instantOf
import com.orbelhq.orbel.codec.toMilliseconds
import com.orbelhq.orbel.database.Dialect
import com.orbelhq.orbel.database.Mysql
import com.orbelhq.orbel.database.Postgres
import com.orbelhq.orbel.database.Sqlite
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.ColumnType
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.statements.api.RowApi
import org.jetbrains.exposed.v1.core.vendors.DatabaseDialect
import org.jetbrains.exposed.v1.core.vendors.MysqlDialect
import org.jetbrains.exposed.v1.core.vendors.PostgreSQLDialect
import org.jetbrains.exposed.v1.core.vendors.currentDialect
import kotlin.time.Instant

/**
 * A moment as the migrations of Orbel store it, to the millisecond and in UTC: `val createdAt = moment("created_at")`. The
 * `timestamp` of Exposed writes the hour of the machine in SQLite.
 */
public fun Table.moment(name: String): Column<Instant> = registerColumn(name, MomentColumnType())

private class MomentColumnType : ColumnType<Instant>() {
    override fun sqlType(): String = dialectOf(currentDialect).timeType()

    /** As a text, which has the same form in every driver. */
    override fun readObject(
        rs: RowApi,
        index: Int,
    ): Any? = rs.getString(index)

    override fun valueFromDB(value: Any): Instant = value as? Instant ?: instantOf(value.toString())

    override fun notNullValueToDB(value: Instant): Any = dialectOf(currentDialect).time(value.toMilliseconds())

    override fun nonNullValueToString(value: Instant): String = "'${notNullValueToDB(value)}'"
}

/** The database of Orbel that a dialect of Exposed speaks to. */
internal fun dialectOf(theirs: DatabaseDialect): Dialect =
    when (theirs) {
        is MysqlDialect -> Mysql
        is PostgreSQLDialect -> Postgres
        else -> Sqlite
    }
