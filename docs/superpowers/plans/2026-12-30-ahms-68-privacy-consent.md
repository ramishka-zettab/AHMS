# AHMS-68: privacy notice and consent capture

Jira: https://zettabv2.atlassian.net/browse/AHMS-68. Scope is capture **at registration**; recording or withdrawing consent later is AHMS-81.
Built on the Q9 default (owner approved, 2026-12-19). The notice wording is a draft until the responsible person approves it.

## Decisions
- The notice is a versioned table `patient.privacy_notice` (three languages, text never changes), not a `core.setting` row: a setting holds one
  value of at most 1000 characters. Editing and approving it on a screen is not part of this issue.
- `patient.consent` gains the signer's relationship, the staff member and the notice version. Photo and research consent are their own rows,
  written only when given.
- An online registration that names no version records the one in force. An offline one records none, and may leave
  out the relationship, so entries queued before this change still upload (changed after the security review).
- A signer who is not the patient must name their relationship (the `relationship` reference list).

## Steps
1. Migration and server: notice table, consent columns, validation → verify: integration and validator tests.
2. `GET /api/v1/patients/privacy-notice`; the notice travels to computers with the registration rules → verify: integration tests.
3. Registration and quick registration screens, online and offline: notice text, relationship, photo and research boxes, three languages → verify: component tests, SC3, browser check.
4. Docs, changelog, security review, review loop.
