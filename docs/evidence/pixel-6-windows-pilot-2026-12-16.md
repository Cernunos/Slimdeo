# Pixel 6 Windows pilot — 2026-12-16

## Scope and artifact identity

The maintainer tested the Windows x64 development installer from PR #72, Installable beta workflow [49661823825](https://github.com/Cernunos/Slimdeo/actions/runs/49661823825), artifact `slimdeo-beta-windows-x64` ID 16938716793, GitHub archive digest SHA-256 `aafef357ca16b1dc5ebce79ba34ac12618dabccdb08bb7ae82703b2161c98a07`. The user-provided anonymized batch export identifies version 0.1.7 and build revision `bc102dc2f889f6c0573bff151554a5e859dd3a92`. GitHub comparison shows zero file changes from reviewed PR head `f2bc593c5d3a2decf9fbbc3306ed524b12993183` to that build revision and to merged main `a1eafc05e4c0c3c77d4737ee8ed6e912afddf0a9`. The exact downloaded ZIP digest was not independently supplied by the maintainer. Both PR workflows passed. No source media, thumbnails, filenames, paths, private metadata or media hashes are published here.

Physical pilot: nine authorized Pixel 6 MP4 clips, H.264 and HEVC, landscape and portrait, source sizes 1,863,083–197,189,261 bytes. No very large files. The maintainer explicitly accepted the results UI and reported conversions visually satisfactory except one portrait output with apparent black side bands in playback. The player, rendering mode, hardware decoding setting and paired playback screenshots are not supplied yet. This is a partial physical receipt, not complete release acceptance.

## Reported batch outcome

| Measure | Observed |
| --- | ---: |
| Rows / published / output status MATCHES | 9 / 9 / 9 |
| Source bytes | 361,281,296 |
| MKV bytes | 94,437,035 |
| Potential savings | 266,844,261 bytes (73.8605%) |
| Recorded full-video VMAF | 95.039628–98.963997 points; 9/9 at target 95 |
| Recorded chroma gates | 9/9 measured and met; lowest recorded chroma PSNR 39.336319 dB |
| Cumulative measured stage costs | 596.592617 s (9 min 56.593 s) |
| Per-row cumulative costs | 10.245–220.894 s |
| Actual batch wall duration | Unknown |
| Complete durable proof receipts | Unknown on 9/9 published rows |

The savings are potential, not reclaimed disk usage. Output MATCHES is the application's recorded availability check, not an independent full original integrity receipt. The tester validated the UI but did not report all individual analysis progress, cancellation/recovery, minimum-size, keyboard, offline, cloud or startup tests.

### Measured cost distribution

| Stage | Cumulative s | Share |
| --- | ---: | ---: |
| Validating | 73.070 | 12.2% |
| Sampling / excerpt search | 318.348 | 53.4% |
| Final encoding | 68.985 | 11.6% |
| Verifying | 133.201 | 22.3% |
| Publishing | 2.988 | 0.5% |

This is a stage-cost attribution, not total wall-clock or CPU utilization, and it does not identify disk/network wait or exact GPU opportunity. The screenshots indicate a synchronization-folder path; no evidence establishes hydration or I/O delay. Preserve full-video verification and original safety. The largest measured cost is excerpt search, so later performance work should profile its native operations/attempts on identical media before changing recipes; do not extend the frozen release scope solely due to perceived slowness.

## Reported portrait playback anomaly — open P0 quality investigation

The maintainer supplied two original/output pairs from rows 2 (control) and 7 (reported anomaly). Independent read-only analysis on Linux used FFmpeg/ffprobe 7.1.6 and MediaInfo, not the bundled Windows app. Both MP4 video tracks are full-range BT.709 HEVC 1920 × 1080 with square pixels and a -90° display matrix, giving effective 1080 × 1920 portrait; both MKV video tracks are AV1 1080 × 1920, SAR 1:1, DAR 9:16, full-range BT.709, no additional rotation. Direct EBML inspection of each MKV TrackEntry/Video found PixelWidth=1080 and PixelHeight=1920, no explicit DisplayWidth/Height, DisplayUnit, crop, stereo or projection overrides. AV1 sequence/frame headers declare 1080 × 1920 and no alternate render size; super-resolution disabled, 35/35 and 115/115 frame headers have render_and_frame_size_different=0. Existing `FfmpegAv1Verifier` calls `FfmpegPictureChecks.sameStreamGeometry` and per-frame dimension/color checks with the qualified display transform.

