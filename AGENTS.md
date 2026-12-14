# Agent Instructions for spotify-control

This file is the single source of truth for all coding agents (Claude Code, Codex, Copilot, Gemini/Antigravity, ...). Tool-specific files (`CLAUDE.md`)
only import or point to it. Keep everything an agent needs to know in this repository (here or under `docs/`), never only in a local agent memory.

## Agent Environment

- **JDK 25** (Temurin) is required.
- **`GHCR_PAT`** must be set: a GitHub token with `read:packages`, used by `settings.gradle.kts` to resolve the release-notes plugin, `quarkus-outbox` and the
  starter libraries from GitHub Packages (`maven.pkg.github.com`). Without it, Gradle fails at configuration time. In GitHub Actions it comes from the repository
  secret `GHCR_PAT`; in cloud agent environments set it as an environment variable; locally `GHCR_PAT=$(gh auth token)` works.
- The `@claude` GitHub Action (`.github/workflows/claude.yml`) and the Copilot coding agent (`.github/workflows/copilot-setup-steps.yml`) prepare exactly this
  environment.

## Build & Test Commands

```bash
# Run full build (includes tests and static analysis)
./gradlew build

# Run tests only
./gradlew test

# Start application in dev mode (live reload)
./gradlew :application-quarkus:quarkusDev
```

## Green Build Requirement for PRs

**Every PR must have a green CI build before merging.** Follow these rules:

- **Never use `[no ci]`** in commit messages to bypass CI. All commits to a PR branch must be validated by CI.
- **Run `./gradlew build` before pushing** to verify the build, tests, and static analysis all pass.
- **CI must be green** on the PR branch before requesting or completing a merge into `main`.
- If CI fails on a PR, fix the underlying issue — do not skip CI.
- **Exception for time-limited agent sessions:** see "Running Gradle in Time-Limited Agent Sessions" below — the full local `./gradlew build` is replaced by scoped commands plus watching CI in that context.

## Running Gradle in Time-Limited Agent Sessions

This applies whenever a single command execution is time-limited (e.g. the Claude Code GitHub Action, whose Bash tool has a hard execution ceiling of a few minutes per call). A full multi-module `./gradlew build` (all modules, tests, static analysis) can exceed that ceiling, and gets killed at an inconsistent point from run to run — do not rely on it in this context.

- **Never background a Gradle invocation** (no `run_in_background` / async execution). A build that keeps running after its tool call is considered "timed out" produces results that cannot be trusted or awaited.
- **Scope the build to the module(s) you touched** for a fast, reliable local signal, e.g. `./gradlew :module-name:test` or `:module-name:compileKotlin` instead of the whole-repo `build`.
- **Push the branch and open the PR**, then rely on this repository's `Java CI/CD with Gradle` workflow (triggered automatically on push) as the authoritative full-build gate. Poll with `gh pr checks` (short, non-blocking calls) to confirm it goes green rather than reproducing the whole build locally.

This supersedes the general "run `./gradlew build` before pushing" rule above only in these time-limited contexts; a normal local developer session with no such execution ceiling should still run the full build.

## Agent Briefing (local Windows sessions)

Facts agents otherwise spend many tool calls rediscovering — read this instead of searching:

