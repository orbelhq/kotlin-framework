package com.orbelhq.orbel.console

import com.orbelhq.orbel.database.Dialect
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Properties
import kotlin.io.path.writeText

/** The version of Orbel, that its build writes. */
internal val orbelVersion: String =
    Properties().apply { Output::class.java.getResourceAsStream("orbel.properties").use(::load) }.getProperty("version")

private val pretty = Json { prettyPrint = true }

/** The commands that describe the project. */
internal val inspectCommands: List<Command> =
    listOf(
        Command("about", "Show the versions and settings of the project", ::about),
        Command("check", "Check the style, the design, the layers and the tests", ::check),
        Command("openapi <file>", "Print the OpenAPI 3.1 document of the routes, or write it: openapi openapi.json", ::openApi),
        Command("routes", "List the routes by version, with their input", ::routes),
    )

private suspend fun about(call: Call): Output {
    val config = call.workspace.config
    val routes = call.workspace.onApi { it.describeRoutes().size }
    val value =
        buildJsonObject {
            put("orbel", orbelVersion)
            put("java", System.getProperty("java.version"))
            put("environment", config.environment)
            put("debug", config.debug)
            put("database", Dialect.of(config.database.url).name)
            put("routes", routes)
        }
    return Output(value, tableOf(value.map { (name, setting) -> listOf(name, setting.jsonPrimitive.content) }))
}

/** Gradle checks the sources: it only runs in the folder of a project, and not from its image. */
private fun check(call: Call): Output {
    val root = call.workspace.root
    val line = listOf("${root.resolve("gradlew")}", "--console=plain", "--quiet", "orbelCheck")
    val code =
        ProcessBuilder(line)
            .directory(root.toFile())
            .inheritIO()
            .start()
            .waitFor()
    val isPassed = JsonPrimitive(code == 0)
    return Output(JsonObject(mapOf("passed" to isPassed)), if (code == 0) "Everything passed." else "The check failed.", code)
}

private suspend fun openApi(call: Call): Output {
    val document = call.workspace.onApi { it.openApi() }
    val text = pretty.encodeToString(document)
    if (call.words.size > 1) throw WrongUsage("Name one file: openapi openapi.json.")
    val file = call.words.firstOrNull() ?: return Output(document, text)
    call.workspace.root
        .resolve(file)
        .writeText("$text\n")
    return Output("Written: $file", "written" to JsonPrimitive(file))
}

private suspend fun routes(call: Call): Output {
    val (routes, pending) = call.workspace.onApi { it.describeRoutes() to it.pending }
    val columns = listOf("method", "path", "summary")
    val rows =
        routes.map { route ->
            columns.map {
                route.jsonObject
                    .getValue(it)
                    .jsonPrimitive.content
            }
        }
    val table = tableOf(listOf(columns.map(String::uppercase)) + rows)
    val lines = listOf(table) + pending.map { "Not served, as its version is not open: $it" }
    return Output(lines.joinToString("\n"), "routes" to routes, "pending" to jsonOf(pending.map(::JsonPrimitive)))
}
