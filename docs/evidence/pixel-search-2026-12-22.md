# December 22 Pixel search and proof

## Field reference

The approved Windows report came from revision `29be4c7a78bc3420838546a85938908eda9da1ab` at VMAF 95, automatic audio and original rendering. It records 34 complete, smaller, available outputs out of 44 HEVC sources. The potential savings are 1,300,965,939 bytes. The two H.264 entries in the earlier report are outside this comparison. The cumulative processing time is 8 h 49 min 09.135 s. Verification accounts for 4 h 42 min 54.302 s. No real elapsed time was recorded.

Five refused candidates saved bytes but were below target. Two missed both criteria. Three achieved the target without saving bytes. One 89.433-second 4K row consumed 2 h 22 min 07.603 s, including 1 h 41 min 11.774 s in verification. The report demonstrates where time accumulated. It does not isolate native scoring, decoding, fingerprinting or storage latency.

| Anonymous row | Last December 22 observation | Earlier observed bound | Targeted reference trials |
| --- | --- | --- | --- |
| 15 | CRF 24, 94.012031, 18,733,337 / 24,743,529 bytes | CRF 14, 96.477141, 43,438,222 bytes | CRFs 14–24 |
| 22 | CRF 23, 94.916653, 33,528,613 / 26,499,451 bytes | No usable previous measurement | Check both missed constraints and the bounded explanation |
| 24 | CRF 31, 93.988290, 28,017,773 / 36,166,175 bytes | CRF 26, 95.489716, 42,029,783 bytes | CRFs 26–31 |

The earlier bounds were recovered by matching unique original bytes, codec, dimensions, duration and display rotation across the two reports. These comparisons do not substitute for re-encoding the originals on the candidate build. The field report contains no sequence of attempted CRFs or stop reasons. On row 2 the field application did select CRF 12 by itself. That output was 137,393,931 bytes, down from 178,423,106 bytes. The 1,309-frame score of 95.309397 matched the previous independent manual experiment.

## New checks

The numerical policy tests use the published observations above and controlled intermediate measurements. A candidate can be tested once beyond the normal four full-file observations in a phase only when a measured interval is still open and no eligible candidate exists. The trace distinguishes excerpts, full-file measurements, the next chosen setting and the stop reason. Accepted candidates retain the existing publication proof, before-link checkpoint and byte-integrity checks. Historical reports with no trace remain compatible.

The three exact source files were unavailable. At the maintainer's request, native development checks used public captures. The single 44-file physical replay will provide the actual output and settings sequence for the three reference rows. The [December 22 qualification procedure](../qualification.md#december-22-pixel-replay) compares row identities, true presence of the 34 reference publications, aggregate sizes, eligible proof, traced decisions, cumulative stage times and original fingerprints.

## Public captures at target 95

Development replays used the same batch pipeline and qualified media tools as the paired pilot below. The sources were two [public Pixel 9 portrait captures](https://github.com/Stoneface30/ROBOTAI/tree/e6d0b1b59c2c2c68b73d73d0e9644d01e4365920/Media) with camera tracks and three of Xavier Studer's published Pixel 10 family sample clips ([4K60 Pixel 10 Pro XL](https://www.xavierstuder.com/2025/11/un-penible-test-video-4k-60-i-s-des-meilleurs-smartphones/), [summer Pixel 10 Pro XL](https://www.xavierstuder.com/2026/07/test-video-sony-xperia-1-viii-samsung-galaxy-s26-ultra-google-pixel-10-pro-xl-apple-iphone-17-pro-max/), [autumn 4K Pixel 10 Pro](https://www.xavierstuder.com/2025/10/test-video-extreme-liphone-17-pro-max-brille-dans-la-penombre/)). The three local derivatives rebuilt framing or timing to exercise qualified HEVC profiles. The table identifies the successful derived and direct public inputs. No source or encoded copy is stored in this repository.

| Accepted public input | Selected CRF | VMAF | Verified frames | Bytes saved |
| --- | ---: | ---: | ---: | ---: |
| 4K60 landscape HEVC, derived from the Pixel 10 Pro XL capture | 35 | 95.016235 | 179 / 179 | 17,766,244 |
| 1080p30 landscape HEVC, derived from the Pixel 10 Pro capture | 20 | 95.163539 | 150 / 150 | 58,344 |
| 1080p portrait HEVC, public Pixel 9 camera file with timed tracks | 44 | 95.196282 | 777 / 777 | 57,771,740 |

The 4K60 trace progressed 32 → 34 → 36 → 35. CRF 36 was smaller and missed the target at 94.320326. CRF 35 passed and was the smallest eligible candidate measured. The portrait trace refined through 38 → 40 → 42 → 44. Each of the three publications passed independent full-proof and trace checks. Original fingerprints agreed before and after each batch.

The other Pixel 9 portrait file was refused after a failed timeline check. The unmodified 4K60 Pixel 10 Pro XL sample was refused in source verification for frame timing. The derived 1080p HEVC file with synthetic rotation was refused by the existing rotated-MP4 profile gate. These checks cover different inputs from the three December originals. They cannot establish 34 of 44 publications on the physical batch.

## Automated qualification

The focused suite passed 268 tests. Full local Maven verification with both native integration flags ran 1,060 tests without failures and skipped 22 conditional cases. The offline Maven packaging preflight and its 18 Python tests passed.

## Paired native pilot

The [batch driver](../../tools/crf-search-benchmark/README.md#end-to-end-conversion) ran the merged base and candidate with the same pinned FFmpeg and ffprobe build `n8.1.4-18-g22b33bc196-20261210`, JDK 25.0.5.1 and two reported processors. Input fixtures were generated by the repository's mixed and reference benchmark generators. Each arm used fresh local state and a fresh destination. The two VMAF 95 comparisons alternated order. Both arms rechecked every original after their durable batch. Candidate reports carried a trace on every terminal conversion row.

| Corpus and target | Published base → candidate | Saved bytes in both arms | Full-file attempts base → candidate | Median elapsed base → candidate |
| --- | ---: | ---: | ---: | ---: |
| Six mixed clips, 95, two repeats | 5 → 5 | 3,367,788 | 28 → 25 | 21.54 → 20.78 s |
| Thirteen reference clips, 95, two repeats | 13 → 13 | 6,784,822 | 54 → 54 | 40.94 → 39.38 s |
| Six mixed clips, 97, one run | 5 → 5 | 2,900,355 | 23 → 21 | 18.15 → 18.29 s |
| Six mixed clips, 99, one run | 3 → 3 | 1,984,675 | 16 → 11 | 18.04 → 16.51 s |

The same reference sources published in the paired synthetic runs. The measured savings did not decrease. The lower full-encode count on the mixed tests does not establish a general speed improvement or the proposed 20% reduction on the physical Pixel batch.
