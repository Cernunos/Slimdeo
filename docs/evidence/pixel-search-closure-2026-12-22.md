# December 22 Pixel refusal follow-up

## Physical evidence

The Windows test of PR #88 revision `3dedadb71d3f94b2d5e870c8088ddd9dc1280ac3` provided complete attempt traces for three still-refused videos. The maintainer supplied these three originals for local study. The references below use the original report's anonymous row numbers. Media bytes, fingerprint values, filenames and output files stay outside Git.

| Reference row | Input | Recorded decisive full-file attempts | Detail after stopping |
| --- | --- | --- | --- |
| 15 | HEVC 4K60, 178 frames, 24,743,529 bytes | CRF 19, 95.239720, 28,007,496 bytes. CRF 20, 94.949999, 25,535,395 bytes. CRF 21, 94.738727, 23,543,186 bytes. | Reopened excerpts after measuring both sides, spent 2 min 08.345 s, then showed CRF 24 at 94.012031. The whole row took 5 min 57.904 s. |
| 22 | HEVC portrait 1080p, 756 frames, 26,499,451 bytes | CRF 20, 95.531332, 40,443,727 bytes. CRF 25, 94.207062, 27,714,983 bytes. | Stopped on the second oversized observation with no separate measured size-passing bound. The row took 2 min 02.263 s. |
| 24 | HEVC 1080p, 1,032 frames, 36,166,175 bytes | CRF 27, 95.209579, 38,755,937 bytes. CRF 28, 94.912982, 35,578,267 bytes. | Reopened excerpts for 35.973 s after measuring adjacent bounds. Two further full-file attempts took 87.819 s and the result showed CRF 31 at 93.988290. |

The first clip lasts 2.967 seconds. Its 3-second excerpt can cover the whole clip. The physical run repeated the score at CRF 20 and then measured two more whole-file candidates at CRFs 14 and 24. The exact trace demonstrates costly repeated work. These are individual Windows run observations.

## Correction and acceptance

One full-file search now carries prior verified observations across a justified excerpt reseed. It stops directly when the measured bounds leave no untested CRF in their local interval. After an oversized quality-passing measurement and a near double miss, one additional neighbor can measure the size boundary within the normal attempt budget. The main refusal keeps one consistent attempt's evidence. Its details can summarize the strongest whole-file observations on either side of the thresholds. Incomplete media checks and chroma or integrity failures retain priority. The search applies the same publication policy and must still prove every frame, strict size reduction, media checks and source integrity.

