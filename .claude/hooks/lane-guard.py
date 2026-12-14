"""PreToolUse guard that keeps a subagent inside its lane.

Run from a subagent's frontmatter hook as:

    python3 -I "$CLAUDE_PROJECT_DIR/.claude/hooks/lane-guard.py" <lane>

where <lane> is one of: server, web, client, reviewer.

Reads the hook's JSON on stdin. Exit 0 lets the tool call through; exit 2 blocks it, and the
message on stderr is what the subagent reads. The lanes and why each rule exists are in
.claude/agents/jefe-de-equipo.md (the team lead) and the root CLAUDE.md.

What it checks:
- Edit / Write / MultiEdit / NotebookEdit: the file must be inside the lane (paths outside the
  repository, such as the scratchpad, are always allowed), plus a few cheap architecture rules on
  the new text that mirror rules the test suites already enforce.
- Bash: git commands that change the repository, deploys, Heroku, Flyway against a database, the
  :server:build{Landing,Console,Webapp} copy tasks, and
  files the command writes (redirections, tee, sed -i, rm, mv, cp, touch, mkdir...) that land in
  the repository outside the lane. This part is a text heuristic: a script that writes files from
  inside an interpreter (python -c, node -e) is not seen. It is a seat belt, not a sandbox.
"""

import json
import os
import re
import shlex
import subprocess
import sys

LANES = ("server", "web", "client", "reviewer")

# Repository-relative prefixes each lane may write to.
LANE_PREFIXES = {
    "server": ("server/",),
    "web": ("webapp/", "console/", "landing/"),
    "client": ("composeApp/", "core/", "feature/", "iosApp/"),
    "reviewer": (),
}

# Inside an allowed prefix but still not the lane's to write.
FORBIDDEN = {
    "server": (
        (re.compile(r"^server/src/main/resources/(web|console|app)/"),
         "server/src/main/resources/{web,console,app}/ are built bundles; only the jefe runs "
         ":server:buildLanding / buildConsole / buildWebapp"),
        (re.compile(r"^server/build/"), "server/build/ is build output"),
        (re.compile(r"^server/src/main/resources/META-INF/services/org\.flywaydb"),
         "the merged Flyway Plugin service file is regenerated only with a Flyway upgrade (CLAUDE.md, "
         "Flyway + fat jar); the jefe owns it"),
    ),
    "web": (
        (re.compile(r"^(webapp|console|landing)/\.env"), ".env* files hold configuration; the jefe changes them"),
        (re.compile(r"^(webapp|console|landing)/dist/"), "dist/ is build output"),
    ),
    "client": (
        (re.compile(r"(^|/)build/"), "build/ is build output"),
        (re.compile(r"^composeApp/google-services\.json$"), "google-services.json is configuration; the jefe changes it"),
    ),
    "reviewer": (),
}
MIGRATION = re.compile(r"^server/src/main/resources/db/migration/V\d+__[^/]+\.sql$")
ROUTES_DIR = re.compile(r"^server/src/main/kotlin/com/jyodroid/kunasismoayuda/server/routes/.+\.kt$")
# Route files that legitimately resolve services/repositories through Koin.
ROUTES_KOIN_OK = ("/Routing.kt", "/RouteSecurity.kt")
XCCONFIG = "iosApp/Configuration/Config.xcconfig"

GIT_BLOCKED = {
    "commit", "push", "add", "stash", "reset", "checkout", "switch", "rebase", "merge", "tag",
    "clean", "restore", "cherry-pick", "revert", "am", "apply", "rm", "mv", "worktree",
    "update-ref", "update-index", "pull", "filter-branch", "replace", "notes", "gc", "prune",
}
GIT_SAFE_SUBCOMMANDS = {("stash", "list"), ("stash", "show"), ("worktree", "list"), ("tag", "-l"),
                        ("tag", "--list")}
# git global options that take a value as the next word.
GIT_VALUE_OPTIONS = {"-C", "-c", "--git-dir", "--work-tree", "--namespace", "--exec-path"}

