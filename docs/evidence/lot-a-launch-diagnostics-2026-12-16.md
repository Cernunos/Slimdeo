# Lot A — desktop launch and preparation diagnostics (2026-12-16)

## Scope and provenance

Verified base: main `728ec85eb3040a82dc8848e206c18a4a4d668e29`, merged PR #75. Its CI run 49767299898 passed; Installable beta run 49767299913 passed after a targeted Ubuntu infrastructure rerun (Microsoft APT HTTP 403, not a source correction). No other active development PR at the start. The delivery gate remains unchanged.

This increment implements the [preparation receipt contract](../architecture.md#desktop-preparation-receipts). It does not change the conversion journal, proof rules, native encoders, package dependency policy or content discovery budgets. No new dependency or media read. The Help location list is localized across all shipped catalogs. The JavaFX presentation refactor reduces the legacy view size cap from 1241 to 1238 lines rather than relaxing it.

## Local verification

Linux x64 sandbox, Temurin 25.0.5.1+2, Maven wrapper 3.10.3. The cached original Maven distribution was SHA-256 verified against the pinned wrapper digest before provisioning the wrapper cache. The source tree has no unrelated edits.

| Check | Result |
| --- | --- |
| Focused application/adapter/architecture tests | 22/22, then added deterministic blocked-write test |
| Final `./mvnw --offline --strict-checksums --batch-mode --no-transfer-progress verify` | 913 declared, 760 executed successfully, 153 skipped; zero failures/errors |
| Actual `python .github/scripts/prepare-maven-package.py --offline-only` | PASS, real packaging profile and Linux JavaFX dependencies |
| Python Maven preflight policy tests | 11 passed |
| Python packaging tests | 12 declared, 9 passed, 3 platform skips |
| Actual Java launcher using the built jar and collected JavaFX dependencies, no DISPLAY | Expected exit 1 before window; LAUNCH receipt FAILED, elapsed present, no private state path and no conversion checkpoint |

The regression scenarios include atomic rotation with one previous receipt, latest-known IN_PROGRESS after interruption, explicit failure/cancellation/supersession, shared numeric read and scan evidence, no invented ETA/cause, duplicate/obsolete process rejection, nonblocking progress when the diagnostic writer is stalled, recovery from storage failure, distinct queue and diagnostic locks, and explicit purge preserving unrelated files.

## Remaining proof and decision

The local sandbox has no virtual display or qualified libvmaf FFmpeg and cannot run Windows native tests. The 153 Maven skips include native/media, graphical and platform-gated tests. The executable graphical restore/discovery tests now assert durable terminal receipts. The exact candidate package recipe also checks startup/restore receipts, conversion checkpoint preservation, an occupied-report startup failure and purge. These changes must pass on both workflow platforms, on the exact PR head; no physical result is inferred. A 350 ms packaged window smoke may cancel the separately observed restore, rather than fabricating completion. Candidate artifacts and run URLs belong in the PR evidence once available.

Retain the P0 release gate. Preparation storage is best effort; a sudden stop or unavailable state filesystem can leave a partial or absent receipt, and a previous receipt is bounded to one prior on-disk capture per scope. The next increment is evidence-based wait distinction and acceptance, not speculative OS diagnoses or new features. Run the short physical pilot on a qualified artifact and retain the existing checks. No automatic release or merge.


## First delivery attempt and recovery

PR #76 initial head `a7e74fa442954597b159e4cb55c6f1f2963b78a4`. [CI run 49776777488](https://github.com/Cernunos/Slimdeo/actions/runs/49776777488) passed first time on both native platforms, including the actual Ubuntu JavaFX tests. In [Installable beta run 49776777460](https://github.com/Cernunos/Slimdeo/actions/runs/49776777460), both Maven preparation and private media builds passed, and the exact Ubuntu DEB job passed (artifact 16989295760, ZIP SHA-256 `536496adac8abaed2b04d47615f063cf9df8293b20b4210bafa988569cfdb997`). Windows x64 built its EXE but failed [job 153354820494](https://github.com/Cernunos/Slimdeo/actions/runs/49776777460/job/153354820494): the new occupied smoke-report negative scenario timed out at 300 seconds. Windows 11 Arm qualification was skipped as a result. Not a Maven or compilation failure; do not rerun this revision or release the artifact.

The timeout is an evidenced Windows native-launcher failure-path defect. An uncaught startup exception could reach the graphical native launcher; an interactive error dialog is a plausible cause, not something demonstrated by the log. Correct the path, not the timeout: validate the smoke-report destination before JavaFX and route launch exceptions through the existing explicit nonzero process exit after the FAILED receipt is flushed. Retain exclusive report creation, and keep the exact packaged negative test, now bounded at 30 seconds; assert there is no restoration receipt. The new general Java subprocess regression exercises the same occupied-destination path before toolkit entry, without relying on a virtual display. This shifts detection of the regression to ordinary verification.

The initial success and failure evidence applies only to the initial head. Both workflows must run on the corrective head before the draft can be cleared; the original Windows result must not be hidden. No automatic release.

Corrective-head local evidence: focused 19/19 tests; complete Maven verify 914 declared, 761 passed and 153 conditional skips, no failures or errors; real offline packaging preflight PASS; Python packaging tests 9 passed/3 platform skips. Actual built JAR with JavaFX dependencies rejects an occupied smoke-report destination in under one second before toolkit startup, exits 1, retains the report bytes, writes LAUNCH FAILED and does not create RESTORE. Windows native launcher confirmation remains pending.
