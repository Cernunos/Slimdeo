# Next increment — 0.2.0 Lot B (required merge checks)

Repository `Cernunos/Slimdeo`. The installer UI gate increment starts from merged main `d19e310dae8e6cfaa3e66ab163ccbeec78b6f45e` ([PR #80](https://github.com/Cernunos/Slimdeo/pull/80)). Begin after the maintainer merges the gate PR and its exact head passes CI and Installable beta. Verify main and inspect any delivery failure before starting. Physical release acceptance remains in Lot C.

Read [AGENTS.md](../AGENTS.md), the [Lot B release plan](release-0.2.0.md#lot-b--safe-and-maintainable-delivery-p0), the [delivery quality gate](qualification.md#delivery-quality-gate) and the [installer UI gate evidence](evidence/lot-b-installer-ui-gate-2026-12-16.md).

**Outcome.** GitHub requires successful CI and installer qualification before a developer can merge a Slimdeo PR into `main`. GitHub reported `main` as unprotected and returned an empty repository ruleset list on the baseline. Read both again before acting.

Identify the stable check contexts from an exact-head PR. Choose protection compatible with a solo maintainer that requires a PR, requires the relevant checks and protects `main` from force pushes. Verify that every supported PR path can produce the required checks and that the maintainer retains a practical review path. Record the actual configured settings and their readback. If the necessary administration action is unavailable, state the precise blocker and the settings the maintainer must apply. Keep coverage and the physical RC campaign in their owned release-plan scope.
