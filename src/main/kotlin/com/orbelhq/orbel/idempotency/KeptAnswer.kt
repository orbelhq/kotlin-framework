package com.orbelhq.orbel.idempotency

import com.orbelhq.orbel.http.Headers
import com.orbelhq.orbel.http.Response
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64

/** The answer of a request, as a column holds it. Its body is in base64: it may be no text. */
@Serializable
private data class KeptAnswer(
    val status: Int,
    val headers: List<Pair<String, String>>,
    val body: String,
)

internal fun textOf(response: Response): String =
    Json.encodeToString(KeptAnswer(response.status, response.headers.entries, Base64.encode(response.body)))

internal fun answerOf(text: String): Response {
    val kept = Json.decodeFromString<KeptAnswer>(text)
    return Response(kept.status, Headers(*kept.headers.toTypedArray()), Base64.decode(kept.body))
}
