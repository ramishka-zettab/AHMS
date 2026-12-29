# AHMS documentation

All lasting documentation lives in `docs/` (plus the root files `README.md`, `AGENTS.md`, `CLAUDE.md`, `SKILLS.md` and `CHANGELOG.md`).

## How we document

The rules are in [CLAUDE.md](../CLAUDE.md#documentation) and are not repeated here. In short:
- **Before** a change, superpowers writes a spec and a plan into `superpowers/specs/` and `superpowers/plans/`.
- **After** a change, the same branch updates `CHANGELOG.md` and any doc the change makes wrong.
- Keep docs short and factual: what was done, why, and how to use it.

## Templates

| Template | Use it for |
|---|---|
| [decisions/ADR-template.md](decisions/ADR-template.md) | A technical decision (context, options, decision, consequences) |
| [modules/module-template.md](modules/module-template.md) | One page per module |
| [runbooks/runbook-template.md](runbooks/runbook-template.md) | A repeatable operational procedure |

## Folders

| Folder | Purpose |
|---|---|
| [api/](api/) | API conventions and a link to the generated OpenAPI |
| [database.md](database.md) | Database conventions, ER diagram per schema, integrity rules mapped to tasks, Flyway rules |
| [decisions/](decisions/) | Technical decisions (ADRs). Hospital decisions live in `hospital/` because they have different approvers |
| [decisions/ADR-0001-stack.md](decisions/ADR-0001-stack.md) | Technology stack, versions, package root and dev environment (proposed) |
| [decisions/ADR-0002-offline.md](decisions/ADR-0002-offline.md) | Offline technology for the desktop PCs (proposed) |
| [decisions/ADR-0003-pdf.md](decisions/ADR-0003-pdf.md) | PDF reporting for Sinhala and Tamil (accepted) |
| [decisions/ADR-0004-hosting.md](decisions/ADR-0004-hosting.md) | Hosting, environments and region (proposed) |
| [hospital/](hospital/) | Hospital decisions and answers, which have different approvers from technical decisions |
| [hospital/hospital-questions.md](hospital/hospital-questions.md) | The hospital questions register (Q1–Q48) with answers, approver, date and the tasks each unblocks |
| [i18n/](i18n/) | English, Sinhala and Tamil glossary and the translation workflow |
| [modules/](modules/) | One page per module |
| [modules/M01-identity.md](modules/M01-identity.md) | Settings: keys, defaults, clinical approval, how to read one |
| [modules/M13-reports.md](modules/M13-reports.md) | Reports: the framework, scope, print log, and how to add a report |
| [modules/audit.md](modules/audit.md) | Audit log: append-only table, hash chain, nightly verification |
| [modules/sync-device.md](modules/sync-device.md) | Device registry: registered computers, credentials, silence warnings |
| [runbooks/](runbooks/) | Deploy, backup and restore, offline incident, day-end print, downtime forms |
| [reviews/](reviews/) | Review notes, for example the [Sprint 0 exit check](reviews/2026-12-20-sprint-0-exit.md) |
| [security/](security/) | Permission catalogue, data-scope rules, PDPA |
| [security/rbac-permissions.md](security/rbac-permissions.md) | Every permission key with its area, default roles and scope rule |
| [security/data-scope.md](security/data-scope.md) | What each role can and cannot see |
| [superpowers/](superpowers/) | Specs (`specs/`) and plans (`plans/`) written before a change |
| [testing/](testing/) | Test strategy and the acceptance scenarios SC1–SC23 |
| [testing/sc3-offline-manual.md](testing/sc3-offline-manual.md) | Manual offline acceptance test (SC3) on the hospital's computers; the automated one is `frontend/offline-e2e/sc3.test.mjs` |
| [testing/negative-test-template.md](testing/negative-test-template.md) | The three negative tests every endpoint needs (no sign-in, missing permission, outside scope) with a copy-paste example |
| [user-guides/](user-guides/) | One guide per role, written in M14 |

## Documents still to be written

These do not exist yet. Each moves into the table above as a link when its task is merged.

| Document | Jira task |
|---|---|
| `architecture.md` | AHMS-43 |
| `testing/test-strategy.md` | AHMS-62 |
