# CLAUDE.md

Guidance for Claude Code when working in this repository.

## Project overview

**Kuna Ayuda** (user-facing display name; the repo, package `com.jyodroid.kunasismoayuda`, modules and
DB names stay `kunasismoayuda`/`kuna-sismo-ayuda`) is a disaster-relief resource network, starting with
earthquakes and prioritizing affected regions. It is **multi-country** — **Colombia (CO)**, **Indonesia (ID)**, **Spain (ES)**, **Italy (IT)** and **Peru (PE)** —
with a first-run country picker (persisted) and a country switcher on the Overview tab. **Colombia is the
focus country (2026-12-14)**: the others are **trial countries** — `Country.beta = true` (core/domain,
required on every entry, guarded by `CountryDataTest`; `beta` in webapp `content/countries.ts`, guarded by
`countries.test.ts`) → an **"En prueba" / "Trial" / "Uji coba" / "In prova"** label (plain words, not
"Beta") in the picker/switcher (under the name, so it never squeezes at large font), a one-line
explanation ABOVE the picker options, and — on the **community lists only** (Red de ayuda, Lost & Found,
"A salvo"; app `ui/CommunityNotice`, web `components/CommunityNotice`, shown in the populated, **empty and
error** states — in the app's empty/error views it comes AFTER the message + Retry, inside the scrollable,
FAB-clear `ui/CenteredState` whose live region covers only the status) — a line that there are no local moderators yet, so **removing false or abusive content may
take longer** (deliberately not "review": Lost & Found, "A salvo" and manual board posts are never
reviewed). The one step that does wait on a moderator, the paste-and-classify preview, carries its own
trial line (`classify_beta_notice`: approval may take longer). The lists also carry an "unverified, confirm
before donating money or sharing your data" note in **every** country, Colombia included. No global banner. The picker order is
`Country.pickerOrder(suggested)`: Colombia first, then the device suggestion. It is a Kotlin Multiplatform monorepo:

- **Client** — Compose Multiplatform app targeting **Android, iOS, and Desktop (JVM)**. Shows a
  live, region-prioritized earthquake feed + an active-**wildfire** feed (second hazard) + a MapLibre
  help-points map for the **selected country**;
  localized ES (default) / EN / **Bahasa Indonesia** / **Italian** (device-locale driven).
- **Backend** (`:server`) — a **Ktor** server (JVM) that aggregates earthquake data from upstream
  sources (SGC primary for CO, USGS fallback/primary elsewhere), normalizes it, and owns moderated
  data (shelters/acopios, help & SOS requests) plus push fan-out in later milestones.

**Two product lenses (decided 2026-09-14 — steer features by this).** The mobile/desktop **app** and the
public **web app** (`webapp/`, `/app`) serve **two different users**: the **app = the citizen/victim
lens** (someone who may be *in* a disaster — my location, the nearest help, quick, accessible,
offline-friendly), and the **web app = the coordinator/analyst lens** (someone *analyzing* the situation,
not necessarily on-site — hazards-on-a-map, charts, all-the-data). Practical rules that follow: the
**mobile map is help-centers-only + location-first** (nearest-to-me, country fallback; hazards live in
the Overview bubbles + fires list, never on the app map); **charts / hazards-on-a-map / analyst views are
web-only.** When adding a feature, ask *which lens* — don't assume parity between the two. (See the
`project_kuna_product_lenses` memory.)

**Multi-country design:** the client sends `?country=CO|ID|ES|IT|PE` on `GET /api/quakes`, `/api/shelters`
and `/api/board`; **the server owns the quake bounding box** (`upstream/CountryBBoxes`) and filters
shelters/board by a `country` column. **The client owns the per-country region lists** (major cities)
in `core/domain` (`ColombiaRegions`/`IndonesiaRegions`/`SpainRegions`/`ItalyRegions`/`PeruRegions`, dispatched by `CountryRegions.of`)
used for affected-place logic + map centering, plus the `Country` enum (code, localized names, flag,
map centroid/zoom). The chosen country persists via `core/data` `settings/CountryStore` (okio JSON,
per-platform path in `settings/SettingsStorage.*`; in-memory fallback). The **Guide** (emergency
channels + the mental-health line in the tips) and the **SOS "call" number** are country-specific too,
driven by `core/domain` `CountryEmergency` (verified per-country numbers — CO 123/119/132/144/192;
ID 112/110/113/119/115/129 + SEJIWA; ES 112/061/091/062/080/024 + Cruz Roja; IT 112/118/115/113/1530
+ Telefono Amico; PE 105/116/106/115 + Línea 113 opción 5); Colombia-only community
tips (IG handles, local animal foundations) are hidden for other countries. SOS stays **global** (emergency,
responder-facing) — it has a `country` column but the responder view isn't scoped yet. GDACS/ReliefWeb
**ingestion is still Colombia-only** (feeds the disasters tables, not the quake feed).

The client's build structure and convention plugins were ported from the `chatApp` KMP template; the
`:server` config/structure mirrors the `herrajes-el-paisa` Ktor backend.

## Commands

```shell
# Backend
./gradlew :server:run                 # run the Ktor server on :8080 (also serves the landing at /)
./gradlew :server:shadowJar           # fat jar -> server/build/libs/server-all.jar
./gradlew :server:stage               # Heroku deploy hook (builds the fat jar)
./gradlew :server:test                # server tests (Testcontainers -> needs Docker)
./gradlew :server:buildLanding        # rebuild the Vite landing -> server/src/main/resources/web (needs Node)

# Client
./gradlew :composeApp:run             # run the Desktop (JVM) app
./gradlew :composeApp:assembleDebug   # build Android debug APK
./gradlew build                       # full build across all targets

# Library modules use the Android KMP library test layout:
./gradlew :core:domain:jvmTest        # quake use-case tests live here now (core/domain/usecase)
./gradlew :core:data:testAndroidHostTest
```

iOS: open `iosApp/iosApp.xcodeproj` in Xcode (the Compose framework is named `ComposeApp`).

