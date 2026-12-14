---
name: update-deps
description: Update the project's dependencies on this machine instead of through bot pull requests. Finds every part (npm folders, Gradle version catalogs, Dockerfiles, the actions the workflows use), lists what is outdated and what has a known hole, applies the minor and patch updates part by part with that part's checks passing, and proposes each major version on its own with what it needs changed. Use when the user asks to update, upgrade or refresh dependencies, check for outdated packages or vulnerable ones, or "do what Dependabot did".
argument-hint: "[part, e.g. webapp | proposal path]"
---

# Update dependencies

There is no Dependabot here, by choice. It opened a pull request for every major version too
(Tailwind 3 → 4, Vitest 4 → 5), and those fail CI by nature: a major version needs code changed,
which a bot cannot do. This skill does the same job locally, where the checks run before anything
is committed and a major version comes with its migration.

Run it after `/revisar-dependencias` (every two weeks, read-only) has written a proposal and the user
has said which of its items to apply, and when a security advisory names a dependency of this project.
An argument limits the run to that part; a proposal's path
(`/Users/jyodroid/AndroidStudioProjects/kuna-revisiones-dependencias/<date>.md`) limits it to the
items the user chose from it — skip step 2's search and apply exactly those.

## 0. Before anything

- **In this project the user does all git operations.** Do not branch, commit, stash or push.
  Check instead: `git status --short` must be empty and the current branch must be a fresh
  `deps/<YYYY-MM-DD>` made from an up-to-date `main`. Otherwise stop and tell the user exactly what
  to run (`git switch main && git pull --ff-only && git switch -c deps/<YYYY-MM-DD>`).
- **The branch holds the dependency updates and nothing else**: no feature work, no unrelated fix,
  refactor or doc. Only what an update itself requires goes with it (a code change a major needs, the
  Flyway `Plugin` service file a Flyway bump needs, a version note in `CLAUDE.md`). A problem noticed
  on the way is reported, not fixed here.
- **Node**: 22, the version CI uses (`.github/workflows/ci.yml`). When `node --version` differs, run
  npm through it: `npx -y -p node@22 -- npm …`. **Java**: CI builds on 17.
- Nothing is pushed, merged or deployed without the user's yes.

## 1. Find the parts

From the repository root, ignoring `node_modules`, `build` and `.gradle`:

| Part | Found by | Updated in |
|---|---|---|
| npm | every `package.json` with a `package-lock.json` beside it | `package.json` and the lock |
| Gradle | every `gradle/libs.versions.toml`, and `gradle/wrapper/gradle-wrapper.properties` | the catalog; the wrapper with `./gradlew wrapper --gradle-version <v>` |
| Docker | every `Dockerfile` | the `FROM` tags |
| Actions | `uses:` in `.github/workflows/*.yml` | the `@v<n>` of each |

Each part's checks (from `CLAUDE.md`):

- `webapp/`, `console/`: `npx tsc --noEmit -p .`, `npm run build`, `npm test` (`npm run build` alone
  does not type-check).
- `landing/`: `npx tsc --noEmit -p .`, `npm run build`.
- Gradle catalog: `./gradlew :server:test`, `./gradlew :core:domain:jvmTest`,
  `./gradlew :core:data:testAndroidHostTest`, `./gradlew :composeApp:compileKotlinJvm`,
  `./gradlew :composeApp:assembleDebug`, and `:composeApp:linkDebugFrameworkIosSimulatorArm64` when
  Xcode is available. After a Flyway bump, also check the fat jar migrates a fresh DB (`CLAUDE.md`,
  "Flyway + fat jar").

Run them **before**
updating anything: a part that already fails is reported and left alone, so a failure later is
known to come from an update.

## 2. See what is outdated

- **npm**: `npm ci`, then `npm outdated --json` and `npm audit --json`. `npm outdated` gives
  `current`, `wanted` (the newest the range allows) and `latest`.
- **Gradle**: for each version in the catalog, the newest stable release in its repository's
  `maven-metadata.xml` (Maven Central:
  `https://repo1.maven.org/maven2/<group as path>/<artifact>/maven-metadata.xml`; Google's:
  `https://dl.google.com/android/maven2/<group as path>/<artifact>/maven-metadata.xml`; a Gradle
  plugin: `https://plugins.gradle.org/m2/<id as path>/<id>.gradle.plugin/maven-metadata.xml`).
  Skip alpha, beta, RC, `-dev` and milestone versions. Keep together the libraries that share a
  version key (Kotlin, Ktor, Compose): they move as one.
- **Docker**: the same image with the newest tag of the same variant (`-alpine` stays `-alpine`, a
  JDK stays on its major unless the project's Java version moves too).
- **Actions**: `git ls-remote --tags https://github.com/<owner>/<repo>` for the newest `v<n>` tag.

Sort every update into:

- **Minor and patch**: applied in step 3, all of one part together.
- **Major**: never applied in this step. For each one, read its release notes or migration guide
  and write down what this project would have to change (config files, APIs it uses, Node or Java
  it needs). Proposed in step 4.
- **A known hole** (`npm audit`, an advisory): applied first, whatever its size; when the fix is a
  major version, say so and it goes with the majors, marked as urgent.
- **Pinned on purpose** (an exact version with a comment, or a note in `CLAUDE.md` or
  `IMPROVEMENTS.md` saying why): left, and named in the report.

## 3. Apply minor and patch, one part at a time

- **npm**: `npm update --save` (raises the ranges in `package.json` to what is installed, within
  the major), then raise by hand any exact version that has a newer minor or patch. Then
  `npm install` once more so the lock agrees, and `npm audit` again.
- **Gradle**: edit the catalog's versions; then the part's build and tests.
- **Docker** and **Actions**: edit the tag; Docker is checked by building the image when Docker is
  available (`docker build`), otherwise say it was not checked.

Then the part's checks. When they fail, find the update that broke them (put the part's
updates back half at a time), leave that one out, and keep the rest; the one left out is reported
with the error, like a major.

Do not commit. Per part, write the commit the user should make: the files, and the message
`Update <part> dependencies` with the list of what moved in the body.

## 4. Propose the majors

One table, most useful first:

| # | Part | Package | From → to | What it needs changed | Size |
|---|---|---|---|---|---|

Size is S, M or L. Ask which to do. Each one chosen is done on its own, with the checks passing and
the project's docs (`CLAUDE.md`) changed with it, and handed to the user as its own commit (and,
when it is L, suggest its own branch).

## 5. Report

1. What moved, per part, and the commits for the user to make.
2. What was left out and why: a failing update, a pinned version, a major not chosen.
3. Holes still open, if any.
4. The checks that were not run (no Docker, no Xcode) and why.

Pushing and opening a pull request are the user's; CI runs the same checks there.
