package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.cache.Cache
import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.data.Model
import com.orbelhq.orbel.data.Table
import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.database.replicaMistake
import com.orbelhq.orbel.http.Deprecation
import com.orbelhq.orbel.http.Middleware
import com.orbelhq.orbel.http.ProblemType
import com.orbelhq.orbel.routing.Around
import com.orbelhq.orbel.routing.RouterBuilder
import com.orbelhq.orbel.routing.Routes
import com.orbelhq.orbel.session.CachedSessions
import com.orbelhq.orbel.session.Session
import com.orbelhq.orbel.session.SessionStore
import com.orbelhq.orbel.session.SessionType
import com.orbelhq.orbel.session.Sessions
import com.orbelhq.orbel.throttle.DatabaseCounter
import com.orbelhq.orbel.throttle.RateCounter
import kotlinx.serialization.serializer
import kotlin.reflect.KProperty1
import kotlin.reflect.typeOf

/** Everything that is wrong in the declaration of an API, so that one start tells it all. */
public class WrongApp(
    public val mistakes: List<String>,
) : Exception(mistakes.joinToString("\n"))

/** The routes of a version of the API. */
private class Version(
    val routes: List<Routes>,
    var deprecation: Deprecation? = null,
)

/**
 * The declaration of an API: its settings, its storage, its errors and its routes. Nothing runs before [build], which
 * checks the whole.
 */