WRITE_COMMANDS_ALL_ARGS = {"rm", "rmdir", "touch", "mkdir", "truncate", "chmod", "chown", "unlink"}
WRITE_COMMANDS_LAST_ARG = {"cp", "ln", "install", "rsync"}
SEPARATORS = {";", "&&", "||", "|", "&", "(", ")", "|&", ";;"}
REDIRECTS = {">", ">>", ">|", "&>", "&>>", "1>", "2>"}

# A here-document: the marker, the rest of its line (kept: it may hold a redirection), the body.
HEREDOC = re.compile(r"<<-?\s*(['\"]?)([A-Za-z_][A-Za-z0-9_]*)\1([^\n]*)\n.*?\n[ \t]*\2[ \t]*(?=\n|$)", re.S)


def block(reason):
    sys.stderr.write(
        "Blocked by the lane guard (.claude/hooks/lane-guard.py): " + reason + "\n"
        "Do not work around this. Report it back to the jefe de equipo in your final answer: "
        "the jefe does work outside your lane.\n"
    )
    sys.exit(2)


def repo_root(cwd):
    try:
        out = subprocess.run(["git", "-C", cwd or ".", "rev-parse", "--show-toplevel"],
                             capture_output=True, text=True, timeout=5)
        if out.returncode == 0 and out.stdout.strip():
            return os.path.realpath(out.stdout.strip())
    except Exception:
        pass
    project = os.environ.get("CLAUDE_PROJECT_DIR")
    return os.path.realpath(project) if project else None


def resolve(path, cwd):
    path = os.path.expanduser(os.path.expandvars(path))
    if not os.path.isabs(path):
        path = os.path.join(cwd, path)
    path = os.path.normpath(path)
    # Resolve symlinks of the part that exists (/tmp -> /private/tmp on macOS), keep the rest.
    head, tail = path, []
    while head and not os.path.exists(head) and head != os.path.dirname(head):
        head, part = os.path.split(head)
        tail.insert(0, part)
    return os.path.join(os.path.realpath(head), *tail) if tail else os.path.realpath(head)


def relative_to_repo(abs_path, root):
    if root is None:
        return None
    if abs_path == root:
        return ""
    if abs_path.startswith(root + os.sep):
        return abs_path[len(root) + 1:]
    return None


def check_write_target(lane, abs_path, root, new_file):
    """Blocks a write to abs_path that is outside the lane. Paths outside the repo pass."""
    rel = relative_to_repo(abs_path, root)
    if rel is None:
        return
    rel = rel.replace(os.sep, "/")
    if rel.startswith(".git/") or rel == ".git":
        block(f"{rel} is git's own data.")
    prefixes = LANE_PREFIXES[lane]
    if not prefixes:
        block(f"the {lane} lane is read-only: {rel} is inside the repository. "
              "Scratch files go in the scratchpad directory or $TMPDIR.")
    if not any(rel.startswith(p) or rel + "/" == p for p in prefixes):
        block(f"{rel} is outside the {lane} lane (it may write only under {', '.join(prefixes)}). "
              "Root docs (CLAUDE.md, README), gradle/ (the version catalog), .github/, .claude/, "
              ".run/ and the other lanes belong to the jefe or to the other specialists.")
    for pattern, why in FORBIDDEN[lane]:
        if pattern.search(rel):
            block(f"{rel}: {why}.")
    if lane == "server" and MIGRATION.match(rel) and applied_migration(rel, root):
        block(f"{rel} is already on origin/main, so it has been applied: never edit an applied "
              "migration (CLAUDE.md, Migration discipline). Add the next V{n+1}__description.sql instead.")


def applied_migration(rel, root):
    for ref in ("origin/main", "main"):
        try:
            ok = subprocess.run(["git", "-C", root, "rev-parse", "--verify", "--quiet", ref],
                                capture_output=True, timeout=5)
            if ok.returncode != 0:
                continue
            found = subprocess.run(["git", "-C", root, "cat-file", "-e", f"{ref}:{rel}"],
                                   capture_output=True, timeout=5)
            return found.returncode == 0
        except Exception:
            return False
    return False