Dependencies (`gradle/libs.versions.toml`, the `landing/`, `webapp/` and `console/` npm folders, the
workflows' actions) are updated on this machine with `/update-deps`: minor and patch with the checks
passing, each major version proposed with what it needs changed.

### Local database setup (backend)
The server needs Postgres only when a DB is configured (`DATABASE_URL_KUNA` or `DB_PASSWORD_KUNA`;
otherwise it runs and `/api/*` return empty). Config comes from **project-scoped** env vars
(`DbEnvParser`) so a generic `DATABASE_URL` exported for another project can't hijack it:
- Database `kuna_sismo_db`, role `kuna_user` (local dev password `kunapass`). One-time create:
  `psql -d postgres -c "CREATE ROLE kuna_user LOGIN PASSWORD 'kunapass';"` then
  `psql -d postgres -c "CREATE DATABASE kuna_sismo_db OWNER kuna_user;"`
- `DATABASE_URL_KUNA=postgres://kuna_user:kunapass@localhost:5432/kuna_sismo_db` (Heroku-style URL)
  takes precedence; else it falls back to the local `kuna_sismo_db`/`kuna_user` with `DB_PASSWORD_KUNA`.
  Flyway applies `V1–V3` on first run. Set both in `~/.zshrc` so gutter "run main" runs get them.
- The committed **`.run/Server.run.xml`** ("Server" config) also sets `DATABASE_URL_KUNA` (and
  `FIRMS_MAP_KEY`) explicitly, so they work from the run dropdown even before a shell/IDE restart — a
  Dock-launched IDE does NOT inherit `~/.zshrc`, so any env the local `:8080` server needs (e.g. the
  FIRMS key for `/api/fires`) must be set here too, not only in the shell profile.
- **Migration discipline:** never edit an already-applied `V*.sql` (Flyway checksum mismatch) — add a
  new `V{n}__*.sql`. In early dev, recreating `kuna_sismo_db` is fine. (Migrations are at `V24`:
  `V10__multi_country.sql` adds a `country` column to `shelters`/`resource_posts`/`sos_reports`
  (default `'CO'`, indexed); `V11__seed_id_es_points.sql` seeds real official ID/ES help points;
  `V12__search_and_photos.sql` adds `photos` (image `bytea`) + `search_reports` (Lost & Found pets +
  people) tables; `V13__sos_handled.sql` adds `handled_at`/`handled_by` to `sos_reports` for the
  responder attended/notified lifecycle; `V14__board_contact.sql` makes `resource_posts.contact_phone`
  nullable and adds `contact_email` (opt-in contact on board posts); `V15__board_owner.sql` adds
  `resource_posts.owner_secret` for device-gated resolve; `V16__seed_it_points.sql` seeds real official
  Italian help points — Croce Rossa Italiana HQ + committees, Protezione Civile, Vigili del Fuoco — in
  Rome and the seismic Apennine/southern cities, mirroring `core/domain ItalyRegions.kt`;
  `V17__factcheck_and_usage.sql` adds `resource_posts.fact_check` (Google Fact Check note) + the
  `api_usage` (monthly spend-cap counter) and `classify_cache` (memoized classify+fact-check result)
  tables; `V18__seed_pe_points.sql` seeds real official **Peruvian** help points — INDECI, Cruz Roja
  Peruana (national + filiales), CGBVP (bomberos) — in Lima and the seismic capitals, mirroring
  `core/domain PeruRegions.kt`. `V19__admin_audit_and_accounts.sql` — see the oversight-console note.
  `V20__collection_points.sql` adds a `collection_points` TEXT (JSON array of `{name,address,hours}`) to
  `resource_posts` **and** `classify_cache` for the classified-post **drop-off/collection points** feature.
  `V21__risk_flags.sql` adds `risk_flags` to `resource_posts`/`classify_cache`. `V22__sos_safe_name.sql`
  adds `display_name` to `sos_reports` (with a `(country,status,created_at)` index) for the public "I'm
  safe" reassurance list. `V23__quake_alerts.sql` adds the quake-alert decision/dedupe log; `V24` a partial
  `(country, origin_time)` index on its sent rows for the duplicate lookup.)
- **Flyway + fat jar (FIXED):** the shaded fat jar (`:server:shadowJar` → `java -jar`, the
  `:server:stage`/Heroku path) previously applied **0 migrations** — Flyway 11 registers its SQL
  resolvers + the config extensions that define the `V__`/`R__`/`U__` naming via
  `META-INF/services/org.flywaydb.core.extensibility.Plugin`, and flyway-core (27 entries) +
  flyway-database-postgresql (3) each ship one. Shadow's service-file merge collapsed them to
  postgres-only, so `ResourceNameParser` had no prefixes and rejected every migration ("N SQL migrations
  … did not follow the filename convention"). Fix: we ship the **fully-merged list** at
  `server/src/main/resources/META-INF/services/org.flywaydb.core.extensibility.Plugin` (30 entries) and
  `shadowJar { mergeServiceFiles { exclude("org.flywaydb.core.extensibility.Plugin") } }` so that file is
  packaged verbatim, not overwritten. `ServiceLoader` dedupes provider names, so local `:server:run`
  (which also sees the dependency copies) is unaffected. Verified: the fat jar applies V1–V13 on a fresh
  DB. **If the Flyway version changes, regenerate that file** (union of both jars' Plugin service files).
  `FlywayInitializer` also passes its own classloader explicitly.
- **`ANTHROPIC_KUNA_API_KEY`** (optional): enables the board's paste-and-classify endpoint. Model defaults to
  **`claude-haiku-5-5`** at `effort: low`, `max_tokens` 4000, with its **own 25 s request timeout**
  (`REQUEST_TIMEOUT_MILLIS` — the shared client's 10 s is too short for a thinking model, and it must stay
  under Heroku's 30 s router timeout so a slow call returns OUR JSON 503, not the router's HTML H12) (`AnthropicClient.DEFAULT_MODEL`; override with `ANTHROPIC_MODEL` — note an override doesn't bump `PROMPT_VERSION`, so cached results from the previous model are still served). Without it,
  `POST /api/board/classify` returns a clean `503`; the rest of the server runs normally.
- **Heroku stack: `heroku-26`** (Ubuntu 26.04, supported to April 2031; upgraded 2026-12-14). Nothing in
  the repo pins the stack: `system.properties` asks for `java.runtime.version=17` (supported on heroku-26;
  its *default* would be 25, so keep it explicit), and the root `Procfile` runs the shaded jar, which binds
  `$PORT` via `application.yaml`. The switch takes effect on the next deploy (CI's deploy job).
- **`FIRMS_MAP_KEY`** (optional): a free NASA FIRMS Area-API key enabling the dense active-fire **point**
  feed on `GET /api/fires`. Without it FIRMS is disabled and the endpoint falls back to keyless GDACS
  wildfire events (coarser); the server runs normally either way.
- **`FIRMS_SENSORS`** (optional): comma list of FIRMS products to query in parallel and merge; default
  `VIIRS_NOAA20_NRT,VIIRS_NOAA21_NRT` (S-NPP NRT stopped publishing 2026-11-02).
- **Quake push alerts — phase 1 (dry run)** (`services/QuakeAlertService` + `config/QuakeAlerts.kt`, plan
  2026-12-14). NOT early warning: public feeds publish minutes after the shaking, so this is a rapid,
  conservative "strong quake near you" alert. Every 60 s it polls `QuakeAlertFeed`s (USGS today, with its
  `reviewed` status; SGC + EMSC later) over the country bbox +3°, and an event alerts only if ALL gates
  pass: fresh ≤10 min · M ≥4.5 · predicted **MMI ≥ IV within 300 km** for some cell (`QuakeIntensity` =
  Allen, Wald & Worden 2012, hypocentral form) · confirmed (reviewed, a 2nd feed, or M ≥6) · once per
  quake — by id, by a USGS **alias** (`properties.ids`: the reviewed solution's new id lists the automatic
  one) or as a same-quake duplicate of an already-SENT record (`findAlertedBetween`: across sources ±2 min,
  ±0.5 M, ±50 km; within ONE source only ≤20 s, ±0.3 M, ≤10 km, because two USGS ids are normally two
  real quakes — a foreshock and its mainshock can be 1 min/40 km apart). A sent copy wins over the event's
  own never-sent SKIP row; a smaller duplicate never rewrites the sent record. Re-alerts only on an
  **upward** ≥0.5 revision (compared with a 1e-9 tolerance: 8.2−7.7 is 0.4999… in doubles) — UPDATE, sent
  under the FIRST record's id (so it replaces that notification) with `update=1` only to topics the first
  alert reached; topics it newly reaches get a first alert. A **downward** revision is recorded, never
  pushed; a capped UPDATE keeps the record's ALERT/UPDATE decision. Targeting is by
  FCM **topic per 0.5° cell + the user's device-local settings** (`QuakeAlertGrid`:
  `quake_<CC>_<lat>_<lon>_i<4|5|6>_d<50|100|200|300>`), so the server stores no locations; the client
  builds the SAME names. Each cell is judged at its **centre** (distance + MMI; ±~39 km for anyone in it),
  never its nearest edge, which would over-alert by up to a whole cell (decided 2026-12-16) — except the
  **epicentre's own cell, judged at distance 0** (an M4.8 under Cali would otherwise read "not felt"). Every evaluated
  event ≥M4.0 goes to **`quake_alerts` (V23)** with decision + failed gates + max MMI + feed latency
  (`first_seen_at − origin_time`) — the tuning data. Env: **`QUAKE_ALERTS_MODE`** `off|dryrun|live` (unset ⇒
  dryrun, which never sends; anything else fails CLOSED to off), `QUAKE_ALERTS_COUNTRIES` (default `CO`;
  only codes `CountryBBoxes.CODES` knows, others dropped with an error),
  `QUAKE_ALERTS_FRESH_MINUTES`, `QUAKE_ALERTS_MIN_MAGNITUDE`, `QUAKE_ALERTS_SOLO_MAGNITUDE`,
  `QUAKE_ALERTS_MAX_PER_HOUR` (circuit breaker, default 3/country/h). **Phase 2 (Android, 2026-12-15):**
  `QUAKE_ALERTS_MODE=live` + **`FCM_SERVICE_ACCOUNT`** (the service-account JSON, secret) → `FcmAlertSender`
  (FCM HTTP v1, self-signed RS256 JWT → OAuth token via the java-jwt already on the classpath; topics
  combined 5 per `condition`; **data-only** high-priority messages, TTL 15 min, collapse_key = event id).
  `live` without a valid credential **or without a database** (dedupe must survive restarts) falls back to
  DRY_RUN with an error. One token exchange per alert; `QuakeAlertSender.send` returns a `SendResult`. A
  send that delivered nothing (token refused, every message failed) is recorded as NOT sent (SKIP, reason
  `send failed: …`, not counted against the cap), so the next tick retries it while it's still fresh; a
  partial failure stays sent with a `partial send` reason. **Only one process sends:** with a DB, `AlertLeader` =
  `infrastructure/PostgresAlertLeader` holds `pg_try_advisory_lock` on a dedicated connection (freed when
  the dyno dies), so two dynos or a Heroku preboot overlap never both send; a follower's tick is a no-op;
  a lock-check error fails closed. That connection has `connectTimeout`/`socketTimeout`/`tcpKeepAlive`
  (a half-open socket would otherwise hang the poll), and a process that lost the lead and can't retake it
  for 10 min logs an ERROR (a ghost session may hold the lock, and then nobody sends). The hourly-cap ERROR logs once per trip, and a capped event keeps
  "hourly cap" in its reason. `POST /api/alerts/test` (**super-admin**, audited as `ALERT_TEST` only when
  FCM accepted it; 502 when FCM refused it, 429 within 30 s of the last, 503 unconfigured) sends a "PRUEBA" alert to `quake_test`, which **only debuggable builds** subscribe to.
  Client: `core/domain QuakeAlertSettings` (defaults off · 200 km · STRONG/MMI V; `topic()` mirrors the
  server byte-for-byte; the area carries **its own country** `countryCode` — a chosen city's, or
  `countryAt(lat,lon)` = nearest known city for device location — so browsing another country never moves
  the alerts; **`ALERT_COUNTRIES` = `{CO}` mirrors the server's `QUAKE_ALERTS_COUNTRIES`** — an area
  elsewhere gets no topic and the screen says "aún no disponibles en <país>" (`SyncResult.NOT_AVAILABLE`);
  adding a country on the server needs an app release adding it there), `core/data QuakeAlertSettingsStore` (device-local `quake_alerts.json` + the subscribed topic,
  unconfirmed topics, whether push was ever enabled; `update {}` is the atomic read-modify-write every
  writer uses, so a late location fix can't undo a user's change), `core/data QuakeAlertInbox` (the alerts
  this device received, ≤20 / 7 days: a tapped notification carries only the event id and is read back
  from here, so another app can't open a made-up quake), `ui/alerts` (`QuakeAlertSubscriptions.sync`
  keeps exactly one topic; the wanted topic is subscribed FIRST, then the old one dropped, then at most
  one stale unconfirmed topic per sync (offline, each call can take its 10 s timeout → FAILED, retried
  next sync); switching to device location keeps the previous area until a fix replaces it; opt-out
  deletes the token AND the Firebase installation ID if push was ever enabled — last, and again on the next
  sync while a stale topic remains — and a never-opted-in device never touches FCM;
  `alertMatchesSettings` drops on receipt an alert of another country or beyond the chosen distance, e.g.
  from a topic a failed unsubscribe left behind; settings screen `ROUTE_QUAKE_ALERTS` from the Guide's
  "Alertas de sismo" row (it says "en pausa", on `tertiaryContainer` + a warning icon — red stays for SOS —
  when notifications aren't allowed: the permission, the app's notifications, or just the alert channel
  blocked), with "Restablecer valores recomendados", "Abrir ajustes" when permission is denied (allowing it
  there turns alerts on, as the user asked), re-checked on resume;
  `QuakeAlertDeepLink` → quake detail, which leads with `ui/quakes WhatToDoNowCard` for quakes < 24 h and
  always when opened from an alert; its "Centros de ayuda cercanos" opens the location-first Map and
  locates the user even if the Map was opened before),
  `ui/platform PushMessaging` (expect/actual; Android = Firebase Messaging, iOS/desktop = unsupported for
  now). Android: `KunaApp` (Application — contexts + Koin, since an FCM message can wake the process with
  no Activity), `push/KunaMessagingService` (builds the localized notification, titled neutrally "Sismo · M5.8"
  since the user may have chosen "Sentido"; drops it unless `alertMatchesSettings`; re-subscribes in
  `onNewToken` on a process scope, not FCM's thread), `push/QuakeAlertNotifier` (the HIGH channel is
  created on opt-in / first alert, not at startup; `NEW_TASK|SINGLE_TOP|CLEAR_TOP`), `MainActivity` opens a
  tapped alert only on a fresh launch (`savedInstanceState == null`, not from Recents) and then strips the
  id, so a rotation/theme change doesn't replay it (the inbox read runs on `KunaApp.processScope`, and a
  malformed extras bundle just opens nothing), **Android backup excludes `quake_alerts.json` + the inbox**
  (`res/xml/data_extraction_rules.xml` + `backup_rules.xml`: a restored phone would otherwise say "on"
  while subscribed to nothing), `composeApp/google-services.json`,
  manifest auto-init **off** until opt-in, no Analytics, `POST_NOTIFICATIONS` asked only when enabling.
  **No FCM token is ever sent to the server.** **Phase 3 (iOS, 2026-12-17):** Kotlin/Native can't call the
  Firebase iOS SDK, so `ui/platform PushMessaging.ios.kt` defines `IosPushBridge` (enable/disable/subscribe/
  unsubscribe, each answering once through a `PushDone`), implemented in Swift by `iosApp/iosApp/PushBridge.swift`
  (`FirebasePushBridge` + the `AppDelegate`, wired via `@UIApplicationDelegateAdaptor`). Every Firebase line
  sits under `#if canImport(FirebaseMessaging)`, and the bridge is installed only when
  `GoogleService-Info.plist` is in the bundle; no bridge ⇒ `isSupported = false` ⇒ the Guide row stays hidden.
  `Info.plist`: `FirebaseMessagingAutoInitEnabled = NO` (no token before opt-in) and
  `FirebaseAppDelegateProxyEnabled = NO` (the delegate hands Firebase the APNs token). iOS can't run app code
  for a push in the background, so the server adds an **`apns` block** (`FcmAlertSender.apnsAlert`): a visible
  alert with `title-loc-key`/`loc-key` + args (magnitude cut to one decimal like the app's `formatMagnitude`,
  the feed's place; the body adds "tap to see what to do now" + the aftershock action), filled in by iOS from
  `iosApp/iosApp/Localizable.xcstrings` (ES/EN/ID/IT, keep in step with the Android `alert_notif_*` strings),
  `apns-expiration` = the same 15 min, `apns-collapse-id` = event id (hashed if over 64 bytes), `interruption-level: time-sensitive`, `thread-id` `quake_alerts`/`quake_test`. **Tray (`ui/alerts QuakeAlertTray`,
2026-12-17):** real alerts and tests stack in separate groups (iOS `thread-id`; Android `setGroup` + a silent
group summary); two quakes stay two notifications (never cleared on tap — a second strong quake must not
hide), and each time the app comes to the front (Android `MainActivity.onStart`, iOS `didBecomeActive`)
alert notifications delivered over 1 h ago are removed (the quake stays in the feed + inbox).
  Android ignores that block. Consequences: `alertMatchesSettings` runs on iOS only for an alert arriving
  with the app open (`IosPush.shouldPresent`, from `willPresent`); in the background the topic alone decides
  (IMPROVEMENTS I13) — so a failed unsubscribe is NOT forgotten: the old topic goes to the unconfirmed set and
  a later sync retries it (both platforms). A tap is trusted from the payload (`IosPush.onAlertTapped`; only APNs delivers to the
  app's notification delegate, unlike an Android intent). Permission: `UNUserNotificationCenter`, answered
  asynchronously, so `NotificationPermission.refresh` (common) is what `rememberNotificationsGranted` calls
  on resume (the settings screen also feeds `request()`'s answer into the same state). `IosPush.onLaunch()`
  (from `didFinishLaunching`) starts Koin before the first frame (an early token refresh would otherwise be
  lost), primes the permission answer, runs `QuakeAlertSubscriptions.reconcileAtLaunch`, and re-registers
  APNs only for an opted-in device. **`reconcileAtLaunch` (Android `KunaApp` too):** Firebase keeps its
  auto-init flag in preferences a backup restores, while our state isn't restored; if Firebase is on
  (`PushMessaging.isActive`) but we never opted in, the token + installation are deleted. `core/data deviceOnlySettingsDir()` keeps `quake_alerts.json` + the inbox out of backups
  (iOS: Application Support/device-only, marked excluded on the folder; if that fails, in memory, never
  Documents). Xcode setup (one-time, by hand):
  the `firebase-ios-sdk` package (product FirebaseMessaging) + the Push Notifications and Time Sensitive
  Notifications capabilities; the APNs `.p8` key uploaded to Firebase.
  Tests: `QuakeIntensityTest`, `QuakeAlertGridTest`, `QuakeAlertServiceTest`, `FcmAlertSenderTest`,
  `PostgresAlertLeaderTest`, `UsgsIdsTest`, `QuakeAlertSettingsTest`, `QuakeAlertSettingsStoreTest`,
  `QuakeAlertInboxTest`, composeApp `QuakeAlertsTest`. The privacy policy (`landing/privacy.html`) names
  Firebase Cloud Messaging; the public Firebase API key in `composeApp/google-services.json` is allowlisted
  in `.gitleaks.toml` **by its exact value** (not by path, so a service-account JSON saved there is still
  caught), and `.gitignore` ignores `*firebase-adminsdk*.json` / `*service-account*.json`.
- **`FACT_CHECK_API_KEY`** (optional): a free Google **Fact Check Tools API** key. When set, the board
  paste-and-classify flow also searches the pasted text for matching fact-checks and attaches a
  moderator-facing note (`resource_posts.fact_check`, shown in the moderation queue) — a *signal*, never
  an auto-reject. Unset ⇒ no fact-check note; classification still works.
- **Spend caps** (`services/UsageLimiter`, this is a personally-funded project): **`ANTHROPIC_MONTHLY_LIMIT`**
  and **`FACTCHECK_MONTHLY_LIMIT`** are per-feature **monthly** call caps. Unset/blank ⇒ unlimited; `0` ⇒
  disabled; `N>0` ⇒ N calls/UTC-month; **anything else (`1,000`, `500/mo`, `-1`) fails CLOSED to `0`** with
  an error log (a typo must not silently remove the cap), and the preflight warns when a paid key is set
  without its cap. When the cap is hit, `POST /api/board/classify` returns **429**. The Anthropic unit is
  **reserved atomically BEFORE the paid call** (`UsageLimiter.reserve` → a conditional `UPDATE … SET
  count = count + 1 WHERE count < limit`, so concurrent requests can't all slip under the cap) and is
  **given back** (`release`) only when the call provably wasn't billed — a non-2xx/transport failure
  (`AnthropicCallException`), out of credits, no key — so a bad key can't burn the budget. Everything else
  keeps it: success, a billed failure (refusal / `max_tokens` truncation / malformed answer / timeout — the
  `BilledAnthropicFailure` exceptions), an unexpected error, a cancellation. Callers never see Anthropic's
  raw error body (status + `error.type` go to the log only); `AnthropicClientTest` (MockEngine) pins each
  billed/unbilled branch. A unit is released into the **month it was reserved in** (`reserve` returns the
  period). Fact-check is reserve-first too: a **failed** search (bad key, Google down — `FactCheckClient.search`
  → `Outcome.failed`) gives its unit back and is cached as `checked = false`; "no match" keeps it. The
  Fact Check key goes in the `X-Goog-Api-Key` header (never the URL), and its errors log the class name only. A truncation
  maps to **422** (retrying the same text truncates again), a timeout to **503**. Counts persist in `api_usage` (survives restarts; in-memory fallback
  when no DB). A **`classify_cache`** table memoizes the classify+fact-check result by a SHA-256 of the
  normalized pasted text, so the same viral post pasted again is served from cache with **no** paid call.
- **Moderator auth** — only moderators ever authenticate; every regular user (quakes, shelters, SOS,
  board posting/classify) stays anonymous. `JWT_SECRET` signs/verifies tokens (defaults to an insecure
  dev secret if unset — set it in prod). `ADMIN_EMAIL` + `ADMIN_PASSWORD` seed the first moderator into
  `admin_users` on startup (idempotent, bcrypt-hashed via jbcrypt); unset ⇒ no moderator exists and
  login returns `401`. `POST /api/auth/login` (public, rate-limited) is the **only** token issuer — it
  mints a 12h JWT carrying the account's `role` claim (login also returns the role so the client can
  gate role-specific UI). **Two roles** (`domain/models/Roles`): `ADMIN` moderates content;
  `SUPERADMIN` additionally manages other admin accounts. The env-seeded owner is the SUPERADMIN;
  `requireAdmin()` (ADMIN or SUPERADMIN) guards the board admin routes, `requireSuperAdmin()` guards
  admin-account management. `GET/POST/DELETE /api/admins` (**super-admin only**, `AdminService` +
  `AdminRoutes`) list/create/delete moderators — created accounts are always plain ADMIN (the API can't
  mint another superadmin), and delete refuses self-deletion and the SUPERADMIN owner.
- **Oversight console ("monitor the monitors")** — server + a web console, **apps untouched**. Flyway
  **V19** adds `admin_audit` (append-only: actor/action/entity/`before_json`/`after_json`/ip/timestamps/
  `reverted_at`+`by`) and `admin_users.enabled`. `services/AuditService` (+ `AuditRepository`,
  `AuditSnapshots` @Serializable DTOs) **records every moderator mutation** — shelters create/update/
  delete, board approve/reject, SOS handle/reopen/delete, search delete, admin create/delete/disable/
  enable, password change/reset, login success/failure — from the **route layer** via `routes/RouteSecurity.kt`
  `actor()` (callerEmail + role + `X-Forwarded-For` IP). **Revert** (single + `revert-all` by a moderator,
  **conflict-aware**: skips an entity a *different* mod changed later) restores from the snapshots (repo
  additions: `Shelter.find/reactivate`, `Board.restore`, `Search.find/reopen`, `Sos.find`; SOS/search
  deletes are re-created from the snapshot). **Disable** neutralises a rogue mod instantly: `requireAdmin`/
  `requireSuperAdmin` also verify `enabled` (one DB lookup) **and that the account still exists** (a
  self-deleted/removed account's still-valid 12h JWT now 401s — `ensureEnabled` in `routes/RouteSecurity`,
  DB-mode only). **Passwords:** self-service `POST /api/auth/password` (current+new, any moderator) +
  super-admin `POST /api/admins/{id}/password` (reset). **Self-service account deletion:**
  `POST /api/auth/account/delete` (current password confirms; **refuses the SUPERADMIN owner**;
  `AuthService.deleteOwnAccount`, audited `ADMIN_DELETE` note=`self`, covered by `AuthServiceTest` mockk). **Super-admin read/act API** (all
  `requireSuperAdmin`): `GET /api/audit` (filters actor/action/entity/reverted, paginated),
  `GET /api/audit/moderators` (per-mod activity), `POST /api/audit/{id}/revert`,
  `POST /api/audit/revert-all?moderator=`. `AuditServiceTest` (mockk) covers revert inverses + conflict
  skip. The **web console** lives at **`console/`** (React 19 + Vite + Tailwind, mirroring the herrajes
  `main-landing/frontend` stack — the vanilla-TS `landing/` is unchanged); Vite `base:'/console/'`, served
  by `staticResources("/console","console")` (registered before the `/` catch-all; non-`/api` so ungated),
  built via **`:server:buildConsole`** (manual, like `:server:buildLanding`) into
  `server/src/main/resources/console/`. Login → JWT in `sessionStorage`; `src/api.ts` attaches `Bearer` +
  `X-App-Key` (same baked deterrent as the app) and signs out on 401. **Role-gated:** any moderator sees
  "Change my password" **+ "Delete my account"** (a `DeleteAccountPanel` — password-confirmed, hidden for
  the SUPERADMIN owner; on success it clears the local session → back to login); SUPERADMIN sees Audit (filter table + before/after diff + revert), Moderators
  (activity, disable/enable, reset password, revert-all), and Moderation — board (**Pendientes** approve/reject
  + **Publicados** list with delete via `GET /api/board/active`), **Búsqueda** (Lost & Found list + delete),
  shelters, and SOS. The landing footer has a discreet **"Moderadores" → /console** link (regular mods use it for the
  password change too). **No app-side moderator self-service** (deliberate). Deferred: CSV export, alerts, 2FA.
- **App-only gate** (`config/AppGate.kt`) — optional `APP_CLIENT_KEY` env. When set, every `/api/**`
  request must carry an `X-App-Key` header matching it (constant-time compare; `OPTIONS`/non-`/api`
  exempt); the KMP client sends it automatically from `core:data` `ServerConfig.APP_CLIENT_KEY` via
  `HttpClientFactory`'s `DefaultRequest`. Unset ⇒ gate disabled (dev/open mode), like the other
  env-gated toggles. It's a **deterrent** (the key ships in the app binary and is extractable), not
  identity proof — set it in prod (to the same value baked in the client) to shut out
  scanners/bots/browser callers; real "only our app" enforcement (attestation) is deferred.
  CORS (`config/Cors.kt`) still only constrains browsers: `ALLOWED_ORIGIN` locks it in prod, else
  `anyHost()` for dev. **Prod env checklist:** **`APP_ENV=production`** (without it the preflight below
  only warns, so a missing `JWT_SECRET` would boot with the public dev secret), `JWT_SECRET`,
  `ALLOWED_ORIGIN`, strong `ADMIN_PASSWORD`, and (for the app gate) `APP_CLIENT_KEY`. **Enforced by `config/SecurityPreflight.kt`**
  (`configureSecurityPreflight()`, runs **first** in `module()`): in production (`APP_ENV`/`KTOR_ENV` =
  `production`|`prod`) a missing/default `JWT_SECRET` — the one catastrophic gap, since it makes
  ADMIN/SUPERADMIN JWTs forgeable — **aborts boot** (`IllegalStateException`, exit 1); softer gaps
  (unset `ALLOWED_ORIGIN`/`APP_CLIENT_KEY`, absent or <12-char `ADMIN_PASSWORD`, a paid AI/fact-check key
  without its monthly cap) log `[security]`
  warnings in every env but never block. Dev (env unset) only ever warns, so nothing changes locally.

## Agent team and reviews (`.claude/`)
Adapted from the herrajes-el-paisa setup (2026-12-14). **Agents** (`.claude/agents/`): `jefe-de-equipo`
(team lead — run as the main agent: `claude --agent jefe-de-equipo --permission-mode plan`; plans,
delegates, checks, closes with `/feature-review`), `backend-expert` (`server/`), `frontend-expert`
(`webapp/`, `console/`, `landing/`), `kmp-expert` (`composeApp/`, `core/`, `feature/`, `iosApp/`), and the
read-only `security-reviewer` + `ui-reviewer`. Each specialist is fenced by a `PreToolUse` hook
(`.claude/hooks/lane-guard.py <server|web|client|reviewer>`: writes outside its lane, git writes, Heroku,
`:server:stage`, the bundle-copy tasks, an applied migration, a route importing Exposed/Koin,
`dangerouslySetInnerHTML`, `openUri("tel:")`, Google Maps links, the iOS version; it also looks inside
`bash -c`/`sh -c`/`eval` and heredocs fed to a shell (≤3 levels, deeper ⇒ block), expands `VAR=…` set
earlier in the command, scopes a subshell's `cd`, and **blocks** when it can't know a write target (a
`$(…)` path other than a bare `$(mktemp)`/`$(mktemp -d)`, a mktemp path with `..`, an unknown variable, a
relative path after an unfollowable `cd`), when it can't parse the command (`$'…'` quoting, unbalanced
quotes), or on any internal error; known remaining gaps are in `IMPROVEMENTS.md`) — test it with
`bash .claude/hooks/test-lane-guard.sh` after changing it. **Skills**: `/feature-review` (parallel
reviewers + `/insecure-defaults:audit server` → one prioritized table, asks before fixing; skipped
defects go to `IMPROVEMENTS.md`), `/revisar-dependencias` (read-only dependency proposal, saved to
`../kuna-revisiones-dependencias/`), `/update-deps` (applies a chosen proposal; the user does the git).

## Architecture

### Module graph
- `:server` — Ktor (Netty) server, plain `kotlin("jvm")`. **Self-contained**: owns its own DTOs and
  does not depend on the KMP `core:*` modules. Layered like herrajes-el-paisa: `config/`, `di/`
  (Koin), `serializer/`, `error/` (StatusPages — an unexpected exception answers a generic "Unexpected error" 500 and its real message goes to the log only; an unreadable body is a 400 "Malformed request"), `routes/` (+ `dto/`), `upstream/` (SGC/USGS clients),
  `services/`, `domain/` + `infrastructure/` (Exposed tables/repos). DB (Exposed + Postgres + Flyway)
  activates only when `DATABASE_URL`/`DB_PASSWORD` is set; without it the server still runs and
  `/api/shelters` returns an empty list (`DatabaseFactory.initialized` gates the repo).
  Endpoints: `POST /api/auth/login` (public, rate-limited — moderator sign-in, the only JWT issuer;
  `AuthService` + `AdminUserRepository`); `GET/POST/DELETE /api/admins` (**super-admin only** —
  moderator-account management, `AdminService` + `AdminRoutes`); `GET /api/quakes` (public, `?country=CO|ID|ES` picks the
  bbox via `CountryBBoxes`; SGC primary only for CO, else USGS); `GET /api/fires` (public,
  `?country=CO|ID|ES|IT|PE` — active wildfires, FIRMS primary when `FIRMS_MAP_KEY` set else GDACS fallback;
  unknown codes are served as CO under CO's cache entry; one cache entry + lock **per country**; sources
  THROW on failure (`FireSourceUnavailableException` — FIRMS when every sensor fails, GDACS on a non-2xx or
  an unreadable body; a GDACS **204 / empty body is "no fires"**, cached for the full TTL)
  so an empty result from an outage is cached only **10 s**, not the 60 s TTL) +
  `GET /api/fires/status` (**admin** — FIRMS diagnostics: enabled, sensors, per-sensor/area rows, errors
  with the key masked, `lastNonEmptyAtMillis`, `silentFetches`, last source used; `FireService.status()`).
  **Dark-sensor warning:** a sensor that returns 0 rows while another sensor sees fires over the same area
  for `FirmsSource.SILENT_FETCHES_WARN` (5) fetches in a row is logged once at WARN — a cross-sensor signal,
  because Heroku restarts dynos daily so a "silent for 24 h since boot" timer would never fire;
  `GET /api/shelters` (public,
  moderated, `?country=` filtered) + `POST/PUT/DELETE /api/shelters` (**admin-only**, anti-fraud; POST
  carries `country`; `PUT /{id}` edits an active point → 200 / 404); `GET /api/board` (public, `?country=` +
  filters kind/region/type — **ACTIVE only**) + `POST /api/board` (public but **rate-limited** +
  validated; **contact is opt-in** — `contactPhone`/`contactEmail`/`contactName` all optional, only
  `region`/`kind`/`type` required, email format-checked when present) + the **two-step paste-and-classify
  flow**: `POST /api/board/classify` (public, rate-limited — pastes free text, **`ai/AnthropicClient`**
  calls Claude via the Ktor client with structured outputs, and returns a **`ClassifyPreviewResponse`
  for the poster to review — nothing is persisted yet**) then `POST /api/board/classify/confirm` (the
  poster confirmed → queues a **PENDING** entry; the classify work is served from `classify_cache`, so
  confirm makes no new paid call). Both share `classifyToEntry` in `ResourceBoardService` (link-only
  guard **before** any paid call + empty-extraction guard after → **422** `UnclassifiableTextException`
  with "paste the text, not a link" guidance, so a bare URL/screenshot never becomes an empty post) and
  the same error mapping (`classifyGuarded`). **Drop-off/collection points:** the classify also extracts a
  structured `collectionPoints` list (`CollectionPoint{name,address,hours}`, JSON-schema array in
  `ai/AnthropicClient`) — the places to bring/pick up resources — persisted on the post + memoized in
  `classify_cache` (`collection_points` TEXT via `infrastructure/CollectionPointsJson`, V20); shown on the
  board card / classify preview (`ui/board`) as "Puntos de recepción" and in the console board queue. They
  stay post content (not official map points). Bumping the extraction prompt bumped `PROMPT_VERSION`→`v4`.
  **Image intake (Phase B) — screenshot → vision.** Because Instagram blocks copying a post's text, the
  poster can instead submit a **screenshot/photo**: `POST /api/board/classify/image` (public, rate-limited,
  multipart image — reuses the `/api/photos` guards: JPEG/PNG/WebP ≤3 MB; exempt from the 128 KB JSON cap in
  `config/RequestSizeLimit`) runs `AnthropicClient.classifyImage` (Claude **vision** — the message `content`
  becomes `[text instruction + image block]`; same JSON-schema output, same `ClassifiedPost` parse) and
  returns a `ClassifyPreviewResponse` with a **`cacheRef`** (SHA-256 of the image bytes, the classify_cache
  key). The poster confirms via `POST /api/board/classify/confirm-ref` (`ConfirmRefRequest{cacheRef}`) —
  served from cache, **no** new paid call, no image re-upload. In the app, `ClassifyPostScreen` gains an
  "Subir una captura" (gallery) + camera option via `core:media` `rememberImagePicker`; `BoardViewModel`
  tracks `cacheRef` so confirm dispatches image-confirm vs text-confirm. The classify also extracts
  **moderator risk flags** — `riskFlags` (`ASKS_FOR_MONEY`/`UNVERIFIED_CLAIM`/`NO_SOURCE`), a JSON-schema
  array — a **signal only, never an auto-reject** (like the fact-check note): persisted on the post +
  memoized (`risk_flags` TEXT via `infrastructure/RiskFlagsJson`, **V21**) and shown as a caution block
  (`ui/board RiskFlagsBlock`) in the classify preview, the app moderation queue, and the console board queue.
  Both bumps moved `PROMPT_VERSION`→`v5`. **Editable preview + one-primary-phone (v6):** the classify
  preview is **editable** — the poster reviews and can correct the core fields (kind, resourceType,
  region, description, contact name, contact **phone**) before sending, via a third confirm endpoint
  `POST /api/board/classify/confirm-edit` (`ConfirmClassifyRequest{cacheRef,…}`, `service.confirmEdited`):
  it persists the poster's edited content but keeps the **moderation signals** (factCheck, riskFlags) +
  the read-only **collectionPoints** from the cached classify (by `cacheRef`), so a poster can't strip
  them. Both the text and image previews carry a `cacheRef`, so this one endpoint serves both;
  `BoardViewModel.confirmClassified(EditedClassifiedPost)` → `ResourceBoardRepository.confirmClassifiedEdited`
  → `BoardApi.confirmEdit`. The old `/classify/confirm` (text) + `/classify/confirm-ref` (image) endpoints
  are **kept for back-compat** with already-shipped app binaries (the new app uses only confirm-edit). The
  `contactPhone` extraction rule was tightened — **a single primary callable number** (if a post lists
  several, the first goes here and ALL stay in `description`; never two numbers merged like "1111 2222",
  which broke the "call" action) — moving `PROMPT_VERSION`→`v6`. **v7** (2026-12-14): model → `claude-haiku-5-5`. `ui/board/ClassifyPostScreen` renders the
  preview's core fields as editable chips/`OutlinedTextField`s (collection points + fact-check + risk
  flags stay read-only). Then `POST /api/board/{id}/resolve`
  (**public, device-gated** — the creating device closes its own post by presenting the `owner_secret`
  the server issued at creation and returned once in the create response; no auth, the secret IS the
  identity; constant-time compare; RESOLVED→204 / not-owner→403 / missing→404) + `GET /api/board/pending`
  + `GET /api/board/active` (**admin** — published posts, so a moderator can find & delete an abusive
  live one) — both take an **optional `?country=`** (absent = all countries; `ResourceBoardResponse`
  now carries `country` so the queue shows a country badge and can filter) + `POST /api/board/{id}/approve` + `DELETE /api/board/{id}` (all **admin**, the classified-content
  moderation flow — approve→ACTIVE, **delete/resolve→CLOSED and scrubs the post's
  contact_phone/email/name + owner_secret** so contact is public only while a post is live; `DELETE` works
  on ACTIVE posts too, i.e. instant removal of a published post); `POST /api/sos` (public,
  **not** rate-limited — never block someone in danger; accepts SOS or SAFE, and a SAFE carries an
  optional `displayName`+`country`) + **`GET /api/sos/safe?country=`** (public — the community **"I'm
  safe" reassurance list**: named SAFE check-ins for a country, **name+region+time only**, never
  coords/phone/message; last **30 days** (SAFE follows the 30-day public / 60-day hard-delete policy),
  ≤200) + the **admin responder
  lifecycle**: `GET /api/sos` (`?status=SOS|SAFE` filters — omit/`ALL` returns both, unknown falls back
  to both rather than erroring; `?archived=false` default = pending, `true` = archived, `all` = both;
  **`?country=` optional — absent = all countries**, so shipped apps keep working) +
  `GET /api/sos/stats` (pending-vs-handled counts by kind, also `?country=`-filterable) + `POST /api/sos/{id}/handle` (archive as
  attended/notified, stamps the moderator email) + `POST /api/sos/{id}/reopen` (restore to active) +
  `DELETE /api/sos/{id}` (permanent); `GET /api/search` (public, **Lost & Found / reunification** — pets +
  people, `?country=&subject=PET|PERSON&state=LOST|FOUND`, ACTIVE only) + `POST /api/search` (public,
  **rate-limited** + validated, **direct-post** — no moderation) + `DELETE /api/search/{id}` (**admin**,
  anti-abuse); `POST /api/photos` (public, rate-limited — multipart image, allowlisted JPEG/PNG/WebP,
  ≤3 MB, stored as Postgres `bytea`) + `GET /api/photos/{id}` (public, serves the bytes) — the images
  for search reports; `GET /api/disasters` + `GET /api/disaster-reports` (public reads of
  the **ingested feeds** — each item carries `fetchedAt` epoch-millis for freshness). **Ingestion job**
  (`services/DisasterIngestionService` + `config/DisasterIngestion.kt`): on startup and every 30 min it
  pulls **GDACS** (`upstream/GdacsSource` — SEARCH endpoint, EQ, 30-day window, filtered to Colombia by
  ISO3/bbox; no key) and **ReliefWeb** (`upstream/ReliefWebSource` — v2 API, "Colombia earthquake"),
  UPSERTs by `(source, external_id)` so re-fetches update in place. Each source is isolated (one
  failing doesn't abort the other). **ReliefWeb v2 needs a ReliefWeb-approved `appname`** (set
  `RELIEFWEB_APPNAME`; arbitrary names get 403 → 0 reports, gracefully); GDACS works with no key.
  Help points stay on the moderated-submission path (never from these feeds). **Expiry sweep**
  (`services/ExpiryService` + `config/BoardExpiry.kt`): on startup and every 24 h it auto-closes ACTIVE
  aid-board posts + Lost & Found search reports older than `ExpiryService.EXPIRY_DAYS` (30) — bulk
  `expireOlderThan(cutoff)` on both repos, reusing each `close()` semantics (board posts also get
  contact + `owner_secret` scrubbed; search reports flip to CLOSED). Keeps the feeds fresh; the create
  forms carry a 30-day auto-archive disclaimer (`expiry_notice_30d`). Change the window in one place
  (`EXPIRY_DAYS`). Shelters/help points and SOS are **not** swept by the *expiry* sweep. **Hard-purge
  sweep** (`services/PurgeService` + the same `startExpirySweep` daily loop): permanently **row-deletes**
  user content older than `PurgeService.PURGE_DAYS` (**60**) — aid-board posts, Lost & Found reports
  **and their `photos` bytea** (the FK is `ON DELETE SET NULL`, not cascade, so photos are deleted
  explicitly; orphan photos swept too), and **SOS reports** (per "delete all data"). **Shelters are kept**
  (official/curated). So a post's lifecycle is ACTIVE (0–30d) → CLOSED+scrubbed (30–60d) → **deleted**
  (>60d); keyed on `created_at` (no `closed_at` column). `deleteOlderThan` on the board/search/sos repos +
  `PhotoRepository.deleteOrphansOlderThan`; covered by `PurgeServiceTest` (mockk). Flyway `V1__init.sql` (shelters), `V2__resource_board.sql`
  (resource_posts), `V3__sos.sql` (sos_reports), `V4__board_classify.sql` (adds `source`/`raw_text`/
  PENDING status), `V5__admin_users.sql` (moderator accounts), `V6__seed_official_points.sql`
  (replaces the V1 placeholder shelters with **real official institutions** — UNGRD, IDIGER, Cruz Roja
  national + Bogotá seccional, Defensa Civil, DAGRD Medellín — geocoded from their public portals),
  `V7__seed_regional_points.sql` (one **Cruz Roja seccional per department capital**, for all 16
  cities in `core/domain` `ColombiaRegions`, at those city coordinates — so wherever a quake hits, the
  affected capital has an official point; exact street flagged "por confirmar" for a moderator), and
  `V8__seed_affected_choco_valle.sql` (event-specific points for the Aug 2026 Chocó/Valle quake in the
  **non-capital affected municipalities** V7 doesn't cover — San José del Palmar, Quibdó, Condoto,
  Buenaventura — seeded honestly as coordinated humanitarian ops rather than walk-in donation centres,
  plus a verified Cruz Roja Cali street address), and `V9__disasters_reports.sql` (the `disasters` +
  `disaster_reports` tables for the ingestion job, deduped by a `(source, external_id)` unique key with
  a `fetched_at` staleness stamp), and `V10`/`V11` (multi-country — see the migrations note above) own
  the schema.
  `configureRateLimit()` (`config/RateLimit.kt`) keys on **`config/ClientIp.kt realClientIp()`** — the
  real client IP behind Heroku's proxy: **every** `X-Forwarded-For` header line joined, then the entry
  **`TRUSTED_PROXY_HOPS`** (default **1** = Heroku's router) from the end; earlier entries are
  client-supplied and forgeable. **Put a CDN in front of Heroku ⇒ set `TRUSTED_PROXY_HOPS=2`**, or every
  user behind one edge shares a bucket; **`0` = no proxy** (self-hosted: the header is ignored); garbage ⇒
  1 with an error log. It ALSO installs Ktor's **`XForwardedHeaders`** — not for the IP (that plugin reads
  only the first header line) but because **CORS judges "same origin" from `request.origin`**: without the
  forwarded scheme/host/port, a same-origin `https://…herokuapp.com` POST (console login) is compared to
  `http://…:80` and refused with 403 (`CorsBehindProxyTest`). `routes/RouteSecurity clientIp()` (the audit log) uses the same
  function; `ClientIpTest` covers it. It registers two
  **per-IP** limiters (`requestKey { client IP }`, blank → shared `"unknown"` bucket): **`board`** (5
  writes / 60s — board + search + photo POSTs) and a separate **`login`** (10 attempts / 5 min — the
  moderator login, its own bucket so board spam and credential brute-forcing can't starve each other).
  Before this, `board` was a single global bucket shared with login, so one abuser throttled everyone.
  **Request-body cap** (`config/RequestSizeLimit.kt`, `configureRequestSizeLimit()`): rejects
  `/api/` POST/PUT bodies over **128 KB** with **413** by `Content-Length`, before `receive()` reads
  them into memory (all JSON writes here are tiny text). `/api/photos` is exempt (multipart, self-caps
  at 3 MB in `PhotoRoutes`); SOS is capped too but a real SOS is <1 KB so it's never blocked. Chunked
  bodies with no `Content-Length` slip past the header check (accepted limitation).
  **Security response headers** (`config/SecurityHeaders.kt`, `configureSecurityHeaders()`): every reply
  carries `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY` + CSP `frame-ancestors 'none'`
  (anti-clickjacking; CSP scoped to framing only so it won't block the future landing page's assets),
  `Referrer-Policy: no-referrer`, plus `Strict-Transport-Security` **in production only** (`isProductionEnvironment()`
  in `config/Env.kt` — `APP_ENV`/`KTOR_ENV` = `production`|`prod`; shared with the preflight). Cheap
  defence-in-depth for the browser attack surface (native apps ignore them).
- `:composeApp` — the app entry points (Android/iOS/Desktop) and the quake/help UI + navigation +
  DI wiring. Depends on all `core:*` and `feature:map`. **Country gate** (`ui/settings`):
  `AppSettingsViewModel` exposes `CountryState` (Loading / NeedsSelection / Selected) from
  `CountryStore`; `App()` shows `CountryPickerScreen` on first launch, then `AppContent(country)` whose
  `LaunchedEffect(country)` reloads the Quakes/Shelters/Board VMs (each has `setCountry`) — the Overview
  tab has a `CountrySelector` dropdown to switch. **Moderation UI** (`ui/auth`,
  `ui/moderation`, `ui/admin`): a discreet "Moderación" entry at the bottom of the Guide screen opens the
  `moderation` route, which shows `LoginScreen` until there's a session and the `ModerationScreen` after.
  `ModerationScreen` has a **Pendientes / Publicados** toggle (`ModerationTab`): *Pendientes* is the
  classify queue (approve/reject, showing each post's original `rawText`); *Publicados* lists **ACTIVE**
  posts (`ResourceBoardRepository.listActive()` → `GET /api/board/active`) each with an **Eliminar**
  (confirm dialog) that deletes a live post on the spot (reuses `reject` = `DELETE /api/board/{id}`). The
  top-bar SOS action is replaced by "Sign out" on that route. `AuthViewModel.session` (null for every
  normal user) is what gates it; regular users never see a login wall. **Super-admin console**
  (`ui/admin` — `AdminViewModel` + `AdminManagementScreen`): when the session's `role` is `SUPERADMIN`,
  `ModerationScreen` shows a "Manage moderators" entry that pushes the `admins` route (list moderator
  accounts, add one via email+password, delete with a confirm dialog) over `AdminRepository` →
  `/api/admins`; the SUPERADMIN owner row has no delete affordance. Plain ADMINs never see the entry.
  **SOS responder view** (`ui/sos` — `SosResponderViewModel` + `SosResponderScreen`): `ModerationScreen`
  shows a "Ver alertas SOS" entry (any logged-in moderator, ADMIN or SUPERADMIN) that pushes the
  `sos_responder` route over `SosRepository.listActive(status)` → `GET /api/sos`. It lists submitted
  reports newest-first with a filter (SOS / A salvo / Todos), SOS cards in the error container + SAFE in
  a calm surface (status also named in text — never colour alone), a "Ver en el mapa" button opening the
  coords in the native maps app via `ui/platform MapLauncher` (Apple Maps on iOS), and a call button. **Attended/notified lifecycle:** a top **stats row**
  (SOS pendientes / A salvo pendientes / Atendidos, the pending-SOS cell emphasised when >0), an
  **Activos ↔ Archivados** segmented toggle, and per-card actions — active cards show "Atendido" (SOS) /
  "Notificado" (SAFE) which archive via `POST /{id}/handle`; archived cards show "Restaurar" (`reopen`)
  and "Eliminar" (`DELETE`, behind a confirm dialog) and display who handled it. Soft-archive is the
  default (reversible, audit trail); hard delete is the escape hatch for spam/false alarms.
  **Proximity grouping:** an "Ordenar por cercanía" button requests the moderator's location
  (`core:location`, on-demand); the active list then groups reports under **Cerca / Misma zona / Lejos
  (delegar) / Sin ubicación** headers with a per-card "a N km" distance, via pure `core/domain`
  `SosProximity` + `SosReport.proximityFrom(lat,lon)` over `Geo.distanceKm` (NEAR ≤2 km, SAME_CITY ≤25 km,
  FAR >25 km; no-coords ⇒ NO_LOCATION — that's where empty test taps land). Client-only (no server change);
  covered by `SosProximityTest`.
  **Add help point** (`ui/shelters` — `ShelterAdminViewModel` + `ShelterCreateScreen`): `ModerationScreen`
  shows an "Agregar punto de ayuda" entry (any logged-in moderator) → `shelter_create` route, a form
  (name, type chips, address, optional accepts/hours/phone) with a **map-tap location picker**
  (`DisasterMap` `onMapTap` drops the pin, coloured by the chosen type) POSTing to the existing
  `POST /api/shelters` (admin) via `ShelterRepository.create`; on success the shelters list/map reload.
  This is the in-app way to publish official help points (previously only Flyway seeds / raw API).
- `:core:domain` — models (`Quake`, `Region`, `ColombiaRegions`/`IndonesiaRegions`/`SpainRegions` +
  `CountryRegions.of`, `Country` enum), `QuakeRepository` interface, `Geo` util.
- `:core:data` — Ktor client (`QuakeApi`), DTO + mapper, `QuakeRepositoryImpl`, per-platform base URL.
  Applies the `kotlin.serialization` plugin (required so the `@Serializable` DTOs actually get
  generated serializers at runtime). `offline/` holds the **SOS outbox**: `SosOutbox` persists every
  SOS/SAFE report to an okio JSON file (atomic temp-swap; per-platform dir via `expect
  outboxFilePath()`, in-memory fallback when unavailable) *before* the network call, returns
  `SosSendResult.SENT`/`QUEUED`, and a backoff loop (15s→5m) retries queued reports until delivered.
  `SosRepository.pending` exposes the queue depth; permanent 4xx rejections are dropped, transient
  failures retried. Covered by `SosOutboxTest` (FakeFileSystem + Ktor MockEngine). `auth/SessionManager`
  holds the moderator's bearer token **in memory only** (never on disk — a token doesn't survive an app
  kill); `AuthApi`/`AuthRepositoryImpl` log in and set it, and `ResourceBoardRepositoryImpl` reads it
  (`requireToken()`, throws `NotAuthenticatedException` if absent) to attach `bearerAuth` on the
  moderator-only `listPending`/`approve`/`reject` calls. **Auto-logout on token expiry:** the shared
  Ktor client (`HttpClientFactory.create(onUnauthorized)`) installs an `HttpResponseValidator` that,
  on a **401 to a request carrying an `Authorization` header** (expired/revoked JWT — the 12h token
  ran out), calls `SessionManager.expire()` (DI wires `onUnauthorized = { get<SessionManager>().expire() }`).
  `expire()` clears the token/session and raises `sessionExpired`, so the UI drops straight back to
  `LoginScreen` (which shows a "session expired" hint via `AuthViewModel.sessionExpired`) and every
  pushed moderator route pops (they already guard `if (session == null) popBackStack()`). Gating on the
  Authorization header means a public-endpoint 401 (bad login creds, app-gate) never nukes a session.
  Covered by `HttpClientAuthTest` (MockEngine).
- `:core:location` — `expect fun createLocationProvider(): LocationProvider` returning
  `Granted(lat,lon)` / `PermissionRequired` / `Unavailable`. Android actual uses `LocationManager`
  (context set via `AndroidLocationContext` in `MainActivity`, which also requests the runtime
  permission). iOS actual uses **CoreLocation** (`CLLocationManager`): returns a cached fix or a
  one-shot `requestLocation()` (10s timeout so SOS never blocks), prompts via
  `requestWhenInUseAuthorization()` — **requires `NSLocationWhenInUseUsageDescription` in
  `iosApp/iosApp/Info.plist`** (already added). Desktop (JVM) returns `Unavailable` (no GPS).
- `:core:presentation`, `:core:designsystem` — shared scaffolding (mostly empty in M1).
- `:core:media` — platform image capture (a capability wrapper like `core:location`, but Compose):
  `@Composable expect fun rememberImagePicker(onResult)` + `ImagePicker`/`PickedImage`/`sniffMime`.
  Android = system photo-picker + `TakePicturePreview` camera; iOS = `UIImagePickerController`;
  Desktop (JVM) = file chooser, no camera (all downscale to ~1280 px JPEG). Each target has its own
  actual, so the default hierarchy wires the iOS leaves to `iosMain` automatically (no `mobileMain`).
  Used by `ui/search`.
- `:core:beacon` — the **offline emergency light+sound beacon** (a capability wrapper like
  `core:location`): `expect fun createBeaconDevice(): BeaconDevice` (torch + tone primitives) with the
  shared SOS-morse loop/auto-stop in commonMain `EmergencyBeacon`. Android needs `AndroidBeaconContext`
  set in MainActivity. Used by `ui/sos`. See the **Offline emergency beacon** note under Roadmap for the
  full design + rationale.
- **Quake use-cases live in `:core:domain`** (`core/domain/usecase/`: `GetQuakesUseCase`,
  `PrioritizeByRegionUseCase`, `IdentifyAftershocksUseCase`) — they're pure domain logic over
  `core:domain` models, so they belong in the domain layer, not a separate module. (The old
  half-module `:feature:quakes:domain` was folded in 2026-08-16 — see the architecture note below.)
- `:feature:map` — `expect/actual DisasterMap(markers, onMarkerTap, focusLat, focusLon, …, onMapTap)`
  plotting a list of `MapMarker`s coloured by `MarkerKind` (QUAKE / ACOPIO / ALBERGUE / SALUD / AGUA /
  OTRO — one MapLibre `CircleLayer` per kind, fixed count for stable composition). Optional `onMapTap`
  (lat, lon) turns the map into a **location picker** (wired to MapLibre's `onMapClick`; null = inert
  taps) — used by the moderator "add help point" form. Android + iOS share a
  `mobileMain` source set using **MapLibre Compose** (`org.maplibre.compose:maplibre-compose`);
  desktop (`jvmMain`) is a **stop-gap** (MapLibre desktop needs a Java 25 toolchain, deferred): it
  shows explanatory text plus an **"Abrir el mapa en el navegador"** button that opens the focus point
  (or the first help point) on OpenStreetMap via `java.awt.Desktop.browse` — so desktop isn't a dead
  end, though tap-to-drop-a-pin (the moderator location picker) still isn't possible there.
  **Source-set wiring note:** the iOS *leaf* source sets (`iosArm64Main`/`iosSimulatorArm64Main`)
  `dependsOn(mobileMain)` **directly** — not via the intermediate `iosMain`. Manual `dependsOn` edges
  disable the default hierarchy template, which otherwise links the leaves to `iosMain`, so routing
  through `iosMain` silently drops `mobileMain` (the actual + MapLibre dep) from the iOS compilation.
  iOS still needs a one-time Xcode SPM step for the MapLibre **native** framework at app-link time —
  see `feature/map/README.md`.

Dependency direction: `feature/* → core/*`; `core/*` only depends on `core:domain`; `composeApp`
depends on everything KMP; `:server` is independent.

### Conventions
- Version management is centralized in `gradle/libs.versions.toml`; reference deps via `libs.*`.
- Inter-module deps use typesafe project accessors (`projects.core.domain`, etc.).
- Convention plugins live in `build-logic/` (applied by `composeApp` via `libs.plugins.convention.cmp.application`).
- KMP library modules (`core:*`, `feature:*`) currently apply the raw
  `kotlin.multiplatform` + `android.kotlin.multiplatform.library` + `android.lint` plugins with a
  `jvm()` target added so the desktop app can depend on them. Extracting this into a
  `convention.kmp.library` plugin is a known TODO.
- i18n uses **Compose Resources**: `composeApp/src/commonMain/composeResources/values/strings.xml`
  is **Spanish (default)**; `values-en/strings.xml` is English; `values-id/strings.xml` is **Bahasa
  Indonesia**; `values-it/strings.xml` is **Italian**. Compose Resources selects by **device locale**
  automatically (not by the selected
  country — a Spanish-locale device browsing Indonesia keeps a Spanish UI; tying language to country is
  a deferred follow-up). Generated accessors live under `com.jyodroid.kunasismoayuda.resources.Res`.
  ⚠️ **Build gotcha:** after adding a *batch* of resources (enough to change the number of generated
  `String`/`Drawable` chunks), a compile can fail with `Unresolved reference '_collectCommonMain*Resources'`
  in the generated `ActualResourceCollectors.kt` — the incremental resource generation left the
  expect/actual collectors out of sync. It is **not** a code error. Fix: `./gradlew :composeApp:clean`,
  then build the targets **serially / `--no-parallel`** (a parallel multi-target build races the
  generators and re-breaks it) — or just build one target first so the shared `commonMain` collectors
  are generated once. Xcode archives build a single target, so **Clean Build Folder → Archive** is fine.
- **Theme & branding.** `ui/theme/KunaTheme.kt` wraps `MaterialTheme` with harmonic **light AND dark**
  color schemes seeded from the **logo teal `#0F5E66`** (primary); teal-family secondary, a harmonic blue
  tertiary, teal-tinted neutrals, and a **strong red `error`** kept for SOS/danger in BOTH modes (never
  brand teal, never the pale Material dark-error tone). `KunaTheme(darkTheme = isSystemInDarkTheme())`
  switches `LightKunaColors`/`DarkKunaColors`; `App()` uses `KunaTheme { … }`. iOS `Info.plist` does NOT
  force `UIUserInterfaceStyle`, so iOS follows the system (satisfies iOS 27's dark-mode expectation).
  **Display name is "Kuna Ayuda"**: `app_name` in all three `strings.xml`, the desktop window title, the
  iOS usage strings, and — crucially for the iOS home-screen name — **`CFBundleDisplayName`/`CFBundleName`
  in `iosApp/Info.plist`** (the `PRODUCT_NAME` in `Config.xcconfig` stays `KunaSismoAyuda` — it names the
  `.app`/framework/bundle-id and must NOT change). **Brand assets** (single teal line-art mark: rescuers +
  family cradled in hands under an arch) live at `/Users/jyodroid/Documents/kuna-ayuda/images`; the full
  **iOS `AppIcon.appiconset`** is wired into `iosApp/iosApp/Assets.xcassets` (1024 no-alpha, App-Store-ready).
  **Android launcher icon**: adaptive icon = **teal Kuna mark on a WHITE background** (matches iOS),
  `mipmap-anydpi-v26/ic_launcher{,_round}.xml` → `@color/ic_launcher_background` (`#FFFFFF`) +
  `@drawable/ic_launcher_foreground` (a layer-list centring `@drawable/ic_launcher_logo` at 60×46dp in the
  108dp safe zone, **no `android:tint`**). ⚠️ **Pitfall (fixed):** the source logo PNG is teal-on-white
  (NOT truly transparent despite its `Logo-transparent` name), so `android:tint="#FFFFFF"` filled it into a
  solid white rectangle (broke launcher/splash/app-info). No monochrome layer (an opaque bitmap can't make
  a valid themed silhouette — needs a real transparent silhouette asset; deferred). minSdk 26 ⇒ legacy
  `mipmap-*/ic_launcher*.webp` never rendered (left, harmless). App **label is "Kuna Ayuda"**. The country
  picker is shown outside the app Scaffold, so it applies its own `safeDrawingPadding()` (else the title
  collides with the status bar / Dynamic Island).
- **Android release compliance (Play findings, 2026-09).** The **Activity theme** is a minimal **DayNight**
  `Theme.KunaAyuda` (`androidMain/res/values/themes.xml` = `@android:style/Theme.Material.Light.NoActionBar`,
  `values-night/themes.xml` = the dark `Theme.Material.NoActionBar`; manifest `android:theme` points to it)
  — replaced the light-only platform theme so dark mode gets a dark launch background + correctly-contrasted
  system-bar icons. It sets **no** `android:statusBarColor`/`navigationBarColor` (both deprecated on API 35);
  **edge-to-edge** is handled at runtime by `enableEdgeToEdge()` in `MainActivity`, and Compose already
  consumes insets (Material3 `Scaffold` + the picker's `safeDrawingPadding`). We call **no** deprecated bar
  setters ourselves (the Play "deprecated APIs" hit was `androidx.activity`'s own guarded edge-to-edge
  back-compat, the sanctioned path). **R8 now shrinks resources too**: release has `isMinifyEnabled = true`
  **+ `isShrinkResources = true`** (`composeApp/build.gradle.kts`) — safe because Compose Multiplatform
  resources live under `composeResources/` (loaded via the generated `Res` accessors, NOT Android `res/`/`R`),
  so the resource shrinker only touches classic `res/` (icons/theme/`app_name`), all manifest/code-referenced
  (verified: `assembleRelease`'s shrinker report keeps `mipmap/ic_launcher*`, `string/app_name`,
  `style/Theme_KunaAyuda`).

### Data sources
- **USGS** FDSN GeoJSON (`earthquake.usgs.gov/fdsnws/event/1/query`), bounded to Colombia's bbox —
  reliable, no API key. Implemented in `server/.../upstream/UsgsSource.kt`.
- **SGC** (Servicio Geológico Colombiano, `datos.sgc.gov.co`) — authoritative national source; the
  `SgcSource` is a placeholder to be wired to the real GeoJSON/WFS endpoint (then it becomes primary).
- **Wildfires (second hazard, `GET /api/fires?country=`).** Same primary/fallback shape as quakes,
  aggregated by `services/FireService` (per-country bbox via `CountryBBoxes`, 60s cache) over two
  `upstream/FireSource`s: **NASA FIRMS** (`FirmsSource` — Area **CSV** API, VIIRS/MODIS active-fire
  points with FRP; needs a free **`FIRMS_MAP_KEY`** env — when unset the source is disabled and returns
  empty; queries and merges **`VIIRS_NOAA20_NRT` + `VIIRS_NOAA21_NRT`** by default, overridable via
  `FIRMS_SENSORS` (comma list) — **S-NPP NRT stopped publishing 2026-11-02**, which silently emptied the
  feed; diagnose with the admin-only **`GET /api/fires/status`** (FIRMS enabled, per-sensor last row
  count/error, which source served the last fetch)) and **GDACS wildfire events** (`GdacsFireSource` — the keyless fallback; uses the **EVENTS4APP**
  endpoint, since `SEARCH?eventlist=WF` returns 204, filtered to the country bbox). Normalized to
  `FireResponse` (frpMw/confidence/brightnessK/place), then **ranked by FRP and capped to
  `FireService.DEFAULT_MAX_FIRES` (200) most intense** (FIRMS can return thousands/country — Indonesia
  ~8k in 2 days — a heavy payload + map; the cap keeps the significant hotspots, recency breaks ties).
  Client: `core/domain Fire`/`FireRepository`,
  `core/data FireApi`, `ui/fires FiresViewModel` (featured fire + affected places, mirroring quakes),
  an Overview **fire bubble** → **`FiresListScreen`** (all active fires, `rankedFires()` most-relevant
  first) → `FireDetailScreen` for the tapped fire, and an orange **`MarkerKind.FIRE`** layer on the
  map. Verified live (DB-less): CO/ID/ES return GDACS fires, IT 0. Intensity is always named in text
  (`FireIntensity` LOW/MODERATE/HIGH), never colour alone. **Place labels:** FIRMS points are raw
  satellite hotspots with **no place name** (`FireResponse.place == null`), so when FIRMS is primary
  every fire would otherwise read "unknown location" — and FIRMS points land anywhere (the Amazon,
  offshore), often far from any city. The client names them honestly: `FiresViewModel.nearestPlace(fire)`
  → `FirePlace(name, distanceKm)` (nearest city in `CountryRegions`, no cap), and the shared
  `ui/fires firePlaceLabel(fire, near)` formats it — **"Cerca de <city>"** (≤40 km,
  `fire_place_near`), **"A N km de <city>"** (≤500 km, `fire_place_km`), else the **coordinates**
  (e.g. "3.9°S, 67.5°W") — never "unknown". Used by the Overview fire bubble + `FireDetailScreen`.
  For this to work nationwide, **`ColombiaRegions` was expanded from 16 to all 33 department capitals**
  (incl. Amazon/Orinoquía: Leticia, Inírida, Mitú, Puerto Carreño, San José del Guaviare, Florencia,
  Mocoa…) — also improves quake affected-region coverage. GDACS events already carry a place, so this
  only affects the FIRMS path.

### Landing site (`landing/` → served by `:server` at `/`)
A **plain Vite (vanilla TS)** marketing + legal site lives in **`landing/`** (repo root, an npm project,
**NOT** a Gradle module): `index.html` (home — features, 4 countries, a **Download** section with the
**Desktop/JVM app now** + Android/iOS "coming soon"), `privacy.html`, `terms.html`, shared
`src/{main.ts,i18n.ts→folded into main.ts,styles.css}`. **i18n is hand-rolled ES (default) + EN**: every
translatable chunk is written twice as `[data-lang="es"]`/`[data-lang="en"]` and `main.ts` shows the
active language (persisted in `localStorage`) — ES renders with no JS. Brand teal `#0F5E66`, placeholder
`public/logo.svg`+`favicon.svg` (swap for the real mark). The legal pages consolidate the app's inline
disclaimers and are the **canonical** privacy/terms (the app links to them from the **Guide** screen via
`core:data SITE_BASE_URL`/`PRIVACY_URL`/`TERMS_URL` — TODO: set the real domain; the app-store Privacy-URL
points here too). **Serving**: `routes/Routing.kt` adds `staticResources("/", "web") { default("index.html") }`
+ `/privacy`→`/privacy.html`, `/terms`→`/terms.html` redirects — non-`/api` paths are never touched by
`AppGate`/JWT and static never shadows `/api` (verified: `/`=200 even with the app-gate ON, `/api/**` still
gated). **Build/deploy**: `:server:buildLanding` (Exec `npm build` + Copy `dist`→`server/src/main/resources/web`)
is a **manual dev task** (needs Node) — it is **deliberately NOT wired into `processResources`** so Heroku's
Node-less JVM buildpack just packages whatever `web/` is present (recommended deploy option A). Re-run
`:server:buildLanding` after editing `landing/`; the fat jar bundles `web/` like any resource. **CI now
runs it for you:** the `ci.yml` **deploy** job builds **both** `:server:buildLanding` + `:server:buildConsole`
into `resources/{web,console}`, commits them **locally**, and pushes that commit to Heroku's git (never to
origin/main) — so the deployed jar always serves the current landing + moderator console **without** you
committing the built bundles by hand. `release.yml`'s server job + `ci.yml`'s `package` job build both too,
so the release fat jar is complete. (You can still run the tasks + commit manually for a Node-less deploy.) The Desktop
app binaries are **not** bundled (too big for the slug) — the Download links point to configurable URLs
(GitHub Releases recommended). Placeholders to fill before launch: domain, contact email, responsible
party, governing-law jurisdiction, tagline, real logo, desktop download URLs — and a lawyer review.

### Public web app (`webapp/` → served by `:server` at `/app`)
A **React 19 + Vite + Tailwind** SPA in **`webapp/`** (repo root npm project, **NOT** a Gradle module;
clones the `console/` stack) is the **public web version of the app** — live disaster data in the
browser, ES (default) / EN, for CO/ID/ES/IT/PE. Deps beyond the console stack: **`maplibre-gl`** (same
OpenFreeMap "Liberty" tiles as the app), **`recharts`** (charts), **`react-router-dom`** (HashRouter —
static SPA, no server route fallback needed), **`@fortawesome/fontawesome-free`** (icons + photo/guide
fallbacks). Same-origin ⇒ **no CORS**; `src/api.ts` sends the same baked **`X-App-Key`** the console/app
use (a deterrent, not a secret) on public GET reads. `<img>` can't set headers, so photos load via
`photoObjectUrl()` (fetch-with-key → blob URL). i18n is a tiny ES/EN React context (`src/i18n.tsx`,
persists `localStorage["kuna_lang"]`); selected country is `src/state.tsx` (`localStorage["kuna_country"]`).
Sections (routes): **Mapa** (`PanelPage`) · **Puntos de ayuda** (`SheltersPage`) · **Red de ayuda**
(`BoardPage`) · **Búsqueda y reencuentro** (`SearchPage`, Reportes + A salvo tabs) · **Guía**
(`GuidePage`).
- **Map = HAZARDS ONLY (quakes + fires)** — a deliberate change from the apps (whose map is help-points).
  MapLibre (`map/MapView.tsx`) with **icon markers per type** (⛰️/🔥) + a **severity-colored ring**
  (green/orange/red) + a legend + severity named in text (never colour alone) — fixes the app's confusing
  red/orange bullets. **Near-me** is a **revertible** [📍 Cerca de mí | País] toggle (browser geolocation,
  auto-on once on first grant, falls back to country centroid). A **linked side list** (row↔marker sync via
  `flyTo`), a **detail card** on select (magnitude/depth/FRP/source/time + USGS link), and a **charts strip**
  (`Charts.tsx`: fire concentration = total FRP by nearest city bar; quakes by magnitude band). Fire points
  (FIRMS `place=null`) get the app's **nearest-city labeling** ported to `map/firePlace.ts` + city lists in
  `content/cities.ts` (from `core/domain *Regions.kt`); severity thresholds mirror `Fire.kt`/`QuakeUi.kt`.
- **Help points are a LIST** (`SheltersPage`), not a map layer: per-card **Cómo llegar** (Google Maps
  directions), call, accepts/hours, verified badge, **type filter + city filter** (city = nearest known
  city), and the same revertible near-me toggle. **Candidate to standardize on the apps** (flip them to
  hazards-on-map + help-points-list). **Data-window notes** surfaced: quakes ~30 d (USGS FDSN default),
  wildfires ~48 h (FIRMS `dayRange=2`), aid/Búsqueda/A-salvo = last 30 d.
- **Guía is server-driven** — see the central guide endpoint below.
**Serving/build**: `routes/Routing.kt` `staticResources("/app", "app")` + `/app`→`/app/` redirect
(before the `/` catch-all, like `/console`); **`:server:buildWebapp`** (Exec npm build + Copy
`dist`→`resources/app`) mirrors `buildLanding`/`buildConsole`; CI (`ci.yml` deploy + `release.yml`) runs
it, so run it by hand only for a local check or a Node-less deploy. CI's **`web-test`** job (matrix
webapp + console) runs `npm ci && tsc --noEmit && npm test` and gates the deploy — and `release.yml` has the
same job gating its server jar (the Gradle bundle tasks only `vite build`). `ci.yml` runs with a read-only
`GITHUB_TOKEN` (`permissions: contents: read`), and the `web-test` checkouts don't persist credentials. `webapp/dist` is git-ignored
(`webapp/.gitignore`, like `console/`). The marketing landing links to it ("App web" nav + hero button). Read-only in v1 (no
posting/moderation from the web).

### Central guide endpoint (`GET /api/guide?country=&lang=`) — shared source of truth
`server/.../routes/GuideRoutes.kt` + `content/GuideContent.kt` + `routes/dto/GuideDto.kt` serve the
emergency guide as **one source for all platforms**: per-country **emergency numbers** (ported from
`core/domain EmergencyDirectory.kt`) + **safety tips** loaded from bundled `resources/guide/tips_{es,en}.json`
(extracted from the app's `strings.xml` — 18 tips across before/during/after/mental/animals). 7 tips
also carry a wordless **storyboard** (`GuideTip.steps` = `[{img, caption}]`, extracted from the app's
`story_*` captions); the 21 images are bundled in **`webapp/public/story/`** and served at `/app/story/`
(gate-free, non-`/api`). The web **Guía** renders them (a "Ver ilustración" toggle) and adds **text-to-speech**
("Escuchar"/Listen) via the browser **Web Speech API** (`webapp/src/tts.ts`, mirrors the app's
`Speaker` + `tipSpeechText`) — accessibility parity with the app for low-vision / non-reading users.
Public, no DB, cached; unknown country → CO, unknown lang → es. **Future:**
migrate the mobile/desktop apps off their local `strings.xml`/`EmergencyDirectory.kt` to this endpoint —
needs **id/it** tips added to the JSON first. Covered by `GuideContentTest`.

## Accessibility

The app targets users with disabilities in a high-stress context. Conventions to keep:
- **Never convey meaning by color alone** — e.g. `MagnitudeBadge` announces magnitude + a severity
  word ("fuerte"/"strong") via `contentDescription`, and its text color is chosen for contrast.
- Mark section titles with `Modifier.semantics { heading() }` for screen-reader navigation.
- Loading/error containers use `liveRegion = LiveRegionMode.Polite` so state changes are announced.
- Interactive controls keep a **≥48dp** touch target (`heightIn(min = 48.dp)` on call buttons).
- **Calling is platform-specific** (`ui/platform` `PhoneCaller`, `expect/actual` — NOT the common
  `LocalUriHandler.openUri("tel:…")`, which silently failed on iOS when a user-typed number had
  spaces/dashes, since `NSURL(string:)` returned `nil`). `rememberPhoneCaller()` **sanitizes** the
  number first (keeps a leading `+`, digits, `*`/`#`; drops the rest) then: **Android** launches the
  system dialer via `ACTION_DIAL`; **iOS** opens `tel:` through `UIApplication.openURL:options:` when
  `canOpenURL` is true (a real iPhone) — on the **Simulator / iPad / iPod** (no Phone app, an Apple
  limitation `tel:` can't work around) it falls back to copying the number to the clipboard;
  **Desktop (JVM)** tries a `tel:` hand-off (macOS FaceTime / a registered VoIP app) and otherwise
  copies the number to the clipboard (no dialer on desktop). All the call buttons (help directory,
  shelters, board, search, SOS + responder) go through it. `mailto:`/`https` links still use
  `LocalUriHandler` (they work cross-platform).
- **Opening a location in maps is platform-specific too** (`ui/platform` `MapLauncher`, `expect/actual`,
  mirroring `PhoneCaller`) — required by **App Store Guideline 4**, which rejected a build for sending
  users only to a third-party maps app. `rememberMapLauncher().open(lat, lon, label)`: **iOS** launches
  the **native Apple Maps** app via a `https://maps.apple.com/?ll=…&q=…` universal link (coordinate only
  in the URL, so it's never a `nil` NSURL; https needs no `LSApplicationQueriesSchemes`); **Android**
  hands off to the default maps app via a `geo:` `ACTION_VIEW` intent (chooser if several); **Desktop
  (JVM)** opens OpenStreetMap in the browser. Used by the shelter/help-point "Cómo llegar" (`ShelterCard`,
  shared by the list + the map's marker bottom sheet) and the SOS responder "Ver en el mapa" — both
  previously opened a Google Maps URL via `LocalUriHandler`.
- All user-facing text is localized via Compose Resources (ES default / EN) and uses `sp`/theme
  typography so it scales with the system font size.

## Navigation (5 bottom tabs, kept ≤5 for accessibility). Tab icons are **monochrome bundled vector
drawables** (`composeResources/drawable/ic_*.xml`, rendered via `Icon(painterResource(...))` so the nav
bar tints them a single colour), not emoji.
**Resumen** (Overview — the **first tab / start destination**) · **Centros de ayuda** (map) · **Red de
ayuda** (mutual-aid board) · Refugios (shelters) · **Guía** (a `FilterChip` toggle between official
Channels and safety Tips — merged so we stay at 5 tabs). Nav labels are centered, single-line.
- The **map tab** (`DisasterMap`, `feature/map`) is **help points only** — it plots the official
  shelters (coloured by `ShelterType`, **labelled with the site name** via a `SymbolLayer`); the quake
  is **never drawn here**. The base map is **OpenFreeMap "Liberty"** vector tiles (`BaseStyle.Uri`,
  free/no-API-key OSM streets + place labels — set this or MapLibre falls back to the label-less
  `BaseStyle.Demo`, which is why the map looked blank before). By default it centres on the help points
  whose city is in the featured quake's affected regions (fallback: all points' centroid, then
  Colombia). A **"Cerca de mí"** FAB requests device location (`core:location` `LocationProvider`,
  on-demand so no unprompted permission), shows a **user dot** (`userLat/userLon`), filters to the
  **nearest 8** (`Geo.distanceKm`) and recentres — the camera follows any focus change through a
  `LaunchedEffect { cameraState.animateTo(...) }` (firstPosition only seeds frame 0). **Tapping a
  center opens a `ModalBottomSheet`** (`ShelterCard`) that now shows **distance from you** (when known)
  and a **"Cómo llegar"** button opening the coords in the device's native maps app via `ui/platform
  MapLauncher` (Apple Maps on iOS — App Store Guideline 4).
  The map needs network for tiles; bundling offline tiles (pmtiles) is a deliberate future task.
- The **Overview tab** (`ui/overview/OverviewScreen`, replaces the old list) summarizes the situation.
  It has a **country switcher** at the top and is wrapped in a **`PullToRefreshBox`** (pull to retry;
  the error state also shows a Retry button — a network hiccup or the server not-yet-reachable at
  launch is recoverable without a restart). It shows:
  a **quake bubble** (the **strongest** recent quake — `pickFeaturedQuake` in `App.kt`: strongest by
  magnitude within the last 30 days, NOT the impact-ranked first nor the newest, so a sparsely-seeded
  country like Indonesia doesn't headline a nearby aftershock over a distant major quake; tapping it
  pushes `ROUTE_QUAKE_DETAIL` = `QuakeDetailScreen` with its **réplicas**, the *only* place quake detail
  appears). Because "strongest" hides a **fresh but weaker** quake (a real event that happened today but
  is smaller than a prior one in the feed), a second **"Actividad reciente" bubble** shows the **newest**
  quake — `core/domain/util/QuakeRecency.kt` `mostRecentQuake(...)`: the max-`timeMillis` event, but
  only when it's within a **48 h** window (`RECENT_QUAKE_WINDOW_MS`) **and** isn't already the headline
  (`excludeId = featured.id`, so no duplicate). Both bubbles show a **"Hoy" badge** when their quake is
  `isToday` (< 24 h); the featured bubble keeps an **absolute** timestamp (a possibly-historical "most
  relevant" event) while the recent bubble uses **relative** time ("hace N h", reusing `relativeAgo` +
  the `time_*` strings) — the deliberate absolute/relative split is the point of the two cards. Tapping
  either sets `selectedQuake` (mirrors `selectedFire`) and the detail route renders
  `selectedQuake ?: featuredQuake` with that quake's own affected places + réplicas. Covered by
  `QuakeRecencyTest`. **Overview redesign (2026-09):** a **StatusHeader** now leads — at-a-glance
  **count chips** (sismos 30d · incendios activos · centros · red de ayuda, each tappable to its
  route/tab; disabled when 0 for hazards), an **"Actualizado · hace N min"** freshness stamp
  (`lastUpdatedMillis` = a `remember(state.quakes, firesState.fires)` timestamp, no VM change), a quick
  **"Estoy a salvo"** shortcut (deep-links to Búsqueda → A-salvo via a hoisted `searchMode`), and, when
  there are **no active hazards**, a reassuring **"Sin alertas activas"** card linking to the Guía. Each
  hazard figure is now **window-labelled** so it reads honestly: the quake bubble says *"El más fuerte de
  los últimos 30 días"* (`overview_quake_window`), the recent bubble *"El más reciente · últimas 48 h"*,
  and the fire bubble shows the **active-fire count + window** (`overview_fire_count` fed by
  `rankedFires.size` · `data_window_fires`). The **help-centers card is now short** — a single count
  (`overview_shelters_count_short`) + a quick link, plus the **nearest help point** (name + km) once the
  user grants location on demand (`onUseLocation` → the shared `fetchLocation`), replacing the old
  fragile address-tail per-city breakdown (`sheltersByLocation` removed). Then **aid network** offers vs
  requests (`BoardViewModel.summary`) and the **affected places** list. Réplicas
  come from `IdentifyAftershocksUseCase` (core/domain/usecase — spatial/temporal cluster heuristic,
  120 km / ±3 days, reusing `Geo.distanceKm`), surfaced via `QuakesViewModel.aftershocks(quake)`.
  The **Refugios list** (`ui/shelters SheltersScreen`) also gained a **type filter** (chips over the
  present `ShelterType`s) and a **revertible near-me** toggle (reuses the map's shared `userCoords`/
  `fetchLocation`; when on, sorts by `Geo.distanceKm` and shows each card's distance) — mirroring the web
  shelters list. **Product-strategy pivot (2026-09-14):** these round-1 changes are kept, but the
  once-planned "flip the mobile map to hazards-only" is **CANCELLED** — the apps and the webapp now serve
  **two different users** (see "Two product lenses" at the top). The mobile map instead went
  **location-first, help-centers-only**: opening the Map tab requests a fix once (`mapLocateAttempted`
  one-shot `LaunchedEffect` in `App.kt` ROUTE_MAP → `requestNearMe`), shows the nearest help centers
  centered on the user, and falls back to the country view when permission is denied; fire markers were
  removed from the app map (`markers = shelterMarkers`). Charts + hazards-on-a-map stay **web-only**.
- **Guide tips** each show a monochrome illustrative vector (`composeResources/drawable/tip_*.xml`) in
  the `TipCard`. `SafetyTipsScreen` groups tips by `Phase` (Before/During/After plus a **Mental health**
  section — line 192 opción 4 / 106 / 123, normal reactions, calming techniques, supporting children,
  and a community IG account flagged as *not* an official line — and an **Animals** section —
  evacuating with pets, foundations receiving aid, vet care, lost-pet finder; community channels
  flagged as *not* official). **Accessible tips (for low-vision / non-readers):** tapping a `TipCard`
  opens a `ModalBottomSheet` detail — larger title/body, plus (for the highest-value life-safety tips:
  Before/During/After earthquake **and the Animals "evacuate with pets" tip**) a **wordless
  step-by-step illustration storyboard** (numbered `story_*.png` — custom **project-owned** flat-teal
  art generated with Gemini, rendered full-color via `Image` not tinted `Icon`; see
  `composeResources/drawable/STORYBOARD_ASSETS.md` for provenance) with a short localized caption per
  step that doubles as the illustration's `contentDescription`. Each card and the sheet also carry an
  **"Escuchar" / Listen** button that reads the tip aloud via device **text-to-speech** — `ui/platform`
  `Speaker` (`expect/actual`, mirroring `PhoneCaller`): Android `TextToSpeech` (Context from
  `LocalContext`, shut down via `DisposableEffect`), iOS `AVSpeechSynthesizer` (device speech language),
  Desktop = none so `isAvailable=false` hides the button. Speech text is built by pure
  `core/domain util tipSpeechText(title, body)` (unit-tested). Storyboards default empty
  (`Tip.steps`), so tips without one still get the readable + Listen sheet.
- The board has two pushed routes (not tabs): `board_create` (manual "new post" form — contact is
  opt-in with a public-contact disclaimer, #3; the form now has a local **Vista previa → Publicar/Editar**
  review step before it POSTs, mirrored on the Lost & Found `SearchCreateScreen` — client-only, no server
  change) and `board_classify` (**"Pegar publicación"** — paste a
  social-media post's **text** → Claude structures it → the poster **reviews a preview and confirms**
  → queued for moderation; `ClassifyPostScreen` is two-step, "Analizar" → preview card + "Enviar a
  revisión"/"Editar", with a how-to for turning an IG/FB post into pasteable text and an "unreadable"
  message when a link/screenshot is pasted). **Device-gated resolve** (#4):
  posts this device created show a **"Marcar como resuelto"** button that closes them via
  `POST /api/board/{id}/resolve` — the owner secret from the create response is persisted locally in
  `core/data` `settings/PostOwnershipStore` (okio JSON, sibling to `CountryStore`), and
  `BoardViewModel` exposes the owned ids so only the owning device sees the affordance. **SOS is a persistent
  red `Button` in the `TopAppBar`** (top-right, always one tap away; hidden on the SOS screen + moderator
  flows — moderation shows "Sign out" instead). (A bottom-anchored SOS FAB was tried in the 2026-09 sweep but
  **reverted** — it overlapped scroll content, e.g. the Overview footer, and clashed with the per-screen
  bottom-right FABs on Board/Búsqueda/Map.) It routes
  to the `sos` screen — **help-only**: a large "PEDIR AYUDA" button, a **live "location ready ✓/✗" chip**
  (`SosViewModel.prepareLocation()` acquires a fix on screen-open so the user knows what the rescuer gets
  BEFORE sending, and the send reuses it), the offline beacon, and the emergency call. Android now takes a
  **fresh one-shot GPS fix** (`getCurrentLocation`, ≤8s, falls back to last-known) instead of only stale
  last-known. The **"Estoy a salvo" check-in moved to Búsqueda y reencuentro → A salvo** (`ui/search`, next to
  the public list it feeds): a rationale + an "Estoy a salvo" FAB → name + Publicar/Cancelar →
  `SafeViewModel.sendSafe` (offline-first via the `SosOutbox`; queued when there's no signal). The Overview
  StatusHeader's "Estoy a salvo" shortcut deep-links straight to that A-salvo tab (hoisted `searchMode`).
  The board and both Búsqueda tabs are now wrapped in a **`PullToRefreshBox`** (like Overview). The **aid
  board** also has a best-effort **"nearest first"** near-me toggle (`BoardViewModel.toggleNearMe` +
  `core/domain RegionLocate` matches each post's region NAME to a `CountryRegions` city → `Geo.distanceKm`;
  unmatched posts sink). The **Guide → Tips** reorder to **During/After-first when a hazard is active**
  (`GuideScreen(hazardActive=…)` → `SafetyTipsScreen`), and the **first-run country picker** lists
  Colombia first, then the device-locale country with a "Sugerido" badge (`Country.pickerOrder`,
  `ui/settings deviceRegionCode` expect/actual); badges wrap under the country name.
- **Moderation is all-countries by default, with a country filter + badge** (not a hard scope — nothing
  goes unmoderated). The board moderation queue (`ui/moderation`) and the SOS responder view (`ui/sos`)
  show a **country badge** on every card (`ui/CountryFilterUi` `CountryBadge`, flag+code from the
  `Country` enum) and a **`CountryFilterRow`** (Todos + the 5). In the **app** the filter defaults to the
  selected country (seeded from `App.kt`); the **web console** defaults to **Todos** (a single selector in
  `ModerationPanel` scoping board/SOS/Búsqueda/Puntos; Búsqueda/Puntos fall back to CO under Todos since
  those public reads are country-scoped). `Moderation`/`SosResponder` VMs carry a `country` filter threaded
  into the `?country=` API calls.

## Roadmap
Done: **Overview home (quake bubble at the bottom + réplicas, shelters-per-location, aid counts,
affected places)** + **help-points-only MapLibre map (Android/iOS) with a real street base map
(OpenFreeMap "Liberty" vector tiles, no API key), site-name pin labels, "Cerca de mí" geolocation
(nearest-8 filter + user dot via `core:location`, camera follows focus via `animateTo`), and a
per-point "Cómo llegar"/distance callout** + **nationwide
official help points (Cruz Roja seccionales per department capital, plus V8 Chocó/Valle affected-place
points)** + offline **guide (channels + tips: Before/During/After + Mental health + Animals, with
per-tip illustrations)** + **moderated shelters/acopios** + **mutual-aid resource board** +
**geolocated SOS + "I'm safe" check-in** + **offline SOS outbox (persist + auto-retry)** + **AI
paste-and-classify board flow (Claude → moderated pending posts)** + **moderator login + in-app
moderation queue** + **monochrome bundled-vector tab icons** + **accessibility pass**. Server
Postgres/Exposed/Flyway is live (8 migrations). **iOS location (CoreLocation) is done** — SOS now
attaches precise coordinates on iOS too. **The full iOS app now compiles and the framework links
via Gradle** (`:composeApp:linkDebugFrameworkIosSimulatorArm64`) after fixing the `feature:map`
source-set wiring; the one-time Xcode SPM step for MapLibre's native SDK **is done** (package
`maplibre-gl-native-distribution` 6.25.1, product `MapLibre`; `Config.xcconfig` sets the required
`OTHER_LDFLAGS = -framework ComposeApp -framework MapLibre` order). **The in-app SOS responder view is
done** — a logged-in moderator opens it from the moderation queue and sees submitted SOS alerts + "I'm
safe" check-ins (filterable), with map/call actions, an **attended/notified lifecycle** (archive /
reopen / permanent-delete, `handled_at`/`handled_by`), and a **pending-vs-handled stats row**. Next:
desktop map (Java 25); push notifications; a map view of active SOS; Room offline cache. (**Done:**
in-app moderator form to add shelters/collection points with a map-tap location picker; **fixed** the
shaded fat jar applying 0 Flyway migrations — see the Flyway + fat jar note — so Heroku deploys now
migrate correctly; **whistle/flashlight SOS** — the offline emergency beacon, see `:core:beacon` below.)

**Offline emergency beacon** (`:core:beacon`, on the SOS screen): a battery-guarded **light + sound**
beacon that flashes the torch and sounds an alarm in the international **SOS Morse** pattern
(`··· ——— ···`) so nearby rescuers can find someone when there's no signal — **fully offline** (local
torch/speaker only, no network). Battery-first by design (the user's explicit constraint): SOS Morse is
**duty-cycled** (emitter off ~60% of each cycle, far less drain than a steady strobe/siren) and it
**auto-stops after a bounded ~30s burst** (re-tap to repeat) with a **battery-warning confirmation**
before it starts. Shared logic (SOS-morse loop, ~30s cap, light/sound live toggles, guaranteed
hardware-off in `finally` on cancel/completion) lives in commonMain `EmergencyBeacon` over an
`expect createBeaconDevice()`; **Android** = `CameraManager.setTorchMode` torch + `ToneGenerator`
(STREAM_ALARM), needs `AndroidBeaconContext` set in MainActivity; **iOS** = `AVCaptureDevice` torch +
looping `AVAudioPlayer` (Playback session, sounds through the silent switch); **Desktop (JVM)** = no
torch + `javax.sound` Clip. The tone is a pure-Kotlin generated sine WAV (`ToneWav`) consumed by
iOS/Desktop. Wired via DI `single { createBeaconDevice() }` + `single { EmergencyBeacon(get()) }` into
`SosViewModel` (start/stop as a `viewModelScope` job — cancel = stop). Covered by `MorseTest`,
`ToneWavTest`, `EmergencyBeaconTest` (fake device + virtual time asserts auto-stop + cleanup).

### Architecture: layer-first, deliberately (decided 2026-08-16)
The app is **layer-first**, not feature-first: the backbone is the `core:*` layer modules
(`domain`, `data`, `presentation`, `designsystem`, `location`, `media`), and **feature UI lives in
`composeApp`** as `ui/*` packages (`ui/overview`, `ui/quakes`, `ui/board`, `ui/shelters`, `ui/help`,
`ui/tips`, `ui/guide`, `ui/sos`, `ui/auth`, `ui/moderation`, `ui/admin`, `ui/search`) with their VMs +
`di` wiring. **A module is created only when platform code or reuse demands it** — hence `feature:map`
and `core:media` (expect/actual) and `core:location`, but everything else stays a package. Consistency
pass on 2026-08-16: the old half-module `:feature:quakes:domain` (domain-only, UI in composeApp) was
**folded into `core:domain/usecase`**, and the `media` image-picker (expect/actual platform code that
had been sitting inside composeApp) was **promoted to `:core:media`**. Full per-feature `:feature:*`
extraction remains a deliberate non-goal for a solo/pre-launch project (the payoff — build parallelism,
compile-enforced boundaries — mostly matters at larger scale); revisit post-launch, and the
`convention.kmp.library` plugin (pending) is the enabler if we ever do.

**Lost & Found / reunification** (`ui/search`): reachable from the aid board ("Búsqueda y reencuentro"),
it lists community reports of **lost/found pets and people** (`SearchViewModel` over `SearchRepository`
→ `/api/search`), filterable by subject (pet/person) and state (lost/found), **direct-post** (no
moderation on submit). A top **[Reportes | A salvo]** toggle switches to the **public "I'm safe"
reassurance list** (`SafeViewModel` over `SosRepository.listPublicSafe(country)` → `GET /api/sos/safe`):
read-only cards showing **name · city · "hace N min"** (relative time via pure `core/domain util
RelativeTime.relativeAgo`), for the selected country. A SAFE check-in is **inherently public** — the SOS
screen's "Estoy a salvo" now needs a **name** and shows a **Publicar/Cancelar** confirm before it posts
(no private-only path; publish or discard). No precise location/phone is ever public. A **logged-in
moderator** browsing the "A salvo" list sees a per-card **Eliminar** (confirm) for fake/mocking posts —
`SearchScreen(onSafeDelete=…)` gated by `session != null`, `SafeViewModel.delete` →
`SosRepository.delete` → `DELETE /api/sos/{id}` (same as the console's SOS tab); plus the 60-day purge.
The **app SOS responder view is SOS-only** (safe check-ins are the public list, moderatable there + the
console). A **logged-in moderator** browsing the list sees a per-card **Eliminar** (confirm
dialog) that removes an abusive report — `SearchScreen(onDelete=…)` gated by `session != null` in `App()`,
`SearchViewModel.delete` → `SearchRepository.delete` → `DELETE /api/search/{id}` (admin); regular users
never see it. (Console has the same via the Moderation → Búsqueda tab.) Reports carry an **optional photo**: `core:media`'s `ImagePicker` (expect/actual — Android system
photo-picker + `TakePicturePreview` camera; iOS `UIImagePickerController`; Desktop = file chooser, no
camera; all downscale to ~1280 px JPEG) captures it, `SearchApi.uploadPhoto` multipart-uploads to
`POST /api/photos`, and thumbnails load via **Coil 3** (`AsyncImage`) through the app's shared Ktor
client (so `X-App-Key` is attached — set via `setSingletonImageLoaderFactory` in `App()`). The aid board
also gained a **resource-type filter** (kept in the hoisted `BoardViewModel`, so it survives tab switches).
