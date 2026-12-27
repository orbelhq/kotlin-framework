# Architecture

## Start

`configure(app)`, in `bootstrap/App.kt` of a project, declares what the project adds: its middlewares (`use`), its versions
(`versions`, `deprecate`), its routes without a version (`routes`) and its seeds (`seeds`). No source lists the domains. Before
the compilation, the task `orbelDomains` of the Gradle plugin reads the names of the files of `src/main/kotlin/`, and writes the
function `api(config)` in `build/generated/orbel/Api.kt`: an `OrbelApp`, `configure`, then `app.domains(...)` with the entries of
each folder. The build fails on a name that would leave a domain out. Nothing runs yet.

`app.build()` reads the whole declaration once: each path goes into the tree, the type of each argument of a handler finds
its reader, each output its serializer. It throws one `WrongApp` with **every** mistake, or gives an `OrbelApi` that
nothing changes any more. A route that could not work never waits for its first request to say so.

`OrbelApi.answer(request)` answers without a server, which is what the tests call. `Server(api).start()` puts it behind
Netty.

## Request flow

```text
Netty → Connection (foundation): one coroutine for each request, its clocks, the hosts of APP_HOSTS (421)
  → OrbelApi.answer: X-Request-Id, traceparent, one line of log at ACCESS_LOG_LEVEL, gzip, default headers
  1. GET /health, GET /ready    → 200, or 503 while the database or a check of app.checks does not answer,
                                  asked once a second at most
     GET /openapi.json          → the OpenAPI 3.1 document, in debug only
  2. middlewares of app.use     → the first one outermost: cors(...), throttle(...)
  3. Accept-Version: 1          → /users is /v1/users
  4. the path, in a tree        → 404, 405 with Allow, OPTIONS 204, HEAD runs GET; O(segments): a fixed text, then
                                  {id:int}, then {key:uuid}, then a text
  5. the middlewares of the route: the Deprecation of its version, those of its groups, then its own
  6. requireSession             → 401 with WWW-Authenticate, 403 for a cookie without X-CSRF-Token
  7. If-Match, If-None-Match    → on a write: 412 when the route does not compare them, 428 when it requires If-Match
     Idempotency-Key            → 400 without one on an idempotent route
  8. the input                  → the arguments of the handler, by their types: 400, 413, 415, 422 with every wrong field
  9. the handler                → inside the transaction of its key on an idempotent route
 10. the answer                 → {"data": ...}; 201 with Location, 202, 204; ETag, 304 with the headers of the 200;
                                  a logged 500 for a precondition that was declared and never compared
Any error → application/problem+json (RFC 9457): an HttpProblem as it says, an error of app.problems, a refusal of
  `domain` (409, 404, 422), a busy or lost database 503, any other a logged 500. `instance` is the id of the request.
```

## Coroutines

A handler is a `suspend` function in the coroutine of its request. A client that leaves cancels it, and so
does `WRITE_TIMEOUT`, a little before it ends, for a `503`: a transaction in progress rolls back, its query stops in the
database, and its connection goes back to the pool.

- What blocks, JDBC and the files, runs in `Dispatchers.IO`. `Database` limits it to `DATABASE_MAX_CONNECTIONS`: a query that
  waits for its turn holds no thread.
- The connection of a transaction is an element of the coroutine context. A table that was made when the API started
  writes in the transaction of the request that uses it, and a child coroutine is part of it.
- `app.replica` reads through a second `Database`, whose connections only read. It gives its queries back to the first one inside a
  transaction, or without a `DATABASE_READ_URL`.
- `Database.lend` gives the connection to a library that speaks JDBC, behind `LentConnection`: through it, the library
  neither stores nor closes anything itself, and the rollback of a write refuses the whole transaction. What its driver receives counts in `Weight` until the
  answer is sent; that of SQLite receives nothing, so its rows are not counted.
- `Room` keeps the connections and the bodies within a part of the memory: a process that has none left never answers again.
- `Weight` keeps there what the requests read of the database, until their answers are sent. A driver keeps every
  row before it gives the first one, so a query is counted in its socket as it arrives. A commit, a stop and `/ready` never are.
- `CancellationException` always goes on. `orbelCheck` refuses a broad `catch` or a `runCatching` that would keep it.
- `Server.stop()` closes the door, answers the requests in flight for `SHUTDOWN_TIMEOUT`, then closes the database.

## Two writes at once

`Table.update` and `Table.change` read the row with its lock (`SELECT ... FOR UPDATE`; SQLite takes the lock of the file with
`BEGIN IMMEDIATE`), run `check` then the rule, and write, in one transaction. The precondition of a request is that `check`: it
compares `If-Match` with the row as it is **under the lock**. Of twenty `PATCH` with the same `If-Match`, one gets `200`
and nineteen get `412` (`LostUpdateTest`, on the four databases).

`change<E>` answers a `Changed<T, E>`: `To(row)`, `Refused(error)` or `Missing`. The compiler asks for each case.

## A request sent twice

A route with `idempotent()` keeps its answers in the table `idempotency_keys`, that `orbel make migration idempotency`
writes. An API that has such a route and no such table does not start. A row is named by a hash of the account of the
session (or else of `Authorization`), the key, the method and the path as the router reads it: `/v1/orders/` and
`/orders` with `Accept-Version: 1` are the same one.

