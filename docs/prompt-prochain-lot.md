# Next increment — 0.2.0-rc.2 private Pixel acceptance

Repository `Cernunos/Slimdeo`. The recovery starts from main `84abcedd561e7c5a112d45e4b4a7143a39f03981` after [PR #85](https://github.com/Cernunos/Slimdeo/pull/85). Read back the candidate PR, exact head, current main and both required workflows. Use the supplied private originals and the historical report to track the replay scope.

Read [AGENTS.md](../AGENTS.md), the [Lot C release gates](release-0.2.0.md#lot-c--release-candidate-and-release-gates-p0), the [Pixel recovery evidence](evidence/lot-c1-pixel10-rc2-2026-12-17.md) and the [physical acceptance recipe](qualification-020-rc1-physical.md).

**Outcome.** Qualify 0.2.0-rc.2 with complete proof on the supplied Pixel 10 Pro XL originals and the existing RC1 checks.

First repeat a known affected HEVC original on the exact Windows installer at target 95, automatic audio and original rendering. Compare its source admission and complete conversion with the private replay evidence. If it still refuses, distinguish the container declaration, HEVC configuration trace and decoded profile before changing admission. Then exercise the supplied originals at 97 and keep the two H.264 timeline diagnoses tied to their available evidence. Preserve original bytes and record the verdict for each row. Complete physical acceptance before reusing the Windows image for the [C2 Store gate](release-0.2.0.md#lot-c--release-candidate-and-release-gates-p0).
