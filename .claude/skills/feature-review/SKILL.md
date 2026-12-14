---
name: feature-review
description: After finishing a feature, launch up to five read-only reviewers in parallel — Kotlin server, web (webapp/console/landing), KMP app, security and UI —, plus the insecure-defaults audit of `server/` when the server changed, then compile their findings into one prioritized list with severity, a proposed fix for each, and a verdict of "fix before shipping" or "can skip". Use when the user asks for a feature review, a pre-push review, or to "run the reviewers" on the current branch.
argument-hint: "[base-branch]"
---

# Feature review

Run this when a feature is finished and before the user commits or pushes it. It produces a decision aid, not code: specialist reviews merged into one list the user can prioritize from.

- **Do not fix anything while running this skill.** Fixing starts only after the user has chosen what to fix.
- **Git is the user's.** Only read it here: never commit, stash, branch or push.

## 1. Establish what changed

From the repo root:

- `git status --short` and `git branch --show-current`.
- **The base** is the argument if one was given, otherwise `origin/main`. Run `git fetch origin main` first if you can, and fall back to local `main` only when there is no remote. A stale base drags already-merged files into the review.
- **Review everything that differs from the base**, committed or not:
  - `git diff <base>...HEAD --stat`
  - `git diff --stat` (uncommitted)
  - `git ls-files --others --exclude-standard` (untracked)

  A feature that is entirely uncommitted is normal here (the user commits). Tell the reviewers so, and give them the uncommitted commands.
- **Note which areas changed:**
  - `server/` (and migrations under `server/src/main/resources/db/migration/`)
  - `webapp/`, `console/`, `landing/`
  - `composeApp/`, `core/`, `feature/`, `iosApp/`
  - `gradle/`, `.github/`, docs

  Ignore build output (`*/dist/`, `server/src/main/resources/{web,console,app}/`) except to note that a bundle was or was not rebuilt.

If nothing differs from the base, say so and stop.

Write yourself a short summary of the change: what the feature does, **which product lens it serves** (app = citizen in a disaster; web = coordinator), the design decisions, and the new endpoints, tables, env vars, screens and strings. Take it from the conversation if you built the feature in this session, otherwise from the diff. The reviewers start cold; this summary is what makes their reviews specific.

## 2. Launch the reviewers in parallel

Send all applicable reviewers in **one message** so they run concurrently. Every one is read-only.

| Reviewer | Agent type | Launch when |
|---|---|---|
| Server | `backend-expert` | anything under `server/` changed |
| Web | `frontend-expert` | anything under `webapp/`, `console/` or `landing/` changed |
| App | `kmp-expert` | anything under `composeApp/`, `core/`, `feature/` or `iosApp/` changed |
| Security | `security-reviewer` | always |
| UI | `ui-reviewer` | the change renders anything: a Compose screen or string, a web component, page or style, a new route |

If an agent type is not available in this session, use a general-purpose agent with the agent file's content (`.claude/agents/<name>.md`) plus the brief, and say so in the final report. Agents added after the session started are not picked up until it restarts.

Each brief must contain:

1. **Read-only, in the first line.** Do not edit, create, stage, commit or stash anything in the repo. Scratch files go in the scratchpad directory, never the repo.
2. **Where the change is and how to see it:** branch, base, and the exact git commands from step 1, including that some or all of it is uncommitted.
3. **The change summary** from step 1, with the paths of the new and most-changed files.
4. **A focus list specific to this change.** Do not send a generic checklist. Name the risky parts, for example:
   - the public response that might now carry a phone or coordinates
   - the new anonymous write and its rate limit
   - the paid call and its cap
   - the moderator action and its audit record
   - the new string missing from `values-it`
   - the screen that now needs location permission

   Tell each reviewer that `CLAUDE.md` is the rulebook and that the other reviewers exist, so it stays in its lane. When the change renders anything, the screens are the **UI reviewer's** lane, and the frontend/kmp briefs say so. The UI brief must:
   - list every screen and state the change adds or alters (dialogs, empty, loading, error, offline, permission denied, long labels, Beta country), with the route, tab or URL that reaches each
   - say which API answers to mock when no server runs, with realistic data
   - ask for WCAG 2.2 AA (contrast measured in light and dark), emergency usability, and copy in every shipped language
   - for web, ask it to view at 390px and 1440px; for Compose, to view on a running emulator or simulator if one is up, else review from code
   - ask it to say per screen whether it was viewed or only read
5. **Permission to verify.** They may run the existing tests and builds:
   - `./gradlew :server:test --tests "<class>"`
   - `./gradlew :core:domain:jvmTest`
   - `./gradlew :composeApp:compileKotlinJvm`
   - `npx tsc --noEmit -p . && npm run build && npm test` in a web project

   They should prefer verifying a suspicion to asserting it.
