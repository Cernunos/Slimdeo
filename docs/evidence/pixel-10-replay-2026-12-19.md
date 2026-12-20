# Pixel 10 Pro XL replay, December 19, 2026

The reference is the maintainer's Windows batch export from `febc2ed7b11b964fd11cd56692679a8d4adff07a`, the head of [PR #87](https://github.com/Cernunos/Slimdeo/pull/87). The recipe used target 95, automatic audio and original rendering. The historical report records 46 rows, 20 verified publications, 25 refusals and one processing error. The maintainer reported 47 source files. The difference in counts remains unresolved.

The three supplied originals matched the reported byte lengths and media profiles. Replays ran on Debian 13 using the verified Ubuntu installer JAR and shipped FFmpeg 8.1.4 binaries for the baseline, and a locally built JAR with the same media binaries for corrections. Physical qualification on Windows 11 and Ubuntu 24.04 remains open. Original digests were recorded privately and rechecked. The maintainer attached row 21 after its share opened in preview mode without download access.

| Report row | Baseline evidence | Corrective proof |
| --- | --- | --- |
| 1 | The 177,186,582-byte MP4 has 1,298 images. The baseline CRF 26 AV1 intermediate preserves all source PTS. The 31,951,989-byte MKV is refused with `TIMELINE_CHANGED` at the last frame, before VMAF. | The final visible, unlaced `SimpleBlock` starts at 21,799 ms. Its track's `DefaultDuration` is 16.807550 ms. FFprobe reports 16 ms. The raw block ends 0.392450 ms before the source end, within the existing 1 ms tolerance. |
| 16 | The 25,533,385-byte MP4 reproduced `UNSUPPORTED_SOURCE_METT_SAMPLE_TIMELINE` on the exact packaged baseline. | The 180 metadata intervals exactly match video frames 2 through 181. The two rate-1 edits define a 167-tick lead and a 29,944-tick media segment on the 10 kHz movie clock. Edited and unedited FFprobe reports preserve every metadata sample's order, location, length, duration and payload. The admission-only replay encoded a smaller candidate, then refused `TIMELINE_CHANGED`. The exact 181-frame clock also reproduced terminal FFprobe rounding on a compact synthetic fixture. |
| 21 | The 22,631,050-byte original reproduces `UNSUPPORTED_SOURCE_ADDITIONAL_TRACK` before encoding. The source has limited-sRGB single-`mett` HEVC and stereo AAC LC at 24 kHz. | The corrected synthetic clip publishes at 96.053491 VMAF over all 30 frames, with 47,837 to 26,809 bytes and unchanged AAC and source. A 25 ms audio displacement is rejected. An independent remux of the real original passes the production AAC packet-clock proof. |

The local correction recognizes the proven leading `mett` edit and admits the limited-sRGB single-`mett` stereo AAC LC 24 kHz profile using the established packet and decoded-audio proof. When the reported terminal interval fails its timing check, the verifier uses a Matroska default duration only if the decoded frame's actual block proves it. A comparison fixture with an explicit 16 ms block has the same FFprobe presentation report and remains refused. Full-file quality, strict byte reduction and original preservation remain release requirements. See the [media and publication contract](../domain-model.md#media-contract) and the [RC2 release gate](../release-0.2.0.md#lot-c--release-candidate-and-release-gates-p0).

## Combined corrective build

Using `65ff95ee7843758ee570d1db4beeb286b2497363` and the installer media binaries, whole-file verification qualified all three originals for target 95. The retained row 1 and row 16 candidates came from CRF 26 encodes. The normal row 21 conversion selected CRF 32 and published into a private destination. Each used automatic audio and original rendering. All media checks passed, including frame timing, color, dimensions, tracks, readability and camera archive. Each original digest was unchanged.

| Report row | VMAF | Frames | Original bytes | Candidate bytes | Reduction | Minimum Cb / Cr PSNR |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| 1 | 95.100368 | 1,298 of 1,298 | 177,186,582 | 31,951,989 | 81.97% | 50.192382 / 50.274550 dB |
| 16 | 96.618329 | 181 of 181 | 25,533,385 | 22,550,752 | 11.68% | 47.091897 / 46.760870 dB |
| 21 | 97.387269 | 645 of 645 | 22,631,050 | 16,235,871 | 28.26% | Recorded in the full-file receipt |

The row 1 candidate bytes were unchanged between the failed and successful verification. Independent inspection matched all 1,022 AAC packets in order. The row 16 result retained all 140 AAC packets, the 10 ms audio offset, the original `moov`, and both timed metadata reports. Row 21 retained all 465 stereo AAC LC packets at 24 kHz, with identical decoded PCM samples. All outputs stayed in the private workspace.

The offline packaging preflight completed. The offline Maven `verify` run with native media and AV1 integration enabled passed 1,032 of 1,054 declared tests with 22 conditional skips, including platform, graphical desktop and disk-fixture tests. Architecture and Java metric checks passed. The Python Maven-preparation and packaging suites passed 30 tests with three conditional skips. A separate run enforcing the Linux power peer could not start the private D-Bus socket in this workspace. The headless test still passed. Exact installer builds and physical qualification on the final candidate remain open.
