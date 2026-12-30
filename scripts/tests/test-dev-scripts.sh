#!/usr/bin/env bash
# Tests scripts/setup and scripts/reset-db against a stub `docker`, so no Docker is needed.
# Run: bash scripts/tests/test-dev-scripts.sh
set -euo pipefail

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
WORK="$(mktemp -d)"
LISTENER_PID=""
COMPLETED=0
# bash 3.2 exits 0 after a syntax error or unbound variable when an EXIT trap is set, so a run
# that did not reach the end is failed here.
cleanup() {
  [ -z "$LISTENER_PID" ] || kill "$LISTENER_PID" 2>/dev/null || true
  cd "$REPO"; rm -rf "$WORK"
  [ "$COMPLETED" -eq 1 ] || exit 1
}
trap cleanup EXIT
FAILS=0
REAL_DOCKER="$(command -v docker || echo docker-not-installed)"

pass() { echo "PASS: $1"; }
fail() { echo "FAIL: $1"; FAILS=$((FAILS + 1)); }
check() { if eval "$2"; then pass "$1"; else fail "$1"; fi; }

# A throwaway copy of the repo files the scripts need, with a stub docker on PATH.
mkdir -p "$WORK/repo/scripts" "$WORK/repo/infra" "$WORK/bin"
cp "$REPO/scripts/setup" "$REPO/scripts/reset-db" "$WORK/repo/scripts/"
cp "$REPO/.env.example" "$WORK/repo/.env.example"
cp "$REPO/infra/docker-compose.yml" "$WORK/repo/infra/"
cat > "$WORK/bin/docker" <<'EOF'
#!/usr/bin/env bash
echo "docker $*" >> "$STUB_LOG"
# `docker volume inspect NAME` succeeds only for the volume named in STUB_VOLUME.
if [ "${1:-}" = "volume" ] && [ "${2:-}" = "inspect" ]; then
  [ "${3:-}" = "${STUB_VOLUME:-}" ] || exit 1
fi
exit 0
EOF
chmod +x "$WORK/bin/docker"
export PATH="$WORK/bin:$PATH" STUB_LOG="$WORK/docker.log"
cd "$WORK/repo"

value() { grep -E "^$1=" .env | head -1 | cut -d= -f2-; }

# --- .env.example has no secrets
for key in DB_PASSWORD JWT_SECRET OFFLINE_RECOVERY_KEY OFFLINE_RECOVERY_OLD_KEYS JIRA_API_TOKEN JIRA_EMAIL BACKUP_DIR BACKUP_PUBLIC_KEY_FILE BACKUP_KEEP_DAYS; do
  check ".env.example leaves $key blank" "[ -z \"\$(grep -E '^$key=' .env.example | cut -d= -f2-)\" ] && grep -qE '^$key=' .env.example"
done
check ".env.example has no STORAGE_ value" "! grep -E '^STORAGE_[A-Z_]+=.+' .env.example"

# --- setup: first run
bash scripts/setup >/dev/null
check "setup creates .env" "[ -f .env ]"
check "setup generates DB_PASSWORD" "[ \"\$(value DB_PASSWORD | wc -c)\" -gt 20 ]"
check "setup generates JWT_SECRET" "[ \"\$(value JWT_SECRET | wc -c)\" -gt 40 ]"
# the backend reads it as base64 PKCS#8 on one line; openssl must be able to read it back as a 3072 bit RSA key
rsa_3072() { value OFFLINE_RECOVERY_KEY | openssl base64 -d -A | openssl pkey -inform DER -noout -text 2>/dev/null | grep -q '3072 bit'; }
check "setup generates OFFLINE_RECOVERY_KEY" rsa_3072
check "setup writes OFFLINE_RECOVERY_KEY as one line" "[ \"\$(grep -c '^OFFLINE_RECOVERY_KEY=' .env)\" = 1 ] && value OFFLINE_RECOVERY_KEY | grep -qE '^[A-Za-z0-9+/]+={0,2}\$' && [ \$(value OFFLINE_RECOVERY_KEY | wc -c) -gt 2000 ]"
check "setup starts compose and waits for healthy" "grep -q 'compose .*up -d --wait' \"$STUB_LOG\""

