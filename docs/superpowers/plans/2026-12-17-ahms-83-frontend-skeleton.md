# AHMS-83 Frontend skeleton with three languages: plan

Task: plan.md AHMS-83. Versions: ADR-0001 (`docs/decisions/ADR-0001-stack.md`). Owner: M2.

## Decisions (agreed in conversation, 2026-12-17)
- Default language is English; the choice is saved on the computer (`localStorage`), later it can become a per-user server setting.
- Si/Ta labels are drafts: a native reader must review them (hospital question Q7) before go-live.
- API base URL comes from `API_BASE_URL` in the root `.env` (the same variable the backend docs use); Vite loads only `API_*` variables, so no secret reaches the browser bundle.
- Not in scope: login screen, real permissions, offline store/outbox (AHMS-153, AHMS-156), sync pill logic (AHMS-31), icons.

## Steps (each: step → verify: check)
1. Config: `package.json` with exact pins, TypeScript, Vite, Vitest, ESLint, oxlint, Prettier, `.nvmrc` → verify: `npm ci` has no invalid peer dependencies.
2. i18n + locale files (en, si, ta), self-hosted Noto Sinhala and Tamil fonts → verify: test that all three files have identical keys and placeholders, none empty.
3. Format helpers (date, number, LKR) in `Asia/Colombo` → verify: unit test with a fixed UTC instant that crosses midnight in Colombo.
4. HTTP client: base URL, backend error shape (`code`, `messageKey`, `fieldErrors`, `traceId`), auth-token hook → verify: unit tests for an API error, a network error and the token header.
5. Auth store stub and permission route guard → verify: unit test (allowed, refused, no permission needed).
6. Shell: top bar (brand, language switcher, user menu, online pill placeholder), side menu, home page, 404 and no-access pages → verify: component test that switching language changes the visible text and `<html lang>`.
7. Docs: README, AGENTS.md commands, `docs/api/conventions.md` untouched, CHANGELOG, `.env.example` unchanged → verify: commands in the docs were run.
8. Full check → verify: `npm ci && npm run lint && npm test && npm run build` output read.

## What changed from the plan
- The code was written before its tests, not test-first. The tests were added straight after and checked by breaking the time zone on purpose (the two Colombo-time tests failed, then passed again).
- ESLint's `no-undef` is off for TS and Vue files (TypeScript already checks names, and the rule rejects `window` and `navigator`).
- The Vuetify build registers every component, so the JS bundle is about 712 kB (228 kB gzipped) and Vite warns about it. Tree-shaking is left for later.
- Not done: screenshots of the shell in the three languages (no browser run), and the Sinhala and Tamil labels were not reviewed by a native reader.