- **Run Gradle via `./scripts/gradle-scoped.ps1 <tasks...>`** (e.g. `./scripts/gradle-scoped.ps1 :domain-impl:test`). It sets `JAVA_HOME` to the Temurin 25 JDK in `~/.jdks`, takes the GitHub Packages credentials (`GITHUB_ACTOR`/`GHCR_PAT`) from `gh auth token`, and prints one line on success or only the failures (full log in a temp file). Plain `./gradlew` fails locally without those variables.
- **Modules:** `domain-api`, `domain-impl`, `adapter-in-http-frontend` (JAX-RS resources, Qute templates under `src/main/resources/templates`, texts in `src/main/resources/messages/*_en.properties`), `adapter-in-http-metrics`, `adapter-in-outbox`, `adapter-in-scheduler`, `adapter-in-starter`, `adapter-out-config`, `adapter-out-mongodb`, `adapter-out-outbox`, `adapter-out-scheduler`, `adapter-out-slack`, `adapter-out-spotify`, `application-quarkus`.
- **Native image:** classes bound untyped to Qute templates must be listed in `QuteTemplateDataConfig.kt` (`@TemplateData(target = ...)` in `adapter-in-http-frontend`), otherwise properties are only "not found" in native mode. Explicit enum `.name` navigation in templates needs `EnumTemplateExtensions.kt` in the same module.
- **Line endings:** working copies are checked out with CRLF (`core.autocrlf`), commits are normalized to LF. Edit files with the Edit tool instead of string-replace scripts that assume `\n`.
- **Output size:** read files with an offset/limit or `grep -n` instead of whole, and filter command output (e.g. `gh pr checks` instead of full run logs).

## Formatting

All code must follow the formatting rules in `.editorconfig`. The most important rules for Kotlin:

- **2-space indentation** (not 4), no tabs
- **LF line endings**
- **Max line length:** 180 characters
- **Insert final newline** in every file

Always format new and edited files according to `.editorconfig` before committing.

## Documentation

- **Architecture:** [docs/arc42/arc42.md](docs/arc42/arc42.md)
- **Architect role guidelines:** [docs/coding-guidelines/role-architect.md](docs/coding-guidelines/role-architect.md)
- **Backend developer role guidelines:** [docs/coding-guidelines/role-backend-developer.md](docs/coding-guidelines/role-backend-developer.md)
- **Frontend developer role guidelines:** [docs/coding-guidelines/role-frontend-developer.md](docs/coding-guidelines/role-frontend-developer.md)
- **Test engineer role guidelines:** [docs/coding-guidelines/role-test-engineer.md](docs/coding-guidelines/role-test-engineer.md)

## Logging

### General principles

- **Log at INFO only for meaningful state transitions** — scheduled job triggers, explicit user actions (rebuild, sync enqueue), and non-trivial outcomes (new data persisted, catalog enriched). Do not log routine adapter operations (every repository save/delete/upsert).
- **No per-item or per-poll logs at INFO** — operations that fire on every poll cycle (e.g. playback fetch every ~30 s) or for every individual record during a batch/backfill must not produce INFO output. Remove such log statements entirely rather than downgrading to DEBUG.
- **Repository adapters do not log** — the domain layer already provides context-rich logs for every meaningful operation. Adapter-level save/persist/update logs duplicate this without adding value and must not be added.
- **Guard-clause exits are silent** — early returns triggered by "user not found", "playlist not active", and similar expected guard conditions must not emit WARN or INFO. These are normal control flow in a single-user system.

### Names, not IDs

Whenever a human-readable name is available on the domain object being logged, include it alongside the ID:
- Tracks: `'${item.trackName}' by ${item.artistNames.joinToString()} (${item.trackId.value})`
- Artists: `'${artist.artistName}' ($artistId)`
- Albums: `'${album.title ?: albumId}' ($albumId)`
- Playlists: `'${playlist.name}' ($playlistId)`

Do not add a database lookup solely to obtain a name for a log message.

### What to keep at INFO

| Pattern | Example |
|---------|---------|
| Scheduled job triggers one meaningful outcome | `"Running scheduled playlist sync"` |
| Explicit rebuild / resync initiated | `"Rebuilding playback data"` |
| New catalog entity synced with name | `"Synced album '${title}' ($id): ${n} track(s)"` |
| Outbox pagination completed | `"Completed all pages for playlist '${name}' ($id)"` |
| Batch rebuild summary | `"Enqueued daily aggregations from $from to $to"` |
| User-visible state change | `"Updated sync status for playlist '${name}' ($id) to $syncStatus"` |

## Creating GitHub Issues

When creating GitHub issues (e.g. when breaking down work or filing follow-ups):

