# Next development increment — 0.2.0 Lot A (desktop diagnostics and remaining observations)

Repository: `Cernunos/Slimdeo`. Verified starting main `cb0eacdcce3138a415d46a64dfa3e8ad2d639c6c` (PR #66 merged, all five workflows passed). Fourth increment code/tests/tools commit `38dca7d3ef87d0ccd4a47b6e4c7b01cf302a1234` adds early anonymous qualification checkpoints and measured corpus integrity passes. PR #67 recovery commit `957fd986e9a63eb33b4f3c3a6d74919a36616692` corrects the Windows exact-installer interruption harness. Start from exact current main only after the corrected PR passes all five workflows and is reviewed/merged, with no other active development PR.

Read [AGENTS.md](../AGENTS.md), [architecture](architecture.md), the [release plan—Lot A](release-0.2.0.md#lot-a--execution-observability-and-results-p0), [qualification](qualification.md), and [fourth increment evidence](evidence/lot-a-qualification-checkpoints-2026-12-15.md).

**Outcome:** desktop users have meaningful, anonymous diagnostics from launch and can distinguish preparation, reading, conversion, verification and explicit interruption. Complete the remaining A1–A3 coverage: compact versioned desktop launch/transition checkpoints using existing typed observations and durable batch state; remaining workspace/candidate integrity reads and known availability/refusal/fallback reasons. Do not invent a wait cause or whole-batch ETA. Keep independent integrity checks, original/destination safety, CPU routing and all qualified artifacts unchanged. Keep the qualification launcher preparation boundary explicit; if adding early launcher checkpoints, test PowerShell 5.1 and retain the same anonymous lifecycle semantics. Avoid duplicating calculations or introducing a second execution state machine.

**Evidence:** characterization tests first; interruption before first row and during verification, terminal outcomes and recovery, existing schema readers, bounded observations, last state after interruption, no private paths, filenames or digests in shareable export. Run qualified Java and Python tests, exercise the actual desktop presentation where feasible, and record exact revisions, limits and physical qualification needs. One focused PR; no automatic merge or publication.

## Handoff

Close remaining A1–A3 before A4/A5: shared outcome projection for verified quality, bytes and time and the new summary UI. Do not start Lot B until Lot A acceptance is satisfied. Follow [AGENTS.md](../AGENTS.md#handoff).