6. **The report format**, identical for all reviewers so the results merge cleanly:
   - severity
   - `file:line`
   - the defect in one sentence
   - a concrete failure or abuse scenario
   - verified (and how) or only plausible
   - NEW in this change, WIDENED by it, or INHERITED (with the `IMPROVEMENTS.md` id if it is already tracked)
   - a proposed fix in one or two sentences
   - then a short list of what was checked and found correct

### The insecure-defaults audit (when `server/` changed)

Right after sending the reviewers, while they work, run **`/insecure-defaults:audit server`** yourself from this session (the Skill tool, `insecure-defaults:audit` with args `server`). It sweeps for fallback secrets, default credentials, fail-open switches, weak crypto, permissive access and debug leakage. It runs as a workflow, and no subagent can start one, so the session running this skill does it.

- Run it whenever anything under `server/` changed; skip it otherwise. It reads the whole server, not only the diff.
- **Known, deliberate choices are not findings to fix.** Mark them INHERITED / by design:
  - the dev-only JWT secret default, which the production preflight refuses
  - CORS `anyHost()` when `ALLOWED_ORIGIN` is unset
  - the app gate disabled when `APP_CLIENT_KEY` is unset
  - SOS without a rate limit
- If the plugin is not installed, or the run does not complete, say so in the final report. A run that did not complete is not a clean result.
- It is read-only. Do not let it, or anything it suggests, change a file while this skill runs.

## 3. Wait

The reviewers run in the background and report back on their own; the audit, when it ran, is one more report. Do not predict, summarize or assume a result before its report arrives, and do not start fixing. If the user asks for status, say which reviewers have reported.

## 4. Compile one list

When every report is in:

- **The audit's findings join the table** under Area `Security`, finder "insecure-defaults". A finding in a file this change touched is NEW or WIDENED; anywhere else it is INHERITED. The same defect reported by `security-reviewer` too is one finding, found independently.
- **Merge duplicates.** Note that a finding was found independently, and prefer the report that verified it.
- **Reconcile disagreements** instead of hiding them. A measurement beats reasoning; say so.
- **Normalize severity** to four levels:
  - **Critical** — an SOS that can be lost or blocked; SOS location, phones or a secret exposed publicly; a moderation or authorization bypass; code execution in a user's or moderator's session; data loss.
  - **High** — a wrong result a person will act on in an emergency (wrong number, wrong place, wrong severity); a control that does not do what the feature claims; unbounded spend on a paid API; a denial of service an anonymous user can trigger.
  - **Medium** — a real defect with a limited blast radius or an unlikely trigger; a project convention from `CLAUDE.md` broken in new code; a WCAG 2.2 AA failure in UI the change adds or alters.
  - **Low** — polish, a test gap, a nit.
- **Give every finding a verdict:**
  - **Fix before shipping:**
    - any Critical or High
    - any verified correctness bug that is new or widened by this change
    - any new break of a `CLAUDE.md` convention a reviewer would reject the change for (layering, a migration edited, a string missing a language, colour-only meaning, a platform wrapper bypassed)
    - any WCAG 2.2 AA failure in new or altered UI
  - **Can skip:**
    - inherited problems the change does not make worse
    - low-impact findings
    - plausible-but-unverified ones with an unlikely trigger

    An inherited problem that defeats the purpose of the feature is **Fix before shipping** even though it is not new.
  - For every **Can skip** that is a real defect, say it should be logged in `IMPROVEMENTS.md` at the repo root (or name the item if it is already there).

Present the result in this order:

1. One sentence: how many findings, how many must be fixed, whether any reviewer found a blocker.
2. The table, most severe first:

   | ID | Severity | Area | Finding | Where | Origin | Verified | Proposed fix | Verdict |
   |---|---|---|---|---|---|---|---|---|

   - Area is `Server`, `Web`, `App`, `Security`, or the UI reviewer's `A11y` / `UX` / `Copy` / `Style`.
   - Keep each cell short: the finding as one plain sentence a reader understands without the code open, the fix as one sentence.
   - Put anything longer in a short note under the table, keyed by ID.
3. **What the reviewers confirmed is sound** — a few lines. It tells the user what they do not have to worry about.
4. **Decisions only the user can make** — findings whose fix has more than one reasonable shape or changes scope (or the lens). State the options and which one you recommend.
5. **Final note**, on its own line, exactly one of:
   - **Do not ship without fixing: `<IDs>`.** — then, separately, **Can skip: `<IDs>`** with one clause on why.
   - **OK to ship.** — when nothing is marked "Fix before shipping"; still list what can be skipped and logged.

Then ask which findings to fix. Do not start until the user answers.

## 5. After the user chooses

- Fix what was chosen, with tests (through the specialists if you are the `jefe-de-equipo`).
- Update `CLAUDE.md` when a documented fact changed.
- Add every skipped real defect to `IMPROVEMENTS.md` with a `file:line` reference (create the file if it does not exist), and delete any item a fix resolved.
- Tell the user what to commit; do not commit.
- If the fixes were substantial, offer to run the review once more on the result.