check "setup points the backend at the local storage" "[ \"\$(value STORAGE_ENDPOINT)\" = http://127.0.0.1:8333 ] && [ \"\$(value STORAGE_BUCKET)\" = ahms-documents ]"
check "setup generates the storage keys" "[ \"\$(value STORAGE_ACCESS_KEY | wc -c)\" -gt 20 ] && [ \"\$(value STORAGE_SECRET_KEY | wc -c)\" -gt 40 ]"
check "setup leaves the public storage address blank" "[ -z \"\$(value STORAGE_PUBLIC_ENDPOINT)\" ]"
STORAGE1="$(value STORAGE_SECRET_KEY)"

# --- setup: second run keeps secrets
PW1="$(value DB_PASSWORD)"; JWT1="$(value JWT_SECRET)"; RECOVERY1="$(value OFFLINE_RECOVERY_KEY)"
bash scripts/setup >/dev/null
check "setup keeps an existing DB_PASSWORD" "[ \"\$(value DB_PASSWORD)\" = \"$PW1\" ]"
check "setup keeps an existing JWT_SECRET" "[ \"\$(value JWT_SECRET)\" = \"$JWT1\" ]"

check "setup keeps an existing STORAGE_SECRET_KEY" "[ \"\$(value STORAGE_SECRET_KEY)\" = \"$STORAGE1\" ]"
check "setup keeps an existing OFFLINE_RECOVERY_KEY" "[ \"\$(value OFFLINE_RECOVERY_KEY)\" = \"$RECOVERY1\" ]"

# --- setup: CRLF .env with a blank DB_PASSWORD and no JWT_SECRET line
printf 'DB_NAME=ahms\r\nDB_PASSWORD=\r\n' > .env
bash scripts/setup >/dev/null
check "setup fills a blank DB_PASSWORD in a CRLF .env" "[ \"\$(value DB_PASSWORD | wc -c)\" -gt 20 ]"
check "setup adds a missing JWT_SECRET" "[ \"\$(value JWT_SECRET | wc -c)\" -gt 40 ]"
check "setup adds a missing OFFLINE_RECOVERY_KEY" rsa_3072
check "setup keeps other keys in a CRLF .env" "[ \"\$(value DB_NAME)\" = ahms ]"

# --- setup: a key that cannot be generated is reported, not a silent stop
mkdir -p no-genpkey
printf '#!/usr/bin/env bash\n[ "$1" = genpkey ] && exit 1\nexec "%s" "$@"\n' "$(command -v openssl)" > no-genpkey/openssl
chmod +x no-genpkey/openssl
rm -f .env
out="$(PATH="$PWD/no-genpkey:$PATH" bash scripts/setup 2>&1)" || true
check "setup says which key it could not generate" "echo \"\$out\" | grep -q 'Could not generate OFFLINE_RECOVERY_KEY'"
rm -rf no-genpkey .env

# --- stale-volume warning uses the volume name the compose file really declares
check "compose pins the volume name to ahms_pgdata" "grep -q 'name: ahms_pgdata' infra/docker-compose.yml"
rm -f .env
out="$(STUB_VOLUME=ahms_pgdata bash scripts/setup 2>&1)"
check "setup warns when the old volume exists" "echo \"\$out\" | grep -q WARNING"
rm -f .env
out="$(bash scripts/setup 2>&1)"
check "setup does not warn when no volume exists" "! echo \"\$out\" | grep -q WARNING"

# --- quoted-empty secret and a .env without DB_PORT
printf 'DB_NAME=ahms\nDB_PASSWORD=""\nJWT_SECRET=%s%s\n' "'" "'" > .env
bash scripts/setup >/dev/null
check "setup fills DB_PASSWORD=\"\"" "[ \"\$(value DB_PASSWORD | wc -c)\" -gt 20 ]"
check "setup fills JWT_SECRET=''" "[ \"\$(value JWT_SECRET | wc -c)\" -gt 40 ]"

# --- compose file renders (only where Docker really exists)
if [ -z "${STUB_ONLY:-}" ] && "$REAL_DOCKER" compose version >/dev/null 2>&1; then
  check "docker compose config renders" "DB_NAME=x DB_USER=x DB_PASSWORD=x STORAGE_ACCESS_KEY=x STORAGE_SECRET_KEY=x \"$REAL_DOCKER\" compose -f \"$REPO/infra/docker-compose.yml\" config >/dev/null"
