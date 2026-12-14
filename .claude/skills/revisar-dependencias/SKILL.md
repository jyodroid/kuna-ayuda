---
name: revisar-dependencias
description: Review which of the project's dependencies can be updated and write a proposal, without updating anything. Reads every part (the npm folders webapp/console/landing, the Gradle catalog and wrapper, the actions the workflows use) on a throwaway copy of origin/main, sorts each update into minor/patch, major (with what it would need changed) and known holes, and saves the proposal outside the repository. Use every two weeks, when the user asks "what dependencies can we update", "review the dependencies", "revisa las dependencias", or for a dependency proposal. Never applies an update: that is /update-deps, on a branch of its own.
argument-hint: "[part, e.g. webapp]"
---

# Review dependencies (proposal only)

The read-only half of `/update-deps` (`.claude/skills/update-deps/SKILL.md`), meant to run every two weeks. It answers two questions: **what can we update, and what should we**. It changes nothing.

## Rules

- **Nothing in the repository changes.** No edit to a `package.json`, lock, catalog, workflow or doc. No `npm install`/`npm update` in the working tree. No branch, commit, stash or push. The working tree may hold a feature in progress, and it is never touched.
- Everything is read from a **throwaway copy of `origin/main`** in `$TMPDIR`, removed at the end. Adding and removing that temporary worktree is the one git write allowed, and it never touches the user's checkout.
- The proposal is a file **outside** the repository, plus the summary in the chat. Applying it is a separate step the user starts (see the end).

## 1. A clean copy of main

```bash
git fetch origin main
DIR="$(mktemp -d "${TMPDIR:-/tmp}/deps-review.XXXXXX")"
git worktree add --detach "$DIR" origin/main
```

Use `--detach`: a worktree on `main` itself would stop `git switch main` in the real checkout. Always remove it at the end (`git worktree remove --force "$DIR"`), including when the review fails half way.

An argument limits the review to that part.

## 2. Read what is outdated (inside `$DIR`)

The parts and how to read them are `/update-deps` steps 1 and 2. Follow those, with these differences:

- **npm** (`webapp/`, `console/`, `landing/`): `npm ci --ignore-scripts` in the copy (its `node_modules` is thrown away with it), then `npm outdated --json` and `npm audit --json`. Use Node 22, the version CI uses (`npx -y -p node@22 -- npm …` when the local one differs).
- **Gradle**: the versions in `gradle/libs.versions.toml` and the wrapper, against each repository's `maven-metadata.xml`.
  - Stable releases only.
  - Kotlin, Ktor, Compose Multiplatform, AGP and the like move as one key.
  - The comment in the catalog about keeping Compose Multiplatform aligned with navigation/lifecycle is a constraint: respect it.
  - Note any Flyway bump: it requires regenerating `server/src/main/resources/META-INF/services/org.flywaydb.core.extensibility.Plugin` (see `CLAUDE.md`).
- **Actions**: the `uses:` lines in `.github/workflows/*.yml`; find the newest `v<n>` with `git ls-remote --tags`.
- **Docker**: only if a `Dockerfile` exists.
- Do **not** run the projects' checks or try an update: that is the update's job, on its branch.

Sort each update as `/update-deps` does:
- **hole**: an audit finding or advisory. Urgent, whatever its size.
- **minor/patch**
- **major**
- **pinned on purpose**: an exact version with a comment, or a note in `CLAUDE.md`.

For each **major**, read its release notes or migration guide and write what this project would have to change (config, APIs it uses, the Node or Java it needs; CI is on Java 17), plus a size S/M/L.

Compare with the latest earlier proposal in the proposals folder (below). Mark what is **new since** then, and what that proposal listed that is still pending.

## 3. Write the proposal

File: `/Users/jyodroid/AndroidStudioProjects/kuna-revisiones-dependencias/<YYYY-MM-DD>.md`, beside the repository (create the folder if missing). In English:

1. **Summary**: how many updates of each kind, and the recommendation in one or two lines.
2. **Security holes**: package, severity, advisory, fixed in, and whether the fix is a major.
3. **Minor and patch**: per part, package and current → new. Low risk; proposed together.
4. **Majors**: `| # | Part | Package | From → to | What it needs changed | Size |`, most useful first.
5. **Pinned on purpose**: what and why, and whether the reason still holds.
6. **New since the last review** / **still pending from it**.
7. **How to apply it**: the block below, with the items proposed.

Then remove the worktree. Show the user the summary and the file's full path, and ask which items to apply: all minor + holes / also majors n, m / nothing.

## Applying a proposal (not part of this skill)

Only when the user says which items: `/update-deps` with the proposal's path. It needs a clean working tree on an up-to-date `main` and a branch `deps/<YYYY-MM-DD>` of its own, with nothing else on it.

In this project **the user does all git operations**. If the working tree has changes (a feature in progress), or the branch does not exist yet, stop and tell the user what to run.
