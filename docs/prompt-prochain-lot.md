# Next increment — 0.2.0 physical acceptance and Store preparation

Repository `Cernunos/Slimdeo`. The candidate increment starts from main `cc069a9306177177d692552415cacb60cae386e4` after [PR #84](https://github.com/Cernunos/Slimdeo/pull/84). Read back the candidate PR, exact head, current main and both required workflows. The PR links the frozen 0.2.0-rc.1 bundles and their digests.

Read [AGENTS.md](../AGENTS.md), the [Lot C release gates](release-0.2.0.md#lot-c--release-candidate-and-release-gates-p0), the [physical acceptance recipe](qualification-020-rc1-physical.md) and [distribution](distribution.md).

**Outcome.** Accept the exact frozen candidate on both physical targets and use its qualified Windows image to prepare the Store upload.

Complete any pending physical receipts for the frozen EXE and DEB. Resolve demonstrated P0 defects and requalify any affected bytes. After accepting C1, confirm the Partner Center identity and version, reuse the exact Windows image, and validate the submission MSIX and dossier using the [C2 gate](release-0.2.0.md#lot-c--release-candidate-and-release-gates-p0).
