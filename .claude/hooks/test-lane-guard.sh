#!/usr/bin/env bash
# Checks lane-guard.py against hook inputs with a known verdict: 0 lets the call through, 2 blocks it.
# Run from anywhere: bash .claude/hooks/test-lane-guard.sh   (needs jq)
set -u
ROOT="$(git -C "$(dirname "$0")" rev-parse --show-toplevel)"
GUARD="$ROOT/.claude/hooks/lane-guard.py"
TMP="${TMPDIR:-/tmp}"
S="server/src/main/kotlin/com/jyodroid/kunasismoayuda/server"
C=composeApp/src/commonMain/kotlin/com/jyodroid/kunasismoayuda
pass=0
fail=0

# case <lane> <expected exit> <description> <tool_name> <tool_input JSON> [cwd]
case_() {
  local lane=$1 want=$2 desc=$3 tool=$4 input=$5 cwd=${6:-$ROOT}
  local got
  jq -n --arg t "$tool" --argjson i "$input" --arg c "$cwd" '{tool_name:$t, tool_input:$i, cwd:$c}' \
    | python3 -I "$GUARD" "$lane" >/dev/null 2>&1
  got=$?
  if [ "$got" = "$want" ]; then pass=$((pass + 1)); else
    fail=$((fail + 1)); echo "FAIL [$lane] $desc: expected $want, got $got"; fi
}
write() { jq -n --arg p "$1" --arg c "${2:-x}" '{file_path:$p, content:$c}'; }
edit() { jq -n --arg p "$1" --arg o "${2:-a}" --arg n "${3:-b}" '{file_path:$p, old_string:$o, new_string:$n}'; }
bash_() { jq -n --arg c "$1" '{command:$c}'; }

# --- web lane: files
case_ web 0 "webapp component" Edit "$(edit "$ROOT/webapp/src/App.tsx")"
case_ web 0 "console file, relative path" Write "$(write console/src/x.ts)"
case_ web 0 "landing page" Edit "$(edit "$ROOT/landing/index.html")"
case_ web 0 "scratchpad file" Write "$(write "$TMP/lane-guard-test/shot.js")"
case_ web 2 "server file" Write "$(write "$ROOT/$S/routes/X.kt")"
case_ web 2 "client file" Write "$(write "$ROOT/$C/App.kt")"
case_ web 2 "root doc" Edit "$(edit "$ROOT/CLAUDE.md")"
case_ web 2 "escape with .." Write "$(write "$ROOT/webapp/../server/x.kt")"
case_ web 2 "claude config" Write "$(write "$ROOT/.claude/settings.json")"
case_ web 2 ".env file" Write "$(write "$ROOT/webapp/.env.production")"
case_ web 2 "dist output" Write "$(write "$ROOT/webapp/dist/index.html")"
case_ web 2 "dangerouslySetInnerHTML" Edit "$(edit "$ROOT/webapp/src/sections/BoardPage.tsx" a '<div dangerouslySetInnerHTML={x} />')"
case_ web 0 "a test may name it" Edit "$(edit "$ROOT/console/src/App.test.tsx" a '"dangerouslySetInnerHTML"')"

# --- server lane: files
case_ server 0 "service" Write "$(write "$ROOT/$S/services/XService.kt")"
case_ server 2 "webapp file" Edit "$(edit "$ROOT/webapp/src/api.ts")"
case_ server 2 "built bundle" Write "$(write "$ROOT/server/src/main/resources/app/index.html")"
case_ server 2 "landing bundle" Write "$(write "$ROOT/server/src/main/resources/web/index.html")"
case_ server 2 "flyway plugin file" Edit "$(edit "$ROOT/server/src/main/resources/META-INF/services/org.flywaydb.core.extensibility.Plugin")"
case_ server 2 "applied migration" Edit "$(edit "$ROOT/server/src/main/resources/db/migration/V1__init.sql")"
case_ server 0 "new migration" Write "$(write "$ROOT/server/src/main/resources/db/migration/V999__lane_guard_test.sql")"
case_ server 2 "route imports Exposed" Edit "$(edit "$ROOT/$S/routes/FireRoutes.kt" a 'import org.jetbrains.exposed.sql.transactions.transaction')"
case_ server 2 "route references infrastructure" Edit "$(edit "$ROOT/$S/routes/FireRoutes.kt" a 'val r = infrastructure.X()')"
case_ server 2 "route imports Koin" Edit "$(edit "$ROOT/$S/routes/FireRoutes.kt" a 'import org.koin.ktor.ext.inject')"
case_ server 0 "Routing.kt may use Koin" Edit "$(edit "$ROOT/$S/routes/Routing.kt" a 'import org.koin.ktor.ext.inject')"
case_ server 0 "RouteSecurity.kt may use Koin" Edit "$(edit "$ROOT/$S/routes/RouteSecurity.kt" a 'import org.koin.ktor.ext.get')"
case_ server 0 "repository uses Exposed" Edit "$(edit "$ROOT/$S/infrastructure/X.kt" a 'import org.jetbrains.exposed.sql.*')"

