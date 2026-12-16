# Lot A — delivery qualification and physical handoff (2026-12-16)

PR #77 was merged at `e71cbe63667e0f9fc0efe321fd5db168476ca9c2`. The qualified PR head `3883002cf005fb592a64e05f7873712744359fb4` and verified main have the same tree (`c974a05ef32b253693a4de952020043db5ce60f5`; GitHub compare reports zero changed files). The two preceding failed delivery attempts and preventive corrections are recorded in [the prior increment](lot-a-evidenced-wait-2026-12-16.md); do not count this as first-pass success. All five exact-head workflows completed successfully:

| Workflow | Run | Conclusion |
| --- | --- | --- |
| CI | [49787998354](https://github.com/Cernunos/Slimdeo/actions/runs/49787998354) | Success |
| Installable beta | [49787998347](https://github.com/Cernunos/Slimdeo/actions/runs/49787998347) | Success |
| CRF batch benchmark | [49787998378](https://github.com/Cernunos/Slimdeo/actions/runs/49787998378) | Success |
| CRF history benchmark | [49787998351](https://github.com/Cernunos/Slimdeo/actions/runs/49787998351) | Success |
| AV1 hardware qualification | [49787998384](https://github.com/Cernunos/Slimdeo/actions/runs/49787998384) | Success (fallback/contract, not physical AMD performance) |

Installable beta's Windows EXE, Ubuntu DEB, private native tool builds, Maven seed and Windows 11 Arm x64 emulation jobs all returned success. The Store test material is not a production Store publication. GitHub reports the following exact ZIP metadata for the head:

| Artifact | ID | GitHub reported archive SHA-256 |
| --- | --- | --- |
| Windows x64 | [16995998664](https://github.com/Cernunos/Slimdeo/actions/runs/49787998347/artifacts/16995998664) | `ad57b2bf74a240454eb8f55f48fb6c747068024efa931939863d984e3b9314af` |
| Ubuntu 24.04 amd64 | [16995692926](https://github.com/Cernunos/Slimdeo/actions/runs/49787998347/artifacts/16995692926) | `25dec63d040060de4f2c342a8407f4ff59d761947302ce48947e689877a89424` |

The maintainer reports that the merged version was tested locally and normal conversions worked. On follow-up the maintainer explicitly confirmed that cancellation/resumption and original retention had not been exercised as a dedicated acceptance scenario, and approved grouping remaining physical tests with final 0.2.0 qualification so the safety work can proceed. The installed artifact checksum, detailed observations, long-run and Ubuntu physical evidence were not provided. This is general Windows user acceptance, not independent exhaustive qualification. Do not mark the physical gates as passed.

**Decision:** treat the Lot A implementation as accepted for development sequencing; keep remaining physical acceptance in Lot C, using the [qualification protocol](../qualification.md) on the final candidate. Reopen only a demonstrated P0 defect; do not extend the frozen scope. Lot B starts with binding the approved source identity to the workspace observation. Candidate identity/proof binding is an independent subsequent increment.
