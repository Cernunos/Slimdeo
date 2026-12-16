# Lot B — required merge checks (2026-12-16)

## Baseline

The starting revision was `58b7c96ea1dd7b50759f89187eec5026da5daa80` with tree `7c32501dcaaaa82d35305c55eefb6612cf1fb70f`. It matches the tree of `c6eac4fb060d6ed67558f55a93e51645dea6bb35`, the qualified head of PR #81. CI and Installable beta passed that head on their first attempt. Push CI passed again on main and the maintainer reported a successful local software test. [PR #81](https://github.com/Cernunos/Slimdeo/pull/81) · [CI](https://github.com/Cernunos/Slimdeo/actions/runs/49825720351) · [Installable beta](https://github.com/Cernunos/Slimdeo/actions/runs/49825720332) · [Merge CI](https://github.com/Cernunos/Slimdeo/actions/runs/49831970971)

GitHub reported `main` as unprotected and an empty repository ruleset list. The check runs showed the same Maven preparation job name in both workflows. A dependent job can be skipped after a prerequisite fails, and GitHub can accept skipped conclusions for required status checks. [GitHub required checks behavior](https://docs.github.com/en/pull-requests/how-tos/merge-and-close-pull-requests/troubleshooting-required-status-checks#handling-skipped-but-required-checks)

## Prerequisites and enforcement

| Required status | Jobs covered |
| --- | --- |
| `Slimdeo CI required` | Maven preparation and the Windows and Ubuntu verification matrix |
| `Slimdeo installers required` | Maven preparation, both native media builds, Ubuntu DEB, Windows x64 EXE including its wizard, and Windows 11 Arm qualification |

Both statuses use `always()` and depend on every other top-level job in their workflow. Both workflows subscribe to pull requests without path filters. The final job command accepts only an all-success dependency result set. It needs no repository checkout or write permission.

The [versioned ruleset](../../.github/rulesets/main.json) uses the GitHub Actions integration ID `15368` observed on the PR #81 check runs. It targets only `refs/heads/main`, requires the up-to-date PR and both statuses, blocks deletion and non-fast-forward updates, and permits solo review with zero mandatory approvals.

The GitHub connector can inspect the repository and its checks. Its branch protection request returned HTTP 403 `Resource not accessible by integration`. The ruleset definition can be imported by a repository administrator after the new checks are observed. Record the activation and server-side readback in the PR. [Activation steps](../qualification.md#required-merge-checks)

## Qualification

Actionlint passed. The real status step commands passed 1,042 local cases covering every combination of success, failure, cancellation and skip for their declared dependencies, plus an empty input for each gate. Only the two all-success cases exited successfully. The ruleset status names and job dependencies were checked against the workflow definitions.

Offline Maven packaging preflight succeeded with Temurin 25.0.5.1 and wrapper-pinned Maven 3.10.3. All 18 Maven preparation policy tests passed locally. Offline Maven verify with qualified Linux FFmpeg and media and AV1 integration enabled passed 976 of 998 Java tests, with 22 conditional skips and zero failures or errors.

Exact-head workflow results, GitHub check names and the ruleset readback belong in the PR. Physical installed acceptance remains in Lot C.
