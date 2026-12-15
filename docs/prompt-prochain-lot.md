# Next development increment — 0.2.0 Lot A (execution timing and liveness)

Repository: `Cernunos/Slimdeo`. The current verified starting main is `809687685a2ebc71176596b8d2910d1e052fb0df` (PR #64 merged). The second increment observes native encoder launches and attempt bounds. Its tested production and test code is `b5cbd36e8bca87113fc7e67b60b5610fc8cdbcb4`; start from exact current main only after the second increment is reviewed and merged and no other development PR is active.

Read [AGENTS.md](../AGENTS.md), [architecture](architecture.md), the [release plan—Lot A](release-0.2.0.md#lot-a--execution-observability-and-results-p0), [qualification](qualification.md), and the [second increment evidence](evidence/lot-a-encoder-observation-2026-12-15.md).

**Outcome:** users know how long the current operation has run and whether Slimdeo is still making measurable progress. Extend the existing typed observations to provide monotonic stage/row/batch elapsed time, trustworthy ETA or unknown, and a bounded heartbeat during active work including unmeasured waits. Define and test inactivity observations separately from a confirmed blocked operation or evidenced disk/network/cloud availability. Continue remaining fingerprint passes and early anonymous diagnostic checkpoints following the A1–A3 requirements; do not introduce a parallel execution model. Keep the existing source identity and publication protections, production CPU policy and scope freeze.

**Evidence:** characterization tests first; deterministic fast/slow/blocked/unknown observations, cancellation and reset across retries/rows, no invented ETA, bounded event queues/storage, no redundant reads, responsive UI and real PowerShell 5.1/redirected console when available. Run exact qualified tests and package checks. No new GPU routing, media profiles or speculative optimization. Update only the owning documents and record exact revisions, limits and results before opening one PR. No automatic merge or publication.

## Handoff

Close remaining A1–A3 requirements (other fingerprint passes and availability, fallback reasons, early anonymous checkpoints and interruption) before A4/A5: one outcome projection for verified quality, bytes and time, and the new summary UI. Do not start Lot B until Lot A acceptance is satisfied. Follow [AGENTS.md](../AGENTS.md#handoff).
