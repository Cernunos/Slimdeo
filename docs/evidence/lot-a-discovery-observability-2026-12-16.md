# Lot A — discovery and inspection observability — 2026-12-16

## Starting point

Main `9da339fbc84d2400ac6e17de03ee7189975c0a4d` includes PR #74 (startup and saved-batch restoration). Its [CI run](https://github.com/Cernunos/Slimdeo/actions/runs/49745253579) and [Installable beta](https://github.com/Cernunos/Slimdeo/actions/runs/49745253395) passed; the transient Ubuntu package-download HTTP 429 was resolved by rerunning the failed job. Those artifacts predate this change. The [Pixel 6 physical pilot](pixel-6-windows-pilot-2026-12-16.md) remains valid only for the earlier tested build.

## Increment and evidence

The [architecture](../architecture.md) defines the common observation model and draft lifecycle. This change covers direct input selection, folder traversal/content search, source identities, existing publication proof fingerprints and destination planning. Counters describe actual completed input occurrences and traversal, not uniform-duration units; no ETA is derived from them. The real fingerprint read reports logical bytes, not physical disk or network traffic. No additional content probe, scan or hash is requested. No change to encoding parameters, publication or quality gates.

Local Linux, Temurin 25.0.5.1+2, Maven 3.10.3, offline cached dependencies:
- Initial targeted tests: 85 discovered, 83 executed, 2 platform-specific skipped, no failures or errors.
- Complete default Maven test suite, including new cases: 906 discovered, 753 executed, 153 conditional skips, no failures or errors. Architecture and Java source metrics passed; two legacy exceptions removed (destination planning complexity and filesystem adapter type length).
- Large-tree regression: 10,240 filesystem entries in 64 child directories, 65 visited directories including root, 1,024 selected candidates. Measured counts match, observed and unobserved plans are equal, events are bounded, inventory reuse avoids discovery and proof reads. These are empty synthetic files, not media throughput measurements.
- Proof regression: existing digest matches, exclusions, identity checks and one fingerprint per candidate retained; observed read purpose and byte count verified.
- Deterministic clock and cancellation tests: unchanged counts do not reset inactivity; measured progress recovers; count-based ETA remains unavailable; interrupted probe cannot return an inventory; discarded/obsolete tickets cannot approve inventory (existing draft state tests).
- All 12 message catalogs covered by default localization tests. JavaFX display scenario compiled, but skipped locally: no virtual display. CI runs real JavaFX in French and German (including cancellation by keyboard, minimum width and restart of discovery).
- Full qualified media/AV1 integrations and exact Windows/Ubuntu installers must pass on the review revision. Local FFmpeg lacks the qualified VMAF toolchain; local default tests are not substitute evidence. No physical test of this revision, new performance claim or stable release.

## Remaining release gates

See [Lot A](../release-0.2.0.md#lot-a--execution-observability-and-results-p0) and the [next increment](../prompt-prochain-lot.md). Launch/discovery diagnostics remain non-durable; the current change adds observations, not a new checkpoint. Wait cause remains unknown unless independently established. Long-run, recovery and physical target-platform acceptance remain open. Do not merge until required review and workflows pass; do not publish automatically.
