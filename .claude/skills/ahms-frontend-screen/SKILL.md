---
name: ahms-frontend-screen
description: Use when adding or changing a screen, page, dialog, form, menu item or route in the AHMS Vue frontend, including a quick demo or placeholder screen
---

# AHMS frontend screen

Every screen is trilingual, guarded by a permission and honest about being offline. The code to copy is in [worked-example.md](worked-example.md). Any text a user reads also follows [ahms-i18n-print](../ahms-i18n-print/SKILL.md): load it too.

## Hard rules

1. **No text in a template or script.** Labels, buttons, titles, errors, empty states, `aria-label`: all `t('key')`, with real Sinhala and Tamil in the same change. "English for now" does not change this.
2. **Every screen states who can open it.** `meta.permission` on the route and the same key in `menu.ts`, using the key for what the screen does ([rbac-permissions.md](../../../docs/security/rbac-permissions.md)). **Never borrow an unrelated key** to fill the slot: it hides the screen from the wrong people. If no key fits: a screen that shows no hospital data may have none, like Home (every signed-in user), and you say so; otherwise ask, because a new key is a backend change (`ahms-backend-module`).
3. **The frontend is not the security boundary.** The API checks the permission and the data scope. Hiding a button protects nothing.
4. **Say what happens offline.** Pick one row in the table below and state it in the PR.

## Where things go

| What | Where |
|---|---|
| Screen, API client, types, tests | `frontend/src/modules/<module>/`: `<Name>Page.vue`, `api.ts`, `types.ts` (a small module may keep its types in `api.ts`), `<Name>Page.test.ts` |
| Route and menu entry | `app/router.ts`, `app/menu.ts` (replace the `placeholder` entry if one exists) |
| HTTP | `createAppHttpClient()` from `core/config`; never a bare `axios` or a literal URL host |
| Dates, numbers, money | `core/i18n/formats.ts`; never `toLocaleString()` |
| Shell pieces (not for module screens) | `app/layout/` |

The page takes its API as an optional prop (`props.api ?? createXApi()`), so tests pass a fake.

## Offline (Q3)

| The screen | Do |
|---|---|
| Changes or reads what only the server holds: settings, users, roles, refunds, prices, hospital-wide reports | Add the route name to `NEEDS_CONNECTION` in `router.ts`; `NeedsConnection` blocks it and keeps what was typed |
| Daily work that will run offline, but has no local store yet | `useOnline()`: show an offline `v-alert` and disable saving, as `QueueBoardPage` and the worked example do |
| Saves offline (outbox) | Needs an idempotency key and conflict rules; ask first, `ahms-offline-sync` (AHMS-62) is not written yet |
| Calls no server | Nothing; say so |

`ConnectionPill` in the header shows the state (not on public or `fullScreen` routes); it does not stop a save.

## Forms mirror the API

- Same required fields and lengths as the request record, as named constants, so mistakes show before the round trip. Business rules and admin settings stay on the server: never copy a limit, price or list into the screen.
- Show the server's answer too: `fieldErrorKeys(error, te)` under each field and `errorKey(error)` above the form (`modules/settings/formatError.ts`).
- A 409 is a conflict: often someone else changed it (reload), but also a state or duplicate clash. `errorKey` words every 409 as "someone else changed this", so map the `messageKey` of other conflicts to their own message. Disable the button while saving.
- Typed text (names, notes, addresses) is shown exactly as stored.

## Accessibility and tablet width

Desktop first (Q2), but usable at 768 px.

- Every input has a `label`; a control without visible text has an `aria-label` from a key. Icon-only buttons too.
- Buttons are `<v-btn>`, forms submit on Enter (`<form @submit.prevent>`), table headers have `scope="col"`.
- Status is never colour alone: write the word.
- `v-row`/`v-col` with `cols="12" sm="…"`, `flex-wrap`, `max-width` not `width`; wide tables inside `v-table`. The menu takes 220 px.

## Tests

Test first: list shows, save sends the right body, server error shows, offline cannot save, a user without the key lands on `no-access`. A new menu entry also changes the expected menus in `app/roles.test.ts` for each seeded role that holds the key.

Run in `frontend/`: `npm run lint && npm test && npm run build`. Add the `CHANGELOG.md` line. If you did not look at it in a browser, say so.
