package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.log.Logger
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** How long an answer serves the requests that follow. */
private val freshness = 1.seconds

/** How long what the API needs may take to answer. */
private val patience = 5.seconds

private class Seen(
    val isReady: Boolean,
    val end: TimeMark,
)

/** Whether what the API needs answers. It asks once a second at most: anyone may call `/ready`, as often as they like. */
internal class Readiness(
    private val logger: Logger,
    private val time: TimeSource = TimeSource.Monotonic,
    private val open: suspend () -> Unit,
) {
    private val turn = Mutex()
    private var seen: Seen? = null

    suspend fun isReady(): Boolean =
        turn.withLock {
            val held = seen?.takeUnless { it.end.hasPassedNow() } ?: Seen(ask(), time.markNow() + freshness)
            seen = held
            held.isReady
        }

    /** Goes on without the client that asked first: the others wait for the same answer. */
    private suspend fun ask(): Boolean =
        withContext(NonCancellable) {
            val error = failureOf { withTimeoutOrNull(patience) { open() } ?: error("No answer within $patience.") }
            if (error != null) logger.error("the API is not ready", "error" to error)
            error == null
        }
}