1. The claim stores the row, committed at once, for a lease of 60 seconds: the same request waits for the lock, or gets
   `409` with `Retry-After`, then the answer that was kept, with `Idempotent-Replayed: true`.
2. The handler runs in a transaction that holds the row. The answer is written there, beside what the handler writes: a
   crash leaves both or none.
3. An error, a `5xx` or a cancellation rolls all of it back and gives the key up. After a crash, the end of the lease does.

SQLite has one writer: the writes of a process pass in the order that they came (`Turns`), and leave the connections to the
reads. An idempotent route makes every other write wait. Prefer PostgreSQL for such an API.

## Modules

The table of [AGENTS.md](AGENTS.md) lists the packages of `src/main/kotlin/com/orbelhq/orbel/` and what each one holds. They are
flat, and `orbelCheck` refuses a cycle between two of them.

| What differs from the other cores              | Why                                                                                                                                                           |
| ---------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `exposed/`, an artifact of its own             | Exposed is a dependency of the projects that use it, not of the core, which only lends its connection                                                        |
| `gradle-plugin/`, with its own build           | A Gradle plugin is an artifact of its own. It lays a project out and runs `orbelCheck`; `check/` is the program that reads the sources                       |
| The list of the domains, written by the build  | Finding them in the classes needs reflection at the start. The compiler checks the list, and nobody edits it                                                 |
| The rules on the properties, `@Email`, `@Max`  | `@SerialInfo` annotations go in the descriptor that the compiler writes: no reflection reads them                                                             |
| `sealed interface Dialect`                     | A database is a closed list, that the compiler checks. The JDBC driver of PostgreSQL or MySQL is a line of the project                                        |
| A line has 140 characters at most              | The limit of the official style of ktlint, whose formatter breaks a signature by itself                                                                       |
| `Repeats`, an interface of `routing`           | `idempotency` implements it: `routing` would otherwise use `idempotency`, which uses `routing`                                                                |

## Extension points

- **A middleware**: `Middleware { exchange, next -> next() }`, given to `app.use`, a group or a route. To refuse a request,
  throw an `HttpProblem`.
- **A store of sessions**: a `SessionStore`, given to `app.sessionStore(store)`.
- **A counter of requests**: a `RateCounter`, given to `throttle`, that several machines share. `app.counter(name)` is the one of the
  database.
- **A log**: a `Logger`, in the `Config`.
- **Who sends a request**: an `Authenticator`, given to `requireSession`.

## What Orbel does not do, and why

Each line is a choice, the same in every language when it is about HTTP
([the common table](https://github.com/orbelhq/.github/blob/main/docs/architecture/REFERENCE-SCHEMA.md)). A proposal that
adds one of them starts by showing what changed in its reason.

| Left out                                           | Why                                                                                                                                                                      |
| -------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `406 Not Acceptable`, XML                          | There is one representation, JSON. RFC 9110 §12.4.1 lets a server send it whatever `Accept` says                                                                         |
| `Last-Modified`, `If-Modified-Since`               | An `ETag` says more: a date is precise to the second, and two changes in one second would look the same                                                                  |
| `Accept-Language`                                  | The messages are in English. A client shows its own text, from the `type` of a problem and the names of the wrong fields                                                 |
| JSON Patch (RFC 6902), JSON Merge Patch (RFC 7396) | The fields of the first are not those of the resource, and a `null` of the second removes one. A `PATCH` sends the fields that change                                    |
| An ORM, relations, lazy loading                    | A read that hides queries is slow without a sign of it. A join is written in SQL, with `database.query`                                                                  |
| A container that builds the objects                | `UserRoutes.kt`, or `OrderModule.kt`, calls the constructors: the compiler says what is missing, and a reader sees what depends on what                                  |
| Annotations that declare a route                   | They need a scan of the classes at run time. A route is a value, which the compiler checks                                                                               |
| A bus of events, an outbox                         | A use case calls another one. Work that must survive a crash is a [background job](#not-yet): until then, a queue behind a port                                          |
| HTML views                                         | An API answers JSON: a page belongs to the application that calls it                                                                                                     |
| TLS and HTTP/2 in the server                       | The proxy in front of the API speaks both                                                                                                                                |

## Not yet

What the other languages have and this version has not. Each one is a gap, not a choice:

- `POST /mcp`, `GET /docs` and `mcp()` on a route. Orbel keeps these two paths: `app.routes` refuses them.
- Forms and files (`multipart/form-data`): another type than JSON answers `415`.
- The commands `make api`, `version new`, `version deprecate`, `ai install`, `mcp`, `up`, `down` and `logs`; the type `date` of
  a field; `handler` and `tool` in `routes --json`.
- Background jobs: the module `Jobs`, its tables, its settings and the commands `orbel jobs`.
- `db reset`, `make seed`, and seeds without a line: `app.seeds(...)` in `bootstrap/App.kt` declares them.
- The field `origin` and the rest of the [common format of the log](https://github.com/orbelhq/.github/blob/main/docs/architecture/LOG-FORMAT.md).
- `orbelCheck` holds the layers and the roles of a domain, not yet the vague names and the 12 statements of a function. The complexity and the nesting of a lambda out of any function are not measured, its lines are.
