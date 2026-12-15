# Next development lot — 0.2.0 Lot A

Repository: `Cernunos/Slimdeo`. The verified starting reference for this plan is `d924bdbaf92bb882f1325f7c392a45e6518a1c8c` (PR #62 merged). Start from current main **after this documentation PR is reviewed and merged**; record its exact SHA and verify there is no other active development PR.

Read [AGENTS.md](../AGENTS.md), the [documentation index](README.md), [architecture](architecture.md), [domain model](domain-model.md), [release plan—Lot A](release-0.2.0.md#lot-a--execution-observability-and-results-p0), [qualification](qualification.md), and the [audit](evidence/audit-2026-12-15.md).

**Outcome:** users know what Slimdeo is doing, whether it is progressing and what quality and storage benefits it verified. Implement A1–A5 of the release plan as a coherent product increment, covering the desktop and qualification kit. Retrieve any previous JavaFX implementation only if a real revision is found. Preserve existing production CPU routing, file safety and all publication gates. Do not activate GPU, add media profiles or broaden scope. Use the user's partial AMD receipt as diagnosis if provided, but do not wait for a hardware qualification to deliver Lot A.

**Evidence:** characterization tests first; measured event and projection tests, actual UI and console tests, long/slow/unknown reads, early interruption/recovery, fallback, historic and mixed outcomes. Run the required qualified test suite and package checks. Record actual results, limits and exact SHAs. Update the release plan and relevant owning docs; defer new ideas to the roadmap. Open one reviewable PR, no automatic merge or publication.

## Handoff

Follow [AGENTS.md](../AGENTS.md#handoff). If Lot A is complete, prepare Lot B from the verified integrated revision; otherwise prepare a focused recovery prompt. Do not duplicate the release plan.
