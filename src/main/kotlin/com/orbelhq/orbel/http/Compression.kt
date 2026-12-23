package com.orbelhq.orbel.http

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/** Below this size, in bytes, the response fits in one packet either way. */
private const val SMALLEST = 1024

private val compressible = Regex("""(text/|application/(.+\+)?(json|xml|javascript)\b|image/svg\+xml).*""", RegexOption.IGNORE_CASE)

private val refusal = Regex(""".*;q=0(\.0*)?""")

/**
 * Compresses a text response from 1 KB for a client that accepts gzip. `Vary` is on every text, whatever its size: a
 * cache must not give one encoding to everybody, and a `304`, whose size is not known, has the `Vary` of its `200`.
 */
public fun compressed(
    request: Request,
    response: Response,
): Response =
    when {
        response.status == 304 -> renewed(request, response)
        isPlainText(response) -> encoded(request, response)
        else -> response
    }

private fun isPlainText(response: Response): Boolean {
    val type = response.headers["Content-Type"].orEmpty()
    return compressible.matches(type) && "Content-Encoding" !in response.headers
}

private fun varied(response: Response): Response = response.with(response.headers.adding("Vary", "Accept-Encoding"))

/** A `304` names the tag that the client holds, or a cache would not know which body is still good. */
private fun renewed(
    request: Request,
    response: Response,
): Response {
    val held = response.headers["ETag"]?.let(::gzipTag)
    val isHeld = held != null && held in request.headers["If-None-Match"].orEmpty()
    return if (isHeld) varied(response).with("ETag" to held.orEmpty()) else varied(response)
}

private fun encoded(
    request: Request,
    response: Response,
): Response {
    val varied = varied(response)
    return if (response.body.size >= SMALLEST && acceptsGzip(request.headers)) gzipped(varied) else varied
}

private fun gzipped(response: Response): Response {
    val bytes = ByteArrayOutputStream()
    GZIPOutputStream(bytes).use { it.write(response.body) }
    val encoded = response.headers.with("Content-Encoding", "gzip")
    val tag = encoded["ETag"]
    return Response(response.status, if (tag == null) encoded else encoded.with("ETag", gzipTag(tag)), bytes.toByteArray())
}

/** The weight of `*` counts when gzip is not named. A weight of 0 is a refusal. */
private fun acceptsGzip(headers: Headers): Boolean {
    val codings =
        headers["Accept-Encoding"]
            .orEmpty()
            .lowercase()
            .filterNot(Char::isWhitespace)
            .split(',')
    val chosen = codings.find { it.substringBefore(';') == "gzip" } ?: codings.find { it.substringBefore(';') == "*" }
    return chosen != null && !refusal.matches(chosen)
}
