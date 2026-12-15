# Lot A — shared outcome projection (2026-12-15)

**Scope:** seventh sequential increment, A4 implementation. Exact base main `82e0a9278516f43278b5c400c10d76a53cbcf92a` (PR #69 merged; all five PR workflows passed). Code/tests commit `029d8c600fa203f96418e45099b9c86029e61f6e`, tree `c2b8d11592fd3d12027e07f519ae88deaf97ac89` identical locally and remotely. Canonical contracts: [domain model](../domain-model.md) and [architecture](../architecture.md#batch-outcome-projection).

## Implementation and verification

- The application computes overall and profile summaries with shared storage, outcome and quality accumulators. The JavaFX-only `BatchReport` aggregator is removed. Results and archived results use the snapshot outcome; anonymous export uses the same projection and preserves existing schema-1 row fields and state counts. No production decision, native encoder, durable batch format or original/destination safety changes.
- Extended characterization and regression scenarios: weighted byte totals beyond a signed long, orientation/unknown geometry, empty and partial batches, refusal, blocked and unavailable rows, known retained sizes, mixed targets, exact 96.999999 vs 97 comparison, missing or invalid measures, mismatched recorded targets, historical versus available evidence, chroma and weak-passage coverage, descending raw savings, and active/archive/export parity before and after a replaced output. Original bytes and anonymous export privacy checked.
- The targeted run passed 66 Java tests, including architecture and the unchanged Java quality limits. Python qualification tooling: 27 CRF and 15 AMF tests passed.
- Local full Java qualified FFmpeg media+AV1 verify: 942 registered, 924 executed successfully, 18 skipped, zero failures/errors; BUILD SUCCESS in 3 min 27 s. Both integration flags enabled on Java 25 with qualified local tools. Skips are environment-specific (Windows, dedicated disk roots and the Linux sleep-inhibitor assumption).
- Rounded reference Pixel sanity check: (361.28 − 94.44) / 361.28 = 73.8596% (73.86% at display precision). The historic rounded group values need not sum exactly; implementation uses raw bytes and no hardcoded reference data. This does not requalify the original Pixel lot.

## Real synthetic CPU comparison

The existing small synthetic H.264 fixture, target 95 and two processing threads, executed by the real benchmark driver in both arms. The campaign completed.

| Arm | Original bytes | Published bytes | Potential saved bytes | Full-video VMAF | Minimum chroma PSNR |
| --- | ---: | ---: | ---: | ---: | ---: |
| Baseline | 584568 | 206341 | 378227 | 96.249757 | 37.064191 dB |
| Adaptive | 584568 | 206341 | 378227 | 96.249757 | 37.064191 dB |

Both yielded 64.70% potential gain, one matched output, one recorded score meeting target, chroma floor met, weak-passage evidence recorded (percentile 5 = 94.16, weakest window = 95.85253784 points), and unknown complete proof receipt. The original SHA-256 remained unchanged. Independent parsing of each JSON report confirmed exact integer savings and weighted ratio, profile/overall parity, row-level score/size agreement and cumulative duration equal to the sum of recorded stage costs. Wall duration is absent. Neither report contained the source name or local path. Existing Python schema consumers successfully completed both arms.

Reproduction: `python3 tools/crf-search-benchmark/compare_batches.py <new-campaign-directory> --corpus <private-manifest.tsv> --repeats 1 --targets 95 --processors 2 --media <qualified-ffmpeg-bin> --classes target/classes --keep-work`. See [qualification](../qualification.md) for native Java verify. This is functional non-regression evidence, not a performance gain or broad physical qualification.

## Limits and handoff

The existing UI presentation is retained; A5 will consume the application outcome for the new graphical summary, with screenshots, localized accessible labels, keyboard/focus and minimum-size evidence. Historical target compliance is not comprehensive proof; the current stored batch schema lacks versioned complete receipts and batch wall duration. The projection deliberately does not invent these; compact proof receipts remain in Lot B. Export revalidates each published output once per capture, which can incur I/O; no extra read is needed to render an existing snapshot. Large-output export overhead and UI responsiveness still require qualification. Retained-byte totals are plan-row sums, not a deduplicated physical inventory: blocked duplicate-source references can contribute their approved size. A5 must not present them as unique storage; exercise duplicate aliases in the chart acceptance.

No physical Windows 11/OneDrive, graphical target-system test, long mixed batch, exact new installer or GPU performance qualification locally. A1–A3 implementation/acceptance gaps from the [previous increment](lot-a-preparation-observations-2026-12-15.md) remain release gates. Previously qualified artifacts are unchanged. Review remote PR workflows and current main status before accepting this increment; no automatic merge/release.