| Pair | Original / output frames | Original / output bytes | Recorded VMAF | Cropdetect, every decoded frame |
| --- | --- | --- | ---: | --- |
| Row 2 control | 35 / 35 | 2,856,103 / 1,049,522 | 95.945915 | 1080:1920:0:0 on 35/35 each |
| Row 7 reported | 115 / 115 | 9,495,411 / 1,901,908 | 96.167577 | 1080:1920:0:0 on 115/115 each |

Row 7 source and output paired in decoded display order, using gray 8-bit pixels: mean absolute luma difference 1.165 on the full frame, 0.934 on the first 32 columns and 0.873 on the last 32 columns (0–255). For the left/right 32-column strips the maximum fraction of pixels <=20 in any frame was 2.217%/13.441% in the source versus 2.261%/13.467% in the output; no frame had a strip at least 98% black. Minimum mean strip luma source 139.12/130.00 versus output 139.23/130.10. SSIM of the aligned decoded full frames: 0.979371 (Y=0.974678, U=0.988182, V=0.989334), 115 frames. FFmpeg `libdav1d` and `libaom-av1` decoding of row 7 produced identical per-frame raw raster hashes on all 115 frames. These are independent decoded-pixel and structure checks, not a new VMAF score and not Windows player proof.

**Finding:** no added black side bands were reproduced in the supplied MKV raster or standard display metadata. This strongly localizes the unresolved observation to playback/presentation or a decoder-specific interaction, but does not establish a cause on the physical machine. No speculative crop, zoom, padding, stream-metadata or encoding change is authorized by this evidence: it could damage the true portrait framing or legitimate source bars. Retain the originals and both exact MKVs. Do not mark the visual-quality gate passed until the playback observation is explained or corrected and retested.

### Reproduce independently

With local authorized copies only, use `ffprobe -v error -select_streams v:0 -show_entries stream=codec_name,width,height,sample_aspect_ratio,display_aspect_ratio:stream_side_data -of json INPUT`. Use `ffmpeg -i INPUT -map 0:v:0 -vf cropdetect=limit=20:round=2:reset=1:skip=0 -an -f null -` (automatic display rotation enabled). Check AV1 render dimensions using `ffmpeg -i OUTPUT -map 0:v:0 -c copy -bsf:v trace_headers -f null -`. For the two independent decode paths, compare local `ffmpeg -c:v libdav1d -i OUTPUT -map 0:v:0 -an -fps_mode passthrough -f framemd5 -` and the same command with `libaom-av1`; do not share raw hashes. For strip analysis decode both with `-map 0:v:0 -an -vf format=gray -fps_mode passthrough -threads 1 -f rawvideo -`, compare each displayed frame in order; count actual dark pixels and mean absolute differences, never infer an intentional source crop from a low edge intensity.

### Next action and acceptance

Ask for player/version, playback window mode and redacted paired screenshots at identical window size. Reopen each independently; compare with another decoder/player and, if using hardware decode, temporarily disable it and restart the player. If the discrepancy reproduces only in a renderer or hardware decode mode, record the exact interoperability issue and appropriate workaround, with the original geometry unchanged. If a valid player reproduces an actual container/bitstream or transcoding defect, create a synthetic nonprivate regression fixture and correct the demonstrated defect; verify full geometry and VMAF, no new source change, existing test/CI/package gates and physical retest. No code change in this evidence-only increment; root cause remains open. Continue the [planned startup/discovery increment](../prompt-prochain-lot.md) only within the frozen release plan and without hiding this quality gate.