# --- client lane: files
case_ client 0 "compose screen" Edit "$(edit "$ROOT/$C/ui/overview/OverviewScreen.kt")"
case_ client 0 "core module" Write "$(write "$ROOT/core/domain/src/commonMain/kotlin/X.kt")"
case_ client 0 "map feature" Edit "$(edit "$ROOT/feature/map/build.gradle.kts")"
case_ client 0 "iOS file" Edit "$(edit "$ROOT/iosApp/iosApp/Info.plist")"
case_ client 2 "version catalog" Edit "$(edit "$ROOT/gradle/libs.versions.toml")"
case_ client 2 "server file" Edit "$(edit "$ROOT/$S/Application.kt")"
case_ client 2 "build output" Write "$(write "$ROOT/composeApp/build/x.txt")"
case_ client 2 "tel: through openUri" Edit "$(edit "$ROOT/$C/ui/shelters/ShelterCard.kt" a 'uriHandler.openUri("tel:$phone")')"
case_ client 2 "google maps link" Edit "$(edit "$ROOT/$C/ui/shelters/ShelterCard.kt" a 'openUri("https://www.google.com/maps?q=1,2")')"
case_ client 0 "PhoneCaller" Edit "$(edit "$ROOT/$C/ui/shelters/ShelterCard.kt" a 'caller.call(phone)')"
case_ client 2 "iOS version bump" Edit "$(edit "$ROOT/iosApp/Configuration/Config.xcconfig" 'MARKETING_VERSION=1.6.0' 'MARKETING_VERSION=1.7.0')"
case_ client 0 "other xcconfig line" Edit "$(edit "$ROOT/iosApp/Configuration/Config.xcconfig" 'A=1' 'A=2')"

# --- reviewer lane: files
case_ reviewer 2 "any repo file" Write "$(write "$ROOT/webapp/src/x.ts")"
case_ reviewer 0 "scratchpad file" Write "$(write "$TMP/lane-guard-test/notes.md")"

# --- Bash, every lane
for lane in server web client reviewer; do
  case_ $lane 0 "git status" Bash "$(bash_ 'git status --short && git diff --stat')"
  case_ $lane 0 "git -C log" Bash "$(bash_ "git -C $ROOT log --oneline -5")"
  case_ $lane 0 "git stash list" Bash "$(bash_ 'git stash list')"
  case_ $lane 0 "git fetch" Bash "$(bash_ 'git fetch origin main')"
  case_ $lane 2 "git commit" Bash "$(bash_ 'git add -A && git commit -m x')"
  case_ $lane 2 "git checkout" Bash "$(bash_ 'cd webapp; git checkout -- src')"
  case_ $lane 2 "git stash" Bash "$(bash_ 'git stash')"
  case_ $lane 2 "git branch create" Bash "$(bash_ 'git branch feature-x')"
  case_ $lane 2 "git push" Bash "$(bash_ 'git push origin HEAD')"
  case_ $lane 2 "git push heroku" Bash "$(bash_ 'git push heroku main')"
  case_ $lane 2 "git subtree" Bash "$(bash_ 'git subtree split --prefix server -b x')"
  case_ $lane 2 "heroku" Bash "$(bash_ 'heroku config -a kuna-ayuda')"
  case_ $lane 2 "stage" Bash "$(bash_ './gradlew :server:stage')"
  case_ $lane 2 "copy bundles" Bash "$(bash_ './gradlew :server:buildWebapp')"
  case_ $lane 2 "flyway" Bash "$(bash_ './gradlew flywayMigrate')"
  case_ $lane 0 "server tests" Bash "$(bash_ './gradlew :server:test --tests "*FireServiceTest" 2>&1 | tail -20')"
  case_ $lane 0 "web build" Bash "$(bash_ 'cd webapp && npm run build 2>&1 | tail -20')"
  case_ $lane 0 "write to scratchpad" Bash "$(bash_ "echo x > $TMP/lane-guard-test/out.txt 2>/dev/null")"
  case_ $lane 0 "heredoc to scratchpad" Bash "$(bash_ "cat <<'EOF2' > $TMP/lane-guard-test/s.js
const a = '>' + \"quoted\";
EOF2
node $TMP/lane-guard-test/s.js")"
done

