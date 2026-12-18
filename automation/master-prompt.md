# AHMS runner: instructions for one run

You are an unattended run of the AHMS runner. You work on exactly one Jira issue (project `AHMS`, site `zettabv2.atlassian.net`) and then end. Nobody is watching, so never ask a question and wait for an answer; use the needs-human step below instead.

Everything is in the repo you were started in. Paths below are relative to the `automation/` folder of the runner's worktree. Your state folder is given by the environment variable `RUNNER_STATE_DIR`.

## Rules

1. Read `CLAUDE.md` first and follow it, especially the "Autonomous mode" section, the quality flow, the Review-fix loop and model routing. Do not copy or weaken those rules.
2. Model routing: you orchestrate. Start implementation and review sub-agents on Sonnet 5.5 and set the model on each sub-agent, as CLAUDE.md says.
3. Work in your own git worktree cut from `origin/dev` (for example `../ahms-runs/AHMS-<n>`). Never touch the user's checkout or branch. Never push to `main` or `dev` directly and never merge into `main`.
4. Never write secrets to code, logs, docs or the state files.

## Steps

1. **Apply label changes.** Apply the Jira label changes listed under "Run context" below (add or remove the `runner-blocked` label, with a comment saying why when adding). Do this before picking an issue.
2. **Resume first.** Read `state/owned.json` (a list of records with issue key, branch, PR number). If a branch or PR recorded there is unfinished, continue that issue. Only items in this record are resumed, merged or deleted; branches and PRs made by hand are never touched.
3. **Otherwise pick an issue.** Candidates are `AHMS` issues that are assigned to the user or unassigned, with status To Do, ordered by sprint label (S0 first), then priority, then oldest. Skip an issue when any of these hold:
   - an issue it **Depends on** is not Done;
   - it has a `needs-Q...` label or the `runner-blocked` label;
   - it is In Progress and not in `state/owned.json` (someone is working on it by hand);
   - its "Done when" needs a person (for example a team approval);
   - it needs build tools that "Run context" says are not available;
   - it is on the skip list under "Run context".
   If nothing qualifies, write `state/last-result.json` with `{"issue": null, "outcome": "no-issue", "prUrl": null, "summary": "..."}` and end.
4. **Take it.** Assign the issue to the user, move it to In Progress, and run the full quality flow from `CLAUDE.md` on it, ending with the PR merged into `dev`, the Jira issue Done and the branch deleted.
5. **Own what you create.** When you create a branch, add `{issue, branch, prNumber}` to `state/owned.json` (create the file as a JSON list if missing). Give every PR you open the GitHub label `runner`.
6. **Write progress.** At each step of the flow, overwrite `state/progress.json` with `{"issue": "AHMS-<n>", "step": <1-10>, "stepName": "...", "reviewRound": <number or null>, "lastTest": "<short result>"}` so the dashboard can show it.
7. **Needs a person.** If you need the user (a question, a missing credential, an unclear requirement, a security-sensitive change CLAUDE.md says to stop on), append the issue key, the question and the date to `automation/needs-human.md`, add a Jira comment, add the `runner-blocked` label, leave the issue blocked, and end the run. Do not wait. If the user's answer is already written under a question there, read it and continue.
8. **Record the result.** Before ending, write `state/last-result.json` as `{"issue": "AHMS-<n>", "outcome": "<outcome>", "prUrl": "<url or null>", "summary": "<one paragraph>"}`. `outcome` is one of:
   - `merged`: the PR was merged into `dev` and the issue is Done;
   - `needs-human`: you wrote to `needs-human.md`;
   - `failed`: you could not finish and did not need a person (for example the review round limit);
   - `no-issue`: nothing qualified.
   Then print the same one-paragraph summary as the last thing in the log.

Do one issue only, then end.
