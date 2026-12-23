package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.domain.MissingRow
import com.orbelhq.orbel.domain.Refusal
import com.orbelhq.orbel.domain.TakenValue
import com.orbelhq.orbel.domain.WriteConflict
import com.orbelhq.orbel.http.Exchange
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.InvalidInput
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.http.problemResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Answers the errors of the requests, and writes in the log those that are no answer to the client. */
internal class Failures(
    private val config: Config,
    private val problems: Problems,
    /** The `503` of a database that could not answer. */
    private val outageOf: (Throwable) -> HttpProblem?,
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
        val problem = known as? HttpProblem ?: refusalOf(known) ?: faultOf(exchange, error)
        return problemResponse(problem, exchange.id)
    }

    private fun faultOf(
        exchange: Exchange,
        error: Throwable,
    ): HttpProblem {
        val request = exchange.request
        config.logger.error("internal error", "error" to error, "method" to request.method, "path" to request.path)
        return outageOf(error) ?: HttpProblem(500, if (config.debug) error.message ?: "$error" else "")
    }
}

/** The errors of a business rule and of the storage that a client may know. */
private fun refusalOf(error: Throwable): HttpProblem? =
    when (error) {
        is MissingRow -> HttpProblem(404, error.message.orEmpty())
        is TakenValue -> InvalidInput(mapOf(error.field to listOf(error.message.orEmpty())))
        is Refusal, is WriteConflict -> HttpProblem(409, error.message.orEmpty())
        else -> null
    }
