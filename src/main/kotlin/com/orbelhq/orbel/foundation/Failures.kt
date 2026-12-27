package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.database.isFull
import com.orbelhq.orbel.domain.MissingRow
import com.orbelhq.orbel.domain.Refusal
import com.orbelhq.orbel.domain.TakenValue
import com.orbelhq.orbel.domain.WriteConflict
import com.orbelhq.orbel.http.Exchange
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.InvalidInput
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.http.problemResponse
import com.orbelhq.orbel.log.causesOf
import com.orbelhq.orbel.throttle.UncountedRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Answers the errors of the requests, and writes in the log those that are no answer to the client. */
internal class Failures(
    private val config: Config,
    private val problems: Problems,
    private val storage: Storage,
) {
    /** Runs a part of the way of a request. Its error is a response, except the cancellation of a client that left. */
    suspend fun recover(
        exchange: Exchange,
        work: suspend () -> Response,
    ): Response =
        try {
            work()
        } catch (error: CancellationException) {
            currentCoroutineContext().ensureActive()
            // The request goes on: a timeout of the handler itself came out of it.
            answer(exchange, error)
        } catch (error: Throwable) {
            answer(exchange, error)
        }

    fun answer(
        exchange: Exchange,
        error: Throwable,
    ): Response {
        val known = problems.of(error)
        val problem = answerOf(known) ?: conflictOf(known) ?: faultOf(exchange, error)
        return problemResponse(problem, exchange.id)
    }

    /** The error of a query of the project, which may be a bug of it: the log says which constraint. */
    private fun conflictOf(error: Throwable): HttpProblem? {
        if (!storage.isConflict(error)) return null
        config.logger.info("a constraint refused a query", "error" to causesOf(error))
        return answerOf(WriteConflict(error))
    }

    private fun faultOf(
        exchange: Exchange,
        error: Throwable,
    ): HttpProblem {
        val request = exchange.request
        val outage = if (isFull(error)) full(request.isRead) else storage.outageOf(error)
        // An outage fails every request the same way: its causes are enough, without a stack for each one.
        val (message, cause) = if (outage == null) "internal error" to error else "outage" to causesOf(error)
        config.logger.error(message, "error" to cause, "method" to request.method, "path" to request.path)
        return outage ?: unexpected(error)
    }

    private fun unexpected(error: Throwable): HttpProblem =
        when {
            error is UncountedRequest -> busy()
            config.debug -> HttpProblem(500, error.message ?: "$error")
            else -> HttpProblem(500, "")
        }
}

/** The errors of HTTP, of a business rule and of the storage that a client may know. */
private fun answerOf(error: Throwable): HttpProblem? =
    when (error) {
        is HttpProblem -> error
        is MissingRow -> HttpProblem(404, error.message.orEmpty())
        is TakenValue -> InvalidInput(mapOf(error.field to listOf(error.message.orEmpty())))
        is Refusal, is WriteConflict -> HttpProblem(409, error.message.orEmpty())
        else -> null
    }