def new_text_of(tool_input):
    parts = [tool_input.get("content"), tool_input.get("new_string"), tool_input.get("new_source")]
    for edit in tool_input.get("edits") or []:
        if isinstance(edit, dict):
            parts.append(edit.get("new_string"))
    return "\n".join(p for p in parts if isinstance(p, str))


def check_architecture(lane, rel, tool_input, abs_path):
    if rel is None:
        return
    rel = rel.replace(os.sep, "/")
    text = new_text_of(tool_input)
    if lane == "server" and ROUTES_DIR.match(rel):
        if re.search(r"^\s*import\s+org\.jetbrains\.exposed", text, re.M):
            block(f"{rel}: routes must not import Exposed. Go through a service (routes -> services -> "
                  "domain repositories -> infrastructure).")
        if re.search(r"\binfrastructure\.", text):
            block(f"{rel}: routes must not reference infrastructure/. Go through a service.")
        if not rel.endswith(ROUTES_KOIN_OK) and re.search(r"^\s*import\s+org\.koin", text, re.M):
            block(f"{rel}: routes must not touch Koin; resolve the service in Routing.kt and pass it "
                  "as a parameter.")
    if lane == "web" and re.match(r"^(webapp|console)/src/.+\.(ts|tsx)$", rel) and ".test." not in rel:
        if "dangerouslySetInnerHTML" in text:
            block(f"{rel}: no component renders a string as HTML. Community posts, names and SOS text "
                  "are user-written; render them as React text.")
    if lane == "client" and rel.endswith(".kt"):
        if re.search(r"openUri\(\s*\"tel:", text):
            block(f"{rel}: calls go through ui/platform rememberPhoneCaller() (CLAUDE.md, Accessibility: "
                  "openUri(\"tel:...\") silently fails on iOS).")
        if re.search(r"google\.[a-z.]+/maps|maps\.google\.", text):
            block(f"{rel}: open locations with ui/platform rememberMapLauncher() (Apple Maps on iOS; App "
                  "Store Guideline 4 rejected a Google Maps link).")
    if lane == "client" and rel == XCCONFIG and version_changed(tool_input, abs_path):
        block(f"{rel}: the version (MARKETING_VERSION / CURRENT_PROJECT_VERSION) is bumped by the jefe, "
              "together with gradle/libs.versions.toml.")


def version_changed(tool_input, abs_path):
    version = re.compile(r"MARKETING_VERSION|CURRENT_PROJECT_VERSION")
    if any(version.search(tool_input.get(k) or "") for k in ("old_string", "new_string")):
        return True
    for edit in tool_input.get("edits") or []:
        if isinstance(edit, dict) and any(version.search(edit.get(k) or "") for k in ("old_string", "new_string")):
            return True
    content = tool_input.get("content")
    if isinstance(content, str):
        try:
            with open(abs_path, encoding="utf-8") as f:
                before = sorted(l for l in f.read().splitlines() if version.search(l))
            return sorted(l for l in content.splitlines() if version.search(l)) != before
        except Exception:
            return False
    return False


# ---------------------------------------------------------------- Bash


MKTEMP = "__LANE_GUARD_MKTEMP__"
CMDSUB = "__LANE_GUARD_CMDSUB__"
OPERATORS = sorted({"&>>", "<<<", ";;", "&&", "||", "|&", ">>", "&>", ">|", "<<", "<&", ">&"}, key=len, reverse=True)


def split_operators(token):
    """The lexer glues adjacent punctuation (`);`, `)&&`); split it back into shell operators."""
    if not token or any(c not in ";&|()<>" for c in token):
        return [token]
    pieces, i = [], 0
    while i < len(token):
        op = next((o for o in OPERATORS if token.startswith(o, i)), token[i])
        pieces.append(op)
        i += len(op)
    return pieces


