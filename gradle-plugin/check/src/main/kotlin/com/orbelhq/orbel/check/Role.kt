package com.orbelhq.orbel.check

/** How a file reaches the tables. */
internal enum class Reach {
    /** It opens them. */
    OPENS,

    /** It gives the application, or its database, to who opens them. */
    HANDS_OVER,

    /** It knows neither the tables nor the application that gives them. */
    NOTHING,
}

/**
 * What a file is in its domain, which its name says: `UserService.kt` is the service of `users`. A folder of layers says it for
 * the files inside.
 */
internal enum class Role(
    val reach: Reach = Reach.OPENS,
    val knowsHttp: Boolean = true,
) {
    ROUTES(Reach.HANDS_OVER),
    CONTROLLER(Reach.NOTHING),
    PARAMS(Reach.NOTHING, knowsHttp = false),
    RESPONSE(Reach.NOTHING, knowsHttp = false),
    SERVICE(knowsHttp = false),
    JOBS(Reach.HANDS_OVER, knowsHttp = false),
    MODULE(Reach.HANDS_OVER),

    /** The routes without a version, that `bootstrap/` serves: `/webhooks/stripe`. */
    WEBHOOKS(Reach.HANDS_OVER),
    MODEL(Reach.NOTHING, knowsHttp = false),

    /** A file of its own that knows HTTP: it opens no table, whatever its name. */
    MIDDLEWARE(Reach.HANDS_OVER),

    /** Any other file of its own, such as a query or the client of another API. */
    OTHER,

    /** What such a file declares that leads to the tables: the service uses it. */
    STORE,
    DOMAIN,
    APPLICATION,
    INFRASTRUCTURE,
    INTERFACES,
    ;

    /** As the name of a class ends: `Service`. */
    val suffix: String = name.lowercase().replaceFirstChar(Char::uppercase)

    /** The files of its own domain that it never uses. The rules of the layers say it for those of a layer. */
    val refused: Set<Role> get() = refusals[this].orEmpty()

    companion object {
        /** What faces the client or starts the domain: nothing inside knows it, nor does another domain. */
        private val entry = setOf(ROUTES, WEBHOOKS, CONTROLLER, RESPONSE, INTERFACES, MODULE, JOBS)

        /** What a domain keeps for itself: another one, or a seed, calls its service. */
        val private: Set<Role> = entry + INFRASTRUCTURE + STORE

        /** What the start of the API leaves to each domain: Orbel serves its entry. */
        val started: Set<Role> = private - setOf(WEBHOOKS, JOBS) + setOf(SERVICE, PARAMS, APPLICATION)

        /** All that a domain is for a middleware of every domain. */
        val shared: Set<Role> = entries.toSet() - setOf(ROUTES, MODULE)

        private val named = listOf(ROUTES, CONTROLLER, PARAMS, RESPONSE, SERVICE, JOBS, MODULE, WEBHOOKS)

        /** The version that an entry answers from, after its role: `UserRoutesV2`. */
        private val version = Regex("""V\d+$""")

        private val refusals =
            mapOf(
                ROUTES to setOf(MODULE, INFRASTRUCTURE, STORE),
                WEBHOOKS to setOf(MODULE, INFRASTRUCTURE, STORE),
                CONTROLLER to setOf(ROUTES, WEBHOOKS, MODULE, JOBS, INFRASTRUCTURE, STORE),
                PARAMS to private + SERVICE,
                RESPONSE to private - RESPONSE + SERVICE,
                SERVICE to entry - JOBS,
                JOBS to private - JOBS,
                MODEL to private + setOf(SERVICE, PARAMS),
                OTHER to entry,
                MIDDLEWARE to entry + setOf(STORE, INFRASTRUCTURE),
                INTERFACES to setOf(STORE),
            )

        /** What a class does whatever the name of its file. A client of another API still has its own `StripeResponse`. */
        val acting: Set<Role> = setOf(ROUTES, WEBHOOKS, CONTROLLER, SERVICE, MODULE)

        /** The role that the last word of a name says, if any: `UserService`, `userRoutes`. */
        fun of(name: String): Role? = named.find { name.replace(version, "").endsWith(it.suffix) }

        /** The roles beside which a file of the bare name is the model: `User.kt` beside `UserService.kt`. */
        fun isModel(
            name: String,
            beside: Set<String>,
        ): Boolean = named.any { "$name${it.suffix}" in beside }
    }
}
