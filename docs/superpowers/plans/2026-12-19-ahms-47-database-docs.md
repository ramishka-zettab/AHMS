# AHMS-47: `docs/database.md`

Jira: https://zettabv2.atlassian.net/browse/AHMS-47 (Sprint 0, M00; depends on AHMS-22; decision Q8)

**Goal:** one document that holds the database conventions, a first ER diagram per schema, the database-level integrity rules (each mapped to the Jira task that builds it) and the Flyway rules, so the first module migrations follow one set of rules.

## Sources and how conflicts were settled

- The system plan has only one short card, "Database conventions", and no column lists, naming rules, Flyway naming or soft-delete columns. Where the plan is silent, the document records what the merged migrations V001 to V004 already do (AHMS-77, 131, 118, 239), because those are the real baseline.
- Q8 (number formats) is a standard default that the owner approved building on (2026-12-19), not a hospital answer. The document marks the formats as "default".
- Conflict found: the plan says "UUID keys", the merged migrations use `bigint GENERATED ALWAYS AS IDENTITY`. The document describes what is built and lists the difference as an open decision (Jira decision issue AHMS-242, plus an entry in `automation/needs-human.md`). It does not change any migration.

## Decisions for the document

- The ER diagrams show the entity names of the plan's schema table (every one of them) and the real columns for tables that already exist (`core`, `audit`). Columns of tables that do not exist yet are not invented: each module's schema task refines its own diagram in the same PR as its migration (the issue's own note). Relationships drawn are those the plan states in prose or that a child table needs (for example an invoice item belongs to an invoice).
- No new migration, no code change.

## Steps

1. Write the conventions section from the plan card plus what V001 to V004 do → verify: every plan statement in the "Database conventions" card appears, and every claim about built tables matches the migration files.
2. Draw one Mermaid ER diagram per schema (13) plus an overview → verify: every entity in the plan's schema table appears (script check); diagrams parse.
3. List the integrity rules with the Jira key that builds each → verify: every rule row has a key, and every key exists in Jira.
4. Write the Flyway naming and ownership rules → verify: V001 to V004 and the two repeatable scripts follow them.
5. Link the document from `docs/README.md` and `docs/modules/audit.md`; add the CHANGELOG entry → verify: links resolve.
