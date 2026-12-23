package com.orbelhq.orbel.http

import com.orbelhq.orbel.codec.MalformedJson
import com.orbelhq.orbel.codec.parseJson
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The largest JSON body that a route reads, unless it says another size: 128 KiB. */
public const val LARGEST_BODY: Int = 131_072

/** JSON, or a format built on it, except the two of a patch: their fields or their `null` mean something else. */
private val jsonMedia = Regex("""application/(?!(json|merge)-patch\+)(.+\+)?json""")

private val quotedText = Regex(""""([^"]*)"""")

private val charset = Regex(""";\s*charset\s*=\s*([^\s;]+)""", RegexOption.IGNORE_CASE)

private val readCharsets = setOf("utf-8", "utf8", "us-ascii")

/**
 * The JSON body of a request, an empty object when nothing is sent. Throws a `415` for another type, another charset or
 * a compressed body, a `413` for one that is too large, and a `400` for a text that is no JSON.
 *
 * The type is refused before the body is read: a form of another site would send one without asking the browser first.
 */
public suspend fun readJson(
    request: Request,
    limit: Int = LARGEST_BODY,
): JsonElement {
    val media = mediaType(request)
    if (media.isNotEmpty() && !jsonMedia.matches(media)) throw unsupportedMedia(request)
    refuseCoding(request.headers)
    refuseCharset(request.headers)
    val sent = parse(request.body.read(limit)) ?: return JsonObject(emptyMap())
    return if (media.isEmpty()) throw unsupportedMedia(request) else sent
}

private fun mediaType(request: Request): String =
    request.headers["Content-Type"]
        .orEmpty()
        .substringBefore(';')
        .trim()
        .lowercase()

/** A `PATCH` also names the type that it takes (RFC 5789 §2.2). */
private fun unsupportedMedia(request: Request): HttpProblem {
    val headers = if (request.method == "PATCH") Headers("Accept-Patch" to "application/json") else Headers()
    return HttpProblem(ProblemType(415), "Send the body as application/json.", headers)
}

/** A compressed body is not read: a small one could hold a huge one (RFC 9110 §8.4). */
private fun refuseCoding(headers: Headers) {
    val coding = headers["Content-Encoding"].orEmpty()
    if (coding.isNotEmpty() && !coding.equals("identity", ignoreCase = true)) {
        throw HttpProblem(415, "Send the body without a Content-Encoding.", "Accept-Encoding" to "identity")
    }
}

/** A text of another charset would be read wrong, or refused with a reason that hides the real one. */
private fun refuseCharset(headers: Headers) {
    val parameters = headers["Content-Type"].orEmpty().replace(quotedText) { it.groupValues[1].substringBefore(';') }
    val named = charset.find(parameters)?.groupValues?.get(1) ?: "utf-8"
    if (named.lowercase() !in readCharsets) throw HttpProblem(415, "Send the body in UTF-8.")
}

private fun parse(bytes: ByteArray): JsonElement? =
    try {
        parseJson(bytes)
    } catch (error: MalformedJson) {
        throw HttpProblem(400, "The request body is not valid JSON: ${error.message}").apply { initCause(error) }
    }
