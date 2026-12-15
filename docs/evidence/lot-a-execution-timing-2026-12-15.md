# Lot A — execution timing and liveness (2026-12-15)

**Scope:** third sequential increment, partial A1/A2, not release qualification. Base `af81a06cdf7784e6905087f42016e19361d81cd9` (PR #65 merged; five successful GitHub workflows). Tested code/tests/tools commit `078beccd8d1a1d3c53ffbc889bb89547c586914f`; tree `fa6dd83ff8013a833dd253a67cc8e7b22c31bcd6` verified identical locally and on GitHub. See [architecture](../architecture.md#execution-observations-timing-and-liveness) for the canonical contract.

## Implementation and tests

- Common, constant-space `ExecutionMonitor` projection of existing typed updates, with serialized deliveries, monotonic clocks, conservative per-operation ETA, optional heartbeat and explicit observation state. No new dependency, native analysis, encoding strategy, proof or persistence contract. Reuses the bounded JavaFX mailbox and existing pulse; the qualification driver uses a bounded scheduled tick and anonymous fixed-schema extension.
- Initial 15 targeted Java cases passed; 156 targeted cases passed with the GUI labels and mailbox/architecture checks. Final suite includes the additional unknown-denominator read activity regression. Deterministic clock exercises timing, stale rates, changed attempts/stages/rows/read passes, no recent change, repeated measurements, terminal cancellation and closing. The 12 supported locales display timing and unknown ETA correctly in formatting tests. No architecture/complexity rules relaxed.
- Python: 20 batch/search, 14 AMF qualification, one Windows packaging-resource test, all passed. Compiled all three experimental overlays against the changed classes and ran the AMF command contract. No physical GPU execution claimed.
- Linux qualified verify: JDK Temurin 25.0.5.1+2, Maven 3.10.3 matching the wrapper (offline), FFmpeg/ffprobe n8.1.4-18-g22b33bc196-20261210. `mvn --offline --batch-mode --no-transfer-progress -Dmedia.integration=true -Dav1.integration=true -Dslimdeo.media.dir=<qualified-bin> verify`: **929 cases, 911 executed, 18 skipped, 0 failures or errors, BUILD SUCCESS, 3m24s.** Skips: 13 Windows-only tests, four tests requiring separate test volumes, one Linux session-bus/GIO peer unavailable due to sandbox socket restrictions.

## Synthetic two-row real pipeline observation

Driver target 95 with only base CPU classes. First synthetic H.264 SDR clip generated with qualified FFmpeg using `-f lavfi -i testsrc2=size=1280x720:rate=25 -t 10 -c:v libx264 -preset ultrafast -threads:v 2 -crf 12 -pix_fmt yuv420p -an`. Second clip reused from the first fingerprint increment (640×360, 25 fps, 3 s, silent). Initial run was too short to produce a heartbeat (both published in ~6.3 s including all stages of both rows). Repeated with the same qualified binaries and source clips, pinning the process tree to one available logical core via `taskset -c 8 java -XX:ActiveProcessorCount=1 ...` to exercise slower activity. This is a controlled liveness smoke, not a performance benchmark.

| Synthetic source | Original bytes | Published bytes | Integral VMAF | Original hash unchanged |
| --- | ---: | ---: | ---: | --- |
| 720p H.264 | 13669933 | 2504143 | 96.248696 | yes |
| 360p H.264 | 584568 | 206341 | 96.249757 | yes |

Both PUBLISHED. All 41 progress records matched the anonymous mirror schema. The excerpt analysis emitted a heartbeat at batch 3505 ms, stage 2872 ms, 2147 ms since last change, with `UNMEASURED`, unknown fraction and ETA. In full verification, at 68.0% and 91.6%, operation estimates were 2 s and 1 s respectively; these are estimates, not evidence that the whole row has that time remaining. All timed records were ordered by batch elapsed, stage <= row <= batch; both rows began with row elapsed 0 and ended with ENDED, no later heartbeat. The final row completion was at batch 16486 ms. Exact size/quality and original identity results matched the initial unconstrained run. This does not qualify performance across media profiles.

## Small projection overhead smoke

A standalone Java 25 harness preconstructed 100,000 advancing frame-fraction updates, warmed direct and monitored volatile-sink delivery five times, then ran five paired loops with the same inputs. Direct times 1.409 / 1.773 / 1.467 / 1.672 / 1.685 ms; monitor times 28.525 / 9.953 / 7.451 / 8.950 / 36.469 ms. Incremental cost 0.271 / 0.082 / 0.060 / 0.073 / 0.348 microseconds per event (median 0.082). Concurrent integration tests and allocation/GC noise limit this single-process micro-smoke. This is not an end-to-end performance claim, physical CPU/Disk benchmark or rendered UI responsiveness measurement. No extra media reads.

## Remaining work and limits

A1–A3 remain open. No live row timing before its first update or during the driver's initial/final corpus hash passes, no proven disk/network/cloud wait or fallback reason, no early durable anonymous checkpoints or safe-resumption proof in this increment. A heartbeat indicates the monitor can present the last observation, not that blocked native or OS work is healthy. Rendered JavaFX layout, keyboard/focus/accessibility, large physical batches, PowerShell 5.1 and exact installer artifacts still need qualification. JavaFX and driver formatting are tested, not a physical installer UI. No installer or prepared kit regenerated. No whole-batch ETA is fabricated. See [release plan](../release-0.2.0.md) and [next increment](../prompt-prochain-lot.md).
