# Lot A — preparation and integrity observations (2026-12-15)

**Scope:** sixth sequential increment, partial A1–A3 implementation. Exact base main `04f22d5335e1dac0913a0cf19a1baa14b40dd699` (PR #68 merged, five successful pull-request workflows). Code/tests/tools/workflow commit `7c09711b76e32ad3a2a0efe3dc105b3492ba758a`, tree `8c911d9d6248bb3194e43f34c78a4bcbbe29d0da` identical locally and remotely. Canonical contract: [architecture](../architecture.md#execution-observations-timing-and-liveness).

## Implementation and evidence

- The existing verified-candidate SHA-256, retry source verification and published-output reconciliation now expose the existing file-port byte observations. The same typed purpose distinguishes candidate, source and output; the monitor resets measurement estimates when purpose changes. No change to proof predicates, read count, quality thresholds, source/destination protection or production CPU routing.
- Run-level preparation (approval, retry checks, workspace/queue recovery) uses the same timing/activity/ETA calculation, bounded delivery and anonymous durable checkpoint. It has no row identity. Desktop and benchmark use the same semantics, including no-progress heartbeat and read purpose. Known download-required refusal during retry is preserved rather than translated into a generic access issue.
- Added deterministic checks for preparation inactivity and heartbeat cessation before conversion, purpose reset, early anonymous terminal diagnostic, candidate/source order and real measured bytes, and resuming an existing publication after interruption without re-encoding. Existing local published-output test checks actual captured start/end bytes.
- The CRF/AMF console validator accepts the extended fixed schema and earlier records. The AMF kit persists aggregate allowlisted fallback reasons before entering the CPU arm, tested for ordering and rejection of private reason text. Python: 27 CRF and 15 AMF tests pass (zero failures/errors).
- Windows launcher-specific atomic anonymous checkpoint begins before adapter validation/download and continues through verification, extraction, compilation and Python handoff. A Windows PowerShell 5.1 workflow test now checks the actual early failure path and file replacement; the kit includes the helper. No PowerShell executable or Windows environment available locally: the new Windows test must pass in CI before merge.
- Local full Java qualified FFmpeg media+AV1 verify: 938 registered, 920 executed successfully, 18 skipped, zero failures/errors; BUILD SUCCESS in 3 min 42 s. Both integration flags enabled on Java 25 with qualified local tools. Skips: 13 Windows-only cases, four dedicated disk-root cases and one Linux sleep-inhibitor assumption. Architecture and Java complexity/size limits unchanged and passed.

## Real synthetic CPU comparison

Two arms on the preceding small synthetic H.264 fixture, target 95 and two processing threads; the real driver and overlays compiled against the new application code.

| Arm | Original bytes | Published bytes | Full-video VMAF | Original hash unchanged |
| --- | ---: | ---: | ---: | --- |
| Baseline | 584568 | 206341 | 96.249757 | yes |
| Adaptive | 584568 | 206341 | 96.249757 | yes |

Both saved 378,227 bytes (64.70%). Each emitted one completed CANDIDATE read of 206,341 bytes and one completed SOURCE read of 584,568 bytes during PUBLISHING, plus a PREPARATION_APPROVING observation before row 1. Both schema-1 local checkpoints were parseable and COMPLETE/PUBLISHED, with last_preparation APPROVING and no row identity in that object. The outer campaign was complete; no private paths, filenames or file digest in either local checkpoint. This is functional non-regression evidence, not a measured performance gain or broad media qualification.

## Limits and handoff

The previous qualified artifacts are unchanged. No physical Windows 11/OneDrive, graphical desktop, long mixed batch or exact new installer qualification locally. No GPU execution/performance claim; fallback counts record a decision, not proof of actual encoding. Unknown wait causes remain unknown, and launcher preparation before output-directory creation (user selection, argument binding) is not checkpointed. Opening/restoring a batch outside a conversion run and draft analysis do not create a conversion checkpoint. Measurement overhead has not been isolated, and the long-job/physical/UI acceptance matrix still needs evidence. These are explicit 0.2.0 gates, not scope deferred beyond the release. Review all remote workflows and these limits before accepting this increment. Next planned implementation is the common outcome projection A4, then A5 presentation; any demonstrated blocking observability gap must be resolved. No automatic merge/release.
