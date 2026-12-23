package com.orbelhq.orbel.database

import java.sql.SQLException
import kotlin.time.Instant

/** A duplicate entry, a row that others point to, a row that points to none. */
private val conflicts = setOf(1062, 1451, 1452)

/** Too many connections, a wait for a lock that is too long, a deadlock. */
private val busy = setOf(1040, 1205, 1213)

/** The server stops, or a person ends the connection. */
private val lost = setOf(1053, 1927, 3169)

/** MySQL and MariaDB: `mysql://user:password@localhost:3306/shop`. */
public data object Mysql : Dialect {
    override val name: String = "mysql"
    override val schemes: Set<String> = setOf("mysql")
    override val driver: String = "com.mysql:mysql-connector-j"

    /** MySQL keeps each CREATE, ALTER and DROP when its transaction fails. */
    override val failureNote: String =
        " The CREATE, ALTER and DROP before this statement are applied: undo them before you migrate again."

    /**
     * The lock is of the whole server: its name holds the one of the database. It waits for a year at most, as MariaDB
     * refuses the -1 of MySQL, which waits without end.
     */
    override val migrationLock: MigrationLock =
        MigrationLock(
            take = "SELECT GET_LOCK(LEFT(CONCAT('orbel.', DATABASE()), 64), 31536000)",
            release = "SELECT RELEASE_LOCK(LEFT(CONCAT('orbel.', DATABASE()), 64))",
        )

    /** One statement at a time: a query that a client changed by mistake never runs a second one. */
    override fun source(
        url: String,
        scripts: Boolean,
    ): Source {
        val times = mapOf("connectionTimeZone" to "UTC", "forceConnectionTimeZoneToSession" to "true")
        return serverSource(url, "mysql", times + ("allowMultiQueries" to "$scripts"))
    }

    override fun quote(name: String): String = "`${name.replace("`", "``")}`"

    override fun idType(): String = "BIGINT AUTO_INCREMENT PRIMARY KEY"

    override fun timeType(): String = "DATETIME(3)"

    override fun longTextType(): String = "MEDIUMTEXT"

    /** A `DATETIME` has no zone: it holds UTC. */
    override fun time(moment: Instant): String = moment.toString().replace('T', ' ').removeSuffix("Z")

    /** MySQL has no `DO NOTHING`: the id that stays the same changes nothing. */
    override fun upsert(changed: List<String>): String {
        val columns = changed.map { "${quote(it)} = VALUES(${quote(it)})" }
        return "ON DUPLICATE KEY UPDATE ${(listOf("id = id") + columns).joinToString()}"
    }

    override fun isConflict(error: SQLException): Boolean = error.errorCode in conflicts

    override fun isBusy(error: SQLException): Boolean = error.errorCode in busy || isUnreachable(error)

    override fun isLost(error: SQLException): Boolean = error.errorCode in lost || isBroken(error)
}
