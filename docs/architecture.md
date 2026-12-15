# Architecture

Slimdeo is a modular desktop monolith: Java 25, JavaFX, Maven Wrapper 3.10.3, JUnit, ArchUnit and jpackage. Native media work is delegated to qualified FFmpeg and ffprobe binaries; Java controls orchestration, proofs, resources and presentation. No additional application framework is required. The [domain model](domain-model.md) owns functional contracts; the [release plan](release-0.2.0.md) owns pending improvements.

## Boundaries

| Package under `cernunos.slimdeo` | Responsibility |
| --- | --- |
| `bootstrap` | Assemble concrete implementations and launch desktop |
| `exposition.javafx` | Input, view state, formatting, rendering, accessibility; call application use cases |
| `application` | Orchestrate batch, conversion, inspection, persistence and history ports; project results |
| `domain` | Recipes, plan identity/order, media eligibility, publication policy and quality/value rules |
| `infrastructure` | Implement native media/process, filesystem, durable state, power and OS adapters |

Application and domain do not depend on JavaFX or infrastructure implementations. Domain depends on value types, not file/process/native operations. ArchUnit enforces layer dependencies, cycles, and ownership of I/O. Bootstrap is the composition root. Keep a single repository and module unless a demonstrated need justifies a split.

## Current execution and state

1. `PlanAv1Batch` and content discovery construct draft inventory and a plan. `DraftPreview` / `DraftPreviewState` handle stale async tasks and invalidation. An approved plan freezes identities, destinations and effective recipes.
2. `DurableAv1Batch` coordinates persisted rows, queue, execution, restart and history. `ConvertAv1Batch` delegates each ready row to `ConvertAv1`. `BatchRecorder` records attempts and publication boundaries. `BatchStore`, `StoredBatch`, `StoredRow` and `BatchStateCodec` isolate versioned state and its validation.
3. `ConvertAv1` prepares source, workspace and media evidence; `Av1SettingSearch` chooses settings. `Av1Encoder` and `Av1Verifier` ports are implemented by FFmpeg adapters. `PublicationPolicy` decides using full-file evidence; native adapters never decide that a candidate may be published.
4. `LocalConversionWorkspace` and `WorkspaceSource` manage owned staging, source identity, hard-link publication and cleanup. Recovery recognizes a recorded prepared candidate by fingerprint. Private staging registration distinguishes owned abandoned work. `LocalBatchFiles` checks current output status. `OriginalFileActions` and archive/trash ports are distinct explicitly confirmed actions, never automatic conversion side effects.
5. `BatchSnapshotProjection`, `BatchSavings` and `BatchProcessingTime` provide application results; `BatchDiagnosticReport` and JSON adapters export technical data. JavaFX currently assembles some aggregations in `BatchReport` and `BatchResults`. `BatchRun` delivers latest row snapshots through a synchronized mailbox bounded by the number of plan rows; intermediate observations may be coalesced, and pending terminal outcomes are preserved. The audit identifies gaps; pending changes are stated below.
6. The bounded draft analysis estimates size/workspace only for qualified profiles. `EstimateBatchWorkspace` groups observed volumes, `VolumeWorkspaceBudget` computes sequential peak, `LocalDestinationSpace` observes usable space. Analysis has its own temporary workspace and never writes a destination. Preview and actual conversion use distinct proofs.

## Execution observations: measured source fingerprinting

`WorkspaceSource` reports logical bytes already consumed by the existing SHA-256 loop through `FingerprintMeter`; no additional media read is introduced. `ReadProgress` carries the observed byte count, expected size from the initial identity and elapsed monotonic time. The percentage is absent for a zero or inconsistent denominator; mean read-and-hash throughput is absent for observations shorter than 500 ms or without consumed bytes. These measurements do not identify disk, network or cloud traffic or prove file integrity. Source identity is still rechecked after the read, and publication gates are unchanged.

`ConversionWorkspace` exposes optional measurement callbacks; the real local implementation reports initial and verification-related source passes. `ConvertAv1.Progress` and `ConvertAv1Batch.Update` carry the same typed measurement with the current stage and attempt when known. A subsequent unmeasured update clears the completed read indication, because reading 100% is not the end of validation or publication. Consumers must treat progress as snapshots, not exactly-once stage-entry notifications. The benchmark driver formats those same updates as fixed-schema anonymous progress records; the Python runner mirrors only recognized records. Independent Python corpus integrity passes report their own actual byte counts. The desktop and benchmark never infer media quality or a publication decision from a progress event.

## Execution observations: native invocation and attempts

`AttemptDetails` extends the existing conversion and batch snapshots with the upper bound for the current phase and the last observed `EncoderInvocation` for that attempt. Excerpt search counts evaluations, not positions in the recipe (experimental search may reorder them); full-file retry numbering is independent. The maximum is a bound rather than a prediction of how many attempts remain. An encoder name is absent until an actual command starts. `MediaCommands` observes the effective argument vector after successful process creation and workspace registration; it exposes only an allowlisted encoder and unambiguous native quality setting (CRF for SVT/libaom, CQP Q index for AMF). `EncoderObservation` binds the observer lexically on the job thread, and `AttemptProgress` attaches the observation to subsequent frame and verification snapshots. The desktop and anonymous benchmark format the same facts. Verification displays the provenance of the candidate, not an assertion that the encoder is still running. Neither starting a process nor observing a setting proves successful initialization, GPU execution, completion or a qualified result. The production CPU routing, native settings and publication rules are unchanged.

## Remaining target evolution for 0.2.0

The [release plan](release-0.2.0.md) specifies acceptance. Design around distinct responsibilities rather than one general-purpose event object:

| Responsibility | Direction |
| --- | --- |
| Measurement | Infrastructure emits actual bytes, frames, throughput, native invocation, state and timestamps from existing operations; no extra read for instrumentation. |
| Execution orchestration | Application controls stage/attempt/row/run transitions and terminal outcomes. Compose immutable structured events with explicit units, origin and uncertainty; preserve IDs and order. |
| Progress projection | Aggregate status and observed costs, separate estimates and measurements, bound queues/coalesce intermediate events. Keep critical transitions. UI and CLI consume typed snapshots; no log parsing. |
| Proof and durable state | Version compact proof/identity receipts; persist only required checkpoints, not every event. Separate historical verdict, eligibility and present availability. |
| Outcome projection | Extend application aggregates for storage, quality, coverage and time using the same definitions in [domain model](domain-model.md). Use one projection for active/history/export; format/render in adapters. |
| UX | Refactor `SlimdeoView` and `BatchRun` only at changed responsibilities. Maintain accessibility and FX-thread safety. Avoid expensive synchronous revalidation during rendering; do not authorize actions using stale evidence. |

The kit's experimental AMF overlay reuses production search and verification, but it is not a production encoder adapter. It must not bypass domain policy. A future selection policy must distinguish listed encoders, native capability, qualified recipes and actual invocation; hardware research remains deferred.

## Engineering boundaries and verification

Read [Java quality](qualite-java.md) for executable controls, [qualification](qualification.md) for integration/desktop/installer evidence, and the [audit](evidence/audit-2026-12-15.md) for baseline findings. Preserve existing independent identity checks; optimize only with equivalent evidence. Keep version migration and old-state readers testable. File paths and diagnostic redaction are separate from internal state.

Architecture changes need a documented reason, a concrete affected pathway and a test. Maintain English documentation at its canonical home. Earlier architecture decisions and refactoring observations are immutable records in the [evidence register](evidence/README.md).
