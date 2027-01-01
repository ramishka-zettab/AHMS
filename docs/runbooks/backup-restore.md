# Runbook: Back up and restore the database

- **Owner:** system administrator
- **Last tested:** 2026-12-30 by the automated test (small test data only; not yet on a server)

## When to use this
To set up backups on a server, or to bring the database back after it is lost or damaged.

## What is and is not covered
Covered: the PostgreSQL database. **Not covered yet**, and needed before go-live:

- patient documents in file storage;
- copying backups off the server, and point-in-time recovery (both depend on the provider, [ADR-0004](../decisions/ADR-0004-hosting.md));
- an alert when a backup fails;
- a timed restore with data of production size (the target is 4 hours);
- proof of who made a backup: files are encrypted but not signed, so restore only files you trust.

## Before you start
- A machine with the PostgreSQL 18 client tools and `gpg` (the `postgres:18.7` image has both).
- A key pair, made **once, away from the server**:
  `gpg --quick-generate-key ahms-backup rsa3072 encr never`, then
  `gpg --armor --export ahms-backup > backup-public.asc` and
  `gpg --armor --export-secret-keys ahms-backup > backup-private.asc`.
- Copy only `backup-public.asc` to the server. Keep the private key and its passphrase in two safe places off
  the server. **Without them no backup can be opened.**
- Keep `JWT_SECRET`, `OFFLINE_RECOVERY_KEY` and `OFFLINE_RECOVERY_OLD_KEYS` somewhere safe too, apart from the
  backups: they are not in the database.

## Set up backups
1. Set the variables: `PGHOST`, `PGPORT`, `PGUSER`, `PGDATABASE`, the password in a `PGPASSFILE` only its owner can
   read, `BACKUP_DIR`, `BACKUP_PUBLIC_KEY_FILE` and optionally `BACKUP_KEEP_DAYS` (default 30).
2. Run `infra/backup/backup.sh` → verify: it prints the path of a new file.
3. Create the log file for the user that runs the backup: `sudo install -o <user> -m 600 /dev/null /var/log/ahms-backup.log`.
4. Schedule it **every hour**, so that no more than one hour of work can be lost, for example in cron:
   `0 * * * * . /etc/ahms/backup.env && /opt/ahms/infra/backup/backup.sh >> /var/log/ahms-backup.log 2>&1`
   (the file must `export` each variable) → verify: a new file appears each hour.

## Restore
1. Stop the backend, so nothing writes while you work.
2. As the PostgreSQL administrator, make sure the application's database user exists (`ahms` here; on a new server
   `createuser --pwprompt ahms`), then create an **empty** database it owns: `createdb -O ahms ahms_restored`.
3. Bring the private key to the machine doing the restore.
4. `PGUSER=ahms PGDATABASE=ahms_restored BACKUP_PRIVATE_KEY_FILE=backup-private.asc BACKUP_PASSPHRASE_FILE=passphrase.txt infra/backup/restore.sh <file>`
   → verify: it prints `restored ...`. It refuses to run as a superuser: the application user must own the tables.
5. Point the backend at the restored database (`DB_NAME`) and start it → verify: the health check answers and
   recent patients are there.
6. Point the backups at the restored database too: set `PGDATABASE` in `/etc/ahms/backup.env` (and the database
   name in the `PGPASSFILE` entry, if it names one), then run `infra/backup/backup.sh` once → verify: it prints the
   path of a new file. Without this the hourly job keeps backing up the old database.
7. Delete the private key and passphrase from that machine.

## If it goes wrong
The restore is a single transaction, so a failure leaves the target database empty. Read the error, fix the cause
and run it again. A "damaged file" or decryption error means that file cannot be used: take the one before it.
Never restore over the live database; restore beside it and switch.

## After
Record the file restored, how long it took and what was lost since it was made. Tell management.

## Practice
Restore the newest backup into a throwaway database every month and note the time taken.

## Test the scripts
`docker run --rm --user postgres -v "$PWD:/repo:ro" postgres:18.7 bash /repo/scripts/tests/test-backup-restore.sh`
