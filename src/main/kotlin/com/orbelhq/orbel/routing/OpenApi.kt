package com.orbelhq.orbel.routing

import com.orbelhq.orbel.validation.Shape
import com.orbelhq.orbel.validation.jsonSchemaOf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** The OpenAPI 3.1 document of the routes of an API, that their types write. */
public fun openApiOf(
    router: Router,
    title: String,
    version: String,
): JsonObject =
    buildJsonObject {
        put("openapi", "3.1.0")
        putJsonObject("info") {
            put("title", title)
            put("version", version)
        }
        putJsonObject("paths") {
            router.endpoints.groupBy { publicPath(it.route.path) }.forEach { (path, endpoints) -> putPath(path, endpoints) }
        }
        put("components", components)
    }

private fun JsonObjectBuilder.putPath(
    path: String,
    endpoints: List<Endpoint<*>>,
) {
    putJsonObject(path) {
        endpoints.forEach {
            put(
                it.route.method.name
                    .lowercase(),
                operationOf(it),
            )
        }
    }
}

private fun operationOf(endpoint: Endpoint<*>): JsonObject =
    buildJsonObject {
        val route = endpoint.route
        put("operationId", operationName(route))
        route.contract.summary?.let { put("summary", it) }
        val parameters = parametersOf(endpoint)
        if (parameters.isNotEmpty()) put("parameters", JsonArray(parameters))
        endpoint.input?.takeIf { !takesQuery(route.method) }?.let(::putBody)
        if (route.contract.guard != null) {
            putJsonArray("security") { addJsonObject { putJsonArray("Session") {} } }
        }
        putJsonObject("responses") {
            put("${endpoint.output.status}", successOf(endpoint))
            problemsOf(endpoint).forEach { put(it, problemReference) }
        }
    }

/** The name of a route in the document: `get_v1_users_id`. */
private fun operationName(route: Route): String =
    "${route.method}${publicPath(route.path)}".lowercase().replace(Regex("""[^a-z\d]+"""), "_").trim('_')

private fun JsonObjectBuilder.putBody(input: Shape) {
    putJsonObject("requestBody") {
        put("required", true)
        putContent(jsonSchemaOf(input))
    }
}

private fun JsonObjectBuilder.putContent(schema: JsonObject) {
    putJsonObject("content") {
        putJsonObject("application/json") { put("schema", schema) }
    }
}

private fun successOf(endpoint: Endpoint<*>): JsonObject =
    buildJsonObject {
        val output = endpoint.output
        put("description", if (output.status == 204) "Success, without a body" else "Success")
        putHeaders(answeredHeaders(endpoint))
        output.shape?.let { putContent(envelopeSchema(it, output.isPage)) }
    }

private fun JsonObjectBuilder.putHeaders(headers: Map<String, String>) {
    if (headers.isEmpty()) return
    putJsonObject("headers") { headers.forEach { (name, description) -> put(name, describedText(description)) } }
}

private fun envelopeSchema(
    shape: Shape,
    isPage: Boolean,
): JsonObject =
    buildJsonObject {
        put("type", "object")
        putJsonArray("required") {
            add("data")
            if (isPage) add("meta")
        }
        putJsonObject("properties") {
            put("data", jsonSchemaOf(shape))
            if (isPage) put("meta", pageMetaReference)
        }
    }

/** The problems that the route itself makes possible; `default` stands for any other one. */
private fun problemsOf(endpoint: Endpoint<*>): List<String> {
    val contract = endpoint.route.contract
    val isKeyed = contract.lease != null
    return listOf(
        "400" to (isKeyed || endpoint.input != null || endpoint.takesPage),
        "401" to (contract.guard != null),
        "404" to ('{' in endpoint.route.path),
        "409" to isKeyed,
        "412" to (contract.condition != Condition.NONE),
        "422" to (isKeyed || endpoint.input != null),
        "428" to (contract.condition == Condition.REQUIRED),
        "default" to true,
    ).filter { it.second }.map { it.first }
}
