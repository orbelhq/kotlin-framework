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

/**
 * The declaration of an API: its settings, its storage, its errors and its routes. Nothing runs before [build], which
 * checks the whole.
 */
public class OrbelApp(
    public val config: Config = Config(),
) {
    private val middlewares = mutableListOf<Middleware>()
    private val versions = Versions()
    private val unversioned = mutableListOf<Routes>()
    private val problems = Problems()
    private val checks = mutableListOf<suspend () -> Unit>()
    private val mistakes = mutableListOf<String>()
    private val seeds = mutableListOf<Seed>()
    private val storage = Storage(config)
    private var hasSessions = false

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
     * Keeps the sessions in a store that several machines share: `app.sessionStore(DatabaseSessions(app.database))`. The
     * cache keeps them otherwise, for one machine.
     */
    public fun sessionStore(store: SessionStore) {
        if (hasSessions) mistakes += "app.sessionStore: name the store before app.sessions, which reads it."
        if (storage.shared != null) mistakes += "app.sessionStore: the store is named twice."
        storage.shared = store
    }

    /** The sessions of the API, with the class of what each one holds. Each domain asks for them: `app.sessions<Account>()`. */
    public inline fun <reified T> sessions(): Sessions<T> = sessions(SessionType(serializer<T>(), typeOf<Session<T>>()))

    @PublishedApi
    internal fun <T> sessions(held: SessionType<T>): Sessions<T> {
        hasSessions = true
        return Sessions(held, storage.sessions, config.session)
    }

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

    /**
     * Opens the versions of the domains, from 1 to `last`: `/v1` and `/v2` for `app.versions(2)`, and `/v1` alone without
     * it. A domain that has no entry for a version answers in it as in the one before.
     */
    public fun versions(last: Int) {
        versions.last = last
    }

    /**
     * Serves each domain in every version that is open, in this order: the entry of the version, or else the last one
     * before it. The Gradle plugin of Orbel calls it for those of the project, after `configure`.
     */
    public fun domains(vararg domains: Domain) {
        versions.serve(domains.toList(), this)
    }

    /** Serves the routes of a version under its prefix, for an API without domains: `app.version(1, userRoutes(app))` for `/v1`. */
    public fun version(
        number: Int,
        vararg routes: Routes,
    ) {
        versions.name(number, routes.toList())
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
        versions.deprecate(number, deprecation)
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
        versions.forEach { number, routes, deprecation ->
            routes.forEach { builder.add(it, "/v$number", listOfNotNull(deprecation)) }
        }
        unversioned.forEach(builder::add)
        val wrong =
            versions.mistakes() + mistakes + builder.mistakes +
                listOfNotNull(config.database.readUrl?.let { replicaMistake(config.database.url, it) })
        if (wrong.isNotEmpty()) throw WrongApp(wrong)
        val around = Around(middlewares.toList(), failures::recover)
        val router = builder.build()
        return OrbelApi(Pipeline(router, around, failures), Lifecycle(storage, router.idempotentRoute, checks), versions.pending)
    }
}
