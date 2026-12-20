# Adaptive CRF and offline learning verification

The implementation starts from `efee24454ea66905348fc06bf56541e3055aa9b4` on [draft PR #87](https://github.com/Cernunos/Slimdeo/pull/87), with main at `cd03d29ec2de83e6edaa24570d0b24bbbf6f04b6`. The [domain contract](../domain-model.md#quality-and-publication) and the [research study](../research-adaptive-crf.md) describe the behavior and comparison protocol.

The deterministic integration trace uses the real local workspace and simulated integral measurements. At CRF 15 the candidate fails at 94.287831 points and has size margin. CRF 10 is eligible and remains in staging while CRF 12 is encoded. CRF 12 reaches exactly 95 and is smaller than CRF 10. Only CRF 12 enters the prepared state and is published. Separate tests retain an earlier better candidate after a timing refusal or confirmed workspace exhaustion. A cancellation discards the temporary candidates and preserves the original and destination.

The durable batch test verifies that another compatible file starts at CRF 12 and skips sampling. After reopening the batch store, a harder source starts at 12 and converges through 10 to 11. The local journal supplies the hint, the current file supplies its own proof, and original bytes remain unchanged. The history tests cover incompatibility, duplicate sources, bounded recent observations and purge.

## Local checks

- JDK 25.0.5.1 and the CI-pinned FFmpeg/ffprobe 8.1.4 on Debian 13. Maven ran offline with strict checksums.
- The focused run passed 95 tests. The full native and AV1 verification passed 1,048 of 1,070 tests with zero failures and 22 conditional skips. ArchUnit, the Java metric limits and the offline packaging preflight passed.
- The Python packaging suite passed 14 of 17 tests with three conditional Windows skips. The refusal qualification was also replayed through the real qualification command with extracted Linux package media tools. The quality fixture offered smaller candidates below target 99. The compact fixture provided a measured size refusal at 95 and no eligible result even after further trials. The installed qualification validates both guards from full-file attempt records and ties the terminal result to its own recorded evidence.
- The [initial native comparison](../research-adaptive-crf.md#initial-native-replay) used synthetic inputs and fresh local comparisons. The results characterize these inputs only. They are separate from physical Pixel and mixed-corpus qualification.

## Paired pilot

The standard `MeasureCrfBatch` driver ran the same two synthetic files through durable batches at targets 95, 97 and 99, using the frozen reference and adaptive classes. The experiment used two fresh runs per arm and target, alternating their order with the same qualified FFmpeg and two reported processors. Each batch contained 429,064 original bytes. Driver fingerprints confirmed the originals after each run.

| Target | Verified outputs baseline → adaptive | Bytes saved baseline → adaptive | Median batch wall seconds baseline → adaptive |
| --- | ---: | ---: | ---: |
| 95 | 1 of 2 → 2 of 2 | 185,623 → 209,918 | 2.41 → 5.10 |
| 97 | 1 of 2 → 1 of 2 | 185,623 → 188,786 | 2.33 → 4.68 |
| 99 | 1 of 2 → 1 of 2 | 138,141 → 146,141 | 3.49 → 5.86 |

This two-file pilot measured a size benefit with longer cold runs. It cannot characterize execution time on a representative library or quantify the benefit of local history. Use the independent cohorts and separate cold and warm arms in the [qualification campaign](../research-adaptive-crf.md#qualification-campaign).

The exact Pixel file remains on the maintainer's computer. The locally reported CRF 13 result is 94.962421 at 122,076,827 candidate bytes versus 178,423,106 original bytes. It is an authentic below-target result before rounding. The adaptive product run on that file is a separate physical observation. The [handoff](../prompt-prochain-lot.md) carries the exact pending checks.

## Windows CI time allowance

The first adaptive revision `0cd5ae225799e763e7490e6f24d06cf2fb4afde7` completed the Ubuntu CI suite and both hardware fallback jobs. In the [Windows CI job](https://github.com/Cernunos/Slimdeo/actions/runs/50669754212/job/156351270215), the existing 15-minute cap cancelled the Maven step while the full native suite was still running. All 100 completed test classes reported zero failures or errors before the cap. Sony AV1 workflow, portrait MP4 and AV1 conversion integration took 115.20, 98.60 and 79.75 seconds respectively, compared with 55.45, 41.34 and 44.13 on the [pre-adaptive Windows run](https://github.com/Cernunos/Slimdeo/actions/runs/50609162882/job/156161746409). These hosted job timings establish the need for scheduling headroom. The candidate runs more real full-file verification when exploration is useful.

The Windows integration job now has 25 minutes. The Ubuntu job retains 15 minutes. Both run the same tests and keep their required aggregation gate and original preflight limit. The [next Windows integration run](https://github.com/Cernunos/Slimdeo/actions/runs/50671607002/job/156357078182) passed on `268436c21927cbd388d9f70ccedbf0145ce65d51` with 1,047 tests passed, zero failures or errors, 22 conditional skips, and 14 min 49 s for the native Maven invocation.

## History miss and sampled recovery

The [seven-clip synthetic reserve](../research-adaptive-crf.md#synthetic-reserve-and-history-fallback) exposed a publication loss when the initial historical hint spent four full encodes short of the target. An exhausted historical start now resumes the existing excerpt search once when its refusal is retryable and it has no eligible candidate. The same full-file policy reuses prior measurements, preserves the actual attempt ordinals and enforces the same proof at publication. The 71-test focused run passed with ArchUnit and Java quality limits. The final local native integration run passed 1,049 of 1,071 tests with zero failures or errors and 22 conditional skips. The offline Maven packaging preflight passed. A regression test requires the original, uniqueness of full-file CRF 15 on the overlapping cold path, and strict target compliance. The corrected paired native reserve replay published all seven files without repeating a full-file CRF.
