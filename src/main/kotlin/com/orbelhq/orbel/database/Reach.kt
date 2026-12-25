package com.orbelhq.orbel.database

import com.zaxxer.hikari.HikariDataSource
import java.sql.Connection
import java.sql.SQLTransientConnectionException
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** How long a server that gave no connection is not asked again. */
private val pause = 1.seconds

private class Silence(
    val reason: Throwable,
    val end: TimeMark,
)

/**
 * Takes the connections of a pool. While its server gives none, a query fails at once instead of waiting as long as the one
 * before it, and one at a time asks the server again.
 */
internal class Reach(
    private val pool: HikariDataSource,
    private val time: TimeSource = TimeSource.Monotonic,
) {
    private val silence = AtomicReference<Silence?>()

    fun connection(): Connection {
        val known = silence.get()
        val own = known?.let { asking(it) ?: throw refusal(it.reason) }
        return take(own).also { silence.set(null) }
    }

    /** The silence that keeps the others from asking too, `null` when it is not over or when another one asks. */
    private fun asking(known: Silence): Silence? =
        silenceFor(patience + pause, known.reason).takeIf { known.end.hasPassedNow() && silence.compareAndSet(known, it) }

    /** A failure ends its own silence only: one that waited since before does not let another query ask. */
    private fun take(own: Silence?): Connection =
        try {
            pool.connection
        } catch (error: SQLTransientConnectionException) {
            // Without a reason, the server is fine: every connection works.
            val reason = error.cause ?: throw error
            if (pool.hikariPoolMXBean.totalConnections == 0) silence.compareAndSet(own, silenceFor(pause, reason))
            throw refusal(reason)
        }

    private fun silenceFor(
        length: Duration,
        reason: Throwable,
    ) = Silence(reason, time.markNow() + length)

    private fun refusal(reason: Throwable) =
        SQLTransientConnectionException("The ${pool.poolName} gives no connection: ${reason.message}", reason)
}
