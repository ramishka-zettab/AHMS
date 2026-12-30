#!/usr/bin/env bash
# Tests infra/backup/backup.sh and restore.sh against a real, throwaway PostgreSQL built from the
# repo's migrations. It runs inside the database image, so the host needs only Docker:
#   docker run --rm --user postgres -v "$PWD:/repo:ro" postgres:18.7 bash /repo/scripts/tests/test-backup-restore.sh
set -euo pipefail

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
[ -x /usr/lib/postgresql/18/bin/initdb ] || { echo "Run this inside postgres:18.7 (see the top of this file)."; exit 1; }
export PATH="/usr/lib/postgresql/18/bin:$PATH"
WORK="$(mktemp -d)"
COMPLETED=0
cleanup() {
  pg_ctl -D "$WORK/pg" -m immediate stop >/dev/null 2>&1 || true
  rm -rf "$WORK"
  [ "$COMPLETED" -eq 1 ] || exit 1
}
trap cleanup EXIT
FAILS=0
pass() { echo "PASS: $1"; }
fail() { echo "FAIL: $1"; FAILS=$((FAILS + 1)); }
check() { if eval "$2"; then pass "$1"; else fail "$1"; fi; }

initdb -D "$WORK/pg" -U postgres >/dev/null
pg_ctl -D "$WORK/pg" -o "-k $WORK -c listen_addresses=''" -l "$WORK/pg.log" -w start >/dev/null
export PGHOST="$WORK" PGUSER=postgres
sql() { psql -X -q -t -A -v ON_ERROR_STOP=1 -d "$1" "${@:2}"; }

createdb source
for f in $(ls "$REPO"/backend/src/main/resources/db/migration/V*.sql | sort -V); do
  sql source -f "$f" >/dev/null
done
sql source -c "CREATE TABLE marker(note text); INSERT INTO marker VALUES ('before backup')"
# row counts of every table, to compare the restored copy with the original
fingerprint() {
  sql "$1" -c "SELECT schemaname||'.'||tablename FROM pg_tables WHERE schemaname NOT IN ('pg_catalog','information_schema') ORDER BY 1" |
    while read -r t; do echo "$t $(sql "$1" -c "SELECT count(*) FROM $t")"; done
}

# a throwaway key pair; the backup side gets the public key only
export GNUPGHOME="$WORK/gnupg"; mkdir -m 700 "$GNUPGHOME"
gpg --batch --quiet --passphrase '' --quick-generate-key 'backup-test' rsa3072 encr never
gpg --batch --armor --export backup-test > "$WORK/public.asc"
gpg --batch --armor --export-secret-keys backup-test > "$WORK/private.asc"
gpgconf --kill all; unset GNUPGHOME

export BACKUP_DIR="$WORK/backups" BACKUP_PUBLIC_KEY_FILE="$WORK/public.asc" PGDATABASE=source
backup() { bash "$REPO/infra/backup/backup.sh"; }
restore() { BACKUP_PRIVATE_KEY_FILE="$WORK/private.asc" PGDATABASE="$2" bash "$REPO/infra/backup/restore.sh" "$1"; }
count_backups() { find "$BACKUP_DIR" -type f 2>/dev/null | wc -l; }

FILE="$(backup)"
check "backup writes one file and prints its path" "[ -f '$FILE' ] && [ \$(count_backups) -eq 1 ]"
check "the backup is encrypted" "! grep -q 'before backup' '$FILE' && [ \"\$(head -c 5 '$FILE')\" != PGDMP ]"
check "the backup is readable by its owner only" "[ \$(stat -c %a '$FILE') = 600 ]"

createdb target
START=$(date +%s)
restore "$FILE" target >/dev/null
echo "restore took $(($(date +%s) - START)) s"
check "restore brings back every table and row" "[ \"\$(fingerprint source)\" = \"\$(fingerprint target)\" ]"
check "restore brings back the data" "[ \"\$(sql target -c 'SELECT note FROM marker')\" = 'before backup' ]"

check "restore refuses a database that is not empty" "! restore '$FILE' target >/dev/null 2>&1"

createdb damaged
head -c $(($(stat -c %s "$FILE") / 2)) "$FILE" > "$WORK/cut.gpg"
check "restore refuses a damaged file" "! restore '$WORK/cut.gpg' damaged >/dev/null 2>&1"
check "a refused restore leaves the database empty" "[ -z \"\$(fingerprint damaged)\" ]"

touch -d '40 days ago' "$BACKUP_DIR/ahms-20000101T000000Z.dump.gpg"
touch -d '10 days ago' "$BACKUP_DIR/ahms-20000102T000000Z.dump.gpg"
touch -d '40 days ago' "$BACKUP_DIR/other.txt"
check "a failed backup exits non-zero" "! PGDATABASE=missing backup >/dev/null 2>&1"
check "a failed backup leaves no file and deletes nothing" "[ \$(count_backups) -eq 4 ]"
sleep 1; backup >/dev/null
check "backups older than 30 days are deleted" "[ ! -e '$BACKUP_DIR/ahms-20000101T000000Z.dump.gpg' ]"
check "newer backups and other files are kept" "[ -e '$BACKUP_DIR/ahms-20000102T000000Z.dump.gpg' ] && [ -e '$BACKUP_DIR/other.txt' ]"
BACKUP_KEEP_DAYS=5 bash -c 'sleep 1; bash "$0"' "$REPO/infra/backup/backup.sh" >/dev/null
check "BACKUP_KEEP_DAYS sets the age" "[ ! -e '$BACKUP_DIR/ahms-20000102T000000Z.dump.gpg' ]"
check "a bad BACKUP_KEEP_DAYS is refused" "! BACKUP_KEEP_DAYS=abc backup >/dev/null 2>&1"
check "a missing public key is refused" "! BACKUP_PUBLIC_KEY_FILE=/nonexistent backup >/dev/null 2>&1"

COMPLETED=1
[ "$FAILS" -eq 0 ] || { echo "$FAILS check(s) failed"; exit 1; }
echo "All checks passed."