def segments(command):
    """Splits a shell command into simple commands (lists of words). None if it cannot be parsed."""
    command = HEREDOC.sub(lambda m: " " + m.group(3), command)
    # Command substitutions become markers BEFORE lexing (the lexer would split "$(pwd)" on the paren):
    # $(mktemp …) is a fresh temp path (allowed); any other $(…) / `…` is an unknowable path.
    # Only a BARE `$(mktemp)` / `$(mktemp -d)` is trusted: `-p DIR`, `--tmpdir`, a template or a suffix
    # can put the "temp" file anywhere, so those fall through to the unknowable-path marker below.
    command = re.sub(r"\$\(\s*mktemp(\s+-d)?\s*\)", MKTEMP, command)
    command = re.sub(r"\$\([^()]*\)|`[^`]*`", CMDSUB, command)
    lexer = shlex.shlex(command.replace("\n", " ; "), posix=True, punctuation_chars=";&|()<>")
    lexer.whitespace_split = True
    lexer.commenters = ""
    try:
        tokens = [piece for token in lexer for piece in split_operators(token)]
    except ValueError:
        return None
    result, current = [], []
    for token in tokens:
        if token in SEPARATORS:
            if current:
                result.append(current)
            current = []
            if token in ("(", ")"):
                result.append([token])  # Subshell boundary: a cd inside it doesn't outlive it.
        else:
            current.append(token)
    if current:
        result.append(current)
    return result


def strip_env(words):
    """Drops leading VAR=value assignments and wrappers such as env, sudo, time, nohup, xargs."""
    i = 0
    while i < len(words):
        w = words[i]
        if re.match(r"^[A-Za-z_][A-Za-z0-9_]*=", w):
            i += 1
        elif w in ("env", "sudo", "time", "nohup", "command", "exec", "xargs", "nice"):
            i += 1
            while i < len(words) and words[i].startswith("-"):
                i += 1
        else:
            break
    return words[i:]


def check_git(words):
    i = 1
    while i < len(words):
        w = words[i]
        if w in GIT_VALUE_OPTIONS:
            i += 2
        elif w.startswith("-"):
            i += 1
        else:
            break
    if i >= len(words):
        return
    sub = words[i]
    nxt = words[i + 1] if i + 1 < len(words) else ""
    if (sub, nxt) in GIT_SAFE_SUBCOMMANDS:
        return
    if sub == "stash" and not nxt:
        block("git stash changes the working tree. Only the jefe changes git state.")
    if sub in GIT_BLOCKED:
        block(f"git {sub} changes the repository. Only the jefe changes git state, and commits "
              "only when the user asks.")
    if sub == "branch" and any(a in ("-d", "-D", "-m", "-M", "-c", "-C", "--delete", "--move", "--copy",
                                     "-f", "--force", "-u", "--set-upstream-to")
                               or not a.startswith("-") for a in words[i + 1:]):
        block("git branch with a change (create, delete, move) is the jefe's.")
    if sub == "config" and not any(a in ("--get", "--get-all", "--list", "-l", "--get-regexp")
                                   for a in words[i + 1:]):
        block("git config that writes is the jefe's.")


def write_targets(words):
    """Paths a simple command writes to (best effort)."""
    targets = []
    i = 0
    clean = []
    while i < len(words):
        w = words[i]
        if (w in REDIRECTS or w in (">&", "<&")) and clean and clean[-1] in ("0", "1", "2"):
            clean.pop()  # The descriptor of 2>file, split off by the lexer.
        if w in REDIRECTS or re.match(r"^\d?>>?$", w):
            if i + 1 < len(words):
                nxt = words[i + 1]
                if not nxt.startswith("&"):
                    targets.append(nxt)
            i += 2
            continue
        if w in (">&", "<", "<<", "<<<", "<&"):
            i += 2
            continue
        clean.append(w)
        i += 1
    clean = strip_env(clean)
    if not clean:
        return targets, clean
    name = os.path.basename(clean[0])
    args = [a for a in clean[1:] if a and not a.startswith("-")]
    if name in WRITE_COMMANDS_ALL_ARGS:
        targets += args
    elif name in WRITE_COMMANDS_LAST_ARG and len(args) >= 2:
        targets.append(args[-1])
    elif name == "mv":
        targets += args
    elif name == "tee":
        targets += args
    elif name in ("sed", "gsed", "perl") and any(a == "-i" or a.startswith("-i") or a == "--in-place"
                                                 or a.startswith("-pi") for a in clean[1:]):
        # The script is the first non-flag argument unless -e/-f gave it.
        given = any(a in ("-e", "-f", "--expression", "--file") for a in clean[1:])
        targets += args if given else args[1:]
    elif name == "dd":
        targets += [a[3:] for a in clean[1:] if a.startswith("of=")]
    return targets, clean


