package com.orbelhq.orbel.database

import com.orbelhq.orbel.config.DatabaseConfig
import java.sql.DriverManager
import java.sql.SQLException
import java.sql.SQLTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class DialectTest {
    @Test
    fun `finds the database of a URL, and never shows its password`() {
        assertEquals(
            listOf(Sqlite, Postgres, Postgres, Mysql),
            listOf("sqlite:a", "postgres://a", "postgresql://a", "mysql://a").map(Dialect::of),
        )
        val error = assertFailsWith<IllegalArgumentException> { Dialect.of("oracle://me:secret@localhost") }
        assertEquals("DATABASE_URL starts with sqlite:, postgres:, postgresql:, mysql:, not with oracle:", error.message)
        assertFailsWith<IllegalArgumentException> { Sqlite.source(DatabaseConfig("sqlite::memory:"), scripts = false) }
    }

    @Test
    fun `gives JDBC the user and the password apart from the address`() {
        val source = Postgres.source(DatabaseConfig("postgres://me:p%40+s:s@localhost:5433/shop?sslmode=require"), scripts = false)
        assertEquals("jdbc:postgresql://localhost:5433/shop?sslmode=require", source.url)
        assertEquals("me" to "p@+s:s", source.settings["user"] to source.settings["password"])
        val open = Mysql.source(DatabaseConfig("mysql://localhost/shop"), scripts = true)
        assertEquals("jdbc:mysql://localhost/shop" to "true", open.url to open.settings["allowMultiQueries"])
        assertFalse("user" in open.settings)
    }

    @Test
    fun `refuses an address that a password breaks, without showing it`() {
        listOf("S3CR%zz", "S3 CR", "S3^CR", "S3CR#x", "S3CR/x", "53/S3", "53?S3", "53#S3").forEach { password ->
            val url = "postgres://shop:$password@localhost/shop"
            val error = assertFailsWith<IllegalArgumentException> { Postgres.source(DatabaseConfig(url), scripts = false) }
            assertFalse("S3" in generateSequence<Throwable>(error) { it.cause }.joinToString())
        }
    }

    @Test
    fun `leaves the sockets that an address names`() {
        fun socketsOf(url: String) = Mysql.source(DatabaseConfig(url), scripts = false).settings["socketFactory"]
        assertEquals(MysqlSockets::class.java.name, socketsOf("mysql://localhost/shop"))
        assertNull(socketsOf("mysql://localhost/shop?SocketFactory=cloud.Sockets"))
        val open = Postgres.source(DatabaseConfig("postgres://localhost/shop?user=me@there"), scripts = false)
        assertEquals("jdbc:postgresql://localhost/shop?user=me@there", open.url)
    }

    @Test
    fun `gives up a server that stopped answering, and lets a migration take its time`() {
        fun silence(
            dialect: Dialect,
            scripts: Boolean = false,
        ) = dialect
            .source(
                DatabaseConfig("${dialect.schemes.first()}://localhost/shop", timeout = 3.seconds),
                scripts,
            ).settings["socketTimeout"]
        assertEquals(listOf("8", "8000"), listOf(silence(Postgres), silence(Mysql)))
        assertEquals(listOf(null, null), listOf(silence(Postgres, scripts = true), silence(Mysql, scripts = true)))
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            val bounds =
                listOf(Postgres, Sqlite).map { dialect ->
                    connection.createStatement().also { dialect.limit(it, 3.seconds) }.queryTimeout
                }
            assertEquals(listOf(3, 0), bounds)
        }
    }

    @Test
    fun `knows the refusal of a server that only reads`() {
        val refusals =
            listOf(
                Postgres to error("25006"),
                Mysql to SQLException("runs with --super-read-only", "HY000", 1290),
                Mysql to error("HY000", 1836),
            )
        assertEquals(List(3) { true }, refusals.map { (dialect, error) -> dialect.isReadOnly(error) })
        assertFalse(Mysql.isReadOnly(SQLException("runs with --secure-file-priv", "HY000", 1290)))
        assertFalse(Sqlite.isReadOnly(error("25006")))
    }

    private fun error(
        state: String?,
        code: Int = 0,
    ) = SQLException("no", state, code)

    @Test
    fun `sorts the errors of each database`() {
        val conflicts = listOf(Postgres to error("23505"), Mysql to error("23000", 1062))
        assertEquals(listOf(true, true), conflicts.map { (dialect, error) -> dialect.isConflict(error) })
        val busy =
            listOf(
                Postgres to error("40P01"),
                Postgres to error("57014"),
                Postgres to error("08001"),
                Mysql to error("40001", 1213),
                Mysql to SQLTimeoutException("no"),
                Sqlite to error(null, 5),
            )
        assertEquals(List(6) { true to false }, busy.map { (dialect, error) -> dialect.isBusy(error) to dialect.isLost(error) })
        val lost = listOf(Postgres to error("57P01"), Mysql to error("08S01"))
        assertEquals(List(2) { false to true }, lost.map { (dialect, error) -> dialect.isBusy(error) to dialect.isLost(error) })
    }

    @Test
    fun `finds an outage behind any error`() {
        val database = Database(DatabaseConfig("postgres://localhost/a"))
        assertEquals(Outage.LOST, database.outageOf(IllegalStateException(error("08006"))))
        assertNull(database.outageOf(IllegalStateException(error(null))))
        database.close()
    }

    @Test
    fun `writes what each database names its own way`() {
        assertEquals("`a``b`" to "\"a\"\"b\"", Mysql.quote("a`b") to Postgres.quote("a\"b"))
        assertEquals("2026-12-31T20:00:00.000Z", Sqlite.time(Instant.parse("2026-12-31T20:00:00Z")))
        assertEquals("2026-12-31T20:00:00.120Z", Sqlite.time(Instant.parse("2026-12-31T20:00:00.12Z")))
        assertEquals("2026-12-31T20:00:00Z", Postgres.time(Instant.parse("2026-12-31T20:00:00Z")))
        assertEquals("2026-12-31 20:00:00", Mysql.time(Instant.parse("2026-12-31T20:00:00Z")))
        assertEquals("ON DUPLICATE KEY UPDATE `a` = VALUES(`a`)", Mysql.upsert(listOf("a")))
        assertEquals("ON DUPLICATE KEY UPDATE id = id", Mysql.keepsExisting)
        listOf(Mysql, Postgres).forEach { assertFailsWith<IllegalArgumentException> { it.upsert(emptyList()) } }
        assertEquals("ON DUPLICATE KEY UPDATE `hits` = `counters`.`hits` + 1", Mysql.increment("counters", "hits"))
        assertEquals(" FOR UPDATE", Postgres.rowLock)
        val types = listOf(Sqlite, Postgres, Mysql).map { listOf(it.idType(), it.timeType(), it.longTextType()).joinToString() }
        assertEquals("INTEGER PRIMARY KEY AUTOINCREMENT, TEXT, TEXT", types.first())
        assertEquals(listOf(true, true, false), listOf(Sqlite, Postgres, Mysql).map { it.failureNote.isEmpty() })
        assertEquals(1, listOf(Sqlite, Postgres, Mysql).count { it.migrationLock == null })
    }
}
