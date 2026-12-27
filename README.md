<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset=".github/art/orbel-logotype-reverse.svg">
    <img src=".github/art/orbel-logotype.svg" alt="Orbel" width="260">
  </picture>
</p>

<p align="center"><strong>Production APIs, domain by domain.</strong></p>

<p align="center">
  <a href="https://github.com/orbelhq/kotlin-framework/actions/workflows/ci.yml"><img src="https://github.com/orbelhq/kotlin-framework/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue" alt="License"></a>
</p>

## About Orbel

> **Note:** This repository holds the core of Orbel for Kotlin. To build an API, start from the skeleton,
> [orbelhq/kotlin](https://github.com/orbelhq/kotlin).

Orbel is an open source framework for JSON APIs, organised by business domain. You write a route and a typed function;
Orbel validates the input, shapes the response, formats every error and documents the route. It follows the same design in
PHP, Go, Node.js, Rust and Kotlin, and keeps the idioms of each language: here coroutines, value classes, sealed types and
`kotlinx.serialization`, without reflection at run time.

> **Warning:** `0.1.0` is a release candidate: try it on a real project, and wait for `0.1.0` before production. Before 1.0, a minor
> version may still break the API. [What it has not yet](ARCHITECTURE.md#not-yet), such as `POST /mcp`, files and background jobs.

- [Start](#start)
- [A route](#a-route)
- [Domains and versions](#domains-and-versions)
- [Input](#input)
- [Answers](#answers)
- [Errors](#errors)
- [Two forms of a domain](#two-forms-of-a-domain)
- [The database](#the-database)
- [Two clients at once](#two-clients-at-once)
- [A request sent twice](#a-request-sent-twice)
- [Sessions](#sessions)
- [Middlewares](#middlewares)
- [Coroutines](#coroutines)
- [Tests](#tests)
- [Going online](#going-online)

## Start

You need a JDK 21, and nothing else: `./orbel` builds the project before it runs a command.

```bash
git clone https://github.com/orbelhq/kotlin my-api
cd my-api
cp .env.example .env
./orbel package com.acme.shop
./orbel make resource Product name:string price:number
./orbel migrate
./orbel serve
```

`./orbel package` renames `app`, the package of a new project, in its `group`, its sources and its examples: write yours for
`com.acme.shop`.

The API answers on http://localhost:8000, and `/openapi.json` describes it. `./orbel list` shows every command, and
`./orbel check` says when the work is done.

## A route

A domain declares its routes in one function, that Orbel finds by the name of its file, `src/main/kotlin/users/UserRoutes.kt`:

```kotlin
fun userRoutes(app: OrbelApp): Routes {
    val users = UserController(UserService(app))
    return routes {
        get("/users/{id:int}") {
            summary = "Show a user"
            handle(users::show)
        }
        post("/users") {
            summary = "Create a user"
            handle(users::create)
        }
    }
}
```

`handle` takes a `suspend` function of three arguments at most, and the **type** of each one says what it reads:

| Type of the argument                                          | What it is                                                     |
| ------------------------------------------------------------- | -------------------------------------------------------------- |
| `Long`, `String`, `Uuid`, or a `value class` such as `UserId` | The next parameter of the path: `{id:int}`, `{key:uuid}`, `{slug}` |
| A `@Serializable` class                                       | The query of a `GET` or a `DELETE`, the JSON body of the others |
| `PageRequest`                                                 | `?page=2&per_page=20`                                          |
| `Precondition`                                                | `If-Match` and `If-None-Match`                                 |
| `Session<Account>`                                            | Who sends the request, on a route with `requireSession`        |
| `Call`                                                        | The request itself, for a header                               |

`app.build()` reads every route once and reports **all** the mistakes together: a parameter that no argument takes, two
routes with the same path, a precondition without a handler that compares it. `./orbel serve` stops there.

In the block of a route: `summary`, `maxBody`, `requireSession(sessions)`, `precondition()`, `requirePrecondition()`,
`idempotent()`, `cache(1.hours)`, `header(name, description)`, `use(middleware)`. `group("/admin") { ... }` shares some of them
between routes.

## Domains and versions

A folder of `src/main/kotlin/` is a domain, and nothing lists it. Orbel serves its **entry**, a file right in the folder, whose
function has the name of the file: `UserRoutes.kt` declares `userRoutes(app)`, and `OrderModule.kt` declares `orderModule(app)` for
a domain in layers. When both are there, the module answers.

`bootstrap/App.kt` holds what the project adds, and runs before the domains:

```kotlin
fun configure(app: OrbelApp) {
    app.use(throttle(requests = 60, window = 1.minutes))
    app.versions(2)
    app.deprecate(1, Deprecation(since, sunset, link))
    app.routes(paymentWebhooks(app))
    app.seeds(::seedUsers)
}
```

- `app.versions(2)` serves `/v1` and `/v2`; without it, there is `/v1` alone. `UserRoutesV2.kt`, with `userRoutesV2(app)`, answers
  from version 2 on. A domain without one answers in `/v2` as in `/v1`. While version 2 is not open, `./orbel routes` names what waits.
- `app.deprecate` announces the end of a version. `/v1/users` is also `/users` with `Accept-Version: 1`.
- Routes without a version, such as `/webhooks/stripe`, are in `PaymentWebhooks.kt`, and `app.routes` serves them.
- The build refuses what would be left out without a word: two entries of one kind for one version, a version written `V1` or `V02`, and
  a controller in a domain without an entry.
- Two entries of a domain declare its errors once: `app.problems` stays in that of version 1.

## Input

```kotlin
@Serializable
data class CreateUserParams(
    @Email @Max(254) val email: String,
    @Min(1) @Max(80) val name: String,
    val role: Role = Role.READER,
)
```

The type and its rules are the check, and the OpenAPI document. A wrong request gets one `422` with every wrong field:

```json
{"type": "about:blank", "title": "Unprocessable Content", "status": 422, "errors": {"email": ["The email field must be a valid email address."]}}
```

- The rules: `@Email`, `@Url`, `@Min`, `@Max`, `@Pattern`, `@OneOf`, `@MultipleOf`. An `enum class`, an `Instant` and a `Uuid`
  say theirs by their type. A field with a default may be left out; one of a nullable type takes `null`.
- `inStock` is `in_stock` in JSON.
- `@Min(1)` counts characters, elements or a number. An empty text is a value like any other: `{"email": ""}` is wrong.
- A `PATCH` tells a field that was not sent from one that was sent as `null` with `Sent`:

```kotlin
@Serializable
data class UpdatePostParams(
    @Min(1) @Max(80) val title: String? = null,          // null is "keep it"
    val subtitle: Sent<String?> = Sent.Nothing,          // null clears it
)

post.copy(title = params.title.or(post.title), subtitle = params.subtitle.or(post.subtitle))
```

## Answers

The type that a handler returns is the answer:

| Returned                                            | Answer                                                               |
| --------------------------------------------------- | -------------------------------------------------------------------- |
| `UserResponse`                                      | `200` with `{"data": ...}`                                           |
| `Page<UserResponse>`                                | `200` with `data` and `meta`                                         |
| `Created(user)`                                     | `201`, with `Location: /v1/users/7`; `Created(user, location)` for another |
| `Accepted(job, "/v1/jobs/9", retryAfter = 5.seconds)` | `202`, for work that ends later                                    |
| `Reply(user, "Set-Cookie" to cookie)`               | `200` with headers of its own                                        |
| Nothing                                             | `204`                                                                |

A `GET` has an `ETag`, and `304` answers the client that has it already, with the `Cache-Control` and the `Vary` of the
`200`. A response that implements `Versioned` has its version for tag.

## Errors

Every error is a problem of RFC 9457, `application/problem+json`, whose `instance` names the request in the log.

| Thrown                                          | Answer                                       |
| ----------------------------------------------- | -------------------------------------------- |
| By a table: an unknown id, a taken unique value | `404`, `422` with the field                  |
| `Refusal("The user is already deactivated.")`   | `409`: a business rule that names no status  |
| `HttpProblem(403, "Not your order.")`           | Its status, for a refusal of HTTP            |
| Anything else                                   | `500`, logged. Its message shows in debug only |

A domain in layers has its own sealed errors, and its module gives each one a status. The compiler asks for all of them:

```kotlin
app.problems<OrderError> { error ->
    when (error) {
        is OrderNotFound -> ProblemType(404)
        is OrderClosed -> ProblemType(409, "The order is closed")
    }
}
```

## Two forms of a domain

**Flat**, by default: `./orbel make resource Product name:string price:number` writes `products/`, with a file for each role:
`ProductRoutes`, `ProductController`, `ProductParams`, `ProductResponse`, `ProductService` and `Product`.

**In layers**, when the rules weigh more than the storage: `./orbel make domain Order customer:string --layered`.

| Folder            | Holds                                                                | May use                                 |
| ----------------- | -------------------------------------------------------------------- | --------------------------------------- |
| `domain/`         | The entities, their rules, their errors, the ports                   | Kotlin, `java.time`, `java.math`, `java.util`, itself |
| `application/`    | A class for each use case                                            | `domain/`, the same Kotlin and `kotlinx.coroutines` |
| `infrastructure/` | The adapters of the ports                                            | Everything but `interfaces/`            |
| `interfaces/`     | The routes, the controller, the params, the responses                | Everything but `infrastructure/`, SQL and `OrbelApp` |
| `OrderModule.kt`  | Binds the ports, and gives the errors a status                       | All of them                             |

In a flat domain, and beside the layers, the name of a file says its role:

| File                | Never uses                                                                          |
| ------------------- | ----------------------------------------------------------------------------------- |
| `UserRoutes.kt`     | The tables: it gives `app` to the service                                           |
| `UserController.kt` | The tables, `OrbelApp`, the routes                                                  |
| `UserParams.kt`     | The tables, HTTP, any other role                                                    |
| `UserResponse.kt`   | The tables, HTTP but `Versioned`, the service, the controller, the routes           |
| `UserService.kt`    | HTTP, the response, the controller, the routes                                      |
| `User.kt`           | The tables, HTTP, any other role                                                    |

A file of any other name knows HTTP or the tables, never both. What holds the tables is `private`, and
what a service shows writes its type.

A module and `bootstrap/` give `app` or `app.database` to what opens the tables, and open none. Another domain is reached by its service.

`orbelCheck` reads each name that a file uses, imported or written whole: `java.net.URI` or `com.orbelhq.orbel` in `domain/`, or in
a folder inside it, does not pass. It also refuses a cycle between two domains.

## The database

SQLite in `storage/database.sqlite` needs nothing. For PostgreSQL, MySQL or MariaDB, add the JDBC driver to
`build.gradle.kts` and set `DATABASE_URL`: the code of the domains stays the same.

```kotlin
private val table = app.table<User, UserId>("users", User::email)   // no two users share an email

table.paginate(page) { User::name eqIfSent params.name; sort(params.sort) }
table.find(id)                                    // 404 when there is none; findOrNull(id), findMany(ids)
table.create(User(email, name))                   // the row as it is stored, with its id
table.update(id) { it.copy(name = name) }         // reads, decides and writes under the lock of the row
table.delete(id)
```

An id is a number that the table gives, or a `String` or a `Uuid` that the domain gives. `change` lets a rule say no without an
exception:

```kotlin
when (val changed = table.change<OrderClosed>(id) { if (it.isPaid) Changed.Refused(OrderClosed()) else Changed.To(it.paid()) }) {
    is Changed.To -> changed.row
    is Changed.Refused -> throw changed.error
    Changed.Missing -> throw OrderNotFound()
}
```

Exposed runs on the same connections, with `implementation("com.orbelhq:orbel-exposed:<version of Orbel>")`:

```kotlin
object UsersTable : Table("users") {
    val id = long("id").autoIncrement()
    val email = varchar("email", 255)
    val createdAt = moment("created_at")
    override val primaryKey = PrimaryKey(id)
}

private val exposed = Exposed(app)

exposed.read { UsersTable.selectAll().orderBy(UsersTable.id).page(page).map(::userOf) }
exposed.write { UsersTable.insert { it[email] = user.email; it[createdAt] = user.createdAt }[UsersTable.id] }
exposed.transaction { orders.create(order); stock.take(product) }   // the writes of several adapters, all or none
```

`write` runs in a transaction, `read` refuses to write, and `replica` reads the replica. The tables stay those of your migrations.

A migration is SQL: `./orbel make migration add_age_to_users`, then `./orbel migrate`. The API never applies one when it
starts. Each one runs in a transaction. With `-- orbel:no-transaction` in place of its first line, it runs outside one, for a single
statement. A migration that cannot have its table within 2 seconds fails, as the queries of this table wait behind it. Only an index
`CONCURRENTLY` of PostgreSQL, alone in its file, has a day: it holds back no write. When it fails, drop what it left before you
migrate again:

```sql
-- orbel:no-transaction
CREATE INDEX CONCURRENTLY orders_by_day ON orders (day);
```

What a table does not say is SQL too, with its values apart, and `transaction` holds several writes together:

```kotlin
app.database.query("SELECT name FROM users WHERE id > ?", 10) { it.text("name") }
app.database.transaction { orders.create(order); stock.update(product) { it.less(1) } }
```

`DATABASE_READ_URL`, optional, names a replica of PostgreSQL, MySQL or MariaDB. `app.replica` reads it, and nothing else does:

```kotlin
private val reports = app.replica.table<Report, ReportId>("reports")   // or app.replica.database.query(...)
```

A replica is late by a moment: read there what may be a little old, such as a report. Without the setting, `app.replica` reads
the database itself, and inside a transaction it reads in the transaction. It refuses to write; a write that `query` hides, such
as `INSERT ... RETURNING`, is refused by the server of a replica, and by nobody without one or inside a transaction. While the
replica is down, the routes that read it answer `503` and `/ready` stays `200`. It has as many connections as
`DATABASE_MAX_CONNECTIONS`. Give it the address of a server that cannot write, or an account that has `SELECT` alone: only the
server stops what a query of the project should not do. Never reach both through the same database of PgBouncer in transaction mode: it would share the
connections that only read.

## Two clients at once

```kotlin
suspend fun update(id: UserId, params: UpdateUserParams, precondition: Precondition): UserResponse =
    service.update(id, params) { precondition.shown(it.toResponse()) }.toResponse()
```

The service gives this check to `table.update(id, check) { ... }`, which runs it on the row that it holds: of twenty `PATCH`
with the same `If-Match`, one gets `200` and nineteen get `412`. In a domain in layers, `precondition.expectedVersion()` is a
number that the use case compares itself.

Orbel fails closed. A write whose route compares nothing answers `412` to an `If-Match` or an `If-None-Match`; a handler that
takes a `Precondition` and forgets it is a logged `500`; `requirePrecondition()` answers `428` to a client that sends none.

## A request sent twice

`idempotent()` on a `POST` or a `PATCH` runs it once for each `Idempotency-Key`, and gives the same answer again, with
`Idempotent-Replayed: true`. The answer is kept in the transaction of the writes: a crash leaves both or none.

`./orbel make migration idempotency` writes its table, without which the API does not start. A key belongs to the account of
the session, or else to the `Authorization` of the request.

## Sessions

```kotlin
@Serializable
data class Account(val userId: UserId)

val sessions = app.sessions<Account>()
val session = sessions.start("${user.id.value}", Account(user.id))   // session.token goes to the client, once
```

`requireSession(sessions)` on a route or a group answers `401` without `Authorization: Bearer <token>`, and the handler takes
`Session<Account>`. Only the hash of a token is stored. `rotate` when the rights change, `end` to sign out, `endAll(account)` when
a password changes. `SESSION_COOKIE=true` accepts a cookie too, with `X-CSRF-Token` on what changes something.
Each domain that needs the sessions asks for them: they are the same. `app.sessionStore(DatabaseSessions(app.database))` in
`bootstrap/App.kt` shares them between machines.

## Middlewares

`cors("https://app.example.com")` and `throttle(requests = 60, window = 1.minutes)` are given to `app.use(...)`, the first one
outermost. Yours is a function:

```kotlin
val requireClient = Middleware { exchange, next ->
    if ("X-Client" !in exchange.request.headers) throw HttpProblem(403, "Name your client in X-Client.")
    next()
}
```

The counts of `throttle` live in the memory of the process: two instances let twice as many requests through.
`throttle(5, 1.minutes, app.counter("sign-in"))` counts in the database that they share, in a table `counters` that one of your
migrations creates:

```sql
CREATE TABLE counters (id VARCHAR(64) PRIMARY KEY, hits BIGINT NOT NULL, expires_at BIGINT NOT NULL);
CREATE INDEX counters_expires_at ON counters (expires_at);
```

Each request then writes in the database, a refused one too: keep it for the few routes that need one count, such as a sign-in,
and leave a flood to the proxy.

`app.cache.remember("rates", 1.minutes) { fetchRates() }` keeps slow work for a time, once for all the requests that wait.

## Coroutines

Each request is a coroutine, and everything that waits is `suspend`. A client that leaves cancels its request, and the
transaction in progress rolls back.

- Run what blocks in `withContext(Dispatchers.IO)`. The tables do it already.
- Never keep a `CancellationException`: `catch (error: Exception)` in a `suspend fun` catches it too. Catch it first and throw
  it again, or catch what you expect, `IOException`. `orbelCheck` refuses the rest, and `runCatching`.
- Two reads at once: `coroutineScope { val a = async { ... }; val b = async { ... } }`. When one fails, the other stops.

## Tests

```kotlin
class ProductTest {
    @Test
    fun `refuses an empty name`() =
        testApi(::api) { client ->
            val refused = client.post("/v1/products", """{"name": "", "price": 35.5}""")
            assertEquals(422, refused.status)
        }
}
```

Each test has an API of its own, on an empty database with the migrations of the project, and calls it without a server.
`response.data<ProductResponse>()` reads the value, `response.json().at("errors.name.0")` a part of the JSON.

## Going online

- `APP_ENV=production` hides `/openapi.json` and the messages of the internal errors, even with `APP_DEBUG=true`.
- `APP_HOSTS` names the hosts of the API, and `TRUSTED_PROXIES` the proxies in front of it: without it, every client shares the limit
  of the proxy.
- `MAX_CONNECTIONS` bounds the connections, and `DATABASE_TIMEOUT` the seconds of a query. A proxy in front of the API still
  bounds the connections of each address: a flood from many of them takes the places of the others.
- The bodies being read share an eighth of the memory, and none of them can be larger: give more memory to an API whose
  `maxBody` is large, and let the proxy hold a body until it is whole.
- What the requests in flight read of the database, and their answers, share another eighth. Beyond, a request gets `503`: read
  less at once, with a smaller `per_page`, or give more memory. All the rows that one request reads count until its answer is
  sent: a large export belongs to a command, which has no such limit.
- `GET /health` says that the process runs, `GET /ready` that its database answers, with what `app.checks { }` adds. It asks them
  once a second at most.
- During a switchover, the database may only read: the writes get `503` with `Retry-After`, the reads go on, and `/ready` stays
  `200` with `"database": "read_only"`. The connections close, and the next ones follow `DATABASE_URL`
  to the new primary.
- A request that lasts gets `503` a little before `WRITE_TIMEOUT`, two seconds by default, and its handler is cancelled.
- The database answers a deep page as slowly as it counts the rows before it: a long list needs a filter that has an index.
- On `SIGTERM`, the server stops listening, answers the requests in flight for `SHUTDOWN_TIMEOUT` seconds, and ends. What runs it
  waits longer before it kills it: Docker waits for 10 seconds unless `stop_grace_period` says otherwise.
- A database on another machine is reached over TLS: `?sslmode=verify-full` for PostgreSQL, `?sslMode=VERIFY_IDENTITY` for MySQL.
- `./orbel migrate` runs before the new version starts. `compose.yaml` of the skeleton does it.

## Documentation

- [ARCHITECTURE.md](ARCHITECTURE.md): how a request goes through the core, and what Orbel does not do, and why;
- [AGENTS.md](AGENTS.md): the rules of this repository, for humans and coding agents;
- the [skills](https://github.com/orbelhq/kotlin/tree/HEAD/.ai/skills) of the skeleton: each task, step by step;
- [CHANGELOG.md](CHANGELOG.md), [UPGRADE.md](UPGRADE.md) and [RELEASES.md](RELEASES.md).

## Contributing

Thank you for considering contributing to Orbel! Read the [contribution guide](CONTRIBUTING.md). Questions, bugs and ideas go
to the [issues of php-framework](https://github.com/orbelhq/php-framework/issues), whatever the language. Please respect the
[Code of Conduct](https://github.com/orbelhq/.github/blob/main/CODE_OF_CONDUCT.md), and report a security problem as the
[security policy](SECURITY.md) says, never in a public issue.

## License

Orbel is open source software licensed under the [MIT license](LICENSE).
