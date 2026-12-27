# Changelog

All notable changes are documented here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/)
and the project uses [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added

- Orbel finds the domains of a project: each folder of `src/main/kotlin/` is served by its `OrderModule.kt` or its `UserRoutes.kt`, and
  no source lists it. `UserRoutesV2.kt` answers from version 2 on, once `app.versions(2)` opens it. The build refuses a file that would
  be left out, and `orbel routes` names the entries whose version is not open, in `pending` with `--json`.
- `UserWebhooks.kt` holds the routes of a domain without a version, that `bootstrap/App.kt` gives to `app.routes`.
- `app.sessionStore(store)` says where the sessions are, once for every domain.
- `app.database.lend { connection -> ... }` gives the JDBC connection to another library, which keeps the rules of Orbel: what it
  writes is a part of the transaction, its statements have the same time and stop with their request. `app.replica.database` lends
  one to read, and refuses a statement that starts as a write. An error that the library wraps answers `409` and `503` as the others do.

- `com.orbelhq:orbel-exposed` runs Exposed on the database of an API: `Exposed(app)` reads with `read`, writes with `write`, holds the
  writes of several adapters together with `transaction`, and reads the replica with `replica`. `Query.page(request)` gives a `Page`,
  and `moment("created_at")` is the column of a moment, the same in every database.
- `app.database.reader` reads the database without a transaction, and refuses to write: `app.database.reader.lend { ... }`.

### Changed

- **Breaking:** `bootstrap/Routes.kt` goes, and the build writes `api`. `createApp(config)` of `bootstrap/App.kt` becomes
  `configure(app)`. `UPGRADE.md` says how.
- **Breaking:** the function of an entry has the name of its file and takes the application alone: `userRoutes(app)`.
- **Breaking:** `app.sessions<Account>()` takes no store: `app.sessionStore(store)` names it.
- `orbel make resource` and `make domain` write a domain that is served at once, in every version, and change no other file.
- `orbelCheck` refuses the entry of a domain in `bootstrap/`. It counts the lines of the arguments of `app.version(...)`, which has no
  long list any more.

### Fixed

- With SQLite, a moment on a whole second sorts before the rest of this second. It is stored with its three digits, `20:00:00.000Z`:
  `UPGRADE.md` says how to change the rows that are there.
- With MariaDB, a library that asks the driver for the keywords of the database no longer fails.

## [0.1.0-rc.1] - 2026-12-27

### Changed

- **Breaking:** in a domain in layers, the folder `http/` becomes `interfaces/`, for the layer that faces the client as DDD names it.
  `./orbel make domain --layered` writes it, and `orbelCheck` refuses a folder `http/` beside the layers. `infrastructure/http/` is free.

### Fixed

- With SQLite, the writes of an API pass in the order that they came. One of them could wait for seconds while others passed it, and
  those that waited took the connections of the reads.
- An `Idempotency-Key` is kept for its whole lease. It lost up to a second, so with a lease of one second, the shortest, the first
  request could answer `409`.

## [0.1.0-alpha.12] - 2026-12-26

### Fixed

- `orbelCheck` accepts `com.orbelhq.orbel.session.DatabaseSessions(app.database)` in `bootstrap/`, by its whole name as with an import,
  and so a service or an adapter written by its whole name.
- `orbelCheck` refuses to give the database to a class or a function of Orbel that gives it back, such as `Created(app.database)`, and
  to a function of a class that is imported by its own name, such as `of(app.database)` with `import app.posts.PostService.Companion.of`.

## [0.1.0-alpha.11] - 2026-12-26

### Added

- `orbelCheck` holds the role of each file of a domain, by its name: `UserController.kt`, `UserService.kt`. The files of a package see
  each other without an import, and the check sees it too.
  - The routes, the controller, the params, the response, the jobs and the model open no table.
  - The service, the params, the response, the jobs and the model know nothing of HTTP. Each role knows only those that `README.md` lists.
  - A file of any other name knows HTTP or the tables, never both, and neither the routes nor the controller use one that opens tables.
    The check follows the files that lead to them, however many.
  - What holds the tables is private: `private val table`, never `val app: OrbelApp` in a service. What such a file shows writes its
    type, `fun find(id: UserId): User`, and gives no table, alone or inside another type.
  - A class whose name says another role than its file goes in a file of its own.
  - A domain and a seed use nothing of another domain but its service or its use cases, their params and its model.
- The module of a domain and `bootstrap/` open no table: they give the application to a service or to an adapter. `bootstrap/` lists the
  routes or the module of a domain, and a middleware of `bootstrap/middleware/` knows no domain.

### Changed

- `http/` refuses the drivers and the libraries of a database, such as `org.postgresql` or `org.jooq`, as it does `java.sql`.

## [0.1.0-alpha.10] - 2026-12-25

### Added

- `./orbel package com.acme.shop` renames the package of a project: the `group` of `build.gradle.kts`, the sources, the tests and
  the examples. It refuses a name that the project could not carry, and then writes nothing.

## [0.1.0-alpha.9] - 2026-12-25

### Fixed

- On macOS, a session of the cache files that several processes rotate at once could give a session to each:
  `PrivateFolder.delete` now has one winner there too. Linux is not known to be affected.

## [0.1.0-alpha.8] - 2026-12-25

### Fixed

- A migration outside a transaction that cannot have its table fails after 2 seconds, as the others do, instead of holding back the
  queries of this table. An index `CONCURRENTLY` of PostgreSQL, alone in its file, lets them pass and still has a day.

## [0.1.0-alpha.7] - 2026-12-25

### Added

- A migration whose first line is `-- orbel:no-transaction` runs outside a transaction, for the `CREATE INDEX CONCURRENTLY` of
  PostgreSQL, which holds back no write.
- `Dialect.keepsExisting`, the end of an `INSERT` that leaves alone the row that already has its `id`.

### Changed

- While a server gives no connection, a query fails at once instead of waiting 5 seconds, and one at a time asks the server again.
- The log says which database gives no connection, the primary or the replica, and why.
- `Dialect.upsert` refuses an empty list.

### Fixed

- A migration that adds or removes a column no longer fails the requests that read the table in PostgreSQL.
- On MySQL, a change inside a transaction gives back the row as it is stored, even when another request has just changed it.
  MariaDB refuses such a change: the client gets `503` with `Retry-After`, instead of `500`.

## [0.1.0-alpha.6] - 2026-12-25

### Added

- `/ready` adds `"database": "read_only"` when the database takes no write. The log says each change.

### Changed

- What the requests in flight read of the database, and their answers, share an eighth of the memory. Beyond, a request gets `503`.
  A `socketFactory` of the project in `DATABASE_URL` stays, and its rows are then counted once they are all there.
- A write that a server which only reads refuses gets `503` with `Retry-After`, instead of `500`.

### Fixed

- After a switchover, the pool closes its connections to the former primary, once a write is refused or `/ready` sees it, and the
  next ones follow `DATABASE_URL`.
- A `DATABASE_URL` that names no server is refused with what to write.

## [0.1.0-alpha.5] - 2026-12-24

### Added

- `DATABASE_READ_URL`, optional, names a replica of PostgreSQL, MySQL or MariaDB, and `app.replica` reads it: nothing else does.
  Without the setting, it reads the database itself. It refuses to write, and reads inside a transaction in that transaction.

## [0.1.0-alpha.4] - 2026-12-24

### Added

- `app.counter("sign-in")`, for `throttle`: the instances of an API count in the database that they share, in the table
  `counters`.

### Changed

- A request that lasts gets `503` a little before `WRITE_TIMEOUT`, two seconds by default, instead of a connection that closes.
  The log says `no answer in time: WRITE_TIMEOUT`.
- A query of the project that a constraint refuses gets `409`, as one of a table does, instead of `500`, and a line of the log.
- The log says `outage`, with the causes on one line, when the database cannot answer. `internal error` keeps its stack.
- `JsonLogger` leaves the values that a database quotes out of its errors, those of MySQL included, and keeps the names.
- `/ready` asks what the API needs once a second at most, and waits for 5 seconds.
- Beyond 100,000 clients in a window, `throttle` counts the new ones by network before it counts them all together.
- A page after the last one reads no row.

### Fixed

- A session keeps its token when its store fails during `rotate`.
- What fails to remove its expired rows no longer stops the others.
- A body read a second time with a smaller limit gets `413`.

## [0.1.0-alpha.3] - 2026-12-24

### Added

- `DATABASE_TIMEOUT`, 30 seconds by default: PostgreSQL and MySQL stop a query that takes longer, and the client gets `503`.
  A connection whose server stopped answering is given up 5 seconds later. `DatabaseConfig` refuses less than one second.
- `MAX_CONNECTIONS`: the server closes the connections beyond it. By default, as many as the memory and the open files of the
  process allow; one client that is no trusted proxy takes a fourth of them.

### Changed

- A client that leaves stops its query in the database. The transaction of a query that was stopped stores nothing.
- A migration that waits 2 seconds for a table fails, instead of holding back every query of that table.
- What has expired is deleted 1,000 rows at a time.
- A `RateCounter` that throws, gives less than 1 or does not answer within 5 seconds has the request refused with `503`.
- The bodies of the requests share an eighth of the memory: beyond it, a request gets `503`.
- `@Email` takes 254 characters at most.
- The errors of PostgreSQL leave the values of the rows out of the log.
- A project stops when its memory is full, for what runs it to start another process.

## [0.1.0-alpha.2] - 2026-12-24

### Fixed

- `Cache.delete` answers `false` for a value whose time is over: a code that serves once no longer passes after its time.
  `DatabaseSessions.delete` does the same.
- The records `request cancelled`, `no answer` and `response cut after WRITE_TIMEOUT` leave the query string out, as the
  line of each request does.

## [0.1.0-alpha.1] - 2026-12-24

### Added

- The core of Orbel for Kotlin on the JVM 21: typed routes, validation, problem details (RFC 9457), `ETag` and
  preconditions, versions, OpenAPI 3.1, middlewares (`cors`, `throttle`), sessions, a cache in files, and a server that
  answers the requests in flight before it stops.
- The tables of SQLite, PostgreSQL, MySQL and MariaDB, with their pages, their unique fields and their rules, which hold
  the row that they change; migrations in SQL, and seeds.
- `idempotent()`: one write per `Idempotency-Key`, whose answer is kept in the same transaction.
- The command `orbel` of a project: `serve`, `migrate`, `make resource`, `make domain --layered`, `make migration`,
  `routes`, `openapi`, `check` and the others of `orbel list`.
- The Gradle plugin `com.orbelhq.orbel`, which lays a project out, and `orbelCheck`: ktlint, detekt, the layers, the
  modules, the limits and the tests.
- `testApi(::api) { client -> ... }`: the API of a project, called by a test without a server.
