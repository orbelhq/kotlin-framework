# Contributing to Orbel for Kotlin

Thank you for helping. These rules keep the core small, predictable and easy for humans and AI agents to read.

## Your first contribution

You need no access to the organization: work on your own fork. A JDK 21 is enough: `./gradlew` downloads the rest.

```bash
# 1. Fork orbelhq/kotlin-framework on GitHub, then:
git clone https://github.com/<you>/kotlin-framework.git && cd kotlin-framework
git remote add upstream https://github.com/orbelhq/kotlin-framework.git
git switch -c fix/route-slug upstream/HEAD   # one branch per change, from the default branch

# 2. Install the git hooks once, work, then check
git config core.hooksPath .githooks
./gradlew check

# 3. One commit, then open the pull request against the default branch
git commit -m "fix(routing): accept dashes in slug parameters"
git push -u origin fix/route-slug
```

Keep your branch up to date with `git fetch upstream && git rebase upstream/HEAD`, then `git push --force-with-lease`.
Never merge the default branch into yours.

## Before you code

- Read [AGENTS.md](AGENTS.md): the limits, the architecture and what the review refuses.
- Bug: open an issue with a failing example on [orbelhq/php-framework](https://github.com/orbelhq/php-framework/issues),
  the tracker of every Orbel repository, or send a pull request with a failing test and its fix.
- New feature: open an issue titled `RFC: ...` there first. Orbel behaves the same in every language, so describe how the
  feature reads in each one.

## Definition of done

- `./gradlew check` passes.
- Tests cover the change.
- `CHANGELOG.md` is updated under `Unreleased`.
- One commit, following [Conventional Commits](https://www.conventionalcommits.org/). A code owner reviews it, then it is
  merged by squash.
