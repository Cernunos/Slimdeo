# Lot A — acceptance readiness and draft analysis observations (2026-12-15)

**Base:** PR #71 merged as `6efa2de13a23f5efe9686cd6cc3bf8c93c1fca80`, exact tree identical to reviewed head `2c85c3d53f9a922d93f3655c2c65c89918bf8501` (`87e11de14efa33c5169881c12db9922fe0253867`); comparison to main had zero changed files. No active development PR at start. Main push CI [49659901733](https://github.com/Cernunos/Slimdeo/actions/runs/49659901733) also succeeded. Ninth increment code/tests/workflow commit `a010d9596f44362a0f765b6085fcc56bac6ab553`, tree `85d67a7e27d41e267c00cf5d7883b9b2bb7c5e14`, verified identical locally and remotely. PR CI [49656244757](https://github.com/Cernunos/Slimdeo/actions/runs/49656244757) and Installable beta [49656244685](https://github.com/Cernunos/Slimdeo/actions/runs/49656244685) both success; package jobs for Ubuntu 24.04 DEB, Windows Server 2025 x64 EXE, Windows 11 Arm x64 emulation and both private media builds succeeded. These are CI results, not a physical pilot or Store production qualification.

## Exact available pilot artifacts

From the successful [Installable beta run](https://github.com/Cernunos/Slimdeo/actions/runs/49656244685), not expired at inspection:

| Artifact | ID | GitHub archive SHA-256 |
| --- | --- | --- |
| `slimdeo-beta-windows-x64` | 16933989624 | `00756fde75e9aef1b325c686be9fcc78762bd3282f2f57095903198057677aac` |
| `slimdeo-beta-ubuntu-24.04-amd64` | 16936191099 | `973c03d7b5a917e686240167f17879ac6b181066b8c2f77f20e880666974de99` |

Use [short physical pilot](../qualification.md#short-physical-pilot-before-rc) on those artifacts. They contain A5 but not the draft-analysis observation change below. A later installer must repeat the changed analysis path, with its own recorded artifact identity. No AMD experiments or oversized corpus as release dependencies.

## Demonstrated code gap and ninth increment

The prior `AnalyzeAv1Batch` passed a row index only; `ConvertAv1.analyzeStaged` explicitly discarded actual `Av1SettingSearch` observations. The view displayed a static current file name and an indeterminate bar for the entire analysis. This made a slow sample trial indistinguishable from unobserved work.

The new observed path reuses typed running updates, run-level preparation, and `ExecutionMonitor`: actual tool check, source/identity check, sampling attempt and native launch, final identity check, and disk-space estimate. A draft analysis has distinct estimates, not conversion terminal outcomes. Its mailbox is one latest snapshot; no progress journal, no additional full-file read and no publication or persistence policy change. An interrupted or obsolete draft does not replace the cancellation/status message with a stale snapshot. Rate/ETA cannot be manufactured for a native operation without enough real observations. Existing bounded H.264 scope and independent identity checks remain unchanged.

**Validation:** 169 targeted Java tests passed (including deterministic clock, row counts including blocked destinations, terminal clearing, existing draft cancellation, architecture and Java quality limits, localization and actual bounded H.264 native analysis with observed encoder invocation, final identity check, no MKV, unchanged original hash). One separate true JavaFX test passed on virtual Linux Xorg with software rendering, French and German, 720 px usable width: wrapping, accessible status, unknown ETA, stop-button visibility, focus and SPACE activation of the fixture stop button in the feedback component. The component test does not claim whole-window keyboard or real cancellation. Initial wrapper distribution download blocked in the environment; used the same cached Maven 3.10.3 distribution offline with Temurin 25.0.5.1 and private qualified FFmpeg/ffprobe. Initial local-display setup was unavailable; authenticated TCP virtual Xorg succeeded. 42 Python benchmark-contract tests passed (27 CRF and 15 AMF). Full qualified Java verify: 949 registered, 929 passed and 20 skipped (18 environment-specific scenarios plus the two opt-in display tests), zero failures/errors, BUILD SUCCESS in 3 min 20 s. The two display tests were separately run on the final revision in isolated JVMs and both passed (931 distinct Java tests passed across the runs). The full suite used the same production code; the subsequent targeted run validated the final keyboard assertions and tightened controller type-length cap from 1253 to the measured 1249 lines. No new quality exemptions.

## Acceptance-readiness matrix

| Gate / scenario | Evidence state | Next action |
| --- | --- | --- |
| A1/A2 conversion row/stage/attempt/native launch; measured fingerprint progress, ETA and conservative heartbeat | Automated pass in prior increments; physical not exercised | Observe exact installed CPU-first small batch, then long batch |
| A1/A2 standalone draft analysis | Prior UI gap corrected in ninth increment; automated real native and virtual component pass | Repeat on qualified new installer; actual pause/stop, focus and time-box |
| A1/A2 startup restore, discovery/inspection and recovery outside active conversion | Implementation coverage incomplete | Inspect startup/restore/import path; add focused typed observations, avoid fabricated running rows |
| A2 local unavailable/cloud file and evidenced wait distinction | Existing source-download refusal; no complete physical proof of I/O-cause distinction or overhead | Controlled cloud-only/local copy and blocked I/O; compare real read/timing cost; report unknown otherwise |
| A3 anonymous launch checkpoint during conversion/retry/resume and campaign | Automated pass/partial; no complete diagnostic at standalone startup/draft analysis | Review actual early interruption and startup diagnostic; no private paths or hashes |
| A4/A5 result/history/export agreement, exact savings, recorded target/VMAF/coverage and actual visual component | Automated pass, 12 locale key contracts, French/German virtual UI | Physical pilot, history/export parity and minimum-window workflow; other languages not independently native-reviewed |
| Long heterogeneous batch, cancellation/recovery and bounded overhead | Not fully exercised on physical candidate | Short pilot first, then long authorized copies, controlled cancellation and resumption; no forced power-loss claim |
| Durable compact proof receipts and identity boundary | Lot B pending | Preserve unknown old receipts and independently verify sensitive boundaries; do not mark as proven yet |
| Exact Windows and Ubuntu physical install/update/offline/uninstall | Not exercised on these artifacts | Physical pilots, then full candidate qualification |

No P0 release gate is closed solely by this matrix. No GPU performance, actual reclaimed disk bytes or stable release claim. Keep the 0.2.0 scope frozen.
