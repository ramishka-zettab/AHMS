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

psql -X -q -d postgres -c "CREATE ROLE ahms LOGIN"
createdb -O ahms source
appdb() { createdb -O ahms "$1"; }
for f in $(ls "$REPO"/backend/src/main/resources/db/migration/V*.sql | sort -V); do
  PGUSER=ahms sql source -f "$f" >/dev/null
done
PGUSER=ahms sql source -c "CREATE TABLE marker(note text); INSERT INTO marker VALUES ('before backup')"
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
restore() { BACKUP_PRIVATE_KEY_FILE="$WORK/private.asc" PGUSER="${3:-ahms}" PGDATABASE="$2" bash "$REPO/infra/backup/restore.sh" "$1"; }
count_backups() { find "$BACKUP_DIR" -type f 2>/dev/null | wc -l; }

FILE="$(backup)"
check "backup writes one file and prints its path" "[ -f '$FILE' ] && [ \$(count_backups) -eq 1 ]"
check "the backup is encrypted" "! grep -q 'before backup' '$FILE' && [ \"\$(head -c 5 '$FILE')\" != PGDMP ]"
check "the backup is readable by its owner only" "[ \$(stat -c %a '$FILE') = 600 ]"

appdb target
START=$(date +%s)
restore "$FILE" target >/dev/null
echo "restore took $(($(date +%s) - START)) s"
check "restore brings back every table and row" "[ \"\$(fingerprint source)\" = \"\$(fingerprint target)\" ]"
check "restore brings back the data" "[ \"\$(sql target -c 'SELECT note FROM marker')\" = 'before backup' ]"

check "restore refuses a database that is not empty" "! restore '$FILE' target >/dev/null 2>&1"
check "the application role owns the restored tables" "[ \$(sql target -c \"SELECT count(*) FROM pg_tables WHERE tableowner<>'ahms' AND schemaname NOT IN ('pg_catalog','information_schema')\") = 0 ]"
check "the application role can use the restored database" "PGUSER=ahms sql target -c 'SELECT count(*) FROM core.app_user' >/dev/null"
check "the audit log stays append-only" "! PGUSER=ahms sql target -c 'DELETE FROM audit.audit_event' >/dev/null 2>&1"
appdb super
check "restore refuses to run as a superuser" "! restore '$FILE' super postgres >/dev/null 2>&1"
appdb leftover
PGUSER=ahms sql leftover -c "CREATE VIEW old_view AS SELECT 1"
check "restore refuses a database holding only a view" "! restore '$FILE' leftover >/dev/null 2>&1"
appdb planted
pg_dump --format=custom | GNUPGHOME="$(mktemp -d)" gpg --batch --quiet --store > "$WORK/plain.gpg"
check "restore refuses a file that was never encrypted" "! restore '$WORK/plain.gpg' planted >/dev/null 2>&1"

appdb damaged
head -c $(($(stat -c %s "$FILE") / 2)) "$FILE" > "$WORK/cut.gpg"
check "restore refuses a damaged file" "! restore '$WORK/cut.gpg' damaged >/dev/null 2>&1"
check "a refused restore leaves the database empty" "[ -z \"\$(fingerprint damaged)\" ]"

# a key protected by a passphrase, as the runbook restores it
export GNUPGHOME="$WORK/gnupg-locked"; mkdir -m 700 "$GNUPGHOME"
printf 'throwaway-test-phrase' > "$WORK/pass phrase"
locked() { gpg --batch --quiet --pinentry-mode loopback --passphrase-file "$WORK/pass phrase" "$@"; }
locked --quick-generate-key 'locked-test' rsa3072 encr never
gpg --batch --armor --export locked-test > "$WORK/locked-public.asc"
locked --armor --export-secret-keys locked-test > "$WORK/locked-private.asc"
gpgconf --kill all; unset GNUPGHOME
LOCKED_FILE="$(BACKUP_DIR="$WORK/locked-backups" BACKUP_PUBLIC_KEY_FILE="$WORK/locked-public.asc" backup)"
restore_locked() { BACKUP_PRIVATE_KEY_FILE="$WORK/locked-private.asc" PGUSER=ahms PGDATABASE=locked bash "$REPO/infra/backup/restore.sh" "$LOCKED_FILE"; }
appdb locked
check "restore refuses a protected key without its passphrase" "! restore_locked >/dev/null 2>&1 </dev/null"
check "restore opens a protected key with its passphrase file" "BACKUP_PASSPHRASE_FILE='$WORK/pass phrase' restore_locked >/dev/null"
check "the protected-key restore brings back the data" "[ \"\$(sql locked -c 'SELECT note FROM marker')\" = 'before backup' ]"

# a restore that fails partway: only a superuser may create an event trigger, and it is restored after the tables
createdb -O ahms partway_source
PGUSER=ahms sql partway_source -c "CREATE TABLE early(id int)"
sql partway_source -c "CREATE FUNCTION public.noop() RETURNS event_trigger LANGUAGE plpgsql AS 'BEGIN END'" \
  -c "ALTER FUNCTION public.noop() OWNER TO ahms" -c "CREATE EVENT TRIGGER late ON ddl_command_end EXECUTE FUNCTION public.noop()"
PARTWAY_FILE="$(PGDATABASE=partway_source BACKUP_DIR="$WORK/partway-backups" backup)"
appdb partway
check "a restore that fails partway exits non-zero" "! restore '$PARTWAY_FILE' partway >/dev/null 2>'$WORK/partway.err' && grep -qi 'event trigger' '$WORK/partway.err'"
check "a restore that fails partway leaves no table behind" "[ -z \"\$(fingerprint partway)\" ]"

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

ln -s "$BACKUP_DIR" "$WORK/linked"
touch -d '40 days ago' "$BACKUP_DIR/ahms-20000103T000000Z.dump.gpg"
touch -d '2 days ago' "$BACKUP_DIR/.part.killed"
sleep 1; BACKUP_DIR="$WORK/linked" backup >/dev/null
check "old backups are deleted through a symlinked folder" "[ ! -e '$BACKUP_DIR/ahms-20000103T000000Z.dump.gpg' ]"
check "a partial file left by a killed run is removed" "[ ! -e '$BACKUP_DIR/.part.killed' ]"

COMPLETED=1
[ "$FAILS" -eq 0 ] || { echo "$FAILS check(s) failed"; exit 1; }
echo "All checks passed."
