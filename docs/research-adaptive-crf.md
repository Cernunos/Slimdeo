# Adaptive encoding and offline learning

## Decision

Slimdeo chooses CRF for each source and retains the smallest candidate it has verified. The user supplies the quality target and approves the rendering and audio choices. For a fixed native recipe, the objective is fewer output bytes subject to the [publication policy](domain-model.md#quality-and-publication). Full-file VMAF before rounding, full chroma and media proof, strict byte reduction and source and candidate integrity remain hard constraints. Elapsed time, complete encodes and working space govern the search.

The first implementation adapts to measurements on the current video and uses compatible prior full-file measurements as a starting point. The application stores and reads these measurements locally. Future collective learning may improve the cold start through an optional population prior. Inference, adaptation and proof all remain possible with the network disconnected.

## First implementation

| Situation | Decision |
| --- | --- |
| No compatible history | The existing excerpt search proposes the first full-file CRF. |
| Compatible earlier observations | A deduplicated local history proposes the first full-file CRF directly. Current measurements then determine the continuation. |
| Quality shortfall and a small candidate | Search a lower CRF. A larger measured quality deficit with substantial size margin permits a wider step. |
| Target reached but no byte reduction | Explore a higher CRF within the native range. |
| Eligible candidate | Keep it in the private workspace while useful remaining attempts run. Keep the smaller verified candidate each time. |
| Valid and invalid settings bracket a useful range | Try an untested CRF between the measurements. The bracket is a search heuristic. |
| History-led search stops on retryable evidence without resolving a measured interval | Reseed once from excerpts. Keep every earlier full-file observation in the same recipe's search. |
| Full-file quality and size bounds leave no setting to probe | Finish with the measured conflict. Keep the two bounds even when an intermediate observation misses both criteria. |
| Little useful headroom, native boundary, proof failure or attempt budget exhausted | Stop exploration. Publish only the retained eligible candidate after revalidation. |

The native range is 1–63. The usual path allows up to four distinct full-file encodes. A fifth attempt within a phase requires no admissible candidate and an open interval supported by a quality-passing oversized measurement and a smaller quality-failing measurement. A near double miss after an oversized quality pass can justify a single probe at the next higher CRF within the usual budget. A sampled reseed after history is reserved for unresolved searches, with at most ten distinct full encodes across both phases. A closed interval describes the observed local measurements. The wide move is five CRF units for a deficit of at least 0.5 VMAF point with at least 20% measured savings. The near move is two units, and a best candidate within 0.25 point of target ends refinement. The anonymized trace identifies measured outcomes, further trial choices and the stop reason. These search defaults never modify the publication thresholds. The loop keeps at most one eligible candidate alongside the current temporary candidate. The space forecast reserves room for the retained file in the full-file phase. See the [physical refusal traces](evidence/pixel-search-closure-2026-12-22.md).

The acceptance trace starts at 15 with a small candidate below target, tries 10, keeps it if eligible, then tries 12. A smaller eligible 12 replaces 10. A failed or larger 12 leaves the previous eligible candidate available. The next technically comparable video can begin at the learned CRF. If its integral measurement falls short, the same search resumes. The synthetic and deterministic traces are functional tests. Any measured outcome on the original Pixel clip belongs to its separate exact replay.

For a qualified limited-sRGB Pixel HEVC source at target 95, automatic audio and original rendering, actual whole-file measurements can establish a size boundary before an excerpt restart. A near-target oversized measurement and a smaller measurement two settings away can justify testing the CRF in between. If the standard search ends without an eligible output, a boundary from complete media-valid observations can start another qualified recipe. It uses SVT preset 6 with visual tuning on unrotated landscape input, or libaom on the qualified rotated non-UHD input with left chroma preserved. A verified local hint for the same recipe can seed the search within two CRF units of the byte-based proposal. One follow-up uses the observed size and quality decision. The total limit is ten full-file attempts across recipes, with at most two alternate attempts or one when an observed standard trial took two minutes or longer. See the [production recovery evidence](evidence/pixel-recovery-2026-12-22.md).

## Evidence from existing Slimdeo campaigns

| Campaign | Measured result | Implication |
| --- | --- | --- |
| End-to-end bisection versus descending search | At target 95 the mixed batch took 7.75% longer on Ubuntu and 6.27% longer on Windows with identical outputs and bytes. At 99 it ran about 8% faster. The separate real HEVC portrait at 95 took 24.80 s versus 16.32 s. | Compare end-to-end effects by target and source profile. [End-to-end comparison](https://github.com/Cernunos/Slimdeo/blob/d924bdbaf92bb882f1325f7c392a45e6518a1c8c/docs/qualification-recherche-crf-bout-en-bout.md) |
| Historical direct-start replay on six short Pixel clips | At 95 the estimated replay took 84.64 s versus 150.94 s. It accepted five clips instead of six and saved 14.43 MB versus 21.00 MB. Enforcing chronological advice left only one compatible clip. | A faster start needs an independent fallback and an end-to-end coverage comparison. [Full-grid replay](https://github.com/Cernunos/Slimdeo/blob/d924bdbaf92bb882f1325f7c392a45e6518a1c8c/docs/qualification-recherche-crf.md) |
| Chronological bounded search with advice | At 97 the suggestion was used in six of 18 synthetic runs, covering two distinct sources. It took 26.47 s versus 25.66 s without advice at identical verdicts and bytes. | History has yet to demonstrate a general speed gain. [Chronological comparison](https://github.com/Cernunos/Slimdeo/blob/d924bdbaf92bb882f1325f7c392a45e6518a1c8c/docs/qualification-crf-historique.md) |
| Short tests and full-file reference | Changing three seconds of sampled material on a synthetic input concealed a CRF with an integral VMAF of 96.25. It selected 637,049 bytes instead of 299,242. | Use excerpts and predictions to prioritize work. Rate and quality observations can depart from a monotone curve. [Full-grid replay](https://github.com/Cernunos/Slimdeo/blob/d924bdbaf92bb882f1325f7c392a45e6518a1c8c/docs/qualification-recherche-crf.md) |

The current benchmark harnesses preserve earlier policy variants. This document proposes new paired experiments. Published historical figures do not qualify the new implementation.

### Initial native replay

The frozen `efee244` build and the adaptive code processed the same two locally generated, two-second H.264 clips at VMAF 95 on Debian 13 with JDK 25 and the same qualified FFmpeg binaries. Both ran the existing full conversion and proof. The clips use a 320×180 test pattern at 25 frames per second, with stereo AAC on one clip and lossless input encoding and no audio on the other. The original fingerprints matched after all runs.

| Clip | Descending baseline | Adaptive search |
| --- | --- | --- |
| Audio, 188,950 input bytes | CRF 38 reached 97.571559 with 203,575 candidate bytes. Size refusal. | CRFs 38, 43, 45, 47. Published a 182,869-byte output at 95.312099. |
| Silent, 240,114 input bytes | CRF 38 published a 54,491-byte output at 97.499817. | CRFs 38, 40, 42, 44. Published a 36,277-byte output at 95.653879. |

This is a functional replay with two synthetic clips and fresh local state. The adaptive arm used four full encodes per clip. The baseline used one. The timing samples were taken alongside integration tests, so a controlled timing comparison remains part of the campaign. The deterministic batch test separately validates learning on a new compatible source and a warm-start miss after restart.

### Synthetic reserve and history fallback

The pilot used seven held-out synthetic clips totaling 7,128,646 source bytes at VMAF 95. The dense reference measured CRF 1–63 with the native encoder and full-file verifier and retained the smallest admissible candidate for each clip. The two chronological runs per policy each processed 13 clips, six earlier calibration clips followed by the same seven reserve clips. The cold run processed each reserve clip with a fresh state. Savings and coverage in the table apply to the reserve, and paired batch timings include all 13 clips.

| Arm | Verified reserve outputs | Reserve bytes saved | Median paired full-batch wall time |
| --- | ---: | ---: | ---: |
| Dense native measurement | 7 of 7 | 5,052,202 | — |
| Frozen descending search | 7 of 7 | 4,595,655 | 18.89 s |
| Initial adaptive search with warm history | 6 of 7 | 4,563,803 | 26.98 s |
| Adaptive search with isolated cold starts | 7 of 7 | 4,973,040 | — |
| Adaptive search with warm history and sampled restart | 7 of 7 | 4,850,848 | 35.62 s |

Cold adaptive search saved 377,385 more bytes than the frozen predecessor and came within 79,162 bytes of the best measured dense result. The initial warm arm used a history hint on six reserve clips in each run. Its search exhausted the attempt budget on S13 at CRF 27 and VMAF 94.286105. The cold arm verified S13 at CRF 24 and VMAF 95.356612. The frozen predecessor also published S13. These paired warm runs establish a longer elapsed time and a lost publication for the initial policy on this corpus. The isolated cold runs establish coverage and savings, with a different timing protocol.

The observed miss motivated the single sampled restart. In both corrected warm replays S13 attempted 42, 37, 32 and 27, sampled the clip, then attempted 20, 22, 24 and 26. It published CRF 24 at 95.356612, reducing 1,220,853 bytes to 933,808. Five reserve files still skipped excerpts. No file repeated a full-file CRF, and the original fingerprints matched after all runs. The paired baseline in this second measurement saved the same 4,595,655 bytes and had a median full-batch duration of 18.74 seconds. The corrected warm arm saved 255,193 more bytes on the reserve with a longer full-batch duration. This synthetic experiment shows why the hint needs a fallback. A representative real corpus remains necessary for timing and learning claims.

## Methods to compare

| Method | Proposed use | Cost and evidence to collect |
| --- | --- | --- |
| Deterministic adaptive policy | Start with the implementation above. Measure whether one-step neighbor checks or wider steps improve coverage and net savings over the usual four-attempt path. Measure the additional value and cost of the sampled restart separately. | Count distinct full attempts and the complete row duration, including validation, fingerprints and cleanup. |
| Cohort statistics | Compare a median of compatible per-source winners with a nearest-neighbor estimator. Test the value of resolution, cadence, source codec, pixel format and bitrate per pixel and frame under the same encoder recipe, tool versions and model. | Give each distinct source one vote. Measure hint coverage, misses, end-to-end speed, and changes in published bytes. Record unsuccessful trials to estimate the local boundary. |
| Small tabular predictor | Compare regularized regression and gradient-boosted trees. Predict full-file quality, size ratio and elapsed cost separately with uncertainty. Use the resulting estimates to rank the next unevaluated CRF. | Start with metadata already read, then add inexpensive content features or a measured anchor only when their net contribution is demonstrated. Evaluate model calibration and rare profile behavior. |
| Constrained or multi-fidelity optimization | Compare a cost-aware policy that promotes informative excerpt trials to whole-video trials. Deploy only if it improves the measured objective beyond simpler approaches. | Carry excerpt and integral observations separately. Measure uncertainty and cost of obtaining each observation. [Constrained Bayesian optimization](https://arxiv.org/abs/1403.5607) · [Multi-fidelity bandits](https://proceedings.neurips.cc/paper_files/paper/2016/file/2ba596643cbbbc20318224181fa46b28-Paper.pdf) |
| Alternate qualified recipe for measured conflicts | Preserve the standard path and its eligible result. Compare a fallback only for media-valid rows that finish with an observed quality and size conflict. Use a separate curve and one or two full trials within the remaining budget. | Record recipe and CRF together in proof, trace and local history. Compare verified additional publications, savings, elapsed time and peak native resource use on independent inputs. Use exact packaged tools and check every original fingerprint. [Original-clip pilot](evidence/pixel-search-closure-2026-12-22.md#alternate-recipe-pilot) |

Per-title and per-shot methods demonstrate that rate–quality curves vary with content. Streaming ladders and per-shot adaptation have different latency, decoder and rendering constraints from a single preservation-oriented MKV. Treat their outcomes as motivation for comparing per-source choices. [Netflix per-title](https://netflixtechblog.com/per-title-encode-optimization-7e99442b62a2) · [Dynamic Optimizer](https://netflixtechblog.com/dynamic-optimizer-a-perceptual-video-encoding-optimization-framework-e19f1e3a277f)

Predict-then-correct work measures an actual encode before revising its recommendation. Reported within-one-point accuracy of about 99% and mean 1.55 encodes in one study illustrate a speed opportunity. An error below one point can still miss a strict target. Separate size and quality models with a real encoding anchor are another useful comparison. The published anchor pipeline uses HEVC rather than the AV1 recipes of Slimdeo. Include its equivalent decode and encoding cost in any port. [Cai et al.](https://arxiv.org/abs/2208.10739) · [Yin et al.](https://arxiv.org/html/2411.05295v1)

## Qualification campaign

1. Establish four arms on the same input sequence. Use the frozen descending implementation, adaptive search without learning, adaptive search with only earlier local evidence, and adaptive search with an offline trained prior. Keep the model version, target, recipe, toolchain and hardware matched.
2. Freeze separate calibration, validation and chronological reserve groups. Group adjacent clips from the same capture session, as well as derivatives of the same original, before any split. Cover independent short and long phone and camera video, portrait/landscape, variable cadence, HEVC/H.264, low-light and high-motion footage, already compressed sources, and varied audio. Obtain authorization for material used in the corpus. Synthetic clips check boundaries. Real authorized clips establish utility.
3. Generate an independently held dense grid on a smaller sample, retaining full-file proof and exact bytes for each tested candidate. This establishes the best admissible measured output in that grid. Logs of previous policies lack outcomes for untried CRFs, so use fresh re-encodes and the dense grid for counterfactual evaluation. [Logged decision evaluation](https://proceedings.mlr.press/v37/swaminathan15.html)
4. Alternate arm order and run paired Windows 11 and Ubuntu 24.04 trials at 95, 97 and 99. Report cold and warm starts separately and hold CPU allowance, processing parallelism and destination class fixed. Include native preparation, inspection, sampling, verification, publication, fingerprints and cleanup in elapsed time.
5. Record median and upper-quantile wall time, time to first eligible candidate, full encode count, output coverage, bytes saved over all sources including zero for refusals, changes in retained files, working-space peaks and reason for stop. Report paired uncertainty by capture group and profile. Look for regressions hidden by the overall average.
6. Require the exact publication and preservation gates for every arm. Treat cancellation and crashes as incomplete measurements. Evaluate no-network first launch, cold hint fallback, resumed batches, stale history, a mismatching encoder and both low-storage and large-video journeys before designating a release candidate.

The initial functional campaign covers a retained candidate, a failed refinement, and a later comparable source that needs a different CRF. An end-to-end timing or quality superiority claim needs an independent reserve experiment. The [existing benchmark tools](../tools/crf-search-benchmark/README.md) provide the comparison scaffolding and keep raw media receipts local.

## Optional population data

Keep the local algorithm as the complete product. The first collective improvement can be a small versioned prior trained on a specifically authorized corpus and bundled with the application. Recommendations remain inert data restricted by recipe, codecs, tool and VMAF versions. Any incompatible or absent prior leaves the local search available. A future remote update can use the same local inference and proof path. A service does not need to see an input or receive a request for each video.

| Stage | Candidate design | Acceptance before advancing |
| --- | --- | --- |
| Authorized corpus | Train a shipped default prior and compare it to cold local search. | Show better time, bytes or coverage on later independent captures without proof regression. |
| Manual pilot | Show users a preview of a separate aggregated statistics export. Invite deliberate sharing from a study cohort. | Establish utility and evaluate rare groups and disclosures across the complete data path. |
| Optional uploads | Make participation controllable locally and service availability independent of conversion. Separate ingestion, model training and publication of a versioned verified prior. | Review consent, metadata handling, deletion and retention, distribution requirements, and numerical regressions before any rollout. |
| Differential privacy or federated learning | Evaluate these alternatives if collection scale and the privacy requirements justify their cost. | Define the unit of protection and contribution limits, and quantify loss of utility and the information disclosed by any published aggregate or model. [NIST differential privacy guidelines](https://csrc.nist.gov/pubs/sp/800/226/final) · [FedAvg](https://proceedings.mlr.press/v54/mcmahan17a.html) |

For a pilot, constrain the feature vocabulary to broad video or encoder groups, preset and target, with compact bins for attempted CRF, quality margin, relative gain, measured cost and full-file outcome. Send bounded counts or histograms after enough aggregation. Keep media, paths, names, exact timestamps, exact source sizes, file fingerprints, locations, account IDs and persistent device IDs out of this schema. Keep incomplete runs distinct from measured failures. Existing row-level diagnostics and the local learning journal serve different purposes and stay out of any automatic collection.

Test individualization, correlation and inference on rare combinations. Coarsening and suppressing sparse cohorts reduce exposure. Larger raw record counts alone do not demonstrate anonymity or independent contributors. Separately assess IP addresses and timestamps at the reverse proxy, delivery network and application server. Apply minimal purpose-specific logging and retention. Keep provenance of training inputs and release aggregate telemetry only at a documented granularity. [CNIL on anonymization](https://www.cnil.fr/fr/technologies/lanonymisation-de-donnees-personnelles) · [GDPR](https://eur-lex.europa.eu/eli/reg/2016/679/oj/eng) · [Microsoft Store personal information policy](https://learn.microsoft.com/fr-fr/windows/apps/publish/store-policies#105-informations-personnelles)

More users improve a prior when their observed conditions add relevant coverage and the results generalize to later clips. The pilot measures that claim. The current implementation keeps collection and inference on the computer and uses the existing local-data management.
