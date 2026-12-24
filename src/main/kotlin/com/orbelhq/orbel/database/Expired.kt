package com.orbelhq.orbel.database

/** Few enough that the writes of the clients never wait for long behind them. */
private const val ROWS_AT_ONCE = 1_000

/**
 * Deletes the rows of a table whose `expires_at` is over, by their `id`. One statement for all of them would hold them until
 * the last one, and MySQL would hold what lies between them too: nobody could sign in meanwhile.
 */
internal suspend fun Database.deleteExpired(
    table: String,
    now: Long,
) {
    do {
        val ids = query("SELECT id FROM $table WHERE expires_at <= ? ORDER BY expires_at LIMIT $ROWS_AT_ONCE", now) { it.text("id") }
        if (ids.isNotEmpty()) {
            // A row that was written again since then has a new time: it stays.
            execute("DELETE FROM $table WHERE id IN (${ids.joinToString { "?" }}) AND expires_at <= ?", *ids.toTypedArray(), now)
        }
    } while (ids.size == ROWS_AT_ONCE)
}
