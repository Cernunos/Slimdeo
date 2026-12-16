# Lot A — evidenced worker wait (2026-12-16)

## Previous increment: delivery and maintainer receipt

Main `214de6ac4b9af77b87adb379a54ffad765dbf82f`: PR #76 is merged. GitHub comparison from qualified head `86b99a913ff0f46c24e39fa94edadb428e29e6f0` to main shows one additional merge commit, zero changed files. No active development PR at the start.

The initial Windows startup-failure regression, correction and local results are recorded in the [launch diagnostics evidence](lot-a-launch-diagnostics-2026-12-16.md#first-delivery-attempt-and-recovery). On the corrective head, [CI 49780165626](https://github.com/Cernunos/Slimdeo/actions/runs/49780165626) and [Installable beta 49780165523](https://github.com/Cernunos/Slimdeo/actions/runs/49780165523) both succeeded; all six package jobs completed, including exact Ubuntu DEB, Windows EXE and Windows Arm emulation (internal MSIX, not production Store). Artifact ZIP identities and SHA-256 digests are recorded in the [qualification comment](https://github.com/Cernunos/Slimdeo/pull/76#issuecomment-7768625670).

The maintainer reported in the project conversation on December 16: PR #76 merged; software tested locally; everything OK. This is positive Windows user acceptance feedback. The exact downloaded ZIP digest, case mix, timings, diagnostics, cloud and recovery scenarios were not supplied in that message, so do not mark the detailed physical gates complete or assign the earlier Pixel 6 metrics to this run.

## Scope of this increment

See the [canonical execution timing contract](../architecture.md#execution-observations-timing-and-liveness). No new media read, traversal, native process poll, dependency, persistent batch schema, media profile, GPU activation or publication decision. The file wait is sampled at the existing read/metadata/open boundary; the existing source-availability refusal is unchanged. For native process waits, the sampled call's age is not the subprocess age. The conversion checkpoint stays worker-owned; preparation and campaign receipts accept the optional typed pending observation. The independent Python corpus hash is unchanged.

## Local verification

Linux x64 sandbox, Temurin 25.0.5.1+2, Maven wrapper 3.10.3. Verified test source, production code and the real offline packaging profile.

| Check | Result |
| --- | --- |
| Focused Maven tests (first implementation) | 198 declared; 195 passed, 3 platform skips, zero failures/errors |
| Full Maven offline strict-checksum verify | 931 declared; 778 passed, 153 condition skips, zero failures/errors |
| Java quality / ArchUnit | Passed, no relaxed complexity baseline |
| Actual 10,240-file discovery regression | Passed, bounded counters and inventory reuse |
| Actual blocked digest stream / native process wait | Passed; explicit release gates, unchanged digest/byte count, pending state cleared after resume/exit |
| Execution timing, cancellation, preparation receipt and all 12 locale contracts | Passed |
| CRF/Python benchmark tests | 28 passed; old records and allowlist retained |
| Experimental hardware benchmark contract tests (not GPU execution) | 15 passed |
| Maven preflight policy tests | 11 passed |
| Real offline Maven packaging profile | Passed |
| Standalone `MeasureCrfBatch.java` compilation against the new application classes | Passed |

The real graphical progress test now includes the pending native operation label, long-label French/German minimum-width layout, accessible text and keyboard stop action. The local sandbox lacks Xvfb, Windows native capabilities and qualified libvmaf FFmpeg; the 153 conditional skips include these platform/native/graphical scenarios. Both delivery workflows and the relevant benchmark workflows must provide separate evidence. After opening PR #77, an authenticated 1600×1000 dummy Xorg display was provisioned: the actual ExecutionProgressUiTest passed 3/3 with no skips or failures on the exact uploaded production tree (see [additional receipt](https://github.com/Cernunos/Slimdeo/pull/77#issuecomment-7769114172)). This is virtual-display evidence, not physical acceptance.

## Instrumentation cost check

Synthetic 256 MiB zero-filled sparse file, warmed page cache, SHA-256 with the existing `LocalBatchFiles.sha256` path and identical no-op measurement sink. Baseline compiled from the three unchanged files at the merged tree (WorkspaceSource, LocalBatchFiles, WindowsCloudFiles); current classes from the local build. In each case bind one WorkerWait instance, including for the baseline where the slot is unused. Same digest on every pass; no extra digest for instrumentation.

Initial separate JVM runs (three warm-ups and seven measurements per JVM) varied: baseline median 193.236/177.199 ms; current 213.059/224.405 ms. To reduce separate-JVM and scheduling effects, repeat in one JVM pinned to CPU 3 (`taskset -c 3`, `-XX:ActiveProcessorCount=1`), using isolated classloaders for baseline/current, five warm-up passes each and twelve measured passes each in alternating AB/BA order. Reflection is outside the actual application contract and occurs once per pass in both arms. Results:

| Arm | Median ms | Min–max ms |
| --- | ---: | ---: |
| Baseline | 204.881 | 185.176–248.003 |
| Current | 198.598 | 186.161–240.939 |

Identical synthetic SHA-256: `a6d72ac7690f53be6ae46ba88506bd97302a093f7108472bd9efc3cefda06484`. The controlled ranges overlap; no meaningful overhead is detected by that run. Do not infer a speedup, a guaranteed overhead bound, physical disk throughput, network/cloud performance or conversion performance from this small cached-file check. The initial noisy separate-JVM result remains visible. Recheck real long-run behavior on physical target platforms.

## Decision and limits

Keep Lot A open. Exact package, native, virtual-display and benchmark workflow results are to be recorded against the actual PR head; physical long-run, availability, cancellation/recovery, and detailed Windows and Ubuntu acceptance still need evidence. The next increment is the focused physical acceptance handoff, not another speculative observability subsystem. No automatic merge or release.


## First delivery attempt and preventive recovery

PR #77 initial head `5273a66b4f96cadc7c000815e4a1e12222fa7dee`. [CRF batch benchmark run 49786486144, Ubuntu CPU job 153382970438](https://github.com/Cernunos/Slimdeo/actions/runs/49786486144/job/153382970438): the first failed step was Compile Slimdeo on Ubuntu. Maven Central returned HTTP 429 for the prefix metadata and the required Maven Enforcer plugin 3.6.2 POM. Compilation never started; the follow-up missing summary upload failure was secondary. This is the known infrastructure rate-limit class, not a Java or media defect. The earlier central Maven seed in the same revision's CI and Installable beta passed.

The three benchmark workflows still compiled directly against Maven Central. Instead of blindly rerunning the affected job, extend the already proven shared Maven seed to all three; a common composite action downloads the exact per-workflow repository with fatal digest mismatch, exercises the actual offline packaging profile and compiles from that isolated repository before native tool setup. The CRF batch upload now uses the same measure-start guard as the history workflow. Preserve all measurement criteria, timeouts, source code and quality gates. Changes to the common benchmark action or seed trigger the affected workflows. No automatic release; the corrected head must qualify afresh. Local YAML structure assertions and actual fresh-checkout offline package/compile against a copied 57 MiB isolated Maven repository verify the changed Ubuntu path. No local Windows runner or complete native benchmark available.

## Second delivery attempt: wrapper bootstrap network boundary

Intermediate head `e07a11e7742db56c73f9a9fae99535b1c72a8fa3`. [CRF batch benchmark run 49787168940, Ubuntu CPU job 153385682795](https://github.com/Cernunos/Slimdeo/actions/runs/49787168940/job/153385682795): the Maven repository artifact digest matched; the offline preflight failed before Maven started because `mvnw` still attempted to fetch `apache-maven-3.10.3-bin.zip` from Maven Central and wget failed. The log does not establish an HTTP status for this failure. This is a separate bootstrap network dependency exposed after isolating dependency resolution, not a compilation or application failure.

The shared seed now retrieves and verifies the exact Maven distribution ZIP pinned in `.mvn/wrapper/maven-wrapper.properties`, transfers it as a separate short-lived artifact, and uses that ZIP itself. The common consumer action validates the artifact and pinned SHA-256, extracts the distribution into the correct platform-specific isolated wrapper cache and restores Linux executable permissions. CI, installer packaging and all benchmarks share the same inputs action. The existing wrapper invocation, dependency resolution and native quality criteria remain unchanged. The alternate official Central hostname is used only on an explicit HTTP 429; checksum and unknown failures remain fatal.

Local evidence: 18/18 Maven preparation policy tests passed, including digest rejection, platform wrapper layout, explicit rate-limit fallback and non-retry of integrity/unknown failures. YAML parsing passed. A fresh isolated Linux wrapper home populated from a locally reconstructed ZIP of the already installed Maven 3.10.3 distribution booted the real `./mvnw --version` without a download and passed the actual packaging preflight with the isolated Maven repository. This fixture is not the official ZIP: the official download, its exact digest and the real Windows wrapper path remain to be demonstrated by CI. No prior head is accepted as qualification of the corrected one.
