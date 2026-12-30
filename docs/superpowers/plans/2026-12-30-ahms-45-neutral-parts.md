# AHMS-45: the parts that do not depend on the hosting provider

ADR-0004 is still proposed, so the project owner chose (2026-12-30) to build the provider-neutral parts first.
No cloud account and no spending.

1. Encrypted backup and restore scripts, runbook, CI test → verify: `scripts/tests/test-backup-restore.sh`.
2. Container images, Nginx with TLS and rate limits → verify: the stack starts locally and answers over HTTPS.
3. Monitoring and alerts (health, disk, backup failure, devices not uploading) → verify: a test alert.

Waiting for the provider: staging and production, CD, secret store, off-server copies and point-in-time recovery.
