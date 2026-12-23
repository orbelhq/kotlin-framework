package com.orbelhq.orbel.http

private val headerName = Regex("""[\w!#$%&'*+.^`|~-]+""")

/** The headers of a request or of a response, whose names have no case. Nothing changes one: `with` gives another. */
public class Headers private constructor(
    /** The headers in their order. One that is sent several times is there several times. */
    public val entries: List<Pair<String, String>>,
) {
    public constructor(vararg entries: Pair<String, String>) : this(entries.asList()) {
        entries.forEach { (name, value) -> checkHeader(name, value) }
    }

    /** The value of a header, or all of its values in one list (RFC 9110 §5.3). */
    public operator fun get(name: String): String? = all(name).ifEmpty { null }?.joinToString(", ")

    /** Each value of a header that is sent several times. */
    public fun all(name: String): List<String> = entries.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }

    public operator fun contains(name: String): Boolean = entries.any { it.first.equals(name, ignoreCase = true) }

    /** These headers, with this value in place of any other one of this name. */
    public fun with(
        name: String,
        value: String,
    ): Headers {
        checkHeader(name, value)
        return Headers(without(name).entries + (name to value))
    }

    /** These headers, with those in place of the ones that have the same names. */
    public fun with(others: Headers): Headers {
        val kept = entries.filter { it.first !in others }
        return Headers(kept + others.entries)
    }

    /** These headers, and one more value of a list such as `Vary`. */
    public fun adding(
        name: String,
        value: String,
    ): Headers {
        checkHeader(name, value)
        return Headers(entries + (name to value))
    }

    public fun without(name: String): Headers = Headers(entries.filterNot { it.first.equals(name, ignoreCase = true) })

    override fun equals(other: Any?): Boolean = other is Headers && other.entries == entries

    override fun hashCode(): Int = entries.hashCode()

    /** The names alone: a value may be a secret, and an error or a log would show it. */
    override fun toString(): String = "Headers(${entries.joinToString { it.first }})"
}

/** A line break in a value would write another header, or another response. */
private fun checkHeader(
    name: String,
    value: String,
) {
    require(headerName.matches(name)) { "\"$name\" is no name of a header." }
    require(value.all { it == '\t' || it in ' '..'~' || it in '\u00a0'..'\u00ff' }) { "The value of $name does not fit in a header." }
}
