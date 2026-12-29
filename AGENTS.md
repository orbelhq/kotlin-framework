# Write the core of Orbel for Kotlin

This repository is the core: the difficult work that people who build an API never see. It is not the
[skeleton](https://github.com/orbelhq/kotlin) that they receive. These rules have no exception. When one of them blocks
you, stop and say so: it changes for everyone, or not at all.

## Never invent
- The rules of Orbel 4.0 decide what the core does, and your task names those that it builds. What they do not say does
  not exist: ask. If you cannot read them, ask.
- Open the source or the official documentation before you use a function, an option, an RFC or a package. Never write
  one from memory.
- Say what you ran and what it answered. What you did not run is "not checked", never "it works".
- Do what was asked, and nothing more: no option, no hook, no file "for later".

## The limits
The CI refuses what goes over, in the code and in the tests. The way out is a better design: the tricks of the last
column are refused too, by the CI or by the reader.

| Limit | When you reach it | Never |
| --- | --- | --- |
| 3 parameters; 7 to create an object | Name the value that groups those that go together, or split the function by responsibility | A `Map` of named fields, a `vararg`, a context parameter that hides one, a `var` set before the real call |
| 20 lines in a function | Name one of its steps after what it does | `part1()` and `part2()`, two statements on one line |
| 2 levels of nesting | Send the abnormal case out first, or name the inner block | The same nesting hidden in closures |
| 10 paths, cognitive complexity of 15 | A `when` on a sealed type, a lookup by key, or one function for each case | A long condition moved to a variable |
| 200 lines in a file | It has two reasons to change: the second gets its own file | A file or a parent that only holds the rest |
| 120 characters in a line, comments and texts included | Put each argument on its own line, name a part of it, or write a shorter sentence | A name cut short |

A `data class` has no limit of fields. Blank lines and comments do not count towards the length of a function or a file.
A lambda counts with the function that surrounds it.

No `@Suppress`, `!!`, `ktlint_` in `.editorconfig`, baseline, local configuration or skipped test. A warning of the
compiler is an error.

## Where things go
- What a project can use is `public`, and nothing else. The rest is `internal`, and the compiler closes it.
- `src/main/kotlin/` has one folder per capability, without the common root package, `com.orbelhq.kernel`.
- `domain` is what the business of a project uses. It knows only Kotlin: no database, no HTTP, no clock, no chance, and
  nothing else of the core.
- The others are `action`, `routing`, `validation`, `http`, `persistence`, `jobs`, `security`, `observability`,
  `files`, `notifications`, `container`, `extension`, `config`, `command`, `testing`. A new one is a decision: ask.
- `src/main/resources/db/kernel/` holds the tables of the core, `src/test/kotlin/` its tests, and
  `gradle/libs.versions.toml` the versions of the packages.
- Each folder has its own errors. Outside `domain`, no class extends a refusal of the business, such as `Conflict`. A
  folder uses another one only when the list in the tests allows it. The first pull request with code adds that list.
- The core knows no business, and never the skeleton.
- Kotlin and the JDK first, then a well-known package, then our code. A new package is a decision: ask.

## Design
| Principle | Here, it means |
| --- | --- |
| Single responsibility | You can say what a class or a file does in one sentence, without "and" |
| Open/closed | A new database or provider is a new class behind the same interface, not one more `if` in five files |
| Liskov substitution | A class keeps every promise of its interface: no "not supported", no caller that asks which one it has |
| Interface segregation | A caller receives only the methods that it calls |
| Dependency inversion | The constructor receives what it needs. No `object` holds a state, and nothing reads a global |
| Don't repeat yourself, single source of truth | A rule, a number or a name is written once. The rest reads it |
| Rule of three | Two pieces that look alike may stay apart. The third time, name what they share |
| Keep it simple | You can follow a request from its route to the database by reading the code |
| You aren't gonna need it | An interface has two implementations today, or hides what is outside. Otherwise it is a class or a function |
| Separation of concerns | SQL stays in `persistence` and the stores, HTTP in `http` |
| Law of Demeter | A method talks to what it holds, not to `a.b().c()` |
| Tell, don't ask | The object that has the data decides. Do not read its state to decide for it |
| Command-query separation | A method changes something or answers. Never both, unless atomicity needs it: say why |
| Composition over inheritance | One level of inheritance at most, never an `open` class "just in case". A top-level function before a class that would hold nothing |
| Least privilege | Everything is `private`, then `internal`, until somebody needs it. What a project can call is small, and listed |
| Fail fast | A wrong setting stops the start. A wrong value is refused where it enters. No error is swallowed |
| Least astonishment | The name says everything that the method does, side effects included |
| Boy scout rule | Leave the code that you touch cleaner. The rest goes in another pull request |
| No premature optimization | Choose the right algorithm first. Any other speed-up comes with a measure, before and after |

## Cost
- Know the cost of what you write, in time and in memory, for `n` rows or `n` fields. Look up by key rather than search
  a list inside a loop: O(n), not O(n²).
- A number of queries never depends on a number of rows. Read together what is used together.
- Nothing grows without a limit: a list has a maximum, a large set is read in batches, a cache has a size and an end.
- What only depends on the code, such as routes, is computed once, at the start.
- A function that reads rows has a test that counts its queries with 10 and with 1,000 rows, and finds the same number.
  When a cost is not linear and cannot be, a comment gives it and says why.

## Kotlin
- The [coding conventions](https://kotlinlang.org/docs/coding-conventions.html) and the
  [API guidelines](https://kotlinlang.org/docs/api-guidelines-introduction.html) decide. Write Kotlin, never PHP or Java
  in Kotlin.
- `val` first, `data class` for a value, `@JvmInline value class` for an identifier, `sealed interface` for a state, a
  refusal or an event. A `when` on a sealed type has no `else`: the compiler then shows each place to change.
- A `null` is said by the type, and handled where it enters with `?.`, `?:` or `requireNotNull`. A value that comes from
  Java has its type written.
- `operator` for a true calculation, such as two amounts. A scope function, `let` or `apply`, only when it reads better
  than a name.
- No `Any` that travels, no cast that nothing checked. No `Double` for an amount, and an addition that goes over the
  limit is refused.
- Catch the exception that you can handle, never `Exception`. Throw one of your own, with its `cause`.
- What is opened is closed with `use`. A thread or a coroutine has an owner, an end and a limit of time.
- No reflection for each request: read the types once, at the start.
- Methods of the same theme follow each other in the class, and each family has one theme. No file only holds the
  extensions of a class. This never excuses a class that is too big: that one becomes several classes.
- SQL is a fixed text, and each value a parameter. It runs on SQLite, MySQL and PostgreSQL.
- The process serves many requests: nothing shared keeps something of one of them.

## Names and comments
- Plain English, whole words: `quantity`, not `qty`. A boolean reads as a question: `isPaid`. The same thing has the
  same name everywhere.
- No name is invented. Take the first word that fits: the one of a standard, then of the language, then of the business
  (here, the words of DDD), otherwise a common word that says what the thing does. Replace a name that nobody
  understands without opening the code. A name that a project writes or receives never changes without a decision: ask.
- Never Manager, Helper, Util, Common, Misc, Data, Impl, Base, even when a standard uses the word, nor a number that
  separates two versions.
- A number that means something is a constant with a name. A condition with several parts is a function with a name.
- No parameter that is true or false and chooses what a function does: write two functions, each with its name.
- A file reads from top to bottom: the most important first, then what it calls.
- The code explains itself: no comment by default, in the tests too. Before you write one, look for a better name. Keep
  it only for a reason that the code cannot show, and that a reader would get wrong without it. It is one short, precise
  sentence, in plain and correct English.
- Kotlin wants one sentence of KDoc on each name that a project can use: it says what the name does not. Nothing on what
  is `internal`. No documentation file that nobody asked for.

## Tests
- Write the test first, and see it fail for the right reason. A corrected bug keeps the test that shows it.
- A test names the behavior: `` `refuses an expired token` ``. It checks what the caller sees, not how it is done.
- Test both sides of a limit, and the failure: a lost connection, a duplicate, two calls at once.
- A test checks one thing, and needs no other test before it. Every line of the code is run by a test, and the CI
  refuses the others. A test that checks nothing only hides them.
- Never change a test to make it pass, unless the rule itself changed. Then say it.

## Check
With Java 21, [osv-scanner](https://google.github.io/osv-scanner/installation/), and the
[shared checks](https://github.com/orbelhq/.github) next to this repository:

```bash
git clone https://github.com/orbelhq/.github ../.github
../.github/checks/kotlin/check --fix
../.github/checks/coverage kotlin
```

Correct the cause of the first refusal, then start again until `check: OK`. A tool cannot judge the rest, so read your
own diff before you give it:

1. Can a line, a comment, a class or a parameter go away without losing anything?
2. Does each name, method, package and RFC really exist? Where did you see it?
3. Does each principle above hold? Name the one that you doubt.
4. What does it cost with 1,000 times more rows?
5. Did you go around a limit instead of improving the design?
6. Is each new name clear alone? Give the new names, without the code, to an agent that does not know your work, and ask
   what each one does. Replace a name that it gets wrong.

Then say what changed, what you ran, and what remains uncertain. Merging and publishing belong to a maintainer.
