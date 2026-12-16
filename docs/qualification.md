# Qualification protocol

The [domain contract](domain-model.md) defines acceptance; the [release plan](release-0.2.0.md) defines mandatory RC gates. This document defines repeatable evidence, not the status of each historic experiment. See [evidence index](evidence/README.md) for dated results, original recipes and data.

## Evidence levels

1. Unit/contract: domain decisions, application transitions, projections, adapters, schema migration, architecture, complex code and translations.
2. Native integration with qualified FFmpeg/ffprobe: synthetic reproducible media exercises publication and refusals, every measured frame, format/track/chroma/time/audio proof and original identity. Independent authorized media validates profile coverage, not just synthetic fixtures.
3. Exact installer: build and record artifact SHA-256, revision and native tool versions; install from a clean account, run offline without PATH tools, open GUI and convert, upgrade/beta migration and uninstall. Distinguish automation from real desktop qualification.
4. Physical pilot: representative Windows 11 x64 and Ubuntu Desktop 24.04 amd64, multiple CPU/memory/storage capacities, real short/long/heterogeneous authorized media, real power/OS behavior. Hardware encode requires a separate [protocol](qualification-av1-amf-windows.md).

For every run record revision and clean/dirty state, exact binaries, OS/device/driver where relevant, fixture/corpus and independence, settings, actual measurements/results, skips and limits. Retain reports and hashes; do not publish private paths or hashes of private media. Report skips and rerun-dependent failures, not just green status. Use independent reserves and separate calibration/evaluation.

## Build and tests

```bash
./mvnw --batch-mode --no-transfer-progress verify
./mvnw --batch-mode --no-transfer-progress -Dmedia.integration=true -Dav1.integration=true verify
python3 -m unittest discover -s tools/crf-search-benchmark -p 'test_*.py'
python3 -m unittest discover -s tools/av1-hardware-benchmark -p 'test_*.py'
python3 -m unittest discover -s packaging -p 'test_*.py'
PYTHONPATH=packaging python3 -m unittest windows.test_resources
```

Windows: `.\mvnw.cmd verify "-Dmedia.integration=true" "-Dav1.integration=true"`. On Linux CI the results presentation also runs on a virtual display: `xvfb-run -a -s '-screen 0 1600x1000x24' ./mvnw -Dtest=BatchStatisticsUiTest -Dslimdeo.ui.integration=true -Dprism.order=sw test`. This renders the actual JavaFX result components in French and German, checks keyboard table navigation, minimum-width layout and exact segment widths, and writes anonymous fixture screenshots under `target/batch-statistics-ui`. No physical desktop acceptance is implied. Qualified tools: [.github/actions/qualified-ffmpeg](../.github/actions/qualified-ffmpeg/action.yml); private tools: [native build](../packaging/media/README.md). Tests that require special platform capabilities must explicitly justify skips. The exact qualification scripts reside under [tools](../tools) and [packaging](../packaging). Native fixture generation is documented [with its sources](../src/test/resources/media/README.md).

## Delivery quality gate

Use the real delivery lifecycle as an early check, not only the Java test lifecycle.

- Before opening or updating a development PR, run the focused regression, the Maven packaging profile preflight and the qualified tests available locally. State unavailable tools and skips explicitly; never substitute default tests for platform qualification.
- Resolve Maven dependencies in the shared [preparation workflow](../.github/workflows/maven-seed.yml) on Windows, using the Windows packaging profile and real JUnit provider, then resolving the exact Linux JavaFX classifiers for the native modules using the pinned dependency plugin. Its [preflight](../.github/scripts/prepare-maven-package.py) tries a warm offline cache first. A missing dependency triggers normal Central resolution; an evidenced HTTP 429 permits one alternate official Central hostname under strict checksum policy, followed by a required offline build. Compilation, integrity and unknown failures remain failures.
- Each workflow run transfers only the Maven repository and the wrapper-pinned Maven distribution ZIP as short-lived internal artifacts (not settings, credentials, source or installer artifacts). The seed retrieves the official ZIP with the wrapper’s pinned SHA-256; only HTTP 429 permits one alternate official Central hostname. The common [offline inputs action](../.github/actions/maven-offline-inputs/action.yml) verifies both artifact digests, independently checks the ZIP against the wrapper pin, and installs it into a fresh OS-specific isolated wrapper home before any wrapper invocation. Windows and Ubuntu consumers use the isolated repository path and prove that the real packaging profile works offline before native integration or assembly. Maven tests and installer assembly then remain offline; no native platform qualification is replaced by the seed job. Native media builds can run concurrently with dependency preparation. This deliberately separates Maven Central access from Ubuntu runners; an outage at the resolving runner or other external provisioning can still block delivery, rather than producing a false green status. The CRF batch, CRF history and AV1 hardware qualification workflows use the same Maven seed, followed by the shared [offline benchmark build action](../.github/actions/maven-benchmark-build/action.yml). They verify artifact digests, preflight the real packaging profile and compile with the isolated repository and strict checksums before provisioning the native tools and measuring. No benchmark upload is attempted when compilation prevented the measurement step from starting.
- Classify each red check using its first failed step and logs: source defect, test/fixture defect, toolchain/dependency availability, runner/environment, or unknown. Fix deterministic defects and add a focused regression; for demonstrably transient infrastructure failures only, rerun the affected job once if necessary. Recurrent failures require a preventive correction or a documented unresolved limitation.
- Keep the PR draft until **both** CI and Installable beta succeed on its exact current revision; record first-pass versus rerun evidence, exact artifacts and remaining physical gates. No automatic merge or publication. Track first-pass delivery success and time to green across subsequent PRs; do not infer rates from final green status alone.

