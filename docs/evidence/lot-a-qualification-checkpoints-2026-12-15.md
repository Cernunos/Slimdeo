# Lot A — qualification launch checkpoints and corpus integrity (2026-12-15)

**Scope:** fourth sequential increment, partial A1–A3. Base `cb0eacdcce3138a415d46a64dfa3e8ad2d639c6c` (PR #66 merged; five successful GitHub workflows). Code/tests/tools commit `38dca7d3ef87d0ccd4a47b6e4c7b01cf302a1234`; tree `1eadeb30a19af97b38d9b52eaf145bdc8ecef63e` verified identical locally and on GitHub. See [architecture](../architecture.md#qualification-checkpoints-and-corpus-integrity) for the canonical contract.

## Implementation and tests

- All three Python comparisons (CRF search, chronological history, AMF) initialize an anonymous summary and bounded checkpoint before preparation or any pair. Pending and completed comparison groups are separate; an anonymous most-recent completed arm is persisted before scratch cleanup. Phase/row/stage/terminal updates and coalesced progress preserve last known observations. Explicit cancellation and failure do not fabricate integrity verification or completed trials.
- Existing independent SHA-256 passes in the Java driver now report bytes and timing through the same file-port read measurement as the product. The common type moved to application/files, avoiding the measured file port depending on conversion; no architecture or complexity limit relaxed. The Python Windows guard tests the same metadata flags as the product before opening sources, distinguishing evidenced download requirement from unknown status. No extra reads or changes to CPU routing or publication gates.
- Targeted Java: 33 cases, 31 executed, 2 platform-specific skipped, no failure or error, BUILD SUCCESS. Covers local digest equality, measured byte progress, interruption and architecture/quality checks. First targeted attempt exposed an application package cycle and five-line class size overrun; corrected the type ownership and file port, then all checks passed.
- Python: 26 batch/search (including deterministic lifecycle/redaction, atomic failed-replacement preservation, Windows attribute classification/mock pre-open refusal, actual CLI failure, and actual SIGINT during a controlled POSIX blocked manifest before the first pair), 14 AMF and six packaging tests, all passed. Compiled all three experimental overlays and ran the AMF Java command contract. The standalone AMF CLI was also exercised with a missing prepared-kit directory: exit 1, FAILED/PREPARING, empty trials, false source-integrity verification, no private directory name in either report. No native GPU execution claimed.
- Linux qualified verify: JDK Temurin 25.0.5.1+2, Maven 3.10.3 matching the wrapper (offline), FFmpeg/ffprobe n8.1.4-18-g22b33bc196-20261210. `mvn --offline --batch-mode --no-transfer-progress -Dmedia.integration=true -Dav1.integration=true -Dslimdeo.media.dir=<qualified-bin> verify`: **931 cases, 913 executed, 18 skipped, 0 failures or errors, BUILD SUCCESS, 3m15s.** Skips: 13 non-Linux tests, four tests requiring separate test volumes, one environment-dependent assumption.

## Real small CPU comparison smoke

One repeat, target 95, two logical processors, local 640×360 H.264 silent 25 fps synthetic source (same three-second 584,568-byte fixture as earlier evidence). Baseline and adaptive arms compiled and executed from locally modified classes, both independently hashed before and after the batch. All 42 anonymous progress records matched the mirror schema; each arm included initial and final hash events from 0 to 584,568 bytes, then the campaign checkpoint showed COMPLETE/FINISHED with the last historical observation. The short hash did not establish a reliable throughput. Reused the existing fixture, not a physical or performance qualification.

| Arm | State | Original bytes | Published bytes | Integral VMAF | Original hash unchanged |
| --- | --- | ---: | ---: | ---: | --- |
| Baseline | PUBLISHED | 584568 | 206341 | 96.249757 | yes |
| Adaptive | PUBLISHED | 584568 | 206341 | 96.249757 | yes |

Both outputs saved 378,227 bytes (64.70%). Complete pair, no invariant violations. No GPU performance or production speed gain inferred. Repeated the comparison on the final Python code after the immediate transition-flush refinement, with identical outcomes and 42 validated progress records.

## Limits and remaining gates

No physical Windows/PowerShell 5.1, OneDrive, GPU, rendered JavaFX or exact installer/kit qualification in this increment. The Windows metadata adapter has parity tests but no physical placeholder test here. The launcher announces download and report location and exposes a bounded per-arm timeout; preparation before Python starts is not durably checkpointed yet. Abrupt termination leaves a last-known RUNNING/in_progress observation, not an actual process-liveness determination. A controlled cancellation does not prove automatic safe resumption; interruptions during native work, workspace/candidate read coverage, desktop launch diagnostics, and evidence-based wait/fallback presentation remain open. No installer rebuilt or previous pilot artifact altered. A1–A3 remain open and A4/A5 result projection/presentation follow. See the [release plan](../release-0.2.0.md) and [next increment](../prompt-prochain-lot.md).
