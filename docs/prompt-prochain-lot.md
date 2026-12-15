# Next development increment — 0.2.0 Lot A (integrity and early diagnostics)

Repository: `Cernunos/Slimdeo`. Verified starting main `af81a06cdf7784e6905087f42016e19361d81cd9` (PR #65 merged, all five workflows passed). Third increment code/tests/tools commit `078beccd8d1a1d3c53ffbc889bb89547c586914f` adds timing, heartbeat and conservative operation ETA to the common observations. Start from exact current main only after this increment is reviewed and merged and no other development PR is active.

Read [AGENTS.md](../AGENTS.md), [architecture](architecture.md), the [release plan—Lot A](release-0.2.0.md#lot-a--execution-observability-and-results-p0), [qualification](qualification.md), and the [third increment evidence](evidence/lot-a-execution-timing-2026-12-15.md).

**Outcome:** users have anonymous evidence from the very beginning of a qualification run, including interrupting it before the first pair. Complete the remaining integrity-pass observations, especially the standalone driver's initial and final corpus hashes and workspace/candidate read paths; retain independent integrity checks, reuse the existing measured reads and timing projection, and apply the product's local-source availability policy to the kit. Add compact versioned atomic anonymous launch/transition checkpoints, explicitly retain partial/cancelled/failed states and evidence-based availability/fallback reasons. Do not infer cloud or resource waits from elapsed time or process launch alone. Keep production CPU routing, file safety, validated package artifacts and the release scope unchanged.

**Evidence:** characterization tests first; interruption before first pair and during verification, deterministic cancellation and retry, unknown or genuinely evidenced availability, no filenames/paths/digests in shareable exports, bounded checkpoints and queues; test old-state readers, real native integration and package/PowerShell 5.1 checks when available. Run qualified Java and Python tests, record exact revisions and limits, and open one focused PR. Split only if proof risk requires it. No automatic merge or publication.

## Handoff

Close remaining A1–A3 before A4/A5: shared outcome projection for verified quality, bytes and time and the new summary UI. Do not start Lot B until Lot A acceptance is satisfied. Follow [AGENTS.md](../AGENTS.md#handoff).
