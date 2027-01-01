# AHMS-53 · Packages and entitlements (incl. OPD course sale)

Jira: https://zettabv2.atlassian.net/browse/AHMS-53. Builds on AHMS-48 (`V056`) and the charge contract (AHMS-154).

**Done when:** SC12 passes (the consumption part), and package revenue is charged exactly once.

## Decisions

| Topic | Decision | From |
|---|---|---|
| Charge on sale | One `PACKAGE` charge through `ChargeService.emit`; a used session sends none | Jira, C21 (AHMS-195) as the plan follows it now |
| Validity | One setting, `limits.package_validity` (days, the day of sale included). Unset: nothing can be sold | Jira "validity rule (settings)", Q26 |
| What a session uses | One package session per therapy day: the therapies of one day use one together (AHMS-61) | User, 2027-01-01 |
| Nearly used up | `limits.package_nearly_used`, starts at 2 | Jira |
| Expiry | A session after the last valid day cannot use the package | Jira step 5 |
| Cancelling | Only a package with no used session, within `limits.package_cancel_window` days of the sale; the whole charge is reversed. Unset: nothing can be cancelled | User, 2027-01-01 |
| Who sells | New key `package.sell`: Reception and Cashier full | User, 2027-01-01 |
| Who cancels | New key `package.cancel`: Admin, like `refund.approve`. M12 asks for a key of its own to reverse a charge. Admin also gets a limited `package.sell`, which shows the list and sells nothing | Proposed |
| Which sale | In OPD a package is sold at a visit of today, because the visit says paying or non-paying. The admission wizard (AHMS-82) calls `EntitlementService.sell` with the admission | Domain rule 12 |

Not here: refunding part of a used package (AHMS-135), the session record that uses a session (AHMS-69), the admission
wizard (AHMS-82).

## Steps

1. `V057`: columns for the sale and its cancelling on `package_entitlement`; the triggers also refuse a cancelled package
   and a session outside its days → verify: `TreatmentSchemaIT`, one test per rule, seen failing first.
2. Keys, settings, number sequence `PACKAGE` (`PKS-{NNNNNN}`) → verify: `IdentitySchemaIT`, `SettingSchemaIT`.
3. `/api/v1/treatment/packages` (full `settings.edit`) → verify: `PackageIT`.
4. `/api/v1/treatment/entitlements`: lookup, sell, search, cancel → verify: `EntitlementIT` (same request twice gives one
   package and one charge, also at the same moment).
5. `EntitlementService.useSession` for AHMS-69 → verify: `EntitlementIT` (two threads, one use; the last session goes once).
6. Screens `/admin/packages` and `/packages` in three languages → verify: Vitest, lint, build, browser check.
7. Docs and `CHANGELOG.md`.
