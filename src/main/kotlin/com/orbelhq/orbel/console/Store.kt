package com.orbelhq.orbel.console

import com.orbelhq.orbel.database.Dialect
import com.orbelhq.orbel.database.Migration
import com.orbelhq.orbel.database.Migrations
import com.orbelhq.orbel.idempotency.keysTable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Path

private const val KEYS_MIGRATION = "create_idempotency_keys"

/** The commands of what the API stores. */
internal val storeCommands: List<Command> =
    listOf(
        Command("migrate", "Apply the migrations of database/migrations that wait", ::migrate),
        Command("migrate status", "List the migrations, with when each was applied", ::status),
        Command("make migration <name>", "Create the next migration of database/migrations: make migration create_posts", ::makeMigration),
        Command("make migration idempotency", "Create the migration of the table of the idempotent routes", ::makeKeys),
        Command("db seed", "Fill the tables with the seeds of app.seeds(...)", ::seed),
        Command("cache clear", "Remove every entry of the cache, the sessions included (CACHE_PATH)", ::clear),
        Command("cache prune", "Delete the expired entries of the cache and idempotency keys, for cron", ::prune),
    )

private fun migrationsOf(call: Call) = Migrations(call.workspace.config.database, call.workspace.migrations)

private suspend fun migrate(call: Call): Output {
    val applied = migrationsOf(call).apply()
    val text = if (applied.isEmpty()) "Nothing to migrate." else applied.joinToString("\n") { "Applied: $it" }
    return Output(text, "applied" to jsonOf(applied.map(::JsonPrimitive)))
}

private suspend fun status(call: Call): Output {
    val migrations = migrationsOf(call).list()
    val rows = listOf(listOf("MIGRATION", "APPLIED AT")) + migrations.map { listOf(it.name, it.appliedAt ?: "pending") }
    return Output(tableOf(rows), "migrations" to jsonOf(migrations.map(::jsonOf)))
}

private fun jsonOf(migration: Migration): JsonElement =
    JsonObject(mapOf("name" to JsonPrimitive(migration.name), "applied_at" to JsonPrimitive(migration.appliedAt)))

private fun makeMigration(call: Call): Output {
    val name = call.words.singleOrNull() ?: throw WrongUsage("Name one migration: make migration create_posts.")
    return Written(listOf(pathOf(call, migrationsOf(call).write(name)))).output()
}

/** Once: a second migration would create the same table, and fail. */
private fun makeKeys(call: Call): Output {
    val migrations = migrationsOf(call)
    val present = migrations.find(KEYS_MIGRATION)
    check(present == null) { "${present?.let { pathOf(call, it) }} exists already: nothing was written." }
    val file = migrations.write(KEYS_MIGRATION, keysTable(Dialect.of(call.workspace.config.database.url)))
    return Written(listOf(pathOf(call, file)), next = MIGRATE_NEXT).output()
}

private fun pathOf(
    call: Call,
    file: Path,
): String =
    call.workspace.root
        .relativize(file)
        .joinToString("/")

private suspend fun seed(call: Call): Output {
    val app = call.workspace.app()
    val counts = app.database.use { app.seed() }
    val text = counts.entries.joinToString("\n") { (name, count) -> "Seeded $name: $count rows" }
    val none = "Nothing to seed: add a seed with app.seeds(...) in bootstrap/Routes.kt."
    return Output(text.ifEmpty { none }, "seeded" to JsonObject(counts.mapValues { JsonPrimitive(it.value) }))
}

private suspend fun clear(call: Call): Output {
    call.workspace
        .app()
        .cache
        .clear()
    return Output("Cache cleared.", "cleared" to JsonPrimitive(true))
}

private suspend fun prune(call: Call): Output {
    call.workspace.onApi { it.prune() }
    return Output("Expired entries deleted.", "pruned" to JsonPrimitive(true))
}
