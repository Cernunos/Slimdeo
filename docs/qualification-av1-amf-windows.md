# Experimental AV1 AMD AMF qualification on Windows

This is a research protocol, not production GPU support. The exact first standalone kit was built at `49e066f9d95782272d46abacb91cc26e15e4e698` for [PR #62](https://github.com/Cernunos/Slimdeo/pull/62), whose head was `ab3dec0a6a24b89843113e2f594a99018e48fe7d`. The [first physical pilot](evidence/amd-amf-pilot-2026-12-15.md) is incomplete but establishes a 720p success, a 1080p dimensions refusal and safe CPU fallback. GPU research is deferred from 0.2.0. Do not retry the oversized campaign until a focused dimension investigation is undertaken after release.

## Admission and evidence

- Listing av1_amf is not a native session or qualification. Check explicit DXGI index, AMD PCI identity, expected model and CIM driver. Both 720p and 1080p short probes must pass actual end-to-end publication including full VMAF, chroma, dimensions and timeline.
- Experimental admission is precisely 1280×720 or 1920×1080, progressive SDR BT.709 explicitly declared, limited range, square pixels, 8-bit 4:2:0, coherent nominal cadence, one video track and optionally AAC LC stereo 48 kHz. 4K, 10-bit, portrait, VFR, full range, HDR and extra tracks do not qualify. The 4:2:2 10-bit Sony case retains native libaom CPU. Decode and proof remain software.
- `AmfSourceProfile` implements experimental eligibility; `AmfTrial` redirects only the encode command in a compiled overlay of FfmpegAv1Encoder. Production src/main is unchanged. Q-index CQP balanced grid 224, 192, 160, 128, 96, 64, 32; translated from experimental CRF slots in receipts, never equivalent to CPU CRF. D3D11 explicit adapter, NV12 layout and upload; verify decoded output. Publication policy remains unchanged.
- Distinguish ENCODER_NOT_IN_BUILD, WINDOWS_DEVICE_UNAVAILABLE, DEVICE_OPEN_FAILED, ADAPTER_NOT_AMD, ADAPTER_MODEL_MISMATCH, DRIVER_UNCONFIRMED, ENCODE_OR_PROOF_FAILED and PROVEN. Confirm model/driver after experiment. New driver -> new qualification.

## Protocol

Generate two probes and three reserve fixtures (including 13 s scenes1080 and 4:2:2 professional). Optionally add real independently grouped authorized captures. Same source, target 95, automatic audio and preserved rendering. Alternate CPU/candidate order. Only use AMF for eligible sources after both witnesses pass. Group CPU fallbacks separately and retain reasons, retry only qualified safe failures; incomplete run/identity change stops instead of pretending success. All outputs/staging are isolated. Hash originals before/after; never weaken integrity. Measure wall time and stage costs, output bytes, VMAF, chroma, fallback, lost publications. Detection counted once per pair; probing and microbenchmark separate. Transfer microbenchmark alternates CPU and RAM–GPU–RAM without compression; includes session creation/decode, not isolated pure copy time.

A completed campaign is not approval for hardware. Require comparable published files, absence of invariant violations, full-quality compliance, size/time trade-offs and actual hardware publications on independent eligible real media. Don't infer gain from CPU-vs-CPU fallback. Qualify specific GPU/API/driver/profile; additional devices/OS separately.

## Launcher and safe first test (Windows 11)

Install the exact candidate of the same revision as the standalone kit from the qualification Actions artifact. Unzip and open `Tester-Slimdeo.cmd`. The kit checks installed revision, includes precompiled engine and Java/Python runtime, uses installed proof tools and downloads/checks the pinned external AMF binary. No development tools required. It does not change ordinary desktop preferences/history or production CPU routing.

For a new device first select **Cancel** at the media picker to run only synthetic probes/fixtures. Then choose 3–5 short 10–30 s H.264/HEVC clips actually inside the AMF profile, copied to a local non-synchronized SSD. Include a short out-of-profile fallback witness only when needed. Do not select large 4K professional rushes to measure AMF. Keep machine on power, avoid sleep and competing work. Check Task Manager Video Encode, not global GPU activity.

The launcher performs **three pairs**, puts results under Documents/Slimdeo-qualification-* (which may be OneDrive), and defaults to a 3600-second timeout per arm. With the fourth Lot A increment, the Python campaign creates anonymous summary.json and checkpoint.json before preparation and source reads, preserves partial receipts, and refuses known on-demand or unknown Windows source availability before hashing. The independent initial/final corpus passes report bytes read. See [checkpoint semantics](architecture.md#qualification-checkpoints-and-corpus-integrity). The sixth Lot A increment adds a separate launcher-checkpoint.json at the qualification directory root, before run-windows.ps1 checks the adapter or downloads/verifies/extracts FFmpeg. Python still creates the two results files. A PowerShell 5.1 test is included in the Windows workflow; real interruption of the external download remains a physical check. The original PR #62 kit is unchanged and does not have these improvements. A large campaign remains expensive, and low throughput is not proof of cloud wait. Copy only local available media; use a local work directory for developer reproduction.

Find the latest result:

```powershell
$test = Get-ChildItem ([Environment]::GetFolderPath('MyDocuments')) -Directory -Filter 'Slimdeo-qualification-*' |
    Sort-Object CreationTime -Descending | Select-Object -First 1
$results = Join-Path $test.FullName 'results'
Test-Path (Join-Path $results 'summary.json')
Test-Path (Join-Path $results 'checkpoint.json')
Get-Process python,java,ffmpeg,ffprobe -ErrorAction SilentlyContinue | Select-Object ProcessName,Id,CPU
Get-ChildItem -LiteralPath $results -Recurse -File -Filter '*.log' |
    Sort-Object LastWriteTime -Descending | Select-Object -First 5 @{n='Log';e={$_.FullName.Substring($results.Length+1)}},Length,LastWriteTime
```

CPU counters are cumulative; compare deltas and current descendants, not old fixed PIDs. A file named software/cpu.log indicates the CPU arm but not activity. If an oversized campaign must stop, save any current summary, then Ctrl+C in the original kit console and keep private work untouched until reviewed. Do not indiscriminately kill all Java/FFmpeg processes. Share only launcher-checkpoint.json from the qualification directory root, and summary.json and checkpoint.json from results, if present, even if partial. 'in_progress' or source_integrity_verified=false is not terminal success; a RUNNING checkpoint after interruption is the last observed state, not evidence that a process is still alive. Inspect each completed pair and probe separately. The new checkpoint is not available in the original kit.

## Developer reproduction

JDK 25, Git, Python >=3.11 and PowerShell. Use qualified proof binaries and pinned external AMF build; hashes checked. Inspect:

```powershell
Get-CimInstance Win32_VideoController | Select-Object Name, DriverVersion
.\tools\av1-hardware-benchmark\run-windows.ps1 -Adapter 0
```

Exact model/driver must match DXGI; index 0 is only a starting point for single adapter. Optional `-Corpus` points to a private TSV with tab-separated columns id, group, path, profile, cohort. Unique anonymous IDs; a group represents a capture session. Example:

```text
id	group	path	profile	cohort
capture01	group01	D:\Videos\Example.mp4	h264-sdr-420	reserve
capture02	group02	D:\Videos\Other.mp4	hevc-sdr-420	reserve
```

`-Repeats` defaults to 3, `-Processors` 4 in developer runner; standalone launcher selects machine CPU count. `-OutputDirectory` may select a new local directory. `-TimeoutSeconds` sets the per-arm limit (1–86400 seconds, default 3600); this does not bound the full campaign or a Python read blocked by the operating system. Report engine identity, driver, native tools, actual trial results, qualification status, reasoned fallbacks (anonymous reason counts checkpointed before a CPU fallback arm), source integrity, duration and bytes. Keep logs, manifest, media paths and hashes private. The historical protocol, including Debian unavailable-device measurements, is preserved in [original PR #62 record](https://github.com/Cernunos/Slimdeo/blob/d924bdbaf92bb882f1325f7c392a45e6518a1c8c/docs/qualification-av1-amf-windows.md).

## Distribution decision

The embedded private media build excludes GPL/nonfree/network and does not include AMF; the experimental archive is an external GPL build. Before product adoption, review build inventory, AMF headers/license and driver runtime redistribution, compatible sources and notices. No GPU activation in 0.2.0 from this evidence. See [production release plan](release-0.2.0.md), [deferred roadmap](roadmap.md), [AMD capabilities](https://github.com/GPUOpen-LibrariesAndSDKs/AMF/wiki/GPU%20and%20APU%20HW%20Features%20and%20Support), [AMF license](https://github.com/GPUOpen-LibrariesAndSDKs/AMF/blob/master/LICENSE.txt).
