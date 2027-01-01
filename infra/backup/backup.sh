#!/usr/bin/env bash
# Writes one encrypted backup of the database and deletes backups that are too old (AHMS-45).
# See docs/runbooks/backup-restore.md.
#
# Environment: the usual libpq variables (PGHOST, PGPORT, PGUSER, PGPASSWORD or PGPASSFILE, PGDATABASE),
#   BACKUP_DIR              where the backups go
#   BACKUP_PUBLIC_KEY_FILE  gpg public key; the private key stays off this server
#   BACKUP_KEEP_DAYS        delete backups older than this (default 30, the plan's retention)
# Prints the path of the new file. On any failure nothing is added and nothing is deleted.
set -euo pipefail
umask 077

: "${PGDATABASE:?set PGDATABASE}" "${BACKUP_DIR:?set BACKUP_DIR}" "${BACKUP_PUBLIC_KEY_FILE:?set BACKUP_PUBLIC_KEY_FILE}"
KEEP_DAYS="${BACKUP_KEEP_DAYS:-30}"
[[ "$KEEP_DAYS" =~ ^[1-9][0-9]*$ ]] || { echo "BACKUP_KEEP_DAYS must be a whole number of days, 1 or more" >&2; exit 1; }
[ -r "$BACKUP_PUBLIC_KEY_FILE" ] || { echo "cannot read BACKUP_PUBLIC_KEY_FILE" >&2; exit 1; }

mkdir -p "$BACKUP_DIR"
GPG_DIR="$(mktemp -d)"
PART="$(mktemp "$BACKUP_DIR/.part.XXXXXX")"
trap 'rm -rf "$GPG_DIR" "$PART"' EXIT

FILE="$BACKUP_DIR/ahms-$(date -u +%Y%m%dT%H%M%SZ).dump.gpg"
pg_dump --format=custom |
  gpg --homedir "$GPG_DIR" --batch --quiet --trust-model always \
      --recipient-file "$BACKUP_PUBLIC_KEY_FILE" --encrypt >"$PART"
mv "$PART" "$FILE"

# only now that a fresh backup exists
# The trailing slash makes find follow a symlinked folder.
find "$BACKUP_DIR/" -maxdepth 1 -type f -name 'ahms-*.dump.gpg' -mmin "+$((KEEP_DAYS * 24 * 60))" -delete
# Partial files left by killed runs; a day old, so no running backup is touched.
find "$BACKUP_DIR/" -maxdepth 1 -type f -name '.part.*' -mmin +1440 -delete
echo "$FILE"
