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
- **I8. `lane-guard` blocks some read-only commands** — `.claude/hooks/lane-guard.py`. Seen by the UI
  reviewer (quake-alerts review, 2026-12-16): `tr '>' '>\n'` read as a write into the repo, a
  `grep -c "\\\\'"` it couldn't parse, and a scratchpad redirect `k_$d.txt` inside a loop. Each blocked and
  had to be rewritten. Fix: treat a quoted `>` as an argument, and allow loop variables in a redirect whose
  directory is the scratchpad.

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
- **I9. No database test for the quake-alert lock and dedupe SQL** — `infrastructure/PostgresAlertLeader.kt`
  (`pg_try_advisory_lock` on a dedicated connection) and `QuakeAlertRepositoryImpl.findAlertedBetween`. Unit
  tests use a mocked JDBC connection and an in-memory repo. Fix: a Testcontainers Postgres test that runs two
  leaders (only one wins; closing its connection hands over) and the `findAlertedBetween` query.

## Web

- **I7. Phone links are under 24 px tall** — `webapp/src` cards with `tel:` links (WCAG 2.5.8 target
  size). Fix: give them `inline-block py-1` or a min height.

## App

- **I10. The theme leaves Material's default lavender outlines** — `composeApp/.../ui/theme/KunaTheme.kt`.
  `LightKunaColors`/`DarkKunaColors` set no `outlineVariant` or `surfaceContainer*`, so FilterChip borders and
  the nav bar use Material's purple-grey (`#CAC4D0` / `#49454F`), off-brand and faint (1.32:1 on
  `secondaryContainer`). The "Qué hacer ahora" buttons now set `BorderStroke(colorScheme.primary)` themselves,
  and the alert screen's "Abrir ajustes" is a filled `Button`.
  Fix: define teal-family neutrals for those roles in both schemes and check every chip and outlined
  button in light and dark.
- **I11. A leftover topic's intensity isn't re-checked on the phone** — `ui/alerts/QuakeAlertMessage.kt`
  (`alertMatchesSettings`). A topic left subscribed by a failed unsubscribe is filtered on receipt by
  country and distance, not by intensity: the app doesn't predict MMI. So after a FELT → VERY_STRONG change
  whose unsubscribe failed, lighter alerts for the same area can still show until the next successful sync.
  Fix: send the cell's predicted MMI per topic group, or port the intensity equation to `core:domain`.
- **I13. iOS can't drop a mismatched alert in the background** — `server/.../FcmAlertSender.kt`
  (`apnsAlert`), `iosApp/iosApp/PushBridge.swift`. iOS shows a visible push without running the app, so
  `alertMatchesSettings` only runs for an alert that arrives with the app open. A topic left behind by a
  failed unsubscribe (see I11) keeps delivering in the background until the next successful sync. The
  notification body also uses the feed's place ("30 km S of …", often in English) instead of Android's
  nearest city + distance from the user's area (it does say "tap to see what to do now" + the action). Fix: a Notification Service Extension (`mutable-content: 1`)
  that rewrites the text with the shared logic; dropping a notification needs Apple's
  `com.apple.developer.usernotifications.filtering` entitlement, requested separately.
- **I14. iOS re-subscribes at every launch** — `iosApp/iosApp/PushBridge.swift` (`didReceiveRegistrationToken`).
  FCM reports the token once per app start, not only when it changes, so `onTokenRefresh` →
  `resubscribe` runs each launch (one network call; offline it marks the topic unconfirmed until the next
  online sync). Fix: pass it to Kotlin only when the token changed (keep a hash in the device-only folder).
- **I15. Offline `enable` calls pile up in the iOS bridge** — `PushBridge.swift` (`waiting`). Each `enable`
  that hits the 10 s timeout leaves its callback in `waiting`; when APNs answers, one token request runs per
  entry (answers go to cancelled calls, ignored). Harmless. Fix: one token request, fanned out.
- **I16. iOS opt-out retried offline may wait its full timeout each launch** — `PushBridge.swift`
  (`disable`). If `deleteToken` needs the APNs token, which a later launch doesn't register (auto-init off),
  every sync could spend 10 s before failing. Untested: try opt-out offline, relaunch online, check that
  `pushEnabled` clears.
- **I17. Console test-alert cooldown resets on tab switch** — `console/src/App.tsx` (`AlertsPanel`). Coming
  back within 30 s re-enables the button; the server answers 429 with the right message. Fix: keep the
  last-send time in `sessionStorage`.
- **I18. A TestFlight build over a debug build keeps `quake_test`** — `ui/platform/PushMessaging.ios.kt`.
  The subscription belongs to the FCM token, which survives the reinstall, so a developer phone keeps
  getting the labelled tests. Fix: unsubscribe `quake_test` in release builds on `enable`.
