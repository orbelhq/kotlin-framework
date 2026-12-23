package com.orbelhq.orbel.data

/** What a rule decides for a stored row, and what [Table.change] answers. The compiler asks for each case. */
public sealed interface Changed<out T, out E> {
    /** The row with its new values: those that the rule gives, then those that are stored. */
    public data class To<out T>(
        val row: T,
    ) : Changed<T, Nothing>

    /** The rule says no, and nothing changes. */
    public data class Refused<out E>(
        val error: E,
    ) : Changed<Nothing, E>

    /** No row has the id. */
    public data object Missing : Changed<Nothing, Nothing>
}
