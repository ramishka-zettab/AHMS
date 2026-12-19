# ADR-0004: Hosting, environments and region

- **Status:** Proposed (not approved). Needs approval by the team lead and management.
- **Jira:** AHMS-29
- **Date:** 2026-12-17
- **Approver:** team lead and management (pending)

## Context

- Q1 is decided: AHMS runs on a cloud server and each computer keeps working offline.
- Q36 is only partly answered: retention periods, privacy notices, **hosting region**, Data Protection Officer and the processor agreement are open.
- The Personal Data Protection Act No. 9 of 2022 applies from 1 January 2027 (Extraordinary Gazette 2498/16, July 2026), and health data is a special category. The Act has cross-border data-flow rules (section 26, replaced by the 2025 amendment). **We have not read the amended text**, so we do not yet know what a hosting region outside Sri Lanka must satisfy. A lawyer or the hospital's Data Protection Officer must confirm this before a region is approved.
- Sri Lanka has no region of the large cloud providers. The nearest are in India (Mumbai) and Singapore.

## Targets (from the plan)

| Item | Target |
|---|---|
| App server | 2 vCPU / 4 GB |
| Managed PostgreSQL | 2 vCPU / 4 GB |
| Storage | 50–100 GB |
| Backups | Daily, encrypted, kept 30 days |
| Availability | 99.5% |
| RPO / RTO | 1 hour / 4 hours |

## Options

Monthly prices are **not filled in**: the figures found online were from other regions or from third-party blogs, so they cannot be used. Fill them from each provider's own calculator, for the same sizes, before approval.

| Option | Region candidates | Reason | Risk | Monthly cost (app + DB + storage + backup) |
|---|---|---|---|---|
| AWS (EC2 + RDS PostgreSQL) | Mumbai (ap-south-1), Singapore (ap-southeast-1) | Largest set of managed services, daily backups and point-in-time recovery built in | Most complex to run; cost is easy to underestimate | To confirm |
| Azure (VM + Database for PostgreSQL) | Central India | Strong enterprise and compliance tooling | Same complexity as AWS | To confirm |
| DigitalOcean (Droplet + Managed PostgreSQL) | Singapore | Simplest to run, predictable pricing | Fewer compliance certificates; smaller service range | To confirm |

## Decision (proposal)

No provider or region is chosen yet. Proposed next steps:
1. Fill the cost column from each provider's calculator.
2. Get the legal answer on cross-border transfer (Q36) from the Data Protection Officer or a lawyer. The question is already registered as Q36 in [`docs/hospital/hospital-questions.md`](../hospital/hospital-questions.md) (status: partly answered) and goes into the hospital kick-off pack (AHMS-71).
3. Pick the cheapest option that meets the targets in a region the legal answer allows. Record it here and set Status to Accepted.

This task creates no cloud account. Creating one needs the user's approval.

## Environments

| Environment | Where | Data | Domain and TLS |
|---|---|---|---|
| Local | Developer machine (WSL2, Docker Compose; see ADR-0001) | Synthetic only | none |
| Staging | Cloud, same shape as production but smaller | Synthetic only | `staging.<hospital domain>`, TLS from Let's Encrypt or the provider |
| Production | Cloud | Real patient data | `<hospital domain>`, TLS from Let's Encrypt or the provider |

The domain name is not decided yet.

```mermaid
flowchart LR
    PC[Hospital computers] -->|HTTPS| RP[Reverse proxy + TLS]
    RP --> APP[Backend app server]
    APP --> DB[(Managed PostgreSQL)]
    APP --> ST[(Private file storage)]
    DB --> BK[(Encrypted daily backups, 30 days)]
```

Staging and production each have this shape. Local runs the app and database on one machine.

## Consequences
- AHMS-45 (environments, deploy, backups, restore test) builds on the choice made here.
- The backup and restore scripts in `infra/backup/` follow the provider chosen.
- Production must not hold real patient data until the processor agreement (Q36) is signed.

## Sources
- PDPA effective date: https://www.ft.lk/front-page/Data-protection-compliance-regime-takes-effect-on-1-Jan-2027/44-795776
- PDPA text: https://documents.gov.lk/view/acts/2022/3/09-2022_E.pdf
- PDPA amendment bill (2025): https://documents.gov.lk/view/bills/2025/3/575-2025_E.pdf
