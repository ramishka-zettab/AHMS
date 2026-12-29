**Jira:** [AHMS-<n>](https://zettabv2.atlassian.net/browse/AHMS-<n>)

<!-- Title: "AHMS-<n>: <what changed>". Base branch: dev. -->

## Summary

<!-- What changed and why, in two or three lines. -->

## Evidence

<!-- What proves it works: test names and results, build and lint output, the browser check result for UI changes (no images). "Looks right" is not evidence. -->

## Gaps

<!-- What is missing, untested or risky: edge cases, error handling, security, hard-coded values, docs. Write "None" only if you checked. -->

## Criteria check

<!-- Each acceptance criterion from the Jira issue, spec or plan: met / not met, and where it is met. -->

| Criterion | Met? | Where |
| --------- | ---- | ----- |
|           |      |       |

## Definition of Done

- [ ] A failing test was written first, then the code
- [ ] Tests, lint and build were run and their output read (CI is green)
- [ ] `CHANGELOG.md` has an entry under `[Unreleased]`
- [ ] Affected docs are updated (README, setup steps, API or schema docs, `.env.example`)
- [ ] No hard-coded business values, and no secrets or personal data in code, logs or fixtures
- [ ] `/security-review` was run if this touches auth, permissions, payments, file upload or personal data
- [ ] New dependencies are pinned and named here
