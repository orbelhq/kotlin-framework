package com.orbelhq.orbel.log

import java.sql.SQLException

/** The classes of the errors about a value: it is wrong for its column, or a constraint refuses it. */
private val aboutValues = setOf("22", "23")

/** MySQL gives no class to a text that is wrong for its column. */
private const val WRONG_TEXT = 1366

/** A quoted name, after the word that says what it names. */
private const val NAME = """(?i:column|constraint|relation|table|key) (?:'[^']*'|"[^"]*")"""

/**
 * What a database quotes, from the first value to the last one, but not the names of columns, constraints and keys around
 * them. A value may hold quotes itself. One start is tried, so that a long one costs one pass.
 */
private val quoted =
    Regex(
        """^((?:$NAME|[^'"])*+)['"].*?['"]((?: for (?:key|column) '[^'"]*')?[^'"]*)$""",
        RegexOption.DOT_MATCHES_ALL,
    )

/** An error and what caused it, one line, for a log that needs no stack. */
internal fun causesOf(error: Throwable): String = withoutValues(chainOf(error).joinToString(": "), error)

/** The stack of an error. */
internal fun stackOf(error: Throwable): String = withoutValues(error.stackTraceToString(), error)

/** A database quotes the value that it refuses, such as the email of a person: the log leaves it out. */
private fun withoutValues(
    text: String,
    error: Throwable,
): String =
    chainOf(error)
        .flatMap { sequenceOf(it, *it.suppressed) }
        .filterIsInstance<SQLException>()
        .filter { it.sqlState.orEmpty().take(2) in aboutValues || it.errorCode == WRONG_TEXT }
        .mapNotNull { it.message }
        .fold(text) { left, message -> left.replace(message, quoted.replace(message, "$1'?'$2")) }

private fun chainOf(error: Throwable): Sequence<Throwable> = generateSequence(error) { it.cause }
