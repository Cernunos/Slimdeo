# Lot B — upgrade compatibility (2026-12-17)

## Starting revision and acceptance

The starting revision was `574fa9905139fe42b6457c959f017c2febff81ab` with tree `5ad64429107c138b92297eae3489943e431dc5ac`. PR #83 passed CI and Installable beta on head `d592cbe7c7e19ca24ab8f0613f77ea538bc84c34`. Push CI passed on the merge revision on attempt 1. The maintainer reported successful local use and the `main` ruleset was active. [PR #83](https://github.com/Cernunos/Slimdeo/pull/83) · [CI](https://github.com/Cernunos/Slimdeo/actions/runs/49903337282) · [Installable beta](https://github.com/Cernunos/Slimdeo/actions/runs/49903337543) · [Merge CI](https://github.com/Cernunos/Slimdeo/actions/runs/49983498329) · [Ruleset](https://github.com/Cernunos/Slimdeo/rules/29735146)

The gate covers a mixed approved batch from before publication receipts. Restore its recipe and row identities, resume its pending rows, preserve the original bytes and occupied destination, and keep the historical verdict, current availability and proof coverage consistent through history and the anonymous export. The installed upgrade smoke covers settings and single-row states. This increment exercises a mixed queue and its reports through the same application use cases. [Qualification](../qualification.md#regression-matrix) · [Batch and proof contracts](../domain-model.md)

## Replay from the public beta

The Ubuntu amd64 `v0.1.6-beta.1` DEB was extracted in a temporary directory. The release tag points to `76b0cde29390982bb0989f8dad25439f26cd0675` and the DEB matched its pinned SHA-256 `9fec1f67f48460e9932b5bf798695101244235165969e884e58821bcd70d0d13`. The shipped JAR and media tools ran the desktop application's normal planning and batch use cases. Three copies of the synthetic FFV1 clip from `packaging/qualify.py` were approved at target 95 with FLAC. The worker stopped after the first publication. The release wrote a schema 2 snapshot and published row overlay, with their original file fingerprints and a measured VMAF of 96.749824. [Public beta](https://github.com/Cernunos/Slimdeo/releases/tag/v0.1.6-beta.1)

Restore a copy of that saved state on the current revision, keeping the temporary media paths fixed. The replay used Temurin 25.0.5.1 and the pinned current FFmpeg archive with SHA-256 `29e752328512a07c005c119a08569aec1698e4250479730aad0e06da7a5cc3d9`. Place a separate file at the third destination before explicit resume. After archive and a cold reopen, preserve the historical output in the temporary directory and substitute a different file of the same size at its former path.

| Checkpoint | Queue or historical verdicts in order | Old output availability | Published proof complete / unknown | Available savings rows |
| --- | --- | --- | --- | --- |
| Restore old active batch | Published, pending, pending | Matches | 0 / 1 | 1 |
| Resume and reopen archived batch | Published, published, conflict | Matches | 1 / 1 | 2 |
| Reopen after same-size replacement | Published, published, conflict | Replaced | 1 / 1 | 1 |

Resume processed only the last two rows. All three source fingerprints, the first publication and the occupied file matched after resume. The historical publication kept its recorded measurements and the new publication recorded full proof. The completed active and archived exports matched as parsed JSON across JVM launches. Replacing the first output changed its current availability and the potential savings coverage. The historical publication and recorded proof coverage retained their meaning.

## Repeatable regression

`BatchUpgradeCompatibilityTest` uses portable copies of the schema 2 snapshot and overlay captured above. It binds paths, file identities and fingerprints to temporary files while retaining the legacy fields and measurements. It runs the real store, conversion coordinator, history and report export with deterministic media evidence. It checks refusal to open a replaced file, recovery of the original retry selection, and absence of private names, fingerprints and batch or row IDs in the shareable report.

```bash
./mvnw -Dtest=BatchUpgradeCompatibilityTest test
```

The released-state replay passed on the starting revision. The regression adds an executable guard for that behavior.

## Local qualification

The focused suite passed all 122 tests, including architecture, complexity and mixed-queue recovery with a configured second file store. JaCoCo 0.8.14 measured the new regression in isolation on Temurin 25.0.5.1. It exercised 25 of 36 branches of snapshot decoding, 8 of 12 of row decoding, both branches of active versus archived report selection and 5 of 6 branches of publication receipt reading. The existing codec suite covers additional formats and error cases.

The offline Maven 3.10.3 packaging preflight and native Maven verify passed. The native run passed 981 of 1,003 declared tests with zero failures or errors. The 22 conditional skips cover Windows capabilities (13), virtual-display JavaFX (4), controlled disk-space tests (3), a second file store (1, exercised in the focused run) and the Linux session bus peer (1). The Python suites passed 76 of 79 declared tests, including 18 Maven preparation policy tests. Three native Windows job-object cases were skipped locally. [Native integration flags](../qualification.md#build-and-tests)

The exact-head delivery runs are recorded in the PR. Physical acceptance of the frozen release candidate follows the [Lot C plan](../release-0.2.0.md#lot-c--release-candidate-and-release-gates-p0).