SHELLS = {"bash", "sh", "zsh", "dash", "ksh"}
ASSIGNMENT = re.compile(r"^([A-Za-z_][A-Za-z0-9_]*)=(.*)$", re.S)
SHELL_VAR = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)\}|\$([A-Za-z_][A-Za-z0-9_]*)")


def expand_vars(path, shell_vars):
    """Expands $VAR / ${VAR} set earlier in the same command, then the environment. None if any $ is
    left: a path the guard cannot know is not judged (it would only produce false blocks)."""
    path = SHELL_VAR.sub(lambda m: shell_vars.get(m.group(1) or m.group(2), m.group(0)), path)
    path = os.path.expandvars(path)
    return None if "$" in path else path


def inner_scripts(clean):
    """The script string of `bash -c '...'` / `sh -c` / `eval ...`, so it is checked like the outer one."""
    if not clean:
        return []
    name = os.path.basename(clean[0])
    if name == "eval":
        return [" ".join(clean[1:])]
    if name in SHELLS:
        for i, arg in enumerate(clean[1:], start=1):
            if arg.startswith("-") and not arg.startswith("--") and "c" in arg[1:]:
                return [clean[i + 1]] if i + 1 < len(clean) else []
    return []


def check_bash(lane, command, cwd, root, depth=0):
    for pattern, why in (
        # Only a Gradle invocation of the copy tasks — a grep or a doc that merely names them is fine.
        (r"\bgradle(w|\.bat)?\b[^;&|\n]*\bbuild(Landing|Console|Webapp)\b",
         ":server:buildLanding/buildConsole/buildWebapp copy bundles into "
         "server/src/main/resources; they are the jefe's (and CI's)."),
        (r"(^|[\s;&|(/])heroku(\s|$)", "Heroku commands touch production; never from a subagent."),
        (r"git\s+subtree", "git subtree is the Heroku deploy path; never from a subagent."),
        (r":server:stage\b", ":server:stage is the Heroku deploy hook; never from a subagent."),
        (r"flywayMigrate", "flywayMigrate runs migrations against a database; tests already apply them."),
        (r"git\s+push", "git push is the jefe's, and only when the user asks."),
    ):
        if re.search(pattern, command):
            block(why)

    # A here-document fed to a shell (`bash <<EOF … EOF`) is a script: check its body too.
    for m in HEREDOC.finditer(command):
        line_start = command.rfind("\n", 0, m.start()) + 1
        prefix = command[line_start:m.start()]
        if re.search(r"(^|[;&|(]|\s)(" + "|".join(SHELLS) + r")(\s|$)", prefix):
            body = "\n".join(m.group(0).split("\n")[1:-1])
            nested(lane, body, cwd, root, depth)

    parsed = segments(command)
    if parsed is None:
        # Unparseable (e.g. bash's $'…' quoting, an unbalanced quote): the guard can't see what it writes,
        # so it fails CLOSED like every other internal error.
        block("the guard can't parse this command (unbalanced quotes or $'…' quoting); rewrite it with "
              "plain single/double quotes.")

    here = cwd  # None once a cd can't be followed: then only absolute write targets can be judged.
    stack = []
    shell_vars = {}
    for words in parsed:
        if words == ["("]:
            stack.append(here)
            continue
        if words == [")"]:
            here = stack.pop() if stack else here
            continue
        # Remember plain assignments (S=/tmp/x, export S=...) so a later "$S/file" resolves correctly.
        assigns = words[1:] if words and words[0] == "export" else words
        if assigns and all(ASSIGNMENT.match(w) for w in assigns):
            for w in assigns:
                name, value = ASSIGNMENT.match(w).groups()
                shell_vars[name] = expand_vars(value, shell_vars) or value
            continue
        targets, clean = write_targets(words)
        for script in inner_scripts(clean):
            nested(lane, script, here or cwd, root, depth)
        if clean and clean[0] == "cd":
            dest = clean[1] if len(clean) > 1 else os.path.expanduser("~")
            expanded = expand_vars(dest, shell_vars)
            if expanded is not None and CMDSUB in expanded:
                expanded = None
            # `cd -`, `cd $(…)` or an unknown variable: the directory is no longer known.
            here = None if (expanded is None or expanded == "-" or here is None and not os.path.isabs(expanded)) \
                else resolve(expanded, here)
            continue
        if clean and os.path.basename(clean[0]) == "git":
            check_git(clean)
        if clean and os.path.basename(clean[0]) == "rm":
            flags = "".join(a for a in clean[1:] if a.startswith("-") and not a.startswith("--"))
            if "r" in flags.lower() and "f" in flags:
                for target in [a for a in clean[1:] if not a.startswith("-")]:
                    abs_path = known_path(target, here, shell_vars)
                    if relative_to_repo(abs_path, root) is not None:
                        block(f"rm -rf inside the repository ({target}) is the jefe's call.")
        for target in targets:
            if target in ("/dev/null", "/dev/stdout", "/dev/stderr") or target == MKTEMP or (
                target.startswith(MKTEMP + "/") and ".." not in target.split("/")
            ):
                continue
            abs_path = known_path(target, here, shell_vars)
            check_write_target(lane, abs_path, root, new_file=not os.path.exists(abs_path))