- **Splitting larger work:** When a larger piece of work is broken down into multiple smaller, individually releasable issues, give all of them a shared title prefix and a counter suffix, e.g. `Import UI Redesign (1/4)`, `Import UI Redesign (2/4)`.
- **Releasable in isolation:** Every issue must be releasable on its own — it must not depend on other open issues being merged first to be safely shippable.
- **No labels:** Never add labels to issues and never create labels in the repository. Classify via a title prefix instead, e.g. `Idee: ...` for ideas that are
  not yet a task.

## Pull Requests & Merging

- Always branch from and target `main`. Never stack PRs on top of other PR branches: the pipeline only builds releases and deploys from `main`, so a PR merged into
  another feature branch silently never ships.
- Merging is done by the maintainer. Only merge yourself when explicitly asked to ("merge when green"): wait for CI with `gh pr checks <n> --watch --fail-fast`,
  then `gh pr merge <n> --squash --delete-branch`. Never change repository settings (e.g. auto-merge) to get a PR merged.

## Documentation Rules

- ADRs and architecture docs are self-contained: never name or link other projects or repositories, even if an idea was inspired by one. Describe decisions as
  motivated by this project's own needs.
- Never write secrets, tokens, passwords or local machine paths into files, commits, issues or PRs.

## Release Note Snippets

**A snippet is mandatory for every branch, even for purely internal changes** (only exception: dashboard-only branches, see below). The `releasenotesGenerate` Gradle task (part of `./gradlew build`) fails the build with `Missing release notes snippets, failing build!` on every branch except `main` and `dependabot/*` if no snippet file exists. "Only include user-facing or dependency changes in release notes" (below) governs the *content* you write inside the snippet, not whether the file itself exists — it is never a reason to skip creating it. For a change with no user-visible effect, still add a `bugfix`-type snippet with a short, generic description (e.g. "Added internal groundwork for an upcoming feature. No visible changes yet.").

**Snippet filename:** `docs/releasenotes/snippets/{branch-last-segment}-{type}.md` where `{type}` is one of `bugfix` or `feature`.

**Dashboard-only changes:** A branch that only changes files under `monitoring/grafana/` needs no snippet. The CI path filter skips build and release for it and only provisions the dashboards, so the snippet would just wait for the next release. Keep such branches free of other changes, otherwise the full build and release run.

**Snippet content:** Briefly describe what was changed or added on the branch. Each line should follow the pattern `* Description of the change.` Feel free to use multiple short lines, describing the change without technical detail. Only include **user-facing or dependency changes** in release notes. Do not add implementation details, refactoring notes, or internal structural changes (e.g. package renames, build task additions).

**Type selection:** Use `feature` for new user-facing functionality. Use `bugfix` for fixes and chore/internal changes (e.g. refactoring, configuration restructuring, dependency updates).

## Task Completion

A task is only complete once:
1. The relevant tests/checks for the module(s) you touched are green (see "Running Gradle in Time-Limited Agent Sessions" for the execution mode), and the regular CI workflow on the pushed branch is green or at least running.
2. Changes are committed and pushed.
3. A pull request is open via `gh pr create` — check first with `gh pr list --head <branch>` whether one already exists for the branch; if so, use `gh pr edit` / a normal push instead of opening a second one.

Never end a task with "PR still to be opened" as an open item, and never end silently after a partial change. If a step fails (e.g. `git push` or `gh pr create`), retry (e.g. with a different branch name); if it still fails, state the failure and the reason explicitly in a comment. If, after investigation, no code change turns out to be needed, say so explicitly in a comment instead of ending without any response.

## Incremental Commits

Don't wait until the very end and bundle everything into one commit: commit and push after each self-contained step. As soon as the first meaningful commit is pushed, open a draft pull request (`gh pr create --draft`) and keep updating its description as work progresses; only take it out of draft once everything is done. This way, even an interrupted run leaves a visible trace instead of ending without one.
