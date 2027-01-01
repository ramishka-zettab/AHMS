# Runbook: Run AHMS on a server

- **Owner:** system administrator
- **Last tested:** 2026-12-30 by `scripts/tests/test-stack.sh` on a developer machine (not yet on a server)

## When to use this
To start or update a staging or production server.

## Before you start
- A Linux server with Docker Compose and this repository.
- A PostgreSQL 18 database and, for patient documents, S3-compatible storage (both managed by the provider).
- A domain name and a TLS certificate: `fullchain.pem` and `privkey.pem` in one folder, readable by user 101 and
  nobody else who does not need it.
- A settings file made from `infra/server.env.example`, outside git, mode 600. Generate new secrets for each server, and write each one in single quotes
  (`DB_PASSWORD='...'`): unquoted, a `$` or `#` silently changes the value. If you change `HTTPS_PORT`, set
  `HTTPS_PUBLIC_PORT` to the port browsers use.
- Production must not hold real patient data until hosting is approved ([ADR-0004](../decisions/ADR-0004-hosting.md)).

## Steps
1. `docker compose --env-file /etc/ahms/server.env -f infra/docker-compose.server.yml up -d --build --wait`
   → verify: it ends without error and `https://<domain>/` shows the sign-in page.
2. Sign in as the first administrator, then remove `FIRST_ADMIN_USERNAME` and `FIRST_ADMIN_PASSWORD` from the
   settings file and run step 1 again → verify: you can still sign in.
3. To update, `git pull` the release and run step 1 again. Database changes apply when the backend starts, so take
   a [backup](backup-restore.md) first.
4. After renewing the certificate: `docker compose ... restart web` → verify: the browser shows the new expiry date.

## Image security updates
The images add newer operating system and nginx packages on top of their pinned base images. CI scans both with
`scripts/scan-dependencies --images`. When it fails, move the base image digest or the nginx version in
`infra/Dockerfile.*` forward; on a running server, rebuild with `--no-cache` to pick up package updates.

## What the proxy does
TLS, redirect from HTTP, security headers, the upload size limit, and request limits. All computers in the hospital
usually share one public address, so raise `LOGIN_RATE`, `API_RATE` or the bursts if the `web` log
shows status 429. Staff see only a general error message then, and a page reloaded at that moment shows the sign-in
page; opening the site address again a little later signs them back in.
Bodies passing through are buffered in memory (`PROXY_TMP_SIZE`, default 256m), never on disk; raise it if large
uploads at the same time fail with error 500. The host can still swap memory out, so turn swap off or encrypt it.
Only the file, sync upload and stock count line paths take large bodies (a `GET` or `HEAD` on them does not), and one address may hold `UPLOAD_CONNECTIONS` uploads (8) and
`API_CONNECTIONS` other requests (200) open, which together fit in that memory. **Several addresses together can
still fill it** without signing in, and uploads then fail until they stop; where possible, let only the hospital's
addresses reach the server. Access logs leave out query strings, and only critical proxy errors are logged, because both can hold patient names.

Container logs are rotated (about 100 MB each), so copy out anything that must be kept longer.

## If it goes wrong
`docker compose ... logs app` and `logs web`. To roll back, check out the previous release and run step 1; if that
release cannot read the upgraded database, restore the backup taken before the update.

## Not covered yet
Automatic deployment, a secret store, monitoring and alerts, and verifying the database's TLS certificate.

## Test the stack
`bash scripts/tests/test-stack.sh` (needs Docker).
