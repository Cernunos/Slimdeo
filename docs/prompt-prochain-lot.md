# Next increment — 0.2.0 Lot B (upgrade compatibility)

Repository `Cernunos/Slimdeo`. The recovery coverage increment starts from merged main `86756cd401b737f70199fceedaeaf3658d9286bf` ([PR #82](https://github.com/Cernunos/Slimdeo/pull/82)). Begin after the maintainer merges the recovery PR and its exact head passes both required workflows. Verify the current main, open PRs, delivery checks and branch ruleset. Physical release acceptance remains in Lot C.

Read [AGENTS.md](../AGENTS.md), the [Lot B release plan](release-0.2.0.md#lot-b--safe-and-maintainable-delivery-p0), the [batch and publication contracts](domain-model.md) and the [recovery coverage evidence](evidence/lot-b-recovery-coverage-2026-12-16.md).

**Outcome.** An approved batch recorded before publication receipts were introduced retains its approved choices, outcome and available proof when reopened or resumed after upgrade.

Audit the existing codec fixtures and installed upgrade smoke against the application path from restoring the queue to reopening history and exporting the report. Choose the most consequential uncovered legacy state, using a released state format and deterministic fixtures. Verify stable row identities, current availability independent of historical publication, agreement between live, archived and exported results, and preservation of originals and occupied destinations. A matching legacy output retains its recorded byte evidence. Full-file proof coverage requires an actual recognized receipt. Fix a reproducible defect or add the focused regression, then record the decision coverage and qualify the exact head.