public class OrbelApp(
    public val config: Config = Config(),
) {
    private val middlewares = mutableListOf<Middleware>()
    private val versions = sortedMapOf<Int, Version>()
    private val unversioned = mutableListOf<Routes>()
    private val problems = Problems()
    private val checks = mutableListOf<suspend () -> Unit>()
    private val mistakes = mutableListOf<String>()
    private val seeds = mutableListOf<Seed>()
    private val storage = Storage(config)

    /** The database of `DATABASE_URL`. An API that names it does not start without it. */
    public val database: Database get() = storage.database

    /**
     * Reads the replica of `DATABASE_READ_URL`, or the database without this setting: `app.replica.table<Report, Long>("reports")`.
     * Nothing else reads it. In a transaction, it reads in the transaction. It refuses to write.
     */
    public val replica: Replica by lazy { Replica(storage.replica, mistakes) }

    /** Keeps values for a time, in files that the processes of a machine share. */
    public val cache: Cache = storage.cache

    /**
     * The rows of a table that a migration created: `app.table<User, UserId>("users", User::email)`, with the properties
     * that no two rows share.
     */
    public inline fun <reified T : Any, reified I : Any> table(
        name: String,
        vararg unique: KProperty1<T, *>,
    ): Table<T, I> = table(Model(name, serializer<T>(), serializer<I>()), unique.map { it.name })

    @PublishedApi
    internal fun <T : Any, I : Any> table(
        model: Model<T, I>,
        unique: List<String>,
    ): Table<T, I> = Table(database, model, unique).also { mistakes += it.mistakes }

    /**
     * The sessions of the API, with the class of what each one holds: `app.sessions<Account>()`. The cache keeps them,
     * for one machine; several share a store, such as [com.orbelhq.orbel.session.DatabaseSessions].
     */
    public inline fun <reified T> sessions(store: SessionStore = CachedSessions(cache)): Sessions<T> =
        sessions(SessionType(serializer<T>(), typeOf<Session<T>>()), store)

    @PublishedApi
    internal fun <T> sessions(
        held: SessionType<T>,
        store: SessionStore,
    ): Sessions<T> = Sessions(held, store, config.session).also { storage.stores += store }

    /**
     * Counts the requests of a limit in the database, for the instances that share it:
     * `throttle(5, 1.minutes, app.counter("sign-in"))`. Two limits have two names. Each request writes in the database,
     * a refused one too: keep it for the few routes that need one count, such as a sign-in. Its table is one of your
     * migrations, the same for each database:
     *
     * ```sql
     * CREATE TABLE counters (id VARCHAR(64) PRIMARY KEY, hits BIGINT NOT NULL, expires_at BIGINT NOT NULL);
     * CREATE INDEX counters_expires_at ON counters (expires_at);
     * ```
     */
    public fun counter(name: String): RateCounter {
        if (storage.counters.putIfAbsent(name, DatabaseCounter(database, name)) != null) {
            mistakes += "app.counter: $name is declared twice."
        }
        return storage.counters.getValue(name)
    }

    /** Runs middlewares around every route, the first one outermost: `app.use(cors(...), throttle(...))`. */
    public fun use(vararg middlewares: Middleware) {
        this.middlewares += middlewares
    }

    /** Serves the routes of a version under its prefix: `app.version(1, userRoutes(app), orderRoutes(app))` for `/v1`. */
    public fun version(
        number: Int,
        vararg routes: Routes,
    ) {
        val taken = versions.putIfAbsent(number, Version(routes.toList()))
        if (taken != null) mistakes += "app.version: the version $number is declared twice."
        if (number < 1) mistakes += "app.version: a version is a whole number from 1, not $number."
    }

    /** Serves routes without a version, such as `/webhooks/stripe`. */
    public fun routes(vararg routes: Routes) {
        unversioned += routes
        val reserved = routes.flatMap { it.list }.map { it.path }.filter { it in OrbelApi.reserved }
        mistakes += reserved.map { "app.routes: Orbel answers $it itself." }
    }

    /** Announces the end of a version on its responses: `app.deprecate(1, Deprecation(since, sunset, link))`. */
    public fun deprecate(
        number: Int,
        deprecation: Deprecation,
    ) {
        val version = versions[number]
        if (version == null) mistakes += "app.deprecate: the version $number is not declared before."
        version?.deprecation = deprecation
    }

    /**
     * Says how the errors of a domain are answered, so that a domain names neither HTTP nor Orbel. The root of the
     * errors is sealed, so the compiler asks for each one:
     *
     * ```kotlin
     * app.problems<OrderError> {
     *     when (it) {
     *         is OrderNotFound -> ProblemType(404)
     *         is OrderClosed -> ProblemType(409, "The order is closed")
     *     }
     * }
     * ```
     */
    public inline fun <reified E : Throwable> problems(noinline answer: (E) -> ProblemType): Unit = problems(E::class.java, answer)

    @PublishedApi
    internal fun <E : Throwable> problems(
        type: Class<E>,
        answer: (E) -> ProblemType,
    ) {
        problems.add(type, answer)?.let(mistakes::add)
    }

    /**
     * Adds what the API needs besides its database: `app.checks { queue.ping() }`. The server does not start when one
     * throws, and `/ready` answers `503` for as long as it does.
     */
    public fun checks(check: suspend () -> Unit) {
        checks += check
    }

    /** Declares what fills the tables for development, in this order: `app.seeds(::seedUsers)`, for `orbel db seed`. */
    public fun seeds(vararg seeds: Seed) {
        this.seeds += seeds
    }

    /** Runs the seeds in one transaction, all the rows or none, and gives how many each one added, by name. */
    public suspend fun seed(): Map<String, Int> {
        val seeder = Seeder(this)
        if (seeds.isNotEmpty()) database.transaction { seeds.forEach { it(seeder) } }
        return seeder.counts
    }

    /** The API, once everything is right. Throws a [WrongApp] with all that is not. */
    public fun build(): OrbelApi {
        val failures = Failures(config, problems, storage)
        val builder = RouterBuilder(storage.keys, failures::recover)
        versions.forEach { (number, version) ->
            version.routes.forEach { builder.add(it, "/v$number", listOfNotNull(version.deprecation)) }
        }
        unversioned.forEach(builder::add)
        val wrong = mistakes + builder.mistakes + listOfNotNull(config.database.readUrl?.let { replicaMistake(config.database.url, it) })
        if (wrong.isNotEmpty()) throw WrongApp(wrong)
        val around = Around(middlewares.toList(), failures::recover)
        val router = builder.build()
        return OrbelApi(config, Pipeline(router, around, failures), lifecycle(router.idempotentRoute))
    }

    private fun lifecycle(idempotent: String?) =
        Lifecycle(
            open = {
                storage.open(idempotent)
                checks.forEach { it() }
            },
            prune = { storage.prune(idempotent) },
            close = storage::close,
        )
}
