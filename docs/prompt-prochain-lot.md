# Next development increment — 0.2.0 Lot A (remaining observations)

Repository: `Cernunos/Slimdeo`. Verified base main `0409b0af943a177952407ba1f769b29bdbe5f145` (PR #67 merged after all five pull-request workflows passed). Fifth increment code/tests/tools commit `ce64ac585dedb961f1fef75ed4d8452bfcf41ff5` adds desktop execution checkpoints and moves shared monitoring into the durable application execution lifecycle. Start from exact current main only after the fifth increment PR passes all required workflows and is reviewed/merged, with no other active development PR.

Read [AGENTS.md](../AGENTS.md), [architecture](architecture.md), the [release plan—Lot A](release-0.2.0.md#lot-a--execution-observability-and-results-p0), [qualification](qualification.md), and [fifth increment evidence](evidence/lot-a-desktop-checkpoints-2026-12-15.md).

**Outcome:** close the remaining A1–A3 coverage without expanding the release scope. Characterize and instrument the remaining workspace/candidate integrity reads, preparation and recovery observations and known availability/refusal/fallback reasons. Use the existing typed observations and measured file port; keep the independent integrity checks, original/destination safety, CPU routing and all qualified artifacts unchanged. Distinguish evidenced waits from unknown causes; do not invent a wait cause or whole-batch ETA. Keep the qualification launcher preparation boundary explicit; if adding early launcher checkpoints, test PowerShell 5.1 and retain the same anonymous lifecycle semantics. Reuse the existing execution checkpoint and monitor; avoid duplicate computation or a second execution state machine.

**Evidence:** characterization tests first; interruption before first row and during verification, terminal outcomes and recovery, existing schema readers, bounded observations, last state after interruption, no private paths, filenames or digests in shareable exports. Run qualified Java and Python tests, exercise the actual desktop presentation where feasible, and record exact revisions, limits and physical qualification needs. One focused PR; no automatic merge or publication.

## Handoff

Close remaining A1–A3 before A4/A5: shared outcome projection for verified quality, bytes and time and the new summary UI. Do not start Lot B until Lot A acceptance is satisfied. Follow [AGENTS.md](../AGENTS.md#handoff).
