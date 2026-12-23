package com.orbelhq.orbel.routing

import com.orbelhq.orbel.codec.OrbelJson
import com.orbelhq.orbel.data.PageMeta
import com.orbelhq.orbel.http.Method
import com.orbelhq.orbel.validation.Shape
import com.orbelhq.orbel.validation.jsonSchemaOf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal val problemReference = reference("#/components/responses/Problem")

internal val pageMetaReference = reference("#/components/schemas/PageMeta")

private const val PROBLEM_SCHEMA =
    """
    {
      "type": "object",
      "required": ["type", "title", "status"],
      "properties": {
        "type": {"type": "string"},
        "title": {"type": "string"},
        "status": {"type": "integer"},
        "detail": {"type": "string"},
        "instance": {"type": "string", "format": "uri-reference"},
        "errors": {"type": "object", "additionalProperties": {"type": "array", "items": {"type": "string"}}}
      }
    }
    """

/** What every document has: the session, the problems of RFC 9457 and the position of a page. */
internal val components: JsonObject =
    buildJsonObject {
        put("securitySchemes", OrbelJson.parseToJsonElement("""{"Session": {"type": "http", "scheme": "bearer"}}"""))
        putJsonObject("schemas") {
            put("Problem", OrbelJson.parseToJsonElement(PROBLEM_SCHEMA))
            put("PageMeta", jsonSchemaOf(Shape(PageMeta.serializer().descriptor)))
        }
        putJsonObject("responses") {
            putJsonObject("Problem") {
                put("description", "An error, as problem details (RFC 9457)")
                putJsonObject("content") {
                    putJsonObject("application/problem+json") { put("schema", reference("#/components/schemas/Problem")) }
                }
            }
        }
    }

private fun reference(path: String): JsonObject = buildJsonObject { put("\$ref", path) }

private val textSchema = buildJsonObject { put("type", "string") }

/** A value that a request sends. */
private class Sent(
    val name: String,
    val place: String,
    val isRequired: Boolean,
)

private fun parameterOf(
    sent: Sent,
    schema: JsonObject,
): JsonObject =
    buildJsonObject {
        put("name", sent.name)
        put("in", sent.place)
        put("required", sent.isRequired)
        put("schema", schema)
    }

internal fun describedText(description: String): JsonObject =
    buildJsonObject {
        put("description", description)
        put("schema", textSchema)
    }

/** The values that a route takes in its path, its query and its headers. */
internal fun parametersOf(endpoint: Endpoint<*>): List<JsonObject> {
    val inPath = parametersOf(endpoint.route.path).map { parameterOf(Sent(it.name, "path", true), schemaOf(it.kind)) }
    val query = endpoint.input?.takeIf { takesQuery(endpoint.route.method) }
    val page = if (endpoint.takesPage) pageShape else null
    return inPath + listOfNotNull(query, page).flatMap(::queryParameters) + sentHeaders(endpoint.route.contract)
}

private fun queryParameters(shape: Shape): List<JsonObject> =
    shape.fields.map { (name, field) -> parameterOf(Sent(name, "query", !field.isOptional), jsonSchemaOf(field.shape)) }

private fun sentHeaders(contract: Contract): List<JsonObject> {
    val match = "The ETag of the version that the client read: 412 when it is no longer the current one."
    val key = "A new UUID, and the same one to send this request again: it runs once."
    val condition = contract.condition
    return listOfNotNull(
        header("If-Match", match, condition == Condition.REQUIRED).takeIf { condition != Condition.NONE },
        header("Idempotency-Key", key, true).takeIf { contract.lease != null },
    )
}

private fun header(
    name: String,
    description: String,
    isRequired: Boolean,
): JsonObject = JsonObject(parameterOf(Sent(name, "header", isRequired), textSchema) + describedText(description))

private fun schemaOf(kind: ParameterKind): JsonObject {
    val text =
        when (kind) {
            ParameterKind.TEXT -> """{"type": "string"}"""
            ParameterKind.INT -> """{"type": "integer", "minimum": 0}"""
            ParameterKind.UUID -> """{"type": "string", "format": "uuid"}"""
        }
    return OrbelJson.parseToJsonElement(text).jsonObject
}

private val statusHeaders =
    mapOf(
        201 to mapOf("Location" to "The path of what was created."),
        202 to mapOf("Location" to "The path that tells how the work goes.", "Retry-After" to "The seconds to wait before asking."),
    )

/** The headers of a success: those of Orbel, and those that the route describes. */
internal fun answeredHeaders(endpoint: Endpoint<*>): Map<String, String> {
    val contract = endpoint.route.contract
    val tag = "ETag" to "The version, for If-Match and If-None-Match."
    val replayed = "Idempotent-Replayed" to "true when the answer is the one that the key already got."
    val own = listOfNotNull(tag.takeIf { isTagged(endpoint) }, replayed.takeIf { contract.lease != null }).toMap()
    return own + statusHeaders[endpoint.output.status].orEmpty() + contract.headers
}

/** The `ETag` of a `POST` is that of what it creates, or of the version that it shows. */
private fun isTagged(endpoint: Endpoint<*>): Boolean {
    val output = endpoint.output
    return when (endpoint.route.method) {
        Method.POST -> output.status == 201 || (output.status == 200 && output.isVersioned)
        Method.DELETE -> false
        else -> output.status == 200 && !output.isRaw
    }
}
