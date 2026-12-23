package com.orbelhq.orbel.http

import com.orbelhq.orbel.codec.httpDateOf
import kotlin.time.Instant

private val webLink = Regex("""https?://[^\s<>"]+""")

/** When a version of the API was deprecated, when it stops answering, and the page that says what to do. */
public data class Deprecation(
    val since: Instant,
    val sunset: Instant? = null,
    val link: String? = null,
) : Middleware {
    init {
        require(sunset == null || sunset >= since) { "A version stops answering after the day it is deprecated." }
        require(link == null || webLink.matches(link)) { "\"$link\" is not a link: write it https://..." }
    }

    /** `Deprecation` (RFC 9745) and `Sunset` (RFC 8594). */
    private val dates =
        Headers(*listOfNotNull("Deprecation" to "@${since.epochSeconds}", sunset?.let { "Sunset" to httpDateOf(it) }).toTypedArray())

    /** Announces the end of the version on each of its responses. */
    override suspend fun answer(
        exchange: Exchange,
        next: Next,
    ): Response {
        val response = next().with(*dates.entries.toTypedArray())
        val relations = if (sunset == null) "deprecation" else "deprecation sunset"
        return if (link == null) response else response.with(response.headers.adding("Link", "<$link>; rel=\"$relations\""))
    }
}
