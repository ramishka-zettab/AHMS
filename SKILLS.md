# SKILLS.md — project skills for AHMS

Skills are short instruction files an AI agent loads when the task matches. Load the skill **before** you start the work it covers. The full working flow is in [CLAUDE.md](CLAUDE.md).

## Project skills

Files live in `.claude/skills/<name>/SKILL.md`. Skills marked *planned* are written by the task shown and do not exist yet.

| Skill | When to load it | What it enforces | File / task |
|-------|-----------------|------------------|-------------|
| `ahms-domain-rules` | Any change touching patients, clinical data, stock, money, beds or packages | The 14 non-negotiable domain rules (clinical, stock, money, beds, settings, data scope); the list is in the skill file | [.claude/skills/ahms-domain-rules/SKILL.md](.claude/skills/ahms-domain-rules/SKILL.md) |
| `ahms-backend-module` | Adding or changing a backend module, endpoint or service | Package layout, DTOs, permission key and data scope on every endpoint, one error shape, audit | [.claude/skills/ahms-backend-module/SKILL.md](.claude/skills/ahms-backend-module/SKILL.md) (worked example: [worked-example.md](.claude/skills/ahms-backend-module/worked-example.md)) |
| `ahms-db-migration` | Any schema change | Flyway naming, schema ownership, never edit an applied migration | [.claude/skills/ahms-db-migration/SKILL.md](.claude/skills/ahms-db-migration/SKILL.md) |
| `ahms-frontend-screen` | Adding or changing a screen | Folder per module, i18n keys only, permission on route and menu, offline behaviour, accessibility, tablet width | [.claude/skills/ahms-frontend-screen/SKILL.md](.claude/skills/ahms-frontend-screen/SKILL.md) (worked example: [worked-example.md](.claude/skills/ahms-frontend-screen/worked-example.md)) |
| `ahms-i18n-print` | Adding labels, PDFs, receipts or the day-end print | Three locales, glossary, clinical free text never translated, Jasper fonts | [.claude/skills/ahms-i18n-print/SKILL.md](.claude/skills/ahms-i18n-print/SKILL.md) |
| `ahms-offline-sync` | Any feature that saves data | Offline mode declared, outbox with idempotency key, conflict rules | *planned*, AHMS-62 |
| `ahms-testing` | Writing tests for any task | TDD order, Testcontainers, permission and scope tests, synthetic data only | *planned*, AHMS-62 |

When a planned skill is merged, change its row to a link and remove *planned*.

## Installed skill sets

| Set | Folder | Use it when |
|-----|--------|-------------|
| **superpowers** | [superpowers/skills/](superpowers/skills) | Following the process in `CLAUDE.md`: brainstorming, plans, TDD, debugging, review, verification, finishing a branch. Use `superpowers:writing-skills` when you write or change a skill |
| **karpathy-guidelines** | [andrej-karpathy-skills/skills/karpathy-guidelines](andrej-karpathy-skills/skills/karpathy-guidelines) | Writing or reviewing any code: think first, keep it simple, change only what was asked, define a check that can pass or fail |
| **graphify** | [graphify/skills/graphify](graphify/skills/graphify) | Understanding the codebase before a change (`/graphify`; query the graph if `graphify-out/` exists) |

## Adding a skill

Write it with `superpowers:writing-skills`: frontmatter with `name` and a `description` that starts "Use when…", under 200 lines, links to docs instead of copying them. Add a row to the table above in the same PR.
