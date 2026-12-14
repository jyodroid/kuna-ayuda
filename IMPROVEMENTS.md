# Improvements backlog

Real defects a review found and deliberately left for later. Each has where it lives and what would fix it.
Delete an item when a fix lands.

## Security

- **I1. `lane-guard` write-fence bypasses** — `.claude/hooks/lane-guard.py` (`write_targets`, `strip_env`,
  `check_bash`). Still allowed (verified by piping payloads, review 2026-12-14):
  - `pushd DIR && echo > relative`: only `cd` is followed.
  - `echo PATH | xargs touch`: `strip_env` drops `xargs`.
  - `find … -delete` / `-exec`.
  - `git -c alias.ci=commit ci`: an inline alias hides a blocked subcommand.
  - Braces with `..` (`server/{../CLAUDE.md,x}`).
  - Loop / `read` variables (`for f in …; do touch $f`).
  - Symlinks created in the same command.
  - Writers by flag: `curl -o`, `tar -C`, `unzip -d`, `sort -o`, `cp -t`.
  - `python3 -c`.

  Fix: block those forms; longer term, fence the reviewer lane with the permission/sandbox layer rather
  than a text heuristic ("a seat belt, not a sandbox").
- **I2. A paid key without its monthly cap only warns in production** — `config/SecurityPreflight.kt:48-54`,
  `services/UsageLimiter.kt:44-56`. An unset `ANTHROPIC_MONTHLY_LIMIT` is unlimited; the only brake is 5
  requests/min per IP. The cap also counts calls, not cost, so an `ANTHROPIC_MODEL` override to a pricier
  model keeps the same cap. Fix: make it fatal in production (like `JWT_SECRET`) or default to a finite cap
  — a behaviour change, so set the cap in Heroku first.
- **I3. Check once how Heroku appends to several `X-Forwarded-For` lines** — `config/ClientIp.kt`. The code
  assumes the router's hop is the LAST entry across all lines. Verify on a staging app by sending two
  lines and logging `realClientIp()`.

## Server

- **I4. A fact-check that failed is never retried for that text** — `services/ResourceBoardService.kt`
  (`entryFor`). A failed search now gives its unit back and is cached as `checked = false`, but nothing
  reads `checked`: a cache hit doesn't re-run the fact-check, so that post never gets its note. Fix: on a
  hit with `checked = false` and fact-check configured, run it and update the cache entry.
- **I5. A billed call can be refunded on a late network fault** — `ai/AnthropicClient.kt:117-119`. An
  `IOException` while reading the response (after Anthropic processed it) maps to `AnthropicCallException`
  and the unit is released. Not attacker-triggerable; rare. Fix: keep the unit when the request body was
  already sent.
- **I6. No database test for the atomic spend-cap SQL** — `infrastructure/repositories/ApiUsageRepositoryImpl.kt`.
  The conditional `UPDATE … WHERE count < limit` and the guarded `release` are only exercised through
  fakes. Fix: a Testcontainers test with concurrent reserves against Postgres.

## Web

- **I7. Phone links are under 24 px tall** — `webapp/src` cards with `tel:` links (WCAG 2.5.8 target
  size). Fix: give them `inline-block py-1` or a min height.
