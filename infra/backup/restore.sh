#!/usr/bin/env bash
# Restores one backup made by backup.sh into an EMPTY database (AHMS-45).
# See docs/runbooks/backup-restore.md.
#
# Usage: restore.sh <backup file>
# Environment: the libpq variables, with PGDATABASE naming the empty target database,
#   BACKUP_PRIVATE_KEY_FILE  gpg private key that opens the backup
#   BACKUP_PASSPHRASE_FILE   its passphrase, when it has one
# The whole restore is one transaction: it happens completely or not at all.
set -euo pipefail
umask 077

FILE="${1:?usage: restore.sh <backup file>}"
: "${PGDATABASE:?set PGDATABASE}" "${BACKUP_PRIVATE_KEY_FILE:?set BACKUP_PRIVATE_KEY_FILE}"

query() { psql -X -q -t -A -v ON_ERROR_STOP=1 -c "$1"; }
# Restore as the application's own database user: it then owns the tables, and nothing in a file can act as a superuser.
[ "$(query "SELECT rolsuper FROM pg_roles WHERE rolname = current_user")" = f ] ||
  { echo "do not restore as a superuser; connect as the application's database user (PGUSER)" >&2; exit 1; }
# Empty means no tables, views, sequences, functions, types or extra schemas.
OBJECTS="$(query "
  WITH ns AS (SELECT oid, nspname FROM pg_namespace WHERE nspname !~ '^pg_' AND nspname <> 'information_schema')
  SELECT (SELECT count(*) FROM pg_class WHERE relnamespace IN (SELECT oid FROM ns))
       + (SELECT count(*) FROM pg_proc WHERE pronamespace IN (SELECT oid FROM ns))
       + (SELECT count(*) FROM pg_type WHERE typnamespace IN (SELECT oid FROM ns))
       + (SELECT count(*) FROM ns WHERE nspname <> 'public')")"
[ "$OBJECTS" = 0 ] || { echo "database $PGDATABASE is not empty; restore only into an empty database" >&2; exit 1; }

WORK="$(mktemp -d)"
trap 'gpgconf --homedir "$WORK" --kill all >/dev/null 2>&1 || true; rm -rf "$WORK"' EXIT
gpg_() { gpg --homedir "$WORK" --batch --quiet ${BACKUP_PASSPHRASE_FILE:+--pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE"} "$@"; }
gpg_ --import "$BACKUP_PRIVATE_KEY_FILE"
# Decrypt completely first, so a damaged file is rejected before the database is touched.
# gpg also unpacks files that were never encrypted, so require proof that this one was.
gpg_ --status-file "$WORK/status" --output "$WORK/dump" --decrypt "$FILE"
grep -q '^\[GNUPG:\] DECRYPTION_OKAY' "$WORK/status" || { echo "$FILE is not an encrypted backup" >&2; exit 1; }
pg_restore --exit-on-error --single-transaction --no-owner --dbname="$PGDATABASE" "$WORK/dump"
echo "restored $FILE into $PGDATABASE"
