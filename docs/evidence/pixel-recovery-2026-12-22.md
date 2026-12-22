# December 22 Pixel recovery in production

## Field evidence

The ten-file follow-up selected previously refused rows for a focused experiment. The Windows test of PR #88 revision `acc89e1864894751cee36c5d9621d6b6dfbeb00d` again reported 0 / 10 publications. The screenshot records 1 h 39 min 49.709 s of cumulative video processing. In the anonymous analysis of the local attempts log, the comparable previous and current runs contain 44 and 35 full-file trials, plus 42 and 34 excerpt trials. These are counts of recorded attempts. The separate 44-file reference still has 34 published proofs.

The largest refusal took 1 h 05 min 00.922 s. Its CRF 21 trial reached 94.964789 with 736,697,356 bytes, and CRF 23 reached 94.425773 with 660,869,687 bytes against the original's 729,290,754 bytes. Windows next searched excerpts for 6 min 19.283 s and verified a distant CRF 14 for another 14 min 19.970 s. That output was 1,209,505,115 bytes. The deterministic regression feeds the actual CRF 28, 23 and 21 observations to the new planner. It chooses the unmeasured CRF 22 next and suppresses the excerpt restart when that probe closes the local interval. The test uses a simulated CRF 22 result because that original is unavailable.

## Automatic recovery

The [earlier measurements](pixel-search-closure-2026-12-22.md#alternate-recipe-pilot) established that another recipe could change the size at the same measured quality. A full-file example on each side of the original's size can now start a second recipe for qualified limited-sRGB HEVC at VMAF 95 with automatic audio and original rendering. The attempt, verifier, temporary workspace, publication receipt and source checks use the same path as the standard recipe. Existing eligible outputs take priority.

The landscape route uses SVT preset 6 with visual tuning and two logical processors. The qualified non-UHD rotated footage uses libaom at `cpu-used=6` and restores the inspected left chroma position during the presentation remux. It reuses AAC packet and auxiliary track preservation. The planner uses actual byte measurements for its first CRF and one bounded adjustment. A nearby approved result for that exact recipe and a comparable source can change the initial CRF offline. See [policy parameters](../research-adaptive-crf.md) and [publication invariants](../domain-model.md).

Each full-file attempt records the allowed recipe identity alongside its CRF, quality and size result, timing and further decision. This distinguishes two encodes at the same CRF with different recipes. The result and the anonymous export keep the same winning recipe, and the previous saved trace format remains readable. No media bytes, paths, original names or fingerprints are included in this report.

## Whole-file application replay

The normal conversion use case processed the three available originals at 95 with automatic audio and original rendering. These runs used the media tools from the previous verified Linux DEB, FFmpeg 8.1.4 with SVT-AV1 3.1.2, libaom 3.15.3 and VMAF 3.0.0. The application chose and ran the alternate encoder itself. Historical starting CRFs were supplied only to reproduce the recorded starts for rows 15 and 24. The three outputs were published with receipts, and independent fingerprint checks before and after each conversion matched.

| Reference row | Standard full-file sequence | Alternate sequence | Whole-file VMAF | Frames | Output bytes | Saved bytes |
| --- | --- | --- | ---: | ---: | ---: | ---: |
| 15 | 28 → 23 → 21 → 19 → 20 | SVT VQ 23 → 25 | 95.165392 | 178 / 178 | 22,059,847 | 2,683,682 |
| 22 | 20 → 25 → 26 | libaom 23 | 95.098340 | 756 / 756 | 25,720,305 | 779,146 |
| 24 | 32 → 27 → 29 → 28 | SVT VQ 30 | 95.200266 | 1,032 / 1,032 | 34,013,227 | 2,152,948 |

The alternate on row 15 first met quality at 26,939,411 bytes, then used the local size slope to select the smaller verified candidate. The original AAC clock, display, chroma and timed metadata checks passed where applicable. These encodes overlapped with other work. Elapsed time in the replay is a workload observation without a paired Windows performance baseline.

## Independent reserve

The candidate was compared to the prior PR #88 code on the same fixtures, with the qualified CI toolchain. All previously published rows kept their exact output size and full-file VMAF. Every source fingerprint matched.

| Corpus and target | Publications in both arms | Full-file attempts in both arms | Saved bytes in both arms |
| --- | ---: | ---: | ---: |
| Mixed, 95 | 5 / 6 | 22 | 3,367,788 |
| Reference, 95 | 13 / 13 | 53 | 6,845,449 |
| Mixed, 97 | 5 / 6 | 19 | 2,900,355 |
| Mixed, 99 | 3 / 6 | 11 | 1,984,675 |

The published synthetic limited-sRGB fixture also exercises the alternate native mux. An independent native check selected libaom, measured 97.894707 over all 30 frames, and passed the color, timeline, readability, dimensions, tracks and camera archive checks.

## Hardware benchmark compatibility

The first hosted run on revision `d35686384a5df588ff2f2d0b07d610d0e92658f8` stopped at the AMF routing contract on both platforms. The experimental patch matched the former private visibility of the FFmpeg execution helper. The patch now matches the shared helper and preserves the same interception points. The existing CRLF patch test, all 15 hardware-tool tests, the compiled AMF routing contract, and the offline Maven preflight passed on the updated patch. The application source and packaged media inputs match the revision used for the native verification.

Running the AMF experiment inside a Git checkout also exposed a silent skip by Git patch discovery. The benchmark now anchors its patch to the generated source directory and checks that the encoder was actually modified. The regression combines CRLF inputs with a nested repository. The native nested replay exercised a failed D3D11 session followed by a verified CPU publication.

## Field gate

Confirm the three short replays on the identified Windows installer, then evaluate the same 44 HEVC sources with the [paired replay procedure](../qualification.md#december-22-pixel-replay). The gate requires every one of the 34 reference publications and at least 1,300,965,939 bytes saved with complete proof and preserved originals. The other seven refused originals, the exact 44-file Windows result and the paired duration remain field evidence to collect.
