# AGENTS.md: Orbel Kotlin core

The single source of rules for every agent and every human. `CLAUDE.md`, `.github/copilot-instructions.md` and
`.cursor/rules/project.mdc` only point here.

This is the core of the Orbel framework for Kotlin (`com.orbelhq:orbel`, on the JVM 21). Application code never lives here:
it lives in a project started from the skeleton `orbelhq/kotlin`.

## Verify

| Task                                     | Command                                                         |
| ---------------------------------------- | --------------------------------------------------------------- |
| Everything, before declaring a task done | `./gradlew check`                                               |
| One step                                 | `./gradlew ktlintCheck`, `detektCheck`, `rulesCheck`, `test`    |
| One test                                 | `./gradlew test --tests '*TableTest'`                           |
| Format                                   | `./gradlew ktlintFormat`                                        |
| The tests on real databases              | `TEST_DATABASES="postgres://... mysql://..." ./gradlew test`    |
| Write the packages into a folder         | `sh scripts/bundle.sh <folder>`                                 |

`./gradlew check` runs ktlint, detekt, the rules of Orbel, every test, the tests of the rules, and refuses less than 100 %
of covered lines. CI runs the same command. `git config core.hooksPath .githooks` installs the git hooks. A task is finished
only when it passes; a step you could not run is reported as not run, with its cause, never as passed. A change of `data`,
`database`, `idempotency` or `session` also runs on PostgreSQL, MySQL and MariaDB, as the job `Database servers` does. Those
databases are emptied: never name one that holds anything.

## Limits (blocking)

| Rule                                                             | Limit     | Checked by                     |
| ---------------------------------------------------------------- | --------- | ------------------------------ |
| Cyclomatic complexity of a function                              | 5         | detekt                         |
| Lines of a function, without blank lines and comments            | 20        | `rulesCheck`                   |
| Parameters of a function or a constructor                        | 3         | detekt                         |
| Nesting of blocks                                                | 2         | detekt                         |
| Lines of a file / characters of a line                           | 300 / 140 | `rulesCheck`, ktlint           |
| `!!`, a caught cancellation, a cycle between two modules         | 0         | `rulesCheck`                   |
| `@Suppress` and every comment that turns a check off             | 0         | `rulesCheck`                   |
| Warnings of the compiler                                         | 0         | `allWarningsAsErrors`          |
| Covered lines                                                    | 100 %     | Kover                          |

- The parameters of the constructor of a `data class` do not count: they are data.
- The lines of a list of `routes { }` do not count: they declare, and decide nothing. A handler written inside counts as a
  function. Never split a list to fit.
- The limits hold for the tests too.

## Never

- A baseline, an exclusion, a raised limit, a lower coverage, a skipped test. There is no list of debt: the code starts
  within the limits and stays there.
- `lateinit`, a `var` that a request reaches, a singleton that holds a state, a lookup of a service by its name or its class.
- Reflection at run time: a type comes from `reified`, `typeOf` and the serializers that the compiler writes.
- A blocking call out of `Dispatchers.IO`; `GlobalScope`; `runBlocking` out of `testing` and of the hook that stops the process.
- Claim a file, symbol, API, CVE, metric or command that you did not observe in the repository or a real tool output.
- Weaken, delete or mock away a test so that it passes, or write code whose only purpose is to quiet a check.
- Dead code, a speculative abstraction, an interface with one implementation, a feature that the task did not ask for.
- Change `gradle-plugin/`, `.githooks/` or `.github/` without a reason that the pull request states.

## Architecture

[ARCHITECTURE.md](ARCHITECTURE.md) follows a request through the code. The sources are in
`src/main/kotlin/com/orbelhq/orbel/`, one package for each module, flat; the tests have the same packages.

| Module        | Holds                                                                                              |
| ------------- | -------------------------------------------------------------------------------------------------- |
| `codec`       | JSON, dates, digests and tokens. It uses no other module                                           |
| `domain`      | The refusals of a business rule and of a table, that name no status                                |
| `log`         | The lines of the log, in JSON, and what each line of a request carries                             |
| `filesystem`  | A folder that only the user of the process reads, whose files are written whole                    |
| `validation`  | The shape of a type, its rules, the errors of an input, its JSON Schema                            |
| `config`      | The settings of the environment and of `.env`, the trusted proxies                                 |
| `http`        | Requests, responses, problems, tags, preconditions, gzip: what HTTP says, without a server         |
| `cache`       | The results of slow work, in files that the processes of a machine share                           |
| `database`    | JDBC in coroutines, transactions, the three dialects, the migrations                               |
| `data`        | The tables of the models: pages, filters, unique fields, changes under the lock of a row           |
| `routing`     | The routes, the arguments and the answers of the handlers, the tree, the OpenAPI document          |
| `cors`, `throttle` | The two middlewares of Orbel                                                                  |
| `session`     | The sessions, by Bearer token or cookie, and their stores                                          |
| `idempotency` | The keys of the requests sent twice, kept in the transaction of their writes                       |
| `foundation`  | `OrbelApp`, `OrbelApi`, the server on Netty                                                        |
| `testing`     | The client of the tests                                                                            |
| `console`     | The command `orbel` of a project, and the templates of its domains                                 |

- `exposed/` is `com.orbelhq:orbel-exposed`, Exposed on the database of an API. The core knows nothing of it.
- `gradle-plugin/` lays a project out, writes the list of its domains and defines `orbelCheck`; `gradle-plugin/check/` is the program behind `rulesCheck`.
- Netty, Hikari and JDBC never show in a public signature, but for `Database.lend`, which gives a `java.sql.Connection` to a
  library that stores the models.
- `public` is what a project uses: `explicitApi()` asks for the word. An exported name cannot change in a minor release.
- A runtime dependency needs a reason that the pull request states.

## Code

- Kotlin idioms first: values that do not change, `data class`, `@JvmInline value class` for an id, `sealed` for a closed list,
  expression bodies, extension functions, `require` for what a caller did wrong.
- A null has a meaning that its type says. An error that a caller handles is a value of a sealed type; one that stops the
  request is an exception.
- Names say the role. A KDoc comment says what the code cannot, in one or two sentences.
- The critical paths, routing, parsing, serialization, allocate nothing that `build()` can prepare.
- Security by default: a limit on every size that a client sends, values in the parameters of a query and never in its text,
  names of tables and columns quoted by the dialect, problems that leak nothing.
- The tests check a behaviour, on a real database and a real socket where there is one. A system failure is reached through
  what the code already takes, never through a hook added for the tests.

## Parity

The cores of all languages share one design and one contract on the wire:
[the reference schema](https://github.com/orbelhq/.github/blob/main/docs/architecture/REFERENCE-SCHEMA.md). A version differs
only where its language asks for it. Share the concept, write native Kotlin: never translate the code of another core.

Code, comments and messages are in English. Commits follow Conventional Commits; a pull request holds exactly one commit.

## Before you hand back

1. Reread your diff: over-engineering, dead code, useless comments, vague names.
2. Run `./gradlew check` and read its whole output.
3. Fix each failure at its cause, without a change of a rule or a test.
4. Report facts: what you verified, what failed, and what you could not run, with the reason.