Local preflight: `python .github/scripts/prepare-maven-package.py`; policy tests: `python -m unittest discover -s .github/scripts -p "test_prepare_maven*.py"`. A preflight is not a native installer qualification.

## Regression matrix

| Journey | Required evidence |
| --- | --- |
| Import/draft | Direct files, recursively mixed, inaccessible branch, no extension/renamed media, links/collisions, blocked destination, per-row overrides, stale task cancellation, inventory refresh; large 10,240-file benchmark when touched |
| Plan/start | No outputs created before approval; portable collisions, duplicate files, per-row recipe/naming, approved identity/order, queue edits; source replacement race |
| Convert | Qualified SDR and camera variants, orientations/timing/metadata/audio, targets 95/97/99, close-to-threshold unrounded decision, strict byte gain, occupied output, unsupported profile, color/geometry change, absent/incomplete proof; recheck source hashes |
| Read/space | Local, unavailable/cloud, injected slow/stalled read, large media/workspace, unknown estimates, full disk, unsupported hard links, no unnecessary reads or walks; measure cost and coverage |
| Cancel/recover | Stop after row, stop now in each stage, terminate owned native children, abrupt process stop before/after PREPARED and link, resume changed/missing/occupied states, preserved outputs and history, schema migrations; physical power-loss guarantees only after independent qualification |
| History/results | Pixel reference, mixed outcomes, missing/changed outputs, retries, different targets, absent/legacy evidence, no savings, huge sizes, coverage, parity of UI/export/history, correct absolute scale |
| Original management | Consent, checked archive copy and restore, recoverable Trash, changed original/output, inaccessible media, unsupported Trash; never remove on failed conversion |
| Privacy | Inspect JSON/CSV for absence of private names/paths/fingerprints/content, early checkpoint before JavaFX, interrupted/latest/previous and terminal states, bounded data, nonblocking preparation storage, deletion of local state distinct from videos |
| UI | Resize down to supported minimum (760×660 reference), focus, keyboard, accessible names/status, long-label locale, responsive processing and cancellation; real screenshots and assertions |
| Power | Preference off by default, OS inhibitor acquire/release for analyze/convert, failure visible, natural sleep/wake/manual sleep and release; physical Windows/Ubuntu Desktop test |

For fingerprint progress, assert that start/end counts match the existing read, throttling uses a simulated monotonic clock, short or inconsistent observations remain unknown, and source changes or interruption still refuse publication. Verify that progress resets after a fingerprint and that a slow presentation consumer retains terminal rows without queuing every frame. Mirror only fixed-schema anonymous console records; test an incomplete line and unrelated/private native output. Verify an actual blocked read with a deterministic barrier, an owned native process waiting for a release gate, unchanged digest/read count, known availability refusals, cleared pending evidence after resume/interruption, and unknown when no call is observed. Confirm that the optional pending fields are only emitted/accepted for inactivity heartbeats, and do not become paths or fabricated causes. Compare instrumentation overhead on the same bytes with warmed alternating baseline/current runs; record variability and limits.

For the installed Windows abrupt-stop scenario, a gated bootstrap is assigned to an isolated Windows job before launching the unmodified installed application. Terminate that job (rather than enumerating a changing process tree by PID), require the explicit interruption exit code and zero live job processes, and then retain the existing interrupted-row, same-ID resumption, no-premature-publication and workspace-cleanup assertions. An ordinary process exit, failed job assignment or incomplete termination is not successful crash qualification. Linux uses the existing isolated process group and verifies SIGKILL termination. The Windows job contract is exercised by native Windows tests in the package workflow.

Use simulated deterministic barriers for file identity changes and blocking I/O, not sleeps alone. Verify external process cleanup and exact published bytes. For long mixed tasks compare actual stage times and logical/physical reads where available, including observation overhead. No invented ETAs or activity causes. Fit workspaces to local volumes, preserve source data and report limitations.

## Short physical pilot before RC

