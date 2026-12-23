package com.orbelhq.orbel.routing

import com.orbelhq.orbel.codec.OrbelJson
import com.orbelhq.orbel.data.Page
import com.orbelhq.orbel.http.Headers
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.http.Versioned
import com.orbelhq.orbel.validation.Shape
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import kotlin.reflect.KClass
import kotlin.reflect.KType

private val wrappers = setOf<KClass<*>>(Created::class, Accepted::class, Reply::class)

/** What a route answers, that the type of its handler says. */
internal class Output<R>(
    typed: TypedValue<R>,
) {
    /** Whether the handler makes the whole response itself. */
    val isRaw: Boolean = typed.type.classifier == Response::class

    private val serializer: KSerializer<R>? = if (isRaw) null else typed.serializer

    /** Writes the JSON in `data`, none for a `204`. */
    val json: KSerializer<R>? = serializer?.takeIf { it.descriptor.kind != StructureKind.OBJECT }

    val shape: Shape? = json?.let { Shape(it.descriptor) }

    val isPage: Boolean = typed.type.classifier == Page::class

    val status: Int =
        when (typed.type.classifier) {
            Created::class -> 201
            Accepted::class -> 202
            else -> if (isRaw || shape != null) 200 else 204
        }

    /** The type of the resource itself, inside `Created` or `Reply`: two routes that show the same one share its tags. */
    val shown: KType? =
        if (typed.type.classifier in wrappers) {
            typed.type.arguments
                .first()
                .type
        } else {
            typed.type
        }

    /** Whether the resource names its own version. */
    val isVersioned: Boolean = (shown?.classifier as? KClass<*>)?.let { Versioned::class.java.isAssignableFrom(it.java) } == true
}

/** The headers that an answer adds to its value. */
internal fun headersOf(
    answer: Any?,
    json: String,
    path: String,
): Headers =
    when (answer) {
        is Created<*> -> Headers("Location" to (answer.location ?: "$path/${idIn(json)}"))
        is Accepted<*> -> progressOf(answer)
        is Reply<*> -> answer.headers
        else -> Headers()
    }

private fun progressOf(answer: Accepted<*>): Headers {
    val place = answer.location?.let { "Location" to it }
    val wait = answer.retryAfter?.let { "Retry-After" to "${it.inWholeSeconds}" }
    return Headers(*listOfNotNull(place, wait).toTypedArray())
}

/** The id of a resource, encoded for a path. */
private fun idIn(json: String): String {
    val data = OrbelJson.parseToJsonElement(json).jsonObject["data"] as? JsonObject
    val id = (data?.get("id") as? JsonPrimitive)?.jsonPrimitive?.contentOrNull
    checkNotNull(id) { "A Created without a location answers a value with an id: Created(value, \"/v1/posts/hello\")." }
    return URLEncoder.encode(id, Charsets.UTF_8).replace("+", "%20")
}
