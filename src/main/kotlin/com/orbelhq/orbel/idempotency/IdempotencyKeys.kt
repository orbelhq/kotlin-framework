package com.orbelhq.orbel.idempotency

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.database.deleteExpired
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.routing.Call
import com.orbelhq.orbel.routing.Repeats
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.sql.SQLException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/** What a row holds of a request that came before. */
private data class Found(
    val fingerprint: String,
    val owner: String,
    /** Empty while the request runs. */
    val response: String,
    val expiresAt: Long,
)

/** Leaves the transaction of a handler that answered a `5xx` without an error, so that it is rolled back. */
private class FailedAnswer(
    val response: Response,
) : Exception("The handler answered an error of the server.")

/**
 * The keys that the clients sent, in the table `idempotency_keys`, each with the answer that it got.
 *
 * A request first claims its key for the lease: others then see that it runs. Its transaction holds the row to its end,
 * so a request that lasts longer keeps its key, and one that a crash cut short gives it back.
 */
internal class IdempotencyKeys(
    opened: Lazy<Database>,
    private val config: Config,
    private val clock: Clock = Clock.System,
) : Repeats {
    private val database by opened

    override fun checkKey(request: Request) {
        keyOf(request)
    }

    override suspend fun once(
        call: Call,
        lease: Duration,
        work: suspend () -> Response,
    ): Response {
        val attempt = attemptOf(call)
        return claim(attempt, lease) ?: keep(attempt, work)
    }

    /** Throws when the table of the keys cannot be read: each request of the route would fail. */
    suspend fun check(route: String) {
        try {
            database.query("SELECT id FROM idempotency_keys WHERE id = ''") {}
        } catch (error: SQLException) {
            val reason = "$route is idempotent and needs the table idempotency_keys"
            throw IllegalStateException("$reason: orbel make migration idempotency, then orbel migrate.", error)
        }
    }

    /** Deletes the keys whose answer is no longer kept. */
    suspend fun prune() {
        database.deleteExpired("idempotency_keys", now())
    }

    /** The answer that the key already got, `null` when the attempt has just taken the key. */
    private suspend fun claim(
        attempt: Attempt,
        lease: Duration,
    ): Response? {
        // Without a row, another attempt has just given the key back.
        val found = find(attempt) ?: take(attempt, lease) ?: throw stillRuns(1)
        if (found.owner == attempt.owner) return null
        refusalOf(found, attempt)?.let { throw it }
        return answerOf(found.response).with("Idempotent-Replayed" to "true")
    }

    private fun refusalOf(
        found: Found,
        attempt: Attempt,
    ): HttpProblem? =
        when {
            found.fingerprint != attempt.fingerprint -> HttpProblem(422, "This Idempotency-Key came with another request: send a new one.")
            found.response.isEmpty() -> stillRuns(found.expiresAt - secondAfter(clock.now()))
            else -> null
        }

    /**
     * Runs the work of an attempt that has its key, and keeps its answer in the same transaction: both are stored, or
     * none is. After an error, a `5xx` or a client that left, the key is given back.
     */
    private suspend fun keep(
        attempt: Attempt,
        work: suspend () -> Response,
    ): Response =
        try {
            database.transaction {
                hold(attempt)
                work().also { store(attempt, it) }
            }
        } catch (error: FailedAnswer) {
            release(attempt)
            error.response
        } catch (error: Throwable) {
            release(attempt)
            throw error
        }

    private suspend fun find(attempt: Attempt): Found? {
        val sql = "SELECT fingerprint, owner, response, expires_at FROM idempotency_keys WHERE id = ? AND expires_at > ?"
        return database
            .query(sql, attempt.id, now()) { Found(it.text("fingerprint"), it.text("owner"), it.text("response"), it.long("expires_at")) }
            .firstOrNull()
    }

    /** Adds the row of the attempt unless another one took the key in the meantime, and reads the one that is there. */
    private suspend fun take(
        attempt: Attempt,
        lease: Duration,
    ): Found? {
        database.execute("DELETE FROM idempotency_keys WHERE id = ? AND expires_at <= ?", attempt.id, now())
        val columns = "id, fingerprint, owner, response, expires_at"
        val sql = "INSERT INTO idempotency_keys ($columns) VALUES (?, ?, ?, '', ?) ${database.dialect.keepsExisting}"
        database.execute(sql, attempt.id, attempt.fingerprint, attempt.owner, secondAfter(clock.now() + lease))
        return find(attempt)
    }

    /**
     * Locks the row until the end of the transaction. Without a row, the lease ended before the transaction began, and
     * another attempt has the key.
     */
    private suspend fun hold(attempt: Attempt) {
        val sql = "UPDATE idempotency_keys SET owner = owner WHERE id = ? AND owner = ?"
        if (database.execute(sql, attempt.id, attempt.owner) == 0) throw stillRuns(1)
    }

    /** Without its owner, the row is no longer that of a request that runs: a release leaves it. */
    private suspend fun store(
        attempt: Attempt,
        answer: Response,
    ) {
        if (answer.status >= SERVER_ERROR) throw FailedAnswer(answer)
        val sql = "UPDATE idempotency_keys SET owner = '', response = ?, expires_at = ? WHERE id = ?"
        database.execute(sql, textOf(answer), now() + config.idempotencyLifetime.inWholeSeconds, attempt.id)
    }

    /** Gives the key back at once. Without its database, the end of the lease does: until then, the client reads a 409. */
    private suspend fun release(attempt: Attempt) {
        try {
            withContext(NonCancellable) {
                database.execute("DELETE FROM idempotency_keys WHERE id = ? AND owner = ?", attempt.id, attempt.owner)
            }
        } catch (error: SQLException) {
            config.logger.warn("an Idempotency-Key stays taken until the end of its lease", "error" to error)
        }
    }

    private fun now(): Long = clock.now().epochSeconds
}

private const val SERVER_ERROR = 500

/** The first whole second that is not before a time: rounded down, the end of a lease would cut it short. */
private fun secondAfter(time: Instant): Long = if (time.nanosecondsOfSecond == 0) time.epochSeconds else time.epochSeconds + 1

/** For what is left of the lease of the request that runs, in seconds. */
private fun stillRuns(left: Long) =
    HttpProblem(
        409,
        "The first request with this Idempotency-Key still runs. Try again in a moment.",
        "Retry-After" to "${maxOf(1, left)}",
    )
