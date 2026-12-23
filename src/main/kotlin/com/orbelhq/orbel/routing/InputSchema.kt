package com.orbelhq.orbel.routing

import com.orbelhq.orbel.validation.jsonSchemaOf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

private val versionOfPath = Regex("""/v(\d+)/.*""")

/** The routes for a program, one object each. */
public fun describe(router: Router): JsonArray = JsonArray(router.endpoints.map(::describe))

private fun describe(endpoint: Endpoint<*>): JsonObject =
    buildJsonObject {
        val route = endpoint.route
        val version =
            versionOfPath
                .matchEntire(route.path)
                ?.groupValues
                ?.get(1)
                ?.toInt()
        put("method", route.method.name)
        put("path", route.path)
        put("version", version?.let(::JsonPrimitive) ?: JsonNull)
        put("summary", route.contract.summary.orEmpty())
        put("input", inputSchemaOf(endpoint))
    }

/** One JSON Schema for all that a route takes: its path, its query, its headers and its body. */
private fun inputSchemaOf(endpoint: Endpoint<*>): JsonObject {
    val parameters = parametersOf(endpoint)
    val body = endpoint.input?.takeIf { !takesQuery(endpoint.route.method) }?.let(::jsonSchemaOf)
    val sent = parameters.associate { nameOf(it) to it.getValue("schema") }
    val required = parameters.filter { it["required"] == JsonPrimitive(true) }.map { JsonPrimitive(nameOf(it)) }
    return buildJsonObject {
        put("type", "object")
        put("properties", JsonObject(sent + body.member("properties")?.jsonObject.orEmpty()))
        put("required", JsonArray(required + (body.member("required") as? JsonArray).orEmpty()))
    }
}

private fun nameOf(parameter: JsonObject): String = (parameter.getValue("name") as JsonPrimitive).content

private fun JsonObject?.member(name: String): JsonElement? = this?.get(name)
