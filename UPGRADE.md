# Upgrade guide

The versions `0.x` may break: each release says here what a project changes. `CHANGELOG.md` lists everything else.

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
