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

TABLES="$(psql -X -q -t -A -v ON_ERROR_STOP=1 -c \
  "SELECT count(*) FROM pg_tables WHERE schemaname NOT IN ('pg_catalog','information_schema')")"
[ "$TABLES" = 0 ] || { echo "database $PGDATABASE is not empty; restore only into an empty database" >&2; exit 1; }

WORK="$(mktemp -d)"
trap 'gpgconf --homedir "$WORK" --kill all >/dev/null 2>&1 || true; rm -rf "$WORK"' EXIT
gpg_() { gpg --homedir "$WORK" --batch --quiet ${BACKUP_PASSPHRASE_FILE:+--pinentry-mode loopback --passphrase-file "$BACKUP_PASSPHRASE_FILE"} "$@"; }
gpg_ --import "$BACKUP_PRIVATE_KEY_FILE"
# Decrypt completely first, so a damaged file is rejected before the database is touched.
gpg_ --output "$WORK/dump" --decrypt "$FILE"
pg_restore --exit-on-error --single-transaction --no-owner --dbname="$PGDATABASE" "$WORK/dump"
echo "restored $FILE into $PGDATABASE"
