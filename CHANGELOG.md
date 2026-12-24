# Changelog

All notable changes are documented here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/)
and the project uses [Semantic Versioning](https://semver.org/).

## [Unreleased]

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