def known_path(target, here, shell_vars):
    """The absolute path a write lands on, or a block when the guard can't know it (fail closed)."""
    expanded = expand_vars(target, shell_vars)
    # A command substitution, or a mktemp path that climbs out with `..`, lands somewhere unknowable.
    if expanded is not None and (CMDSUB in expanded or MKTEMP in expanded):
        expanded = None
    if expanded is None:
        block(f"the guard can't resolve the write target {target!r} (a command substitution or an unknown "
              "variable). Write to a literal path.")
    if here is None and not os.path.isabs(os.path.expanduser(expanded)):
        block(f"after a `cd` the guard can't follow (cd -, cd $(…), an unknown variable), the relative "
              f"target {target!r} can't be checked. Use an absolute path.")
    return resolve(expanded, here or "/")


def nested(lane, script, cwd, root, depth):
    """Checks a script nested in this one (bash -c, eval, a heredoc to a shell); too deep ⇒ block."""
    if depth >= 3:
        block("shell commands nested more than 3 levels deep can't be checked.")
    check_bash(lane, script, cwd, root, depth + 1)


def main():
    try:
        run()
    except SystemExit:
        raise
    except Exception as e:  # A bug or an unexpected input must block, never let the call through.
        block(f"the guard failed on this input ({type(e).__name__}); treat it as blocked.")


def run():
    if len(sys.argv) != 2 or sys.argv[1] not in LANES:
        sys.stderr.write(f"lane-guard.py: expected one lane argument, one of {', '.join(LANES)}\n")
        sys.exit(2)  # A misconfigured hook fails closed.
    lane = sys.argv[1]
    try:
        payload = json.load(sys.stdin)
    except Exception:
        block("could not read the hook input.")
    if not isinstance(payload, dict):
        block("the hook input is not a JSON object.")
    tool = payload.get("tool_name", "")
    tool_input = payload.get("tool_input") or {}
    cwd = payload.get("cwd") or os.getcwd()
    root = repo_root(cwd)

    if tool in ("Edit", "Write", "MultiEdit", "NotebookEdit"):
        target = tool_input.get("file_path") or tool_input.get("notebook_path")
        if not target:
            return
        abs_path = resolve(target, cwd)
        check_write_target(lane, abs_path, root, new_file=not os.path.exists(abs_path))
        rel = relative_to_repo(abs_path, root)
        check_architecture(lane, rel, tool_input, abs_path)
    elif tool == "Bash":
        check_bash(lane, tool_input.get("command") or "", cwd, root)


if __name__ == "__main__":
    main()
