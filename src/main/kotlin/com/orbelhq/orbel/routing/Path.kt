package com.orbelhq.orbel.routing

import java.net.URLDecoder

private val text = Regex("""[^/\\\p{Cc}\uFFFD]+""")

private val whole = Regex("""0|[1-9]\d*""")

private val uuid = Regex("""[\da-fA-F]{8}(-[\da-fA-F]{4}){3}-[\da-fA-F]{12}""")

/** What a parameter of a path takes. */
internal enum class ParameterKind(
    val accepts: (String) -> Boolean,
) {
    /** `{name}`: a text that is no path once decoded. `..%2F..%2Fetc` matches no route. */
    TEXT({ text.matches(it) && it != "." && it != ".." }),

    /** `{id:int}`: an integer from 0, with one writing. `007` is not `7`. */
    INT({ whole.matches(it) && it.toLongOrNull() != null }),

    /** `{key:uuid}`. */
    UUID(uuid::matches),
}

/** One part of a path, between two slashes. */
internal sealed interface Segment {
    data class Fixed(
        val text: String,
    ) : Segment

    data class Parameter(
        val name: String,
        val kind: ParameterKind,
    ) : Segment {
        override fun toString(): String = if (kind == ParameterKind.TEXT) "{$name}" else "{$name:${kind.name.lowercase()}}"
    }
}

private val written = Regex("""(/([^/{}?#%]+|\{\w+(:(int|uuid))?\}))+""")

private val parameter = Regex("""\{(\w+)(?::(\w+))?\}""")

/** What is wrong in a declared path, `null` for a path that a request can match. */
internal fun wrongPath(path: String): String? {
    if (!written.matches(path)) return "the path is not written as /users/{id:int}, with int, uuid or no type"
    val names = parametersOf(path).map { it.name }
    return if (names.distinct().size < names.size) "the path names a parameter twice" else null
}

/** The segments of a path that [wrongPath] accepts. */
internal fun segmentsOf(path: String): List<Segment> = path.split('/').drop(1).map(::segmentOf)

internal fun parametersOf(path: String): List<Segment.Parameter> = segmentsOf(path).filterIsInstance<Segment.Parameter>()

private fun segmentOf(part: String): Segment {
    val (name, kind) = parameter.matchEntire(part)?.destructured ?: return Segment.Fixed(part)
    return Segment.Parameter(name, if (kind.isEmpty()) ParameterKind.TEXT else ParameterKind.valueOf(kind.uppercase()))
}

/** The path as OpenAPI writes it, without the types: `/users/{id}`. */
internal fun publicPath(path: String): String = path.replace(parameter) { "{${it.groupValues[1]}}" }

/** The parts of the path of a request, `null` when its percent-encoding is broken. A `+` is a `+` in a path. */
internal fun partsOf(path: String): List<String>? =
    try {
        path.split('/').drop(1).map { URLDecoder.decode(it.replace("+", "%2B"), Charsets.UTF_8) }
    } catch (_: IllegalArgumentException) {
        null
    }

/** The values of each field of a query string, `null` when its percent-encoding is broken. */
internal fun fieldsOf(query: String): Map<String, List<String>>? =
    try {
        query
            .split('&')
            .map { URLDecoder.decode(it.substringBefore('='), Charsets.UTF_8) to it.substringAfter('=', "") }
            .groupBy({ it.first }, { URLDecoder.decode(it.second, Charsets.UTF_8) })
    } catch (_: IllegalArgumentException) {
        null
    }