else
  echo "SKIP: docker compose config (no Docker on this machine)"
fi

# --- reset-db (uses a port that is free on this machine, whatever else is running)
free_port() {
  local p
  for p in $(seq 49300 49400); do
    (exec 3<>"/dev/tcp/127.0.0.1/$p") 2>/dev/null || { echo "$p"; return; }
  done
  echo "no free port found" >&2; exit 1
}
sed -i.bak '/^DB_PORT=/d' .env && rm -f .env.bak
printf 'DB_PORT=%s\n' "$(free_port)" >> .env
: > "$STUB_LOG"
if echo "no" | bash scripts/reset-db >/dev/null 2>&1; then fail "reset-db aborts on 'no'"; else pass "reset-db aborts on 'no'"; fi
out="$(bash scripts/reset-db </dev/null 2>&1 || true)"
check "reset-db explains itself when stdin is closed" "echo \"\$out\" | grep -q Aborted"
check "reset-db did not touch Docker when aborted" "[ ! -s \"$STUB_LOG\" ]"
echo "yes" | bash scripts/reset-db >/dev/null
check "reset-db removes the volume (down -v)" "grep -q 'down -v' \"$STUB_LOG\""
check "reset-db starts a fresh database" "grep -q 'up -d --wait' \"$STUB_LOG\""
: > "$STUB_LOG"
bash scripts/reset-db --yes >/dev/null
check "reset-db --yes skips the prompt" "grep -q 'down -v' \"$STUB_LOG\""
# a .env without DB_PORT must still reach the confirmation and the wipe (default port 5432 is used)
sed -i.bak '/^DB_PORT=/d' .env && rm -f .env.bak
: > "$STUB_LOG"
if (exec 3<>"/dev/tcp/127.0.0.1/5432") 2>/dev/null; then
  echo "SKIP: reset-db without DB_PORT (port 5432 is in use on this machine)"
else
  out="$(bash scripts/reset-db --yes 2>&1)" && check "reset-db works when DB_PORT is missing from .env" "grep -q 'down -v' \"$STUB_LOG\"" || fail "reset-db works when DB_PORT is missing from .env"
fi
# a busy DB_PORT must stop reset-db before the volume is deleted
PYTHON=""
for candidate in python3 python; do
  if command -v "$candidate" >/dev/null 2>&1 && "$candidate" -I -c "import socket" >/dev/null 2>&1; then PYTHON="$candidate"; break; fi
done
if [ -n "$PYTHON" ]; then
  # no coproc: macOS ships bash 3.2, which does not have it
  (cd / && exec "$PYTHON" -I -c "
import socket,time
s=socket.socket(); s.bind(('127.0.0.1',0)); s.listen(1)
print(s.getsockname()[1], flush=True); time.sleep(60)") > "$WORK/busy-port" &
  LISTENER_PID=$!
  until [ -s "$WORK/busy-port" ]; do
    kill -0 "$LISTENER_PID" 2>/dev/null || { echo "the port listener did not start" >&2; exit 1; }
    sleep 0.1
  done
  read -r BUSY_PORT < "$WORK/busy-port"
  # appended, not replaced: the check above removed the DB_PORT line
  printf 'DB_PORT=%s\n' "$BUSY_PORT" >> .env
  : > "$STUB_LOG"
  out="$(bash scripts/reset-db --yes 2>&1)" && fail "reset-db stops when DB_PORT is busy" || check "reset-db stops when DB_PORT is busy" "echo \"\$out\" | grep -q 'Port $BUSY_PORT '"
  check "reset-db did not delete the volume when DB_PORT is busy" "! grep -q 'down -v' \"$STUB_LOG\""
  kill "$LISTENER_PID"; wait "$LISTENER_PID" 2>/dev/null || true
  LISTENER_PID=""
else
  echo "SKIP: busy-port check (no python)"
fi
rm .env
if bash scripts/reset-db --yes >/dev/null 2>&1; then fail "reset-db needs .env"; else pass "reset-db needs .env"; fi

COMPLETED=1
echo
if [ "$FAILS" -eq 0 ]; then echo "All checks passed."; else echo "$FAILS check(s) failed."; exit 1; fi
