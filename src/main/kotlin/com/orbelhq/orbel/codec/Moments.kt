package com.orbelhq.orbel.codec

import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

private val httpDate = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", java.util.Locale.ENGLISH)

private val zone = Regex("""(Z|[+-]\d{2}(:?\d{2})?)$""")

/** A moment as a header writes it (RFC 9110 §5.6.7): `Thu, 01 Jul 2027 00:00:00 GMT`. */
public fun httpDateOf(moment: Instant): String = httpDate.format(moment.toJavaInstant().atOffset(ZoneOffset.UTC))

/** The moment without what is under a millisecond, which no database of Orbel keeps the same. */
public fun Instant.toMilliseconds(): Instant = toJavaInstant().truncatedTo(ChronoUnit.MILLIS).toKotlinInstant()

/** The moment that a database wrote, in UTC when it names no zone: `2026-12-31 20:00:00` or `...+00`. */
public fun instantOf(text: String): Instant {
    val written = text.replace(' ', 'T')
    val found = zone.find(written.substringAfter('T'))?.value
    return when (found?.length) {
        null -> Instant.parse("${written}Z")
        3 -> Instant.parse("$written:00")
        else -> Instant.parse(written)
    }
}
