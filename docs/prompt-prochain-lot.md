# Next increment — 0.2.0 Lot B (recovery coverage)

Repository `Cernunos/Slimdeo`. The required merge checks increment starts from merged main `58b7c96ea1dd7b50759f89187eec5026da5daa80` ([PR #81](https://github.com/Cernunos/Slimdeo/pull/81)). Begin after the maintainer merges the merge checks PR and its exact head passes both workflows. Verify main, the current PRs and any delivery failure. Physical release acceptance remains in Lot C.

Read [AGENTS.md](../AGENTS.md), the [Lot B release plan](release-0.2.0.md#lot-b--safe-and-maintainable-delivery-p0), the [delivery quality gate](qualification.md#delivery-quality-gate) and the [required merge checks evidence](evidence/lot-b-required-merge-checks-2026-12-16.md).

First verify the active ruleset and effective rules for `main`. If protection still needs activation, finish the import and verification before opening another development PR. [Ruleset activation](qualification.md#required-merge-checks)

**Outcome.** An interrupted batch can be resumed with a reliable decision and clear outcome while preserving the original and any occupied destination.

Audit the automated tests for cancellation and recovery of a previously approved batch. Map the critical decisions from cancellation before publication through interrupted publication and retry. Reproduce the most consequential uncovered decision in a deterministic test using existing fixtures and the normal application entry points. Fix a defect if one is reproduced, or add the missing focused regression. Preserve source identity, the publication proof boundary and the durable state format. Record decision coverage and keep the physical Windows and Ubuntu campaign in Lot C.