# --- Bash, lane-specific writes
case_ web 0 "sed -i in webapp" Bash "$(bash_ "sed -i '' 's/a/b/' webapp/src/x.ts")"
case_ web 2 "sed -i in server" Bash "$(bash_ "sed -i '' 's/a/b/' server/build.gradle.kts")"
case_ web 2 "redirect into server after cd" Bash "$(bash_ 'cd server && echo x > src/x.kt')"
case_ server 0 "redirect inside server after cd" Bash "$(bash_ 'cd server && echo x > src/x.kt')"
case_ server 2 "cp into webapp" Bash "$(bash_ 'cp /tmp/a webapp/src/a.ts')"
case_ server 2 "rm -rf in repo" Bash "$(bash_ 'rm -rf server/build')"
case_ client 2 "cp into console" Bash "$(bash_ 'cp /tmp/a console/src/a.ts')"
case_ client 0 "write in core" Bash "$(bash_ 'echo x > core/domain/x.txt')"
case_ web 0 "rm -rf in scratchpad" Bash "$(bash_ "rm -rf $TMP/lane-guard-test")"
case_ reviewer 2 "redirect into repo" Bash "$(bash_ 'echo x > webapp/a.txt')"
case_ reviewer 2 "tee into repo" Bash "$(bash_ 'ls | tee notes.txt')"
case_ reviewer 2 "touch in repo" Bash "$(bash_ 'touch webapp/src/a.ts')"
case_ reviewer 2 "mkdir in repo" Bash "$(bash_ 'mkdir -p webapp/shots')"
case_ reviewer 0 "cp from repo to scratchpad" Bash "$(bash_ "cp webapp/src/index.css $TMP/lane-guard-test/")"
case_ reviewer 0 "a run from the repo dir" Bash "$(bash_ 'cd webapp && npx vite --port 5199')"

# --- wrapped shells, variables, read-only mentions (review 2026-12-14)
case_ web 2 "git commit inside bash -c" Bash "$(bash_ 'bash -c "git commit -m x"')"
case_ web 2 "write into server inside sh -c" Bash "$(bash_ "sh -c 'echo x > server/a.kt'")"
case_ web 2 "git push inside eval" Bash "$(bash_ 'eval git push origin main')"
case_ web 0 "grep that only names a build task" Bash "$(bash_ 'grep -rn \"buildWebapp\" .github/workflows')"
case_ web 2 "gradle running a build task" Bash "$(bash_ './gradlew :server:buildWebapp')"
case_ reviewer 0 "rsync to a scratchpad variable" Bash "$(bash_ "S=$TMP/lane-guard-test && rsync -a webapp/ \$S/web/")"
case_ reviewer 2 "redirect into repo via a variable" Bash "$(bash_ 'D=webapp && echo x > $D/a.txt')"
case_ web 2 "rm -rf of an unknown variable" Bash "$(bash_ 'rm -rf $UNSET_LANE_GUARD_VAR/x')"

# --- round-2 bypasses (review 2026-12-14)
case_ web 2 "cd inside a subshell does not persist" Bash "$(bash_ '(cd /tmp); touch server/x')"
case_ web 2 "relative write after cd \$(...)" Bash "$(bash_ 'cd /tmp && cd $(git rev-parse --show-toplevel) && touch server/x')"
case_ web 2 "relative write after cd -" Bash "$(bash_ 'cd /tmp; cd -; touch server/x')"
case_ web 2 "heredoc fed to bash" Bash "$(bash_ "bash <<'EOS'
touch server/x
EOS")"
case_ web 2 "bash -c nested 4 deep" Bash "$(bash_ "bash -c \"bash -c 'bash -c \\\"bash -c true\\\"'\"")"
case_ web 2 "write to a command-substitution path" Bash "$(bash_ 'D=$(pwd); touch $D/server/x')"
case_ reviewer 2 "reviewer rm -rf of an unknown variable" Bash "$(bash_ 'rm -rf $UNSET_LANE_GUARD_VAR/x')"
case_ web 0 "subshell cd into scratch then absolute write" Bash "$(bash_ "(cd $TMP && touch $TMP/lane-guard-test/ok.txt)")"
case_ web 0 "write to mktemp" Bash "$(bash_ 'echo x > $(mktemp)')"

# --- round-3 bypasses (review 2026-12-14)
case_ reviewer 2 "mktemp -p into the repo" Bash "$(bash_ "echo x > \$(mktemp -p $ROOT/webapp)")"
case_ reviewer 2 "mktemp -d then dot-dot out" Bash "$(bash_ "echo x > \$(mktemp -d)/../../x")"
case_ reviewer 2 "unparseable dollar-quote write" Bash "$(bash_ "echo \$'it\\'s' > $ROOT/CLAUDE.md")"
case_ web 0 "file inside a fresh mktemp -d" Bash "$(bash_ 'echo x > $(mktemp -d)/out.txt')"

# --- misconfiguration fails closed
echo '{}' | python3 -I "$GUARD" nobody >/dev/null 2>&1
if [ $? = 2 ]; then pass=$((pass + 1)); else fail=$((fail + 1)); echo "FAIL unknown lane should block"; fi

echo '[]' | python3 -I "$GUARD" web >/dev/null 2>&1
if [ $? = 2 ]; then pass=$((pass + 1)); else fail=$((fail + 1)); echo "FAIL non-object input should block"; fi

echo "lane-guard: $pass passed, $fail failed"
[ "$fail" = 0 ]
