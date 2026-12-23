package com.orbelhq.orbel.routing

import com.orbelhq.orbel.codec.OrbelJson
import com.orbelhq.orbel.data.Page
import com.orbelhq.orbel.http.Exchange
import com.orbelhq.orbel.http.Identity
import com.orbelhq.orbel.http.Precondition
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.http.Versioned
import com.orbelhq.orbel.http.entityTag
import com.orbelhq.orbel.http.versionTag
import kotlinx.serialization.KSerializer
import kotlinx.serialization.serializer

/** A request that found its route. A handler takes it for what no other type says, such as a header. */
public class Call internal constructor(
    public val exchange: Exchange,
    /** The parameters of the path, as their texts. */
    public val params: Map<String, String>,
    /** Who sends the request, on a route that requires a session. */
    public val identity: Identity?,
) {
    public val request: Request = exchange.request

    /** The `If-Match` and the `If-None-Match` of the request, that the route declares and the handler compares. */
    public val precondition: Precondition = Precondition(request.headers)
}

/** The JSON of a success: the value in `data`, and the position of a page in `meta`. */
internal fun <T> envelopeOf(
    serializer: KSerializer<T>,
    value: T,
): String {
    val data = OrbelJson.encodeToString(serializer, value)
    return if (value is Page<*>) """{"data":$data,"meta":${value.metaJson()}}""" else """{"data":$data}"""
}

@PublishedApi
internal fun <T> tagOf(
    serializer: KSerializer<T>,
    value: T,
): String = tagOf(value, envelopeOf(serializer, value))

/** The tag of a resource: its version, or else its JSON. */
internal fun tagOf(
    resource: Any?,
    json: String,
): String = if (resource is Versioned) versionTag(resource.version) else entityTag(json.encodeToByteArray())

/**
 * Compares the precondition with a resource as its `GET` shows it, under the lock of its row:
 * `users.update(id, { precondition.shown(UserResponse(it)) }) { ... }`.
 */
public inline fun <reified T> Precondition.shown(resource: T): Unit = tag(tagOf(serializer<T>(), resource))