Use the most recently qualified exact **Installable beta** artifacts, not the experimental CPU/AMF kit. The dated acceptance-readiness record identifies the current verified artifact; later PRs must supply their own identities. This pilot verifies product behavior before investing hours in long batches and does not replace full RC qualification.

1. Download the matching Windows x64 or Ubuntu amd64 artifact from its successful workflow. Record the PR/head SHA, workflow run, artifact identifier, downloaded ZIP SHA-256 and installed version. Check the artifact digest before extracting; if different, stop and investigate. On Windows, use `Get-FileHash -Algorithm SHA256 -LiteralPath 'path-to-downloaded-zip'`. Follow [distribution](distribution.md) for channel/signing limits. Do not bypass a security warning.
2. Create a private unsynchronized directory on the local SSD (e.g. `%LOCALAPPDATA%\Slimdeo-Pilot` on Windows). Use three authorized **copies** of 10–30 second local videos, ideally phone H.264 landscape, HEVC landscape and portrait. Prefer 720p/1080p for the initial time-box. No large 4K camera files or cloud-only files for this first run. Choose a separate empty output directory. Privately record original SHA-256 hashes before and after; never share the file paths or hashes.
3. Import, analyze at VMAF 95, then convert in CPU-first mode. During a real sample attempt and full conversion, resize the app, observe actual encoder, stage/video counts, elapsed time, progress when measured, unknown ETA/activity when appropriate, and responsiveness; confirm the main/detail balance, VMAF points and exact coverage. Check history and export the anonymized batch report. Do not archive, trash or delete originals. Open published files separately; confirm unchanged originals and occupied destinations (if a refusal occurs, keep it; do not lower the target).
4. Time-box the first conversion campaign to about 15 minutes. If incomplete, use **Stop now**, wait for the user-visible cleanup/terminal state, then reopen and resume the same batch for at most a few minutes. If cancellation itself does not return, preserve the current anonymous execution diagnostic and report the behavior before any forced stop. Note the elapsed time and stage, not a guessed cause. Do not treat an interrupted pilot as a complete qualification. Do not stop unrelated processes.
5. Return the version, approximate elapsed time, relevant anonymized launch/restore/discovery and execution diagnostics (including the previous receipt if already restarted), report, and redacted screenshots of activity and results. Report source hash equality as a boolean; identify media profiles, never private media names or paths. Separate physical OS observation from virtual-display and native automated evidence. The larger mixed/cloud, disk and restart scenarios remain in the full protocol below.

Execution feedback has its own display test: `xvfb-run -a -s '-screen 0 1600x1000x24' ./mvnw -Dtest=ExecutionProgressUiTest -Dslimdeo.ui.integration=true -Dprism.order=sw test`. Run in a separate JVM from `BatchStatisticsUiTest` because JavaFX cannot restart its toolkit in one JVM. It checks localized analysis feedback, accessible label and stop-button area at the reference usable width, plus real restoration pulse delivery, measured output-read progress and failure cleanup, and a blocked draft discovery cancelled by keyboard followed by a fresh draft, in French and German. `DiscoveryObservationsTest` verifies an actual 10,240-file tree (65 directories, 1,024 selected candidates), equivalent plans, coalesced counters, reused inventory and cancellation during probing. Those are synthetic filesystem and UI scenarios, not a physical media performance benchmark. The restore failure and fresh discovery also assert the actual persisted preparation terminal receipt. Installed-app smoke checks the launch and restore receipts, preservation of the conversion diagnostic, early occupied-report failure, and explicit purge. These are not physical cancellation or startup acceptance.

## Physical candidate instructions

Download the exact RC artifacts and record source revision, package version, artifact digest and engine/tool versions. Use a standard account, local nonsynchronized SSD and authorized copies. Exercise:

- clean install, first start with network disconnected, independent tools unavailable, conversion to new destination; open output in a separate reader; compare hashes (private only), quality and size;
- update from published beta and confirm approved batches/history/local settings retained; interrupted conversion and resume, current status on disappeared output, archive/trash and explicit data cleanup;
- keyboard/focus/translations, large mixed lot, disk/resource constraints, keep-awake preference on/off and actual sleep/wake behavior;
- uninstall and reinstall; original/output/export remain. Record whether signing/channel verifies as expected.

Exercise the EXE wizard (French and English) and normal launch, and Ubuntu App Center/APT install, upgrade, purge; distinguish test-signed/Arm emulation from Store production. [Distribution](distribution.md) gives commands. Candidate GUI checks are to become blocking for RC, not pass-on-error. Run the same package used for distribution, verify signed artifacts after signing. No automatic release.

## Evidence reporting

Use a dated report or PR-linked artifact with the claim, exact SHA, artifacts, tests, observed results/limits and decision. Reproduction commands and detailed historical tables are preserved in the [indexed immutable records](evidence/README.md). Do not duplicate conclusions in the roadmap or next-lot prompt.
