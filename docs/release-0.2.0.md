# Slimdeo 0.2.0 — stable release plan

**Status: planned, not qualified for release.** Baseline: main `d924bdbaf92bb882f1325f7c392a45e6518a1c8c` (PR #62 merged). The public GitHub beta is 0.1.6; integrated development is 0.1.7-SNAPSHOT. The December 15 [audit](evidence/audit-2026-12-15.md) is the rationale for this plan. No GPU activation is required. Target approximately one intensive week of development and qualification, not a guaranteed date.

## Scope freeze

The goal is a trustworthy, understandable CPU-first product on Windows 11 x64 and Ubuntu 24.04 amd64. Only the P0 acceptance work below belongs to 0.2.0. All other improvements go to the [post-release roadmap](roadmap.md), including those found during development. A new P0 requires an explicit maintainer-approved exception, a documented user/safety impact and a change to this plan. Do not extend media profiles or add speculative optimizations to meet an arbitrary feature count.

## Ordered delivery

| Order | Lot | Outcome | Status |
| --- | --- | --- | --- |
| 0 | AMD research receipt | [Record the first physical pilot](evidence/amd-amf-pilot-2026-12-15.md) and stop the oversized campaign. | **Closed for 0.2.0**: partial receipt obtained; AMF performance unqualified; research deferred |
| 1 | A — Observability and results | Common execution model; understandable progress, diagnostic and quality/savings summary | In progress — [fingerprint](evidence/lot-a-fingerprint-progress-2026-12-15.md), [native encoder and attempts](evidence/lot-a-encoder-observation-2026-12-15.md), [timing and liveness](evidence/lot-a-execution-timing-2026-12-15.md), [qualification checkpoints](evidence/lot-a-qualification-checkpoints-2026-12-15.md), [desktop checkpoints](evidence/lot-a-desktop-checkpoints-2026-12-15.md), [preparation and proof observations](evidence/lot-a-preparation-observations-2026-12-15.md) |
| 2 | B — Safety and robustness | Seal identity/proof boundaries, cancellation and recovery; verify migrations and UI; strengthen engineering and main protection | Pending |
| 3 | C — Candidate and distribution | Exact CPU-first RC package builds, physical install/upgrade tests and release decision | Pending |

One coherent active PR at a time; large lots may be split into sequential, reviewable increments without changing release scope. Update only the canonical docs relevant to each increment. Do not reopen AMD research as a release dependency. Recover an existing JavaFX implementation only if its revision is found and reviewed; the baseline does not include it.

## Lot A — execution observability and results (P0)

Delivery status is tracked in the [dated evidence register](evidence/README.md), from measured fingerprints, encoder and timing through conversion checkpoints, shared outcome projection, results presentation, draft analysis and observed startup/restore through the merged discovery increment (PR #75). The preparation diagnostic increment (PR #76) adds bounded anonymous launch, restoration and discovery receipts ([evidence](evidence/lot-a-launch-diagnostics-2026-12-16.md)). The next [evidenced wait increment](evidence/lot-a-evidenced-wait-2026-12-16.md) records its exact qualification and maintainer feedback, and adds a bounded, typed observation of outstanding worker calls without guessing their causes. A partial increment does not close a P0 gate. Remaining A1–A3 work: qualify the current increment and verify physical preparation diagnostics, availability/I/O distinction, long-run/cancellation/recovery and platform acceptance. Use their demonstrated gaps, not new features, to determine the next increment.

The December 16 [physical Pixel 6 pilot](evidence/pixel-6-windows-pilot-2026-12-16.md) on the PR #72 build confirms maintainer acceptance of the results UI and nine published results. The maintainer accepted the visual results for all nine clips. This remains a partial physical receipt: the long-run, recovery, cloud and target-platform acceptance gates remain open.

**A1. Execution model.** Extend existing typed events and stage measurements rather than creating a parallel orchestration or parsing log text. Desktop and benchmark must consume the same application semantics; adapters present them. Track run/row, stage, attempt, actual encoder invoked (SVT-AV1/libaom/AMF when experimental), completed/remaining count, elapsed stage and wall time, fallback reason and outcome. Distinguish decoding, encoding and verification. Cover inspection, discovery/preparation, source reads/identity hashes, hardware probes, excerpt search, encoding, full verification, publishing, cancellation and recovery.

**A2. Measured activity.** Emit byte counts/known total and measured read rate during the actual hash/read, no additional read solely for progress. Use unknown/indeterminate state if denominator or ETA is unreliable. Distinguish measured, estimated, active without measurable progress, evidenced disk/network/cloud wait, unknown cause and stalled observation; never infer a failure or a cloud cause from a low rate alone. Aim for a status/heartbeat update within two seconds during active work. Bound event frequency, queue and storage; coalesce intermediate progress, never lose terminal transitions. Respect blocked OS I/O limitations. Separate wall time, CPU time, and stage totals. Measure instrumentation overhead and avoid redundant traversal/hash; retain all independent integrity checks until consolidation is proven safe.

**A3. Diagnostic.** At launch record an anonymized diagnostic and atomically checkpoint key transitions; version the schema. Preserve last known state after early interruption and report success, partial, cancellation or failure explicitly (including a campaign ending before first pair). No paths, filenames, media fingerprints or content in shareable exports; no automatic telemetry. Bound storage and expose the path. Console works in Windows PowerShell 5.1 and redirected output, no terminal control assumptions. The standalone kit must visibly consume actual progress and apply the product's local-source availability policy; document its current 3600-second per-arm timeout and control it safely for long campaigns.

**A4. Single batch outcome projection.** Extend the existing application aggregation (BatchSavings, BatchProcessingTime, BatchSnapshotProjection) with quality and durable receipt/status semantics defined in the [domain model](domain-model.md). Use one computation for active results, read-only history and anonymized export. No calculation of business rules in JavaFX. Use raw bytes and weighted totals, precise arithmetic before rounding. Clearly distinguish publication, target compliance, proof coverage and current availability; old or absent proofs are unknown, never success. Avoid double-counting retries or rehashing merely to render. Use asynchronous revalidation where needed; never act on stale proof.

**A5. Results presentation.** Main summary shows potential bytes saved (MB/GB and weighted %), verified outputs/total, cumulative processing time and wall duration where known, individual target compliance, integral VMAF min–max (points), and proof/size coverage. Display failures, refusals, non-measured files and unavailable outputs. Provide chroma and weak-passage evidence when present. Horizontal stacked bars on one absolute scale: green output bytes, orange savings, neutral original-to-retain bytes if known. Overall first, then source codec/display orientation by savings descending; exact numeric labels and accessible table with original/output/savings, counts, target(s), VMAF range, coverage. Never claim actual disk space freed without evidence; original retention, archive on another volume and Trash matter.

Reference UI data (rounded historical Pixel lot, not constants or a GPU qualification): 9/9, 361.28 → 94.44 MB, 266.84 MB / 73.86%, VMAF target 95, full 95.04–98.96, cumulative 9m17s. HEVC landscape 3/3: 325.18 → 79.66 MB, 245.53 saved / 75.50%, 95.04–96.48; HEVC portrait 4/4: 30.52 → 11.27 MB, 19.25 / 63.07%, 95.37–96.55; H.264 portrait 2/2: 5.57 → 3.51 MB, 2.07 / 37.11%, 97.75–98.96.

**Acceptance:** deterministic slow/fast/paused/unknown reads and cloud-unavailable scenarios, long representative batch (tens of GB, no duplicate reads), early crash/export/terminal states, fallback; observed refresh and bounded memory/log costs. Verify zero/empty/in-progress/mixed/rejected/changed-output/historical/no-evidence/mixed-target/near-threshold/huge-byte cases and agreement of all projections. Exercise UI at minimum size, keyboard, accessible labels, long locale, contrast and focus. Confirm visuals with real JavaFX screenshots on target systems; do not label a mock-up as implementation. Use [common qualification](qualification.md).

## Lot B — safe and maintainable delivery (P0)

- Reproduce and close the potential source replacement window between approved identity and workspace open, and the candidate identity window between verification, recorded fingerprint and publication. Bind evidence to the exact candidate and source, preserve non-overwriting publication and revalidate at sensitive boundaries. Test deterministic replacement and concurrency without damaging real files.
- Keep safe cancellation and restart across read, encoder, verification, prepare/publish and journal transitions. Stop owned process trees, not unrelated processes. Test interrupted and incomplete diagnostics, disk full, blocked paths, OS I/O waits, occupied destination, abrupt process stop, and recovery. No claims of power-loss durability without physical evidence.
- Persist a compact, versioned proof receipt: distinguish eligible/verified from published/currently available, record model, scope, frame counts, media/chroma gates, recipe and target. Existing older records remain readable with unknown/partial coverage when appropriate; do not fabricate retroactive proof. Test migration and identical active/history/export meaning.
- Measure targeted branch coverage for quality, batch, identity, migration and cancellation; prioritize missing critical decisions, not arbitrary global coverage. Preserve ArchUnit and Java quality limits. Add automated graphical smoke and interaction assertions for modified paths. Refactor large view/controller methods only when the change makes responsibility clearer.
- Protect main: PR workflow, required CI/package checks, no force push; practical review requirements for a solo maintainer. Record the actual configured settings; if permissions prevent change, request action rather than assert protection. Triage rerun-dependent tests and make candidate installer UI checks blocking.

**Acceptance:** no lost/altered original or existing destination; no unchecked publication; deterministic interruption/identity tests; previous state schemas preserved; exact API/UI/report semantics; full qualified test suite. Record any skipped tests and why.

## Lot C — release candidate and release gates (P0)

Produce a versioned candidate (for example tag `v0.2.0-rc.1`; installable numeric version and exact build revision record are distinct). Do not misrepresent a test-signed MSIX as Store distribution. Qualify exact EXE, DEB, update from public beta and the actual MSIX/Store path as specified in [distribution](distribution.md) and [qualification](qualification.md). Check first use offline, history/upgrade, cleanup, localization, accessible UI, large mixed lot, cancellation/recovery and keep-awake on real target systems. Verify licenses, checksums, sources, provenance and component inventory/SBOM, known vulnerability review for Java and native components. Do not publish an unsigned direct EXE as signed; channel-specific limits must be explicit.

Release only after every gate is evidenced:

- [ ] Mandatory unit, architectural, complexity, native integration and benchmark contract checks green; every skip and rerun explained.
- [ ] Source/destination safety, full quality and candidate proof invariants passed, including concurrency and interrupted publication.
- [ ] Long jobs observable; cancellation, resumption and anonymized reports reliable and consistent.
- [ ] Results accurate, readable, accessible and consistent with history (including missing outputs and proof coverage).
- [ ] Physical Windows and Ubuntu CPU tests on the exact candidate; short and long mixed batches, real authorized independent media, constrained resources.
- [ ] Exact installer/update/cleanup/offline recipes completed; production Store channel verified or explicitly withheld with a maintainer decision.
- [ ] Required branch/packaging checks, release SHA, hashes, notices, SBOM, security review and supported profiles documented.
- [ ] Maintainer explicitly approves release; no automatic merge/publication.

Any unfulfilled gate remains visible. A qualified CPU-only 0.2.0 must not wait for GPU, AV2 or expanded media coverage.
