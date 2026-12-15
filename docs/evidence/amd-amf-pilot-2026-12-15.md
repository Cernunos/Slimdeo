# First physical AMD AMF pilot — 2026-12-15

**Status: partial; stopped by maintainer. Hardware performance not qualified.** The maintainer voluntarily supplied a copy of the anonymized `summary.json` before stopping. Only the aggregate/technical findings below are retained here, not the file or private media. The snapshot reports schema 1, in_progress, one completed pair of three, and source_integrity_verified=false (the terminal global integrity check was not done). Do not reinterpret it as evidence of original alteration; each recorded row reports original_unchanged=true.

| Configuration | Observed |
| --- | --- |
| Engine / kit | Prepared build 49e066f9d95782272d46abacb91cc26e15e4e698, PR #62 head ab3dec0 |
| Platform | Windows 11 AMD64, Ryzen 7 5800X 8-core/16 threads, about 32 GiB RAM, 16 Java active processors |
| Device | RX 7900 XTX, DXGI adapter 0, AMD detected, driver 32.0.32029.2010 confirmed |
| Tools | Java 25.0.5.1, proof FFmpeg/ffprobe 8.1.4, experimental FFmpeg n8.1.4-18-g22b33bc196-20261210 |
| Target | 95 VMAF points, 3 planned alternating pairs |

## Native witness results

| Witness | Actual result | Full VMAF | Notes |
| --- | --- | ---: | --- |
| 720p SDR 4:2:0 | PUBLISHED on AMF | 97.065830 | 666,810 → 166,006 bytes, Q-index 128, 12 measured/chroma frames, min Cb/Cr PSNR 40.850484 / 41.267778 dB |
| 1080p SDR 4:2:0 | REJECTED | Not measured | DIMENSIONS_CHANGED; candidate 317,183 bytes was not published. Excerpt score 95.900868 is not a full proof. Q-index 128. |

Capability status ENCODE_OR_PROOF_FAILED. The two-witness gate correctly prevented AMF for the comparison batch. Actual dimensions were not exported; padding/alignment is a hypothesis, not a proven cause. Reproduce in a later focused synthetic experiment, inspecting encoded bitstream, displayed/coded dimensions and crop metadata without weakening the dimension proof.

## Completed pair 1

Six rows (three synthetic reserves and three user captures): all user captures and professional422 were PROFILE_OUTSIDE_TRIAL. The two otherwise eligible reserves fell back with ENCODE_OR_PROOF_FAILED. No AMF publication in this pair.

| Measure | CPU baseline | Candidate (CPU fallback only) |
| --- | ---: | ---: |
| Published | 6/6 | 6/6 |
| Initial bytes | 2,013,255,909 | 2,013,255,909 |
| Published bytes | 115,140,074 | 115,140,074 |
| Saved bytes | 1,898,115,835 (94.28%) | 1,898,115,835 (94.28%) |
| Full VMAF range | 95.086397–97.638612 | Same |
| End-to-end process time | 1,647.740 s | 2,332.837 s |
| Lost/added/larger publications; reported violations | 0 | 0 |

The fallback candidate was ~41.58% slower in this pair. As both arms ran CPU and the corpus is unsuitable for AMF, this is **not a GPU performance comparison**. Operating conditions and repeated reads differ; no generalized speedup/slowdown conclusion. No result for pairs 2–3 or final post-campaign identity check.

## Observability and decision

Python initially read roughly 1.97 MB/s; subsequent repeated counters were static while Java/FFmpeg workers changed. Latest log pointed to pair-2/candidate/software/cpu.log. New Java/FFmpeg processes appeared, so no confirmed permanent hang. The kit was stopped after saving its report. The campaign was too costly. At least 14 logical hash reads per source are scheduled over a completed normal three-pair run, separate from media work; OS cache can reduce physical I/O. Python reads without product cloud-placeholder policy. The kit lacks user-visible event/heartbeat and early terminal checkpoint. Do not repeat the large corpus.

The product's quality and fallback gates operated correctly in this observed pair. Retain the CPU-first release plan. Fix desktop/kit observability as part of Lot A. AMF 1080p dimension diagnosis, short-probe requalification and a new eligible physical comparison are explicitly deferred after 0.2.0; do not activate AMF automatically. The pilot has enough information to stop this research round without delaying release.
