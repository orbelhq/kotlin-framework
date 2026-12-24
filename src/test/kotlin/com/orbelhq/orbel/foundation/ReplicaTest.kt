package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.config.DatabaseConfig
import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.database.Sqlite
import com.orbelhq.orbel.routing.Call
import com.orbelhq.orbel.routing.routes
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.TestClient
import com.orbelhq.orbel.testing.emptyFile
import com.orbelhq.orbel.testing.onEach
import com.orbelhq.orbel.testing.waiting
import kotlinx.serialization.Serializable
import org.junit.jupiter.api.TestFactory
import java.nio.file.Files
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@Serializable
private data class Report(
    val id: Long,
    val pages: Int,
)

private const val CREATED = "INSERT INTO reports (id, pages) VALUES (2, 9) RETURNING id"

private suspend fun createReports(database: Database) {
    database.execute("CREATE TABLE reports (id BIGINT PRIMARY KEY, pages INTEGER NOT NULL)")
    database.execute("INSERT INTO reports (id, pages) VALUES (1, 9)")
}

private suspend fun Replica.count(): Int = database.query("SELECT id FROM reports") { it.long("id") }.size

/** Every way to write that a replica has. */
private fun writesOf(replica: Replica): List<suspend () -> Unit> {
    val table = replica.table<Report, Long>("reports")
    return listOf(
        { table.create(Report(0, 3)) },
        { table.update(1) { it.copy(pages = 3) } },
        { table.delete(1) },
        { replica.database.execute("DELETE FROM reports") },
        { replica.database.insert("INSERT INTO reports (pages) VALUES (3)") },
        { replica.database.transaction {} },
    )
}

private fun appOf(database: DatabaseConfig) =
    OrbelApp(Config(database = database, logger = Journal(), cachePath = "${Files.createTempDirectory("orbel")}"))

/** An API whose only route reads the replica. */
private fun apiOf(database: DatabaseConfig): OrbelApi {
    val app = appOf(database)
    app.version(1, routes { get("/reports") { handle { _: Call -> app.replica.count() } } })
    return app.build()
}

class ReplicaTest {
    @TestFactory
    fun `reads the database without the setting, and in its transactions`() =
        onEach { database ->
            createReports(database)
            val app = appOf(database.config)
            assertEquals(Report(1, 9), app.replica.table<Report, Long>("reports").find(1))
            app.database.transaction {
                app.database.execute("INSERT INTO reports (id, pages) VALUES (2, 9)")
                assertEquals(2, app.replica.count())
                assertTrue(app.replica.database.isInTransaction())
            }
            app.build().close()
        }

    @TestFactory
    fun `refuses to write`() =
        onEach { database ->
            createReports(database)
            val app = appOf(database.config)
            writesOf(app.replica).forEach { write ->
                assertFailsWith<IllegalStateException> { write() }
                app.database.transaction { assertFailsWith<IllegalStateException> { write() } }
            }
            assertEquals(1, app.replica.count())
            app.build().close()
        }

    @TestFactory
    fun `opens connections that only read to a replica`() =
        onEach { database ->
            // SQLite has no replica.
            if (database.dialect != Sqlite) {
                createReports(database)
                val app = appOf(database.config.copy(readUrl = database.config.url))
                assertEquals(1, app.replica.count())
                assertFailsWith<SQLException> { app.replica.database.query(CREATED) { it.long("id") } }
                app.database.transaction {
                    app.database.execute("INSERT INTO reports (id, pages) VALUES (3, 9)")
                    assertEquals(2, app.replica.count())
                }
                app.build().close()
            }
        }

    @Test
    fun `answers a 503 on the routes that read a replica that is down`() =
        waiting {
            val api = apiOf(DatabaseConfig("postgres://localhost:1/shop", readUrl = "postgresql://localhost:1/shop"))
            assertEquals(503, TestClient(api).get("/v1/reports").status)
            api.close()
        }

    @TestFactory
    fun `stays ready while its replica alone is down`() =
        onEach { database ->
            if (database.dialect != Sqlite) {
                val nowhere = database.config.url.replace(Regex(":\\d+/"), ":1/")
                val api = apiOf(database.config.copy(readUrl = nowhere))
                val statuses = listOf("/v1/reports", "/ready").map { TestClient(api).get(it).status }
                assertEquals(listOf(503, 200), statuses)
                api.close()
            }
        }

    @Test
    fun `refuses at the start an address that is no replica, without its password`() {
        val kind = "DATABASE_READ_URL names a replica of DATABASE_URL, on a server of the same kind: SQLite has none."
        val nowhere = "DATABASE_READ_URL names no server."

        fun mistakesOf(
            url: String,
            readUrl: String,
        ) = assertFailsWith<WrongApp> { appOf(DatabaseConfig(url, readUrl = readUrl)).also { it.replica }.build() }.mistakes
        assertEquals(listOf(kind), mistakesOf(emptyFile().url, emptyFile().url))
        assertEquals(listOf(kind), mistakesOf("postgres://localhost/shop", "mysql://ada:secret@localhost/shop"))
        assertEquals(listOf(kind), mistakesOf("postgres://localhost/shop", "postgress://localhost/shop"))
        assertEquals(listOf(nowhere), mistakesOf("postgres://localhost/shop", "postgres:secret"))
        assertEquals(listOf(nowhere), mistakesOf("postgres://localhost/shop", "postgres://ada:se cret@localhost/shop"))
    }

    @Test
    fun `gathers what is wrong in its tables`() {
        val app = appOf(emptyFile())
        app.replica.table<String, Long>("words")
        assertFailsWith<WrongApp> { app.build() }
    }
}