The release gate remains the [44-file paired replay](../qualification.md#december-22-pixel-replay). A successful alternate recipe in a private grid alone is exploratory evidence. Admission of another recipe requires a distinct identity and proof provenance, a bounded retry for observed failures, preservation of earlier eligible outputs and an independent reserve comparison of publications, total savings and elapsed time. The 44-file field replay independently validates the exact Windows candidate when there is enough evidence to warrant another full run.

## Native search regression pilot

On the same fixtures, the production path preserved the membership of all published rows from PR #88 and verified the source fingerprints. The experiment ran alongside the exact-media grid, so it compares attempts and bytes without using elapsed time as a performance claim.

| Fixture corpus and target | Publications in both arms | Full-file attempts, prior → corrected | Saved bytes, prior → corrected |
| --- | ---: | ---: | ---: |
| Mixed, 95 | 5 / 6 | 25 → 22 | 3,367,788 → 3,367,788 |
| Reference, 95 | 13 / 13 | 54 → 53 | 6,784,822 → 6,845,449 |
| Mixed, 97 | 5 / 6 | 21 → 19 | 2,900,355 → 2,900,355 |
| Mixed, 99 | 3 / 6 | 11 → 11 | 1,984,675 → 1,984,675 |

## Exact original replay with the Linux package's media tools

Use the media bundle from the verified PR #88 Debian package, FFmpeg 8.1.4 with SVT-AV1 3.1.2 and VMAF 3.0.0. The grid used the production encoder, verifier, `AUTO` audio, original rendering, the exact 95 target and whole-file proof. The public CI media build uses a different SVT-AV1 revision. Its results cannot be substituted for observations with the released bundle.

| Reference row | Standard CRF | VMAF | Candidate bytes | Full-file proof coverage | Eligibility |
| --- | ---: | ---: | ---: | ---: | --- |
| 15 | 19 | 95.239720 | 28,007,486 | 178 / 178 | No size gain |
| 15 | 20 | 94.949999 | 25,535,385 | 178 / 178 | Below target and no size gain |
| 15 | 21 | 94.738727 | 23,543,176 | 178 / 178 | Below target |
| 15 | 22 | 94.513113 | 21,978,641 | 178 / 178 | Below target |
| 22 | 20 | 95.531332 | 40,443,575 | 756 / 756 | No size gain |
| 22 | 23 | 94.916653 | 33,528,461 | 756 / 756 | Below target and no size gain |
| 22 | 25 | 94.207062 | 27,714,831 | 756 / 756 | Below target and no size gain |
| 22 | 26 | 93.806405 | 24,930,775 | 756 / 756 | Below target |
| 22 | 27 | 93.440530 | 22,777,828 | 756 / 756 | Below target |
| 24 | 27 | 95.209579 | 38,755,771 | 1,032 / 1,032 | No size gain |
| 24 | 28 | 94.912982 | 35,578,101 | 1,032 / 1,032 | Below target |
| 24 | 29 | 94.649402 | 33,072,136 | 1,032 / 1,032 | Below target |

The Linux grids and corrected use-case replays reproduced the scores at the common Windows CRFs. Small muxed byte-length differences did not change the decisions. All listed media checks passed. The original fingerprints matched after the sweeps.

In the production conversion use case, row 22 used the unchanged four excerpt trials. It then measured full CRFs 20 → 25 → 26. The row finished with `MEASURED_BRACKET_EXHAUSTED` and representative evidence from the smaller CRF 26 attempt. The original fingerprint matched. The output path and publication receipt remained absent. These native experiments overlapped with other tests. Use the actual attempt counts and results for comparison, and record wall time with an isolated run before inferring a target-machine speed improvement.

Row 24 reproduced the exact historical starting point at CRF 32. The corrected production use case took 32 → 27 → 29 → 28, with zero excerpts and no second phase. The final evidence points to CRF 28 and `MEASURED_BRACKET_EXHAUSTED`. The original fingerprint matched. No output or publication receipt was produced.

Row 15 reproduced the historical start at CRF 28. The corrected use case measured 28 → 23 → 21 → 19 → 20 and stopped, with zero excerpts and no second phase. It reported the smaller CRF 21 candidate at 94.738727. Both its original fingerprint and the no-output decision were checked. Its physical trace had seven whole-file tests and five excerpt encodes. Row 24's physical trace had six whole-file tests and three excerpt encodes. These observed counts show the reduction without treating concurrent and physical durations as a paired speed benchmark.

## Alternate recipe pilot

These are private grid trials. The FFmpeg media verifier, timing and auxiliary tracks were preserved. The alternate settings were injected only in the laboratory, without creating an approved publication receipt or changing the installed recipe.

For a reproducible SVT pilot, give the standard branch of `FfmpegSvtRecipe` an experimental preset 6 and `lp=2:tune=0` in a scratch class overlay (`tune=1` is the PSNR comparison). Use the exact packaged media directory and the [full-file grid mode](../../tools/crf-search-benchmark/README.md#full-grid-replay). The libaom comparison instead replaced the 4:2:0 encoding command with `libaom-av1`, CRF mode, four threads and `row-mt=1`, keeping the same pixel preparation and verifier. Raw private outputs and source files were never attached to the repository.

| Row | Recipe | CRF | VMAF | Candidate bytes | Decision at 95 |
| --- | --- | ---: | ---: | ---: | --- |
| 15 | SVT preset 6, VQ, `lp=2` | 24 | 95.554625 | 24,790,268 | No size gain |
| 15 | SVT preset 6, VQ, `lp=2` | 23 | 95.808183 | 26,939,411 | No size gain |
| 15 | SVT preset 6, VQ, `lp=2` | 25 | 95.165392 | 22,059,847 | Eligible, 2,683,682 bytes saved |
| 22 | SVT preset 6, PSNR, `lp=2` | 24 | 95.246154 | 32,925,841 | No size gain |
| 22 | SVT preset 6, PSNR, `lp=2` | 26 | 94.470038 | 26,206,973 | Below target |
| 22 | SVT preset 6, VQ, `lp=2` | 27 | 94.565817 | 26,613,880 | Below target and no size gain |
| 22 | SVT preset 6, VQ, `lp=2` | 28 | 94.181161 | 24,214,231 | Below target |
| 22 | SVT preset 6, SSIM, `lp=2` | 26 | 94.249833 | 24,981,161 | Below target |
| 22 | SVT preset 6, SSIM, `lp=2` | 27 | 93.840597 | 22,433,444 | Below target |
| 22 | libaom, `cpu-used=5`, 4 threads | 27 | — | 16,356,462 | Color check failed before VMAF |
| 24 | SVT preset 6, VQ, `lp=2` | 28 | 95.731096 | 39,848,753 | No size gain |
| 24 | SVT preset 6, VQ, `lp=2` | 30 | 95.200266 | 34,013,227 | Eligible, 2,152,948 bytes saved |
| 24 | SVT preset 6, VQ, `lp=2` | 32 | 94.392626 | 27,543,950 | Below target |

Rows 15 and 24 passed all media checks and full coverage at their eligible settings, 178/178 and 1,032/1,032 respectively. A concurrent UHD preset-6 probe had previously been killed by the execution host. The subsequent two-point run completed. Resource behavior and exact Windows packaging must be qualified before admitting the preset as a production fallback for these profiles.

Second independent runs reproduced both successful points exactly. Row 15 at CRF 25 reached 95.165392 and 22,059,847 bytes. Row 24 at CRF 30 reached 95.200266 and 34,013,227 bytes. All checks passed and the original fingerprints matched after both trials.

No variant in the table for row 22 met both thresholds with complete media proof. The first libaom experiment produced a smaller file but failed the color check before scoring. A short packet and stream probe isolated the cause. The direct Matroska output kept the source's declared left chroma position. With the production-style intermediate MP4, the downstream Matroska stream reported it as unspecified. The complete proof still has to pass when testing preservation of that signal through the mux. The result supports keeping the hard quality and media gates while testing another recipe only when the measured conflict and resource budget warrant it.

Both eligible sources are landscape, limited-range sRGB HEVC. Their observed standard size-passing CRFs are 21 and 28. The successful preset-6 CRFs are 25 and 30. The differences do not support applying one universal CRF offset. Use an independently verified seed and at most one follow-up when qualifying a fallback. The known portrait case must remain an honest refusal until a media-valid result satisfies both limits.

A bounded selector was replayed against the measured settings as a calibration experiment. The initial setting was two CRF units above the standard rate boundary. When that trial reached quality but exceeded the byte limit, the standard local log-size slope estimated one higher setting, with a two-unit step cap and 2% aiming margin for the proposal only. The replay chose 23 → 25 on row 15 and 30 on row 24. Both successful settings came from actual native measurements. These two examples calibrated the selector. Independent sources must validate it before use in the application.

## Automated gate

Local verification with both native integration flags ran 1,070 tests without failure and skipped 22 conditional cases. The offline Maven packaging preflight passed. A final focused run passed 203 tests, including the exact row-24 sequence. The grid driver was exercised in default mode and in targeted full-only mode with no final trial MKV left behind.

The first hosted benchmark triggered by the grid driver found that both experimental excerpt-search overlays predated the trace changes. Their source patches were rebased, preserving actual measured probes and cancellation behavior. The preparation tool now keeps generated sources independent of an enclosing Git worktree. A real-patch application test covers both variants. Local evidence includes 29 Python tests, compiled policy tests, six paired native baseline/adaptive runs across targets 95, 97 and 99, and a guarded history smoke at 97. None required private media.
