package com.orbelhq.orbel.database

import com.orbelhq.orbel.config.DatabaseConfig
import java.sql.SQLException
import java.sql.SQLTimeoutException
import kotlin.time.Instant

/** A duplicate entry, a row that others point to, a row that points to none. */
private val conflicts = setOf(1062, 1451, 1452)

/**
 * Too many connections, a wait for a lock that is too long, a deadlock, a query that was stopped, a row that changed since the
 * transaction of MariaDB read it.
 */
private val busy = setOf(1020, 1040, 1205, 1213, 1317)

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

    /** The lock is of the whole server: its name holds the one of the database. */
    override val migrationLock: MigrationLock =
        MigrationLock(
            take = "SELECT GET_LOCK(LEFT(CONCAT('orbel.', DATABASE()), 64), 0) AS taken",
            release = "SELECT RELEASE_LOCK(LEFT(CONCAT('orbel.', DATABASE()), 64))",
            boundWait = { "SET SESSION lock_wait_timeout = $it" },
        )

    /** One statement at a time: a query that a client changed by mistake never runs a second one. */
    override fun source(
        config: DatabaseConfig,
        scripts: Boolean,
    ): Source {
        val times = mapOf("connectionTimeZone" to "UTC", "forceConnectionTimeZoneToSession" to "true")
        // A library that uses the connection asks the driver for its keywords, which it would read in a table that MariaDB has not.
        val keywords = mapOf("useInformationSchema" to "false")
        // Connector/J prefers these settings to the ones of the address, which may name the sockets of a cloud.
        val sockets = if (config.url.contains("socketFactory=", ignoreCase = true)) emptyMap() else mapOf("socketFactory" to MYSQL_SOCKETS)
        val silence = if (scripts) emptyMap() else mapOf("socketTimeout" to "${config.silence.inWholeMilliseconds}")
        return serverSource(config.url, "mysql", times + keywords + silence + sockets + ("allowMultiQueries" to "$scripts"))
    }

    override fun quote(name: String): String = "`${name.replace("`", "``")}`"

    override fun idType(): String = "BIGINT AUTO_INCREMENT PRIMARY KEY"

    override fun timeType(): String = "DATETIME(3)"

    override fun longTextType(): String = "MEDIUMTEXT"

    /** A `DATETIME` has no zone: it holds UTC. */
    override fun time(moment: Instant): String = moment.toString().replace('T', ' ').removeSuffix("Z")

    override fun upsert(changed: List<String>): String {
        require(changed.isNotEmpty()) { NOTHING_TO_CHANGE }
        return "ON DUPLICATE KEY UPDATE ${changed.joinToString { "${quote(it)} = VALUES(${quote(it)})" }}"
    }

    /** MySQL has no `DO NOTHING`: the id that stays the same changes nothing. */
    override val keepsExisting: String = "ON DUPLICATE KEY UPDATE id = id"

    override fun increment(
        table: String,
        column: String,
    ): String = "ON DUPLICATE KEY UPDATE ${quote(column)} = ${quote(table)}.${quote(column)} + 1"

    override fun isConflict(error: SQLException): Boolean = error.errorCode in conflicts

    override fun isBusy(error: SQLException): Boolean = error.errorCode in busy || error is SQLTimeoutException || isUnreachable(error)

    /** The error 1290 names the option of the server that refuses: `--read-only`, or one that has nothing to do with it. */
    override fun isReadOnly(error: SQLException): Boolean =
        error.errorCode == 1836 || (error.errorCode == 1290 && "read-only" in error.message.orEmpty())

    override val readOnlyCheck: String = "SELECT @@global.read_only | @@global.innodb_read_only AS only_reads"

    override fun isLost(error: SQLException): Boolean = error.errorCode in lost || isBroken(error)
}
