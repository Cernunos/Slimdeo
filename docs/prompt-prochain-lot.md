# Next increment — 0.2.0 Lot C1 (release candidate)

Repository `Cernunos/Slimdeo`. The upgrade compatibility increment started from `574fa9905139fe42b6457c959f017c2febff81ab` ([PR #83](https://github.com/Cernunos/Slimdeo/pull/83)). Begin after the maintainer merges the upgrade PR and its exact head passes both required workflows. Read back the current main SHA, open PRs, delivery checks and live branch protection.

Read [AGENTS.md](../AGENTS.md), the [Lot C release gates](release-0.2.0.md#lot-c--release-candidate-and-release-gates-p0), [physical candidate instructions](qualification.md#physical-candidate-instructions), [distribution](distribution.md) and the [upgrade compatibility evidence](evidence/lot-b-upgrade-compatibility-2026-12-17.md).

**Outcome.** Freeze one 0.2.0 release candidate with qualified Windows x64 and Ubuntu amd64 artifacts and an app image ready to package for Microsoft.

Record the exact revision, installer and image digests, source and native tool provenance, SBOM, notices and security review. Run both required workflows, including the public-beta upgrade. Verify offline first use, short and long mixed batches, deliberate interruption and resume, current availability in history, safe original management, and UI and power behavior with the exact installers on real Windows 11 and Ubuntu 24.04. Record evidence under the release gates and surface any P0 failure or missing physical receipt. Reopen implementation only for a demonstrated release blocker.

Carry the frozen image into the second iteration for Store assembly and validation. Confirm the Partner Center identity and Store version before producing the upload package. Use the [two-iteration plan](release-0.2.0.md#lot-c--release-candidate-and-release-gates-p0) for the exit criteria. Reserve a third iteration for a demonstrated release blocker.
