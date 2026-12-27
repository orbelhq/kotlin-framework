# Upgrade guide

The versions `0.x` may break: each release says here what a project changes. `CHANGELOG.md` lists everything else.

## 0.1.0-rc.1

In a domain in layers, the folder `http/` becomes `interfaces/`. A flat domain changes nothing, and the API runs as before. For each
domain in layers, here `orders`:

1. `git mv src/main/kotlin/orders/http src/main/kotlin/orders/interfaces`
2. In the sources and the tests, `orders.http` becomes `orders.interfaces`, in the lines `package` and `import`.
3. `./gradlew ktlintFormat` puts the imports in order, and `./orbel check` names the folder that is left.

`infrastructure/http/`, for the client of another API, keeps its name.

## 0.1.0-alpha.12

`./orbel check` refuses more code; the API runs as before. Where it now says no:

- `Created(app.database)`, or `of(app.database)` with `import app.posts.PostService.Companion.of`, in the routes, a module or
  `bootstrap/`: give `app` to the constructor of the service, or of an adapter in `infrastructure/`.

## 0.1.0-alpha.11

`./orbel check` refuses more code; the API runs as before. Where it now says no:

- `app.table(...)` or `app.database.query(...)` in the routes, a module or `bootstrap/`: move it to the service, or to an adapter in
  `infrastructure/`, that receives `app`. `DatabaseSessions(app.database)` stays.
- `val table = app.table(...)`, or a constructor with `val app: OrbelApp`: add `private`, or drop `val`.
- `fun find(id: UserId) = table.find(id)` in a service: write what it gives, `: User`, or make it private.
- A file of another name than its role that the routes or a controller use to read the tables, such as `UserSearch.kt`: call it from the service.
- A class `UserController` in `UserService.kt`: move it to `UserController.kt`.
- A service that uses HTTP or a response: give back the model, and let the controller make the response of it.
- A class of `infrastructure/`, a response or a controller of another domain: call the service of this domain.
- A middleware of `bootstrap/middleware/` that knows a domain: move it to the folder of the domain, and give it to its routes.

## 0.1.0-alpha.7

- `dialect.upsert(emptyList())` becomes `dialect.keepsExisting`. MySQL counts one row for it whether the row is new or not: to do
  something once for each id, create the row and catch `TakenValue`.

## 0.1.0-alpha.6

- What the requests read of the database at the same time has a limit, an eighth of the memory of Java. In a container, Java takes a
  quarter of the memory by itself: `JAVA_OPTS=-XX:MaxRAMPercentage=50` gives it half, as the `Dockerfile` of a new project does.
- A route that reads a large export at once answers `503` beyond this limit: make it a command, or read it in pages.

## 0.1.0-alpha.4

- An alert on the message `internal error` also watches `outage`, and one on `response cut after WRITE_TIMEOUT`, `no answer in time:
  WRITE_TIMEOUT`.
- A handler that needs the last two seconds of `WRITE_TIMEOUT` needs a larger one.

## 0.1.0-alpha.3

- Behind a proxy, `TRUSTED_PROXIES` names it: otherwise all its connections count as those of one client.
- A query longer than 30 seconds needs a larger `DATABASE_TIMEOUT`.
- `Dialect.source` takes the `DatabaseConfig`, and `MigrationLock` a third statement.
