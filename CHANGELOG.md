# Changelog

All notable changes are documented here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/)
and the project uses [Semantic Versioning](https://semver.org/).

## [Unreleased]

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
