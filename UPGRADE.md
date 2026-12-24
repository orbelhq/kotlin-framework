# Upgrade guide

The versions `0.x` may break: each release says here what a project changes. `CHANGELOG.md` lists everything else.

## 0.1.0-alpha.3

- Behind a proxy, `TRUSTED_PROXIES` names it: otherwise all its connections count as those of one client.
- A query longer than 30 seconds needs a larger `DATABASE_TIMEOUT`.
- `Dialect.source` takes the `DatabaseConfig`, and `MigrationLock` a third statement.
