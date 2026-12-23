package com.orbelhq.orbel.console

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.foundation.OrbelApi
import com.orbelhq.orbel.foundation.OrbelApp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Path

/** What a command gives back: its value with `--json`, and its text otherwise. */
internal class Output(
    val value: JsonElement,
    val text: String,
    /** The exit code: a check that failed has a result too. */
    val code: Int = 0,
) {
    constructor(text: String, vararg value: Pair<String, JsonElement>) : this(JsonObject(mapOf(*value)), text)
}

/** The project that a command runs in. */
internal class Workspace(
    val root: Path,
    private val load: () -> Config,
    private val declare: (Config) -> OrbelApp,
) {
    /** The settings of the environment, over those of `.env`. */
    val config: Config by lazy { load() }

    val migrations: Path = root.resolve("database/migrations")

    fun app(): OrbelApp = declare(config)

    /** Runs a command on the API, and closes it after. */
    suspend fun <R> onApi(work: suspend (OrbelApi) -> R): R {
        val api = app().build()
        try {
            return work(api)
        } finally {
            api.close()
        }
    }
}

/** One call of a command. */
internal class Call(
    val workspace: Workspace,
    /** What follows the name of the command. */
    val words: List<String>,
)

/** A command of `orbel`. */
internal class Command(
    /** Its name, then what follows it: `make resource <Model> <field:type>...`. */
    usage: String,
    val description: String,
    private val work: suspend (Call) -> Output,
) {
    val name: String = usage.substringBefore(" <")

    private val takesWords = '<' in usage

    /** Runs the command, unless the line has a word that it would ignore: `migrate statsu` must not migrate. */
    suspend fun run(call: Call): Output {
        if (!takesWords && call.words.isNotEmpty()) throw WrongUsage("orbel $name takes nothing more, not \"${call.words.first()}\".")
        return work(call)
    }
}

/** A command line that says too little, or something that the command does not read: the exit code is 2. */
internal class WrongUsage(
    message: String,
) : Exception(message)

/** The code that a command wrote, and what to do next. */
internal class Written(
    private val created: List<String>,
    private val updated: List<String> = emptyList(),
    private val next: String = "",
) {
    fun output(): Output {
        val lines = created.map { "Created: $it" } + updated.map { "Updated: $it" } + next
        val files = jsonOf((created + updated).map(::JsonPrimitive))
        return Output(lines.filter(String::isNotEmpty).joinToString("\n"), "files" to files, "next" to JsonPrimitive(next))
    }
}

/** What follows a command that writes the migration of a table. */
internal const val MIGRATE_NEXT = "Create its table: ./orbel migrate"

internal fun jsonOf(values: List<JsonElement>): JsonElement = JsonArray(values)

/** Rows in aligned columns. */
internal fun tableOf(rows: List<List<String>>): String {
    val widths = rows.first().indices.map { column -> rows.maxOf { it[column].length } }
    return rows.joinToString("\n") { row -> row.zip(widths) { cell, width -> cell.padEnd(width) }.joinToString("  ").trimEnd() }
}
