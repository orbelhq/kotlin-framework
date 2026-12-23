package com.orbelhq.orbel.idempotency

import com.orbelhq.orbel.codec.randomToken
import com.orbelhq.orbel.codec.sha256
import com.orbelhq.orbel.codec.sha256Hex
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.LARGEST_BODY
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.http.versionedPath
import com.orbelhq.orbel.routing.Call
import com.orbelhq.orbel.routing.partsOf
import kotlinx.serialization.json.Json

private const val OWNER_BYTES = 16

/** The text of the draft, `"8e03978e-…"`, or the same without its quotes, as most clients send it. */
private val sentKey = Regex("""("?)([!#-\[\]-~]{1,255})\1""")

/** A request with its `Idempotency-Key`. */
internal class Attempt(
    /** The row that keeps its answer: a client, a key, a method and the path as the router reads it, however written. */
    val id: String,
    /** What it asks for. */
    val fingerprint: String,
) {
    /** A mark of its own, which tells it from another request with the same key. */
    val owner: String = randomToken(OWNER_BYTES)
}

/** The key of a request. Throws a `400` when there is no valid one. */
internal fun keyOf(request: Request): String =
    request.headers["Idempotency-Key"]
        ?.let(sentKey::matchEntire)
        ?.groupValues
        ?.get(2)
        ?: throw HttpProblem(400, "Send an Idempotency-Key, such as a new UUID, and the same one to try again.")

internal suspend fun attemptOf(call: Call): Attempt {
    val request = call.request
    val body = request.body.read(LARGEST_BODY)
    val path = partsOf(versionedPath(request)).orEmpty()
    return Attempt(
        id = digestOf(clientOf(call), keyOf(request), request.method, *path.toTypedArray()),
        fingerprint = digestOf(request.query, sha256(body).toHexString()),
    )
}

/**
 * Whose key it is. Without a session nor an `Authorization`, every client shares the keys, which only a random one tells
 * apart.
 */
private fun clientOf(call: Call): String =
    call.identity?.let { "account ${it.account}" } ?: "header ${call.request.headers["Authorization"].orEmpty()}"

/** JSON keeps the texts of a list apart. */
private fun digestOf(vararg texts: String): String = sha256Hex(Json.encodeToString(texts.toList()))
