# AHMS-137 User administration

Source: AHMS-137 (Jira), prototype v10 users screen where the issue says nothing.

## Decisions (owner, 2026-12-29)

- No email service yet: the admin copies the one-time link and hands it over (email: AHMS-259).
- A new user signs in with the work email; existing accounts keep their username.
- Changing your own password is not part of this (AHMS-258).

## Choices made while planning

- "Admin" is the `ADMIN` role. A usable admin is `ACTIVE` with a password, so an invited admin who never signed in does not count.
- A user who holds `role.manage`, and a role that holds it, can be touched only by someone with `role.manage`. Otherwise `user.manage` alone could create an administrator and keep its link.
- Invited is not a new status: it is `ACTIVE` without a password.
- Enabling removes the old password and makes a new link (v10).
- Disable reasons are the four in the issue; the earlier proposed ones are switched off.
- The role-change reason is typed text, so it goes to `core.user_role_change`, not the audit log.

## Steps

1. `V022` (email, disabled reason, session end reason, role-change history) and reasons seed → verify: `UserAdminIT`.
2. `UserAdminService` / `UserAdminController` under `/api/v1/admin/users` (`user.manage`): list, summary, roles, add, change roles, disable, enable → verify: one test per action and per guard.
3. Screen `/admin/users`, offline block, EN/SI/TA → verify: `UsersPage.test.ts`.
4. Docs, changelog, full verify, security review, review rounds.

## What changed from the plan

Review found that a link outlived a promotion or the disabling of its maker, and that `user.manage` alone could assign
roles. Links are now cancelled on those changes, and giving roles also needs `user.scope.assign`.
