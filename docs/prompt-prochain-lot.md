# 0.2.0-rc.2 private Pixel acceptance

Repository `Cernunos/Slimdeo`. At this evidence checkpoint, main is `cd03d29ec2de83e6edaa24570d0b24bbbf6f04b6`. The export-fix [PR #87](https://github.com/Cernunos/Slimdeo/pull/87) is open and draft at `febc2ed7b11b964fd11cd56692679a8d4adff07a`. CI and Installable beta passed for that head. The private corrective build uses local code revision `65ff95ee7843758ee570d1db4beeb286b2497363`. Verify the live repository state before integrating the patches.

Read [AGENTS.md](../AGENTS.md), the [Lot C release gates](release-0.2.0.md#lot-c--release-candidate-and-release-gates-p0), the [December 19 replay evidence](evidence/pixel-10-replay-2026-12-19.md) and the [physical acceptance recipe](qualification-020-rc1-physical.md).

**Outcome.** Qualify a single RC2 revision with the existing RC1 acceptance and repeatable proof on the Pixel 10 Pro XL originals.

Rows 1, 16 and 21 have complete local proof at target 95. Preserve the proven metadata edit, the AAC packet and decoded-sample checks, and the 1 ms frame-timeline tolerance. Compare video length, complete VMAF and chroma proof, camera archive, output size and original digests. Record all refusal categories in the 46-row report and reconcile that inventory with the 47 reported originals.

Run the final exact Windows 11 and Ubuntu 24.04 installer checks and the Pixel batch on the frozen artifact revision. Verify offline first launch, mixed batches, interruption and resumption, original integrity, and EXE, DEB and Windows image hashes. The release plan owns the approved Pixel recipe and acceptance gate. Carry the qualified Windows image forward into the [C2 Store gate](release-0.2.0.md#lot-c--release-candidate-and-release-gates-p0).
