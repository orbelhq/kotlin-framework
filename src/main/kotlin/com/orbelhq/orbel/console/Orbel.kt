package com.orbelhq.orbel.console

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.config.loadConfig
import com.orbelhq.orbel.config.readEnvFile
import com.orbelhq.orbel.foundation.OrbelApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.file.Path

/**
 * Runs the command that a project was started with, and gives its exit code: 0, 1 for a failure, and 2 for a line that
 * is not written well. Without a word it serves the API.
 *
 * ```kotlin
 * suspend fun main(arguments: Array<String>): Unit = exitProcess(orbel(arguments, ::api))
 * ```
 */
public suspend fun orbel(
    arguments: Array<String>,
    declare: (Config) -> OrbelApp,
): Int {
    val root = Path.of("").toAbsolutePath()
    val workspace = Workspace(root, { loadConfig(readEnvFile(root.resolve(".env")) + System.getenv()) }, declare)
    val console = Console(workspace, commands, Terminal(::println, System.err::println))
    // A `suspend fun main` has no thread of its own: it would go on, and exit, in the hook that waits for the exit.
    return withContext(Dispatchers.Default) { console.run(arguments.toList()) }
}

/** Where a command writes. */
internal class Terminal(
    val print: (String) -> Unit,
    val printError: (String) -> Unit,
)

private val list = Command("list", "List the commands") { listed() }

internal val commands: List<Command> =
    (listOf(list, serve, renamePackage) + inspectCommands + storeCommands + makeCommands).sortedBy { it.name }

private fun listed(): Output {
    val described =
        commands.map {
            buildJsonObject {
                put("name", it.name)
                put("description", it.description)
            }
        }
    val rows = listOf(listOf("Orbel $orbelVersion", "")) + commands.map { listOf("  ${it.name}", it.description) }
    return Output(tableOf(rows), "version" to JsonPrimitive(orbelVersion), "commands" to jsonOf(described))
}

/** Finds the command of a line, runs it, and writes what it gives. */
internal class Console(
    private val workspace: Workspace,
    private val commands: List<Command>,
    private val terminal: Terminal,
) {
    suspend fun run(line: List<String>): Int {
        val isJson = "--json" in line
        return try {
            val output = runCommand(line - "--json")
            terminal.print(if (isJson) "${output.value}" else output.text)
            output.code
        } catch (error: CancellationException) {
            throw error
        } catch (error: WrongUsage) {
            write(error, isJson)
            2
        } catch (error: Exception) {
            write(error, isJson)
            1
        }
    }

    private suspend fun runCommand(line: List<String>): Output {
        val words = line.ifEmpty { listOf(serve.name) }
        val command = commands.filter { "${words.joinToString(" ")} ".startsWith("${it.name} ") }.maxByOrNull { it.name.length }
        if (command == null) throw WrongUsage("Unknown command \"${words.joinToString(" ")}\": run orbel list.")
        return command.run(Call(workspace, words.drop(command.name.split(' ').size)))
    }

    private fun write(
        error: Exception,
        isJson: Boolean,
    ) {
        val message = error.message ?: error.toString()
        terminal.printError(if (isJson) "${buildJsonObject { put("error", message) }}" else message)
    }
}
