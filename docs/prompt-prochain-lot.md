# Next development increment — 0.2.0 Lot A (execution and diagnostic)

Repository: `Cernunos/Slimdeo`. Lot A started from main `548cbc2b44d5fbe67bc0c2148d3d59c92758da85` (PR #63 merged). The first increment implements measured source fingerprint progress and coalesced desktop updates. Start from the exact current main after the first increment is reviewed and merged; verify its SHA and that no other development PR is active.

Read [AGENTS.md](../AGENTS.md), [architecture](architecture.md), the [release plan—Lot A](release-0.2.0.md#lot-a--execution-observability-and-results-p0), [qualification](qualification.md), and the [first increment evidence](evidence/lot-a-fingerprint-progress-2026-12-15.md).

**Outcome:** complete the remaining A1–A3 visibility and diagnostic requirements. Extend existing typed snapshots to cover actual encoder invocation, sample attempts, measured stage and batch elapsed time, trustworthy ETA or unknown, other fingerprint passes, heartbeat/unknown wait, evidenced availability, early anonymized checkpoints and interruption. Cover the qualification kit's initial and final integrity passes and actual child execution; preserve independent integrity checks, file safety, the production CPU policy and the scope freeze. Do not equate elapsed time without a measurement with a confirmed stall or cloud cause.

**Evidence:** characterization tests first; deterministic fast/slow/blocked/unknown observations, actual encoder and fallback, early interruption; bounded storage, no redundant reads, responsive UI and real PowerShell 5.1/redirected console; exact qualified tests and package checks. No new GPU routing, media profiles or speculative optimization. Update only the owning documents and record exact revisions, limits and results before opening one PR. No automatic merge or publication.

## Handoff

After A1–A3 are complete, proceed to A4/A5: one outcome projection for verified quality, bytes and time, and the new summary UI. Do not start Lot B until Lot A acceptance is satisfied. Follow [AGENTS.md](../AGENTS.md#handoff).
