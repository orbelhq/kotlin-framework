package com.orbelhq.orbel.database

import com.orbelhq.orbel.config.DatabaseConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.sql.SQLException
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

/** A migration of the project, and when it was applied, in UTC. */
public data class Migration(
    val name: String,
    /** `null` while it waits. */
    val appliedAt: String?,
)

/** A migration that the database refused. */
public class FailedMigration(
    message: String,
    cause: Throwable,
) : Exception(message, cause)

private val writtenName = Regex("""[a-z][a-z\d]*(_[a-z\d]+)*""")

private const val DIGITS = 4

private const val LEFT_ALONE = " It ran outside a transaction: undo what it left before you migrate again."

/** In seconds, as every query of a table waits behind the migration that waits for it. */
private const val SHORT_WAIT = 2L

/** A day, in seconds. */
private const val LONG_WAIT = 86_400L

/** How long a process waits before it asks again whether another one still migrates. */
private val pause = 200.milliseconds

/** The migrations of a project, one `.sql` file each, in `database/migrations`. */
public class Migrations(
    private val config: DatabaseConfig,
    private val folder: Path = Path.of("database/migrations"),
) {
    /** Every migration, in the order of their names, with when each was applied. */
    public suspend fun list(): List<Migration> = Database(config).use { read(it) }

    /**
     * Applies the migrations that wait, each in a transaction, and gives their names. Of two processes at once, the
     * second waits for the first. A migration that cannot have its table at once fails, and leaves the API running. One whose
     * first line is `-- orbel:no-transaction` holds one statement, and runs outside a transaction: an index `CONCURRENTLY` of
     * PostgreSQL then has a day to wait for the transactions that began before it. SQLite ignores that line: its transaction is its lock.
     */
    public suspend fun apply(): List<String> =
        Database(config.copy(maxConnections = 1), forScripts = true).use { database ->
            database.pinned { database.dialect.migrationLock.hold(database) { applyWaiting(database) } }
        }

    /** The file of the migration that has this name, whatever its number. */
    public fun find(name: String): Path? = files().find { it.name.substringAfter('_') == "$name.sql" }

    /** Writes the next migration, with its statements when they are known: `0002_create_posts.sql` for `create_posts`. */
    public fun write(
        name: String,
        script: String = "",
    ): Path {
        require(writtenName.matches(name)) { "\"$name\" is no name of a migration: write it as create_posts." }
        val last = files().mapNotNull { it.name.substringBefore('_').toIntOrNull() }.maxOrNull() ?: 0
        val file = folder.resolve("${"${last + 1}".padStart(DIGITS, '0')}_$name.sql")
        Files.createDirectories(folder)
        file.writeText(
            "-- $name: applied once by orbel migrate, in a transaction.\n$script",
            options = arrayOf(StandardOpenOption.CREATE_NEW),
        )
        return file
    }

    private fun files(): List<Path> = if (folder.exists()) folder.listDirectoryEntries("*.sql").sortedBy { it.name } else emptyList()

    private suspend fun read(database: Database): List<Migration> {
        database.execute("CREATE TABLE IF NOT EXISTS migrations (name VARCHAR(255) PRIMARY KEY, applied_at VARCHAR(32) NOT NULL)")
        val applied = database.query("SELECT name, applied_at FROM migrations") { it.text("name") to it.text("applied_at") }.toMap()
        return files().map { Migration(it.name, applied[it.name]) }
    }

    private suspend fun applyWaiting(database: Database): List<String> {
        val waiting = read(database).filter { it.appliedAt == null }.map { it.name }
        return waiting.filter { applyFile(database, it) }
    }

    private suspend fun applyFile(
        database: Database,
        name: String,
    ): Boolean {
        val script = folder.resolve(name).readText()
        val lock = database.dialect.migrationLock.takeIf { script.lineSequence().first() == "-- orbel:no-transaction" }
        val work: suspend () -> Boolean = { applyOnce(database, name, script) }
        try {
            return if (lock == null) database.transaction(work) else lock.within(database.dialect.waitOf(script), database, work)
        } catch (error: CancellationException) {
            throw error
        } catch (error: SQLException) {
            throw FailedMigration("$name: ${error.message}${if (lock == null) database.dialect.failureNote else LEFT_ALONE}", error)
        }
    }

    /**
     * In a transaction, both or neither: the script, and the row that says it was applied. The first write makes SQLite hold
     * the file: a process that waited for it finds the migration applied, and leaves it.
     */
    private suspend fun applyOnce(
        database: Database,
        name: String,
        script: String,
    ): Boolean {
        val isApplied = database.execute("UPDATE migrations SET name = name WHERE name = ?", name) > 0
        if (isApplied) return false
        database.script(script)
        database.execute("INSERT INTO migrations (name, applied_at) VALUES (?, ?)", name, Clock.System.now().toString())
        return true
    }
}

/** Runs the work of one process at a time. */
internal suspend fun <R> MigrationLock?.hold(
    database: Database,
    work: suspend () -> R,
): R {
    if (this == null) return work()
    while (!database.query(take) { it.boolean("taken") }.single()) delay(pause)
    try {
        database.execute(boundWait(SHORT_WAIT))
        return work()
    } finally {
        withContext(NonCancellable) { database.query(release) {} }
    }
}

/** How long a migration outside a transaction waits for its table, in seconds. */
internal fun Dialect.waitOf(migration: String): Long = if (letsPass(migration)) LONG_WAIT else SHORT_WAIT

/** Runs a work whose waits have a bound of their own, in seconds. Nothing follows one that fails. */
internal suspend fun <R> MigrationLock.within(
    wait: Long,
    database: Database,
    work: suspend () -> R,
): R {
    database.execute(boundWait(wait))
    return work().also { database.execute(boundWait(SHORT_WAIT)) }
}
