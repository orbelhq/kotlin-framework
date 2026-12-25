package com.orbelhq.orbel.database

import com.orbelhq.orbel.testing.emptyFile
import com.orbelhq.orbel.testing.onEach
import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.TestFactory
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class MigrationsTest {
    private val folder: Path = Files.createTempDirectory("orbel").resolve("migrations")

    @TestFactory
    fun `applies each migration once, in the order of their names`() =
        onEach { database ->
            val folder = Files.createTempDirectory("orbel")
            val migrations = Migrations(database.config, folder)
            migrations.write(
                "create_posts",
                "CREATE TABLE posts (id INTEGER);\nINSERT INTO posts VALUES (1);\nINSERT INTO posts VALUES (2);\n",
            )
            migrations.write("empty_posts", "DELETE FROM posts;\n")
            val names = listOf("0001_create_posts.sql", "0002_empty_posts.sql")
            assertEquals(listOf(null, null), migrations.list().map { it.appliedAt })
            val applied = coroutineScope { List(4) { async(Dispatchers.Default) { migrations.apply() } }.awaitAll() }
            // Two processes may share the work: each file is applied by one of them.
            assertEquals(names, applied.flatten().sorted())
            assertEquals(names, migrations.list().filter { it.appliedAt != null }.map { it.name })
        }

    @Test
    fun `leaves a migration that another process applied while it waited`() =
        waiting {
            val config = emptyFile()
            val migrations = Migrations(config, folder)
            migrations.write("create_posts", "CREATE TABLE posts (id INTEGER);\n")
            migrations.list()
            Database(config).use { other ->
                val late =
                    other.transaction {
                        other.execute("INSERT INTO migrations (name, applied_at) VALUES ('0001_create_posts.sql', 'now')")
                        async(Dispatchers.Default) { migrations.apply() }.also { delay(1.seconds) }
                    }
                assertEquals(emptyList(), late.await())
            }
        }

    @TestFactory
    fun `names the migration that fails, and applies nothing of it`() =
        onEach { database ->
            val migrations = Migrations(database.config, Files.createTempDirectory("orbel"))
            migrations.write("broken", "CREATE TABLE posts (id INTEGER);\nCREATE NOTHING;\n")
            val message = assertFailsWith<FailedMigration> { migrations.apply() }.message.orEmpty()
            assertContains(message, "0001_broken.sql: ")
            assertContains(message, database.dialect.failureNote)
            assertEquals(listOf(null), migrations.list().map { it.appliedAt })
        }

    @TestFactory
    fun `gives up a table that a long transaction holds, instead of holding back its readers`() =
        onEach { database ->
            // SQLite waits for its file, whatever the table.
            if (database.dialect.migrationLock == null) return@onEach
            database.execute("CREATE TABLE posts (id INTEGER)")
            for ((column, start) in mapOf("day" to "", "hour" to "-- orbel:no-transaction\n")) {
                val migrations = Migrations(database.config, Files.createTempDirectory("orbel"))
                migrations.write("add_$column").writeText("${start}ALTER TABLE posts ADD COLUMN $column INTEGER;\n")
                database.transaction {
                    database.query("SELECT id FROM posts") {}
                    assertFailsWith<FailedMigration> { withTimeout(10.seconds) { migrations.apply() } }
                }
                assertEquals(listOf("0001_add_$column.sql"), migrations.apply())
            }
        }

    @TestFactory
    fun `waits as long as it needs for an index that is built outside a transaction`() =
        onEach { database ->
            // The index of MySQL holds back the queries of its table while it waits, and nothing runs alone in SQLite.
            if (database.dialect != Postgres) return@onEach
            database.execute("CREATE TABLE posts (id INTEGER)")
            val migrations = Migrations(database.config, Files.createTempDirectory("orbel"))
            migrations.write("index_posts").writeText("-- orbel:no-transaction\nCREATE INDEX CONCURRENTLY posts_by_id ON posts (id);\n")
            val applied =
                database.transaction {
                    database.execute("INSERT INTO posts (id) VALUES (1)")
                    List(3) { async(Dispatchers.Default) { migrations.apply() } }.also { delay(3.seconds) }
                }
            assertEquals(listOf("0001_index_posts.sql"), withTimeout(20.seconds) { applied.awaitAll() }.flatten())
        }

    @Test
    fun `gives a day to the statements of PostgreSQL that hold back no query of their table`() {
        val passing =
            listOf(
                "-- orbel:no-transaction\n-- it's slow; /* wait\nCREATE UNIQUE INDEX CONCURRENTLY posts_by_id ON posts (id); -- done;\n",
                "/* very;\nslow */ reindex table\nconcurrently posts",
                "REINDEX (VERBOSE, CONCURRENTLY) TABLE posts",
                "DROP INDEX CONCURRENTLY posts_by_id",
            )
        assertEquals(passing, passing.filter(Postgres::letsPass))
        assertEquals(listOf(86_400L, 2L), listOf(Postgres, Mysql).map { it.waitOf(passing.first()) })
    }

    @Test
    fun `gives a short wait to the other statements, whatever their comments and their texts say`() {
        val blocking =
            listOf(
                "CREATE INDEX posts_by_id ON posts (id); -- concurrently",
                "/* a /* b */ concurrently */ ALTER TABLE posts ADD COLUMN day INTEGER",
                "/* /* */ create index concurrently x on posts (id) */ ALTER TABLE posts ADD COLUMN day INTEGER",
                "CREATE INDEX concurrently\u00e9 ON posts (id)",
                "ALTER TABLE posts ADD COLUMN day TEXT DEFAULT 'concurrently'",
                "ALTER TABLE posts ADD COLUMN \"create index concurrently\" INTEGER",
                "REINDEX (CONCURRENTLY FALSE) TABLE posts",
                "CREATE INDEX CONCURRENTLY posts_by_id ON posts (id); ALTER TABLE posts ADD COLUMN day INTEGER;",
                "ALTER TABLE posts ADD COLUMN day INTEGER; DROP INDEX CONCURRENTLY posts_by_id;",
            )
        assertEquals(emptyList(), blocking.filter(Postgres::letsPass))
    }

    @TestFactory
    fun `says what to do when a migration outside a transaction fails`() =
        onEach { database ->
            val migrations = Migrations(database.config, Files.createTempDirectory("orbel"))
            migrations.write("broken").writeText("-- orbel:no-transaction\nCREATE NOTHING;\n")
            val message = assertFailsWith<FailedMigration> { migrations.apply() }.message.orEmpty()
            assertEquals(database.dialect != Sqlite, "It ran outside a transaction" in message)
            assertEquals(listOf(null), migrations.list().map { it.appliedAt })
        }

    @Test
    fun `holds a lock for the time of the migrations`() =
        waiting {
            Database(emptyFile()).use { database ->
                val lock = MigrationLock("SELECT 1 AS taken", "SELECT nothing", boundWait = { "PRAGMA user_version = $it" })
                val ran = CompletableDeferred<Unit>()
                assertFailsWith<SQLException> { lock.hold(database) { ran.complete(Unit) } }
                assertTrue(ran.isCompleted)

                suspend fun version() = database.query("PRAGMA user_version") { it.long("user_version") }.single()
                assertEquals(listOf(9L, 2L), listOf(lock.within(9L, database) { version() }, version()))
                val connection = DriverManager.getConnection("jdbc:sqlite::memory:")
                connection.use { it.createStatement().use { statement -> Postgres.run(statement, "SELECT 1") } }
            }
        }

    @Test
    fun `numbers the next migration, and finds one by its name`() {
        val migrations = Migrations(emptyFile(), folder)
        assertNull(migrations.find("create_posts"))
        assertEquals("0001_create_posts.sql", migrations.write("create_posts").name)
        folder.resolve("0009_other.sql").writeText("")
        folder.resolve("notes.sql").writeText("")
        val next = migrations.write("create_users", "SELECT 1;\n")
        assertEquals("0010_create_users.sql", next.name)
        assertEquals("-- create_users: applied once by orbel migrate, in a transaction.\nSELECT 1;\n", next.readText())
        assertEquals(next, migrations.find("create_users"))
        assertFailsWith<IllegalArgumentException> { migrations.write("CreateUsers") }
    }
}
